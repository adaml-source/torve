from dataclasses import replace
import io
import json
from pathlib import Path
import shutil
import subprocess
import sys
import tempfile
import unittest
from unittest.mock import patch
from types import SimpleNamespace

from PIL import Image, ImageDraw

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
import tv_playback_soak as soak


def marker(counter, overlay=0):
    frame = Image.new("RGB", (640, 360))
    draw = ImageDraw.Draw(frame)
    draw.rectangle((overlay, 0, overlay + 120, 40), fill="red")
    for bit in range(8):
        x, y = 160 + bit * 40, 140 if counter & (1 << bit) else 180
        draw.rectangle((x, y, x + 39, y + 39), fill="white")
    data = io.BytesIO()
    frame.save(data, format="PNG")
    return data.getvalue()


def sample(t, **changes):
    return replace(soak.Sample(t, True, True, False, 12000, False, t*1000, t % 256, True), **changes)


def run(samples, mode="video", duration=60, pause=None):
    m = soak.Monitor(mode, 30, duration, 65536, pause)
    for s in samples:
        m.observe(s)
    return m.summary()


class MonitorTest(unittest.TestCase):
    def assert_rejected(self, reason, **changes):
        result = run([sample(0), sample(30, **changes)], duration=30)
        self.assertEqual(["FAIL", [reason]], [result["verdict"], result["failures"]])

    def test_video_wrap(self):
        result = run([sample(0, counter=240), sample(30, counter=14), sample(60, counter=44)])
        self.assertTrue(result["passed"] and result["uninterrupted"])

    def test_clock_advances_under_moving_overlay_only(self):
        a, b = marker(5), marker(5, 120)
        self.assertNotEqual(a, b)
        self.assertEqual(5, soak.frame_counter(a))
        self.assertEqual(5, soak.frame_counter(b))
        result = run([sample(0, counter=soak.frame_counter(a)), sample(30, counter=soak.frame_counter(b))],
                     duration=30)
        self.assertEqual(["picture"], result["failures"])

    def test_picture_lost(self):
        self.assert_rejected("picture", counter=None)

    def test_silent_output(self):
        self.assert_rejected("audio", audio=False)

    def test_no_audio_signal_is_unknown(self):
        r = run([sample(0), sample(30, audio=None), sample(60)])
        self.assertEqual(("UNKNOWN", "unknown", False), (r["verdict"], r["audio"], r["passed"]))

    def test_video_only(self):
        self.assertTrue(run([sample(0, audio=None), sample(30, audio=None)],
                            mode="video-only", duration=30)["passed"])

    def test_radio(self):
        self.assertTrue(run([sample(t, counter=None) for t in (0, 30, 60)], mode="radio")["passed"])

    def test_silent_radio(self):
        self.assertEqual(["audio"], run([sample(0), sample(30, audio=False)], mode="radio")["failures"])

    def test_stalled_clock(self):
        self.assert_rejected("clock", position=0)

    def test_foreground(self):
        self.assert_rejected("foreground", foreground=False)

    def test_process(self):
        self.assert_rejected("process", same_process=False)

    def test_fatal(self):
        self.assert_rejected("fatal", fatal=True)

    def test_memory_growth(self):
        self.assert_rejected("memory", pss=12000+65537)

    def test_skipped_sample_no_rejoining(self):
        r = run([sample(t) for t in (0, 30, 90, 120)], duration=120)
        self.assertEqual((["gap"], 30, False), (r["failures"], r["lastValidSeconds"], r["passed"]))

    def test_stopped_early(self):
        self.assertEqual("UNKNOWN", run([sample(0), sample(30)])["verdict"])

    def test_empty(self):
        self.assertEqual("UNKNOWN", run([])["verdict"])

    def test_pause_resume(self):
        samples = [sample(0), sample(30)]
        samples += [sample(t, counter=60, position=60000, paused=True, audio=False) for t in (60, 90)]
        samples += [sample(120, counter=60, position=60000), sample(150, counter=90, position=90000)]
        r = run(samples, duration=150, pause=(60, 120))
        self.assertTrue(r["passed"])
        self.assertFalse(r["uninterrupted"])
        self.assertIn("pause", run(samples, duration=150)["failures"])

    def test_api35_owner_precedes_package_with_other_sessions(self):
        first = "  ownerPid=7, ownerUid=2000\n  package=com.torve.app\n  state=PlaybackState {state=PLAYING(3), position=99}\n"
        other = "  ownerPid=8, ownerUid=3000\n  package=com.other\n  state=PlaybackState {state=PAUSED(2), position=2}\n"
        self.assertEqual((False, 99), soak.media_state(first + other, "com.torve.app", 7))
        self.assertEqual((None, None), soak.media_state(first + other, "com.torve.app", 8))
        self.assertEqual((None, None), soak.media_state(first + first, "com.torve.app", 7))

    def test_unrelated_or_ambiguous_session(self):
        text = "package=com.other\nstate=PLAYING(3), position=5000\n"
        self.assertEqual((None, None), soak.media_state(text, "com.torve.app", 7))
        text += "package=com.torve.app\nownerPid=7\nstate=PlaybackState {state=PLAYING(3), position=40}\n"
        self.assertEqual((False, 40), soak.media_state(text, "com.torve.app", 7))
        self.assertEqual((None, None), soak.media_state(text, "com.torve.app", 8))
        self.assertEqual((None, None), soak.media_state(text*2, "com.torve.app", 7))

    def test_probe_timestamp_and_app(self):
        with tempfile.TemporaryDirectory() as d:
            p = Path(d)/"audio.json"
            p.write_text(json.dumps(dict(package="com.torve.app", pid=42, utcMs=100, toneDetected=True)))
            self.assertTrue(soak.audio_measurement(p, "com.torve.app", 42, 110))
            self.assertIsNone(soak.audio_measurement(p, "com.torve.app", 43, 110))
            self.assertIsNone(soak.audio_measurement(p, "com.other", 42, 110))
            self.assertIsNone(soak.audio_measurement(p, "com.torve.app", 42, 3000))

    def test_encoded_marker(self):
        ffmpeg = shutil.which("ffmpeg")
        if not ffmpeg:
            try:
                from imageio_ffmpeg import get_ffmpeg_exe
                ffmpeg = get_ffmpeg_exe()
            except ImportError:
                self.skipTest("FFmpeg not installed")
        with tempfile.TemporaryDirectory() as d:
            video = Path(d)/"marker.mp4"
            soak.create_fixture(video, 4, ffmpeg)
            for i in (0, 1, 2, 3):
                png = subprocess.check_output([ffmpeg, "-loglevel", "error", "-ss", str(i+0.25),
                                               "-i", str(video), "-vframes", "1", "-f", "image2pipe",
                                               "-vcodec", "png", "-"])
                self.assertEqual(i, soak.frame_counter(png))

    def test_real_collector_with_virtual_adb(self):
        with tempfile.TemporaryDirectory() as d:
            args = SimpleNamespace(serial="INERT_SERIAL", package="com.torve.app", output=Path(d),
                                   mode="video", duration=30, interval=30, max_pss_growth_kib=65536,
                                   pause_window=None, audio_sample_file=None)
            now = [0]
            def fake_adb(cmd, **kwargs):
                self.assertEqual(["adb", "-s", args.serial], cmd[:3])
                self.assertNotIn("-c", cmd)
                responses = {
                    "shell dumpsys package com.torve.app": "flags=[ HAS_CODE ]\nversionCode=1\nversionName=1",
                    "shell pidof com.torve.app": "42", "shell date +%s": "1",
                    "shell dumpsys activity activities": "topResumedActivity: com.torve.app/.INERT_PRIVATE",
                    "shell dumpsys meminfo com.torve.app": "TOTAL PSS: 10000",
                    "shell dumpsys media_session": f"package=com.torve.app\nstate=3, position={now[0]*1000}",
                }
                if cmd[3] == "logcat":
                    return SimpleNamespace(stdout=b"INERT_PRIVATE")
                if cmd[3] == "exec-out":
                    return SimpleNamespace(stdout=marker(0, now[0]))
                return SimpleNamespace(stdout=responses[" ".join(cmd[3:])].encode())

            with patch.object(soak.subprocess, "run", fake_adb), \
                    patch.object(soak.time, "monotonic", lambda: now[0]), \
                    patch.object(soak.time, "time", lambda: now[0]), \
                    patch.object(soak.time, "sleep", lambda secs: now.__setitem__(0, now[0]+secs)):
                self.assertEqual(1, soak.collect(args))
            summary = next(args.output.rglob("summary.json"))
            self.assertEqual(["picture"], json.loads(summary.read_text())["failures"])
            for p in args.output.rglob("*"):
                self.assertNotIn("INERT", p.name)
                if p.is_file():
                    self.assertNotIn("INERT", p.read_text())


if __name__ == "__main__":
    unittest.main()
