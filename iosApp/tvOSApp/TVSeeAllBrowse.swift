import SwiftUI
import shared

/// One fixed reading area and one focus system for both See All poster modes.
struct TVSeeAllBrowse: View {
    let title: String
    let category: String
    @ObservedObject var wrapper: SeeAllViewModelWrapper
    @ObservedObject var layout: ApplePosterGridState
    @ObservedObject private var preferences = ApplePreferencesStore.shared
    @ObservedObject private var preview = TVFocusPreviewStore.shared
    @ObservedObject private var configuration = ExtensionCardRatingsConfiguration.shared
    @StateObject private var presentation = TVSeeAllPresentation()
    @FocusState private var focus: String?
    @State private var rememberedPoster: String?
    @State private var controlReturnPoster: String?
    @State private var heroID: String?
    @State private var selectedItem: MediaItem?
    @State private var width: CGFloat = 1600
    @State private var viewportHeight: CGFloat = 520
    @State private var stableOrder = TVStablePosterOrder()
    private var incomingItems: [MediaItem] { wrapper.displayedItems.filter { $0.catalogueNotice == nil } }
    private var items: [MediaItem] { stableOrder.ordered(incomingItems, id: { $0.appleGridID }) }
    private var orderingIntent: String { scope + "|" + wrapper.state.sortMode.name + "|" + (wrapper.state.filterMinImdb?.stringValue ?? "any") + "|" + selectedGenre }
    private var selectedGenre: String { (wrapper.state.filterGenreIds.first as? KotlinInt)?.stringValue ?? "" }
    private var genreSelection: Binding<String> {
        Binding(get: { selectedGenre }, set: { value in
            wrapper.viewModel.selectGenre(genreId: Int32(value).map { KotlinInt(value: $0) })
            rememberedPoster = nil; controlReturnPoster = nil; heroID = nil
        })
    }
    private func posterID(_ item: MediaItem) -> String { "seeAll_" + item.appleGridID }
    private var hero: MediaItem? { items.first { $0.appleGridID == heroID } ?? items.first }
    private var spacing: CGFloat { max(24, CGFloat(preferences.cardStyle.appearance.cardSpacingDp)) }
    private var normalCardWidth: CGFloat {
        let available = (width - CGFloat(columns - 1) * spacing) / CGFloat(columns)
        // Native focus tracks the artwork button; keep room for the full caption.
        let style = preferences.cardStyle
        let captionSpace: CGFloat = 116 + (style.ratingPrefs.pillPosition == .outside ? 36 : 0)
            + (style.appearance.showYear && style.appearance.yearPosition == .below ? 32 : 0)
        return min(available, max(100, (viewportHeight - captionSpace) * preferences.cardAspect))
    }
    private var focusedRow: String? {
        guard !preview.enabled("page:seeAll"), let index = items.firstIndex(where: { posterID($0) == focus }) else { return nil }
        return posterID(items[(index / columns) * columns])
    }
    private var minimumWidth: CGFloat { max(120, 220 * preferences.cardWidth / 140) }
    private var columns: Int {
        if layout.count > 0 { return layout.count }
        let fitting = max(1, Int((width + spacing) / (minimumWidth + spacing)))
        let selected = Int(preferences.cardStyle.appearance.postersPerRow)
        return selected > 0 ? (preview.enabled("page:seeAll") ? selected : min(selected, fitting)) : fitting
    }
    private var scope: String {
        AppleViewModels.shared.nativeFeatures().owner() + "|" + preferences.state.appLanguage.code + "|" + configuration.revision
    }
    private var requestKey: String { scope + wrapper.state.items.map(\.appleGridID).joined(separator: "|") }
    private var sort: Binding<String> {
        Binding(get: { wrapper.state.sortMode.name }, set: {
            AppleViewModels.shared.nativeFeatures().seeAllSort(vm: wrapper.viewModel, mode: $0)
            stableOrder.update(incomingItems.map(\.appleGridID), reset: true)
            rememberedPoster = nil; controlReturnPoster = nil; heroID = nil
        })
    }
    private var minimumRating: Binding<String> {
        Binding(get: { wrapper.state.filterMinImdb.map { String(format: "%.1f", $0.floatValue) } ?? "0" }, set: {
            wrapper.viewModel.setMinimumImdb(value: $0 == "0" ? nil : KotlinFloat(value: Float($0) ?? 0))
            stableOrder.update(incomingItems.map(\.appleGridID), reset: true)
            rememberedPoster = nil; controlReturnPoster = nil; heroID = nil
        })
    }
    var body: some View {
        VStack(alignment: .leading, spacing: 22) {
                HStack(spacing: 24) {
                    resultStatus
                    Spacer(minLength: 24)
                    browseControls
                }.frame(height: 64)
            HStack(alignment: .top, spacing: 32) {
            ScrollViewReader { scroll in
                ScrollView {
                    LazyVStack(alignment: .leading, spacing: 24) {
                        if wrapper.state.isLoading && items.isEmpty { ProgressView() }
                        if items.isEmpty && !wrapper.state.isLoading {
                            AppleUIText(presentation.active > 0 ? "Checking IMDb ratings…" : "No matching titles")
                                .font(AppleTypography.title3)
                            HStack(spacing: 20) {
                                Button("Clear filters") { wrapper.viewModel.clearFilters() }
                                    .accessibilityIdentifier("seeAll.filters.clear")
                                Button("Reload catalogue") { wrapper.viewModel.loadSection(sectionId: category, force: true) }
                                    .accessibilityIdentifier("seeAll.retry")
                            }.buttonStyle(AppleAccessButtonStyle(compact: true))
                        }
                        ForEach(wrapper.displayedItems.filter { $0.catalogueNotice != nil }, id: \.appleGridID) {
                            AppleCatalogueNotice(message: $0.catalogueNotice ?? "This extension could not return titles.")
                        }
                        if preview.enabled("page:seeAll") {
                            TVFocusPreviewRows(rows: items.map { TVRow.preview(item: $0) }, prefix: "seeAll", columns: columns,
                                focus: $focus, appeared: { row in
                                    if let item = items.first(where: { $0.appleGridID == row.id }) { appeared(item) }
                                }, verticalMove: movePoster, availability: { row in items.first { $0.appleGridID == row.id } }) { row in
                                    selectedItem = items.first { $0.appleGridID == row.id }
                                }
                        } else {
                            LazyVGrid(columns: Array(repeating: GridItem(.flexible(minimum: 0), spacing: spacing), count: columns), spacing: 26) {
                                ForEach(items, id: \.appleGridID) { item in
                                    AppleMediaCard(title: item.title, artwork: item.posterUrl, releaseYear: item.year?.intValue,
                                        width: minimumWidth, gridWidth: normalCardWidth,
                                        ratings: preferences.ratings(item), mediaID: item.id,
                                        mediaType: item.type == .series ? "tv" : "movie", focusBinding: $focus,
                                        focusID: posterID(item), focusScaleLimit: 1.04,
                                        move: { movePoster(posterID(item), $0) }) { selectedItem = item }
                                        .id(posterID(item)).accessibilityIdentifier("seeAll.result." + item.appleGridID)
                                        .onAppear { appeared(item) }
                                        .onDisappear { wrapper.disappeared(item.appleGridID) }
                                }
                            }
                        }
                        if wrapper.state.hasMore {
                            HStack(spacing: 16) {
                                if wrapper.state.isLoading {
                                    ProgressView("Loading more…").accessibilityIdentifier("seeAll.loading")
                                } else {
                                    Button("Load more") { wrapper.requestNextPage(retry: true) }
                                        .buttonStyle(AppleAccessButtonStyle(compact: true))
                                        .accessibilityIdentifier("grid.seeAll.loadMore")
                                }
                            }.frame(height: 64)
                                // The first complete source page may duplicate every preview poster.
                                .task(id: wrapper.state.page) { wrapper.requestNextPage() }
                        }
                    }.padding(.horizontal, 8).padding(.top, 12).padding(.bottom, max(36, viewportHeight))
                }.clipped().accessibilityIdentifier("grid.seeAll.results")
                    .onGeometryChange(for: CGSize.self) { $0.size } action: { value in
                        // Lazy-grid preferences can report zero during updates.
                        // Measure the viewport for both normal and preview modes.
                        if value.width > 16 { width = value.width - 16 }
                        if value.height > 150 { viewportHeight = value.height }
                    }
                    .onChange(of: focusedRow) { _, row in
                        guard let row else { return }
                        // Align once per vertical row change, keeping the whole
                        // card/caption visible and clearing the preceding captions.
                        withAnimation(.easeOut(duration: 0.18)) { scroll.scrollTo(row, anchor: .top) }
                    }
            }
            if !preview.enabled("page:seeAll") {
                TVBrowseHero(item: hero, identifier: "seeAll.sideHero").frame(width: 420)
            }
            }
        }.padding(.horizontal, preview.enabled("page:seeAll") ? 32 : 80).padding(.top, 12)
            .background {
                if preview.enabled("page:seeAll"), let address = hero?.backdropUrl, let url = URL(string: address) {
                    GeometryReader { geometry in
                        AppleCachedImage(url: url, maxPixelSize: 1920) { $0.resizable().scaledToFill() } placeholder: { Color.clear }
                            .frame(width: geometry.size.width, height: geometry.size.height).clipped()
                            .overlay(.black.opacity(0.78))
                    }.ignoresSafeArea()
                }
            }
            .task(id: requestKey) {
                await presentation.warm(wrapper.state.items, wrapper: wrapper, section: category, scope: scope,
                    language: preferences.state.appLanguage.code)
            }
            .task(id: hero?.appleGridID) {
                if let item = hero { await presentation.load(item, wrapper: wrapper, section: category, scope: scope,
                    language: preferences.state.appLanguage.code, details: true) }
            }
            .onChange(of: focus) { _, value in
                if let item = items.first(where: { posterID($0) == value }) {
                    rememberedPoster = value; heroID = item.appleGridID
                }
            }
            .onChange(of: incomingItems.map(\.appleGridID), initial: true) { _, ids in stableOrder.update(ids) }
            .onChange(of: orderingIntent) { _, _ in stableOrder.update(incomingItems.map(\.appleGridID), reset: true) }
            .onChange(of: items.map(\.appleGridID), initial: true) { _, _ in
                if focus == nil { focus = items.first.map(posterID) ?? "seeAll.sort" }
                if let rememberedPoster, !items.contains(where: { posterID($0) == rememberedPoster }) {
                    self.rememberedPoster = nil; heroID = nil
                    if focus?.hasPrefix("seeAll_") == true { focus = items.first.map(posterID) ?? "seeAll.rating" }
                }
            }
            .navigationDestination(isPresented: Binding(get: { selectedItem != nil }, set: { if !$0 { selectedItem = nil } })) {
                if let item = selectedItem { TelevisionRoot(initialItem: item) }
            }
            .onChange(of: selectedItem == nil) { _, closed in
                if closed { DispatchQueue.main.asyncAfter(deadline: .now() + 0.25) { returnToPosters() } }
            }
    }
    private var browseControls: some View {
                HStack(spacing: 16) {
                    TVChoicePicker(title: "Sort", identifier: "seeAll.sort", selection: sort,
                        options: [TVChoiceOption(id: "DEFAULT", label: "Recommended"), TVChoiceOption(id: "IMDB_DESC", label: "Highest IMDb rating"),
                                  TVChoiceOption(id: "A_Z", label: "A–Z"), TVChoiceOption(id: "Z_A", label: "Z–A"),
                                  TVChoiceOption(id: "YEAR_DESC", label: "Newest"), TVChoiceOption(id: "YEAR_ASC", label: "Oldest")],
                        icon: "arrow.up.arrow.down", focusBinding: $focus, move: { if $0 == .down { returnToPosters(fromControls: true) } })
                    if !wrapper.shelfGenres.isEmpty {
                        TVChoicePicker(title: "Genre", identifier: "seeAll.genre", selection: genreSelection,
                            options: [TVChoiceOption(id: "", label: "All genres")] + wrapper.shelfGenres.map {
                                TVChoiceOption(id: String($0.id), label: $0.name)
                            }, icon: "tag", focusBinding: $focus, move: { if $0 == .down { returnToPosters(fromControls: true) } })
                    }
                    TVChoicePicker(title: "Minimum IMDb rating", identifier: "seeAll.rating", selection: minimumRating,
                        options: [TVChoiceOption(id: "0", label: "Any rating")] + [5.0,6.0,6.5,7.0,7.5,8.0,8.5,9.0].map {
                            TVChoiceOption(id: String(format: "%.1f", $0), label: String(format: "%.1f or higher", $0))
                        }, icon: "line.3.horizontal.decrease", focusBinding: $focus, move: { if $0 == .down { returnToPosters(fromControls: true) } })
                    ApplePosterGridControl(layout: layout, focusBinding: $focus, move: { if $0 == .down { returnToPosters(fromControls: true) } })
                    if preview.enabled("page:seeAll") {
                        TVChoicePicker(title: "Focus preview size", identifier: "seeAll.previewSize",
                            selection: Binding(get: { preview.size.rawValue }, set: { preview.setSize($0) }),
                            options: TVFocusPreviewSize.allCases.map { TVChoiceOption(id: $0.rawValue, label: $0.title) },
                            icon: "arrow.up.left.and.arrow.down.right", focusBinding: $focus,
                            move: { if $0 == .down { returnToPosters(fromControls: true) } })
                    }
                }.fixedSize()
    }
    private var resultStatus: some View {
            HStack(spacing: 18) {
                Text("\(items.count) titles").accessibilityIdentifier("seeAll.resultCount")
                if let genre = wrapper.shelfGenres.first(where: { String($0.id) == selectedGenre }) { AppleUIText(genre.name) }
                if let rating = wrapper.state.filterMinImdb { Text(String(format: "IMDb %.1f+", rating.floatValue)) }
                if presentation.active > 0 { ProgressView().scaleEffect(0.6); Text("Updating details") }
            }.font(AppleTypography.caption).foregroundStyle(AppleAccessTheme.muted)
    }
    private func returnToPosters(fromControls: Bool = false) {
        let remembered = fromControls ? controlReturnPoster ?? rememberedPoster : rememberedPoster
        let target = remembered.flatMap { id in items.contains { posterID($0) == id } ? id : nil } ?? items.first.map(posterID) ?? "seeAll.rating"
        // Apply after tvOS finishes its geometric move to the nearest poster.
        DispatchQueue.main.async { focus = target }
    }
    private func movePoster(_ origin: String, _ direction: MoveCommandDirection) {
        guard let index = items.firstIndex(where: { posterID($0) == origin }) else { return }
        #if DEBUG
        TVExpandedReceipt.write("see-all-move.json", ["origin": origin, "direction": String(describing: direction),
            "index": index, "columns": columns, "width": width, "focus": focus ?? ""])
        #endif
        if direction == .up {
            rememberedPoster = origin
            if index < columns { controlReturnPoster = origin }
            let target = index < columns ? "seeAll.sort" : posterID(items[index - columns])
            DispatchQueue.main.async { focus = target }
        } else if direction == .down {
            let next = index + columns
            if next < items.count {
                let target = posterID(items[next]); DispatchQueue.main.async { focus = target }
            } else if wrapper.state.hasMore {
                wrapper.requestNextPage(retry: true)
                DispatchQueue.main.async { focus = origin }
            }
        }
    }
    private func appeared(_ item: MediaItem) {
        wrapper.appeared(item.appleGridID, columns: columns)
        if let index = items.firstIndex(where: { $0.appleGridID == item.appleGridID }), index >= max(0, items.count - columns * 2) {
            wrapper.requestNextPage()
        }
    }
}

/// Enrich the view model itself: a badge-only cache cannot drive IMDb filters.
@MainActor private final class TVSeeAllPresentation: ObservableObject {
    @Published private(set) var active = 0
    private var completed = Set<String>()
    private var inFlight = Set<String>()
    func warm(_ items: [MediaItem], wrapper: SeeAllViewModelWrapper, section: String, scope: String, language: String) async {
        let candidates = items.filter { $0.catalogueNotice == nil && !$0.hasAppleIMDbScore }
        await AppleIMDbEnrichment.prime(Array(candidates.prefix(24)))
        let batchSize = AppleIMDbBatch.batchSize
        for offset in stride(from: 0, to: candidates.count, by: batchSize) {
            guard !Task.isCancelled else { return }
            await withTaskGroup(of: Void.self) { group in
                for item in candidates.dropFirst(offset).prefix(batchSize) {
                    group.addTask { await self.load(item, wrapper: wrapper, section: section, scope: scope, language: language) }
                }
            }
        }
    }
    func load(_ seed: MediaItem, wrapper: SeeAllViewModelWrapper, section: String, scope: String, language: String, details: Bool = false) async {
        let key = scope + "|" + seed.appleGridID + "|" + (seed.metadataSourceKey ?? "") + (details ? "|detail" : "|rating")
        while inFlight.contains(key) {
            do { try await Task.sleep(for: .milliseconds(50)) } catch { return }
        }
        guard !Task.isCancelled, !completed.contains(key) else { return }
        inFlight.insert(key); active += 1
        defer { inFlight.remove(key); active -= 1 }
        do {
            let features = AppleViewModels.shared.nativeFeatures()
            let currentScope = { features.owner() + "|" + ApplePreferencesStore.shared.state.appLanguage.code + "|" + ExtensionCardRatingsConfiguration.shared.revision }
            guard scope == currentScope() else { return }
            var resolved = seed
            if details {
                let json = try await features.catalogueDetail(seedJSON: AppleCatalogueDetail.shared.encode(item: seed), language: language)
                resolved = AppleCatalogueDetail.shared.decode(value: json)
                if let enriched = await AppleIMDbEnrichment.fill(resolved) { resolved = enriched }
            } else if let enriched = await ExtensionCardRatings.resolve(seed, language: language) {
                resolved = enriched
            }
            guard !Task.isCancelled, scope == currentScope() else { return }
            if details || resolved.hasAppleIMDbScore {
                wrapper.viewModel.mergePresentation(sectionId: section, seed: seed, resolved: resolved)
            }
            completed.insert(key)
        } catch { /* Keep the source record; missing IMDb is never replaced with another provider's score. */ }
    }
}
