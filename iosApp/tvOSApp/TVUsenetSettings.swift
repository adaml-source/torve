import SwiftUI
import shared

/// The TV edits the same account-backed configuration as the iPhone Usenet page.
/// Loading failures never turn an empty form into a replacement cloud setup.
struct TVUsenetSettings: View {
    @StateObject private var wrapper = PandaSetupViewModelWrapper()
    @State private var opened = false
    @State private var showingNzbDAV = false
    @State private var portDraft = "563"
    @FocusState private var playbackFocused: Bool
    private var state: PandaSetupUiState { wrapper.state }
    private var unavailable: Bool { state.isLoadingConfig || state.configLoadFailed || state.isSaving }

    var body: some View {
        VStack(alignment: .leading, spacing: 24) {
            TVSettingsGroup("Playback") {
                Button { showingNzbDAV = true } label: {
                    HStack { Text("NzbDAV"); Spacer(); Image(systemName: "chevron.right") }
                }.focused($playbackFocused).accessibilityIdentifier("usenet.nzbdav")
            }
            if state.isLoadingConfig { ProgressView("Loading settings…").accessibilityIdentifier("usenet.loading") }
            if state.configLoadFailed {
                TVSettingsGroup("Usenet") {
                    Text("Could not load saved Usenet settings. Your saved setup has not been changed.")
                        .font(AppleTypography.caption).foregroundStyle(AppleAccessTheme.muted)
                    Button("Retry loading settings") { wrapper.viewModel.openUsenetSetup() }
                        .disabled(state.isLoadingConfig).accessibilityIdentifier("usenet.retry")
                }
            }
            providerSettings.disabled(unavailable)
            indexerSettings.disabled(unavailable)
            clientSettings.disabled(unavailable)
            TVSettingsGroup("Save") {
                Button(state.isSaving ? "Saving…" : "Save") { wrapper.saveConfigAndInstall() }
                    .disabled(unavailable || state.currentStep != .usenet || !validPort)
                    .accessibilityIdentifier("usenet.save")
                if state.addonInstalled { Label("Usenet settings saved", systemImage: "checkmark.circle") }
                if state.saveError != nil || state.error != nil {
                    Text("Could not save Usenet settings. Check your connection and credentials.")
                        .font(AppleTypography.caption).foregroundStyle(AppleAccessTheme.muted)
                        .accessibilityIdentifier("usenet.saveError")
                }
            }
        }
        .onAppear {
            if !opened { opened = true; wrapper.viewModel.openUsenetSetup() }
        }
        .onChange(of: state.usenetPort) { _, value in portDraft = String(value) }
        .fullScreenCover(isPresented: $showingNzbDAV, onDismiss: { playbackFocused = true }) {
            TVSettingsDetailPage(title: "NzbDAV", close: { showingNzbDAV = false }) { TVNzbdavSettings() }
        }
    }

    private var providerSettings: some View {
        TVSettingsGroup("Usenet") {
            Toggle("Enable Usenet", isOn: Binding(get: { state.enableUsenet }, set: wrapper.setEnableUsenet))
                .accessibilityIdentifier("usenet.enabled")
            TVChoicePicker(title: "Provider", identifier: "usenet.provider",
                selection: Binding(get: { state.usenetProvider }, set: wrapper.setUsenetProvider),
                options: [TVChoiceOption(id: "none", label: "None"), TVChoiceOption(id: "easynews", label: "Easynews"), TVChoiceOption(id: "generic", label: "News server")], settingsRow: true)
            Text("Enable Usenet and save an indexer API key to find sources. A news server can play unpacked video with Download client set to None.")
                .font(AppleTypography.caption)
            if state.usenetProvider == "generic" {
                Text("Use the NNTP host and login from your provider. Keep SSL on for an encrypted connection.")
                    .font(AppleTypography.caption)
                TVSettingsField("Host", text: Binding(get: { state.usenetHost }, set: wrapper.setUsenetHost))
                    .accessibilityIdentifier("usenet.host")
                TVSettingsField("Port", text: Binding(get: { portDraft }, set: { value in
                    portDraft = value
                    if let port = Int32(value), (1...65535).contains(port) { wrapper.setUsenetPort(port) }
                })).accessibilityIdentifier("usenet.port")
                if !validPort { Text("Enter a port from 1 to 65535").foregroundStyle(AppleAccessTheme.muted) }
                Toggle("SSL", isOn: Binding(get: { state.usenetSSL }, set: wrapper.setUsenetSSL))
                    .accessibilityIdentifier("usenet.ssl")
            }
            TVSettingsField("Username", text: Binding(get: { state.usenetUsername }, set: wrapper.setUsenetUsername))
                .accessibilityIdentifier("usenet.username")
            TVSettingsField("Password", text: Binding(get: { state.usenetPassword }, set: wrapper.setUsenetPassword), secure: true)
                .accessibilityIdentifier("usenet.password")
            savedSecret("usenet_password", empty: state.usenetPassword.isEmpty, label: "Password saved on your account")
        }
    }

    private var validPort: Bool {
        state.usenetProvider != "generic" || Int32(portDraft).map { (1...65535).contains($0) } == true
    }

    private var indexerSettings: some View {
        Group {
            ForEach(Array(state.nzbIndexers.enumerated()), id: \.offset) { index, row in
                TVSettingsGroup("NZB indexer") {
                    TVChoicePicker(title: "Indexer", identifier: "usenet.indexer.\(index).type",
                        selection: Binding(get: { wrapper.indexer(at: index)?.type ?? "none" },
                            set: { wrapper.setIndexerType(index, $0) }),
                        options: state.schema.nzbIndexers.map { TVChoiceOption(id: $0, label: indexerName($0)) }, settingsRow: true)
                    if row.type == "custom" {
                        TVSettingsField("URL", text: Binding(get: { wrapper.indexer(at: index)?.url ?? "" },
                            set: { wrapper.setIndexerUrl(index, $0) })).accessibilityIdentifier("usenet.indexer.\(index).url")
                    }
                    if row.type != "none" {
                        TVSettingsField("Indexer API key", text: Binding(get: { wrapper.indexer(at: index)?.apiKey ?? "" },
                            set: { wrapper.setIndexerApiKey(index, $0) }), secure: true)
                            .accessibilityIdentifier("usenet.indexer.\(index).key")
                        savedSecret("indexer_api_key_\(index)", empty: row.apiKey.isEmpty)
                    }
                    if state.nzbIndexers.count > 1 {
                        Button("Remove indexer", role: .destructive) { wrapper.removeIndexer(index) }
                            .accessibilityIdentifier("usenet.indexer.\(index).remove")
                    }
                }
            }
            Button("Add indexer") { wrapper.addIndexer() }.accessibilityIdentifier("usenet.indexer.add")
        }
    }

    private var clientSettings: some View {
        TVSettingsGroup("Download client") {
            TVChoicePicker(title: "Download client", identifier: "usenet.client",
                selection: Binding(get: { state.downloadClient }, set: wrapper.setDownloadClient),
                options: state.schema.downloadClients.map { TVChoiceOption(id: $0, label: clientName($0)) }, settingsRow: true)
            if state.downloadClient != "none" {
                if ["sabnzbd", "nzbget"].contains(state.downloadClient) {
                    TVSettingsField("Client URL", text: Binding(get: { state.downloadClientUrl }, set: wrapper.setDownloadClientUrl))
                        .accessibilityIdentifier("usenet.client.url")
                }
                if state.downloadClient == "nzbget" {
                    TVSettingsField("Client username", text: Binding(get: { state.downloadClientUsername }, set: wrapper.setDownloadClientUsername))
                        .accessibilityIdentifier("usenet.client.username")
                    TVSettingsField("Client password", text: Binding(get: { state.downloadClientPassword }, set: wrapper.setDownloadClientPassword), secure: true)
                        .accessibilityIdentifier("usenet.client.password")
                    savedSecret("download_client_password", empty: state.downloadClientPassword.isEmpty, label: "Password saved on your account")
                } else {
                    TVSettingsField("Client API key", text: Binding(get: { state.downloadClientApiKey }, set: wrapper.setDownloadClientApiKey), secure: true)
                        .accessibilityIdentifier("usenet.client.key")
                    savedSecret("download_client_api_key", empty: state.downloadClientApiKey.isEmpty)
                }
            }
        }
    }

    @ViewBuilder private func savedSecret(_ key: String, empty: Bool, label: String = "API key saved on your account") -> some View {
        if empty && state.serverHasSecrets.contains(key) {
            Text(LocalizedStringKey(label)).font(AppleTypography.caption).foregroundStyle(AppleAccessTheme.muted)
                .accessibilityIdentifier("usenet.savedSecret.\(key)")
        }
    }
    private func indexerName(_ id: String) -> String {
        switch id {
        case "scenenzbs": "Treasure Maps (SceneNZBs)"
        case "nzbgeek": "NZBgeek"
        case "dognzb": "DogNZB"
        case "nzbplanet": "NZBPlanet"
        case "none": "None"
        case "custom": "Custom URL"
        default: id
        }
    }
    private func clientName(_ id: String) -> String {
        switch id {
        case "none": "None"
        case "sabnzbd": "SABnzbd"
        case "nzbget": "NZBGet"
        case "alldebrid": "AllDebrid"
        default: id
        }
    }
}

/// Nested settings remain opaque and consume Back before the parent settings page.
struct TVSettingsDetailPage<Content: View>: View {
    let title: String
    let close: () -> Void
    @ViewBuilder let content: () -> Content
    var body: some View {
        VStack(alignment: .leading, spacing: 24) {
            HStack {
                Text(LocalizedStringKey(title)).font(AppleTypography.title2)
                Spacer()
                Button("Done", action: close).buttonStyle(TVSettingsButtonStyle(expanded: false))
            }
            ScrollView { VStack(alignment: .leading, spacing: 24) { content() }.padding(16) }
        }.padding(48).frame(maxWidth: .infinity, maxHeight: .infinity)
            .background(AppleAccessTheme.background)
            .buttonStyle(TVSettingsButtonStyle()).toggleStyle(TVSettingsToggleStyle())
            .onExitCommand(perform: close)
    }
}
