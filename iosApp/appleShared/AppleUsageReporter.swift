import Foundation
import UIKit
import shared

/// Records visible app time for the signed-in account. Anonymous browsing is not recorded.
@MainActor final class AppleUsageReporter {
    static let shared = AppleUsageReporter()
    static var playbackActive = false
    private var visible = false
    private var owner: UUID?
    private var sessionID = UUID()
    private var sequence = 0
    private var foreground: Int64 = 0
    private var playback: Int64 = 0
    private var previous = ProcessInfo.processInfo.systemUptime
    private var ticks = 0
    private var timer: Timer?
    private let network = URLSession(configuration: .ephemeral, delegate: AppleSubscriptionRedirectPolicy(), delegateQueue: nil)

    private init() {
        timer = Timer.scheduledTimer(withTimeInterval: 1, repeats: true) { [weak self] _ in
            Task { @MainActor in self?.tick() }
        }
    }

    func setVisible(_ value: Bool) {
        tick()
        guard visible != value else { return }
        if visible && !value { upload() }
        visible = value
        previous = ProcessInfo.processInfo.systemUptime
        if value { resetSession(); upload() }
    }

    private func resetSession() {
        owner = StoreKitManager.shared.accountID
        sessionID = UUID(); sequence = 0; foreground = 0; playback = 0; ticks = 0
    }

    private func tick() {
        let now = ProcessInfo.processInfo.systemUptime
        defer { previous = now }
        guard visible else { return }
        if owner != StoreKitManager.shared.accountID { resetSession(); upload(); return }
        guard owner != nil else { return }
        // Long suspended intervals must not be reported as foreground use.
        let elapsed = Int64(max(0, min(5, now - previous)) * 1000)
        foreground += elapsed
        if Self.playbackActive { playback += elapsed }
        ticks += 1
        if ticks >= 30 { ticks = 0; upload() }
    }

    private func upload() {
        guard let owner else { return }
        #if os(tvOS)
        let platform = "tvos"
        #else
        let platform = UIDevice.current.userInterfaceIdiom == .pad ? "ipados" : "ios"
        #endif
        let data: [String: Any] = ["apple_device_id": StoreKitManager.shared.deviceID.uuidString, "platform": platform,
            "session_id": sessionID.uuidString, "sequence": sequence, "foreground_ms": foreground, "playback_ms": playback,
            "manufacturer": "Apple", "device_model": UIDevice.current.model,
            "os_version": UIDevice.current.systemName + " " + UIDevice.current.systemVersion,
            "app_version": Bundle.main.object(forInfoDictionaryKey: "CFBundleShortVersionString") as? String ?? "",
            "app_build": Bundle.main.object(forInfoDictionaryKey: "CFBundleVersion") as? String ?? ""]
        sequence += 1
        Task {
            guard let token = try? await AppleViewModels.shared.auth().getValidAccessToken(), owner == StoreKitManager.shared.accountID else { return }
            var request = URLRequest(url: URL(string: "https://api.torve.app/me/device-activity")!)
            request.httpMethod = "POST"; request.timeoutInterval = 15
            request.setValue("Bearer " + token, forHTTPHeaderField: "Authorization")
            request.setValue("application/json", forHTTPHeaderField: "Content-Type")
            request.httpBody = try? JSONSerialization.data(withJSONObject: data)
            _ = try? await network.data(for: request)
        }
    }
}
