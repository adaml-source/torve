"""Guard Android event wiring that pure coordinator tests cannot observe."""
from pathlib import Path
import unittest

root = Path(__file__).resolve().parents[1]
src = root / "androidApp/src"
suffix = "kotlin/com/torve/android"
main = src / "main" / suffix
shared = root / "shared/src/commonMain/kotlin/com/torve/presentation"
engine = (main / "player/ExoPlayerEngine.kt").read_text(encoding="utf-8")
ui = (main / "ui/player/PlayerScreen.kt").read_text(encoding="utf-8")
live = (src / "tv" / suffix / "tv/screens/TvLivePlayerScreen.kt").read_text(encoding="utf-8")


class PlayerBoundaries(unittest.TestCase):
    def assertAbsent(self, text, *unsafe):
        for token in unsafe:
            self.assertFalse(token in text, token)

    def test_E01_only_rendered_video_and_playout_confirm(self):
        self.assertEqual(engine.count("liveTuneStateMachine.onVideoReady("), 1)
        self.assertEqual(engine.count("liveTuneStateMachine.onAudioReady("), 1)
        self.assertIn("onVideoReady(", engine.split("override fun onRenderedFirstFrame(")[1].split("override fun")[0])
        self.assertAbsent(ui, "state.isVideoReady || state.isAudioReady",
                          "firstFrameAtMs == 0L && state.isPlaying && !state.isBuffering)")

    def test_E02_alternate_and_retry(self):
        code = engine.split("override fun onPlayerError(")[1].split("override fun onTracksChanged(")[0]
        self.assertLess(code.index("onCodecError"), code.index("onLiveAudioCompatibilityFailure == null"))
        self.assertAbsent(ui.split("fun recoverFromPlaybackFailure(")[1].split("BackHandler")[0],
                          "stopAndExitPlayer()", "delay(")

    def test_E03_seek_failure_and_deadline(self):
        self.assertAbsent(ui, "Ignoring transient playback error during seek suppression window")
        self.assertTrue("postDelayed(outputWatchdog" in engine)

    def test_E04_rebuild_rebinds(self):
        code = engine.split("private fun rebuildPlayerForAudioProfile")[1].split("fun setLivePlaybackContext")[0]
        for token in ("activeInput", "playbackParameters", "volume", "trackSelectionParameters"):
            self.assertTrue(token in code, token)
        self.assertAbsent(ui, "val mediaSession = remember(engine)")

    def test_E06_no_forced_resume_or_advance_on_idle(self):
        self.assertAbsent(engine.split("private fun restartPlaybackAfterAudioFallback")[1].split("private fun")[0],
                          "playWhenReady = true")
        self.assertAbsent(ui, "if (state.isIdle && !state.isBuffering && completionDetected")
        self.assertTrue("appliedBufferDurationMs" in engine.split("private fun play(url:")[1])

    def test_E07_preview_uses_primary_request_and_stops(self):
        code = live.split("DisposableEffect(multiviewEngine")[1].split("fun toggleMultiview")[0]
        self.assertTrue("toLivePlaybackRequest" in code and "setNextRequestHeaders" in code)
        self.assertTrue("multiviewChannel = null" in live.split("fun stopForBackground")[1].split("fun resumeFromBackground")[0])

    def test_M01_error_surface_never_receives_locator(self):
        self.assertAbsent(ui.split("private fun PlaybackErrorOverlay(")[1].split("private fun TvPlaybackErrorBanner")[0],
                          "currentUrl", "val msg = message ?:")
        self.assertAbsent(engine, "it.onError(error.message", "causeChain.take(")

    def test_M02_failed_engine_cannot_be_retained(self):
        self.assertTrue("canRetain" in ui.split("fun requestExitPlayer()")[1].split("fun stopAndExitPlayer")[0])
        self.assertTrue("canRetain" in live.split("fun minimizePlayback()")[1].split("fun retuneAfterBackgroundResume")[0])

    def test_A05_saved_profiles_and_mpv_headers(self):
        for file in ("MPVPlayerEngine.kt", "LiveAudioCompatibilityStore.kt", "LiveTvPlaybackProfileStore.kt"):
            source = (main / "player" / file).read_text(encoding="utf-8")
            self.assertAbsent(source, "channel=${playbackContext.displayName}", "channel=${currentPlaybackContext",
                              "mpv property $name=$value", "reason=${failureHint.lastFailureReason",
                              "reason=${merged.lastFailureReason")

    def test_A05_sensitive_diagnostics(self):
        detail = (shared / "detail/DetailViewModel.kt").read_text(encoding="utf-8")
        channels = (shared / "channels/ChannelsViewModel.kt").read_text(encoding="utf-8")
        self.assertAbsent(detail, "keyLen=", "apiKeySummary(", "provider=$provider", "enrichRatings done id=",
                          "addons.map { \"${it.manifest.name}")
        self.assertAbsent(channels, "restoredChannel=${prep.restoredChannel?.name", "savedId=$savedChannelId",
                          "error=$message", "playlistId=$playlistId")
        self.assertAbsent(engine + live + ui, "channel=${currentPlaybackContext", "channel=${watchedChannel",
                          "channel=${channel.name}", "key=$key reason=", "message.take(120)")


if __name__ == "__main__":
    unittest.main()
