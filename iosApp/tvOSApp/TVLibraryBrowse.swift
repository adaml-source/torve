import SwiftUI
import shared

/// Stable complete-row scrolling leaves the tabs and the reading pane fixed.
struct TVLibraryBrowse: View {
    let rows: [TVRow]
    let busy: Bool
    let error: String?
    let topFocus: String
    let focus: FocusState<String?>.Binding
    @ObservedObject var layout: ApplePosterGridState
    var manage: ((TVRow) -> Void)? = nil
    let open: (TVRow) -> Void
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
                    if !busy && rows.isEmpty {
                        VStack(alignment: .leading, spacing: 16) {
                            Text("Your titles will appear here").font(AppleTypography.title2)
                            Text("Connect your services or add titles to your library.").foregroundStyle(AppleAccessTheme.muted)
                        }.padding(.vertical, 48)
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
