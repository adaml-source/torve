import SwiftUI
import shared

struct ApplePlaylistGuideSettings: View {
    let model: ChannelsViewModel
    let state: ChannelsUiState
    let playlist: ChannelPlaylist

    @State private var draftDefault: Bool?
    @State private var draftSources: [String]?
    @State private var submitted = false

    private var saved: PlaylistGuideSelection? { state.savedPlaylistGuides.playlists[playlist.id] }
    private var savedDefault: Bool { saved?.useDefault ?? true }
    private var savedSources: [String] { saved?.sourceIds ?? [] }
    private var useDefault: Bool { draftDefault ?? savedDefault }
    private var selectedSources: [String] { draftSources ?? savedSources }

    var body: some View {
        Toggle("Playlist’s default EPG", isOn: Binding(get: { useDefault }, set: { draftDefault = $0 }))
        ForEach(state.savedPlaylistGuides.sources, id: \.id) { source in
            Toggle(source.name, isOn: Binding(
                get: { selectedSources.contains(source.id) },
                set: { enabled in
                    draftSources = enabled ? selectedSources + [source.id] : selectedSources.filter { $0 != source.id }
                }
            ))
        }
        if state.savedPlaylistGuides.sources.isEmpty {
            Text("Add reusable sources under EPG sources.").foregroundStyle(.secondary)
        }
        Button("Save guide selection") {
            submitted = true
            model.savePlaylistGuide(playlistId: playlist.id, useDefault: useDefault, sourceIds: selectedSources)
        }
        .disabled(state.isSavingPlaylistGuides || (useDefault == savedDefault && selectedSources == savedSources))
        if submitted, let error = state.playlistGuideError {
            AppleUIText(error).font(.footnote).foregroundStyle(.red)
        }
    }
}

struct AppleEpgSourcesSettings: View {
    let model: ChannelsViewModel
    let state: ChannelsUiState

    @State private var sourceId: String?
    @State private var name = ""
    @State private var url = ""
    @State private var submitted = false
    @State private var sourceToRemove: SavedEpgSource?

    var body: some View {
        ForEach(state.savedPlaylistGuides.sources, id: \.id) { source in
            HStack {
                Text(source.name)
                Spacer()
                Button("Edit") {
                    sourceId = source.id
                    name = source.name
                    url = source.url
                }
                Button("Remove", role: .destructive) { sourceToRemove = source }
            }
        }
        #if os(tvOS)
        TextField("EPG name", text: $name).appleTVTextEntry("EPG name", text: $name)
        TextField("XMLTV URL", text: $url).appleTVTextEntry("XMLTV URL", text: $url)
        #else
        TextField("EPG name", text: $name)
        TextField("XMLTV URL", text: $url)
            .textInputAutocapitalization(.never).autocorrectionDisabled().keyboardType(.URL)
        #endif
        Button("Save EPG source") {
            submitted = true
            model.saveEpgSource(sourceId: sourceId, name: name, url: url)
        }
        .disabled(state.isSavingPlaylistGuides || name.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty ||
            !ApplePlaylistSourceDraft.isGuideURL(url))
        if sourceId != nil {
            Button("Cancel edit") { clearDraft() }
        }
        if submitted, let error = state.playlistGuideError {
            AppleUIText(error).font(.footnote).foregroundStyle(.red)
        }
        Color.clear.frame(height: 0)
            .onChange(of: state.isSavingPlaylistGuides) { saving in
                if submitted && !saving && state.playlistGuideError == nil {
                    submitted = false
                    clearDraft()
                }
            }
            .confirmationDialog("Remove this EPG source from all playlists?",
                isPresented: Binding(get: { sourceToRemove != nil }, set: { if !$0 { sourceToRemove = nil } }),
                presenting: sourceToRemove
            ) { source in
                Button("Remove source", role: .destructive) {
                    submitted = true
                    model.removeEpgSource(sourceId: source.id)
                }
            }
    }

    private func clearDraft() {
        sourceId = nil
        name = ""
        url = ""
    }
}
