import SwiftUI
import shared

@MainActor final class AppleWebReplayStore: ObservableObject {
    let catalogue = AppleViewModels.shared.webReplays()
    @Published private(set) var state: WebReplayState?
    @Published private(set) var saving = false
    @Published var error: String?
    private var collector: Closeable?
    init() {
        accept(catalogue.state.value as? WebReplayState)
        collector = FlowCollectorHelper.shared.collect(flow: catalogue.state) { [weak self] value in
            Task { @MainActor in self?.accept(value as? WebReplayState) }
        }
    }
    deinit { collector?.close() }
    private func accept(_ value: WebReplayState?) {
        #if DEBUG && os(tvOS)
        if TVConnectedFixture.enabled { state = TVConnectedFixture.replayState; return }
        #elseif DEBUG && os(iOS)
        if ProcessInfo.processInfo.arguments.contains("--torve-replay-detail-review") {
            let names = ["Arsenal vs Liverpool", "Chelsea vs Aston Villa", "Newcastle United vs Everton"]
            let matches = names.enumerated().map { n, name in
                ReplayEvent(id: "sample-\(n)", websiteId: "review", title: name,
                            pageUrl: "https://example.invalid/game-\(n)", artwork: nil,
                            sport: "Football", competition: "Premier League", date: "2026-10-\(24 - n)")
            }
            state = WebReplayState(owner: AppleViewModels.shared.nativeFeatures().owner(), loaded: true,
                                   enabled: true, websites: [], events: matches, loading: false, hasMore: false, error: nil)
            return
        }
        #endif
        let owner = AppleViewModels.shared.nativeFeatures().owner()
        state = value?.owner == owner ? value : nil
    }
    func perform(_ operation: @escaping () async throws -> Void) {
        guard !saving else { return }
        saving = true; error = nil
        let owner = AppleViewModels.shared.nativeFeatures().owner()
        Task {
            defer { saving = false }
            do { try await operation() }
            catch { if owner == AppleViewModels.shared.nativeFeatures().owner() { self.error = webReplayMessage(error) } }
        }
    }
}

func webReplayMessage(_ error: Error) -> String {
    let message = ((error as NSError).userInfo["KotlinException"] as? KotlinThrowable)?.message ?? error.localizedDescription
    guard !message.contains("https://"), !message.contains("http://"), !message.contains("KotlinException") else {
        return "This website could not be read. Try another source or open the website in your browser."
    }
    return String(message.prefix(300))
}

struct AppleWebReplaySettings: View {
    @StateObject private var store = AppleWebReplayStore()
    @State private var address = ""
    @State private var websiteName = ""
    @State private var showBrowser = false
    @State private var profiles: [UserProfile] = []
    @State private var copyNotice: String?
    @Environment(\.openURL) private var openURL
    #if os(tvOS)
    var body: some View {
        VStack(alignment: .leading, spacing: 28) {
            TVSettingsGroup("Sports Replays on Home") { activation }
            TVSettingsGroup("Add a website") { inputs }
            TVSettingsGroup("Your websites") { websites }
            TVSettingsGroup("Copy websites to profile") { copying }
            notes
        }.task { await loadProfiles() }.onChange(of: store.state?.owner) { _, _ in address = ""; websiteName = ""; store.error = nil; copyNotice = nil; Task { await loadProfiles() } }
            .fullScreenCover(isPresented: $showBrowser) { AppleWebReplayBrowser(configure: { showBrowser = false }) }
    }
    #else
    var body: some View {
        AppleSettingsForm {
            Section { activation; NavigationLink("Browse replays", value: Route.webReplays) } footer: { notes }
            Section("Add a website") { inputs }
            Section("Your websites") { websites }
            Section("Copy websites to profile") { copying }
        }.localizedNavigationTitle("Sports Replays").task { await loadProfiles() }
            .onChange(of: store.state?.owner) { _, _ in address = ""; websiteName = ""; store.error = nil; copyNotice = nil; Task { await loadProfiles() } }
    }
    #endif
    @MainActor private func loadProfiles() async { profiles = (try? await store.catalogue.doCopyProfiles()) ?? [] }
    @ViewBuilder private var copying: some View {
        if profiles.isEmpty { Text("Sign in and add another profile to copy your replay websites.").foregroundStyle(.secondary) }
        ForEach(profiles, id: \.id) { profile in
            Button("Copy to \(profile.name)") {
                store.perform {
                    try await store.catalogue.doCopyToProfile(profileId: profile.id)
                    copyNotice = "Websites copied. They sync through your account."
                }
            }.disabled(store.saving || store.state?.websites.isEmpty != false)
        }
        if let copyNotice { Text(copyNotice).font(AppleTypography.callout).foregroundStyle(.secondary) }
        Text("Adds websites to the target profile. Its own viewing progress stays separate.").font(AppleTypography.caption).foregroundStyle(.secondary)
    }
    @ViewBuilder private var activation: some View {
        Toggle("Show Sports Replays on Home", isOn: Binding(get: { store.state?.enabled == true }, set: { enabled in
            store.perform { try await store.catalogue.configure(enabled: enabled) }
        })).disabled(store.saving || store.state == nil).accessibilityIdentifier("replays.enabled")
        #if os(tvOS)
        Button("Browse replays") { showBrowser = true }
        #endif
    }
    @ViewBuilder private var inputs: some View {
        TextField("https://example.com/replays", text: $address).appleTVTextEntry("https://example.com/replays", text: $address)
            #if os(iOS)
            .keyboardType(.URL).textInputAutocapitalization(.never).autocorrectionDisabled()
            #endif
            .accessibilityLabel("Replay website address").accessibilityIdentifier("replays.website.address")
        TextField("Website name (optional)", text: $websiteName).appleTVTextEntry("Website name (optional)", text: $websiteName).accessibilityIdentifier("replays.website.name")
        Button(store.saving ? "Saving…" : "Add website") {
            let url = address, name = websiteName
            store.perform {
                try await store.catalogue.addWebsite(url: url, name: name)
                address = ""; websiteName = ""
            }
        }.disabled(store.saving || address.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty || store.state == nil)
            .accessibilityIdentifier("replays.website.add")
        if let error = store.error { AppleUIText(error).foregroundStyle(.red).font(AppleTypography.callout) }
    }
    @ViewBuilder private var websites: some View {
        if let state = store.state, !state.websites.isEmpty {
            ForEach(state.websites, id: \.id) { website in
                VStack(alignment: .leading, spacing: 8) {
                    Toggle(website.name, isOn: Binding(get: { website.enabled }, set: { enabled in
                        store.perform { try await store.catalogue.setWebsiteEnabled(id: website.id, enabled: enabled) }
                    })).disabled(store.saving).accessibilityIdentifier("replays.website.\(website.id)")
                    Text(website.url).font(AppleTypography.caption).foregroundStyle(.secondary).lineLimit(2)
                    #if os(iOS)
                    Button("Open website") { if let url = URL(string: website.url) { openURL(url) } }
                    #endif
                    Button("Remove website", role: .destructive) {
                        store.perform { try await store.catalogue.removeWebsite(id: website.id) }
                    }.disabled(store.saving)
                }.padding(.vertical, 6)
            }
        } else { Text("Add a website containing replay listings or a replay event page.").foregroundStyle(.secondary) }
    }
    private var notes: some View {
        Text("Uses titles and artwork from the websites you add. Supported video hosts open in Torve; some hosts require a browser or sign-in. Browsing does not need TMDB. Website settings sync through your account for each profile. Replay artwork and playback progress stay on this device.")
            .font(AppleTypography.callout).foregroundStyle(.secondary).fixedSize(horizontal: false, vertical: true)
    }
}
