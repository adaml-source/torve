import SwiftUI
import shared

extension MediaItem {
    var hasAppleIMDbScore: Bool {
        guard let score = ratings?.imdbScore?.doubleValue else { return false }
        return score.isFinite && score > 0 && score <= 10
    }
}

@MainActor enum AppleIMDbEnrichment {
    static func title(_ item: MediaItem) -> AppleIMDbBatch.Title? {
        guard !item.isContentPlaceholder, !item.isStubDetail, item.catalogueNotice == nil,
              item.type == .movie || item.type == .series else { return nil }
        return AppleIMDbBatch.Title(series: item.type == .series, imdb: item.imdbId,
                                    tmdb: item.tmdbId?.intValue, id: item.id)
    }

    static func prime(_ items: [MediaItem], presetID: String? = nil) async {
        let style = ApplePreferencesStore.shared.style(presetID: presetID)
        let prefs = style.ratingPrefs
        guard prefs.enabledProviders.contains(RatingSource.imdb), prefs.maxRatingsOnCard > 0,
              style.size.orientation != .landscape || prefs.allowRatingsOnLandscapeCards else { return }
        let ids = items.compactMap { $0.hasAppleIMDbScore ? nil : title($0) }
        if !ids.isEmpty { await AppleIMDbBatch.shared.prime(ids) }
    }

    static func fill(_ item: MediaItem) async -> MediaItem? {
        guard !item.hasAppleIMDbScore, let title = title(item),
              let value = await AppleIMDbBatch.shared.score(title), !Task.isCancelled else { return nil }
        // The shared merge keeps every provider's score separate. No title
        // metadata or personal extension configuration enters the public request.
        let json = """
        {"id":"ratings","type":"\(item.type.name)","title":"","ratings":{"imdbScore":\(value.imdbScore),"imdbVotes":\(value.imdbVotes)}}
        """
        guard let ratings = AppleCatalogueDetail.shared.decodeCached(value: json)?.ratings else { return nil }
        return AppleCatalogueDetail.shared.withSelectedRating(item: item, rating: ratings)
    }
}

struct AppleDetailRatings: View {
    let item: MediaItem
    var compact = false
    var critics: Int? = nil
    @ObservedObject private var preferences = ApplePreferencesStore.shared
    @StateObject private var extensionRatings = ExtensionCardRatings()
    @ObservedObject private var configuration = ExtensionCardRatingsConfiguration.shared
    #if os(tvOS)
    @State private var showIMDb = false
    #endif
    var body: some View {
        Group { if compact {
            HStack(spacing: 8) { badges }.fixedSize(horizontal: true, vertical: false)
        } else {
            ViewThatFits(in: .horizontal) {
                HStack(spacing: 8) { badges }
                LazyVGrid(columns: [GridItem(.adaptive(minimum: 88))], alignment: .leading, spacing: 8) { badges }
            }
        } }.task(id: (ExtensionCardRatings.key(item, language: preferences.state.appLanguage.code) ?? item.id) + configuration.revision + (item.hasAppleIMDbScore ? ":rated" : ":lookup")) {
            guard preferences.state.ratingPrefs.showRatingsOnDetailPage,
                  preferences.state.ratingPrefs.enabledProviders.contains(RatingSource.imdb) else { return }
            await extensionRatings.load(item, language: preferences.state.appLanguage.code)
        }
    }
    private func visibleRatings(_ current: MediaItem) -> [AppleRatingValue] {
        let prefs = preferences.state.ratingPrefs
        var rows = preferences.ratings(current, detail: true)
        guard prefs.showRatingsOnDetailPage,
              prefs.enabledProviders.contains(where: { $0.name == "ROTTEN_TOMATOES" }),
              !rows.contains(where: { $0.provider == "ROTTEN_TOMATOES" }),
              let score = item.ratings?.rottenTomatoesScore?.intValue ?? critics,
              (0...100).contains(score) else { return rows }
        let order = prefs.providerOrder.map(\.name)
        let rank = order.firstIndex(of: "ROTTEN_TOMATOES") ?? order.count
        let position = rows.firstIndex { (order.firstIndex(of: $0.provider) ?? order.count) > rank } ?? rows.endIndex
        rows.insert(AppleRatingValue(provider: "ROTTEN_TOMATOES", value: "\(score)%"), at: position)
        return rows
    }

    @ViewBuilder private var badges: some View {
        let current = extensionRatings.value(item, language: preferences.state.appLanguage.code) ?? item
        let ratings = visibleRatings(current)
        ForEach(ratings) { rating in
            AppleRatingBadge(provider: rating.provider, value: rating.value, compact: compact,
                useIcons: preferences.state.ratingPrefs.pillStyle == .icon)
        }
        if preferences.state.ratingPrefs.showRatingsOnDetailPage,
           preferences.state.ratingPrefs.enabledProviders.contains(RatingSource.imdb),
           !ratings.contains(where: { $0.provider == "IMDB" }),
           let id = [item.imdbId, item.id].compactMap({ $0 }).first(where: { $0.range(of: "^tt[0-9]+$", options: .regularExpression) != nil }),
           let url = URL(string: "https://www.imdb.com/title/\(id)/") {
            #if os(iOS)
            Link(destination: url) { Label("IMDb", systemImage: "arrow.up.right.square").font(.caption.weight(.medium)) }
                .accessibilityLabel("Check rating on IMDb")
            #else
            if !compact {
                Button("Check IMDb") { showIMDb = true }.buttonStyle(AppleAccessButtonStyle(tone: .secondary, compact: true))
                    .sheet(isPresented: $showIMDb) {
                        VStack(spacing: 24) {
                            Text("Scan to check this title on IMDb").font(AppleTypography.title2)
                            TVQRCode(value: url.absoluteString).frame(width: 320, height: 320)
                            Button("Done") { showIMDb = false }
                        }
                    }
            }
            #endif
        }
    }
}
