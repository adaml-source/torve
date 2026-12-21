import SwiftUI
import shared

@MainActor final class AppleJellyfinStore: ObservableObject {
    let vm = AppleViewModels.shared.resolve(name: "JellyfinBrowserViewModel") as! JellyfinBrowserViewModel
    @Published var state: JellyfinBrowserUiState?
    @Published var message: String?
    @Published var playbackURL: String?
    @Published var playbackTitle = ""
    @Published var needsPlaybackAccess = false
    private var collector: Closeable?
    init() {
        state = vm.state.value as? JellyfinBrowserUiState
        collector = FlowCollectorHelper.shared.collect(flow: vm.state) { [weak self] value in
            Task { @MainActor in self?.state = value as? JellyfinBrowserUiState }
        }
    }
    func play(_ item: JellyfinBrowseItem) async {
        guard AppleFeatureAccess.allowed else { needsPlaybackAccess = true; return }
        message = nil
        do {
            let url = try await AppleViewModels.shared.nativeFeatures().jellyfinPlayback(itemId: item.id)
            if let url {
                #if os(iOS)
                iOSPlaybackSession.shared.present(url: url, title: item.name)
                #else
                playbackTitle = item.name; playbackURL = url
                #endif
            }
            else { message = "This item could not be played." }
        } catch { message = "Could not open the server stream." }
    }
    deinit { collector?.close() }
}

struct AppleJellyfinLibrary: View {
    var showsPageTitle = true
    var onContentFocused: (() -> Void)? = nil
    @StateObject private var store: AppleJellyfinStore
    @StateObject private var gridLayout = ApplePosterGridState(page: "jellyfin")
    @State private var mediaFilter = "all"
    @State private var order = "DEFAULT"
    init(showsPageTitle: Bool = true, store: AppleJellyfinStore? = nil, onContentFocused: (() -> Void)? = nil) {
        self.showsPageTitle = showsPageTitle
        self.onContentFocused = onContentFocused
        _store = StateObject(wrappedValue: store ?? AppleJellyfinStore())
    }
    @ObservedObject private var preferences = ApplePreferencesStore.shared
    #if os(tvOS)
    @ObservedObject private var preview = TVFocusPreviewStore.shared
    @FocusState private var contentFocus: String?
    @State private var selectedSeries: JellyfinBrowseItem?
    @State private var seriesReturnFocus: String?
    #endif
    private var cardWidth: CGFloat {
        #if os(tvOS)
        return max(120, 220 * preferences.cardWidth / 140)
        #else
        return preferences.cardWidth
        #endif
    }
    private var spacing: CGFloat {
        #if os(tvOS)
        return 32
        #else
        return 16
        #endif
    }
    private var baseWidth: CGFloat {
        #if os(tvOS)
        return 220
        #else
        return 140
        #endif
    }
    private var columns: [GridItem] {
        #if os(iOS)
        gridLayout.columns(minimum: cardWidth, spacing: spacing)
        #else
        [GridItem(.adaptive(minimum: cardWidth), spacing: spacing)]
        #endif
    }
    private func resolvedCardWidth(available: CGFloat) -> CGFloat {
        #if os(iOS)
        let available = max(1, available)
        let automaticCount = max(1, floor((available + spacing) / (cardWidth + spacing)))
        return gridLayout.width(available: available, spacing: spacing, automatic: cardWidth)
            ?? max(1, (available - (automaticCount - 1) * spacing) / automaticCount)
        #else
        return baseWidth
        #endif
    }
    private func visibleItems(_ section: String) -> [JellyfinBrowseItem] {
        let items = (store.state?.sectionItems[section] as? [JellyfinBrowseItem]) ?? []
        #if os(iOS)
        let filtered = items.filter { item in
            mediaFilter == "all" || (mediaFilter == "movie" ? item.type.lowercased() == "movie" : ["series", "season", "episode"].contains(item.type.lowercased()))
        }
        switch order {
        case "NAME": return filtered.sorted { $0.displayTitle.localizedStandardCompare($1.displayTitle) == .orderedAscending }
        case "YEAR": return filtered.sorted { ($0.productionYear?.intValue ?? 0) > ($1.productionYear?.intValue ?? 0) }
        default: return filtered
        }
        #else
        return items
        #endif
    }
    var body: some View {
        GeometryReader { geometry in
        ScrollView {
            LazyVStack(alignment: .leading, spacing: spacing) {
                if !preferences.state.jellyfinConnected {
                    #if !os(tvOS)
                    ContentUnavailableView("Connect your library", systemImage: "externaldrive",
                        description: Text("Connect Jellyfin to browse your server’s movies and shows."))
                    #endif
                    #if os(tvOS)
                    TVServiceCard(title: "Connect your library", message: "Connect Jellyfin to browse your server’s movies and shows.", icon: "externaldrive") {
                        NavigationLink("Connect Jellyfin") { TVSettingsPanel(initialSection: "Jellyfin") }
                    }
                    #else
                    NavigationLink(value: Route.integrations) { Label("Connect Jellyfin", systemImage: "link") }
                    #endif
                } else {
                    if store.state?.isLoading == true { ProgressView("Loading library…") }
                    if let error = store.message ?? store.state?.error {
                        #if os(tvOS)
                        TVServiceCard(title: "Jellyfin unavailable", message: error, icon: "externaldrive.badge.exclamationmark") {
                            Button("Try again") { store.vm.reload(preserveContent: true) }
                            NavigationLink("Jellyfin settings") { TVSettingsPanel(initialSection: "Jellyfin") }
                        }
                        #else
                        AppleUILabel(error, systemImage: "exclamationmark.circle").foregroundStyle(.secondary)
                        Button("Try again") { store.vm.reload(preserveContent: true) }
                        #endif
                    }
                    ForEach(store.state?.sections ?? [], id: \.id) { section in
                        let items = visibleItems(section.id)
                        if !items.isEmpty {
                        Text(section.name).font(AppleTypography.title2.weight(.semibold))
                        #if os(tvOS)
                        if preview.enabled("page:jellyfin") {
                            TVJellyfinFocusPreview(items: items, viewModel: store.vm, focus: $contentFocus, select: openTVItem)
                        } else { jellyfinGrid(items, width: geometry.size.width - spacing * 2) }
                        #else
                        jellyfinGrid(items, width: geometry.size.width - spacing * 2)
                        #endif
                        }
                    }
                    if store.state?.isLoading != true && store.state?.error == nil && !(store.state?.sections.isEmpty ?? true)
                        && (store.state?.sections ?? []).allSatisfy({ visibleItems($0.id).isEmpty }) {
                        ContentUnavailableView("No matching titles", systemImage: "line.3.horizontal.decrease", description: Text("Try another content filter."))
                    }
                }
            }.padding(spacing)
        }
            #if os(tvOS)
            .onChange(of: contentFocus) { _, value in if value != nil { onContentFocused?() } }
            .modifier(TVLibraryNavigationChrome(title: showsPageTitle ? "Jellyfin" : ""))
            .toolbar(showsPageTitle ? .visible : .hidden, for: .navigationBar)
            #else
            .navigationTitle(showsPageTitle ? "Jellyfin" : "")
            .toolbar {
                if preferences.state.jellyfinConnected {
                    AppleBrowseToolbar(layout: gridLayout, refresh: { store.vm.reload(preserveContent: true) }, filters: {
                        Menu {
                            Picker("Content type", selection: $mediaFilter) {
                                Text("All").tag("all"); Text("Movies").tag("movie"); Text("TV Shows").tag("tv")
                            }
                        } label: { AppleBrowseControlLabel(.filter, active: mediaFilter != "all") }.accessibilityIdentifier("jellyfin.filters.open")
                    }, sort: {
                        Menu {
                            Picker("Sort", selection: $order) {
                                Text("Library order").tag("DEFAULT"); Text("Title A–Z").tag("NAME"); Text("Newest year").tag("YEAR")
                            }
                        } label: { AppleBrowseControlLabel(.sort) }.accessibilityIdentifier("jellyfin.sort")
                    }, extras: {})
                }
            }
            .task(id: AppleViewModels.shared.nativeFeatures().owner()) { gridLayout.restore() }
            .refreshable { store.vm.reload(preserveContent: true) }
            #endif
            .applePersonalBackground()
            .buttonStyle(AppleAccessButtonStyle())
            .onAppear { if preferences.state.jellyfinConnected { store.vm.loadLibrary() } }
            .onChange(of: preferences.state.jellyfinConnected) { _, connected in if connected { store.vm.loadLibrary() } }
            .sheet(isPresented: $store.needsPlaybackAccess) {
                ApplePremiumFeature(.playback) { Color.clear.onAppear { store.needsPlaybackAccess = false } }
            }
            #if !os(iOS)
            .tvRetainedPlayback()
            .fullScreenCover(isPresented: Binding(get: { store.playbackURL != nil && selectedSeries == nil }, set: { if !$0 { store.playbackURL = nil } }), onDismiss: { TVPlaybackSession.shared.presentationDidDismiss() }) {
                if let url = store.playbackURL { ApplePremiumFeature(.playback) { ApplePlayerView(url: url, title: store.playbackTitle) } }
            }
            .fullScreenCover(isPresented: Binding(get: { selectedSeries != nil }, set: { if !$0 { selectedSeries = nil } }), onDismiss: {
                DispatchQueue.main.async { contentFocus = seriesReturnFocus }
            }) {
                if let selectedSeries { TVJellyfinEpisodes(series: selectedSeries, store: store).modifier(TVPageDefaults()) }
            }
            #endif
        }
    }
    private func jellyfinGrid(_ items: [JellyfinBrowseItem], width: CGFloat) -> some View {
                        LazyVGrid(columns: columns, alignment: .leading, spacing: spacing * 1.5) {
                            ForEach(items, id: \.id) { item in
                                #if os(tvOS)
                                AppleJellyfinItemCard(item: item, width: resolvedCardWidth(available: width), viewModel: store.vm, focus: $contentFocus) { openTVItem(item) }
                                #else
                                AppleJellyfinItemCard(item: item, width: resolvedCardWidth(available: width), viewModel: store.vm) { Task { await store.play(item) } }
                                #endif
                            }
                        }
    }
    #if os(tvOS)
    private func openTVItem(_ item: JellyfinBrowseItem) {
        if item.type.lowercased() == "series" { seriesReturnFocus = item.id; selectedSeries = item }
        else { Task { await store.play(item) } }
    }
    #endif
}

private struct AppleJellyfinItemCard: View {
    let item: JellyfinBrowseItem
    let width: CGFloat
    let viewModel: JellyfinBrowserViewModel
    var focus: FocusState<String?>.Binding? = nil
    let action: () -> Void
    @ObservedObject private var preferences = ApplePreferencesStore.shared
    @State private var serverPoster: String?
    @State private var metadata: MediaItem?
    private var gridCardWidth: CGFloat? {
        #if os(iOS)
        return width
        #else
        return nil
        #endif
    }

    private var ratings: [AppleRatingValue] {
        metadata.map { preferences.ratings($0) } ?? []
    }
    private var card: AppleMediaCard {
        var card = AppleMediaCard(title: item.displayTitle,
            subtitle: item.displaySubtitle ?? item.productionYear.map { String($0.intValue) } ?? "",
            artwork: serverPoster ?? item.fallbackPosterUrl ?? metadata?.posterUrl,
            releaseYear: item.productionYear?.intValue ?? metadata?.year?.intValue,
            width: width, gridWidth: gridCardWidth, ratings: ratings,
            fallbackArtwork: [item.fallbackPosterUrl, metadata?.posterUrl].compactMap { $0 },
            mediaID: metadata?.tmdbId.map { String($0.int32Value) } ?? metadata?.id,
            mediaType: metadata?.type == .series ? "tv" : "movie", action: action)
        #if os(tvOS)
        card.focusBinding = focus; card.focusID = item.id
        #endif
        return card
    }
    var body: some View {
        VStack(alignment: .leading, spacing: 6) {
            card
            // Keep a server-only score correctly labelled when catalogue scores are unavailable.
            if ratings.isEmpty, preferences.cardStyle.ratingPrefs.maxRatingsOnCard > 0,
               let value = item.communityRating?.doubleValue, value.isFinite, value > 0 {
                Label(String(format: "Jellyfin %.1f", value), systemImage: "star.fill")
                    .font(AppleTypography.caption).foregroundStyle(.secondary)
                    .accessibilityLabel(String(format: "Jellyfin community rating, %.1f", value))
            }
        }.accessibilityIdentifier("jellyfin.item.\(item.id)")
            .task(id: item.id) {
                serverPoster = nil; metadata = nil
                let owner = AppleViewModels.shared.nativeFeatures().owner()
                let image = try? await viewModel.buildImageUrl(itemId: item.isEpisode ? item.seriesId ?? item.id : item.id)
                guard !Task.isCancelled, owner == AppleViewModels.shared.nativeFeatures().owner() else { return }
                serverPoster = image
                let detail = try? await viewModel.mediaDetails(item: item)
                guard !Task.isCancelled, owner == AppleViewModels.shared.nativeFeatures().owner() else { return }
                metadata = detail
            }
    }
}
