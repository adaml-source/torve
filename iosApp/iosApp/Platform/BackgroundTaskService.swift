import BackgroundTasks
import Foundation
import shared

/// Registers and manages iOS background tasks for periodic Trakt sync
/// as well as episode notifications and Live TV guide updates.
///
/// Note: Background task identifiers must also be declared in
/// Info.plist under BGTaskSchedulerPermittedIdentifiers.
final class BackgroundTaskService {

    static let traktSyncId = "com.torve.traktSync"
    static let episodeCheckId = "com.torve.episodeCheck"

    static let lineupUpdated = Notification.Name("TorveLineupUpdated")
    static let guideUpdated = Notification.Name("TorveGuideUpdated")
    private static let guideId = "com.torve.liveGuide"
    @MainActor private static var foregroundGuide: Closeable?

    // MARK: - Registration

    /// Registers background task handlers with the system.
    /// Must be called before the app finishes launching (e.g., in
    /// `application(_:didFinishLaunchingWithOptions:)` or the App init).
    static func registerTasks() {
        BGTaskScheduler.shared.register(
            forTaskWithIdentifier: traktSyncId,
            using: nil
        ) { task in
            guard let refreshTask = task as? BGAppRefreshTask else {
                task.setTaskCompleted(success: false)
                return
            }
            handleTraktSync(task: refreshTask)
        }

        BGTaskScheduler.shared.register(
            forTaskWithIdentifier: episodeCheckId,
            using: nil
        ) { task in
            guard let processingTask = task as? BGProcessingTask else {
                task.setTaskCompleted(success: false)
                return
            }
            handleEpisodeCheck(task: processingTask)
        }

        BGTaskScheduler.shared.register(forTaskWithIdentifier: guideId, using: .main) { task in
            guard let guide = task as? BGProcessingTask else {
                task.setTaskCompleted(success: false)
                return
            }
            scheduleGuide()
            let job = AppleViewModels.shared.refreshDueGuides(restoreSession: true, lineupUpdated: publishLineup, updated: publishGuide) { success in
                guide.expirationHandler = nil
                guide.setTaskCompleted(success: success.boolValue)
            }
            guide.expirationHandler = { job.close() }
        }
    }

    // MARK: - Scheduling

    private static func publishLineup(_ playlist: String) {
        NotificationCenter.default.post(name: lineupUpdated, object: playlist)
    }

    private static func publishGuide(_ playlist: String) {
        NotificationCenter.default.post(name: guideUpdated, object: playlist)
    }

    /// Keep an earlier request in place when the user frequently switches apps.
    static func scheduleGuide() {
        BGTaskScheduler.shared.getPendingTaskRequests { requests in
            guard !requests.contains(where: { $0.identifier == guideId }) else { return }
            let request = BGProcessingTaskRequest(identifier: guideId)
            request.requiresNetworkConnectivity = true
            request.requiresExternalPower = false
            request.earliestBeginDate = Date(timeIntervalSinceNow: 60 * 60)
            do { try BGTaskScheduler.shared.submit(request) }
            catch { print("[Live TV] Background scheduling unavailable. Will check on activation.") }
        }
    }

    /// Launch and resume never wait for the guide. The repository checks freshness per playlist.
    @MainActor static func checkGuideWhileActive() {
        guard foregroundGuide == nil else { return }
        foregroundGuide = AppleViewModels.shared.refreshDueGuides(restoreSession: false, lineupUpdated: publishLineup, updated: publishGuide) { _ in
            foregroundGuide = nil
        }
    }


    /// Schedules a background Trakt sync. The system will run this at its
    /// discretion, no sooner than 1 hour from now.
    static func scheduleTraktSync() {
        let request = BGAppRefreshTaskRequest(identifier: traktSyncId)
        request.earliestBeginDate = Date(timeIntervalSinceNow: 3600) // 1 hour
        do {
            try BGTaskScheduler.shared.submit(request)
            print("[BackgroundTasks] Trakt sync scheduled.")
        } catch {
            print("[BackgroundTasks] Failed to schedule Trakt sync: \(error.localizedDescription)")
        }
    }

    /// Schedules a background episode check. The system will run this at its
    /// discretion, no sooner than 6 hours from now. Requires network.
    static func scheduleEpisodeCheck() {
        let request = BGProcessingTaskRequest(identifier: episodeCheckId)
        request.earliestBeginDate = Date(timeIntervalSinceNow: 6 * 3600) // 6 hours
        request.requiresNetworkConnectivity = true
        request.requiresExternalPower = false
        do {
            try BGTaskScheduler.shared.submit(request)
            print("[BackgroundTasks] Episode check scheduled.")
        } catch {
            print("[BackgroundTasks] Failed to schedule episode check: \(error.localizedDescription)")
        }
    }

    // MARK: - Handlers

    /// Performs a Trakt sync in the background: watchlist, history,
    /// progress, and ratings.
    private static func handleTraktSync(task: BGAppRefreshTask) {
        // Re-schedule so it keeps running periodically
        scheduleTraktSync()

        let syncTask = Task {
            do {
                // Access KMP repositories through Koin
                // The iOS app should have a KoinHelper that provides these
                try await performTraktSync()
                task.setTaskCompleted(success: true)
            } catch {
                print("[BackgroundTasks] Trakt sync failed: \(error.localizedDescription)")
                task.setTaskCompleted(success: false)
            }
        }

        // Handle expiration — cancel our work if the system needs resources
        task.expirationHandler = { syncTask.cancel() }
    }

    /// Checks for upcoming episodes and schedules local notifications.
    private static func handleEpisodeCheck(task: BGProcessingTask) {
        // Re-schedule so it keeps running periodically
        scheduleEpisodeCheck()

        let checkTask = Task {
            await SeerrGuestNotifications.shared.check()
            do {
                try await performEpisodeCheck()
                task.setTaskCompleted(success: true)
            } catch {
                print("[BackgroundTasks] Episode check failed: \(error.localizedDescription)")
                task.setTaskCompleted(success: false)
            }
        }

        task.expirationHandler = { checkTask.cancel() }
    }

    // MARK: - Sync Logic

    /// Runs the actual Trakt sync operations. Mirrors TraktSyncWorker.doWork().
    private static func performTraktSync() async throws {
        try Task.checkCancellation()
        _ = try await AppleViewModels.shared.nativeFeatures().syncTrakt()
        try Task.checkCancellation()
    }

    /// Fetches the Trakt calendar and schedules notifications for
    /// episodes airing in the next 24 hours.
    private static func performEpisodeCheck() async throws {
        try Task.checkCancellation()
        let features = AppleViewModels.shared.nativeFeatures(), owner = features.owner()
        let values = try await features.upcomingNotifications()
        try Task.checkCancellation()
        guard owner == features.owner() else { return }
        let formatter = ISO8601DateFormatter()
        let episodes = values.compactMap { entry -> AppleEpisodeReminder? in
            formatter.formatOptions = [.withInternetDateTime, .withFractionalSeconds]
            let withFraction = formatter.date(from: entry.firstAired)
            formatter.formatOptions = [.withInternetDateTime]
            guard let date = withFraction ?? formatter.date(from: entry.firstAired), let id = entry.showTmdbId else { return nil }
            return AppleEpisodeReminder(mediaID: "tmdb:tv:\(id.int32Value)", showTitle: entry.showTitle, season: Int(entry.season), episode: Int(entry.episode), episodeTitle: entry.episodeTitle, airDate: date)
        }
        await EpisodeNotificationService.shared.reconcile(episodes: episodes, owner: owner)
    }

    // MARK: - Cancel

    /// Cancels all pending background tasks.
    static func cancelAll() {
        BGTaskScheduler.shared.cancelAllTaskRequests()
        print("[BackgroundTasks] All background tasks cancelled.")
    }
}
