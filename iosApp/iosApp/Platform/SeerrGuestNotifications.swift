import Foundation
import UserNotifications
import shared

@MainActor final class SeerrGuestNotifications {
    static let shared = SeerrGuestNotifications()
    nonisolated static let identifierPrefix = "seerr:"
    private var checking = false
    private var lastCheck: (owner: String, date: Date)?

    func requestPermission() async {
        let center = UNUserNotificationCenter.current()
        if (await center.notificationSettings()).authorizationStatus == .notDetermined {
            _ = try? await center.requestAuthorization(options: [.alert, .sound, .badge])
        }
    }

    func check(force: Bool = false) async {
        let features = AppleViewModels.shared.nativeFeatures()
        let owner = features.owner()
        guard !checking, features.canOpenExternalLibrary() else { return }
        if !force, let lastCheck, lastCheck.owner == owner, Date().timeIntervalSince(lastCheck.date) < 60 { return }
        checking = true
        defer { checking = false }
        guard let ready = try? await features.checkSeerrGuestRequests(expectedOwner: owner),
              !Task.isCancelled, owner == features.owner() else { return }
        lastCheck = (owner, Date())
        guard !ready.isEmpty else { return }
        let center = UNUserNotificationCenter.current()
        let status = await center.notificationSettings().authorizationStatus
        guard status == .authorized || status == .provisional else { return }
        for request in ready {
            guard !Task.isCancelled, owner == features.owner(), features.canOpenExternalLibrary() else { return }
            let content = UNMutableNotificationContent()
            content.title = String(localized: "Library request available")
            if let season = request.season {
                content.body = String(localized: "\(request.title), season \(season.int32Value), is now available.")
            } else {
                content.body = String(localized: "\(request.title) is now available.")
            }
            content.sound = .default
            let id = "\(Self.identifierPrefix)\(owner):\(request.key)"
            do {
                try await center.add(UNNotificationRequest(identifier: id, content: content, trigger: nil))
                try await features.acknowledgeSeerrGuestRequest(key: request.key, expectedOwner: owner)
            } catch { continue }
        }
    }
}
