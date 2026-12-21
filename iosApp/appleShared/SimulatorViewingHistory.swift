#if DEBUG && targetEnvironment(simulator)
import Foundation
import shared

/// This fixture only runs in the isolated review accounts. Artwork lives on the simulator host.
enum SimulatorViewingHistory {
    static let enabled = ProcessInfo.processInfo.arguments.contains("--torve-queue-review")
    static var page: String {
        ProcessInfo.processInfo.arguments.first { $0.hasPrefix("--queue-page=") }?.components(separatedBy: "=").last ?? "home"
    }

    @MainActor static var metadata: MediaItem? {
        guard enabled, let argument = ProcessInfo.processInfo.arguments.first(where: { $0.hasPrefix("--episode-sample=") }),
              let data = Data(base64Encoded: String(argument.dropFirst("--episode-sample=".count))),
              let json = String(data: data, encoding: .utf8) else { return nil }
        return AppleCatalogueDetail.shared.decodeCached(value: json)
    }

    @MainActor static func prepare() async throws {
        guard enabled, let account = try await AppleViewModels.shared.auth().getAuthenticatedUser(),
              ["native-continue-watching-review", "native-tvos-catchup-review"].contains(account.id) else { return }
        let repository = KoinViewModelFactory.resolve(WatchProgressRepository.self, name: "WatchProgressRepository")
        guard !ProcessInfo.processInfo.arguments.contains("--empty-queue") else { return }
        let rows: [(String, String, Int64, Int64, Int32?)] = [
            ("Talent", "A Talent for Murder", 42, 94, nil),
            ("Vienna", "Vienna Game", 27, 43, 3),
            ("Stars", "Guarding Stars", 40, 98, nil),
            ("Gordon", "Gordon", 14, 50, 6),
            ("Avengers", "Avengers: Doomsday", 74, 146, nil),
            ("Spring", "Spring", 3, 8, nil),
            ("Charge", "Charge", 2, 4, nil)
        ]
        let now = Int64(Date().timeIntervalSince1970 * 1000)
        let host = "http://127.0.0.1:18691/"
        if let argument = ProcessInfo.processInfo.arguments.first(where: { $0.hasPrefix("--episode-sample=") }),
           let data = Data(base64Encoded: String(argument.dropFirst("--episode-sample=".count))),
           let json = String(data: data, encoding: .utf8),
           let sample = AppleCatalogueDetail.shared.decodeCached(value: json), sample.type == .series {
            let progress = WatchProgress(mediaId: sample.id, mediaType: .series, title: sample.title,
                posterUrl: sample.posterUrl, backdropUrl: sample.backdropUrl,
                positionMs: 1_692_000, durationMs: 3_600_000,
                seasonNumber: KotlinInt(int: 2), episodeNumber: KotlinInt(int: 7),
                showTitle: sample.title, updatedAt: now + 1_000,
                isContentPlaceholder: false, verifiedWatched: nil)
            try await repository.saveBookmark(progress: progress)
            if ProcessInfo.processInfo.arguments.contains("--only-episode") { return }
        }
        for (index, row) in rows.enumerated().reversed() {
            let (key, title, position, duration, episode) = row
            let progress = WatchProgress(mediaId: "local-review-" + key, mediaType: episode == nil ? .movie : .series,
                title: title, posterUrl: host + "p" + key + ".jpg", backdropUrl: host + "b" + key + ".jpg",
                positionMs: position * 60000, durationMs: duration * 60000,
                seasonNumber: episode == nil ? nil : KotlinInt(int: 1), episodeNumber: episode.map { KotlinInt(int: $0) },
                showTitle: episode == nil ? nil : title, updatedAt: now - Int64(index * 60000),
                isContentPlaceholder: false, verifiedWatched: nil)
            try await repository.saveBookmark(progress: progress)
            try await Task.sleep(for: .milliseconds(5))
        }
    }
}
#endif
