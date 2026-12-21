import SwiftUI

struct AppleRatingValue: Codable, Identifiable { let provider: String; let value: String; var id: String { provider } }
struct AppleRatingBadge: View {
    @ObservedObject private var preferences = ApplePreferencesStore.shared
    let provider: String
    let value: String
    var compact = false
    var useIcons: Bool? = nil
    @ScaledMetric(relativeTo: .caption) private var scale: CGFloat = 1
    @Environment(\.colorScheme) private var colorScheme
    private var positive: Bool { (Double(value.replacingOccurrences(of: "%", with: "")) ?? 0) >= 60 }
    private var asset: String? {
        switch provider {
        case "IMDB": return "RatingIMDb"
        case "TMDB": return "RatingTMDB"
        case "ROTTEN_TOMATOES": return positive ? "RatingRTFresh" : "RatingRTRotten"
        case "RT_AUDIENCE": return positive ? "RatingRTAudienceFresh" : "RatingRTAudienceRotten"
        case "METACRITIC": return "RatingMetacritic"
        case "LETTERBOXD": return "RatingLetterboxd"
        case "TRAKT": return "RatingTrakt"
        case "MDBLIST": return "RatingMDBList"
        case "MAL": return "RatingMAL"
        case "TORVE": return nil
        default: return nil
        }
    }
    private var name: String {
        switch provider {
        case "IMDB": return "IMDb"
        case "TMDB": return "TMDB"
        case "ROTTEN_TOMATOES": return "Rotten Tomatoes critics"
        case "RT_AUDIENCE": return "Rotten Tomatoes audience"
        case "METACRITIC": return "Metacritic"
        case "LETTERBOXD": return "Letterboxd"
        case "TRAKT": return "Trakt"
        case "MDBLIST": return "MDBList"
        case "MAL": return "MyAnimeList"
        case "TORVE": return "Torve Score"
        default: return provider
        }
    }
    private var iconHeight: CGFloat {
        #if os(tvOS)
        return (compact ? 20 : 26) * scale
        #else
        return (compact ? 16 : 20) * scale
        #endif
    }
    private var iconWidth: CGFloat { iconHeight * (provider == "IMDB" ? 1.65 : provider == "TMDB" ? 1.15 : 1) }
    private var valueFont: Font {
        #if os(tvOS)
        return .system(size: (compact ? 18 : 22) * scale, weight: .semibold)
        #else
        return .system(size: (compact ? 12 : 15) * scale, weight: .semibold)
        #endif
    }
    var body: some View {
        HStack(spacing: compact ? 4 : 7) {
            if let asset, useIcons ?? (preferences.cardStyle.ratingPrefs.pillStyle == .icon) {
                Image(asset).resizable().scaledToFit().frame(width: iconWidth, height: iconHeight).accessibilityHidden(true)
            } else { AppleUIText(provider == "TORVE" ? "T+" : String(provider.prefix(1))).font(valueFont) }
            Text(value).font(valueFont).monospacedDigit().fixedSize()
        }.padding(.horizontal, compact ? 5 : 9).padding(.vertical, compact ? 5 : 7)
            .foregroundStyle(AppleAccessTheme.text)
            .background(colorScheme == .dark ? Color.black.opacity(0.48) : Color.white.opacity(0.8), in: Capsule())
            .overlay(Capsule().strokeBorder(AppleAccessTheme.border, lineWidth: 0.5))
            .accessibilityElement(children: .ignore).accessibilityLabel("\(name), \(value)")
    }
}

/// Fit complete provider badges to the available width rather than squeezing their artwork.
struct AppleRatingRow: View {
    let values: [AppleRatingValue]
    var compact = false
    private var orderedValues: [AppleRatingValue] {
        #if os(tvOS)
        let hasPreferred = values.contains { ["IMDB", "ROTTEN_TOMATOES"].contains($0.provider) }
        let priority = ["IMDB", "ROTTEN_TOMATOES", "RT_AUDIENCE", "TMDB"]
        return values.filter { !hasPreferred || $0.provider != "TMDB" }.sorted {
            (priority.firstIndex(of: $0.provider) ?? 20) < (priority.firstIndex(of: $1.provider) ?? 20)
        }
        #else
        return values
        #endif
    }
    var body: some View {
        ViewThatFits(in: .horizontal) {
            badges(orderedValues)
            if orderedValues.count > 2 { badges(Array(orderedValues.prefix(2))) }
            if orderedValues.count > 1 { badges(Array(orderedValues.prefix(1))) }
        }
    }
    private func badges(_ ratings: [AppleRatingValue]) -> some View {
        HStack(spacing: compact ? 6 : 12) { ForEach(ratings) { AppleRatingBadge(provider: $0.provider, value: $0.value, compact: compact) } }.fixedSize()
    }
}
