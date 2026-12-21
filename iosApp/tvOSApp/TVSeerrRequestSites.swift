import SwiftUI
import shared

struct TVSeerrRequestSites: View {
    @ObservedObject private var preferences = ApplePreferencesStore.shared
    @ObservedObject private var family = AppleFamilyStore.shared
    @State private var address = ""
    @State private var name = ""
    @State private var editing: URL?
    @State private var signIn: SeerrSiteSelection?
    @State private var signedIn: Set<URL> = []
    private var sites: [URL] { preferences.state.seerrRequestSiteUrls.compactMap(SeerrRequestSite.base) }
    private var names: [String: String] { preferences.state.seerrRequestSiteNames }
    private var features: AppleNativeFeatures { AppleViewModels.shared.nativeFeatures() }

    var body: some View {
        let draft = editing ?? SeerrRequestSite.base(address).flatMap { sites.contains($0) ? nil : $0 }
        let access = family.state.access
        if preferences.state.personalDataUserId != nil && access.loaded && !access.needsUnlock && !access.isKids {
            TVSettingsGroup("Seerr request sites") {
                if editing == nil { TVSettingsField("Seerr HTTPS URL", text: $address) }
                TVSettingsField("Server name (optional)", text: $name)
                Button(editing == nil ? "Add request site" : "Save name") {
                    guard let draft else { return }
                    preferences.vm.saveSeerrRequestSite(url: draft.absoluteString, name: name)
                    address = ""; name = ""; editing = nil
                }.disabled(draft == nil)
                if editing != nil {
                    Button("Cancel rename") { editing = nil; name = "" }
                }
                ForEach(sites, id: \.self) { site in
                    Text(SeerrRequestSite.label(site, names: preferences.state.seerrRequestDestinationNames, includeAddress: true)).font(AppleTypography.headline)
                    HStack {
                        if signedIn.contains(site) {
                            Button("Sign out") { Task { await disconnect(site, remove: false) } }
                        } else {
                            Button("Sign in") { signIn = SeerrSiteSelection(url: site) }
                        }
                        AppleSeerrServerLinkMenu(site: site, settings: preferences.state) { link in
                            preferences.vm.setSeerrRequestSiteLink(url: site.absoluteString, link: link)
                        }
                        Button("Rename") { editing = site; name = names[site.absoluteString] ?? "" }
                        Button("Remove", role: .destructive) { Task { await disconnect(site, remove: true) } }
                    }
                }
            }
            .task(id: sites) { await refreshSignIns() }
            .sheet(item: $signIn, onDismiss: { Task { await refreshSignIns() } }) { selection in
                SeerrGuestSignInSheet(site: selection.url)
            }
        }
    }

    private func refreshSignIns() async {
        let owner = features.owner()
        var connected: Set<URL> = []
        for site in sites {
            if let active = try? await features.seerrGuestSignedIn(site: site.absoluteString), active.boolValue { connected.insert(site) }
        }
        if !Task.isCancelled, owner == features.owner() { signedIn = connected }
    }

    private func disconnect(_ site: URL, remove: Bool) async {
        let owner = features.owner()
        guard (try? await features.seerrGuestSignOut(site: site.absoluteString)) != nil, owner == features.owner() else { return }
        signedIn.remove(site)
        if remove { preferences.vm.updateSeerrRequestSite(url: site.absoluteString, add: false) }
    }
}

struct TVSeerrTitleSelection: Identifiable {
    let item: MediaItem
    let season: Int32
    var id: String { item.id }
}

struct TVSeerrDestinationSheet: View {
    let item: MediaItem
    let season: Int32
    let onSetup: () -> Void
    @ObservedObject private var preferences = ApplePreferencesStore.shared
    @Environment(\.dismiss) private var dismiss
    @State private var selected: URL?
    @State private var busy = false
    @State private var message: String?
    @State private var requiresSignIn = false
    @State private var sent = false
    private var sites: [URL] { preferences.state.seerrRequestSiteUrls.compactMap(SeerrRequestSite.base) }

    var body: some View {
        NavigationStack {
            AppleSettingsForm {
                Group { if item.type == .series { AppleUIFormatText("%@ · Season %lld", item.title, Int64(season)) } else { Text(item.title) } }
                if !sent {
                    ForEach(sites, id: \.self) { site in
                        Button {
                            selected = site; requiresSignIn = false; message = nil
                        } label: {
                            Label(SeerrRequestSite.label(site, names: preferences.state.seerrRequestDestinationNames, includeAddress: true),
                                  systemImage: site == selected ? "checkmark.circle.fill" : "circle")
                        }.disabled(busy)
                    }
                    if requiresSignIn {
                        Button("Open Seerr setup") { dismiss(); onSetup() }
                    } else {
                        Button("Send request") { if let selected { Task { await submit(selected) } } }
                            .disabled(busy || selected.map { !sites.contains($0) } != false)
                    }
                }
                if busy { ProgressView("Sending request…") }
                if let message { Text(message).foregroundStyle(.secondary) }
                Button("Close", role: .cancel) { dismiss() }.disabled(busy)
            }.applePageTitle("Request from Seerr")
        }
    }

    private func submit(_ site: URL) async {
        guard !busy, sites.contains(site) else { return }
        let features = AppleViewModels.shared.nativeFeatures(), owner = features.owner()
        busy = true
        defer { busy = false }
        do {
            let signedIn = try await features.seerrGuestSignedIn(site: site.absoluteString)
            guard owner == features.owner() else { return }
            guard signedIn.boolValue else { requiresSignIn = true; message = "Sign in to this Seerr site first."; return }
            let receipt = try await features.submitSeerrGuestRequest(site: site.absoluteString, item: item, season: season)
            guard owner == features.owner() else { return }
            sent = true
            let label = SeerrRequestSite.label(site, names: preferences.state.seerrRequestDestinationNames)
            message = receipt.state == .available ? "Already available on this server." : "Request sent to \(label)."
        } catch {
            if owner == features.owner() { message = seerrGuestError(error, fallback: "Couldn’t send the Seerr request.") }
        }
    }
}
