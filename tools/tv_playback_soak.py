"""Read-only TV soak for a dedicated release device (Python 3.10+, Pillow).

Create controlled video with FFmpeg using
    python tools/tv_playback_soak.py --fixture sample.mp4 --duration 14500
Play it fullscreen at 1x, 16:9 without cropping. Start the collector only once
playback is established. Radio requires a continuous audio fixture instead.
The marker and its inverse represent media seconds modulo 256. Changing
controls elsewhere on screen cannot certify a new frame.

For required sound use -AudioSampleFile pointing at a trusted independent
output monitor's latest JSON measurement, atomically replaced at least once
per second. Example using inert fields
    {"package":"com.torve.app","pid":123,"utcMs":1000,"toneDetected":true}
The monitor must detect the fixture tone on the app's output, not merely
an audio session. A missing, stale or unattributed measurement is unknown,
which cannot pass. No audio, screenshots or raw device logs are retained.
-PauseWindow 60:120 authorizes a deliberate pause at the specified elapsed
seconds. That is a pause/resume test and cannot certify continuous playback.
"""
import argparse
from dataclasses import dataclass
import io
import json
from pathlib import Path
import re
import subprocess
import time
import uuid

from PIL import Image, ImageStat


def create_fixture(output, seconds, ffmpeg="ffmpeg"):
    filters = []
    for bit in range(8):
        x = 160 + bit * 40
        for row in range(2):
            box = f"drawbox=x={x}:y={140 + row * 40}:w=40:h=40:t=fill"
            filters += [f"{box}:c=black",
                        f"{box}:c=white:enable='eq(mod(floor(t/{2**bit}),2),{1-row})'"]
    subprocess.run([ffmpeg, "-nostdin", "-n", "-loglevel", "error", "-f", "lavfi",
                    "-i", "testsrc2=s=640x360:r=10", "-f", "lavfi", "-i", "sine=frequency=440",
                    "-vf", ",".join(filters), "-t", str(seconds), "-c:v", "libx264",
                    "-preset", "veryfast", "-c:a", "aac", str(output)], check=True)


def frame_counter(png):
    with Image.open(io.BytesIO(png)) as image:
        gray = image.convert("L").resize((640, 360))
    def tile(x, y):
        level = ImageStat.Stat(gray.crop((x-8, y-8, x+8, y+8))).mean[0]
        return 1 if level > 210 else 0 if level < 45 else None
    counter = 0
    for bit in range(8):
        x = 180 + bit * 40
        value = tile(x, 160)
        if value is None or tile(x, 200) != 1 - value:
            return None
        counter |= value << bit
    return counter


def audio_measurement(path, package, pid, now_ms):
    if path:
        try:
            a = json.loads(path.read_bytes())
            if (a["package"] == package and a["pid"] == pid and
                    0 <= now_ms - a["utcMs"] <= 2000 and type(a["toneDetected"]) is bool):
                return a["toneDetected"]
        except (OSError, ValueError, KeyError, TypeError):
            pass
    return None


def media_state(dump, package, pid):
    # Reject multiple active sessions instead of taking the first player's clock.
    matches = []
    # API 35 places the owner immediately before its package. Splitting on
    # package first would associate the following session's PID with this one.
    dump = re.sub(r"(?m)^([ \t]*ownerPid=[^\n]*\n)([ \t]*package=[^\n]*\n)", r"\2\1", dump)
    for block in re.split(r"(?m)^\s*package=", dump)[1:]:
        if block.splitlines()[0].strip() != package:
            continue
        owner = re.search(r"\bownerPid=(\d+)", block)
        if owner and int(owner[1]) != pid:
            continue
        state = re.search(r"\bstate=(?:PLAYING\(3\)|PAUSED\(2\)|[23]),\s*position=(\d+)", block)
        if state:
            matches.append(("2" in state[0].split(",")[0], int(state[1])))
    return matches[0] if len(matches) == 1 else (None, None)


@dataclass(frozen=True)
class Sample:
    elapsed: float
    same_process: bool
    foreground: bool
    fatal: bool
    pss: int | None
    paused: bool | None
    position: int | None
    counter: int | None
    audio: bool | None


class Monitor:
    def __init__(self, mode, interval, duration, max_growth, pause=None):
        self.mode, self.interval, self.duration = mode, interval, duration
        self.max_growth, self.pause = max_growth, pause
        self.failures, self.unknown = set(), set()
        self.previous = None
        self.count = self.advances = self.pauses = self.resumed = 0
        self.last_valid = self.peak_growth = self.max_gap = 0

    def observe(self, sample):
        s, prev = sample, self.previous
        self.count += 1
        if not s.same_process:
            self.failures.add("process")
        if not s.foreground:
            self.failures.add("foreground")
        if s.fatal:
            self.failures.add("fatal")
        if not prev:
            self.start, self.base_pss = s.elapsed, s.pss
        if s.pss is None or self.base_pss is None:
            self.unknown.add("memory")
        else:
            self.peak_growth = max(self.peak_growth, s.pss - self.base_pss)
            if self.peak_growth > self.max_growth:
                self.failures.add("memory")
        expected_pause = bool(self.pause and self.pause[0] <= s.elapsed < self.pause[1])
        if s.paused is None or s.position is None:
            self.unknown.add("media")
        elif s.paused != expected_pause:
            self.failures.add("pause")
        if self.mode != "radio" and s.counter is None:
            self.failures.add("picture")
        if self.mode != "video-only" and not expected_pause:
            if s.audio is None:
                self.unknown.add("audio")
            elif not s.audio:
                self.failures.add("audio")
        if prev:
            gap = s.elapsed - prev.elapsed
            self.max_gap = max(self.max_gap, gap)
            if not 0 < gap <= self.interval * 1.5:
                self.failures.add("gap")
            if s.paused == prev.paused and s.position is not None and prev.position is not None:
                progress = (s.position - prev.position) / 1000
                if s.paused:
                    self.pauses += 1
                    if abs(progress) > 0.25 or s.counter != prev.counter or s.audio is True:
                        self.failures.add("pause")
                else:
                    self.advances += 1
                    if self.pauses:
                        self.resumed += 1
                    if progress <= 0 or abs(progress - gap) > max(1.5, gap * 0.1):
                        self.failures.add("clock")
                    if self.mode != "radio" and s.counter is not None and prev.counter is not None:
                        frames = (s.counter - prev.counter) % 256
                        if frames == 0 or abs(frames - gap) > max(1.5, gap * 0.1):
                            self.failures.add("picture")
        if not self.failures and not self.unknown:
            self.last_valid = s.elapsed - self.start
        self.previous = s

    def summary(self):
        elapsed = self.previous.elapsed - self.start if self.previous else 0
        incomplete = elapsed < self.duration or not self.advances or (self.pause and not self.resumed)
        verdict = "FAIL" if self.failures else "UNKNOWN" if self.unknown or incomplete else "PASS"
        audio = ("not-required" if self.mode == "video-only" else "silent" if "audio" in self.failures
                 else "unknown" if "audio" in self.unknown or not self.count else "detected")
        return dict(verdict=verdict, passed=verdict == "PASS", mode=self.mode,
                    uninterrupted=verdict == "PASS" and not self.pause, audio=audio,
                    failures=sorted(self.failures), unknown=sorted(self.unknown), sampleCount=self.count,
                    elapsedSeconds=elapsed, requestedDurationSeconds=self.duration,
                    lastValidSeconds=self.last_valid, maxGapSeconds=self.max_gap,
                    peakGrowthKiB=self.peak_growth, maxGrowthKiB=self.max_growth)


def collect(options):
    pkg = options.package

    def adb(*args, binary=False):
        data = subprocess.run(["adb", "-s", options.serial, *args], check=True,
                              stdout=subprocess.PIPE, stderr=subprocess.DEVNULL, timeout=12).stdout
        return data if binary else data.decode(errors="replace").strip()

    package = adb("shell", "dumpsys", "package", pkg)
    flags = re.search(r"(?m)^\s*flags=\[([^\]]*)\]", package)
    version = re.search(r"(?m)^\s*versionCode=(\d+)", package)
    if (not flags or re.search(r"\b(DEBUGGABLE|TEST_ONLY)\b", flags[1]) or not version
            or not re.search(r"(?m)^\s*versionName=\S+", package)):
        raise ValueError("unverified release")
    pid = int(adb("shell", "pidof", pkg))
    # Start at the device's current time. Never clear or archive the log buffer.
    since = str(int(adb("shell", "date", "+%s"))) + ".000"
    report = options.output / uuid.uuid4().hex
    report.mkdir(parents=True)
    monitor = Monitor(options.mode, options.interval, options.duration,
                      options.max_pss_growth_kib, options.pause_window)
    start, wall = time.monotonic(), time.time()
    try:
        while True:
            same = adb("shell", "pidof", pkg) == str(pid)
            activity = adb("shell", "dumpsys", "activity", "activities")
            fg = re.search(r"(?:mResumedActivity|topResumedActivity).*\s" + re.escape(pkg) + "/", activity)
            mem = re.search(r"(?m)^\s*TOTAL(?:\s+PSS)?:\s*(\d+)", adb("shell", "dumpsys", "meminfo", pkg))
            crash = re.search(r"FATAL EXCEPTION|Fatal signal|OutOfMemoryError",
                              adb("logcat", "-d", "-v", "brief", "-T", since, f"--pid={pid}"))
            anr = re.search(r"(?:ANR in |am_(?:crash|anr).*)" + re.escape(pkg) + r"\b",
                            adb("logcat", "-d", "-v", "brief", "-T", since, "-s",
                                "ActivityManager:E", "am_crash:I", "am_anr:I"))
            paused, position = media_state(adb("shell", "dumpsys", "media_session"), pkg, pid)
            counter = None if options.mode == "radio" else frame_counter(adb("exec-out", "screencap", "-p", binary=True))
            audio = None if options.mode == "video-only" else audio_measurement(
                options.audio_sample_file, pkg, pid, time.time() * 1000)
            elapsed = time.monotonic() - start
            if abs((time.time() - wall) - elapsed) > 2:
                monitor.failures.add("clock-discontinuity")
            monitor.observe(Sample(elapsed, same, bool(fg), bool(crash or anr),
                                   int(mem[1]) if mem else None, paused, position, counter, audio))
            with (report / "samples.jsonl").open("a", encoding="utf-8") as file:
                print(json.dumps({**vars(monitor.previous), "elapsed": round(elapsed, 2)}), file=file)
            if monitor.failures or elapsed - monitor.start >= options.duration:
                break
            # One deadline at a time. Never catch up or combine interrupted sessions.
            time.sleep(max(0, monitor.start + monitor.count * options.interval - (time.monotonic() - start)))
    except (OSError, ValueError, subprocess.SubprocessError, KeyboardInterrupt):
        monitor.failures.add("instrumentation")
    summary = dict(**monitor.summary(), versionCode=int(version[1]), package=pkg)
    (report / "summary.json").write_text(json.dumps(summary, indent=2), encoding="utf-8")
    print("TV soak", report.name, summary["verdict"], "samples", monitor.count)
    return {"PASS": 0, "FAIL": 1, "UNKNOWN": 2}[summary["verdict"]]


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--fixture", type=Path)
    parser.add_argument("--duration", type=int, default=7200)
    parser.add_argument("--interval", type=int, default=30)
    parser.add_argument("--max-pss-growth-kib", type=int, default=65536)
    parser.add_argument("--package", choices=("com.torve.app", "com.torve.app.amazon"), default="com.torve.app.amazon")
    parser.add_argument("--output", type=Path, default=Path("build/reports/tv-soak"))
    parser.add_argument("--serial")
    parser.add_argument("--audio-sample-file", type=Path)
    parser.add_argument("--mode", choices=("video", "radio", "video-only"), default="video")
    parser.add_argument("--pause-window")
    args = parser.parse_args()
    if args.pause_window:
        if not re.fullmatch(r"\d+:\d+", args.pause_window):
            parser.error("Use elapsed seconds start:end")
        args.pause_window = tuple(map(int, args.pause_window.split(":")))
        if not 0 < args.pause_window[0] < args.pause_window[1] < args.duration:
            parser.error("Pause must begin and end during the run")
    if not 3 <= args.interval <= 60 or args.duration <= 0 or args.max_pss_growth_kib <= 0:
        parser.error("Invalid timing or memory limit")
    if args.fixture:
        create_fixture(args.fixture, args.duration)
    elif not args.serial:
        parser.error("Specify a dedicated serial or --fixture")
    else:
        try:
            raise SystemExit(collect(args))
        except (OSError, ValueError, subprocess.SubprocessError):
            parser.exit(2, "Unverified release package, foreground process or device connection.\n")
