import SwiftUI
import UIKit

extension Notification.Name {
    static let torvePlaybackProgressSaved = Notification.Name("TorvePlaybackProgressSaved")
}

@MainActor final class ApplePlaybackPresentation: ObservableObject {
    @Published var orientationLocked = false
    #if os(iOS)
    static var supportedOrientations: UIInterfaceOrientationMask = .allButUpsideDown
    private var originalIdleState: Bool?
    private var originalOrientation: UIInterfaceOrientation?
    private var scene: UIWindowScene? {
        UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first { $0.activationState == .foregroundActive }
    }
    func start() {
        guard originalIdleState == nil else { return }
        originalIdleState = UIApplication.shared.isIdleTimerDisabled
        originalOrientation = scene?.interfaceOrientation
        UIApplication.shared.isIdleTimerDisabled = true
    }
    func rotate() {
        guard let scene else { return }
        let mask: UIInterfaceOrientationMask = scene.interfaceOrientation.isLandscape ? .portrait : .landscapeRight
        request(mask)
    }
    func fullscreenOrientation(_ landscape: Bool) {
        request(landscape ? .landscapeRight : .portrait)
    }
    func toggleOrientationLock() {
        orientationLocked.toggle()
        if orientationLocked, let scene {
            Self.supportedOrientations = scene.interfaceOrientation.isLandscape ? .landscape : .portrait
        } else { Self.supportedOrientations = .allButUpsideDown }
        updateControllers()
    }
    func stop() {
        if let originalIdleState { UIApplication.shared.isIdleTimerDisabled = originalIdleState }
        originalIdleState = nil; orientationLocked = false
        if let originalOrientation { request(originalOrientation.isLandscape ? .landscape : .portrait) }
        Self.supportedOrientations = .allButUpsideDown; updateControllers()
    }
    private func request(_ mask: UIInterfaceOrientationMask) {
        // Geometry preferences choose the orientation from the supported mask.
        // Keep automatic rotation available unless the user explicitly locks it;
        // changing that mask on a timer can interrupt the rotation transition.
        Self.supportedOrientations = orientationLocked ? mask : .allButUpsideDown
        updateControllers()
        scene?.requestGeometryUpdate(.iOS(interfaceOrientations: mask))
    }
    private func updateControllers() {
        scene?.windows.forEach { window in
            window.rootViewController?.setNeedsUpdateOfSupportedInterfaceOrientations()
            window.rootViewController?.presentedViewController?.setNeedsUpdateOfSupportedInterfaceOrientations()
            if #available(iOS 26.0, *), window.traitCollection.userInterfaceIdiom == .pad {
                var presented = window.rootViewController
                while let next = presented?.presentedViewController { presented = next }
                presented?.setNeedsUpdateOfPrefersInterfaceOrientationLocked()
            }
        }
    }
    #else
    func start() { }
    func stop() { }
    #endif
}
