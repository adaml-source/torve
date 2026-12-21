import SwiftUI
import shared

@MainActor final class AppleServerLibraryStore: ObservableObject {
    let vm = AppleViewModels.shared.resolve(name: "ServerLibraryViewModel") as! ServerLibraryViewModel
    @Published var state: ServerLibraryUiState
    private var collector: Closeable?
    init() {
        state = vm.state.value as! ServerLibraryUiState
        collector = FlowCollectorHelper.shared.collect(flow: vm.state) { [weak self] value in
            Task { @MainActor in if let state = value as? ServerLibraryUiState { self?.state = state } }
        }
    }
    deinit { collector?.close(); vm.close() }
}

func serverLibraryConnectionID(_ provider: String, _ server: String, _ state: SettingsUiState) -> String {
    let revision = provider == "plex" ? state.plexServerRevision : provider == "jellyfin" ? state.jellyfinServerRevision : state.embyConnectionRevision
    return "\(AppleViewModels.shared.nativeFeatures().owner())|\(provider)|\(server)|\(revision)"
}

struct ServerLibraryScreen: View {
    var provider = ""
    var serverUrl: String? = nil
    var parent: ServerLibraryEntry? = nil
    var person: ServerLibraryPerson? = nil
    @StateObject private var store = AppleServerLibraryStore()
    @ObservedObject private var preferences = ApplePreferencesStore.shared
    @ObservedObject private var family = AppleFamilyStore.shared
    @Environment(\.dismiss) private var dismiss
    @Environment(\.dynamicTypeSize) private var dynamicTypeSize
    @Environment(\.horizontalSizeClass) private var horizontalSizeClass
    @State private var searchVisible = false
    @State private var filtersVisible = false
    @FocusState private var searchFocused: Bool
    private var state: ServerLibraryUiState { store.state }
    private var connection: ServerLibraryConnection? { state.connection }
    private var searchingAllLibraries: Bool {
        parent == nil && person == nil && !state.query.text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
    }
    private var scope: String { connection.map { serverLibraryConnectionID($0.provider, $0.url, preferences.state) } ?? "" }
    private var columns: [GridItem] {
        [GridItem(.adaptive(minimum: parent?.type == "season" ? 160 : dynamicTypeSize.isAccessibilitySize ? 160 : horizontalSizeClass == .regular ? 140 : 100, maximum: parent?.type == "season" ? 300 : 190), spacing: 12, alignment: .top)]
    }
    var body: some View {
        VStack(spacing: 0) {
            if parent == nil && person == nil, let connection {
                Menu {
                    ForEach(state.connections, id: \.key) { server in
                        Button { store.vm.selectConnection(connection: server) } label: {
                            Label(server.name, systemImage: server.key == connection.key ? "checkmark" : "externaldrive")
                        }
                    }
                } label: {
                    HStack(spacing: 6) {
                        Image(systemName: "externaldrive")
                        Text(connection.name).lineLimit(1)
                        if state.connections.count > 1 { Image(systemName: "chevron.down").font(.caption2) }
                        Spacer()
                    }.font(.subheadline.weight(.semibold)).padding(.horizontal, 16).padding(.vertical, 6)
                }.buttonStyle(.plain).disabled(state.connections.count < 2)
                    .accessibilityLabel("Choose server: \(connection.name)").accessibilityIdentifier("library.server.connection")
            }
            controls.padding(.horizontal, 16).padding(.vertical, 4)
            if searchVisible || !state.query.text.isEmpty {
                HStack(spacing: 10) {
                    Image(systemName: "magnifyingglass").foregroundStyle(.secondary)
                    TextField(LocalizedStringKey(parent == nil && person == nil ? "Search all libraries" : "Search this library"), text: Binding(get: { state.query.text }, set: { store.vm.setSearch(text: $0) }))
                        .textInputAutocapitalization(.never).autocorrectionDisabled().focused($searchFocused)
                        .submitLabel(.search).accessibilityIdentifier("library.server.search")
                    Button { store.vm.setSearch(text: ""); searchVisible = false; searchFocused = false } label: { Image(systemName: "xmark.circle.fill") }
                        .accessibilityLabel("Clear search")
                }.padding(10).background(.primary.opacity(0.06), in: RoundedRectangle(cornerRadius: 10)).padding(.horizontal, 16).padding(.bottom, 8)
            }
            ScrollView {
                LazyVStack(alignment: .leading, spacing: 18) {
                    if let person {
                        HStack(spacing: 16) {
                            ServerLibraryArtworkView(artwork: person.photo, scope: scope).frame(width: 84, height: 84).clipShape(Circle())
                            VStack(alignment: .leading, spacing: 5) {
                                Text(person.name).font(.title2.weight(.bold))
                                Text("On this server").font(.subheadline).foregroundStyle(.secondary)
                            }
                        }.accessibilityIdentifier("library.server.personHeader")
                    }
                    if state.query.filters.minImdbScore != nil {
                        if state.isLoading { AppleUIText("Checking IMDb ratings…").font(.caption).foregroundStyle(.secondary) }
                        else { Text("\(state.entries.count) matches · \(state.imdbChecked) titles checked").font(.caption).foregroundStyle(.secondary) }
                    } else if let count = state.totalCount?.intValue {
                        AppleUIFormatText("%lld titles", Int64(count)).font(.caption.monospacedDigit()).foregroundStyle(.secondary)
                    }
                    if searchingAllLibraries {
                        searchResults("Movies", type: "movie")
                        searchResults("TV Shows", type: "show")
                    } else {
                        titleGrid(state.entries)
                    }
                    if state.isLoading && state.entries.isEmpty {
                        LazyVGrid(columns: columns, alignment: .leading, spacing: 20) {
                            ForEach(0..<9, id: \.self) { _ in
                                RoundedRectangle(cornerRadius: 10).fill(.primary.opacity(0.06)).aspectRatio(parent?.type == "season" ? 16 / 9 : 2 / 3, contentMode: .fit).accessibilityHidden(true)
                            }
                        }
                    }
                    if state.isLoading { ProgressView("Loading library…").frame(maxWidth: .infinity) }
                    if let error = state.error {
                        VStack(spacing: 10) { Text(error).font(.callout).foregroundStyle(.secondary); Button("Try again") { store.vm.reload() } }.frame(maxWidth: .infinity)
                    } else if !state.isLoading && state.entries.isEmpty {
                        ContentUnavailableView("No matching titles", systemImage: "film", description:
                            Text(state.query.filters.minImdbScore != nil && state.nextOffset != nil
                                ? "No matches yet. Load more to check the remaining titles." : "Try another search or filter."))
                    }
                    if state.nextOffset != nil {
                        Button("Load more") { store.vm.loadMore() }.buttonStyle(.bordered).disabled(state.isLoading).frame(maxWidth: .infinity)
                    }
                }.padding(.horizontal, 16).padding(.top, person == nil ? 8 : 16).padding(.bottom, 24)
            }.refreshable { store.vm.reload() }
        }.sheet(isPresented: $filtersVisible) {
            AppleServerLibraryFilters(query: state.query, options: state.filterOptions, loading: state.isLoadingFilters,
                error: state.filterOptionsError, contentFilters: parent == nil, retry: { store.vm.loadFilterOptions() }) {
                    store.vm.setFilters(filters: $0, watched: $1, type: $2)
                }
        }.applePersonalBackground().tint(SVColor.amber).toolbar(.hidden, for: .navigationBar)
            .task(id: "\(preferences.state.personalDataUserId ?? "")|\(preferences.state.plexServerRevision)|\(preferences.state.jellyfinServerRevision)|\(preferences.state.embyConnectionRevision)|\(family.state.access.loaded)|\(provider)|\(serverUrl ?? "")|\(parent?.id ?? "")|\(person?.id ?? "")") {
                store.vm.open(provider: provider, serverUrl: serverUrl, parentId: parent?.id, personId: person?.id, configurationRevision: "\(preferences.state.plexServerRevision)|\(preferences.state.jellyfinServerRevision)|\(preferences.state.embyConnectionRevision)")
            }
    }
    private var controls: some View {
        HStack(spacing: 12) {
            if parent != nil || person != nil {
                Button { dismiss() } label: { Image(systemName: "chevron.left").frame(width: 32, height: 36) }.accessibilityLabel("Back")
            }
            if person != nil { Text("On this server").font(.subheadline.weight(.semibold)).lineLimit(1) }
            else if let parent { Text(parent.title).font(.subheadline.weight(.semibold)).lineLimit(1) }
            else if searchingAllLibraries {
                Text("All libraries").font(.subheadline.weight(.semibold)).accessibilityIdentifier("library.server.search.scope")
            }
            else if !state.sections.isEmpty {
                Menu {
                    ForEach(state.sections, id: \.key) { section in
                        Button { store.vm.selectSection(key: section.key) } label: { Label(section.title, systemImage: section.key == state.section ? "checkmark" : "rectangle.stack") }
                    }
                } label: {
                    HStack(spacing: 5) { Text(state.sections.first { $0.key == state.section }?.title ?? "Library").lineLimit(1); Image(systemName: "chevron.down").font(.caption2) }
                        .font(.subheadline.weight(.semibold))
                }.accessibilityIdentifier("library.server.section")
            }
            Spacer(minLength: 0)
            Button { searchVisible = true; searchFocused = true } label: { Image(systemName: "magnifyingglass").frame(width: 32, height: 36) }
                .accessibilityLabel("Search library").accessibilityIdentifier("library.server.search.open")
            Menu {
                ForEach([("title", "Title A–Z"), ("title_desc", "Title Z–A"), ("added", "Recently added"), ("year", "Newest year"), ("rating", "Highest rating")], id: \.0) { key, label in
                    Button { store.vm.setSort(sort: key) } label: { Label(LocalizedStringKey(label), systemImage: state.query.sort == key ? "checkmark" : "arrow.up.arrow.down") }
                }
            } label: { Image(systemName: "arrow.up.arrow.down").frame(width: 32, height: 36) }
                .accessibilityLabel("Sort library").accessibilityIdentifier("library.server.sort")
            Button { store.vm.loadFilterOptions(); filtersVisible = true } label: {
                Image(systemName: state.query.filters.activeCount == 0 && state.query.watched == "all" && state.query.type == "all"
                    ? "line.3.horizontal.decrease" : "line.3.horizontal.decrease.circle.fill").frame(width: 32, height: 36)
            }.accessibilityLabel("Filter library").accessibilityIdentifier("library.server.filter")
        }.buttonStyle(.plain).frame(minHeight: 40)
    }
    @ViewBuilder private func searchResults(_ title: String, type: String) -> some View {
        let entries = state.entries.filter { $0.type == type }
        if !entries.isEmpty {
            Text(LocalizedStringKey(title)).font(.title3.weight(.semibold))
                .accessibilityIdentifier("library.server.search.group.\(type)")
            titleGrid(entries)
        }
    }
    private func titleGrid(_ entries: [ServerLibraryEntry]) -> some View {
        LazyVGrid(columns: columns, alignment: .leading, spacing: 20) {
            ForEach(entries, id: \.id) { entry in
                if let connection {
                    NavigationLink {
                        ServerLibraryDetailScreen(entry: entry, server: connection.url, connectionID: scope, provider: connection.provider)
                    } label: { ServerLibraryPosterCard(entry: entry, scope: scope, provider: connection.provider, server: connection.url) }
                        .buttonStyle(.plain).accessibilityIdentifier("library.server.title.\(entry.id)")
                }
            }
        }
    }
}

struct ServerLibraryPosterCard: View {
    let entry: ServerLibraryEntry
    let scope: String
    let provider: String
    let server: String
    @ObservedObject private var offline = AppleOfflineDownloads.shared
    private var downloaded: Bool { offline.record(entry: entry, provider: provider, server: server) != nil }
    private var containsEpisodes: Bool { entry.type == "show" || entry.type == "season" }
    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            Color.clear.aspectRatio(entry.type == "episode" ? 16 / 9 : 2 / 3, contentMode: .fit)
                .overlay { ServerLibraryArtworkView(artwork: entry.poster ?? entry.backdrop, scope: scope) }
                .clipShape(RoundedRectangle(cornerRadius: 10))
                .overlay(alignment: .topLeading) {
                    if let quality = entry.quality {
                        Text(quality).font(.caption2.weight(.bold)).foregroundStyle(.white).padding(.horizontal, 6).padding(.vertical, 4)
                            .background(.black.opacity(0.8), in: RoundedRectangle(cornerRadius: 5)).padding(7)
                    }
                }
                .overlay(alignment: .topTrailing) {
                    if entry.watched { Image(systemName: "checkmark.circle.fill").foregroundStyle(SVColor.amber).padding(7) }
                }
                .overlay(alignment: .bottomTrailing) {
                    if downloaded { AppleOfflineMark(containsEpisodes: containsEpisodes, compact: true).padding(6) }
                }
            Text(entry.title).font(.subheadline.weight(.medium)).foregroundStyle(.primary).lineLimit(2, reservesSpace: true)
            Text(entry.type == "episode" ? entry.index.map { "Episode \($0.intValue)" } ?? " " : entry.year?.stringValue ?? " ").font(.caption).foregroundStyle(.secondary)
        }.accessibilityElement(children: .ignore).accessibilityLabel([entry.title, entry.year?.stringValue, entry.quality].compactMap { $0 }.joined(separator: ", "))
            .accessibilityValue(downloaded ? (containsEpisodes ? Text("Downloaded episodes") : Text("Downloaded")) : Text(""))
    }
}
