import SwiftUI
import shared

enum TVLibraryService: String, CaseIterable, Identifiable {
    case jellyfin = "Jellyfin", plex = "Plex", emby = "Emby"
    var id: String { rawValue }
    static func configured(_ state: SettingsUiState) -> [Self] {
        guard state.personalDataUserId != nil else { return [] }
        return allCases.filter { service in state.serverLibraries.contains { $0.provider == service.rawValue.lowercased() } }
    }
}

@MainActor final class TVServerLibraryStore: ObservableObject {
    let vm = AppleViewModels.shared.resolve(name: "ServerLibraryViewModel") as! ServerLibraryViewModel
    @Published var state: ServerLibraryUiState
    private var collector: Closeable?
    init() {
        state = vm.state.value as! ServerLibraryUiState
        collector = FlowCollectorHelper.shared.collect(flow: vm.state) { [weak self] _ in
            Task { @MainActor in
                guard let self, let value = self.vm.state.value as? ServerLibraryUiState else { return }
                self.state = value
            }
        }
    }
    deinit { collector?.close(); vm.close() }
}

func tvServerLibraryScope(_ provider: String, _ server: String, _ state: SettingsUiState) -> String {
    let revision = provider == "plex" ? state.plexServerRevision : provider == "jellyfin" ? state.jellyfinServerRevision : state.embyConnectionRevision
    return "\(AppleViewModels.shared.nativeFeatures().owner())|\(provider)|\(server)|\(revision)"
}

/// The same paged, profile-scoped browser used by iOS and Fire TV, with native remote focus.
struct TVServerLibrary: View {
    let service: TVLibraryService
    var parent: ServerLibraryEntry? = nil
    var pinnedServer: String? = nil
    var person: ServerLibraryPerson? = nil
    var onContentFocused: (() -> Void)? = nil
    @StateObject private var store = TVServerLibraryStore()
    @ObservedObject private var preferences = ApplePreferencesStore.shared
    @ObservedObject private var family = AppleFamilyStore.shared
    @Environment(\.dismiss) private var dismiss
    @ObservedObject private var preview = TVFocusPreviewStore.shared
    @State private var selected: ServerLibraryEntry?
    private var expands: Bool { parent == nil && preview.enabled("page:jellyfin") }
    private var currentEntry: ServerLibraryEntry? {
        guard parent == nil, person == nil else { return nil }
        return state.entries.first { "item." + $0.id == focus } ?? state.entries.first
    }
    @State private var rememberedEntry: String?
    @State private var restoreRequested = false
    @State private var searchVisible = false
    @State private var filtersVisible = false
    @FocusState private var focus: String?
    private var state: ServerLibraryUiState { store.state }
    private var connection: ServerLibraryConnection? { state.connection }
    private var scope: String { connection.map { tvServerLibraryScope($0.provider, $0.url, preferences.state) } ?? "" }
    private var searchesAll: Bool { parent == nil && person == nil && !state.query.text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty }
    private var allowed: Bool { AppleViewModels.shared.nativeFeatures().canOpenExternalLibrary() }
    private var revision: String { "\(preferences.state.plexServerRevision)|\(preferences.state.jellyfinServerRevision)|\(preferences.state.embyConnectionRevision)" }
    var body: some View {
        ScrollViewReader { scroll in
            ScrollView {
                LazyVStack(alignment: .leading, spacing: 26) {
                    if parent != nil || person != nil { header }
                    if !allowed {
                        TVServiceCard(title: "Library access", message: "Unlock an adult profile to browse this server.", icon: "lock.shield") {
                            NavigationLink("Switch profile") { TVSettingsPanel(initialSection: "Household") }
                        }
                    } else if state.connections.isEmpty && !state.isLoading {
                        TVServiceCard(title: "Connect your library", message: "Add a server in Settings to browse its movies and shows.", icon: "externaldrive") {
                            NavigationLink("Open connection settings") { TVSettingsPanel(initialSection: service.rawValue) }
                        }
                    } else {
                        controls
                        if searchVisible || !state.query.text.isEmpty { searchField }
                        if state.query.filters.minImdbScore != nil && !state.isLoading {
                            Text("\(state.entries.count) matches · \(state.imdbChecked) titles checked").font(AppleTypography.caption).foregroundStyle(.secondary)
                        } else if let count = state.totalCount { AppleUIFormatText("%lld titles", count.int64Value).font(AppleTypography.caption).foregroundStyle(.secondary) }
                        if !expands, !searchVisible, !searchesAll, let currentEntry {
                            TVServerFeature(entry: currentEntry, scope: scope, banner: true)
                                .frame(height: 228)
                        }
                        if searchesAll {
                            results("Movies", type: "movie")
                            results("TV Shows", type: "show")
                        } else { grid(state.entries) }
                        if state.isLoading { ProgressView("Loading library…").frame(maxWidth: .infinity) }
                        if let error = state.error {
                            Text(LocalizedStringKey(error)).foregroundStyle(.secondary)
                            Button("Try again") { store.vm.reload() }.accessibilityIdentifier("server.retry")
                        } else if state.entries.isEmpty && !state.isLoading {
                            Text("No matching titles").font(AppleTypography.title3)
                            Text("Try another search or filter.").foregroundStyle(.secondary)
                        }
                        if state.nextOffset != nil && state.entries.isEmpty && state.error == nil && !state.isLoading {
                            Button("Load more") { store.vm.loadMore() }.disabled(state.isLoading).accessibilityIdentifier("server.loadMore")
                        }
                    }
                }.padding(TVLayout.pageInset).id("server.top")
            }
            .onChange(of: state.query.text) { _, _ in scroll.scrollTo("server.top", anchor: .top) }
        }
        .applePersonalBackground().toolbar(.hidden, for: .navigationBar)
        .buttonStyle(AppleAccessButtonStyle(compact: true))
        .accessibilityIdentifier("library.server." + service.rawValue.lowercased())
        .task(id: "\(preferences.state.personalDataUserId ?? "")|\(revision)|\(family.state.access.loaded)|\(family.state.access.needsUnlock)|\(parent?.id ?? "")|\(person?.id ?? "")|\(pinnedServer ?? "")") {
            store.vm.open(provider: service.rawValue.lowercased(), serverUrl: pinnedServer, parentId: parent?.id,
                personId: person?.id, configurationRevision: revision)
        }
        .onChange(of: scope) { _, _ in selected = nil; rememberedEntry = nil; restoreRequested = false; focus = nil }
        .onChange(of: focus) { _, value in
            guard let value, value.hasPrefix("item.") else { return }
            onContentFocused?()
            if state.entries.suffix(12).contains(where: { value == "item." + $0.id }) { fetchNextPage() }
        }
        .onExitCommand(perform: serverBack)
        .onChange(of: state.isLoading) { _, value in
            guard !value && selected == nil else { return }
            if restoreRequested, let rememberedEntry, state.entries.contains(where: { $0.id == rememberedEntry }) {
                focus = "item." + rememberedEntry; restoreRequested = false
            } else if focus == nil, let first = state.entries.first { focus = "item." + first.id }
        }
        .navigationDestination(isPresented: Binding(get: { selected != nil }, set: { if !$0 { selected = nil } })) {
            if let selected, let connection {
                TVServerDetail(entry: parent.map { selected.withParent(parent: $0) } ?? selected,
                    connection: connection, connectionScope: scope)
            }
        }
        .onChange(of: selected) { _, value in
            if value == nil && rememberedEntry != nil { restoreRequested = true; store.vm.reload() }
        }
        .sheet(isPresented: $filtersVisible, onDismiss: { focus = "server.filter" }) {
            AppleServerLibraryFilters(query: state.query, options: state.filterOptions, loading: state.isLoadingFilters,
                error: state.filterOptionsError, contentFilters: parent == nil, retry: { store.vm.loadFilterOptions() }) {
                    store.vm.setFilters(filters: $0, watched: $1, type: $2)
                }
        }
    }
    private var serverBack: (() -> Void)? {
        guard focus?.hasPrefix("item.") == true || searchVisible || !state.query.text.isEmpty else { return nil }
        return {
            if let focus, focus.hasPrefix("item.") {
                rememberedEntry = String(focus.dropFirst(5))
                self.focus = "server.search"
            } else if searchVisible || !state.query.text.isEmpty {
                searchVisible = false; store.vm.setSearch(text: ""); focus = "server.search"
            }
        }
    }
    private func fetchNextPage() {
        guard allowed, state.nextOffset != nil, state.error == nil, !state.isLoading else { return }
        store.vm.loadMore()
    }
    private var header: some View {
        HStack(spacing: 24) {
            if parent != nil || person != nil { Button { dismiss() } label: { Label("Back", systemImage: "chevron.left") } }
            if let person {
                ServerLibraryArtworkView(artwork: person.photo, scope: scope).frame(width: 100, height: 100).clipShape(Circle())
                Text(person.name).font(AppleTypography.title).lineLimit(2)
            } else if let parent { Text(parent.title).font(AppleTypography.title).lineLimit(2) }
            Spacer()
            Button { store.vm.reload() } label: { Label("Refresh", systemImage: "arrow.clockwise") }
                .disabled(state.isLoading).accessibilityIdentifier("server.refresh")
        }.focusSection()
    }
    private var controls: some View {
        HStack(spacing: 24) {
            if parent == nil && person == nil, let connection {
                TVChoicePicker(title: "Server", identifier: "server.choose",
                    selection: Binding(get: { connection.key }, set: { key in if let value = state.connections.first(where: { $0.key == key }) { store.vm.selectConnection(connection: value) } }),
                    options: state.connections.enumerated().map { TVChoiceOption(id: $0.element.key,
                        label: $0.element.title + " · " + TVServerPresentation.serverName($0.element.name, ordinal: $0.offset + 1,
                            serverLabel: appleLocalizedString("Server", language: preferences.state.appLanguage.code))) }, valueOnly: true)
                    .frame(maxWidth: 330)
                if searchesAll { Text("All libraries").font(AppleTypography.callout).accessibilityIdentifier("server.search.scope") }
                else if !state.sections.isEmpty {
                    TVChoicePicker(title: "Library", identifier: "server.library", selection: Binding(get: { state.section ?? "" }, set: { store.vm.selectSection(key: $0) }),
                        options: state.sections.map { TVChoiceOption(id: $0.key, label: $0.title) }, valueOnly: true).frame(maxWidth: 330)
                }
            }
            Spacer(minLength: 0)
            if parent == nil && person == nil {
                Button { store.vm.reload() } label: { Image(systemName: "arrow.clockwise") }
                    .disabled(state.isLoading).accessibilityLabel("Refresh").accessibilityIdentifier("server.refresh")
            }
            Button { searchVisible.toggle() } label: { Label("Search", systemImage: "magnifyingglass") }
                .focused($focus, equals: "server.search").accessibilityIdentifier("server.search.open")
                .onMoveCommand { direction in
                    if direction == .down && !searchVisible && state.query.text.isEmpty,
                       let entry = state.entries.first(where: { $0.id == rememberedEntry }) ?? state.entries.first {
                        focus = "item." + entry.id
                    }
                }
            TVChoicePicker(title: "Sort", identifier: "server.sort", selection: Binding(get: { state.query.sort }, set: { store.vm.setSort(sort: $0) }),
                options: [TVChoiceOption(id: "title", label: "Title A–Z"), TVChoiceOption(id: "title_desc", label: "Title Z–A"),
                    TVChoiceOption(id: "added", label: "Recently added"), TVChoiceOption(id: "year", label: "Newest year"), TVChoiceOption(id: "rating", label: "Highest rating")], icon: "arrow.up.arrow.down")
            Button { store.vm.loadFilterOptions(); filtersVisible = true } label: {
                Label("Filter", systemImage: state.query.filters.activeCount == 0 && state.query.type == "all" && state.query.watched == "all"
                    ? "line.3.horizontal.decrease" : "line.3.horizontal.decrease.circle.fill")
            }.focused($focus, equals: "server.filter").accessibilityIdentifier("library.server.filter")
        }.focusSection()
    }
    private var searchField: some View {
        HStack(spacing: 20) {
            TVTextEntryControl(title: parent == nil && person == nil ? "Search all libraries" : "Search this library",
                text: Binding(get: { state.query.text }, set: { store.vm.setSearch(text: $0) }), search: true)
                .accessibilityIdentifier("library.server.search")
            if !state.query.text.isEmpty {
                Button("Clear search") { store.vm.setSearch(text: "") }.accessibilityIdentifier("server.search.clear")
            }
        }.focusSection()
    }
    @ViewBuilder private func results(_ title: String, type: String) -> some View {
        let values = state.entries.filter { $0.type == type }
        if !values.isEmpty { Text(LocalizedStringKey(title)).font(AppleTypography.title2); grid(values) }
    }
    @ViewBuilder private func grid(_ values: [ServerLibraryEntry]) -> some View {
        if expands {
            LazyVStack(alignment: .leading, spacing: 28) {
                ForEach(0..<((values.count + 4) / 5), id: \.self) { row in
                    previewRow(Array(values.dropFirst(row * 5).prefix(5)))
                }
            }
        } else { standardGrid(values) }
    }
    private func previewRow(_ entries: [ServerLibraryEntry]) -> some View {
        let active = entries.first(where: { focus == "item." + $0.id })
        return HStack(alignment: .top, spacing: 20) {
            ForEach(entries, id: \.id) { entry in
                let expanded = entry.id == active?.id
                Button { rememberedEntry = entry.id; selected = entry } label: {
                    if expanded {
                        TVServerFeature(entry: entry, scope: scope, banner: false)
                            .frame(width: 586, height: 525)
                    } else {
                        TVServerPoster(entry: entry, scope: scope, serverTitle: service.rawValue)
                            .frame(width: 236)
                    }
                }.buttonStyle(TVServerPosterStyle()).focused($focus, equals: "item." + entry.id)
                    .accessibilityIdentifier("server.item." + entry.id)
                    .onAppear { if entry.id == state.entries.last?.id { fetchNextPage() } }
            }
        }.frame(minHeight: 525, alignment: .top).focusSection()
    }
    private func standardGrid(_ values: [ServerLibraryEntry]) -> some View {
        LazyVGrid(columns: [GridItem(.adaptive(minimum: parent?.type == "season" ? 320 : 200, maximum: parent?.type == "season" ? 400 : 250), spacing: 30)], alignment: .leading, spacing: 28) {
            ForEach(values, id: \.id) { entry in
                Button { rememberedEntry = entry.id; selected = entry } label: { TVServerPoster(entry: entry, scope: scope, serverTitle: service.rawValue) }
                    .buttonStyle(TVServerPosterStyle()).focused($focus, equals: "item." + entry.id)
                    .accessibilityIdentifier("server.item." + entry.id)
                    .onAppear { if entry.id == state.entries.last?.id { fetchNextPage() } }
            }
        }.focusSection()
    }
}

/// Keep the actual server entry and scope intact. Catalogue enrichment supplies
/// optional labels only, never a new playback target or server credential.
private struct TVServerFeature: View {
    let entry: ServerLibraryEntry
    let scope: String
    let banner: Bool
    @ObservedObject private var prefs = ApplePreferencesStore.shared
    @StateObject private var metadata = TVServerPosterMetadata()
    private var language: String { prefs.state.appLanguage.code }
    private var media: MediaItem? {
        guard let item = entry.presentation?.mediaItem else { return nil }
        return metadata.value(item, scope: scope, language: language, apiKey: prefs.state.mdblistApiKey) ?? item
    }
    private var art: some View {
        GeometryReader { geo in
            ServerLibraryArtworkView(artwork: entry.backdrop ?? entry.poster, scope: scope,
                publicURL: media?.titlelessBackdropUrl ?? media?.backdropUrl)
                .frame(width: geo.size.width, height: geo.size.height).clipped()
        }
    }
    private var title: some View {
        AppleMediaTitle(title: entry.title, logoURL: media?.logoUrl, maximumWidth: banner ? 720 : 500,
            mediaID: media?.id, mediaType: entry.type == "show" ? "tv" : "movie", compact: true, artworkHeight: 72, catalogueItem: media)
            .frame(height: 78, alignment: .leading)
    }
    var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            if banner { title }
            else {
                art.frame(height: 330)
                    .overlay(LinearGradient(colors: [.clear, .clear, .black.opacity(0.82)], startPoint: .top, endPoint: .bottom))
                    .overlay(alignment: .bottomLeading) { title.padding(18) }
                    .clipShape(RoundedRectangle(cornerRadius: 16))
                    .overlay(RoundedRectangle(cornerRadius: 16).strokeBorder(.white, lineWidth: 4))
            }
            HStack(spacing: 16) {
                if let year = entry.year { Text(year.stringValue) }
                if let media { AppleRatingRow(values: prefs.ratings(media), compact: true) }
                if let quality = entry.quality { Text(quality).lineLimit(1) }
                if entry.watched { Image(systemName: "checkmark.circle.fill").foregroundStyle(AppleAccessTheme.accent) }
            }.font(AppleTypography.caption)
            let summary = entry.summary.isEmpty ? (media?.overview ?? "") : entry.summary
            if !summary.isEmpty {
                Text(summary).font(AppleTypography.callout).multilineTextAlignment(.leading)
                    .lineLimit(banner ? 2 : 3).frame(maxWidth: banner ? 940 : 586, alignment: .leading)
            }
            Spacer(minLength: 0)
        }.padding(.horizontal, banner ? 16 : 0).frame(maxWidth: .infinity, alignment: .leading)
            .background {
                if banner {
                    art.mask(LinearGradient(colors: [.clear, .black], startPoint: .init(x: 0.25, y: 0), endPoint: .trailing))
                        .mask(LinearGradient(colors: [.black, .black, .clear], startPoint: .top, endPoint: .bottom))
                }
            }.accessibilityLabel(entry.title)
            .task(id: scope + "|" + entry.id + "|" + language) {
                if let item = entry.presentation?.mediaItem {
                    await metadata.load(item, scope: scope, language: language, apiKey: prefs.state.mdblistApiKey)
                }
            }
    }
}
