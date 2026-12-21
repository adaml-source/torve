#if DEBUG && os(iOS)
import SwiftUI
import shared

/// Production Plex screens against the bounded loopback fixture, inside the isolated review account.
struct ApplePlexDetailReview: View {
    @ObservedObject private var preferences = ApplePreferencesStore.shared
    @State private var ready = false
    @State private var failure: String?
    private let base = "http://127.0.0.1:18407"
    var body: some View {
        Group {
            if ready { NavigationStack {
                if ProcessInfo.processInfo.arguments.contains("--torve-server-libraries-review") || ProcessInfo.processInfo.arguments.contains("--torve-library-navigation-review") { LibraryScreen(initialSection: .plex) }
                else { PlexLibraryScreen() }
            }.iosRetainedPlayback() }
            else if let failure { Text(failure).accessibilityIdentifier("plexReview.failure") }
            else { ProgressView("Preparing Plex detail check") }
        }.preferredColorScheme(.dark).task {
            do {
                let features = AppleViewModels.shared.nativeFeatures()
                guard (try await AppleViewModels.shared.auth().getAuthenticatedUser())?.id == "native-local-library-review" else {
                    failure = "Plex checks require the isolated review account."; return
                }
                preferences.vm.setAppLanguage(language: .english)
                _ = try? await features.foreground()
                for _ in 0..<120 {
                    if preferences.state.personalDataUserId != nil, features.canOpenExternalLibrary() { break }
                    try await Task.sleep(for: .milliseconds(100))
                }
                let addons = AppleViewModels.shared.resolve(name: "AddonViewModel") as! AddonViewModel
                let manifest = base + "/metadata/manifest.json"
                addons.setInstallUrl(url: manifest); addons.installAddon()
                preferences.vm.savePlexServer(serverUrl: base, name: "Plex detail check", accessToken: "plex-review-only")
                if ProcessInfo.processInfo.arguments.contains("--torve-server-libraries-review") {
                    preferences.vm.saveJellyfinServer(serverUrl: base + "/jellyfin-one", name: "Jellyfin One", apiKey: "server-review-only")
                    let emby = AppleViewModels.shared.resolve(name: "EmbyLibrary") as! EmbyLibrary
                    do { _ = try await emby.connect(serverUrl: base + "/emby", username: "fixture", password: "fixture", name: "Emby One") }
                    catch { failure = "Emby fixture: \(String(describing: error))"; return }
                    preferences.vm.refreshSettings()
                    for _ in 0..<120 {
                        if preferences.state.jellyfinServers.count >= 1 && !preferences.state.jellyfinBusy { break }
                        try await Task.sleep(for: .milliseconds(100))
                    }
                    preferences.vm.saveJellyfinServer(serverUrl: base + "/jellyfin-two", name: "Jellyfin Two", apiKey: "server-review-only")
                }
                _ = try? await features.foreground()
                for _ in 0..<120 {
                    let installed = (addons.state.value as? AddonUiState)?.addons.contains { $0.manifestUrl == manifest } == true
                    if preferences.state.plexServers.contains(where: { $0.url == base }), installed, features.canOpenExternalLibrary(), (!ProcessInfo.processInfo.arguments.contains("--torve-server-libraries-review") || (preferences.state.jellyfinServers.count >= 2 && !preferences.state.embyServers.isEmpty)) {
                        ready = true; return
                    }
                    try await Task.sleep(for: .milliseconds(100))
                }
                failure = "Server check readiness: settings=\(preferences.state.personalDataUserId != nil), access=\(features.canOpenExternalLibrary()), Plex=\(preferences.state.plexServers.count), Jellyfin=\(preferences.state.jellyfinServers.count), JF error=\(preferences.state.jellyfinServerError ?? "none"), Emby=\(preferences.state.embyServers.count), Emby busy=\(preferences.state.embyBusy), Emby status=\(preferences.state.embyStatusMessage ?? "none"), addon=\((addons.state.value as? AddonUiState)?.installError ?? "none")"
            } catch { failure = "The Plex detail check could not be prepared." }
        }
    }
}
#endif
