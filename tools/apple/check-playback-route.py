"""Run the production Swift health and deferred start paths with deterministic engine inputs.
No entitlement, UI, codec, actual seek, transport or network is exercised.
"""
import os, pathlib, subprocess, sys, tempfile
root = pathlib.Path(__file__).resolve().parents[2]
src = root / 'iosApp/appleShared'
engine = (src / 'ApplePlaybackEngine.swift').read_text()
methods = []
for marker in ('private func observePlaybackHealth()', 'fileprivate func didChangeVLCState(',
               'private func completedSeek(', 'private func waitForVLC(', 'private func resumeVLC(',
               'private func cancelPausedTrackChange()', 'private var seekDecoderFailed:', 'private var waitingForPlexPicture:',
               'func applyBuffer(', 'func applySubtitleAppearance(', 'func retry()'):
    start = engine.index('    '+marker)
    methods.append(engine[start:engine.index('\n    }',start)+6])
# Keep the part of reload() that transfers intent and the saved position to
# the next attempt. The test stops at the entitlement and native I/O boundary.
start = engine.index('        health.reset(', engine.index('    private func reload()'))
end = engine.index('        guard AppleFeatureAccess.allowed',start)
methods.append("""
    var pendingTracks = false
    func update(_ change: (inout Settings) -> Void) { change(&settings) }
    func reload() {
        cancelPausedTrackChange()
        stopping = false; failure = nil; ended = false; buffering = true
""" + engine[start:end] + "    }")
# Exercise the real deferred decoder handoff without importing VLCKit.
start = engine.index('        let player = activeVLC', engine.index('    private func stopEngine()'))
end = engine.index('        playing = false; buffering = false', start)
methods.append("""
    func stopDecoder() {
        let hadDrawable = activeVLC != nil
""" + engine[start:end] + "    }")
code = '\n'.join(methods).replace('os(iOS)', 'PHONE').replace('os(tvOS)', 'TELEVISION')
fixture = pathlib.Path(__file__).with_name('playback-fixture.swift.in').read_text()
# Use only the ordinary movie fallback. Other recovery paths are counted.
start = engine.index('        if recoverSeek() { return }', engine.index('    private func recover()'))
end = engine.index('        recoverSource(automatic:', start)
assert fixture.count('        // MOVIE BACKUP') == 1
fixture = fixture.replace('        // MOVIE BACKUP', engine[start:end])
errors = 0
with tempfile.TemporaryDirectory() as d:
    probe = pathlib.Path(d) / 'Probe.swift'
    probe.write_text(fixture.replace('// ENGINE UNDER TEST',code))
    for variant in ('PHONE','TELEVISION'):
        print(variant,flush=True)
        executable = pathlib.Path(d) / 'probe'
        subprocess.run(['swiftc','-swift-version','5','-D', variant, *sys.argv[1:],
                        src/'ApplePlaybackHealth.swift', probe, '-o', executable],check=True)
        errors += subprocess.run([executable]).returncode != 0
sys.exit(int(errors>0))
