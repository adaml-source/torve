import SwiftUI
import shared

/// The provider's actual genre catalogues, loaded as rows approach the viewport.
struct TVExtensionGenreRows: View {
    let type: String
    var focus: FocusState<String?>.Binding
    let open: (MediaItem, String) -> Void
    let focused: (TVRow, String) -> Void
    let seeAll: (String, String, [MediaItem]) -> Void
    @State private var genres: [ExtensionGenreCatalogue] = []
    @State private var loadedScope = ""
    @State private var lastFocus: [String: String] = [:]
    @ObservedObject private var preferences = ApplePreferencesStore.shared
    @ObservedObject private var configuration = ExtensionCardRatingsConfiguration.shared
    private var scope: String { AppleViewModels.shared.nativeFeatures().owner() + configuration.revision + preferences.state.appLanguage.code + type }
    var body: some View {
        LazyVStack(alignment: .leading, spacing: preferences.railSpacing) {
            ForEach(genres, id: \.id) { genre in
                TVExtensionGenreRow(type: type, genre: genre, scope: scope, focus: focus,
                    remembered: lastFocus[genre.id], open: open, seeAll: { items in seeAll(genre.id, genre.name, items) }) { row, id in
                    lastFocus[genre.id] = id; focused(row, "genre.row." + genre.id)
                }
            }
        }.id(scope).task(id: scope) {
            guard loadedScope != scope || genres.isEmpty else { return }
            genres = []; lastFocus = [:]
            let key = scope
            let values = (try? await AppleViewModels.shared.nativeFeatures().extensionGenreCatalogues(type: type)) ?? []
            guard !Task.isCancelled, key == scope else { return }
            genres = values
            loadedScope = key
        }
    }
}

private struct TVExtensionGenreRow: View {
    let type: String
    let genre: ExtensionGenreCatalogue
    let scope: String
    var focus: FocusState<String?>.Binding
    let remembered: String?
    let open: (MediaItem, String) -> Void
    let seeAll: ([MediaItem]) -> Void
    let focused: (TVRow, String) -> Void
    @State private var items: [MediaItem] = []
    @State private var loading = false
    @State private var failed = false
    @State private var revision = 0
    @State private var loadedRequest = ""
    @ObservedObject private var preferences = ApplePreferencesStore.shared
    @ObservedObject private var preview = TVFocusPreviewStore.shared
    private func id(_ item: MediaItem) -> String { "genre.\(genre.id)_\(item.appleGridID)" }
    private var previewing: Bool { preview.enabled("page:" + (type == "movie" ? "movies" : "shows")) }
    private var contentHeight: CGFloat {
        if previewing { return preview.size.height + 218 }
        let style = preferences.cardStyle
        return max(120, 176 * preferences.cardWidth / 140) / preferences.cardAspect + 132
            + (style.ratingPrefs.pillPosition == .outside ? 36 : 0)
            + (style.appearance.showYear && style.appearance.yearPosition == .below ? 32 : 0)
    }
    var body: some View {
        VStack(alignment: .leading, spacing: 20) {
            Text(genre.name).font(AppleTypography.title2)
            Group {
            if loading { ProgressView().frame(maxWidth: .infinity, alignment: .leading) }
            else if failed { Button("Retry \(genre.name)") { revision += 1 } }
            else if items.isEmpty { Text("No titles available from this catalogue.").foregroundStyle(.secondary) }
            else if previewing {
                TVSpotlightRail(rows: items.map { TVRow.preview(item: $0) }, prefix: "genre." + genre.id, focus: focus,
                    seeAllTitle: genre.name, seeAll: { seeAll(items) }) { row in
                    if let item = items.first(where: { $0.appleGridID == row.id }) { open(item, id(item)) }
                }
            } else {
            ScrollView(.horizontal) {
                LazyHStack(alignment: .top, spacing: 32) {
                    ForEach(items, id: \.appleGridID) { item in
                        TVGenrePoster(item: item, type: type, focus: focus, focusID: id(item)) { open(item, id(item)) }
                    }
                    if !items.isEmpty {
                        TVSeeAllCard(title: genre.name, width: 176, height: 176 / preferences.cardAspect,
                            focus: focus, focusID: "genre." + genre.id + ".seeAll") { seeAll(items) }
                    }
                }.padding(.horizontal, 8).padding(.top, 12).padding(.bottom, 20)
            }.scrollIndicators(.hidden).scrollClipDisabled()
            }
            }.frame(minHeight: contentHeight, alignment: .topLeading)
        }.id("genre.row.\(genre.id)").accessibilityElement(children: .contain).accessibilityIdentifier("catalogue.genre.\(genre.name)")
                .onChange(of: focus.wrappedValue, initial: true) { _, value in
                    guard let item = items.first(where: { id($0) == value }), let value else { return }
                    focused(TVRow.preview(item: item), value)
                }
            .task(id: scope + ":\(revision)") {
                let request = scope + ":\(revision)"
                guard loadedRequest != request || items.isEmpty else { return }
                loading = true; failed = false
                do {
                    let result = try await AppleViewModels.shared.nativeFeatures().extensionGenreItems(type: type, key: genre.id)
                    guard !Task.isCancelled else { return }; items = result; loadedRequest = request
                } catch { if !Task.isCancelled { failed = true } }
                if !Task.isCancelled { loading = false }
            }
    }
}

private struct TVGenrePoster: View {
    let item: MediaItem
    let type: String
    var focus: FocusState<String?>.Binding
    let focusID: String
    let open: () -> Void
    @StateObject private var ratings = ExtensionCardRatings()
    @ObservedObject private var preferences = ApplePreferencesStore.shared
    @ObservedObject private var configuration = ExtensionCardRatingsConfiguration.shared
    var body: some View {
        AppleMediaCard(title: item.title, artwork: item.posterUrl, releaseYear: item.year?.intValue,
            width: 176, ratings: preferences.ratings(ratings.value(item, language: preferences.state.appLanguage.code) ?? item),
            mediaID: item.id, mediaType: type, focusBinding: focus, focusID: focusID, focusScaleLimit: 1.04, action: open)
            .task(id: (ExtensionCardRatings.key(item, language: preferences.state.appLanguage.code) ?? item.id) + configuration.revision) {
                await ratings.load(item, language: preferences.state.appLanguage.code)
            }
    }
}
