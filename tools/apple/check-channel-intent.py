"""Compile the live scheduling methods verbatim against tiny local test doubles."""
from hashlib import sha256
from pathlib import Path
import subprocess
import tempfile

root = Path(__file__).resolve().parent
app = root.parents[1] / "iosApp"
ios = app / "iosApp/Platform/iOSPlaybackSession.swift"
panel = app / "iosApp/Views/Player/ApplePlayerLivePanel.swift"
tv = app / "tvOSApp/TVPlaybackSession.swift"
vm = app.parent / "shared/src/commonMain/kotlin/com/torve/presentation/channels/ChannelsViewModel.kt"
for path in (ios, tv, panel, vm):
    print(path.name, sha256(path.read_bytes()).hexdigest(), flush=True)

def section(data, start, end):
    offset = data.index(start)
    return data[offset:data.index(end, offset)]

adjacent = section(vm.read_text(), "fun selectAdjacentChannel(", "fun clearSelectedChannel(")
assert "selectChannel(channel)" in adjacent and "return channel" in adjacent
phone = ios.read_text()
television = tv.read_text()
live_panel = panel.read_text()
template = (root / "channel-intent-fixture.swift.in").read_text()

def methods(text):
    first = "    private var activeLiveRequest:" if "    private var activeLiveRequest:" in text else "    func changeChannel("
    return section(text, first, "    func minimize(")

contents = (template
    .replace("// PHONE STATE", section(phone, "    private var pendingChannel:", "    private var saving"))
    .replace("// PHONE METHODS", methods(phone))
    .replace("// PHONE STOP", section(phone, "    func stop()", "        guard request != nil else { return }") + "        request = nil\n    }")
    .replace("// PANEL", section(live_panel, "    private func tune(", "    private func favorite("))
    .replace("// TV METHODS", methods(television)))


with tempfile.TemporaryDirectory() as work:
    directory = Path(work)
    source = directory / "session.swift"
    source.write_text(contents)
    runner = directory / "probe"
    subprocess.run(["swiftc", "-swift-version", "5", "-parse-as-library", str(source),
                    "-o", str(runner)], check=True)
    raise SystemExit(subprocess.run([str(runner)], timeout=16).returncode)
