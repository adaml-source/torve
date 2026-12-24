"""Run from any directory. Requires Python 3 and a Swift 5.9+ toolchain."""
import json, pathlib, re, subprocess, sys, tempfile
root = pathlib.Path(__file__).resolve().parents[2] / "iosApp"
tv = (root/"tvOSApp/TVWelcomeScreen.swift").read_text()
phone = (root/"iosApp/Views/Sync/AppleCompanionScreen.swift").read_text()
settings = (root/"iosApp/Views/SettingsScreen.swift").read_text()
direct = (root/"iosApp/Views/Sync/SyncDevicePickerSheet.swift").read_text()
focus = (root/"tvOSApp/TVFocusPreview.swift").read_text()
failed = total = 0

def check(label, result):
    global failed, total
    total += 1
    failed += int(not result)
    print("PASS" if result else "FAIL", label, flush=True)

steps = ["Settings", "Libraries & extensions", "Live TV & devices", "TV companion"]
check("ON06 settings route", all(s in settings for s in steps) and "Route.companion" in settings)
check("ON06 directions match route", all(s in tv for s in steps) and "Library → TV companion" not in tv)
check("ON06 manual sign-in default", "initialAction: TVCompanionCode.Action = .signIn" in phone)
check("ON06 direct pair retains pairing", "AppleCompanionScreen(initialAction: .pair)" in direct)
check("ON06 explicit choice and confirmation", 'Text("Sign in a TV").tag(' in phone and 'Text("Pair device").tag(' in phone and "entry.action == .signIn" in phone)
check("V15 override scope", 'Toggle("Use on all pages"' in focus)
check("V15 effective Home state shown", "preview.homeSummary" in focus)
locales = sorted((root/"appleShared/Resources").glob("*.lproj/Localizable.strings"))
keys = ["Use on all pages", "Home previews use your row settings.", "Home previews are off.",
        "Live TV & devices", "Sign in a TV", "Pair device", "TV signed in.", "TV sign-in code",
        "Scan TV code", "Scan the QR code or enter the code, then confirm on your phone."]
check("translations in seven languages", len(locales)==7 and all(all(('"' + k + '" = "') in p.read_text() for k in keys) for p in locales))

# Exercise the exact UserDefaults implementation in an isolated suite. Omit SwiftUI
# observation wrappers and the unrelated style API, supplying an inert owner.
store = focus[focus.index('enum TVFocusPreviewSize'):focus.index('    static func rowDefault')]
store = store.replace(': ObservableObject', '').replace('@Published ', '').replace(
    ' = { AppleViewModels.shared.nativeFeatures().owner() }','')+'}\n'
fixture = """
import Foundation
""" + store + """
@main struct Checks {
    @MainActor static func main() {
        let suite = "torve.preview.tests." + UUID().uuidString
        let defaults = UserDefaults(suiteName:suite)!
        defer { defaults.removePersistentDomain(forName: suite) }
        var owner = "profileA"
        let store = TVFocusPreviewStore(defaults: defaults, owner: { owner })
        store.activate()
        precondition(!store.global && store.enabled("page:home", defaultValue:true))
        store.set("page:home",true)
        store.set("page:movies",false)
        store.set("trailers",true)
        store.set("sound",true)
        store.setDelay("8.0")
        store.set("global",true)
        precondition(store.enabled("page:movies"))
        store.set("global",false)
        precondition(!store.enabled("page:movies") && store.enabled("page:home"))
        precondition(store.trailers && store.sound && store.delay == 8.0)
        owner = "profileB"
        store.activate()
        precondition(!store.trailers && !store.sound && store.delay == 2.5)
        store.set("page:home",false)
        owner = "profileA"
        let restored = TVFocusPreviewStore(defaults: defaults, owner: { owner })
        restored.activate()
        precondition(restored.enabled("page:home") && restored.trailers && restored.sound && restored.delay == 8.0)
        // ADDITIONAL
    }
}
"""
storeFile = root/"iosApp/Views/Sync/TVCompanionCode.swift"
if storeFile.exists():
    fixture = fixture.replace('// ADDITIONAL', """
        precondition(restored.homeSummary == "Home previews use your row settings.")
        owner = "profileB"
        precondition(restored.homeSummary == "Home previews are off.")
        var entry = TVCompanionCode()
        entry.value = "abc123"
        precondition(entry.action == .signIn && entry.code == "ABC123")
        entry.choose(.pair)
        precondition(entry.value.isEmpty && entry.code == nil)
        precondition(entry.scan("torve-signin:ABC123") && entry.action == .signIn)
        precondition(entry.scan("torve-pair:123ABC") && entry.action == .pair && entry.code == "123ABC")
        precondition(!entry.scan("other:123ABC") && entry.code == nil)
        precondition(!entry.scan("torve-signin:123ABCextra") && entry.code == nil)
    """)
with tempfile.TemporaryDirectory() as d:
    code = pathlib.Path(d)/"Preview.swift"
    code.write_text(fixture.replace("static let shared = TVFocusPreviewStore()", ""))
    exe = pathlib.Path(d)/"check"
    subprocess.run(["swiftc","-parse-as-library",*sys.argv[1:],code,*([storeFile] if storeFile.exists() else []),"-o",exe],check=True)
    check("V15 isolated store" + (" and ON06 codes" if storeFile.exists() else ""), subprocess.run([exe]).returncode==0)
print("passed",total-failed,"failed",failed,"total",total)
sys.exit(int(failed > 0))
