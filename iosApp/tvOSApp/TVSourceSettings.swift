import SwiftUI
import shared

/// Opaque setup pages keep background connection controls out of the form's hierarchy.
private struct TVConnectionSetupPage<Content: View>: View {
    let title: String
    let busy: Bool
    let cancel: () -> Void
    @ViewBuilder let content: () -> Content
    var body: some View {
        VStack(alignment: .leading, spacing: 28) {
            HStack {
                Text(LocalizedStringKey(title)).font(AppleTypography.title2)
                Spacer()
                Button("Cancel", action: cancel).buttonStyle(AppleAccessButtonStyle(compact: true))
                    .disabled(busy).accessibilityIdentifier("connection.setup.cancel")
            }
            content()
        }.padding(TVLayout.panelInset).frame(width: 1040)
            .modifier(AppleGlassSurface(radius: 28, interactive: false))
            .padding(48).frame(maxWidth: .infinity, maxHeight: .infinity)
            .background(AppleAccessTheme.background.ignoresSafeArea())
            .onExitCommand { if !busy { cancel() } }
    }
}

struct TVPlaylistSetup: View {
    let onSaved: () -> Void
    @StateObject private var store = TVChannelSettingsStore()
    @Environment(\.dismiss) private var dismiss
    @State private var submitted = false
    private var state: ChannelsUiState { store.state }
    private var busy: Bool { state.isAddingPlaylist }
    private var valid: Bool {
        !state.newPlaylistName.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty &&
        (state.newPlaylistType == "xtream" ? !state.newXtreamServer.isEmpty && !state.newXtreamUsername.isEmpty && !state.newXtreamPassword.isEmpty : !state.newPlaylistUrl.isEmpty)
    }
    private func cancel() { submitted = false; store.vm.dismissAddPlaylistDialog(); dismiss() }
    var body: some View {
        TVConnectionSetupPage(title: "Playlist", busy: busy, cancel: cancel) {
            TVChoicePicker(title: "Connection", identifier: "playlist.type",
                selection: Binding(get: { state.newPlaylistType }, set: { store.vm.setNewPlaylistType(type: $0) }),
                options: [TVChoiceOption(id: "m3u", label: "M3U"), TVChoiceOption(id: "xtream", label: "Xtream")], requestInitialFocus: true, settingsRow: true)
                .disabled(busy)
            VStack(spacing: 16) {
                TVSettingsField("Playlist name", text: Binding(get: { state.newPlaylistName }, set: { store.vm.setNewPlaylistName(name: $0) })).accessibilityIdentifier("playlist.name")
                if state.newPlaylistType == "xtream" {
                    TVSettingsField("Server URL", text: Binding(get: { state.newXtreamServer }, set: { store.vm.setNewXtreamServer(server: $0) })).accessibilityIdentifier("playlist.server")
                    TVSettingsField("Username", text: Binding(get: { state.newXtreamUsername }, set: { store.vm.setNewXtreamUsername(username: $0) })).accessibilityIdentifier("playlist.username")
                    TVSettingsField("Password", text: Binding(get: { state.newXtreamPassword }, set: { store.vm.setNewXtreamPassword(password: $0) }), secure: true).accessibilityIdentifier("playlist.password")
                } else {
                    TVSettingsField("M3U URL", text: Binding(get: { state.newPlaylistUrl }, set: { store.vm.setNewPlaylistUrl(url: $0) })).accessibilityIdentifier("playlist.url")
                }
                TVSettingsField("EPG URL (optional)", text: Binding(get: { state.newPlaylistEpgUrl }, set: { store.vm.setNewPlaylistEpgUrl(url: $0) })).accessibilityIdentifier("playlist.epg")
            }.disabled(busy)
            Text("Save imports the playlist and updates your channels. An empty EPG field uses the provider’s guide when available.")
                .font(AppleTypography.caption).foregroundStyle(AppleAccessTheme.muted).fixedSize(horizontal: false, vertical: true)
            if submitted, let error = store.vm.playlistImportErrorMessage() {
                AppleUIText(error).font(AppleTypography.body).foregroundStyle(.red).fixedSize(horizontal: false, vertical: true)
                    .accessibilityIdentifier("playlist.save-error")
            }
            Button { submitted = true; store.vm.addPlaylist() } label: {
                HStack { AppleUIText(busy ? "Saving playlist…" : "Save"); Spacer(); if busy { ProgressView() } else { Image(systemName: "checkmark") } }
            }.buttonStyle(TVSettingsButtonStyle(selected: true)).disabled(busy || !valid)
                .accessibilityIdentifier("playlist.save")
        }
        .onAppear { store.vm.showAddPlaylistDialog() }
        .onChange(of: state.showAddPlaylist) { _, visible in
            if submitted && !visible { onSaved() }
        }
    }
}

@MainActor final class TVProviderHealthStore: ObservableObject {
    static let shared = TVProviderHealthStore()
    @Published private(set) var checking = Set<String>()
    private var checkingCollector: Closeable?
    var running: Bool { !checking.isEmpty }
    func warning(_ item:ProviderHealthEntry) -> Bool { item.status == .red || item.status == .yellow }
    var issues:[ProviderHealthEntry] { entries.filter(warning).sorted { $0.status == .red && $1.status != .red } }
    var firstIssue:ProviderHealthEntry? { issues.first }
    var visible:[ProviderHealthEntry] { issues + entries.filter { !warning($0) && $0.status != .unconfigured } }
    var unused:[ProviderHealthEntry] { entries.filter { $0.status == .unconfigured } }
    func detail(_ item:ProviderHealthEntry) -> String {
        if checking.contains(item.providerKey) { return "Checking…" }
        switch item.status {
        case .red: return "Connection failed"
        case .yellow: return "Needs attention"
        case .green: return "Available"
        case .unconfigured: return "Not set up"
        default: return "Not checked"
        }
    }
    func destination(_ item:ProviderHealthEntry) -> String {
        let key = item.providerKey.lowercased()
        if key.hasPrefix("automation:") { return "Library downloads & *Arr" }
        if key.contains("nzbdav") { return "NzbDAV" }
        switch item.category.name {
        case "IPTV": return "Channels"
        case "EPG": return "Programme guide"
        case "DEBRID": return "Connections"
        case "TRAKT": return "Trakt"
        case "SIMKL": return "SIMKL"
        case "PLAYBACK": return "Playback"
        case "REQUEST_MANAGER": return "Seerr"
        case "USENET_PROVIDER","USENET_INDEXER","DOWNLOAD_CLIENT": return "Usenet"
        case "PLEX_JELLYFIN":
            switch key {
            case "library:plex": return "Plex"
            case "library:jellyfin": return "Jellyfin"
            case "library:emby": return "Emby"
            default: return "Media servers"
            }
        default: return "Content sources"
        }
    }

    let coordinator = AppleViewModels.shared.resolve(name: "ProviderHealthCoordinator") as! ProviderHealthCoordinator
    @Published var entries: [ProviderHealthEntry] = []
    private var collector: Closeable?
    init() {
        checkingCollector = FlowCollectorHelper.shared.collect(flow: coordinator.checking) { [weak self] value in
            Task { @MainActor in self?.checking = value as? Set<String> ?? [] }
        }
        entries = coordinator.entries.value as? [ProviderHealthEntry] ?? []
        collector = FlowCollectorHelper.shared.collect(flow: coordinator.entries) { [weak self] value in
            Task { @MainActor in self?.entries = value as? [ProviderHealthEntry] ?? [] }
        }
    }
    deinit { collector?.close(); checkingCollector?.close() }
}

struct TVPandaSettings: View {
    @StateObject private var store: PandaSetupViewModelWrapper
    init(store: PandaSetupViewModelWrapper? = nil) {
        _store = StateObject(wrappedValue: store ?? PandaSetupViewModelWrapper())
    }
    @State private var recoveryKey = ""
    @State private var remove = false
    private var vm: PandaSetupViewModel { store.viewModel }
    private var state: PandaSetupUiState { store.state }
    var body: some View {
        VStack(alignment: .leading, spacing: 28) {
            Text("Choose the services you use for streams and Usenet downloads.").foregroundStyle(.secondary)
            TVSettingsGroup("Source mode") {
            HStack(spacing: 24) {
                Button("Cloud providers & torrents") { vm.selectSetupMode(mode: .debrid) }
                    .buttonStyle(TVSettingsButtonStyle(selected: state.setupMode == .debrid))
                    .accessibilityValue(state.setupMode == .debrid ? "Selected" : "Not selected")
                Button("Usenet only") { vm.selectSetupMode(mode: .usenetOnly) }
                    .buttonStyle(TVSettingsButtonStyle(selected: state.setupMode == .usenetOnly))
                    .accessibilityValue(state.setupMode == .usenetOnly ? "Selected" : "Not selected")
            }
            }
            if state.setupMode == .debrid {
                TVSettingsGroup("Cloud providers") {
                LazyVGrid(columns: [GridItem(.flexible()), GridItem(.flexible())], spacing: 16) {
                ForEach(state.providers.filter { $0.id != "none" }, id: \.id) { provider in
                    Button { store.selectProvider(provider) } label: {
                        VStack(alignment: .leading, spacing: 6) {
                            Text(provider.name)
                            Text(state.debridStatusLabel(providerId: provider.id)).font(AppleTypography.caption).foregroundStyle(AppleAccessTheme.muted)
                                .lineLimit(2)
                        }
                    }.buttonStyle(TVSettingsButtonStyle(selected: state.selectedProvider?.id == provider.id))
                        .accessibilityIdentifier("panda.provider.\(provider.id)")
                }
                }
                if state.providersLoading { ProgressView("Loading providers…") }
                else if state.providers.isEmpty { Button("Retry providers") { store.retryLoadProviders() } }
                }
                if let provider = state.selectedProvider {
                    TVSettingsGroup("Provider connection · \(provider.name)") {
                    Text(state.debridStatusLabel(providerId: provider.id))
                        .accessibilityIdentifier("panda.provider.status")
                    if state.hasDebridCredential(providerId: provider.id) {
                        Toggle("Use this provider", isOn: Binding(
                            get: { state.isDebridEnabled(providerId: provider.id) },
                            set: { vm.setDebridProviderEnabled(providerId: provider.id, enabled: $0) }
                        )).disabled(state.authLoading || state.debridApiKeys[provider.id] == nil)
                            .accessibilityIdentifier("panda.provider.enabled")
                        HStack(spacing: 24) {
                            Button("Reconnect") { vm.reconnectSelectedDebrid() }
                                .accessibilityIdentifier("panda.provider.reconnect")
                            Button("Disconnect") { vm.disconnectSelectedDebrid() }
                                .accessibilityIdentifier("panda.provider.disconnect")
                        }.disabled(state.authLoading)
                    }
                    TVSettingsField("API key", text: Binding(get: { state.apiKeyInput }, set: { store.setApiKeyInput($0) }), secure: true)
                        .accessibilityIdentifier("panda.provider.key")
                    Button(state.authLoading ? "Checking connection…" : state.hasDebridCredential(providerId: provider.id) ? "Check connection" : "Connect & verify") {
                        store.setAuthMethod("apikey"); store.validateApiKey()
                    }.disabled(state.authLoading || state.apiKeyInput.isEmpty)
                        .accessibilityIdentifier("panda.provider.check")
                    if provider.authMethods.contains("oauth") {
                        Button("Sign in on your phone") { store.setAuthMethod("oauth"); store.startOAuth() }.disabled(state.authLoading)
                        if let code = state.deviceCode { TVQRCode(value: code.verificationUrl).frame(width: 240, height: 240); Text(code.userCode).font(AppleTypography.title.monospaced()) }
                    }
                    }
                }
                TVSettingsGroup("Torrent sources") {
                ForEach(state.sourceProviders, id: \.id) { source in
                    Toggle(source.name, isOn: Binding(get: { state.enabledSources.contains(source.id) }, set: { _ in store.toggleSource(source.id) }))
                }
                }
            }
            TVSettingsGroup("Usenet") {
            Toggle("Usenet sources", isOn: Binding(get: { state.enableUsenet }, set: { store.setEnableUsenet($0) }))
            }
            if state.enableUsenet {
                TVSettingsGroup("Usenet indexers") {
                ForEach(Array(state.nzbIndexers.enumerated()), id: \.offset) { index, row in
                    VStack(alignment: .leading, spacing: 18) {
                        TVSettingsField("Indexer type · newznab, nzbgeek, nzbplanet", text: Binding(get: { store.state.nzbIndexers[index].type }, set: { store.setIndexerType(index, $0) }))
                        TVSettingsField("Indexer URL", text: Binding(get: { store.state.nzbIndexers[index].url }, set: { store.setIndexerUrl(index, $0) }))
                        TVSettingsField("Indexer API key", text: Binding(get: { store.state.nzbIndexers[index].apiKey }, set: { store.setIndexerApiKey(index, $0) }), secure: true)
                        Button("Remove indexer") { store.removeIndexer(index) }
                    }.padding(24).background(AppleAccessTheme.surface, in: RoundedRectangle(cornerRadius: 16))
                }
                Button("Add indexer") { store.addIndexer() }
                }
                TVSettingsGroup("Playback service") {
                TVValuePicker(title: "Playback service", identifier: "panda.playbackService", selection: Binding(get: { state.downloadClient }, set: { store.setDownloadClient($0) }), options: state.schema.downloadClients.map { ($0, $0.capitalized) })
                TVSettingsField("Playback service API key", text: Binding(get: { state.downloadClientApiKey }, set: { store.setDownloadClientApiKey($0) }), secure: true)
                TVSettingsField("Playback service URL", text: Binding(get: { state.downloadClientUrl }, set: { store.setDownloadClientUrl($0) }))
                Text("You can also connect a NzbDAV server in Settings → NzbDAV.").foregroundStyle(.secondary)
                }
                TVSettingsGroup("News server · optional") {
                TVSettingsField("Provider · easynews, custom, none", text: Binding(get: { state.usenetProvider }, set: { store.setUsenetProvider($0) }))
                TVSettingsField("Server host", text: Binding(get: { state.usenetHost }, set: { store.setUsenetHost($0) }))
                TVSettingsField("Username", text: Binding(get: { state.usenetUsername }, set: { store.setUsenetUsername($0) }))
                TVSettingsField("Password", text: Binding(get: { state.usenetPassword }, set: { store.setUsenetPassword($0) }), secure: true)
                Toggle("Secure connection", isOn: Binding(get: { state.usenetSSL }, set: { store.setUsenetSSL($0) }))
                }
            }
            TVSettingsGroup("Quality & installation") {
            TVValuePicker(title: "Maximum quality", identifier: "panda.quality", selection: Binding(get: { state.maxQuality }, set: { store.setMaxQuality($0) }), options: state.schema.qualityOptions.map { ($0, $0.uppercased()) })
            if let error = state.error ?? state.saveError { AppleUIText(error).foregroundStyle(.red) }
            Button(state.isSaving ? "Saving…" : "Save & install sources") { store.saveConfigAndInstall() }
                .disabled(state.isSaving || state.selectedProvider == nil || (state.setupMode == .debrid && !state.authConnected))
            if state.addonInstalled { Label("Sources installed", systemImage: "checkmark.circle") }
            }
            if let token = state.pendingManagementTokenDisplay {
                Text("Keep this recovery key in a safe place. It is shown once.").foregroundStyle(.secondary)
                Text(token).font(AppleTypography.body.monospaced())
                Button("I saved the recovery key") { store.acknowledgeManagementTokenDisplay() }
            }
            if state.isEditMode && !state.hasManagementToken {
                SecureField("Recovery key", text: $recoveryKey).appleTVTextEntry("Recovery key", text: $recoveryKey, secure: true)
                Button("Restore source management") { store.recoverManagementToken(recoveryKey); recoveryKey = "" }.disabled(recoveryKey.isEmpty)
            }
            if state.isEditMode { Button("Remove source configuration", role: .destructive) { remove = true } }
        }.appleConfirmationDialog("Remove your Panda source configuration?", isPresented: $remove) {
            Button("Remove", role: .destructive) { store.deleteConfig() }; Button("Cancel", role: .cancel) {}
        }
    }
}

struct TVNzbdavSettings: View {
    @StateObject private var store = NzbdavSetupViewModelWrapper()
    @State private var remove = false
    private var state: NzbdavSetupUiState { store.state }
    private var busy: Bool { state.isTesting || state.isSaving || state.isRemoving }
    var body: some View {
        VStack(alignment: .leading, spacing: 28) {
            Text("Stream your Usenet releases through your NzbDAV server.").foregroundStyle(.secondary)
            TVSettingsGroup("Server connection") {
            TVSettingsField("Server URL", text: Binding(get: { state.baseUrl }, set: { store.updateBaseUrl($0) }))
            TVSettingsField("API key", text: Binding(get: { state.apiKey }, set: { store.updateApiKey($0) }), secure: true)
            Toggle(state.status is NzbdavStatusConnected ? "Enable NzbDAV" : "Enable after setup", isOn: Binding(get: { state.enabled }, set: { store.setEnabled($0) }))
            HStack(spacing: 24) {
                Button(state.isTesting ? "Testing…" : "Test connection") { store.test() }
                Button(state.isSaving ? "Saving…" : "Save") { store.save() }
            }.disabled(busy || state.baseUrl.isEmpty || state.apiKey.isEmpty)
            if state.status is NzbdavStatusLoading { ProgressView("Checking connection…") }
            else if let connected = state.status as? NzbdavStatusConnected { AppleUILabel(connected.degraded ? "Connected · needs attention" : "Connected", systemImage: connected.degraded ? "exclamationmark.circle" : "checkmark.circle") }
            else if state.status is NzbdavStatusConnectionFailed { Label("Could not reach NzbDAV. Check the server address and credentials.", systemImage: "exclamationmark.circle") }
            else { Text("Not configured").foregroundStyle(.secondary) }
            if let result = state.lastTestResult {
                if result is NzbdavTestResultSaved { Text("Connection saved").foregroundStyle(.secondary) }
                else if result is NzbdavTestResultOk { Text("Connection verified").foregroundStyle(.secondary) }
                else if result is NzbdavTestResultRemoved { Text("Connection removed").foregroundStyle(.secondary) }
                else if result is NzbdavTestResultMissingFields { Text("Enter the server address and API key.").foregroundStyle(.secondary) }
                else { Text("The connection needs attention. Check your settings and try again.").foregroundStyle(.secondary) }
            }
            if state.status is NzbdavStatusConnected { Button("Remove connection", role: .destructive) { remove = true }.disabled(busy) }
            }
        }.appleConfirmationDialog("Remove NzbDAV connection?", isPresented: $remove) {
            Button("Remove", role: .destructive) { store.remove() }; Button("Cancel", role: .cancel) {}
        }
    }
}
