import SwiftUI
import shared

struct WatchlistScreen: View {
    var showCollectionHelp: (() -> Void)?
    @StateObject private var wrapper: WatchlistViewModelWrapper
    @StateObject private var watching = WatchingHubViewModelWrapper()
    @StateObject private var gridLayout = ApplePosterGridState(page: "watchlist")
    @ObservedObject private var preferences = ApplePreferencesStore.shared
    @Environment(AppRouter.self) private var router
    @Environment(\.phoneTabActive) private var tabActive
    @Environment(\.scenePhase) private var scenePhase
    private var ratingsKey: String {
        AppleViewModels.shared.nativeFeatures().owner() + "|" + wrapper.state.items.map { "\($0.mediaId):\($0.mediaType.name)" }.joined(separator: "|")
    }

    private let segments = ["Watchlist", "In Progress", "History"]
    private var continuing: [ContinueWatchingEntry] {
        AppleContinueWatching.shared.scopedEntries(progress: wrapper.inProgressItems, watching: watching.state,
            progressOwner: wrapper.progressOwner, currentOwner: AppleViewModels.shared.nativeFeatures().owner())
    }

    init(showCollectionHelp: (() -> Void)? = nil, wrapper: WatchlistViewModelWrapper? = nil) {
        self.showCollectionHelp = showCollectionHelp
        var reviewSegment: Int?
        #if DEBUG
        let arguments = ProcessInfo.processInfo.arguments
        if arguments.contains("--torve-watch-history-review") { reviewSegment = 2 }
        else if arguments.contains("--torve-watch-progress-review") { reviewSegment = 1 }
        #endif
        _wrapper = StateObject(wrappedValue: Self.pageModel(existing: wrapper, reviewSegment: reviewSegment))
    }
    private static func pageModel(existing: WatchlistViewModelWrapper?, reviewSegment: Int?) -> WatchlistViewModelWrapper {
        let model = existing ?? WatchlistViewModelWrapper()
        if let reviewSegment { model.selectedSegment = reviewSegment }
        return model
    }

    var body: some View {
        VStack(spacing: 0) {
            CompactSearchField(prompt: "Search your library", text: $wrapper.query, identifier: "watchlist.search.field")
            // Segmented Picker
            Picker("Tab", selection: $wrapper.selectedSegment) {
                ForEach(0..<segments.count, id: \.self) { index in
                    Text(segments[index]).tag(index)
                }
            }
            .pickerStyle(.segmented)
            .padding(.horizontal)
            .padding(.vertical, 8)

            // Tab Content
            switch wrapper.selectedSegment {
            case 0:
                watchlistContent
            case 1:
                inProgressContent
            case 2:
                historyContent
            default:
                EmptyView()
            }
        }
        .localizedNavigationTitle("")
        .applePersonalBackground()
        .navigationBarTitleDisplayMode(.inline)
        .task(id: AppleViewModels.shared.nativeFeatures().owner()) {
            gridLayout.restore(); wrapper.refreshOwner()
            if wrapper.selectedSegment == 1 { wrapper.loadInProgress() }
            else if wrapper.selectedSegment == 2 { wrapper.loadHistory() }
        }
        .task(id: tabActive && scenePhase == .active && wrapper.selectedSegment == 0) {
            if tabActive && scenePhase == .active && wrapper.selectedSegment == 0 { wrapper.loadWatchlist() }
        }
        // Tabs stay mounted behind Search. A save from a detail page must not
        // start an enrichment pass over the entire hidden watchlist.
        .task(id: tabActive && wrapper.selectedSegment == 0 ? ratingsKey : nil) {
            guard tabActive, wrapper.selectedSegment == 0 else { return }
            await wrapper.enrichRatings()
        }
        .toolbar {
            AppleBrowseToolbar(layout: wrapper.selectedSegment == 0 ? gridLayout : nil, refresh: {
                wrapper.loadWatchlist(); wrapper.loadInProgress(); wrapper.loadHistory()
            }, help: showCollectionHelp, filters: {
                Menu {
                    if wrapper.selectedSegment == 0 {
                        Picker("Minimum IMDb rating", selection: $wrapper.minimumImdb) {
                            Text("Any").tag(0.0)
                            ForEach([6.0, 6.5, 7.0, 7.5, 8.0, 8.5, 9.0], id: \.self) { value in AppleUIText(String(format: "%.1f or higher", value)).tag(value) }
                        }
                    }
                    Picker("Content type", selection: $wrapper.mediaFilter) {
                        Text("All").tag("all")
                        Text("Movies").tag("movie")
                        Text("TV Shows").tag("tv")
                    }
                } label: { AppleBrowseControlLabel(.filter, active: wrapper.mediaFilter != "all" || (wrapper.selectedSegment == 0 && wrapper.minimumImdb > 0)) }
                    .accessibilityLabel("Filters")
                    .accessibilityIdentifier("watchlist.filters.open")
            }, sort: {
                if wrapper.selectedSegment == 0 {
                    Menu {
                        Picker("Sort", selection: $wrapper.order) {
                            Text("Highest IMDb rating").tag("IMDB")
                            Text("Title A–Z").tag("NAME")
                            Text("Watchlist order").tag("DEFAULT")
                        }
                    } label: { AppleBrowseControlLabel(.sort) }
                        .accessibilityIdentifier("watchlist.sort")
                }
            }, extras: {})
        }
        .overlay(alignment: .bottom) {
            if let message = wrapper.state.snackbarMessage {
                snackbar(message)
            }
        }
        .onChange(of: wrapper.selectedSegment) { _, newValue in
            switch newValue {
            case 1: wrapper.loadInProgress()
            case 2: wrapper.loadHistory()
            default: break
            }
        }
    }

    // MARK: - Watchlist Content

    private var watchlistContent: some View {
        Group {
            if wrapper.state.isLoading {
                VStack {
                    Spacer()
                    ProgressView("Loading watchlist...")
                        .tint(SVColor.amber)
                    Spacer()
                }
            } else if let error = wrapper.state.error {
                errorView(error)
            } else if wrapper.state.items.isEmpty {
                emptyState(
                    icon: "bookmark",
                    title: "Watchlist Empty",
                    message: "Add movies and shows from their detail pages to build your watchlist."
                )
            } else {
                watchlistSections
            }
        }
    }

    private var watchlistSections: some View {
        ScrollView {
            let items = wrapper.state.items.filter { matches(title: $0.title, type: $0.mediaType == .movie ? "movie" : "tv") }
            let movies = items.filter { $0.mediaType == .movie }
            let shows = items.filter { $0.mediaType != .movie }

            VStack(alignment: .leading, spacing: 20) {
                if items.isEmpty {
                    ContentUnavailableView("No matching titles", systemImage: "magnifyingglass", description: Text("Try changing your filters or search."))
                }
                if !movies.isEmpty {
                    watchlistRow(title: "Movies", items: movies)
                }
                if !shows.isEmpty {
                    watchlistRow(title: "TV Shows", items: shows)
                }
            }
            .padding(.top, 8)
        }
    }

    private func watchlistRow(title: String, items: [WatchlistItem]) -> some View {
        VStack(alignment: .leading, spacing: 8) {
            Text(title)
                .font(SVFont.sectionTitle)
                .foregroundColor(SVColor.onSurface)
                .padding(.horizontal)

                LazyVGrid(columns: gridLayout.columns(minimum: preferences.cardWidth, spacing: CGFloat(preferences.cardStyle.appearance.cardSpacingDp)), alignment: .leading, spacing: 16) {
                    ForEach(orderedItems(items), id: \.mediaId) { item in
                        Button {
                            let card = wrapper.ratingCards["\(item.mediaType.name):\(item.mediaId)"] ?? AppleViewModels.shared.nativeFeatures().watchlistCard(item: item)
                            router.navigate(to: .media(card))
                        } label: {
                            VStack(alignment: .leading, spacing: 4) {
                                PosterCard(item: wrapper.ratingCards["\(item.mediaType.name):\(item.mediaId)"] ?? AppleViewModels.shared.nativeFeatures().watchlistCard(item: item))
                            }
                        }
                        .buttonStyle(.plain)
                        .accessibilityIdentifier("watchlist.poster.\(item.mediaType.name).\(item.mediaId)")
                        .contextMenu {
                            Button(role: .destructive) {
                                removeItem(item)
                            } label: {
                                Label("Remove from Watchlist", systemImage: "trash")
                            }
                        }
                    }
                }
                .padding(.horizontal)
        }
    }

    private func subtitleForWatchlistItem(_ item: WatchlistItem) -> String {
        var parts: [String] = []
        if let rating = item.rating {
            parts.append(String(format: "%.1f", rating.doubleValue))
        }
        if let year = item.year?.int32Value {
            parts.append("\(year)")
        }
        return parts.joined(separator: " | ")
    }

    // MARK: - In Progress Content

    private var inProgressContent: some View {
        Group {
            if wrapper.isLoadingProgress {
                VStack {
                    Spacer()
                    ProgressView("Loading progress...")
                        .tint(SVColor.amber)
                    Spacer()
                }
            } else if continuing.isEmpty {
                emptyState(
                    icon: "play.circle",
                    title: "Nothing In Progress",
                    message: "Start watching something and it will appear here."
                )
            } else {
                ScrollView {
                    LazyVStack(spacing: 12) {
                        ForEach(continuing.filter { matches(title: $0.item.title, type: $0.item.type == .movie ? "movie" : "tv") }, id: \.appleContinueIdentity) { item in
                            Button {
                                router.navigate(to: .continuing(item))
                            } label: {
                                continueWatchingCard(item)
                            }
                            .buttonStyle(.plain)
                            .overlay(alignment: .trailing) { ContinueWatchingMenu(item: item.item) }
                        }
                    }
                    .padding(.horizontal)
                    .padding(.top, 8)
                }
            }
        }
        .onAppear { wrapper.loadInProgress() }
    }

    private func continueWatchingCard(_ item: ContinueWatchingEntry) -> some View {
        LibraryViewingCard(title: item.item.title, mediaID: item.item.id,
            mediaType: item.item.type == .movie ? "movie" : "tv", poster: item.item.posterUrl, backdrop: item.item.backdropUrl) {
            episodeLabel(season: item.season, episode: item.episode)
            ProgressView(value: min(1, max(0, Double(item.progressPercent?.floatValue ?? 0)))).tint(SVColor.amber)
                .accessibilityLabel("Playback position")
            if let bookmark = wrapper.inProgressItems.first(where: { $0.mediaId == item.item.id &&
                $0.seasonNumber == item.season && $0.episodeNumber == item.episode && $0.durationMs > 0 }) {
                let remaining = max(0, bookmark.durationMs - bookmark.positionMs)
                AppleUIText(remaining < 60_000 ? "Less than a minute remaining" : "\(remaining / 60_000) min remaining")
                    .font(.caption).foregroundStyle(.white.opacity(0.8))
            } else {
                Text("Next episode").font(.caption).foregroundStyle(.white.opacity(0.8))
            }
        }.accessibilityIdentifier("watchlist.progress.\(item.item.id)")
    }

    // MARK: - History Content

    private var historyContent: some View {
        Group {
            if wrapper.isLoadingHistory {
                VStack {
                    Spacer()
                    ProgressView("Loading history...")
                        .tint(SVColor.amber)
                    Spacer()
                }
            } else if wrapper.historyItems.isEmpty {
                emptyState(
                    icon: "clock",
                    title: "No Watch History",
                    message: "Your watch history will appear here."
                )
            } else {
                ScrollView {
                    LazyVStack(spacing: 12) {
                        ForEach(wrapper.historyItems.filter { matches(title: $0.showTitle ?? $0.title, type: $0.mediaType) }, id: \.id) { entry in
                            Button {
                                router.navigate(to: .history(entry))
                            } label: {
                                historyEntryCard(entry)
                            }
                            .buttonStyle(.plain)
                        }
                    }
                    .padding(.horizontal)
                    .padding(.top, 8)
                }
            }
        }
        .onAppear { wrapper.loadHistory() }
    }

    private func historyEntryCard(_ entry: WatchHistoryEntry) -> some View {
        LibraryViewingCard(title: entry.showTitle ?? entry.title, mediaID: entry.mediaId,
            mediaType: entry.mediaType == "movie" ? "movie" : "tv", poster: entry.posterUrl, backdrop: entry.backdropUrl) {
            episodeLabel(season: entry.seasonNumber, episode: entry.episodeNumber)
            // Imported/manual history has no measured watch time. The latest date is authoritative.
            let date = Date(timeIntervalSince1970: Double(entry.watchedAt) / 1000)
            AppleUIText("Last watched \(date.formatted(.relative(presentation: .named)))")
                .font(.caption).foregroundStyle(.white.opacity(0.8))
        }.accessibilityIdentifier("watchlist.history.\(entry.mediaType).\(entry.mediaId)")
    }

    @ViewBuilder private func episodeLabel(season: KotlinInt?, episode: KotlinInt?) -> some View {
        if let season, let episode {
            Text(String(format: "S%02dE%02d", season.int32Value, episode.int32Value))
                .font(.caption.weight(.semibold)).foregroundStyle(SVColor.amber)
        }
    }

    // MARK: - Shared Components

    private func posterCard(posterUrl: String?, title: String, subtitle: String) -> some View {
        VStack(alignment: .leading, spacing: 4) {
            AppleCachedImage(url: URL(string: posterUrl ?? ""), maxPixelSize: AppleArtworkRequest.posterPixels) { phase in
                switch phase {
                case .success(let image):
                    image
                        .resizable()
                        .aspectRatio(2/3, contentMode: .fill)
                case .failure:
                    posterPlaceholder
                case .empty:
                    posterPlaceholder
                        .overlay(ProgressView().tint(SVColor.amber))
                @unknown default:
                    EmptyView()
                }
            }
            .frame(width: 120, height: 180)
            .cornerRadius(12)

            Text(title)
                .font(SVFont.cardTitle)
                .foregroundColor(SVColor.onSurface)
                .lineLimit(2)
                .frame(width: 120, alignment: .leading)

            if !subtitle.isEmpty {
                Text(subtitle)
                    .font(.caption2)
                    .foregroundColor(SVColor.onSurfaceVariant)
                    .frame(width: 120, alignment: .leading)
            }
        }
    }

    private var posterPlaceholder: some View {
        Rectangle()
            .fill(SVColor.surfaceVariant)
            .frame(width: 120, height: 180)
    }

    private var smallPosterPlaceholder: some View {
        Rectangle()
            .fill(SVColor.surfaceVariant)
            .frame(width: 60, height: 90)
    }

    // MARK: - Empty State

    private func emptyState(icon: String, title: String, message: String) -> some View {
        VStack(spacing: 16) {
            Spacer()
            Image(systemName: icon)
                .font(.system(size: 60))
                .foregroundColor(SVColor.onSurfaceVariant)
            Text(title)
                .font(.title2)
                .fontWeight(.semibold)
                .foregroundColor(SVColor.onSurface)
            AppleUIText(message)
                .foregroundColor(SVColor.onSurfaceVariant)
                .multilineTextAlignment(.center)
                .padding(.horizontal, 32)
            Spacer()
        }
    }

    // MARK: - Error View

    private func errorView(_ error: String) -> some View {
        VStack(spacing: 12) {
            Spacer()
            Image(systemName: "exclamationmark.triangle")
                .font(.largeTitle)
                .foregroundColor(SVColor.error)
            AppleUIText(error)
                .foregroundColor(SVColor.onSurfaceVariant)
                .multilineTextAlignment(.center)
            Button("Retry") { wrapper.loadWatchlist() }
                .buttonStyle(.borderedProminent)
                .tint(SVColor.amber)
            Spacer()
        }
        .padding()
    }

    // MARK: - Snackbar

    private func snackbar(_ message: String) -> some View {
        let snapshot = wrapper.state
        return AppleUIText(message)
            .font(.subheadline)
            .padding(.horizontal, 16)
            .padding(.vertical, 10)
            .background(SVColor.surfaceVariant)
            .foregroundColor(SVColor.onSurface)
            .cornerRadius(10)
            .shadow(radius: 4)
            .padding(.bottom, 16)
            .transition(.move(edge: .bottom).combined(with: .opacity))
            .task(id: ObjectIdentifier(snapshot)) {
                do { try await Task.sleep(for: .seconds(2)) } catch { return }
                guard !Task.isCancelled, let current = wrapper.viewModel.state.value as? WatchlistUiState,
                      current === snapshot else { return }
                wrapper.clearSnackbar()
            }
    }

    // MARK: - Helpers

    private func orderedItems(_ items: [WatchlistItem]) -> [WatchlistItem] { wrapper.orderedItems(items) }
    private func matches(title: String, type: String) -> Bool {
        (wrapper.mediaFilter == "all" || type == wrapper.mediaFilter) && (wrapper.query.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty || title.localizedStandardContains(wrapper.query.trimmingCharacters(in: .whitespacesAndNewlines)))
    }

    private func removeItem(_ item: WatchlistItem) {
        let mediaItem = MediaItem(
            id: item.mediaId,
            tmdbId: item.tmdbId > 0 ? KotlinInt(int: item.tmdbId) : nil,
            imdbId: item.imdbId,
            type: item.mediaType,
            title: item.title,
            adult: nil,
            year: item.year,
            overview: nil,
            posterUrl: item.posterUrl,
            backdropUrl: item.backdropUrl,
            logoUrl: nil,
            rating: item.rating.map { KotlinDouble(double: $0.doubleValue) },
            voteCount: nil,
            runtime: nil,
            genres: [],
            genreIds: [],
            cast: [],
            director: nil,
            directorId: nil,
            directorProfileUrl: nil,
            studios: [],
            releaseDate: nil,
            status: nil,
            trailerKey: nil,
            seasons: [],
            tagline: nil,
            popularity: nil,
            ratings: nil,
            isContentPlaceholder: false,
            catalogueNotice: nil,
            isStubDetail: false,
            titlelessBackdropUrl: nil, creditCharacter: nil, creditJob: nil, creditIsCrew: false, collectionId: nil, collectionName: nil
        )
        wrapper.toggleWatchlist(mediaItem)
    }
}

/// Matches the artwork and contrast treatment used by the calendar / Your Shows cards.
private struct LibraryViewingCard<Content: View>: View {
    let title: String
    let mediaID: String
    let mediaType: String
    let poster: String?
    let backdrop: String?
    @ViewBuilder var content: () -> Content
    @ScaledMetric(relativeTo: .body) private var posterWidth: CGFloat = 56
    @Environment(\.dynamicTypeSize) private var dynamicTypeSize

    var body: some View {
        HStack(spacing: 12) {
            AppleMediaArtwork(candidates: [poster].compactMap { $0 }, mediaID: mediaID, mediaType: mediaType, landscape: false, preferSuppliedArtwork: true)
                .frame(width: posterWidth, height: posterWidth * 1.5).clipped()
                .clipShape(RoundedRectangle(cornerRadius: 8)).accessibilityHidden(true)
            VStack(alignment: .leading, spacing: 8) {
                Text(title).font(.headline).lineLimit(dynamicTypeSize.isAccessibilitySize ? nil : 2)
                content()
            }.frame(maxWidth: .infinity, alignment: .leading)
            Image(systemName: "chevron.right").font(.caption.weight(.semibold)).foregroundStyle(.white.opacity(0.8))
        }.padding(12).frame(maxWidth: .infinity, minHeight: 108, alignment: .leading).foregroundStyle(.white)
            .background {
                GeometryReader { geometry in
                    AppleMediaArtwork(candidates: [backdrop, poster].compactMap { $0 }, mediaID: mediaID, mediaType: mediaType, landscape: true, preferSuppliedArtwork: true)
                        .frame(width: geometry.size.width, height: geometry.size.height).clipped()
                        .overlay {
                            LinearGradient(colors: [.black.opacity(0.8), .black.opacity(0.6), .black.opacity(0.45)],
                                startPoint: .leading, endPoint: .trailing)
                        }
                }.accessibilityHidden(true)
            }
            .clipShape(RoundedRectangle(cornerRadius: 16))
            .overlay { RoundedRectangle(cornerRadius: 16).strokeBorder(.white.opacity(0.08), lineWidth: 1) }
            .contentShape(RoundedRectangle(cornerRadius: 16)).accessibilityElement(children: .combine)
    }
}
