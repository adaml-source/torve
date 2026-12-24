import SwiftUI
import shared

/// Server library playback can start without a catalogue session. Keep the
/// authenticated artwork in memory for exactly the selected identity.
@MainActor final class ServerPauseTitle {
    private static var current: ServerPauseTitle?
    private weak var identity: ApplePlaybackIdentity?
    let item: MediaItem?
    let artwork: PlexLibraryArtwork?
    let scope: String
    private let owner: String
    private init(_ identity: ApplePlaybackIdentity, _ item: MediaItem?, _ artwork: PlexLibraryArtwork?, _ scope: String) {
        self.identity = identity; self.item = item; self.artwork = artwork; self.scope = scope
        owner = AppleViewModels.shared.nativeFeatures().owner()
    }
    static func stage(_ identity: ApplePlaybackIdentity?, item: MediaItem?, artwork: PlexLibraryArtwork?, scope: String) {
        current = identity.map { ServerPauseTitle($0, item, artwork, scope) }
    }
    static func matching(_ identity: ApplePlaybackIdentity?) -> ServerPauseTitle? {
        guard let identity, let active = current, active.identity === identity,
              active.owner == AppleViewModels.shared.nativeFeatures().owner() else { return nil }
        return active
    }
}

/// Playback metadata stays with the retained session. Only the two public
/// title scores may be filled from the same batch used by the catalogue.
private struct PauseTitleRatings: View {
    @ObservedObject private var preferences = ApplePreferencesStore.shared
    let item: MediaItem
    let metadata: String
    let largeText: Bool
    @State private var imdb: Double?
    @State private var critics: Int?

    var body: some View {
        let prefs = preferences.state.ratingPrefs
        let enabled = prefs.showRatingsOnDetailPage ? Set(prefs.enabledProviders.map(\.name)) : Set<String>()
        let showIMDb = enabled.contains("IMDB")
        let showCritics = enabled.contains("ROTTEN_TOMATOES")
        let scores = values(showIMDb: showIMDb, showCritics: showCritics)
        HStack(spacing: 10) {
            if !scores.isEmpty {
                AppleRatingRow(values: scores, compact: true).layoutPriority(1)
            }
            if !metadata.isEmpty {
                Text(metadata).font(AppleTypography.caption.weight(.medium))
                    .foregroundStyle(.white.opacity(0.84)).lineLimit(largeText ? 2 : 1)
            }
        }
        .task(id: enabled) {
            guard let title = AppleIMDbEnrichment.title(item) else { return }
            if showIMDb && !item.hasAppleIMDbScore && imdb == nil {
                let score = await AppleIMDbBatch.shared.score(title)
                guard !Task.isCancelled else { return }
                imdb = score?.imdbScore
            }
            if showCritics && item.ratings?.rottenTomatoesScore == nil && critics == nil {
                let row = await AppleIMDbBatch.shared.detail(title)
                guard !Task.isCancelled else { return }
                critics = row?.critics
            }
        }
    }

    private func values(showIMDb: Bool, showCritics: Bool) -> [AppleRatingValue] {
        var result: [AppleRatingValue] = []
        if showIMDb, let score = item.ratings?.imdbScore?.doubleValue ?? imdb,
           score > 0, score <= 10 {
            result.append(AppleRatingValue(provider: "IMDB", value: score.formatted(.number.precision(.fractionLength(1)))))
        }
        if showCritics, let score = item.ratings?.rottenTomatoesScore?.intValue ?? critics,
           (0...100).contains(score) {
            result.append(AppleRatingValue(provider: "ROTTEN_TOMATOES", value: "\(score)%"))
        }
        return result
    }
}

struct ApplePauseStory: View {
    let title: String
    let token: String?
    let identity: ApplePlaybackIdentity?
    let duration: Double
    let position: Double
    let speed: Double
    @State private var revealOverview = false
    @State private var serverImage = false
    @Environment(\.dynamicTypeSize) private var type
    private var sessions: ApplePlaybackSessions { AppleViewModels.shared.playback() }
    private var remaining: Double {
        guard duration.isFinite, position.isFinite, speed.isFinite, speed > 0 else { return 0 }
        return max(0, (duration - position) / speed)
    }

    private func facts(_ item: MediaItem?) -> String {
        var labels = [String]()
        if let year = item?.year?.intValue, year > 0 { labels.append(String(year)) }
        if let id = token.flatMap({ sessions.identity(token: $0) }) ?? identity,
           let season = id.season?.intValue, let episode = id.episode?.intValue {
            labels.append("S\(season) E\(episode)")
        }
        let minutes = duration.isFinite && duration > 0 && duration < 31_536_000
            ? Int((duration / 60).rounded()) : item?.runtime?.intValue ?? 0
        if minutes > 0 { labels.append(summary(minutes)) }
        if let names = item?.genres.prefix(2).map(\.name), !names.isEmpty {
            labels.append(names.joined(separator: ", "))
        }
        return labels.joined(separator: "  ·  ")
    }

    private func summary(_ minutes: Int) -> String {
        let formatter = DateComponentsFormatter()
        formatter.unitsStyle = .abbreviated
        formatter.allowedUnits = [.hour, .minute]
        return formatter.string(from: Double(minutes) * 60) ?? ""
    }

    var body: some View {
        let server = ServerPauseTitle.matching(identity)
        let item = token.flatMap { sessions.sourceSnapshot(token: $0)?.mediaItem } ?? server?.item
        let plot = token.flatMap { sessions.synopsis(token: $0)?.overview } ?? (identity?.episode == nil ? server?.item?.overview : nil)
        let overview = revealOverview ? plot ?? "" : ""
        let metadata = facts(item)
        GeometryReader { proxy in
            let size = proxy.size
            let compact = size.height < 500
            let inset: CGFloat = compact && size.width > size.height ? 68 : (size.width > 1100 ? 56 : 24)
            let width = max(1, min(size.width - 2 * inset, max(330, size.width * 0.45)))
            let height = max(0, size.height - (size.height > 820 ? 350 : 196))
            ZStack(alignment: .leading) {
                LinearGradient(colors: [.black.opacity(0.88), .black.opacity(0.52), .black.opacity(0.12)],
                               startPoint: .leading, endPoint: .trailing).ignoresSafeArea()
                VStack(alignment: .leading, spacing: compact ? 5 : 14) {
                    if height > 108 {
                        let heading = item?.title ?? identity?.title ?? title
                        ZStack(alignment: .leading) {
                            if !serverImage {
                                AppleMediaTitle(title: heading, logoURL: item?.logoUrl,
                                    maximumWidth: width * 0.82,
                                    mediaID: item?.tmdbId?.stringValue ?? item?.imdbId ?? identity?.tmdbId?.stringValue ?? identity?.imdbId,
                                    mediaType: (item?.type ?? identity?.mediaType) == .series ? "tv" : "movie",
                                    compact: compact, catalogueItem: item)
                            }
                            if let server, let logo = server.artwork {
                                ServerLibraryArtworkView(artwork: logo, scope: server.scope, fit: true,
                                    onImage: { serverImage = $0 != nil })
                                    .frame(width: width * 0.75, height: compact ? 54 : 86)
                            }
                        }
                        .frame(maxHeight: compact ? 54 : 110, alignment: .leading)
                        .accessibilityElement(children: .ignore).accessibilityLabel(heading)
                    }
                    if let item, height > 80 {
                        PauseTitleRatings(item: item, metadata: metadata, largeText: type.isAccessibilitySize)
                            .id([token ?? "", item.type.name, item.id, item.imdbId ?? "", item.tmdbId?.stringValue ?? ""].joined(separator: "|"))
                    } else if !metadata.isEmpty && height > 80 {
                        Text(metadata).font(AppleTypography.caption.weight(.medium))
                            .foregroundStyle(.white.opacity(0.84)).lineLimit(type.isAccessibilitySize ? 2 : 1)
                    }
                    if !overview.isEmpty && !type.isAccessibilitySize && height > 155 {
                        Text(overview).font(AppleTypography.subheadline).lineSpacing(2)
                            .foregroundStyle(.white.opacity(0.9)).lineLimit(compact ? 2 : 3)
                            .truncationMode(.tail)
                    }
                    if remaining > 0, remaining < 31_536_000 {
                        TimelineView(.periodic(from: .now, by: 30)) { tick in
                            let finish = tick.date.addingTimeInterval(remaining)
                            Text("\(summary(Int(ceil(remaining / 60)))) left  ·  Ends at \(finish, style: .time)")
                                .font(AppleTypography.caption.weight(.semibold))
                                .lineLimit(2).foregroundStyle(.white)
                        }.layoutPriority(1)
                    }
                }
                .frame(width: max(0, width), alignment: .leading)
                .frame(maxHeight: height, alignment: .center)
                .padding(.leading, inset).padding(.bottom, compact ? 94 : 115)
                .accessibilityElement(children: .combine)
                .accessibilityIdentifier("player.paused.story")
            }
        }.task(id: token) {
            revealOverview = false
            guard let hidden = try? await AppleViewModels.shared.nativeFeatures().playbackSpoilersHidden(),
                  !Task.isCancelled, token.flatMap({ sessions.identity(token: $0) }) != nil || ServerPauseTitle.matching(identity) != nil else { return }
            revealOverview = !hidden.boolValue
        }
    }
}
