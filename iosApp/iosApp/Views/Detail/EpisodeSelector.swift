import SwiftUI
import shared

struct EpisodeSelector: View {
    @ObservedObject var wrapper: DetailViewModelWrapper
    let onOpenSources: (Int32, Int32) -> Void
    var plexAvailable = false
    var plexConfigured = false
    var plexLookup: DetailPlexLookup?
    var showJellyfinAvailability = false
    var embyAvailability: EmbyAvailability? = nil
    var isDownloaded: (Int32, Int32) -> Bool = { _, _ in false }
    var onWatchEpisode: (Int32, Int32) -> Void = { _, _ in }
    @Environment(\.locale) private var locale
    @State private var verifiedEpisodes: (query: SeasonQuery, episodes: [Int32: DetailPlexStatus])?

    private struct SeasonQuery: Equatable {
        let lookupKey: String
        let season: Int32
        let episodeNumbers: [Int32]
    }

    private var seasonQuery: SeasonQuery? {
        guard let lookup = plexLookup, lookup.match != nil,
              let season = wrapper.state.seasonDetail, season.seasonNumber == wrapper.state.selectedSeason,
              !season.episodes.isEmpty else { return nil }
        return SeasonQuery(lookupKey: lookup.key, season: season.seasonNumber,
                           episodeNumbers: season.episodes.map(\.episodeNumber))
    }

    private func loadPlexEpisodes(_ query: SeasonQuery?) async {
        verifiedEpisodes = nil
        guard let query, let match = plexLookup?.match, let item = wrapper.state.mediaItem else { return }
        let features = AppleViewModels.shared.nativeFeatures()
        let owner = features.owner()
        do {
            let results = try await features.plexSeasonAvailability(item: item, match: match, season: query.season,
                episodeNumbers: query.episodeNumbers.map { KotlinInt(value: $0) })
            guard !Task.isCancelled, owner == features.owner(), features.canOpenExternalLibrary() else { return }
            let episodes = Dictionary(uniqueKeysWithValues: results.map { episode in
                (episode.episodeNumber, episode.audioLanguages.map(DetailPlexStatus.available) ?? .unavailable)
            })
            verifiedEpisodes = (query, episodes)
        } catch {
            // Leave unverified episodes without a badge when Plex is unreachable.
        }
    }

    var body: some View {
        let query = seasonQuery
        let badges = verifiedEpisodes?.query == query ? verifiedEpisodes?.episodes : nil
        Section {
            if let error = wrapper.state.episodeHistoryError {
                AppleUIText(error).font(.callout).foregroundStyle(SVColor.error)
                    .accessibilityIdentifier("detail.episodes.watchError")
            }
            if wrapper.state.isLoadingSeasonDetail && wrapper.state.seasonDetail?.episodes.isEmpty != false {
                Text("Loading episodes…").foregroundStyle(.secondary)
                    .accessibilityIdentifier("detail.episodes.loading").padding(.vertical, 12)
            }
            if wrapper.state.seasonDetailError != nil {
                VStack(alignment: .leading, spacing: 8) {
                    Text("Couldn’t load episodes. Check your connection and try again.").foregroundStyle(.secondary)
                    Button("Retry episodes") { wrapper.selectSeason(wrapper.state.selectedSeason) }
                        .accessibilityIdentifier("detail.episodes.retry")
                }.padding(.vertical, 12)
            }
            if let season = wrapper.state.seasonDetail, season.seasonNumber == wrapper.state.selectedSeason {
                let episodes = season.episodes as? [Episode] ?? []
                if episodes.isEmpty { Text("No episodes are available for this season yet.").foregroundStyle(.secondary) }
                ForEach(episodes, id: \.episodeNumber) { episode in
                    episodeRow(episode, plexStatus: plexLookup?.status == .unavailable ? .unavailable : badges?[episode.episodeNumber])
                }
            }
        } header: {
          VStack(alignment: .leading, spacing: 12) {
            HStack {
                Text("Episodes")
                    .font(SVFont.sectionTitle)
                    .foregroundColor(SVColor.onSurface)

                Spacer()

                Menu {
                    Button("Mark Season Watched", systemImage: "checkmark.circle") {
                        wrapper.markSeasonWatched(wrapper.state.selectedSeason)
                    }
                    Button("Mark Season Unwatched", systemImage: "circle") {
                        wrapper.markSeasonUnwatched(wrapper.state.selectedSeason)
                    }
                } label: {
                    HStack(spacing: 4) {
                        Text("Season actions")
                        Image(systemName: "chevron.down")
                    }
                    .font(.caption)
                    .foregroundColor(SVColor.amber)
                    .frame(minHeight: 44)
                }
                .accessibilityIdentifier("detail.season.actions")
                .disabled(wrapper.state.isUpdatingEpisodeHistory ||
                          wrapper.state.seasonDetail?.seasonNumber != wrapper.state.selectedSeason ||
                          wrapper.state.seasonDetail?.episodes.isEmpty != false)
            }

            seasonPicker()
          }
        }
        .task(id: query) { await loadPlexEpisodes(query) }
    }

    // MARK: - Season Picker

    @ViewBuilder
    private func seasonPicker() -> some View {
        if let item = wrapper.state.mediaItem {
            let seasons = item.seasons as? [Season] ?? []
            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 8) {
                    ForEach(seasons, id: \.seasonNumber) { season in
                        let isSelected = wrapper.state.selectedSeason == season.seasonNumber
                        Button {
                            wrapper.selectSeason(season.seasonNumber)
                        } label: {
                            Text("S\(season.seasonNumber)")
                                .font(.system(size: 14, weight: .medium))
                                .padding(.horizontal, 14)
                                .padding(.vertical, 8)
                                .background(isSelected ? SVColor.amber : SVColor.surfaceVariant)
                                .foregroundColor(isSelected ? .black : SVColor.onSurface)
                                .cornerRadius(16)
                        }
                    }
                }
            }
        }
    }

    // MARK: - Episode Row

    @ViewBuilder
    private func episodeRow(_ episode: Episode, plexStatus: DetailPlexStatus?) -> some View {
        let watchedKey = "s\(wrapper.state.selectedSeason)e\(episode.episodeNumber)"
        let isWatched = wrapper.state.watchedEpisodes.contains(watchedKey)
        let downloaded = isDownloaded(wrapper.state.selectedSeason, episode.episodeNumber)
        let available = wrapper.hasLibraryCopy(season: wrapper.state.selectedSeason, episode: episode.episodeNumber)
        let jellyfinStatus: DetailPlexStatus? = showJellyfinAvailability && (available || wrapper.jellyfinAvailabilityChecked) ? (available ? .available([]) : .unavailable) : nil
        let embyAvailable = embyAvailability?.episodeStatus(key: watchedKey)?.boolValue

        HStack(spacing: 4) {
            Button {
                onWatchEpisode(wrapper.state.selectedSeason, episode.episodeNumber)
            } label: {
                VStack(alignment: .leading, spacing: 6) {
                    if let next = wrapper.state.nextEpisode, next.season == wrapper.state.selectedSeason,
                       next.episode == episode.episodeNumber {
                        if next.mode == .resumeInProgress, let fraction = next.progressPercent?.doubleValue, fraction > 0, fraction < 1 {
                            Text("Resume · \(Int((fraction * 100).rounded()))%").font(.caption.bold()).foregroundStyle(SVColor.amber)
                            ProgressView(value: fraction).tint(SVColor.amber).accessibilityHidden(true)
                        } else {
                            Label("Up Next", systemImage: "play.fill").font(.caption.bold()).foregroundStyle(SVColor.amber)
                        }
                    }
                    DetailEpisodeRow(number: episode.episodeNumber, title: episode.name, overview: episode.overview,
                        airDate: episode.airDate, artwork: [episode.stillUrl, wrapper.state.mediaItem?.backdropUrl,
                            wrapper.state.mediaItem?.posterUrl].compactMap { $0 }, mediaID: wrapper.state.mediaItem?.id,
                        plexStatus: plexStatus, jellyfinStatus: jellyfinStatus, embyAvailable: embyAvailable,
                        downloaded: downloaded)
                }
            }
            .buttonStyle(.plain)
            .accessibilityIdentifier("detail.episode.\(wrapper.state.selectedSeason).\(episode.episodeNumber)")
            .accessibilityValue([downloaded ? String(localized: "Downloaded", locale: locale) : nil,
                plexStatus?.accessibilityDescription(locale: locale),
                jellyfinStatus?.accessibilityDescription(locale: locale, jellyfin: true),
                embyAvailable.map { $0 ? String(localized: "Available on Emby", locale: locale) : String(localized: "Unavailable on Emby", locale: locale) }]
                .compactMap { $0 }.joined(separator: ". "))
            .disabled(!downloaded && !available && !plexAvailable && embyAvailable != true && !wrapper.canSearchOtherSources)
            .contextMenu {
                if wrapper.canSearchOtherSources || plexConfigured {
                Button("Choose source") {
                    onOpenSources(wrapper.state.selectedSeason, episode.episodeNumber)
                }.font(.caption)
                }
            }
            Button {
                wrapper.toggleEpisodeWatched(season: wrapper.state.selectedSeason, episode: episode.episodeNumber)
            } label: {
                Image(systemName: isWatched ? "checkmark.circle.fill" : "circle")
                    .font(.system(size: 22, weight: .medium))
                    .foregroundStyle(isWatched ? SVColor.emerald : SVColor.onSurfaceVariant)
                    .frame(width: 44, height: 44)
                    .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .disabled(wrapper.state.isUpdatingEpisodeHistory)
            .accessibilityLabel(isWatched ? Text("Mark as Unwatched") : Text("Mark as Watched"))
            .accessibilityValue(isWatched ? Text("Watched") : Text("Unwatched"))
            .accessibilityIdentifier("detail.episode.watched.\(wrapper.state.selectedSeason).\(episode.episodeNumber)")
        }
    }
}

struct DetailEpisodeRow: View {
    let number: Int32
    let title: String
    let overview: String
    let airDate: String?
    let artwork: [String]
    var mediaID: String? = nil
    var plexStatus: DetailPlexStatus? = nil
    var jellyfinStatus: DetailPlexStatus? = nil
    var embyAvailable: Bool? = nil
    var downloaded = false
    var isWatched = false
    @Environment(\.locale) private var locale

    var body: some View {
        HStack(spacing: 12) {
            AppleMediaArtwork(candidates: artwork, mediaID: mediaID, mediaType: "tv", landscape: true, preferSuppliedArtwork: true)
                .frame(width: 120, height: 68)
                .clipShape(RoundedRectangle(cornerRadius: 8))
                .overlay(alignment: .bottomTrailing) {
                    if downloaded { AppleOfflineMark(compact: true).padding(4) }
                }

            VStack(alignment: .leading, spacing: 4) {
                HStack(spacing: 8) {
                    VStack(alignment: .leading, spacing: 4) {
                        Text("E\(number) - \(title)")
                            .font(.subheadline.weight(.medium))
                            .foregroundStyle(SVColor.onSurface)
                            .lineLimit(1)
                        if !overview.isEmpty {
                            Text(overview).font(.caption)
                                .foregroundStyle(SVColor.onSurfaceVariant)
                                .lineLimit(2)
                        }
                    }
                    .frame(maxWidth: .infinity, alignment: .leading)

                    Label("Watch", systemImage: "play.fill")
                        .font(.caption).foregroundStyle(SVColor.onSurfaceVariant)
                    if isWatched {
                        Image(systemName: "checkmark.circle.fill").foregroundStyle(SVColor.emerald)
                    }
                }

                ViewThatFits(in: .horizontal) {
                    HStack(spacing: 5) { dateLabel; badges }
                    VStack(alignment: .leading, spacing: 4) { dateLabel; badges }
                }
            }
        }
        .padding(.vertical, 4)
    }

    @ViewBuilder private var dateLabel: some View {
        if let date = airDate.flatMap({ DetailEpisodeDate.label($0, locale: locale) }) {
            Text(date).font(.caption2).foregroundStyle(SVColor.onSurfaceVariant).fixedSize()
        }
    }

    @ViewBuilder private var badges: some View {
        if plexStatus != nil || jellyfinStatus != nil || embyAvailable != nil {
            HStack(spacing: 3) {
                if let plexStatus { DetailPlexBadge(status: plexStatus, compact: true) }
                if let jellyfinStatus { DetailPlexBadge(status: jellyfinStatus, jellyfin: true, compact: true) }
                if let embyAvailable { AppleEmbyBadge(available: embyAvailable, compact: true) }
            }
            .fixedSize(horizontal: true, vertical: false)
            .accessibilityHidden(true)
        }
    }
}

enum DetailEpisodeDate {
    private static let utc = TimeZone(secondsFromGMT: 0)!
    private static let isoDay = Date.ISO8601FormatStyle(timeZone: utc).year().month().day()

    static func label(_ value: String, locale: Locale) -> String? {
        let day = String(value.prefix(10))
        guard let date = try? isoDay.parse(day), isoDay.format(date) == day else { return nil }
        return date.formatted(Date.FormatStyle(date: .abbreviated, time: .omitted, locale: locale, timeZone: utc))
    }
}

struct DetailPlexLookup {
    let key: String
    let match: PlexCatalogMatch?
    let status: DetailPlexStatus?
}

enum DetailPlexStatus: Equatable {
    case available([String])
    case unavailable

    var isAvailable: Bool {
        if case .available = self { return true }
        return false
    }

    var languages: [String] {
        if case let .available(languages) = self { return languages }
        return []
    }

    func accessibilityDescription(locale: Locale, jellyfin: Bool = false) -> String {
        let status: String
        if jellyfin {
            status = isAvailable ? String(localized: "Available on Jellyfin", locale: locale)
                : String(localized: "Unavailable on Jellyfin", locale: locale)
        } else {
            status = isAvailable ? String(localized: "Available on Plex", locale: locale)
                : String(localized: "Unavailable on Plex", locale: locale)
        }
        guard !languages.isEmpty else { return status }
        let names = languages.map { locale.localizedString(forIdentifier: $0) ?? $0 }
        return [status, names.formatted(.list(type: .and).locale(locale))].joined(separator: ". ")
    }
}

struct DetailPlexBadge: View {
    let status: DetailPlexStatus
    var jellyfin = false
    var compact = false
    @Environment(\.locale) private var locale
    private static let flags = Dictionary(uniqueKeysWithValues: SourceLanguages.shared.allOptions().map { ($0.code, $0.flag) })

    private var episodeFlags: [String] {
        var seen = Set<String>()
        let flags = status.languages.compactMap { code in
            SourceLanguages.shared.normalize(value: code).flatMap { Self.flags[$0] }
        }
        return Array(flags.filter { seen.insert($0).inserted }.prefix(2))
    }

    var body: some View {
        let accent = status.isAvailable ? SVColor.emerald : SVColor.error
        let shape = RoundedRectangle(cornerRadius: 5)
        HStack(spacing: compact ? 2 : 3) {
            if jellyfin {
                Text("Jellyfin").font(.system(size: 10, weight: .semibold)).foregroundStyle(accent)
            } else {
                Image("PlexWordmark")
                    .renderingMode(.template)
                    .resizable()
                    .scaledToFit()
                    .frame(width: compact ? 20 : 25, height: compact ? 10 : 12)
                    .foregroundStyle(accent)
            }
            if compact {
                ForEach(episodeFlags, id: \.self) { flag in
                    Text(flag).font(.system(size: 9))
                }
            } else {
                ForEach(Array(status.languages.prefix(3)), id: \.self) { code in
                    if let flag = SourceLanguages.shared.normalize(value: code).flatMap({ Self.flags[$0] }) {
                        Text(flag).font(.system(size: 10))
                    } else {
                        Image(systemName: "globe").font(.system(size: 9)).foregroundStyle(.white)
                    }
                }
                if status.languages.count > 3 {
                    Text("+\(status.languages.count - 3)").font(.system(size: 8, weight: .semibold)).foregroundStyle(.white)
                }
            }
        }
        .padding(.horizontal, compact ? 4 : 5)
        .padding(.vertical, compact ? 2 : 3)
        .background(.black.opacity(0.9), in: shape)
        .overlay { shape.strokeBorder(accent.opacity(0.7)) }
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(Text(verbatim: status.accessibilityDescription(locale: locale, jellyfin: jellyfin)))
        .accessibilityAddTraits(.isImage)
    }
}
