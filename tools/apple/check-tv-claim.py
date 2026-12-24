"""Exercise the production phone claim code with isolated async service responses."""
from pathlib import Path
import subprocess, sys, tempfile
source = Path(__file__).resolve().parents[2]/'iosApp/iosApp/Platform/iOSSyncCoordinator.swift'
text = source.read_text()
claims = text.split('// MARK: - Pairing')[1].split('    func clearError()')[0]
normalize = text[text.index('    private func normalizePairingCode'):text.index('    private func generatePairingCode')]
# Retain a handle solely so the test can wait for asynchronous claim completion.
claims = claims.replace('Task {', 'scheduled += 1; task = Task {')
swift = """
import Foundation
struct State {
    var isAuthenticated = true, claimingTVCode = false
    var pairingStatus: String?, error: String?
}
@MainActor final class Service {
    var result = "claimed"
    var calls: [Bool] = []
    func claimPair(code: String, signIn: Bool) async throws -> String {
        calls.append(signIn)
        if result == "failed" { throw CancellationError() }
        return result
    }
}
@MainActor final class Context {
    let features = Service()
    var state = State(), accountGeneration = UUID()
    var scheduled = 0, refreshes = 0
    var task: Task<Void, Never>?
    func loadDevices() async { refreshes += 1 }
""" + claims + normalize + """
}
@main struct Claims {
    @MainActor static func main() async {
        var errors = 0, count = 0
        func check(_ label: String, _ pass: Bool) {
            print(pass ? "PASS" : "FAIL",label)
            if !pass { errors += 1 }
            count += 1
        }
        let signIn = Context()
        signIn.signInTV("ABC123")
        signIn.signInTV("ABC123")
        await signIn.task?.value
        check("one claim on double confirm", signIn.scheduled == 1 && signIn.features.calls == [true] && signIn.refreshes == 1)
        check("confirmation reported", signIn.state.pairingStatus != nil && signIn.state.error == nil && !signIn.state.claimingTVCode)
        signIn.features.result = "failed"
        signIn.signInTV("ABC123")
        await signIn.task?.value
        check("failure clears former success", signIn.state.error != nil && signIn.state.pairingStatus == nil)
        let pair = Context()
        pair.features.result = "active"
        pair.claimPairingCode("ABC123")
        await pair.task?.value
        check("pairing stays separate", pair.features.calls == [false] && pair.state.pairingStatus != nil && pair.refreshes == 1)
        let expired = Context()
        expired.features.result = "expired"
        expired.signInTV("ABC123")
        await expired.task?.value
        check("expired response rejected", expired.state.pairingStatus == nil && expired.state.error != nil && expired.refreshes == 0)
        let switched = Context()
        switched.signInTV("ABC123")
        switched.accountGeneration = UUID()
        switched.state = State()
        await switched.task?.value
        check("old owner cannot publish", switched.state.pairingStatus == nil && switched.state.error == nil && switched.refreshes == 0)
        check("owner changed before request", switched.features.calls.isEmpty)
        let signedOut = Context()
        signedOut.state.isAuthenticated = false
        signedOut.signInTV("ABC123")
        check("signed out blocks confirmation", signedOut.scheduled == 0 && signedOut.state.error != nil)
        print("passed",count-errors,"failed",errors,"total",count)
        if errors != 0 { exit(1) }
    }
}
"""
with tempfile.TemporaryDirectory() as d:
    code=Path(d)/'Claim.swift'
    code.write_text(swift)
    exe=Path(d)/'check'
    subprocess.run(['swiftc','-parse-as-library',*sys.argv[1:],code,'-o',exe],check=True)
    sys.exit(subprocess.run([exe]).returncode)
