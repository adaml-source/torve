import SwiftUI
import shared

private struct SearchCategoryChoice: Identifiable {
    let id: String
    let title: String
    let icon: String
    static let all = [Self(id: "all", title: "All", icon: "square.grid.2x2"),
        Self(id: "movie", title: "Movies", icon: "film"), Self(id: "tv", title: "TV Shows", icon: "tv"),
        Self(id: "people", title: "People", icon: "person"), Self(id: "lists", title: "Lists", icon: "list.bullet.rectangle"),
        Self(id: "sources", title: "Sources", icon: "puzzlepiece.extension")]
}

private struct SearchSuggestionScope: Equatable {
    let boundary: String
    let language: String
    let category: String
    let filter: SearchFilter
    let hideWatched: Bool
    let discoveryLoaded: Bool
}

private struct SearchSuggestion {
    let item: MediaItem
    let key: SearchTitleKey

    init(_ item: MediaItem) {
        self.item = item
        key = SearchTitleKey(item.title, year: item.year?.intValue)
    }
}

struct SearchScreen: View {
    var extensionAiQuery = ""
    var extensionAiCategory = "all"
    var onExitExtensionAiSearch: ((String) -> Void)? = nil
    @StateObject private var wrapper = SearchViewModelWrapper()
    @StateObject private var collections = SearchCollectionsWrapper()
    @StateObject private var gridLayout = ApplePosterGridState(page: "search")
    @ObservedObject private var preferences = ApplePreferencesStore.shared
    @State private var filters = false
    @State private var recent: [String] = []
    @State private var query = ""
    @State private var queryInitialized = false
    @State private var suggestions: (scope: SearchSuggestionScope, titles: [SearchSuggestion])?
    @Environment(AppRouter.self) private var router
    private var category: String { wrapper.state.category }
    private var titleSearch: Bool { ["all", "movie", "tv"].contains(category) }
    private var extensionAiSearch: Bool { onExitExtensionAiSearch != nil }
    private var aiSearchEnabled: Bool { extensionAiSearch || wrapper.state.aiSearchEnabled }
    private var isBrowsing: Bool { titleSearch && query.isEmpty && !aiSearchEnabled }
    private var items: [MediaItem] { wrapper.state.displayItems }
    private var suggestionScope: SearchSuggestionScope? {
        guard titleSearch, !aiSearchEnabled, !query.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty else { return nil }
        return SearchSuggestionScope(boundary: AppleViewModels.shared.nativeFeatures().catalogueContentBoundary(),
            language: preferences.state.appLanguage.code, category: category, filter: wrapper.state.filter,
            hideWatched: preferences.state.hideWatched, discoveryLoaded: wrapper.state.discoveryLoaded)
    }
    private var activeFilterCount: Int { max(0, Int(wrapper.state.filter.activeCount) - (wrapper.state.filter.mediaType == nil ? 0 : 1)) }
    private var historyKey: String { "search.history." + AppleViewModels.shared.nativeFeatures().owner() }
    private var prompt: String {
        if category == "lists" { return "Search lists or paste a Trakt URL" }
        if category == "sources" { return "Search your connected sources" }
        if category == "people" { return "Search people" }
        if aiSearchEnabled { return "Describe what you want to watch" }
        return category == "movie" ? "Search movies" : category == "tv" ? "Search TV shows" : "Movies, shows, people"
    }
    var body: some View {
        VStack(spacing: 0) {
            PhoneSearchToolbar(query: $query, prompt: prompt, identifier: "search.query.field", onSubmit: submit,
                aiEnabled: (titleSearch || extensionAiSearch) ? aiSearchEnabled : nil,
                onAiToggle: toggleAI) { compact in
                categoryMenu(compact: compact)
            } tools: {
                searchControls
            }
            if preferences.state.hideWatched && titleSearch {
                HStack {
                    Text("Watched titles hidden").foregroundStyle(.secondary)
                    Spacer()
                    Button("Show watched") { preferences.vm.setHideWatched(enabled: false) }
                }.font(.caption).padding(.horizontal, 16).padding(.vertical, 8)
            }
            if titleSearch || collections.state.activeList != nil { filterSummary }
            ScrollViewReader { scroll in
            ScrollView {
                LazyVStack(alignment: .leading, spacing: 24) {
                    if isBrowsing { discoveryGenres }
                    if category == "lists" {
                        SearchListsContent(store: collections, grid: gridLayout, query: query, filter: wrapper.state.filter)
                    } else if category == "sources" {
                        sourceContent
                    } else if category == "people" {
                        peopleContent
                    } else { titleResults }
                }.padding(16).id("search.results.top")
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity)
            .contentMargins(.bottom, 24, for: .scrollContent)
            .scrollDismissesKeyboard(.interactively)
            .accessibilityIdentifier("search.results.scroll")
            .onChange(of: query) { _, _ in scroll.scrollTo("search.results.top", anchor: .top) }
            .onChange(of: category) { _, _ in scroll.scrollTo("search.results.top", anchor: .top) }
            .onChange(of: wrapper.state.filter) { _, _ in
                if isBrowsing { scroll.scrollTo("search.results.top", anchor: .top) }
            }
            }
        }
        .localizedNavigationTitle("").applePersonalBackground().tint(AppleAccessTheme.accent).toolbar(.hidden, for: .navigationBar)
        .task(id: AppleViewModels.shared.nativeFeatures().owner()) {
            gridLayout.restore()
            if !extensionAiSearch { wrapper.viewModel.ensureDiscovery() }
            recent = UserDefaults.standard.stringArray(forKey: historyKey) ?? []
        }
        .task(id: suggestionScope) { [suggestionScope] in
            guard let scope = suggestionScope else { suggestions = nil; return }
            // Read the already-visible projection. Starting another Home wrapper would
            // also start its artwork and rating work while the user is typing.
            let home = KoinViewModelFactory.homeViewModel().state.value as? HomeUiState
            let search = wrapper.state
            let titles = await Task.detached(priority: .userInitiated) {
                // Watchlist rows bypass Hide Watched. Use discovery-only rows when it is on.
                var candidates = scope.hideWatched ? [] : Array((home?.watchlistItems ?? []).prefix(400))
                candidates += search.discoverResults.prefix(100)
                for shelf in (home?.shelves ?? []).prefix(10) { candidates += shelf.items.prefix(20) }
                var seen = Set<String>()
                let filtered = AppleViewModels.shared.nativeFeatures().searchFilteredItems(items: candidates, filter: scope.filter)
                return filtered.compactMap { item -> SearchSuggestion? in
                    guard seen.insert(item.appleGridID).inserted else { return nil }
                    return SearchSuggestion(item)
                }
            }.value
            guard !Task.isCancelled, self.suggestionScope == scope else { return }
            suggestions = (scope, titles)
        }
        #if DEBUG
        .task {
            if ProcessInfo.processInfo.arguments.contains("--torve-review-mode=list-detail") {
                for _ in 0..<150 {
                    if let list = collections.state.lists.first { collections.viewModel.open(list: list); break }
                    try? await Task.sleep(for: .milliseconds(100))
                }
            }
        }
        #endif
        .onContentLanguageChange { wrapper.viewModel.refreshLocalizedContent() }
        .onChange(of: router.incomingSearch) { _, value in consumeIncoming(value) }
        .onAppear {
            if !queryInitialized {
                if extensionAiSearch {
                    wrapper.viewModel.setAiSearchEnabled(enabled: true)
                    wrapper.viewModel.updateQuery(query: "")
                    wrapper.viewModel.selectCategory(category: extensionAiCategory)
                    query = extensionAiQuery
                    wrapper.viewModel.updateQuery(query: query)
                } else { query = wrapper.state.query }
                queryInitialized = true
            }
            consumeIncoming(router.incomingSearch)
            if ["lists", "sources"].contains(category) { collections.viewModel.search(value: query, sources: category == "sources") }
        }
        .onChange(of: query) { _, value in
            if ["lists", "sources"].contains(category) { collections.viewModel.search(value: value, sources: category == "sources") }
            else { wrapper.viewModel.updateQuery(query: value) }
        }
        .sheet(isPresented: $filters) { SearchFilterSheet(wrapper: wrapper) }
    }
    @ViewBuilder private var searchControls: some View {
        if titleSearch || collections.state.activeList != nil {
            Button { filters = true } label: {
                Image(systemName: "slider.horizontal.3")
                    .foregroundStyle(activeFilterCount > 0 ? AppleAccessTheme.accent : .primary)
                    .frame(width: 44, height: 44).contentShape(Rectangle())
            }.accessibilityLabel("Filters").accessibilityValue(String(activeFilterCount))
                .accessibilityIdentifier("search.filters.open")
        }
        ApplePosterGridControl(layout: gridLayout)
        VoiceSearchButton { query = $0; remember($0) }
    }
    private var discoveryGenres: some View {
        let selected = Set(wrapper.state.filter.genreIds.map(\.int32Value))
        let suggested: Set<Int32> = [16, 18, 27, 28, 35, 80, 99, 10751, 10759]
        let genres = AppleViewModels.shared.nativeFeatures().searchGenres(type: category)
            .filter { suggested.contains($0.id) || selected.contains($0.id) }
        return VStack(alignment: .leading, spacing: 4) {
            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 8) {
                    ForEach(genres, id: \.id) { genre in
                        let isSelected = selected.contains(genre.id)
                        Button { wrapper.viewModel.toggleDiscoveryGenre(genreId: genre.id) } label: {
                            AppleUIText(genre.name).font(.subheadline.weight(.medium))
                                .padding(.horizontal, 14).padding(.vertical, 8)
                                .background(isSelected ? AppleAccessTheme.accent.opacity(0.2) : SVColor.surfaceVariant, in: Capsule())
                                .foregroundStyle(isSelected ? AppleAccessTheme.accent : Color.primary)
                                .frame(minHeight: 44).contentShape(Rectangle())
                        }.buttonStyle(.plain)
                            .accessibilityAddTraits(isSelected ? .isSelected : [])
                            .accessibilityIdentifier("search.discovery.genre.\(genre.id)")
                    }
                }
            }
        }.accessibilityIdentifier("search.discovery.genres")
    }
    @ViewBuilder private var titleResults: some View {
        let matches = matchingTitles
        suggestedTitles(matches)
        // The shared grid still represents discovery for one character.
        // Keep local matches actionable while awaiting an online result.
        if !aiSearchEnabled && !query.isEmpty && (query.count < 2 || wrapper.state.query != query) {
            if matches.isEmpty { Text("Title suggestions appear as you type").font(.subheadline).foregroundStyle(.secondary) }
            else { posterGrid(matches, paginate: false) }
        } else if !matches.isEmpty && items.isEmpty && wrapper.state.peopleResults.isEmpty && wrapper.state.error == nil {
            posterGrid(matches, paginate: false)
        } else { titlesContent }
    }
    private var matchingTitles: [MediaItem] {
        guard let scope = suggestionScope else { return [] }
        let classifier = ContentPolicyFilter(family: nil, watched: nil)
        guard !classifier.isSensitiveQuery(query: query) else { return [] }
        let term = SearchTitleKey(query.trimmingCharacters(in: .whitespacesAndNewlines), year: nil)
        let local = suggestions?.scope == scope ? suggestions?.titles ?? [] : []
        var current = wrapper.state.query == query ? Array(wrapper.state.results.prefix(24)) : []
        if scope.filter.isActive && !current.isEmpty {
            current = AppleViewModels.shared.nativeFeatures().searchFilteredItems(items: current, filter: scope.filter)
        }
        let family = AppleViewModels.shared.familyControls()
        var ranks: [Int: [MediaItem]] = [:]
        var seen = Set<String>()
        for candidate in [current.map(SearchSuggestion.init), local].joined() {
            guard let rank = candidate.key.rank(for: term), (ranks[rank]?.count ?? 0) < 5 else { continue }
            let item = candidate.item
            guard (category == "all" || item.type == (category == "tv" ? .series : .movie)),
                  item.catalogueNotice == nil, !item.isContentPlaceholder, !item.isStubDetail,
                  seen.insert(item.appleGridID).inserted,
                  classifier.classify(item: item, sourceType: .localLibrary, strictUnknown: false) == .safe,
                  family.allows(item: item, source: item.familySourceKey) else { continue }
            ranks[rank, default: []].append(item)
        }
        return Array(ranks.keys.sorted().flatMap { ranks[$0] ?? [] }.prefix(5))
    }
    @ViewBuilder private func suggestedTitles(_ matches: [MediaItem]) -> some View {
        if !matches.isEmpty {
            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 8) {
                    ForEach(matches, id: \.appleGridID) { item in
                        Button {
                            query = item.title
                            wrapper.viewModel.updateQuery(query: item.title)
                            remember(item.title)
                        } label: {
                            Text(item.title + (item.year.map { " · \($0)" } ?? ""))
                                .font(.subheadline).lineLimit(1).padding(.horizontal, 12).frame(minHeight: 44)
                                .background(.quaternary, in: Capsule())
                        }.buttonStyle(.plain).accessibilityIdentifier("search.suggestion.\(item.id)")
                    }
                }.padding(.vertical, 6)
            }.accessibilityLabel("Suggested titles")
        }
    }
    private func categoryMenu(compact: Bool) -> some View {
        let choices = extensionAiSearch ? Array(SearchCategoryChoice.all.prefix(3)) : SearchCategoryChoice.all
        let current = choices.first { $0.id == category } ?? choices[0]
        return Menu {
            ForEach(choices) { choice in
                Button { select(choice.id) } label: {
                    Label(LocalizedStringKey(choice.title), systemImage: category == choice.id ? "checkmark" : choice.icon)
                }.accessibilityIdentifier("search.category.\(choice.id)")
            }
        } label: {
            HStack(spacing: 6) {
                Image(systemName: current.icon)
                if !compact {
                    Text(LocalizedStringKey(current.title)).font(.subheadline.bold()).lineLimit(1)
                    Image(systemName: "chevron.down").font(.caption)
                }
            }.frame(minWidth: 44, maxWidth: compact ? 44 : .infinity, minHeight: 44)
        }.accessibilityLabel("Search scope").accessibilityValue(Text(LocalizedStringKey(current.title)))
    }
    @ViewBuilder private var filterSummary: some View {
        if activeFilterCount > 0 {
            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 8) {
                    Button { filters = true } label: { Label(summary, systemImage: "slider.horizontal.3").font(.caption.weight(.medium)) }
                    Button { wrapper.viewModel.clearFilters() } label: { Image(systemName: "xmark.circle.fill") }.accessibilityLabel("Clear all search filters")
                }.padding(.horizontal, 16).padding(.vertical, 8)
            }
        }
    }
    private var summary: String {
        let f = wrapper.state.filter
        var parts: [String] = []
        let genres = AppleViewModels.shared.nativeFeatures().searchGenres(type: f.mediaType ?? "all")
        let ids = Set(f.genreIds.map { $0.int32Value })
        parts += genres.filter { ids.contains($0.id) }.map(\.name)
        if let score = f.minImdbScore { parts.append(String(format: "IMDb %.1f+", score.floatValue)) }
        if let score = f.minTmdbScore { parts.append(String(format: "TMDB %.1f+", score.floatValue)) }
        if f.yearFrom != nil || f.yearTo != nil { parts.append("\(f.yearFrom?.stringValue ?? "Any")–\(f.yearTo?.stringValue ?? "now")") }
        if let certification = f.certification { parts.append(f.certificationCountry + " " + certification) }
        if let runtime = f.runtimeFilter { parts.append(runtime.label) }
        if f.sortBy.name != "RELEVANCE" { parts.append(f.sortBy.label) }
        return parts.isEmpty ? "Filters applied" : parts.joined(separator: " · ")
    }
    @ViewBuilder private var titlesContent: some View {
        if let error = wrapper.state.error, !items.isEmpty {
            HStack {
                Text(LocalizedStringKey(error)).font(.callout)
                Button("Try again") { wrapper.viewModel.retry() }
            }
        }
        // Keep the result surface stable while new title requests run.
        if query.count >= 2 && !wrapper.state.hasActiveSearch && items.isEmpty && wrapper.state.error == nil && !wrapper.state.aiSearchEnabled {
            Text("Title suggestions appear as you type").font(.subheadline).foregroundStyle(.secondary)
        }
        if aiSearchEnabled && wrapper.state.isSearching && items.isEmpty {
            ProgressView("Finding titles…").frame(maxWidth: .infinity, minHeight: 88)
        } else if wrapper.state.awaitingAiSubmission || (extensionAiSearch && query.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty) {
            ContentUnavailableView("Describe your next watch", systemImage: "sparkles", description: Text("Enter a description, then tap Search on the keyboard."))
        } else if let error = wrapper.state.error, items.isEmpty {
            ContentUnavailableView(label: { Label("Search unavailable", systemImage: "wifi.exclamationmark") },
                description: { Text(LocalizedStringKey(error)) }, actions: { Button("Try again") { wrapper.viewModel.retry() } })
        } else if isBrowsing && items.isEmpty && (wrapper.state.isDiscovering || !wrapper.state.discoveryLoaded) {
            ProgressView("Loading titles…").frame(maxWidth: .infinity, minHeight: 88)
        } else if isBrowsing && items.isEmpty && activeFilterCount > 0 && !wrapper.state.discoverHasMore {
            ContentUnavailableView(label: { Label("No titles match this filter.", systemImage: "slider.horizontal.3") },
                description: { EmptyView() }, actions: { Button("Clear filters") { wrapper.viewModel.clearFilters() } })
        } else if items.isEmpty && !wrapper.state.isSearching && !wrapper.state.isDiscovering &&
                    (query.count < 2 ? !wrapper.state.discoverHasMore : wrapper.state.hasActiveSearch) && wrapper.state.peopleResults.isEmpty {
            ContentUnavailableView("No matches", systemImage: "magnifyingglass", description: Text("Try another search or change your filters."))
        }
        if category == "all" {
            if isBrowsing || aiSearchEnabled {
                titleSection("Movies", type: .movie, category: "movie")
                titleSection("TV Shows", type: .series, category: "tv")
            } else {
                // Preserve the combined relevance order of the title search.
                posterGrid(items)
            }
            if !wrapper.state.peopleResults.isEmpty {
                sectionHeader("People", category: "people")
                peopleGrid(Array(wrapper.state.peopleResults.prefix(6)), paginate: false)
            }
            if canLoadMore { loadMoreButton }
        } else {
            posterGrid(items)
            if canLoadMore { loadMoreButton }
        }
        if wrapper.state.isLoadingMore { ProgressView().frame(maxWidth: .infinity) }
        if let error = wrapper.state.error, !items.isEmpty {
            HStack {
                Label(LocalizedStringKey(error), systemImage: "wifi.exclamationmark").font(.footnote).foregroundStyle(.secondary)
                Spacer()
                Button("Try again") { wrapper.viewModel.retry() }
            }
        }
        if query.isEmpty && !recent.isEmpty {
            VStack(alignment: .leading, spacing: 8) {
                HStack {
                    Text("Recent searches").font(.subheadline.weight(.medium)).accessibilityAddTraits(.isHeader)
                    Spacer()
                    Button("Clear") { recent = []; UserDefaults.standard.removeObject(forKey: historyKey) }.font(.caption)
                }
                ScrollView(.horizontal, showsIndicators: false) {
                    HStack {
                        ForEach(recent, id: \.self) { term in
                            Button { query = term; submit() } label: {
                                Label(term, systemImage: "clock").font(.caption).padding(8).background(.quaternary, in: Capsule())
                            }
                        }
                    }
                }
            }
        }
    }
    private var canLoadMore: Bool {
        let state = wrapper.state
        return !state.awaitingAiSubmission && !state.isSearching && !state.isDiscovering &&
            (query.count >= 2 ? state.hasActiveSearch && state.searchHasMore : state.discoverHasMore)
    }
    private var loadMoreButton: some View {
        Button("Load more results") { wrapper.viewModel.loadMore() }
            .frame(maxWidth: .infinity, minHeight: 44)
            .disabled(wrapper.state.isLoadingMore)
            .accessibilityIdentifier("search.loadMore")
    }
    @ViewBuilder private func titleSection(_ title: String, type: MediaType, category: String) -> some View {
        let matching = items.filter { $0.type == type }
        if !matching.isEmpty {
            VStack(alignment: .leading, spacing: 12) {
                sectionHeader(title, category: category)
                if isBrowsing {
                    ScrollView(.horizontal, showsIndicators: false) {
                        LazyHStack(alignment: .top, spacing: 12) {
                            ForEach(matching, id: \.appleGridID) { item in posterLink(item).frame(width: max(104, min(140, preferences.cardWidth))) }
                        }
                    }
                } else {
                    posterGrid(matching, paginate: false)
                }
            }
        }
    }
    private func sectionHeader(_ title: String, category: String) -> some View {
        Button { select(category) } label: {
            HStack { AppleUIText(title).font(.title3.bold()); Spacer(); Text("See all").font(.caption); Image(systemName: "chevron.right").font(.caption) }
                .foregroundStyle(.primary)
        }.buttonStyle(.plain).accessibilityAddTraits(.isHeader).accessibilityIdentifier("search.section.\(category)")
    }
    private func posterLink(_ item: MediaItem) -> some View {
        Button {
            router.navigate(to: .media(ExtensionCardRatings.selection(item, language: preferences.state.appLanguage.code)))
        } label: { PosterCard(item: item) }
            .buttonStyle(.plain).accessibilityIdentifier("search.result.\(item.id)")
    }
    private func posterGrid(_ items: [MediaItem], paginate: Bool = true) -> some View {
        LazyVGrid(columns: gridLayout.columns(minimum: preferences.cardWidth, spacing: CGFloat(preferences.cardStyle.appearance.cardSpacingDp)), alignment: .leading, spacing: 16) {
            ForEach(items, id: \.appleGridID) { item in
                posterLink(item).onAppear {
                    if paginate && item.appleGridID == items.last?.appleGridID { wrapper.viewModel.loadMore() }
                }
            }
        }
    }
    @ViewBuilder private var peopleContent: some View {
        if wrapper.state.isSearching && wrapper.state.peopleResults.isEmpty { ProgressView().frame(maxWidth: .infinity) }
        if let error = wrapper.state.error { Text(LocalizedStringKey(error)); Button("Try again") { wrapper.viewModel.retry() } }
        if wrapper.state.peopleResults.isEmpty && !wrapper.state.isSearching { ContentUnavailableView("No people found", systemImage: "person.crop.circle", description: Text("Try a different name.")) }
        peopleGrid(wrapper.state.peopleResults, paginate: true)
    }
    private func peopleGrid(_ people: [PersonSummary], paginate: Bool) -> some View {
        LazyVGrid(columns: [GridItem(.adaptive(minimum: 90), spacing: 16)], alignment: .leading, spacing: 24) {
            ForEach(people, id: \.id) { person in
                NavigationLink(value: Route.person(personId: person.id)) {
                    VStack(spacing: 8) {
                        AppleCachedImage(url: URL(string: person.profileUrl ?? "")) { phase in
                            if let image = phase.image { image.resizable().scaledToFill() }
                            else { Image(systemName: "person.crop.circle.fill").resizable().scaledToFit().foregroundStyle(.secondary) }
                        }.frame(height: 100).frame(maxWidth: 100).clipShape(Circle())
                        Text(person.name).font(.caption).lineLimit(2).multilineTextAlignment(.center).frame(maxWidth: .infinity)
                    }
                }.buttonStyle(.plain).onAppear { if paginate && person.id == people.last?.id { wrapper.viewModel.loadMore() } }
            }
        }
    }
    @ViewBuilder private var sourceContent: some View {
        if collections.state.sources.isEmpty && !collections.state.busy {
            ContentUnavailableView("No search sources", systemImage: "puzzlepiece.extension", description: Text("Connect a search-capable extension in Settings. Only sources allowed for this profile appear here."))
        } else {
            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 8) {
                    ForEach(collections.state.sources, id: \.id) { source in
                        Button { collections.viewModel.selectSource(id: source.id) } label: {
                            VStack(alignment: .leading, spacing: 3) { Text(source.title).font(.subheadline.weight(.medium)); Text(source.subtitle).font(.caption).foregroundStyle(.secondary) }
                                .padding(10).background(collections.state.sourceId == source.id ? AppleAccessTheme.accent.opacity(0.18) : Color.primary.opacity(0.06), in: RoundedRectangle(cornerRadius: 10))
                        }.buttonStyle(.plain).accessibilityAddTraits(collections.state.sourceId == source.id ? .isSelected : [])
                    }
                }
            }
            if query.trimmingCharacters(in: .whitespacesAndNewlines).count < 2 { Text("Enter a title or description to search the selected source.").font(.subheadline).foregroundStyle(.secondary) }
        }
        if collections.state.busy { ProgressView().frame(maxWidth: .infinity) }
        if let error = collections.state.error { Text(LocalizedStringKey(error)); Button("Try again") { collections.viewModel.search(value: query, sources: true) } }
        if collections.state.items.isEmpty && !collections.state.busy && query.count >= 2 && !collections.state.sources.isEmpty { ContentUnavailableView("No matches", systemImage: "magnifyingglass") }
        posterGrid(collections.state.items)
    }
    private func select(_ value: String) {
        wrapper.viewModel.selectCategory(category: value)
        wrapper.viewModel.updateQuery(query: query)
        if ["lists", "sources"].contains(value) { collections.viewModel.search(value: query, sources: value == "sources") }
    }
    private func toggleAI() {
        if let onExitExtensionAiSearch {
            wrapper.viewModel.updateQuery(query: "")
            wrapper.viewModel.setAiSearchEnabled(enabled: false)
            onExitExtensionAiSearch(query)
        } else {
            wrapper.viewModel.setAiSearchEnabled(enabled: !wrapper.state.aiSearchEnabled)
        }
    }
    private func submit() {
        if ["lists", "sources"].contains(category) { collections.viewModel.search(value: query, sources: category == "sources") }
        else { wrapper.viewModel.updateQuery(query: query); wrapper.viewModel.submitSearch() }
        remember()
    }
    private func consumeIncoming(_ value: String?) {
        guard let value, !value.isEmpty else { return }
        select("all"); query = value; router.incomingSearch = nil
    }
    private func remember(_ value: String? = nil) {
        let term = (value ?? query).trimmingCharacters(in: .whitespacesAndNewlines)
        guard term.count >= 2 else { return }
        recent = Array(([term] + recent.filter { $0 != term }).prefix(12)); UserDefaults.standard.set(recent, forKey: historyKey)
    }
}
