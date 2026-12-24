import SwiftUI
import shared

/// Only used for standard posters. Focus Preview supplies its own artwork.
struct TVLibraryBanner: View {
    let row: TVRow
    @ObservedObject private var metadata = TVFocusPreviewMetadata.shared
    @ObservedObject private var prefs = ApplePreferencesStore.shared
    var body: some View {
        let item = metadata.item(row)
        let url = item?.titlelessBackdropUrl ?? item?.backdropUrl ?? row.backdrop
        ZStack(alignment: .leading) {
            if let url, let image = URL(string: url) {
                GeometryReader { geo in
                    AppleCachedImage(url: image, maxPixelSize: 1600) { $0.resizable().scaledToFill() } placeholder: { Color.clear }
                        .frame(width: geo.size.width, height: geo.size.height).clipped()
                        .mask(LinearGradient(colors: [.clear, .black], startPoint: .init(x: 0.22, y: 0), endPoint: .trailing))
                        .mask(LinearGradient(colors: [.black, .black, .clear], startPoint: .top, endPoint: .bottom))
                }
            }
            VStack(alignment: .leading, spacing: 10) {
                AppleMediaTitle(title: item?.title ?? row.title, logoURL: item?.logoUrl ?? row.logo,
                    maximumWidth: 750, mediaID: row.targetId, mediaType: row.mediaType, compact: true, artworkHeight: 82, catalogueItem: item)
                    .frame(height: 86, alignment: .leading)
                HStack(spacing: 16) {
                    if let year = row.year { Text(String(year)).foregroundStyle(.secondary) }
                    if let item { AppleRatingRow(values: prefs.ratings(item), compact: true) }
                    else { AppleRatingRow(values: row.ratings.map { AppleRatingValue(provider: $0.provider, value: $0.value) }, compact: true) }
                }.font(AppleTypography.caption)
                if let overview = item?.overview ?? row.overview {
                    Text(overview).lineLimit(2).font(AppleTypography.callout).frame(maxWidth: 970, alignment: .leading)
                }
            }.padding(.horizontal, 40)
        }.frame(maxWidth: .infinity, alignment: .leading)
            .task(id: metadata.key(row)) { await metadata.warm(row) }
    }
}

/// Stable complete-row scrolling keeps the section controls in place.
struct TVLibraryBrowse: View {
    let rows: [TVRow]
    let busy: Bool
    let error: String?
    let topFocus: String
    let focus: FocusState<String?>.Binding
    @ObservedObject var layout: ApplePosterGridState
    var manage: ((TVRow) -> Void)? = nil
    let discover: () -> Void
    let open: (TVRow) -> Void
    private var emptyCopy: (symbol: String, heading: LocalizedStringKey, hint: LocalizedStringKey) {
        switch topFocus {
        case "library_tab_favorites": return ("heart", "No favorites yet", "Choose the heart on a movie or show to add it here.")
        case "library_tab_continue": return ("play.circle", "Nothing in progress", "Start a movie or episode to pick it up here.")
        case "library_tab_history": return ("clock", "No viewing history yet", "Titles you watch on this profile will appear here.")
        default: return ("bookmark", "Save a title for later", "Choose Watchlist on a movie or show to save it here.")
        }
    }
    @ObservedObject private var preferences = ApplePreferencesStore.shared
    @ObservedObject private var metadata = TVFocusPreviewMetadata.shared
    @State private var width: CGFloat = 1100
    @State private var height: CGFloat = 700
    private var viewing: Bool { rows.contains { $0.status == "history" || $0.status == "continue" } }
    private var spacing: CGFloat { max(24, CGFloat(preferences.cardStyle.appearance.cardSpacingDp)) }
    private var columns: Int {
        if viewing { return 2 }
        if layout.count > 0 { return layout.count }
        let fits = max(1, Int((width + spacing) / (max(140, 160 * preferences.cardWidth / 140) + spacing)))
        let preferred = Int(preferences.cardStyle.appearance.postersPerRow)
        return preferred > 0 ? min(preferred, fits) : fits
    }
    private var cardWidth: CGFloat {
        let available = (width - CGFloat(columns - 1) * spacing) / CGFloat(columns)
        let style = preferences.cardStyle
        let captions: CGFloat = 116 + (style.ratingPrefs.pillPosition == .outside ? 36 : 0)
            + (style.appearance.showYear && style.appearance.yearPosition == .below ? 32 : 0)
        return min(available, max(100, (height - captions) * preferences.cardAspect))
    }
    private func id(_ row: TVRow) -> String { "grid_" + row.id }
    private var focusedRow: String? {
        guard let index = rows.firstIndex(where: { id($0) == focus.wrappedValue }) else { return nil }
        return id(rows[(index / columns) * columns])
    }
    var body: some View {
        ScrollViewReader { scroll in
            ScrollView {
                LazyVStack(alignment: .leading, spacing: 24) {
                    if let error { AppleUILabel(error, systemImage: "exclamationmark.circle").font(AppleTypography.callout) }
                    if busy && rows.isEmpty { ProgressView("Loading your library…").padding(40) }
                    if !busy && rows.isEmpty && error == nil {
                        VStack(alignment: .leading, spacing: 18) {
                            Image(systemName: emptyCopy.symbol).font(AppleTypography.title2).foregroundStyle(AppleAccessTheme.accent)
                                .accessibilityHidden(true).padding(.bottom, 20)
                            Text(emptyCopy.heading).font(AppleTypography.title2)
                            Text(emptyCopy.hint).foregroundStyle(AppleAccessTheme.muted)
                            Button(action: discover) { Label("Search titles", systemImage: "magnifyingglass") }
                                .buttonStyle(TVSearchStyle(selected: true))
                                .focused(focus, equals: "library_discover")
                                .onMoveCommand { if $0 == .up { focus.wrappedValue = topFocus } }
                                .accessibilityIdentifier("library.discover").padding(.top, 12)
                        }.frame(maxWidth: 970, alignment: .leading).padding(.vertical, 64)
                    }
                    LazyVGrid(columns: Array(repeating: GridItem(.flexible(minimum: 0), spacing: spacing), count: columns), spacing: 26) {
                        ForEach(rows) { row in
                            Group {
                                if viewing {
                                    TVViewingLibraryCard(title: row.title, mediaID: row.targetId, mediaType: row.mediaType,
                                        poster: row.artwork, backdrop: row.backdrop, season: row.season, episode: row.episode,
                                        progress: row.status == "continue" ? Double(row.progress) : nil,
                                        watchedAt: row.watchedAt, status: row.subtitle) { open(row) }
                                        .focused(focus, equals: id(row)).accessibilityIdentifier("library.viewing." + row.id)
                                } else {
                                    AppleMediaCard(title: row.title, artwork: row.artwork, releaseYear: row.year,
                                        width: 160, gridWidth: cardWidth, ratings: ratings(row), watched: row.watched,
                                        mediaID: row.targetId, mediaType: row.mediaType, focusBinding: focus, focusID: id(row),
                                        focusScaleLimit: 1.04, move: { move(row, $0) }) { open(row) }
                                }
                            }.id(id(row)).accessibilityIdentifier("library.result." + row.id)
                                .contextMenu {
                                    if let manage, ["movie", "tv"].contains(row.mediaType), AppleViewModels.shared.nativeFeatures().canManageContinueWatching() {
                                        Button("Manage Continue Watching") { manage(row) }
                                    }
                                }
                                .onMoveCommand { if viewing { move(row, $0) } }
                                .task(id: metadata.key(row)) { await metadata.warm(row) }
                        }
                    }
                }.padding(.horizontal, 8).padding(.top, 12).padding(.bottom, max(36, height))
            }.clipped().accessibilityIdentifier("library.posterGrid")
                .onGeometryChange(for: CGSize.self) { $0.size } action: { size in
                    if size.width > 32 { width = size.width - 16 }
                    if size.height > 150 { height = size.height }
                }
                .onChange(of: focusedRow) { _, row in
                    if let row { withAnimation(.easeOut(duration: 0.18)) { scroll.scrollTo(row, anchor: .top) } }
                }
        }
    }
    private func ratings(_ row: TVRow) -> [AppleRatingValue] {
        let enriched = metadata.item(row).map { preferences.ratings($0) } ?? []
        return enriched + row.ratings.filter { r in !enriched.contains { $0.provider == r.provider } }
            .map { AppleRatingValue(provider: $0.provider, value: $0.value) }
    }
    private func move(_ row: TVRow, _ direction: MoveCommandDirection) {
        guard let index = rows.firstIndex(where: { $0.id == row.id }) else { return }
        let target: String
        if direction == .up { target = index < columns ? topFocus : id(rows[index - columns]) }
        else if direction == .down { target = index + columns < rows.count ? id(rows[index + columns]) : id(row) }
        else { return }
        DispatchQueue.main.async { focus.wrappedValue = target }
    }
}
