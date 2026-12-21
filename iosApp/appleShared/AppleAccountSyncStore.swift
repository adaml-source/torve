import Foundation
import Combine
import shared

/// One observed restore state for native Apple views; source imports never block browsing.
@MainActor final class AppleAccountSyncStore: ObservableObject {
    static let shared = AppleAccountSyncStore()
    let coordinator = AppleViewModels.shared.accountSession()
    @Published private(set) var progress: RestoreProgress
    @Published private(set) var isSignedIn = false
    private var collector: Closeable?
    private init() {
        progress = coordinator.restoreProgress.value as! RestoreProgress
        collector = FlowCollectorHelper.shared.collect(flow: coordinator.restoreProgress) { [weak self] value in
            Task { @MainActor in
                guard let value = value as? RestoreProgress else { return }
                self?.progress = value
            }
        }
    }
    deinit { collector?.close() }
    var isRunning: Bool { isSignedIn && progress.phase == .running }
    var needsAttention: Bool { isSignedIn && progress.phase == .completedWithErrors }
    func sessionChanged(signedIn: Bool) { isSignedIn = signedIn }
    func retry() { guard isSignedIn, !isRunning else { return }; coordinator.retryAccountRestore() }
}
