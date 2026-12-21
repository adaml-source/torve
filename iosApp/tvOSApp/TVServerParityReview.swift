#if DEBUG && os(tvOS)
import SwiftUI
import shared

/// The production browser, real adapters and account guards, against an isolated local fixture.
struct TVServerParityReview: View {
    let service: TVLibraryService
    @State private var ready = false
    @State private var failure: String?
    var body: some View {
        NavigationStack {
            Group {
                if ready { TVServerLibrary(service: service) }
                else if let failure { Text(failure).accessibilityIdentifier("server.review.error") }
                else { ProgressView("Preparing isolated TV check") }
            }
        }.task {
            guard !ready else { return }
            guard TVConnectedFixture.enabled, TVCatchupBackendIsolation.isConfigured(URLSessionConfiguration.default) else {
                failure = "The server review requires isolated fixture networking."; return
            }
            do {
                let auth = AppleViewModels.shared.auth()
                if (try await auth.getCurrentUser()) == nil {
                    let result = try await auth.signInViaPairing(accessToken: "native-tvos-test-only-access",
                        refreshToken: "native-tvos-test-only-refresh", expiresInSeconds: 3600,
                        userId: "native-tvos-catchup-review", email: "tvos-check@example.invalid",
                        displayName: "TV fixture", isVerified: true, deviceId: nil)
                    guard result.success else { failure = "Could not prepare the isolated TV account."; return }
                }
                guard (try await auth.getAuthenticatedUser())?.id == "native-tvos-catchup-review" else {
                    failure = "The server review requires its isolated simulator account."; return
                }
                let family = AppleFamilyStore.shared
                family.vm.refresh()
                for _ in 0..<100 {
                    if family.state.access.loaded && !family.state.access.needsUnlock { break }
                    try await Task.sleep(for: .milliseconds(100))
                }
                let p = ApplePreferencesStore.shared.vm
                p.refreshSettings(); try await p.awaitPlaybackSettings()
                p.setAppLanguage(language: ProcessInfo.processInfo.arguments.contains("--torve-tv-server-german") ? .german : .english)
                p.setMdblistApiKey(key: "audit-mdblist-key")
                let addons = AppleViewModels.shared.resolve(name: "AddonViewModel") as! AddonViewModel
                let manifest = "https://metadata.fixture.invalid/manifest.json"
                addons.setInstallUrl(url: manifest); addons.installAddon()
                for _ in 0..<100 {
                    if let state = addons.state.value as? AddonUiState, state.addons.contains(where: { $0.manifestUrl == manifest && $0.isEnabled }) { break }
                    try await Task.sleep(for: .milliseconds(100))
                }
                switch service {
                case .plex: p.savePlexServer(serverUrl: "https://plex.fixture.invalid", name: "Home Plex", accessToken: "audit-plex-key")
                case .jellyfin:
                    p.setJellyfinServerUrl(url: "https://jellyfin.fixture.invalid"); p.setJellyfinApiKey(key: "audit-jellyfin-key")
                    p.selectJellyfinProfile(userId: "audit-user"); p.saveAndTestJellyfinConnection(storageMode: .deviceOnly)
                case .emby: p.connectEmby(serverUrl: "https://emby.fixture.invalid", username: "audit", password: "audit-only-password", name: "Home Emby")
                }
                for _ in 0..<150 {
                    if ApplePreferencesStore.shared.state.serverLibraries.contains(where: { $0.provider == service.rawValue.lowercased() }) { ready = true; return }
                    try await Task.sleep(for: .milliseconds(100))
                }
                failure = "The isolated server could not be configured."
            } catch { failure = "Could not prepare the isolated server review." }
        }
    }
}
#endif
