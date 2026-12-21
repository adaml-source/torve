import SwiftUI
import shared

final class AppleTraktListsStore: ObservableObject {
    let vm = AppleViewModels.shared.resolve(name: "TraktListsViewModel") as! TraktListsViewModel
    @Published var state: TraktListsState
    private var collector: Closeable?
    init() {
        state = vm.state.value as! TraktListsState
        vm.load(forTitle: nil)
        collector = FlowCollectorHelper.shared.collect(flow: vm.state) { [weak self] value in
            DispatchQueue.main.async { if let value = value as? TraktListsState { self?.state = value } }
        }
    }
    deinit { collector?.close(); vm.clear() }
}
struct AppleTraktListsScreen: View {
    @Environment(AppRouter.self) private var router
    @StateObject private var store = AppleTraktListsStore()
    @State private var name = ""
    @State private var create = false
    @State private var editing: TraktPersonalList?
    var body: some View {
        List {
            if store.state.loading || store.state.busy { ProgressView() }
            if let error = store.state.error { AppleUIText(error).foregroundStyle(.red) }
            if !store.state.connected {
                NavigationLink(value: Route.traktSettings) { Label("Connect Trakt to use your lists", systemImage: "link") }
            }
            if let selected = store.state.selected {
                Button { store.vm.closeList() } label: { Label("All lists", systemImage: "chevron.left") }
                Section(selected.name) {
                    ForEach(store.state.items, id: \.id) { item in
                        Button { router.navigate(to: .media(item)) } label: {
                            Label(item.title, systemImage: item.type == .series ? "tv" : "film")
                        }
                    }
                }
            } else {
                ForEach(Array(store.state.lists.enumerated()), id: \.offset) { _, list in
                    Button { store.vm.browse(list: list) } label: { Label(list.name, systemImage: "list.bullet.rectangle") }
                    .swipeActions {
                        Button("Delete", role: .destructive) { store.vm.delete(list: list, onSaved: {}) }
                    }
                    .contextMenu { Button("Rename") { name = list.name; editing = list } }
                }
            }
        }.localizedNavigationTitle("Trakt lists").toolbar { Button { create = true } label: { Image(systemName: "plus") }.disabled(!store.state.connected || store.state.busy) }
        .alert("New list", isPresented: $create) {
            TextField("List name", text: $name)
            Button("Create") { if !name.trimmingCharacters(in: .whitespaces).isEmpty { store.vm.create(name: name, onSaved: {}); name = "" } }
            Button("Cancel", role: .cancel) { name = "" }
        }
        .alert("Rename list", isPresented: Binding(get: { editing != nil }, set: { if !$0 { editing = nil } })) {
            TextField("List name", text: $name)
            Button("Save") { if let list = editing, !name.trimmingCharacters(in: .whitespaces).isEmpty { store.vm.rename(list: list, name: name, onSaved: {}) }; editing = nil; name = "" }
            Button("Cancel", role: .cancel) { editing = nil; name = "" }
        }
    }
}
struct AppleCatalogGroupsScreen: View {
    private let repo = AppleViewModels.shared.resolve(name: "CatalogGroupRepository") as! CatalogGroupRepository
    @StateObject private var home = HomeViewModelWrapper()
    @State private var groups: [CatalogGroup] = []
    @State private var collector: Closeable?
    @State private var name = ""
    @State private var selected = Set<String>()
    @State private var error: String?
    var body: some View {
        List {
            if let error { AppleUIText(error).foregroundStyle(.red) }
            Section("Your groups") {
                ForEach(groups, id: \.id) { group in
                    NavigationLink { AppleCatalogGroupDetail(group: group) } label: { VStack(alignment: .leading, spacing: 8) {
                        Text(group.name).font(.headline)
                        AppleUIText("\(group.catalogIds.count) catalogs").font(.caption).foregroundStyle(.secondary)
                    } }.swipeActions { Button("Delete", role: .destructive) { Task { try? await repo.delete(id: group.id) } } }
                }
            }
            Section("Create group") {
                TextField("Name", text: $name)
                ForEach(home.state.shelves, id: \.id) { shelf in
                    Toggle(shelf.title, isOn: Binding(get: { selected.contains("catalog:\(shelf.id)") }, set: { value in
                        if value { selected.insert("catalog:\(shelf.id)") } else { selected.remove("catalog:\(shelf.id)") }
                    }))
                }
                Button("Save group") {
                    Task {
                        do { try await repo.save(group: CatalogGroup(id: UUID().uuidString, name: name, catalogIds: Array(selected), pinned: true, presentation: .posters)); name = ""; selected = []; error = nil }
                        catch { self.error = "Could not save the group. Try again." }
                    }
                }.disabled(name.trimmingCharacters(in: .whitespaces).isEmpty || selected.isEmpty)
            }
        }.localizedNavigationTitle("Catalog groups").onAppear {
            collector = FlowCollectorHelper.shared.collect(flow: repo.groups) { value in DispatchQueue.main.async { groups = value as? [CatalogGroup] ?? [] } }
        }.onDisappear { collector?.close(); collector = nil }
    }
}

private struct AppleCatalogGroupDetail: View {
    @Environment(AppRouter.self) private var router
    let group: CatalogGroup
    @StateObject private var home = HomeViewModelWrapper()
    var body: some View {
        ScrollView { LazyVStack(alignment: .leading, spacing: 24) {
            ForEach(home.state.shelves.filter { group.catalogIds.contains("catalog:\($0.id)") }, id: \.id) { shelf in
                Text(shelf.title).font(.title2.bold())
                LazyVGrid(columns: [GridItem(.adaptive(minimum: 110))], spacing: 16) {
                    ForEach(shelf.items, id: \.id) { item in
                        Button { router.navigate(to: .media(item)) } label: { PosterCard(item: item) }.buttonStyle(.plain)
                    }
                }
            }
        }.padding(16) }.navigationTitle(group.name)
    }
}
