import SwiftUI
import shared

struct ChannelsSettingsScreen: View {
    @StateObject private var wrapper = ChannelsViewModelWrapper()
    @State private var sheet: ChannelBrowseSheet?

    var body: some View {
        List {
            Section("Playlists") {
                ForEach(wrapper.state.playlists, id: \.id) { playlist in
                    NavigationLink {
                        ChannelPlaylistSettings(wrapper: wrapper, playlist: playlist)
                    } label: {
                        VStack(alignment: .leading, spacing: 4) {
                            Text(playlist.name)
                            Text(playlist.type == .xtream ? "Xtream Codes" : "M3U playlist")
                                .font(.subheadline).foregroundStyle(.secondary)
                        }
                    }.accessibilityIdentifier("settings.channels.playlist")
                }
                Button("Add playlist", systemImage: "plus") {
                    wrapper.showAddPlaylistDialog()
                    sheet = .addPlaylist
                }.accessibilityIdentifier("settings.channels.add")
            }
            Section {
                NavigationLink("EPG sources") {
                    Form { AppleEpgSourcesSettings(model: wrapper.viewModel, state: wrapper.state) }
                        .navigationTitle("EPG sources")
                }
            }
            if !wrapper.state.playlists.isEmpty {
                Section("Browsing") {
                    Button("Countries and groups", systemImage: "globe") {
                        wrapper.setCategoryManagerVisible(true)
                        sheet = .categories
                    }
                    Button("Filter and sort", systemImage: "line.3.horizontal.decrease") {
                        wrapper.setFilterSheetVisible(true)
                        sheet = .filters
                    }
                    Toggle("Show Adult Channels", isOn: Binding(get: { wrapper.state.xxxEnabled }, set: wrapper.setXxxEnabled))
                        .accessibilityIdentifier("settings.channels.showAdult")
                }
            }
            if wrapper.state.isLoading { ProgressView("Loading playlists…") }
        }
        .localizedNavigationTitle("Channels")
        .task { wrapper.viewModel.loadSavedEpgSources() }
        .modifier(ChannelBrowseSheets(wrapper: wrapper, sheet: $sheet))
    }
}

private struct ChannelPlaylistSettings: View {
    @Environment(\.dismiss) private var dismiss
    @ObservedObject var wrapper: ChannelsViewModelWrapper
    let playlist: ChannelPlaylist
    @State private var confirmRemoval = false

    init(wrapper: ChannelsViewModelWrapper, playlist: ChannelPlaylist) {
        self.wrapper = wrapper
        self.playlist = playlist
    }

    private var current: ChannelPlaylist {
        wrapper.state.playlists.first { $0.id == playlist.id } ?? playlist
    }

    var body: some View {
        Form {
            Section("Playlist") {
                NavigationLink {
                    ChannelPlaylistSourceEditor(wrapper: wrapper, playlist: current)
                        .applePremiumFeature(.sourceSetup)
                } label: { Label("Edit playlist", systemImage: "pencil") }
                    .accessibilityIdentifier("settings.channels.edit")
                Button("Select playlist") { wrapper.selectPlaylist(playlist.id) }
                    .disabled(wrapper.state.selectedPlaylistId == playlist.id)
            }
            Section("Programme guide") {
                ApplePlaylistGuideSettings(model: wrapper.viewModel, state: wrapper.state, playlist: current)
                if wrapper.state.selectedPlaylistId == playlist.id, let error = wrapper.state.guideError {
                    AppleUIText(error).font(.footnote).foregroundStyle(.secondary)
                }
            }
            Section {
                if wrapper.state.selectedPlaylistId == playlist.id {
                    Button("Refresh playlist & guide", systemImage: "arrow.clockwise") { wrapper.refreshPlaylist() }
                        .disabled(wrapper.state.isLoadingChannels)
                }
                Button("Remove playlist", role: .destructive) { confirmRemoval = true }
            }
        }
        .navigationTitle(current.name)
        .navigationBarTitleDisplayMode(.inline)
        .confirmationDialog("Remove this playlist?", isPresented: $confirmRemoval, titleVisibility: .visible) {
            Button("Remove playlist", role: .destructive) {
                wrapper.removePlaylist(playlist.id)
                dismiss()
            }
        }
    }
}

private struct ChannelPlaylistSourceEditor: View {
    @Environment(\.dismiss) private var dismiss
    let wrapper: ChannelsViewModelWrapper
    @State private var draft: ApplePlaylistSourceDraft
    @State private var saving = false
    @State private var error: String?

    init(wrapper: ChannelsViewModelWrapper, playlist: ChannelPlaylist) {
        self.wrapper = wrapper
        _draft = State(initialValue: ApplePlaylistSourceDraft(playlist))
    }

    var body: some View {
        Form {
            Section("Playlist details") {
                TextField("Playlist name", text: $draft.name).accessibilityIdentifier("playlist.edit.name")
                TextField(draft.isXtream ? "Server URL" : "Playlist URL", text: $draft.address)
                    .textInputAutocapitalization(.never).autocorrectionDisabled().keyboardType(.URL)
                    .accessibilityIdentifier("playlist.edit.address")
                if draft.isXtream {
                    TextField("Username", text: $draft.username).textInputAutocapitalization(.never).autocorrectionDisabled()
                    SecureField("New password (optional)", text: $draft.password).textInputAutocapitalization(.never)
                }
            }.disabled(saving)
            if let error { AppleUIText(error).foregroundStyle(.red).accessibilityIdentifier("playlist.edit.error") }
        }
        .localizedNavigationTitle("Edit playlist")
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            ToolbarItem(placement: .confirmationAction) {
                if saving { ProgressView() }
                else {
                    Button("Save") { Task { await save() } }
                        .disabled(!draft.canSave).accessibilityIdentifier("playlist.edit.save")
                }
            }
        }
    }

    @MainActor private func save() async {
        guard !saving else { return }
        saving = true
        defer { saving = false }
        do {
            error = try await draft.save(using: wrapper.viewModel)
            if error == nil { dismiss() }
        } catch { self.error = "Could not save playlist changes. Try again." }
    }
}
