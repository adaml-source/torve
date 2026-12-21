import SwiftUI
import shared

@MainActor private final class AppleCollectionsStore: ObservableObject {
    let service = AppleViewModels.shared.collections()
    @Published var bookmarks: [AppleCollectionBookmark] = []
    @Published var items: [MediaItem] = []
    @Published var title = "Collection"
    @Published var busy = false
    @Published var error: String?
    @Published var hasMore = false
    @Published var saved = false
    private var page: Int32 = 0
    private var generation = UUID()
    private var bookmarkOwner = ""
    func refresh() async {
        let current = UUID(); generation = current
        let owner = AppleViewModels.shared.nativeFeatures().owner()
        if owner != bookmarkOwner { bookmarks = []; bookmarkOwner = owner }
        busy = true; error = nil
        do {
            let result = try await service.bookmarks()
            guard generation == current, !Task.isCancelled else { return }
            bookmarks = result; busy = false
        } catch { if generation == current { self.error = "Could not load saved collections. Try again."; busy = false } }
    }
    func load(source: String, id: Int32, reset: Bool) async {
        if reset { generation = UUID(); items = []; page = 0; busy = false }
        guard !busy else { return }
        let current = generation, owner = AppleViewModels.shared.nativeFeatures().owner(); busy = true; error = nil
        do {
            let result = try await service.contents(source: source, id: id, page: page + 1)
            let savedItems = try await service.bookmarks()
            guard generation == current, owner == AppleViewModels.shared.nativeFeatures().owner(), !Task.isCancelled else { return }
            title = result.name
            var seen = Set(items.map { "\($0.type):\($0.id)" })
            items += result.items.filter { seen.insert("\($0.type):\($0.id)").inserted }
            page += 1; hasMore = result.hasMore
            saved = savedItems.contains { $0.source == source && $0.sourceId == id }; busy = false
            for start in stride(from: 0, to: result.items.count, by: 12) {
                let batch = Array(result.items[start..<min(start + 12, result.items.count)])
                guard generation == current, owner == AppleViewModels.shared.nativeFeatures().owner(), !Task.isCancelled else { return }
                guard let enriched = try? await service.enrich(items: batch), generation == current, owner == AppleViewModels.shared.nativeFeatures().owner(), !Task.isCancelled else { continue }
                let values = Dictionary(enriched.map { ("\($0.type):\($0.id)", $0) }, uniquingKeysWith: { _, next in next })
                items = items.map { values["\($0.type):\($0.id)"] ?? $0 }
            }
        } catch { if generation == current && owner == AppleViewModels.shared.nativeFeatures().owner() { self.error = "Could not load this collection. Check the connection and try again."; busy = false } }
    }
    func toggle(source: String, id: Int32) async {
        guard !busy else { return }; busy = true; error = nil
        let owner = AppleViewModels.shared.nativeFeatures().owner(); let current = generation
        do {
            if saved { try await service.remove(source: source, id: id) }
            else { try await service.save(source: source, id: id) }
            guard generation == current, owner == AppleViewModels.shared.nativeFeatures().owner(), !Task.isCancelled else { return }
            saved.toggle(); busy = false
        } catch {
            if generation == current && owner == AppleViewModels.shared.nativeFeatures().owner() {
                self.error = "Could not update the collection. Try again."; busy = false
            }
        }
    }
}

private struct AppleCollectionDestination: Hashable {
    let source: String
    let id: Int32
}

struct AppleSavedCollectionsScreen: View {
    @StateObject private var store = AppleCollectionsStore()
    @State private var destination: AppleCollectionDestination?
    @ObservedObject private var preferences = ApplePreferencesStore.shared
    var body: some View {
        List {
            Text("Save a franchise from a movie’s details. Your saved MDBLists also appear here, without adding their titles to your watchlist.").foregroundStyle(.secondary)
            if store.busy { ProgressView("Loading collections…") }
            if let error = store.error { AppleUIText(error).foregroundStyle(.red); Button("Try again") { Task { await store.refresh() } } }
            if !store.busy && store.bookmarks.isEmpty { Text("No saved collections yet").foregroundStyle(.secondary) }
            ForEach(store.bookmarks, id: \.id) { value in
                Button { destination = AppleCollectionDestination(source: value.source, id: value.sourceId) } label: {
                    HStack {
                        Label(value.name, systemImage: "square.stack")
                        Spacer()
                        Image(systemName: "chevron.right").font(AppleTypography.caption).foregroundStyle(.secondary)
                    }.frame(maxWidth: .infinity, alignment: .leading).contentShape(Rectangle())
                }
                #if os(tvOS)
                .buttonStyle(TVSettingsButtonStyle())
                #else
                .buttonStyle(.plain)
                #endif
                .accessibilityIdentifier("collections.\(value.id)")
            }
        }.applePageTitle("Saved collections").applePersonalBackground()
            .navigationDestination(isPresented: Binding(get: { destination != nil }, set: { if !$0 { destination = nil } })) {
                if let destination { AppleCollectionScreen(source: destination.source, collectionID: destination.id) }
            }
            .task(id: AppleViewModels.shared.nativeFeatures().owner()) { await store.refresh() }
            #if os(tvOS)
            .font(.system(size: 24))
            #endif
    }
}

struct AppleCollectionScreen: View {
    var source = "tmdb"
    let collectionID: Int32
    @StateObject private var store = AppleCollectionsStore()
    @ObservedObject private var preferences = ApplePreferencesStore.shared
    #if os(iOS)
    @Environment(AppRouter.self) private var router
    #else
    @State private var selected: MediaItem?
    @FocusState private var collectionFocus: String?
    @State private var initialFocusAssigned = false
    #endif
    private var width: CGFloat {
        #if os(tvOS)
        return 190
        #else
        return preferences.cardWidth
        #endif
    }
    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 24) {
                HStack {
                    Text(store.title).font(AppleTypography.title2.bold())
                    Spacer()
                    if ["tmdb", "tmdb_list", "mdblist"].contains(source) {
                        Button(store.saved ? "Unsave collection" : "Save collection") { Task { await store.toggle(source: source, id: collectionID) } }
                            .disabled(store.busy).accessibilityIdentifier("collection.save")
                            #if os(tvOS)
                            .focused($collectionFocus, equals: "save")
                            #endif
                    }
                }
                if let error = store.error { AppleUIText(error).foregroundStyle(.red); Button("Try again") { Task { await store.load(source: source, id: collectionID, reset: store.items.isEmpty) } } }
                LazyVGrid(columns: [GridItem(.adaptive(minimum: width), spacing: 24)], spacing: 24) {
                    ForEach(store.items.sorted { ($0.ratings?.imdbScore?.floatValue ?? -1) > ($1.ratings?.imdbScore?.floatValue ?? -1) }, id: \.appleGridID) { item in
                        AppleMediaCard(title: item.title, artwork: item.posterUrl, releaseYear: item.year?.intValue, width: width,
                            ratings: preferences.ratings(item), mediaID: item.id, mediaType: item.type == .series ? "tv" : "movie") { open(item) }
                    }
                }
                if store.busy { ProgressView("Loading collection…") }
                else if store.hasMore {
                    Button { Task { await store.load(source: source, id: collectionID, reset: false) } } label: {
                        Text("Load more titles").frame(maxWidth: .infinity, alignment: .leading)
                    }.accessibilityIdentifier("collection.more")
                }
                else if store.items.isEmpty && store.error == nil { Text("No titles are available in this collection yet.").foregroundStyle(.secondary) }
            }.padding(24)
        }.applePageTitle("Collection").applePersonalBackground()
            .task(id: "\(source):\(collectionID):\(AppleViewModels.shared.nativeFeatures().owner())") { await store.load(source: source, id: collectionID, reset: true) }
            #if os(tvOS)
            .onChange(of: store.busy) { _, busy in
                if !busy && !initialFocusAssigned { initialFocusAssigned = true; collectionFocus = "save" }
            }
            .sheet(isPresented: Binding(get: { selected != nil }, set: { if !$0 { selected = nil } })) {
                if let selected { TelevisionRoot(initialItem: selected) }
            }
            #endif
    }
    private func open(_ item: MediaItem) {
        #if os(iOS)
        router.navigate(to: .media(item))
        #else
        selected = item
        #endif
    }
}

struct AppleCollectionChooser: View {
    let movieID: Int32?
    let collectionID: Int32?
    let collectionName: String?
    let title: String
    @Environment(\.dismiss) private var dismiss
    @ObservedObject private var preferences = ApplePreferencesStore.shared
    @State private var query = ""
    @State private var options: [AppleCollectionChoice] = []
    @State private var busy = false
    @State private var warning: String?
    @State private var hasMore = false
    @State private var connected = false
    @State private var page: Int32 = 0
    @State private var generation = UUID()
    @State private var destination: AppleCollectionDestination?
    @FocusState private var enteringQuery: Bool
    private var service: AppleCollections { AppleViewModels.shared.collections() }
    var body: some View {
        List {
            Section {
                Text("Choose a franchise or a broader community list. Preview the titles, then save the collection you want.").foregroundStyle(.secondary)
                TextField("Search collections and lists", text: $query).appleTVTextEntry("Search collections and lists", text: $query, commit: { _ in search() }).focused($enteringQuery)
                    .accessibilityIdentifier("collections.search")
                    .onSubmit { search() }
                Button("Search") { search() }.disabled(busy).accessibilityIdentifier("collections.search.submit")
            }
            if let collectionID {
                Section("Current franchise") {
                    Button { destination = AppleCollectionDestination(source: "tmdb", id: collectionID) } label: {
                        AppleUILabel(collectionName ?? "Movie franchise", systemImage: "square.stack")
                    }.accessibilityIdentifier("collections.choice.tmdb.\(collectionID)")
                }
            }
            Section("Collections and lists") {
                ForEach(options.filter { !($0.source == "tmdb" && $0.sourceId == collectionID) }, id: \.id) { choice in
                    Button { destination = AppleCollectionDestination(source: choice.source, id: choice.sourceId) } label: {
                        VStack(alignment: .leading, spacing: 6) {
                            Text(choice.name)
                            AppleUIText((choice.source == "tmdb" ? "Franchise · TMDB" : choice.source == "tmdb_list" ? "Community list · TMDB" : "MDBList") + (choice.itemCount > 0 ? " · \(choice.itemCount) titles" : ""))
                                .font(AppleTypography.caption).foregroundStyle(.secondary)
                            if !choice.summary.isEmpty { Text(choice.summary).font(AppleTypography.caption).foregroundStyle(.secondary).lineLimit(2) }
                        }
                    }.accessibilityIdentifier("collections.choice.\(choice.source).\(choice.sourceId)")
                }
                if busy { ProgressView("Finding collections…") }
                if !busy && options.isEmpty { Text("No other collections found. Try a broader search, such as the character or universe name.").foregroundStyle(.secondary) }
                if let warning { Text(warning).foregroundStyle(.secondary); Button("Try again") { Task { await load(reset: true) } } }
                if hasMore { Button("More lists containing this movie") { Task { await load(reset: false) } }.disabled(busy).accessibilityIdentifier("collections.choices.more") }
            }
            if !connected {
                Section { NavigationLink("Connect MDBList for more collections") { AppleMdbListScreen() } }
            }
        }.applePageTitle("Choose a collection").applePersonalBackground()
            .toolbar { ToolbarItem(placement: .cancellationAction) { Button("Done") { dismiss() }.accessibilityIdentifier("collections.chooser.done") } }
            .navigationDestination(isPresented: Binding(get: { destination != nil }, set: { if !$0 { destination = nil } })) {
                if let destination { AppleCollectionScreen(source: destination.source, collectionID: destination.id) }
            }
            .task(id: AppleViewModels.shared.nativeFeatures().owner()) {
                query = (collectionName ?? title).replacingOccurrences(of: "(?i)\\s*\\([^)]*\\)|\\s+collection$", with: "", options: .regularExpression)
                await load(reset: true)
            }
    }
    private func search() { enteringQuery = false; Task { await load(reset: true) } }
    private func load(reset: Bool) async {
        if reset { generation = UUID(); page = 0; options = []; busy = false }
        guard !busy else { return }
        let expected = generation, owner = AppleViewModels.shared.nativeFeatures().owner()
        busy = true; warning = nil
        do {
            let result = try await service.choices(movieId: movieID.map { KotlinInt(int: $0) }, query: query, page: page + 1)
            guard !Task.isCancelled, generation == expected, owner == AppleViewModels.shared.nativeFeatures().owner() else { return }
            let known = Set(options.map(\.id)); options += result.options.filter { !known.contains($0.id) }
            connected = result.mdbListConnected; hasMore = result.hasMore; warning = result.warning; page += 1; busy = false
        } catch {
            guard generation == expected, owner == AppleViewModels.shared.nativeFeatures().owner() else { return }
            busy = false; warning = "Could not load collections. Check the connection and try again."
        }
    }
}
