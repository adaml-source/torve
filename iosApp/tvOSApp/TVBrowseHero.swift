import SwiftUI
import shared

/// A fixed reading area shared by standard Library and catalogue browsing.
/// It is deliberately outside the scrolling poster surface.
struct TVBrowseHero: View {
    var row: TVRow? = nil
    var item: MediaItem? = nil
    var identifier = "browse.hero"
    @ObservedObject private var preferences = ApplePreferencesStore.shared
    @ObservedObject private var metadata = TVFocusPreviewMetadata.shared
    private var detail: MediaItem? { item ?? row.flatMap { metadata.item($0) } }
    private var title: String { detail?.title.nonEmpty ?? row?.title ?? "Choose a title" }
    private var artwork: URL? {
        (detail?.titlelessBackdropUrl ?? detail?.backdropUrl ?? row?.backdrop ?? row?.artwork ?? detail?.posterUrl).flatMap(URL.init(string:))
    }
    private var ratings: [AppleRatingValue] {
        let enriched = detail.map { preferences.ratings($0) } ?? []
        return enriched + (row?.ratings ?? []).filter { value in !enriched.contains { $0.provider == value.provider } }
            .map { AppleRatingValue(provider: $0.provider, value: $0.value) }
    }
    var body: some View {
        GeometryReader { geometry in
            let compact = geometry.size.height < 730
            VStack(alignment: .leading, spacing: 14) {
                if let artwork {
                    AppleCachedImage(url: artwork, maxPixelSize: 960) { $0.resizable().scaledToFill() } placeholder: { AppleAccessTheme.surface }
                        .frame(height: compact ? 140 : 200).frame(maxWidth: .infinity).clipped()
                        .clipShape(RoundedRectangle(cornerRadius: 16))
                        .accessibilityHidden(true)
                }
                AppleMediaTitle(title: title, logoURL: detail?.logoUrl ?? row?.logo, maximumWidth: 400,
                    mediaID: detail?.id ?? row?.targetId, mediaType: row?.mediaType ?? (detail?.type == .series ? "tv" : "movie"),
                    compact: true, artworkHeight: 88, catalogueItem: detail)
                    .frame(height: 106, alignment: .bottomLeading)
                HStack(spacing: 14) {
                    if let year = detail?.year?.intValue ?? row?.year { Text(String(year)).foregroundStyle(AppleAccessTheme.muted) }
                    AppleRatingRow(values: ratings)
                }.font(AppleTypography.caption)
                if let detail, !detail.genres.isEmpty {
                    Text(detail.genres.prefix(4).map(\.name).joined(separator: " · "))
                        .font(AppleTypography.caption).foregroundStyle(AppleAccessTheme.muted).lineLimit(compact ? 1 : 2)
                }
                if let row { TVRowLibraryAvailability(row: row) }
                else if let detail { TVSeeAllAvailability(item: detail) }
                if let overview = detail?.overview?.nonEmpty ?? row?.overview?.nonEmpty {
                    AppleScrollingSynopsis(text: overview)
                        .accessibilityIdentifier(identifier + ".overview")
                }
                if let detail, !detail.cast.isEmpty, !compact {
                    Text(detail.cast.prefix(4).map(\.name).joined(separator: " · "))
                        .font(AppleTypography.caption).foregroundStyle(AppleAccessTheme.muted).lineLimit(2)
                }
                Spacer(minLength: 0)
            }.padding(22).frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topLeading)
                .background(AppleAccessTheme.surface, in: RoundedRectangle(cornerRadius: 24))
                .overlay { RoundedRectangle(cornerRadius: 24).strokeBorder(AppleAccessTheme.border, lineWidth: 1) }
        }.accessibilityElement(children: .contain).accessibilityValue(title).accessibilityIdentifier(identifier)
            .task(id: row.map { metadata.key($0) }) {
                guard let row else { return }
                do { try await Task.sleep(for: .milliseconds(180)) } catch { return }
                await metadata.warm(row, force: true)
            }
    }
}
