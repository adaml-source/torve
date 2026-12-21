#if DEBUG
import SwiftUI
import shared

/// Only the isolated review account and intercepted sessions may use this data.
enum TVConnectedFixture {
    static var enabled: Bool { ProcessInfo.processInfo.arguments.contains("--torve-connected-fixture") }
    static var replayEvent: ReplayEvent {
        ReplayEvent(id: "audit-event", websiteId: "audit-website", title: "Original sailing event — extended title for the TV layout audit", pageUrl: "https://replays.fixture.invalid/original-event", artwork: nil, sport: "Sailing", competition: "Original events", date: "2026-11-18")
    }
    @MainActor static var replayState: WebReplayState {
        WebReplayState(owner: AppleViewModels.shared.nativeFeatures().owner(), loaded: true, enabled: true,
            websites: [ReplayWebsite(id: "audit-website", name: "Original events", url: "https://replays.fixture.invalid", enabled: true)],
            events: [replayEvent], loading: false, hasMore: false, error: nil)
    }
    static var replaySources: [ReplaySourceOption] {
        [ReplaySourceOption(id: "audit-source", title: "Original event recording", url: "https://replays.fixture.invalid/original.mp4", referrer: "https://replays.fixture.invalid/original-event", gameTitle: nil)]
    }
    @MainActor static func prepare() async throws {
        guard enabled else { return }
        guard TVCatchupBackendIsolation.isConfigured(URLSessionConfiguration.default),
              (try await AppleViewModels.shared.auth().getAuthenticatedUser())?.id == "native-tvos-catchup-review" else {
            throw NSError(domain: "Isolated connected audit", code: 1)
        }
        let family = AppleFamilyStore.shared
        family.vm.refresh()
        for _ in 0..<100 {
            if family.state.access.loaded && !family.state.access.needsUnlock { break }
            try await Task.sleep(for: .milliseconds(100))
        }
        let p = ApplePreferencesStore.shared.vm
        p.refreshSettings()
        try await p.awaitPlaybackSettings()
        p.setJellyfinServerUrl(url: "https://jellyfin.fixture.invalid")
        p.setJellyfinApiKey(key: "audit-jellyfin-key")
        p.selectJellyfinProfile(userId: "audit-user")
        p.saveAndTestJellyfinConnection(storageMode: .deviceOnly)
        p.saveJellyfinServer(serverUrl: "https://jellyfin.fixture.invalid", name: "Original films", apiKey: "audit-jellyfin-key")
        p.savePlexServer(serverUrl: "https://plex.fixture.invalid", name: "Home Plex", accessToken: "audit-plex-key")
        for _ in 0..<100 {
            try await Task.sleep(for: .milliseconds(50))
            if !ApplePreferencesStore.shared.state.plexLoading { break }
        }
        p.savePlexServer(serverUrl: "https://plex-two.fixture.invalid", name: "Family Plex", accessToken: "audit-plex-two-key")
        p.connectEmby(serverUrl: "https://emby.fixture.invalid", username: "audit", password: "audit-only-password", name: "Home Emby")
        for _ in 0..<100 {
            try await Task.sleep(for: .milliseconds(50))
            if !ApplePreferencesStore.shared.state.embyBusy { break }
        }
        p.connectEmby(serverUrl: "https://emby-two.fixture.invalid", username: "audit", password: "audit-only-password", name: "Family Emby")
        p.connectDebridProviderWithApiKey(provider: .realDebrid, apiKey: "audit-cloud-key")
        p.setMdblistApiKey(key: "audit-mdblist-key")
        p.startTraktDeviceAuth(); p.startSimklDeviceAuth()
        p.saveSeerrRequestSite(url: "https://seerr.fixture.invalid", name: "Household requests")
        p.setSeerrServerUrl(url: "https://seerr.fixture.invalid")
        p.updateSeerrApiKeyInput(apiKey: "audit-seerr-key")
        p.saveAndTestSeerrConnection(storageMode: .deviceOnly)
        let owner = AppleViewModels.shared.nativeFeatures().owner()
        for service in AppleDownloadProgressService.allCases {
            try AppleDownloadProgressConnections.save(AppleDownloadProgressConnection(service: service, apiKey: "audit-progress-key",
                address: "https://\(service.rawValue).fixture.invalid"), owner: owner)
        }
        try await Task.sleep(for: .seconds(3))
    }

    static func browse(kind: String, folder: String) -> String? {
        guard enabled, ["cloud", "requests", "favorites", "history"].contains(kind) else { return nil }
        func row(_ id: String, _ title: String, _ type: String, size: Int64 = 0) -> [String: Any] {
            ["id":id,"title":title,"subtitle":type == "folder" ? "Ready · 2 files" : "Ready","mediaId":"audit-"+id,"mediaType":"movie",
             "season":0,"episode":0,"kind":type,"size":size,"time":Int64(1794990000000),"ready":true,"requestId":101,"canRetry":true,"canDelete":true,
             "year":2026,"ratings":[]]
        }
        let items: [[String:Any]] = kind == "cloud" ? folder.isEmpty
            ? [row("folder-1", "Original short films — a very long collection title for the TV layout audit", "folder", size: 2_100_000_000),row("folder-2", "Second original collection", "folder")]
            : [row("file-1", "Original garden film.mp4", "play", size: 1_400_000_000), row("file-2", "Original ocean film.mp4", "play", size: 700_000_000)]
            : [row("title-1", "Original garden film", "detail"),row("title-2", "Original ocean film — extended title for wrapping", "detail")]
        return (try? JSONSerialization.data(withJSONObject: ["title":kind.capitalized,"items":items])).flatMap { String(data: $0, encoding: .utf8) }
    }
}
#endif
