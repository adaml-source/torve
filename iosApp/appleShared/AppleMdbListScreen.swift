import SwiftUI
import shared

@MainActor private final class AppleMdbListStore: ObservableObject {
    let vm = AppleViewModels.shared.resolve(name: "MdbListViewModel") as! MdbListViewModel
    @Published var state: MdbListUiState?
    private var collector: Closeable?
    init() {
        state = vm.state.value as? MdbListUiState
        collector = FlowCollectorHelper.shared.collect(flow: vm.state) { [weak self] value in
            Task { @MainActor in self?.state = value as? MdbListUiState }
        }
    }
    deinit { collector?.close(); vm.close() }
}

struct AppleMdbListScreen: View {
    @StateObject private var store = AppleMdbListStore()
    @ObservedObject private var preferences = ApplePreferencesStore.shared
    @State private var key = ""
    @State private var query = ""
    private enum Input: Hashable { case key, query }
    @FocusState private var input: Input?
    private var state: MdbListUiState? { store.state }
    var body: some View {
        List {
            Section("MDBList connection") {
                SecureField("MDBList API Key", text: $key).appleTVTextEntry("MDBList API Key", text: $key, secure: true)
                    .focused($input, equals: .key)
                    .textInputAutocapitalization(.never).autocorrectionDisabled()
                    .accessibilityIdentifier("mdblist.key")
                Button("Save Key") { input = nil; store.vm.saveApiKey(value: key); key = "" }
                    .disabled(key.trimmingCharacters(in: .whitespaces).isEmpty)
                    .accessibilityIdentifier("mdblist.saveKey")
                AppleUIText(state?.apiKey.isEmpty == false ? "Connected. Enabled lists appear as rows on Home." : "Get your API key at mdblist.com/preferences to search and manage your lists.")
                    .foregroundStyle(.secondary)
            }
            if let error = state?.error {
                Section { AppleUIText(error).foregroundStyle(.red); Button("Try again") { store.vm.reload() } }
            }
            Section("On your Home") {
                if state?.savedLists.isEmpty != false { Text("No lists added yet").foregroundStyle(.secondary) }
                ForEach(state?.savedLists ?? [], id: \.listId) { list in
                    #if os(tvOS)
                    // Each action needs its own List row for independent remote focus.
                    Toggle(list.name, isOn: Binding(get: { list.enabled }, set: { store.vm.toggleList(listId: list.listId, enabled: $0) }))
                        .disabled(state?.isSaving == true)
                        .accessibilityIdentifier("mdblist.enabled.\(list.listId)")
                    Button("Remove \(list.name) from Home") { store.vm.removeList(listId: list.listId) }
                        .disabled(state?.isSaving == true)
                        .accessibilityIdentifier("mdblist.remove.\(list.listId)")
                    #else
                    VStack(alignment: .leading, spacing: 10) {
                        Toggle(list.name, isOn: Binding(get: { list.enabled }, set: { store.vm.toggleList(listId: list.listId, enabled: $0) }))
                            .accessibilityIdentifier("mdblist.enabled.\(list.listId)")
                        Button("Remove from Home") { store.vm.removeList(listId: list.listId) }
                            .accessibilityIdentifier("mdblist.remove.\(list.listId)")
                    }.disabled(state?.isSaving == true)
                    #endif
                }
            }
            Section("Search lists") {
                TextField("Search MDBList…", text: $query).appleTVTextEntry("Search MDBList…", text: $query, commit: { _ in search() }).onSubmit(search)
                    .focused($input, equals: .query).submitLabel(.search)
                    .accessibilityIdentifier("mdblist.query")
                Button("Search", action: search).disabled(query.trimmingCharacters(in: .whitespaces).isEmpty || state?.apiKey.isEmpty != false)
                    .accessibilityIdentifier("mdblist.search")
                if state?.isSearching == true { ProgressView("Searching…") }
                ForEach(state?.searchResults ?? [], id: \.id) { result in listRow(result) }
            }
            Section("Your MDBLists") {
                if state?.isLoadingTop == true { ProgressView("Loading lists…") }
                ForEach(state?.ownLists ?? [], id: \.id) { result in listRow(result) }
            }
            Section("Popular lists") {
                ForEach(state?.topLists ?? [], id: \.id) { result in listRow(result) }
            }
        }.applePageTitle("MDBList")
            .task(id: AppleViewModels.shared.nativeFeatures().owner()) { store.vm.reload() }
            #if os(iOS)
            // List's automatic row action otherwise makes a toggle tap also
            // activate the Remove button in the same saved-list cell.
            .buttonStyle(.borderless)
            #endif
            #if os(tvOS)
            .font(.system(size: 24)).buttonStyle(TVSettingsButtonStyle())
            #endif
    }
    private func search() { input = nil; store.vm.setSearchQuery(query: query); store.vm.search() }
    private func listRow(_ result: MdbListInfo) -> some View {
        let saved = state?.savedLists.contains { $0.listId == result.id } == true
        return HStack {
            VStack(alignment: .leading, spacing: 6) {
                Text(result.name)
                AppleUIText("\(result.items) items · \(result.userName)").font(AppleTypography.caption).foregroundStyle(.secondary)
            }
            Spacer()
            Button(saved ? "Added" : "Add to Home") { store.vm.addList(listId: result.id, name: result.name) }
                .disabled(saved || state?.isSaving == true)
                .accessibilityIdentifier("mdblist.add.\(result.id)")
        }
    }
}
