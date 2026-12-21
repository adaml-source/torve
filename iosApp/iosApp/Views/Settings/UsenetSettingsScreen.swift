import SwiftUI
import shared

struct UsenetSettingsScreen: View {
    @StateObject private var wrapper = PandaSetupViewModelWrapper()
    @State private var opened = false

    var body: some View {
        Form {
            Section("Playback") {
                NavigationLink("NzbDAV") {
                    Form { NzbdavSetupCard() }
                        .scrollContentBackground(.hidden).applePersonalBackground()
                        .localizedNavigationTitle("NzbDAV")
                }.accessibilityIdentifier("usenet.nzbdav")
            }
            if wrapper.state.isLoadingConfig { ProgressView() }
            if wrapper.state.configLoadFailed {
                Section {
                    Text("Could not load saved Usenet settings. Your saved setup has not been changed.")
                    Button("Retry loading settings") { wrapper.viewModel.openUsenetSetup() }
                        .disabled(wrapper.state.isLoadingConfig)
                }
            }
            Section("Usenet") {
                Toggle("Enable Usenet", isOn: Binding(get: { wrapper.state.enableUsenet }, set: wrapper.setEnableUsenet))
                Picker("Provider", selection: Binding(get: { wrapper.state.usenetProvider }, set: wrapper.setUsenetProvider)) {
                    Text("None").tag("none")
                    Text("Easynews").tag("easynews")
                    Text("News server").tag("generic")
                }
                Text("Enable Usenet and save an indexer API key to find sources. A news server can play unpacked video with Download client set to None.")
                    .font(.footnote).foregroundStyle(.secondary)
                if wrapper.state.usenetProvider == "generic" {
                    Text("Use the NNTP host and login from your provider. Keep SSL on for an encrypted connection.")
                        .font(.footnote).foregroundStyle(.secondary)
                    TextField("Host", text: Binding(get: { wrapper.state.usenetHost }, set: wrapper.setUsenetHost))
                        .textInputAutocapitalization(.never).autocorrectionDisabled()
                    TextField("Port", value: Binding(get: { Int(wrapper.state.usenetPort) }, set: { wrapper.setUsenetPort(Int32($0)) }), formatter: NumberFormatter())
                    Toggle("SSL", isOn: Binding(get: { wrapper.state.usenetSSL }, set: wrapper.setUsenetSSL))
                }
                TextField("Username", text: Binding(get: { wrapper.state.usenetUsername }, set: wrapper.setUsenetUsername))
                    .textInputAutocapitalization(.never).autocorrectionDisabled()
                SecureField("Password", text: Binding(get: { wrapper.state.usenetPassword }, set: wrapper.setUsenetPassword))
            }
            ForEach(Array(wrapper.state.nzbIndexers.enumerated()), id: \.offset) { item in
                let index = item.offset
                let row = item.element
                Section("NZB indexer") {
                    Picker("Indexer", selection: Binding(get: { wrapper.indexer(at: index)?.type ?? "none" }, set: { wrapper.setIndexerType(index, $0) })) {
                        ForEach(wrapper.state.schema.nzbIndexers, id: \.self) { id in Text(indexerName(id)).tag(id) }
                    }.accessibilityIdentifier("usenet.indexer.\(index).type")
                    if row.type == "custom" {
                        TextField("URL", text: Binding(get: { wrapper.indexer(at: index)?.url ?? "" }, set: { wrapper.setIndexerUrl(index, $0) }))
                            .textInputAutocapitalization(.never).autocorrectionDisabled()
                    }
                    if row.type != "none" {
                        SecureField("Indexer API key", text: Binding(get: { wrapper.indexer(at: index)?.apiKey ?? "" }, set: { wrapper.setIndexerApiKey(index, $0) }))
                            .textInputAutocapitalization(.never).autocorrectionDisabled()
                            .accessibilityIdentifier("usenet.indexer.\(index).key")
                        if row.apiKey.isEmpty && wrapper.state.serverHasSecrets.contains("indexer_api_key_\(index)") {
                            Text("API key saved on your account").font(.caption).foregroundStyle(.secondary)
                        }
                    }
                    if wrapper.state.nzbIndexers.count > 1 {
                        Button("Remove indexer", role: .destructive) { wrapper.removeIndexer(index) }
                    }
                }
            }
            Section {
                Button("Add indexer") { wrapper.addIndexer() }
            }
            Section("Download client") {
                Picker("Download client", selection: Binding(get: { wrapper.state.downloadClient }, set: wrapper.setDownloadClient)) {
                    ForEach(wrapper.state.schema.downloadClients, id: \.self) { id in Text(clientName(id)).tag(id) }
                }
                if wrapper.state.downloadClient != "none" {
                    if ["sabnzbd", "nzbget"].contains(wrapper.state.downloadClient) {
                        TextField("Client URL", text: Binding(get: { wrapper.state.downloadClientUrl }, set: wrapper.setDownloadClientUrl))
                            .textInputAutocapitalization(.never).autocorrectionDisabled()
                    }
                    if wrapper.state.downloadClient == "nzbget" {
                        TextField("Client username", text: Binding(get: { wrapper.state.downloadClientUsername }, set: wrapper.setDownloadClientUsername))
                            .textInputAutocapitalization(.never).autocorrectionDisabled()
                        SecureField("Client password", text: Binding(get: { wrapper.state.downloadClientPassword }, set: wrapper.setDownloadClientPassword))
                    } else {
                        SecureField("Client API key", text: Binding(get: { wrapper.state.downloadClientApiKey }, set: wrapper.setDownloadClientApiKey))
                            .textInputAutocapitalization(.never).autocorrectionDisabled()
                    }
                }
            }
            Section {
                Button("Save") { wrapper.saveConfigAndInstall() }
                    .disabled(wrapper.state.isSaving || wrapper.state.isLoadingConfig || wrapper.state.configLoadFailed || wrapper.state.currentStep != .usenet)
                    .accessibilityIdentifier("usenet.save")
                if wrapper.state.isSaving { ProgressView() }
                if wrapper.state.addonInstalled { Text("Usenet settings saved") }
                if wrapper.state.saveError != nil || wrapper.state.error != nil {
                    Text("Could not save Usenet settings. Check your connection and credentials.")
                }
            }
        }
        .scrollContentBackground(.hidden).applePersonalBackground()
        .localizedNavigationTitle("Usenet & NZB indexers")
        .onAppear {
            if !opened { opened = true; wrapper.viewModel.openUsenetSetup() }
        }
    }
    private func indexerName(_ id: String) -> String {
        switch id {
        case "scenenzbs": return "Treasure Maps (SceneNZBs)"
        case "nzbgeek": return "NZBgeek"
        case "dognzb": return "DogNZB"
        case "nzbplanet": return "NZBPlanet"
        case "none": return String(localized: "None")
        case "custom": return String(localized: "Custom URL")
        default: return id
        }
    }
    private func clientName(_ id: String) -> String {
        switch id {
        case "none": return String(localized: "None")
        case "sabnzbd": return "SABnzbd"
        case "nzbget": return "NZBGet"
        case "alldebrid": return "AllDebrid"
        default: return id
        }
    }
}
