import SwiftUI
import shared

@MainActor private final class TVStreamingCatalogueStore: ObservableObject {
    let vm: CatalogViewModel
    @Published var state: CatalogUiState
    private var collector: Closeable?
    init(type: String, provider: Int32?, name: String, services: [Int32]) {
        if let provider { vm = AppleViewModels.shared.providerCatalog(type: type, providerId: provider, providerName: name) }
        else { vm = AppleViewModels.shared.streamingCatalog(type: type, providerIds: services.map { KotlinInt(int: $0) }) }
        state = vm.state.value as! CatalogUiState
        collector = FlowCollectorHelper.shared.collect(flow: vm.state) { [weak self] value in
            Task { @MainActor in if let value = value as? CatalogUiState { self?.state = value } }
        }
    }
    deinit { collector?.close(); vm.close() }
}

struct TVStreamingCatalogue: View {
    let type: String
    let open: (MediaItem) -> Void
    @StateObject private var store: TVStreamingCatalogueStore
    @ObservedObject private var preferences = ApplePreferencesStore.shared
    @State private var filters = false
    init(type: String, provider: Int32?, providerName: String, services: [Int32], open: @escaping (MediaItem) -> Void) {
        self.type = type; self.open = open
        _store = StateObject(wrappedValue: TVStreamingCatalogueStore(type: type, provider: provider, name: providerName, services: services))
    }
    var body: some View {
        VStack(alignment: .leading, spacing: 20) {
            HStack {
                Button("Filters\(store.state.activeFilterCount > 0 ? " (\(store.state.activeFilterCount))" : "")") { filters = true }
                if store.state.activeFilterCount > 0 { Button("Clear filters") { store.vm.clearFilters() } }
                if store.state.isLoading { Text("Updating titles…").foregroundStyle(.secondary) }
            }
            ScrollView {
                LazyVGrid(columns: [GridItem(.adaptive(minimum: 200), spacing: 30)], alignment: .leading, spacing: 30) {
                    ForEach(store.state.items, id: \.appleGridID) { item in
                        AppleMediaCard(title: item.title, artwork: item.posterUrl, releaseYear: item.year?.intValue,
                            width: 200, ratings: preferences.ratings(item), mediaID: item.id,
                            mediaType: item.type == .series ? "tv" : "movie") { open(item) }
                    }
                }.padding(.vertical, 16)
                if store.state.hasMore { Button("Load more results") { store.vm.loadMore() }.disabled(store.state.isLoadingMore) }
            }
        }.fullScreenCover(isPresented: $filters) { TVStreamingFilters(store: store, type: type) }
    }
}

private struct TVStreamingFilters: View {
    @ObservedObject var store: TVStreamingCatalogueStore
    let type: String
    @Environment(\.dismiss) private var dismiss
    @State private var genre: Int32 = 0
    @State private var from: Int32 = 0
    @State private var through: Int32 = 0
    @State private var rating: Int32 = 0
    @State private var sort: SortOption = .imdbScoreDesc
    @State private var runtime: RuntimeFilter?
    private var years: [Int32] { [0] + (1874...(Calendar.current.component(.year, from: Date()) + 5)).reversed().map(Int32.init) }
    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 24) {
                HStack { Text("Filters").font(AppleTypography.largeTitle); Spacer(); Button("Cancel") { dismiss() }; Button("Apply") { apply() }.disabled(from > 0 && through > 0 && through < from) }
                TVSettingsGroup("Genre") {
                    TVValuePicker(title: "Genre", identifier: "catalogue.genre", selection: $genre,
                        options: [(Int32(0), "All genres")] + store.vm.genres.map { ($0.id, $0.name) })
                }
                TVSettingsGroup(type == "tv" ? "First aired year" : "Release year") {
                    TVValuePicker(title: "From", identifier: "catalogue.fromYear", selection: $from, options: years.map { ($0, $0 == 0 ? "Any" : String($0)) })
                    TVValuePicker(title: "Through", identifier: "catalogue.throughYear", selection: $through, options: years.map { ($0, $0 == 0 ? "Any" : String($0)) })
                    if from > 0 && through > 0 && through < from { Text("Choose an end year that follows the start year.") }
                }
                TVSettingsGroup("Minimum IMDb rating") {
                    TVValuePicker(title: "Minimum rating", identifier: "catalogue.minimumRating", selection: $rating,
                        options: [(Int32(0), "Any")] + (10...19).map { (Int32($0), String(format: "%.1f+", Double($0) / 2)) })
                }
                TVSettingsGroup("Sort by") {
                    TVValuePicker(title: "Sort", identifier: "catalogue.sort", selection: $sort,
                        options: [SortOption.imdbScoreDesc, .popularityDesc, .voteAverageDesc, .voteCountDesc, .releaseDateDesc, .releaseDateAsc].map { ($0, $0.label) })
                }
                TVSettingsGroup("Runtime") {
                    TVValuePicker(title: "Runtime", identifier: "catalogue.runtime", selection: $runtime,
                        options: [(nil as RuntimeFilter?, "Any")] + [RuntimeFilter.short_, .standard, .long_].map { (Optional($0), $0.label) })
                }
                Button("Clear filters") { store.vm.clearFilters(); dismiss() }
            }.padding(TVLayout.pageInset)
        }.background(AppleAccessTheme.background).onExitCommand { dismiss() }.onAppear {
            let filter = store.state.filter
            genre = store.state.selectedGenreId?.int32Value ?? 0; from = filter.year?.int32Value ?? 0; through = filter.yearTo?.int32Value ?? 0
            rating = Int32((filter.minRating?.floatValue ?? 0) * 2); sort = filter.sortBy; runtime = filter.runtimeFilter
        }
    }
    private func apply() {
        store.vm.applyFilters(filter: CatalogFilter(minRating: rating > 0 ? KotlinFloat(value: Float(rating) / 2) : nil,
            ratingSource: .imdb, year: from > 0 ? KotlinInt(int: from) : nil, yearTo: through > 0 ? KotlinInt(int: through) : nil,
            runtimeFilter: runtime, sortBy: sort), genreId: genre > 0 ? KotlinInt(int: genre) : nil)
        dismiss()
    }
}
