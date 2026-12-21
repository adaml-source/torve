import SwiftUI
import shared

struct NativeBrowseRow: Decodable, Identifiable {
    let id: String; let title: String; let subtitle: String; let artwork: String?
    let mediaId: String; let mediaType: String; let season: Int; let episode: Int
    let kind: String; let size: Int64; let time: Int64; let ready: Bool
    let requestId: Int; let canRetry: Bool; let canDelete: Bool; let year: Int?; let ratings: [AppleRatingValue]?; let backdrop: String?
}
private struct NativeBrowsePage: Decodable { let title: String; let items: [NativeBrowseRow]; let notice: String?; let setup: String?; let error: String? }
@MainActor final class NativeBrowseStore: ObservableObject {
    let browser = AppleViewModels.shared.libraryBrowser()
    @Published var items: [NativeBrowseRow] = []
    @Published var busy = false
    @Published var error: String?
    @Published var notice: String?
    @Published var setup: String?
    @Published var status: String?
    @Published var needsPlaybackAccess = false
    private var generation = UUID()
    private var loadedOwner: String?
    private var loadedRequest: String?
    func cloudNeedsConnection() {
        generation = UUID(); items = []; busy = false; error = nil
        setup = "cloud"; notice = "Connect a cloud account to browse its downloads."
    }
    func invalidate() async { loadedRequest = nil; try? await browser.invalidate() }
    func load(kind: String, query: String, filter: String, days: Int, sort: String, folder: String, provider: String, reuseLoaded: Bool = false) async {
        let owner = AppleViewModels.shared.nativeFeatures().owner()
        let request = "\(owner)|\(kind)|\(query)|\(filter)|\(days)|\(sort)|\(folder)|\(provider)"
        let retainedContent = reuseLoaded && loadedRequest == request && !items.isEmpty
        let current = UUID(); generation = current
        if loadedOwner != owner { items = []; notice = nil; setup = nil; loadedOwner = owner }
        busy = !retainedContent; error = nil
        do {
            let value: String
            #if DEBUG && os(tvOS)
            if let fixture = TVConnectedFixture.browse(kind: kind, folder: folder) { value = fixture }
            else { value = try await browser.load(kind: kind, query: query, filter: filter, days: Int32(days), sort: sort, folder: folder, cloudProvider: provider) }
            #else
            value = try await browser.load(kind: kind, query: query, filter: filter, days: Int32(days), sort: sort, folder: folder, cloudProvider: provider)
            #endif
            guard current == generation, owner == AppleViewModels.shared.nativeFeatures().owner(), !Task.isCancelled else { return }
            let page = try JSONDecoder().decode(NativeBrowsePage.self, from: Data(value.utf8))
            if page.error == nil { items = page.items; loadedRequest = request }
            notice = page.notice; setup = page.setup; error = page.error; busy = false
        } catch {
            guard current == generation, !Task.isCancelled else { return }
            busy = false; self.error = "Could not load this page. Check your connection and try again."
        }
    }
    func play(_ row: NativeBrowseRow) async -> String? {
        guard AppleFeatureAccess.allowed else { needsPlaybackAccess = true; return nil }
        guard !busy else { return nil }; busy = true; error = nil; status = "Preparing playback…"
        defer { busy = false; status = nil }
        do { return try await browser.play(id: row.id, onStatus: { [weak self] value in Task { @MainActor in self?.status = value } }) }
        catch { self.error = "Could not play this file. Check the provider or connect NzbDAV for sports."; return nil }
    }
    func request(_ row: NativeBrowseRow, remove: Bool) async -> Bool {
        guard AppleFeatureAccess.allowed else { needsPlaybackAccess = true; return false }
        guard !busy else { return false }; busy = true; defer { busy = false }
        do { _ = try await browser.requestAction(id: row.id, remove: remove); return true }
        catch { self.error = "Could not update this request. Refresh and try again."; return false }
    }
}
private struct NativeBrowsePlayback: Identifiable { let id = UUID(); let url: String; let title: String }

/// Artwork collections and spacious release rows, with real filtering and native back navigation.
struct AppleLibraryBrowserView: View {
    let kind: String
    var folder = ""
    var initialProvider = "REAL_DEBRID"
    var openDetail: ((NativeBrowseRow) -> Void)? = nil
    var openSetup: ((String) -> Void)? = nil
    var requestInitialFocus = true
    var onContentFocused: (() -> Void)? = nil
    var showsPageTitle = true
    var showCollectionHelp: (() -> Void)? = nil
    @StateObject private var store: NativeBrowseStore
    @StateObject private var gridLayout: ApplePosterGridState
    @ObservedObject private var preferences = ApplePreferencesStore.shared
    #if os(tvOS)
    @ObservedObject private var preview = TVFocusPreviewStore.shared
    #endif
    @State private var gridWidth: CGFloat = 0
    @State private var query = ""
    @State private var filter = ""
    @State private var days = 30
    @State private var order = "RECENT"
    @State private var provider = "REAL_DEBRID"
    @State private var didInitialize = false
    @State private var refresh = 0
    @State private var playback: NativeBrowsePlayback?
    @State private var removing: NativeBrowseRow?
    @State private var mediaFilter = ""
    @State private var cloudFilter = "ALL"
    #if os(tvOS)
    @State private var selectedDetail: NativeBrowseRow?
    #endif
    @FocusState private var focus: String?
    @State private var savedFocus: String?
    init(kind: String, folder: String = "", initialProvider: String = "REAL_DEBRID",
         openDetail: ((NativeBrowseRow) -> Void)? = nil, openSetup: ((String) -> Void)? = nil,
         requestInitialFocus: Bool = true, onContentFocused: (() -> Void)? = nil, showsPageTitle: Bool = true,
         showCollectionHelp: (() -> Void)? = nil, store: NativeBrowseStore? = nil) {
        self.kind = kind; self.folder = folder; self.initialProvider = initialProvider
        self.openDetail = openDetail; self.openSetup = openSetup
        self.requestInitialFocus = requestInitialFocus; self.onContentFocused = onContentFocused
        self.showsPageTitle = showsPageTitle
        self.showCollectionHelp = showCollectionHelp
        _store = StateObject(wrappedValue: store ?? NativeBrowseStore())
        _gridLayout = StateObject(wrappedValue: ApplePosterGridState(page: "collection_\(kind)"))
    }
    private var title: String { ["favorites": "Favorites", "history": "Viewing history", "requests": "Requests", "cloud": "Cloud files", "sports": "Sports"][kind] ?? "Library" }
    private var loadKey: String { "\(AppleViewModels.shared.nativeFeatures().owner())|\(query)|\(filter)|\(days)|\(order)|\(activeProvider)|\(refresh)" }
    private var tvCloud: Bool {
        #if os(tvOS)
        return kind == "cloud"
        #else
        return false
        #endif
    }
    private var cloudProviders: [String] {
        let enabled = Set(preferences.state.connectedDebridProviders.keys.map { $0.name })
        return ["REAL_DEBRID"].filter { enabled.contains($0) }
    }
    private var activeProvider: String {
        guard tvCloud, folder.isEmpty else { return provider }
        return cloudProviders.contains(provider) ? provider : cloudProviders.first ?? ""
    }
    private var artworkCollection: Bool { kind == "favorites" || kind == "history" || kind == "requests" }
    private var collectionItems: [NativeBrowseRow] { store.items.filter { mediaFilter.isEmpty || $0.mediaType == mediaFilter } }
    private var explanation: String? {
        if kind == "cloud" { return "Downloads stored in your provider account. Open a folder, then choose a video marked Ready. Cloud browsing is currently available for Real-Debrid." }
        if kind == "requests" { return "Movie and TV requests from your connected Seerr-compatible service, with approval and library availability status. Connect the service in Connections." }
        return nil
    }
    private var spacing: CGFloat {
        #if os(tvOS)
        return 32
        #else
        return 16
        #endif
    }
    private var columnWidth: CGFloat {
        #if os(tvOS)
        return 160
        #else
        return 140
        #endif
    }
    var body: some View {
        ScrollViewReader { scroll in
            ScrollView {
                LazyVStack(alignment: .leading, spacing: spacing) {
                    #if os(tvOS)
                    if tvCloud { cloudHeader }
                    if store.setup == nil && !tvCloud {
                    TextField("Search this collection", text: $query, prompt: Text("Search this collection").foregroundColor(AppleAccessTheme.muted)).appleTVTextEntry("Search this collection", text: $query)
                        .frame(maxWidth: 1050)
                        .focused($focus, equals: "browse_query")
                        .accessibilityIdentifier("browse.search")
                    }
                    #endif
                    if kind == "sports" && store.setup == nil { sportsFilters }
                    if artworkCollection {
                        #if os(iOS)
                        AppleUIText("\(collectionItems.count) titles").font(AppleTypography.caption).foregroundStyle(.secondary)
                        #else
                        HStack(spacing: 16) {
                        ForEach(["", "movie", "tv"], id: \.self) { value in
                            Button(value.isEmpty ? "All" : value == "movie" ? "Movies" : "TV shows") { mediaFilter = value }
                                .buttonStyle(AppleAccessButtonStyle(tone: mediaFilter == value ? .primary : .quiet))
                                .focused($focus, equals: "filter_\(value)")
                                .accessibilityIdentifier("browse.filter.\(value.isEmpty ? "all" : value)")
                                #if os(tvOS)
                                .onMoveCommand { direction in
                                    if direction == .down, let first = collectionItems.first { focus = preview.enabled("page:library") ? "collection_" + first.id : first.id }
                                    if direction == .up { focus = "browse_query" }
                                }
                                #endif
                        }
                        Spacer()
                        AppleUIText("\(collectionItems.count) titles").foregroundStyle(.secondary)
                        #if os(tvOS)
                        if !preview.enabled("page:library") {
                        ApplePosterGridControl(layout: gridLayout, focusBinding: $focus)
                            .onMoveCommand { direction in
                                if direction == .down, let first = collectionItems.first { focus = first.id }
                                if direction == .up { focus = "browse_query" }
                            }
                        }
                        #else
                        ApplePosterGridControl(layout: gridLayout)
                        #endif
                        }
                        #endif
                    }
                    #if !os(tvOS)
                    #endif
                    #if !os(tvOS)
                    if let explanation { Text(explanation).font(AppleTypography.callout).foregroundStyle(.secondary).accessibilityIdentifier("browse.explanation") }
                    #else
                    if store.setup == nil && !tvCloud, let explanation { Text(explanation).font(AppleTypography.caption).foregroundStyle(AppleAccessTheme.muted).frame(maxWidth: 1100, alignment: .leading).accessibilityIdentifier("browse.explanation") }
                    #endif
                    if let notice = store.notice {
                        #if os(tvOS)
                        if store.setup == nil { AppleUIText(notice).font(AppleTypography.caption).foregroundStyle(AppleAccessTheme.muted).accessibilityIdentifier("browse.notice") }
                        #else
                        AppleUIText(notice).font(AppleTypography.callout).foregroundStyle(.secondary).accessibilityIdentifier("browse.notice")
                        #endif
                    }
                    if let error = store.error { VStack(alignment: .leading, spacing: 12) {
                        AppleUILabel(error, systemImage: "exclamationmark.circle").foregroundStyle(.primary).accessibilityIdentifier("browse.error")
                        Button("Try again", action: reload).foregroundStyle(AppleAccessTheme.accent)
                    } }
                    if let setup = store.setup {
                        #if os(tvOS)
                        TVServiceCard(title: "Connect your \(title.lowercased())", message: store.notice ?? "Connect the service to browse your content here.", icon: kind == "sports" ? "sportscourt" : kind == "cloud" ? "cloud" : "link") {
                            NavigationLink { TVSettingsPanel(initialSection: setup == "sports" || setup == "cloud" ? "Content sources" : setup == "requests" ? "Seerr" : "Connections") } label: { Label("Open connection settings", systemImage: "link") }
                        }
                        #else
                        Button { openSetup?(setup) } label: { Label("Open connection settings", systemImage: "link") }
                        #endif
                    }
                    if store.busy { HStack(spacing: 16) { ProgressView(); AppleUIText(store.status ?? "Loading…").foregroundStyle(.secondary) } }
                    if (artworkCollection ? collectionItems.isEmpty : tvCloud ? cloudRows.isEmpty : store.items.isEmpty) && !store.busy && store.error == nil && store.setup == nil { ContentUnavailableView(tvCloud ? "No downloads to show" : showsPageTitle ? title : "No results", systemImage: artworkCollection ? "rectangle.stack" : "folder", description: Text(LocalizedStringKey(tvCloud ? "Try another filter or refresh your cloud account." : "No items match these filters."))) }
                    if artworkCollection { collection }
                    else {
                        #if os(tvOS)
                        if tvCloud {
                            ForEach(cloudRows) { row in
                                rowDestination(row) { cloudRow(row) }.buttonStyle(TVLibraryTileStyle()).id(row.id)
                                    .onMoveCommand { direction in
                                        if direction == .up && row.id == firstFocusableCloudRow?.id { focus = "cloud.filter.ALL" }
                                    }
                            }
                        } else { ForEach(store.items) { row in rowDestination(row) { releaseRow(row) }.id(row.id) } }
                        #else
                        ForEach(store.items) { row in rowDestination(row) { releaseRow(row) }.id(row.id) }
                        #endif
                    }
                }.padding(spacing)
            }
            .onChange(of: focus) { _, value in
                if value != nil { onContentFocused?() }
                #if os(tvOS)
                if artworkCollection && preview.enabled("page:library") { return }
                #endif
                let items = artworkCollection ? collectionItems : store.items
                guard let value, let index = items.firstIndex(where: { $0.id == value }) else { return }
                withAnimation(.easeInOut(duration: 0.2)) { scroll.scrollTo(value, anchor: index == 0 ? .top : index == items.count - 1 ? .bottom : .center) }
            }
        }
        .applePersonalBackground()
        #if os(tvOS)
        .modifier(TVLibraryNavigationChrome(title: showsPageTitle && !tvCloud ? title : ""))
        #else
        .navigationTitle(showsPageTitle ? title : "")
        #endif
        #if !os(tvOS)
        .searchable(text: $query, prompt: "Search this collection")
        #endif
        .toolbar {
            #if os(iOS)
            AppleBrowseToolbar(layout: artworkCollection ? gridLayout : nil, refresh: reload, help: showCollectionHelp, filters: {
                if artworkCollection {
                    Menu {
                        Picker("Content type", selection: $mediaFilter) {
                            Text("All").tag(""); Text("Movies").tag("movie"); Text("TV Shows").tag("tv")
                        }
                    } label: { AppleBrowseControlLabel(.filter, active: !mediaFilter.isEmpty) }
                        .accessibilityIdentifier("browse.filters.open")
                }
            }, sort: {
                Menu {
                    Picker("Sort", selection: $order) {
                        Text("Newest").tag("RECENT"); Text("Title A–Z").tag("NAME")
                        if !artworkCollection { Text("Largest files first").tag("SIZE_DESC"); Text("Smallest files first").tag("SIZE_ASC") }
                    }
                } label: { AppleBrowseControlLabel(.sort) }.accessibilityIdentifier("browse.sort")
            }, extras: {})
            #else
            if !tvCloud {
            Menu {
                Picker("Sort", selection: $order) { Text("Newest").tag("RECENT"); Text("Title A–Z").tag("NAME"); if !artworkCollection { Text("Largest files first").tag("SIZE_DESC"); Text("Smallest files first").tag("SIZE_ASC") } }
            } label: { Image(systemName: "arrow.up.arrow.down") }.accessibilityLabel("Sort collection")
            Button(action: reload) { Image(systemName: "arrow.clockwise") }.focused($focus, equals: "browse_refresh").accessibilityLabel("Refresh")
                #if os(tvOS)
                .onMoveCommand { direction in
                    if direction == .down { focus = artworkCollection ? "filter_" : "browse_query" }
                }
                #endif
            }
            #endif
        }
        .onAppear {
            if !didInitialize {
                provider = initialProvider; didInitialize = true
                #if os(tvOS)
                if requestInitialFocus { focus = "browse_refresh" }
                #endif
            }
        }
        #if os(tvOS)
        .onChange(of: requestInitialFocus) { _, requested in
            focus = requested ? "browse_refresh" : nil
        }
        #endif
        .task(id: loadKey) {
            do { try await Task.sleep(for: .milliseconds(250)) } catch { return }
            if tvCloud && activeProvider.isEmpty { store.cloudNeedsConnection(); return }
            await store.load(kind: kind, query: query, filter: filter, days: days, sort: order, folder: folder, provider: activeProvider,
                             reuseLoaded: !showsPageTitle && kind == "favorites")
        }
        .task(id: AppleViewModels.shared.nativeFeatures().owner()) { gridLayout.restore() }
        .sheet(isPresented: $store.needsPlaybackAccess) {
            ApplePremiumFeature(.playback) { Color.clear.onAppear { store.needsPlaybackAccess = false } }
        }
        #if !os(iOS)
        .fullScreenCover(item: $playback, onDismiss: { focus = savedFocus; TVPlaybackSession.shared.presentationDidDismiss() }) { item in ApplePremiumFeature(.playback) { ApplePlayerView(url: item.url, title: item.title) } }
        #endif
        #if os(tvOS)
        .tvRetainedPlayback()
        .sheet(item: $selectedDetail, onDismiss: { focus = savedFocus }) { row in
            TelevisionRoot(initialMediaId: row.mediaId, initialMediaType: row.mediaType, initialSeason: row.season, initialEpisode: row.episode)
        }
        #endif
        .appleConfirmationDialog("Remove this request?", isPresented: Binding(get: { removing != nil }, set: { if !$0 { removing = nil } }), titleVisibility: .visible) {
            if let row = removing { Button("Remove request", role: .destructive) { removing = nil; Task { if await store.request(row, remove: true) { refresh += 1 } } } }
            Button("Cancel", role: .cancel) { removing = nil }
        } message: { Text("This removes the request record. Acquired media stays in your library.") }
    }
    private func reload() { Task { await store.invalidate(); refresh += 1 } }
    private var cloudRows: [NativeBrowseRow] {
        store.items.filter { row in
            switch cloudFilter {
            case "READY": return cloudStage(row).0 == "Downloaded" || cloudStage(row).0 == "Ready to play"
            case "PREPARING": return ["Queued", "Downloading", "Preparing"].contains(cloudStage(row).0)
            case "ISSUES": return cloudStage(row).0 == "Needs attention"
            default: return true
            }
        }
    }
    private var firstFocusableCloudRow: NativeBrowseRow? { cloudRows.first { $0.kind == "folder" || $0.ready } }
    private func cloudStage(_ row: NativeBrowseRow) -> (String, String) {
        if row.kind != "folder" {
            let name = row.title.lowercased()
            if name.range(of: "(^|[._ /-])sample([._ /-]|$)", options: .regularExpression) != nil { return ("Sample clip", "film") }
            let video = ["mkv", "mp4", "m4v", "mov", "ts", "webm", "avi"].contains((name as NSString).pathExtension)
            if !video { return ("Supporting file", "doc") }
            return row.ready ? ("Ready to play", "play.circle") : ("Preparing", "clock")
        }
        let status = row.subtitle.lowercased()
        if ["error", "failed", "broken", "cancelled"].contains(where: status.contains) { return ("Needs attention", "exclamationmark.circle") }
        if ["cached", "completed", "downloaded", "seeding", "uploading"].contains(where: status.contains) { return ("Downloaded", "checkmark.circle") }
        if status.contains("queue") { return ("Queued", "clock") }
        if status.contains("downloading") { return ("Downloading", "arrow.down.circle") }
        if ["processing", "extracting", "repairing", "checking", "paused", "pending"].contains(where: status.contains) { return ("Preparing", "clock") }
        return ("Status unavailable", "questionmark.circle")
    }
    #if os(tvOS)
    private var cloudHeader: some View {
        VStack(alignment: .leading, spacing: 26) {
            HStack(alignment: .top, spacing: 32) {
                VStack(alignment: .leading, spacing: 10) {
                    AppleUIText(folder.isEmpty ? "Cloud files" : "Files in this download").font(AppleTypography.title)
                    HStack(spacing: 12) {
                        if !activeProvider.isEmpty {
                            Image(systemName: "cloud").foregroundStyle(AppleAccessTheme.action)
                            Text("Real-Debrid").fontWeight(.medium)
                            Text("·")
                        }
                        AppleUIText(store.busy ? "Loading your downloads…" : store.setup != nil ? "Add a cloud account to get started" : "Stored in your provider account")
                    }.font(AppleTypography.caption).foregroundStyle(AppleAccessTheme.muted)
                }
                Spacer()
                NavigationLink { TVSettingsPanel(initialSection: "Connections") } label: { Label("Connections", systemImage: "link") }
                    .buttonStyle(AppleAccessButtonStyle(compact: true)).accessibilityIdentifier("cloud.connections")
                Button(action: reload) { Image(systemName: "arrow.clockwise").accessibilityLabel("Refresh downloads") }
                    .buttonStyle(AppleAccessButtonStyle()).focused($focus, equals: "browse_refresh").accessibilityIdentifier("cloud.refresh")
                    .onMoveCommand { if $0 == .down { focus = "cloud.sort" } }
            }
            if store.setup == nil {
                HStack(spacing: 24) {
                        TVTextEntryControl(title: "Search downloads", text: $query, search: true).focused($focus, equals: "browse_query")
                            .accessibilityIdentifier("browse.search")
                            .onMoveCommand { if $0 == .down { focus = "cloud.filter.ALL" } }
                    TVChoicePicker(title: "Sort", identifier: "cloud.sort", selection: $order,
                        options: [TVChoiceOption(id: "RECENT", label: "Provider order"), TVChoiceOption(id: "NAME", label: "Title A–Z"),
                                  TVChoiceOption(id: "SIZE_DESC", label: "Largest first"), TVChoiceOption(id: "SIZE_ASC", label: "Smallest first")],
                        focusBinding: $focus, valueOnly: true).frame(width: 280)
                        .onMoveCommand { direction in
                            if direction == .down { focus = "cloud.filter.ALL" }
                            if direction == .up { focus = "browse_refresh" }
                        }
                }.focusSection()
                HStack(spacing: 14) {
                    ForEach([("ALL", "All"), ("READY", folder.isEmpty ? "Downloaded" : "Ready"), ("PREPARING", "Preparing"), ("ISSUES", "Needs attention")], id: \.0) { value, label in
                        Button(LocalizedStringKey(label)) { cloudFilter = value }
                            .buttonStyle(AppleAccessButtonStyle(tone: cloudFilter == value ? .primary : .quiet, compact: true))
                            .focused($focus, equals: "cloud.filter." + value).accessibilityIdentifier("cloud.filter." + value)
                            .onMoveCommand { direction in
                                if direction == .up { focus = "browse_query" }
                                if direction == .down, let first = firstFocusableCloudRow { focus = first.id }
                            }
                    }
                    Spacer()
                    if !store.busy {
                        Text("\(cloudRows.count) \(folder.isEmpty ? cloudRows.count == 1 ? "download" : "downloads" : cloudRows.count == 1 ? "file" : "files")")
                            .font(AppleTypography.caption).foregroundStyle(AppleAccessTheme.muted).monospacedDigit().accessibilityIdentifier("cloud.count")
                    }
                }.focusSection()
            }
        }.padding(.bottom, 8).accessibilityElement(children: .contain).accessibilityIdentifier("cloud.header")
    }
    private func cloudRow(_ row: NativeBrowseRow) -> some View {
        let stage = cloudStage(row)
        return HStack(spacing: 28) {
            Image(systemName: row.kind == "folder" ? "folder" : stage.1).font(.system(size: 34, weight: .regular))
                .foregroundStyle(AppleAccessTheme.action).frame(width: 66, height: 66)
                .background(AppleAccessTheme.accent.opacity(0.07), in: RoundedRectangle(cornerRadius: 18))
            VStack(alignment: .leading, spacing: 12) {
                AppleUIText(row.kind == "folder" ? row.title : (row.title as NSString).lastPathComponent).font(.system(size: 25, weight: .medium)).lineLimit(2).frame(maxWidth: .infinity, alignment: .leading)
                HStack(spacing: 16) {
                    Label(stage.0, systemImage: stage.1).font(AppleTypography.caption.weight(.medium))
                    if row.id.hasPrefix("usenet:") { Text("Usenet").font(AppleTypography.caption) }
                    else if row.id.hasPrefix("torrent:") { Text("Torrent").font(AppleTypography.caption) }
                    if row.size > 0 { Text(ByteCountFormatter.string(fromByteCount: row.size, countStyle: .file)).font(AppleTypography.caption).monospacedDigit() }
                }.foregroundStyle(AppleAccessTheme.muted)
            }
            Image(systemName: row.kind == "folder" ? "chevron.right" : row.ready ? "play.fill" : stage.1)
                .font(.system(size: 23, weight: .medium)).foregroundStyle(AppleAccessTheme.muted).frame(width: 32)
        }.padding(28).frame(maxWidth: .infinity, minHeight: 126, alignment: .leading)
    }
    #endif
    @ViewBuilder private var collection: some View {
        #if os(tvOS)
        if preview.enabled("page:library") {
            TVFocusPreviewRows(rows: collectionItems.map { row in
                TVRow(id: row.id, title: row.title, subtitle: row.subtitle, artwork: row.artwork,
                    mediaType: row.mediaType, season: row.season, episode: row.episode, progress: 0,
                    targetId: row.mediaId, backdrop: row.backdrop, logo: nil, overview: nil,
                    ratings: (row.ratings ?? []).map { TVRating(provider: $0.provider, value: $0.value) }, watched: kind == "history",
                    favorite: false, programmes: [], status: "", year: row.year)
            }, prefix: "collection", focus: $focus) { selected in
                savedFocus = focus; selectedDetail = collectionItems.first { $0.id == selected.id }
            }
        } else if kind == "history" {
            LazyVGrid(columns: [GridItem(.flexible(), spacing: 28), GridItem(.flexible(), spacing: 28)], spacing: 24) {
                ForEach(collectionItems) { row in
                    TVViewingLibraryCard(title: row.title, mediaID: row.mediaId, mediaType: row.mediaType,
                        poster: row.artwork, backdrop: row.backdrop, season: row.season, episode: row.episode,
                        watchedAt: row.time) { savedFocus = focus; selectedDetail = row }
                        .focused($focus, equals: row.id).id(row.id).accessibilityIdentifier("browse.card.\(row.id)")
                }
            }
        } else { posterCollection }
        #else
        posterCollection
        #endif
    }
    private var posterCollection: some View {
        LazyVGrid(columns: gridLayout.columns(minimum: columnWidth, spacing: spacing), alignment: .leading, spacing: 8) {
            ForEach(collectionItems) { row in
                #if os(tvOS)
                AppleMediaCard(title: row.title, subtitle: row.subtitle, artwork: row.artwork, releaseYear: row.year,
                    width: columnWidth, gridWidth: gridLayout.width(available: gridWidth, spacing: spacing, automatic: columnWidth) ?? columnWidth,
                    captionSpacing: 6, ratings: row.ratings ?? [], mediaID: row.mediaId,
                    mediaType: row.mediaType, focusBinding: $focus, focusID: row.id, focusScaleLimit: 1.04) {
                        savedFocus = focus; selectedDetail = row
                    }.accessibilityIdentifier("browse.card.\(row.id)")
                    .accessibilityValue(row.mediaType == "tv" ? "TV show" : "Movie")
                    .contextMenu {
                        if row.canRetry { Button("Retry request") { Task { if await store.request(row, remove: false) { refresh += 1 } } } }
                        if row.canDelete { Button("Remove request", role: .destructive) { removing = row } }
                    }.id(row.id)
                #else
                rowDestination(row) {
                    VStack(alignment: .leading, spacing: 12) {
                        AppleMediaArtwork(candidates: [row.artwork].compactMap { $0 }, mediaID: row.mediaId,
                            mediaType: row.mediaType, landscape: false, preferSuppliedArtwork: true)
                            .aspectRatio(2/3, contentMode: .fit).clipped().clipShape(RoundedRectangle(cornerRadius: 16))
                            .overlay(alignment: .topLeading) { ApplePosterYearBadge(year: ApplePosterMetadata(year: row.year, subtitle: row.subtitle).year) }
                            .overlay(alignment: .bottomTrailing) {
                                if row.mediaType == "movie" || row.mediaType == "tv" || row.mediaType == "series" {
                                    AppleOfflinePosterBadge(mediaID: row.mediaId, type: row.mediaType == "movie" ? .movie : .series)
                                }
                            }
                        Text(row.title).font(AppleTypography.headline).foregroundStyle(AppleAccessTheme.text).lineLimit(2).frame(minHeight: 44, alignment: .topLeading).fixedSize(horizontal: false, vertical: true)
                        let subtitle = ApplePosterMetadata(year: row.year, subtitle: row.subtitle).subtitle
                        if !subtitle.isEmpty { Text(subtitle).font(AppleTypography.caption).foregroundStyle(.secondary).lineLimit(2) }
                    }
                }.contextMenu {
                    if row.canRetry { Button("Retry request") { Task { if await store.request(row, remove: false) { refresh += 1 } } } }
                    if row.canDelete { Button("Remove request", role: .destructive) { removing = row } }
                }.id(row.id)
                #endif
            }
        }.observePosterGridWidth($gridWidth)
    }
    private func releaseRow(_ row: NativeBrowseRow) -> some View {
        HStack(spacing: spacing) {
            Image(systemName: row.kind == "folder" ? "folder" : "play.rectangle").font(AppleTypography.title2).foregroundStyle(AppleAccessTheme.accent)
            VStack(alignment: .leading, spacing: 10) { Text(row.title).font(AppleTypography.headline).lineLimit(2); Text(row.subtitle).font(AppleTypography.callout).foregroundStyle(.secondary) }.frame(maxWidth: .infinity, alignment: .leading)
            if row.size > 0 { Text(ByteCountFormatter.string(fromByteCount: row.size, countStyle: .file)).font(AppleTypography.callout).monospacedDigit().foregroundStyle(.secondary) }
            Image(systemName: row.kind == "folder" ? "chevron.right" : "play.fill").foregroundStyle(.secondary)
        }.padding(spacing).frame(maxWidth: .infinity, alignment: .leading).background(AppleAccessTheme.surface, in: RoundedRectangle(cornerRadius: 16))
    }
    @ViewBuilder private func rowDestination<Label: View>(_ row: NativeBrowseRow, @ViewBuilder label: () -> Label) -> some View {
        if row.kind == "folder" {
            NavigationLink { AppleLibraryBrowserView(kind: kind, folder: row.id, initialProvider: activeProvider, openDetail: openDetail, openSetup: openSetup) } label: { label() }.focused($focus, equals: row.id).accessibilityIdentifier("browse.row.\(row.id)")
        } else if row.kind == "detail" {
            #if os(tvOS)
            NavigationLink { TelevisionRoot(initialMediaId: row.mediaId, initialMediaType: row.mediaType, initialSeason: row.season, initialEpisode: row.episode) } label: { label() }.focused($focus, equals: row.id)
            #else
            Button { openDetail?(row) } label: { label() }.buttonStyle(.plain)
            #endif
        } else {
            Button { savedFocus = focus; Task { if let url = await store.play(row) {
                #if os(iOS)
                iOSPlaybackSession.shared.present(url: url, title: row.title)
                #else
                playback = NativeBrowsePlayback(url: url, title: row.title)
                #endif
            } } } label: { label() }.disabled(!row.ready || store.busy).focused($focus, equals: row.id).accessibilityIdentifier("browse.row.\(row.id)")
        }
    }
    private var sportsFilters: some View {
        HStack(spacing: spacing) {
            #if os(tvOS)
            TVChoicePicker(title: "Sport", identifier: "browse.sports.filter", selection: $filter,
                options: [TVChoiceOption(id: "", label: "All sports"), TVChoiceOption(id: "BASKETBALL", label: "Basketball"),
                    TVChoiceOption(id: "SOCCER", label: "Soccer"), TVChoiceOption(id: "F1", label: "Formula 1"),
                    TVChoiceOption(id: "MMA", label: "MMA / UFC"), TVChoiceOption(id: "BOXING", label: "Boxing"),
                    TVChoiceOption(id: "TENNIS", label: "Tennis"), TVChoiceOption(id: "HOCKEY", label: "Hockey"),
                    TVChoiceOption(id: "AMERICAN_FOOTBALL", label: "Football (NFL)"), TVChoiceOption(id: "BASEBALL", label: "Baseball"),
                    TVChoiceOption(id: "WRESTLING", label: "Wrestling")])
            TVChoicePicker(title: "Date", identifier: "browse.sports.date",
                selection: Binding(get: { String(days) }, set: { days = Int($0) ?? 30 }),
                options: [TVChoiceOption(id: "1", label: "Today"), TVChoiceOption(id: "7", label: "Last 7 days"),
                    TVChoiceOption(id: "30", label: "Last 30 days"), TVChoiceOption(id: "90", label: "Last 90 days"),
                    TVChoiceOption(id: "0", label: "All dates")])
            #else
            Picker("Sport", selection: $filter) {
                Text("All sports").tag(""); Text("Basketball").tag("BASKETBALL"); Text("Soccer").tag("SOCCER"); Text("Formula 1").tag("F1")
                Text("MMA / UFC").tag("MMA"); Text("Boxing").tag("BOXING"); Text("Tennis").tag("TENNIS"); Text("Hockey").tag("HOCKEY")
                Text("Football (NFL)").tag("AMERICAN_FOOTBALL"); Text("Baseball").tag("BASEBALL"); Text("Wrestling").tag("WRESTLING")
            }
            Picker("Date", selection: $days) { Text("Today").tag(1); Text("Last 7 days").tag(7); Text("Last 30 days").tag(30); Text("Last 90 days").tag(90); Text("All dates").tag(0) }
            #endif
        }
    }
}
