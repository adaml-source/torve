import SwiftUI
import shared

struct SeerrRequestSiteSection: View {
    @ObservedObject var wrapper: SettingsViewModelWrapper
    @ObservedObject private var family = AppleFamilyStore.shared
    @State private var input = ""
    @State private var name = ""
    @State private var renameTarget: URL?
    @State private var renameDraft = ""
    @State private var activeSignIn: SeerrSiteSelection?
    @State private var signedIn: Set<URL> = []
    private var features: AppleNativeFeatures { AppleViewModels.shared.nativeFeatures() }
    private var sites: [URL] { wrapper.state.seerrRequestSiteUrls.compactMap { SeerrRequestSite.base($0) } }
    private var names: [String: String] { wrapper.state.seerrRequestSiteNames }
    private var draft: URL? { SeerrRequestSite.base(input).flatMap { sites.contains($0) ? nil : $0 } }

    var body: some View {
        Section {
            TextField("Seerr HTTPS URL", text: $input)
                .textInputAutocapitalization(.never).autocorrectionDisabled().keyboardType(.URL)
                .accessibilityIdentifier("seerr.requestSite.url")
            TextField("Server name (optional)", text: $name)
            Button("Add request site") {
                guard let draft else { return }
                wrapper.viewModel.saveSeerrRequestSite(url: draft.absoluteString, name: name)
                input = ""; name = ""
            }.disabled(draft == nil)
            ForEach(sites, id: \.self) { site in
                VStack(alignment: .leading, spacing: 6) {
                    Text(SeerrRequestSite.label(site, names: wrapper.state.seerrRequestDestinationNames)).font(.headline)
                    if wrapper.state.seerrRequestDestinationNames[site.absoluteString] != nil {
                        Text(SeerrRequestSite.label(site)).font(.subheadline).foregroundStyle(.secondary)
                    }
                    if signedIn.contains(site) {
                        Label("Signed in", systemImage: "checkmark.circle.fill").font(.subheadline).foregroundStyle(SVColor.emerald)
                        Button("Sign out") { Task { await signOut(site) } }.buttonStyle(.borderless)
                    } else {
                        Button("Sign in") { activeSignIn = SeerrSiteSelection(url: site) }.buttonStyle(.borderless)
                    }
                    AppleSeerrServerLinkMenu(site: site, settings: wrapper.state) { link in
                        wrapper.viewModel.setSeerrRequestSiteLink(url: site.absoluteString, link: link)
                    }.buttonStyle(.borderless)
                    Button("Rename") {
                        renameDraft = names[site.absoluteString] ?? ""
                        renameTarget = site
                    }.buttonStyle(.borderless)
                }.swipeActions {
                    Button("Remove", role: .destructive) {
                        Task {
                            await signOut(site)
                            wrapper.viewModel.updateSeerrRequestSite(url: site.absoluteString, add: false)
                        }
                    }
                }
            }
        } header: {
            Text("Seerr request sites")
        } footer: {
            Text("Request sites and linked server names sync with this Torve profile. Sign in to each site on this device.")
        }
        .disabled(wrapper.state.personalDataUserId == nil || !family.state.access.loaded || family.state.access.needsUnlock || family.state.access.isKids)
        .task(id: "\(features.owner())|\(sites.map(\.absoluteString).joined(separator: ","))") { await refreshSignIns() }
        .onChange(of: wrapper.state.personalDataUserId) { _, _ in
            input = ""; name = ""; activeSignIn = nil; renameTarget = nil; signedIn = []
        }
        .alert("Name this request site", isPresented: Binding(
            get: { renameTarget != nil }, set: { if !$0 { renameTarget = nil } }
        ), presenting: renameTarget) { site in
            TextField("Server name", text: $renameDraft)
            Button("Save") { wrapper.viewModel.saveSeerrRequestSite(url: site.absoluteString, name: renameDraft) }
            Button("Cancel", role: .cancel) { }
        }
        .sheet(item: $activeSignIn, onDismiss: { Task { await refreshSignIns() } }) { selection in
            SeerrGuestSignInSheet(site: selection.url)
        }
    }

    private func signOut(_ site: URL) async {
        do {
            try await features.seerrGuestSignOut(site: site.absoluteString)
            signedIn.remove(site)
        } catch { return }
    }

    private func refreshSignIns() async {
        let owner = features.owner()
        var connected = Set<URL>()
        for site in sites {
            if (try? await features.seerrGuestSignedIn(site: site.absoluteString)) == true { connected.insert(site) }
        }
        if !Task.isCancelled && owner == features.owner() { signedIn = connected }
    }
}

struct SeerrConnectionSection: View {
    @ObservedObject var wrapper: SettingsViewModelWrapper
    @State private var seerrUrl = ""
    @State private var seerrApiKey = ""
    @State private var syncSeerrWithAccount = false
    @State private var storageReady = false

    var body: some View {
        Section {
            TextField("Server URL", text: $seerrUrl)
                .textInputAutocapitalization(.never)
                .autocorrectionDisabled()
                .keyboardType(.URL)
                .accessibilityIdentifier("seerr.server")
            SecureField("API Key", text: $seerrApiKey)
                .textInputAutocapitalization(.never)
                .autocorrectionDisabled()
                .accessibilityIdentifier("seerr.key")
            if wrapper.state.personalDataUserId != nil {
                Toggle("Torve account sync", isOn: $syncSeerrWithAccount)
                Text(LocalizedStringKey(syncSeerrWithAccount
                     ? "Securely saves this integration to your Torve account and restores it on other devices."
                     : "Keeps this integration only on this device. It will not be restored on other devices."))
                    .font(.caption).foregroundStyle(.secondary)
            }
            Button("Save and test") {
                wrapper.viewModel.setSeerrServerUrl(url: seerrUrl)
                wrapper.viewModel.updateSeerrApiKeyInput(apiKey: seerrApiKey)
                wrapper.viewModel.saveAndTestSeerrConnection(storageMode: syncSeerrWithAccount ? .account : .deviceOnly)
            }
            .disabled(seerrUrl.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty ||
                      seerrApiKey.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty || wrapper.state.seerrLoading || !storageReady)
            .accessibilityIdentifier("seerr.connect")
            if wrapper.state.seerrLoading { ProgressView("Connecting...") }
            if let status = wrapper.state.seerrStatusMessage {
                AppleUIText(status).font(.caption).foregroundStyle(.secondary)
                    .accessibilityIdentifier("seerr.status")
            }
            if wrapper.state.seerrConnected {
                Label("Connected", systemImage: "checkmark.circle.fill").foregroundStyle(SVColor.emerald)
                Button("Disconnect Seerr", role: .destructive) {
                    wrapper.viewModel.disconnectSeerr()
                    seerrUrl = ""; seerrApiKey = ""
                }.disabled(wrapper.state.seerrLoading).accessibilityIdentifier("seerr.disconnect")
            }
        } header: {
            Text("Seerr API connection")
        } footer: {
            Text("For administrators using Seerr’s instance API key.")
        }
        .onAppear {
            seerrUrl = wrapper.state.seerrServerUrl
            seerrApiKey = wrapper.state.seerrApiKey
        }
        .onChange(of: wrapper.state.seerrServerUrl) { old, value in if seerrUrl == old { seerrUrl = value } }
        .onChange(of: wrapper.state.seerrApiKey) { old, value in if seerrApiKey == old { seerrApiKey = value } }
        .onChange(of: wrapper.state.personalDataUserId) { _, _ in
            seerrUrl = wrapper.state.seerrServerUrl
            seerrApiKey = wrapper.state.seerrApiKey
            syncSeerrWithAccount = false
            storageReady = false
        }
        .task(id: wrapper.state.personalDataUserId) {
            storageReady = false
            let owner = wrapper.state.personalDataUserId
            let mode = try? await AppleViewModels.shared.seerrStorageMode()
            guard !Task.isCancelled, owner == wrapper.state.personalDataUserId else { return }
            syncSeerrWithAccount = mode == .account
            storageReady = true
        }
    }

}
