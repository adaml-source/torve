#if DEBUG && os(tvOS)
import SwiftUI
import Foundation
import ObjectiveC
import shared

/// Isolated simulator checks use the production controls and original media files.
struct TVFeatureReview: View {
    @State private var ready = false
    @State private var failure: String?
    var body: some View {
        Group {
            if ready {
                if let route = ProcessInfo.processInfo.arguments.first(where: { $0.hasPrefix("--torve-tv-audit=") }) {
                    TVPageAudit(route: String(route.dropFirst("--torve-tv-audit=".count)))
                } else if let flag = ProcessInfo.processInfo.arguments.first(where: { $0.hasPrefix("--torve-tv-settings=") }) {
                    TVSettingsPanel(initialSection: settingsSection(flag))
                } else if ProcessInfo.processInfo.arguments.contains("--torve-tv-statistics") {
                    NavigationStack { TVWatchStatistics() }
                } else if ProcessInfo.processInfo.arguments.contains("--torve-tv-mood") {
                    NavigationStack { TVMoodMatcher() }
                } else if ProcessInfo.processInfo.arguments.contains(where: { $0.hasPrefix("--torve-tv-library=") }) {
                    TelevisionRoot(initialDestination: "library")
                } else if ProcessInfo.processInfo.arguments.contains("--torve-tv-catalogue-detail") {
                    if let seed = try? AppleCatalogueDetail.shared.decode(value: "{\"id\":\"fixture:spring\",\"type\":\"MOVIE\",\"title\":\"Spring\",\"runtime\":8,\"posterUrl\":\"http://127.0.0.1:18179/spring-poster.jpg\",\"backdropUrl\":\"http://127.0.0.1:18179/spring-scene.png\"}") {
                        TelevisionRoot(initialItem: seed)
                    }
                } else if ProcessInfo.processInfo.arguments.contains("--torve-tv-home-opt-in") {
                    TelevisionRoot()
                } else if ProcessInfo.processInfo.arguments.contains("--torve-home-language-review") {
                    AppleHomeLocalizationReview()
                } else if ProcessInfo.processInfo.arguments.contains("--torve-appearance-review") {
                    TVSettingsPanel(initialSection: "Appearance")
                } else { TVFeatureReviewMenu() }
            }
            else if let failure { Text(failure) }
            else { ProgressView("Preparing isolated TV check") }
        }.task {
            guard !ready else { return }
            guard TVCatchupBackendIsolation.isConfigured(URLSessionConfiguration.default) else {
                failure = "TV fixture network isolation is unavailable."; return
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
                    failure = "TV check requires its isolated simulator account."; return
                }
                if ProcessInfo.processInfo.arguments.contains("--torve-tv-reset-language") {
                    AppleSourceTrackCache.shared.clearForReview()
                    ApplePreferencesStore.shared.vm.setPreferredAudioLanguage(language: "DE")
                    ApplePreferencesStore.shared.vm.setAllowSubtitleLanguageFallback(enabled: false)
                }
                #if targetEnvironment(simulator)
                try await SimulatorViewingHistory.prepare()
                if SimulatorViewingHistory.page == "channels" && ProcessInfo.processInfo.arguments.contains("--sample-live-guide") {
                    try await AppleViewModels.shared.familyControls().initialize()
                    _ = try? await AppleViewModels.shared.nativeFeatures().foreground()
                    let live = AppleViewModels.shared.resolve(name: "ChannelsViewModel") as! ChannelsViewModel
                    func state() -> ChannelsUiState { live.state.value as! ChannelsUiState }
                    try await Task.sleep(for: .milliseconds(500))
                    for _ in 0..<50 where state().isLoading { try await Task.sleep(for: .milliseconds(100)) }
                    if state().playlists.isEmpty {
                        let base = "http://127.0.0.1:18592"
                        live.setNewPlaylistType(type: "m3u")
                        live.setNewPlaylistName(name: "Studio TV")
                        live.setNewPlaylistUrl(url: base + "/live.m3u")
                        live.setNewPlaylistEpgUrl(url: base + "/tv.xml")
                        live.addPlaylist()
                        for _ in 0..<200 {
                            try await Task.sleep(for: .milliseconds(100))
                            if state().error != nil { failure = "Sample playlist failed"; return }
                            if !state().categoryChannels.isEmpty || !state().channels.isEmpty { break }
                        }
                    }
                }
                #endif
                try await TVConnectedFixture.prepare()
                ready = true
            } catch { failure = "Could not prepare the isolated TV account." }
        }
    }

    private func settingsSection(_ flag: String) -> String {
        switch flag.split(separator: "=").last {
        case "playback": "Playback"
        case "backup": "Backup & Sync"
        case "usenet": "Usenet"
        case "source-filters": "Source filters"
        case "ratings": "Ratings"
        case "automation": "Library downloads & *Arr"
        case "diagnostics": "Diagnostics"
        default: "Content sources"
        }
    }
}

private struct TVFeatureReviewMenu: View {
    @FocusState private var focus: String?
    var body: some View {
        NavigationStack {
            VStack(alignment: .leading, spacing: 32) {
                Text("TV catch-up check").font(.title.bold())
                NavigationLink("Sources") { TVTrackReview() }
                    .focused($focus, equals: "sources").accessibilityIdentifier("tvReview.sources")
                NavigationLink("Playback language") {
                    ScrollView { VStack(alignment: .leading, spacing: 28) { TVPlaybackLanguageSettings() }.padding(48) }
                }.focused($focus, equals: "language").accessibilityIdentifier("tvReview.language")
                NavigationLink("Panda connections") { TVPandaReview() }
                    .focused($focus, equals: "panda").accessibilityIdentifier("tvReview.panda")
                NavigationLink("Search") { TelevisionRoot(initialDestination: "search") }
                    .focused($focus, equals: "search").accessibilityIdentifier("tvReview.search")
            }.padding(48).buttonStyle(AppleAccessButtonStyle(expanded: true))
                .onAppear { focus = "sources" }
        }
    }
}

private struct TVTrackReview: View {
    @State private var selected = "Not selected"
    @ObservedObject private var cache = AppleSourceTrackCache.shared
    @ObservedObject private var preferences = ApplePreferencesStore.shared
    private var owner: String { AppleViewModels.shared.nativeFeatures().owner() }
    private let streams: [ParsedStream] = [
        ("Original multi audio", "audio.mp4"),
        ("Original subtitle source.2026.1080p.German", "subtitle.mkv")
    ].map { title, file in
        StreamParser.shared.parse(stream: StremioStream(name: "Original TV track fixture", title: title,
            infoHash: nil, infoHashSnake: nil, hash: nil, fileIdx: nil,
            url: "http://127.0.0.1:18181/" + file, externalUrl: nil, magnet: nil, ytId: nil, behaviorHints: nil, description: nil),
            fallbackAddonName: "Original TV track fixture", addonBaseUrl: nil)
    }
    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 24) {
                Text("Checked files: \(streams.filter { cache.entry(key: AppleSourceTrackCache.key($0, owner: owner)) != nil }.count)")
                    .accessibilityIdentifier("inspection.cached")
                Text(selected).accessibilityIdentifier("tvReview.autoSelected")
                TVSourcePickerContent(streams: streams,
                    autoSelect: ProcessInfo.processInfo.arguments.contains("--torve-tv-auto-select"),
                    onSelect: { source in selected = source.title + (source.trackLanguagesVerified ? " · Tracks checked" : " · Unverified") })
                Toggle("Include German subtitles", isOn: Binding(
                    get: { preferences.state.allowSubtitleLanguageFallback },
                    set: { preferences.vm.setAllowSubtitleLanguageFallback(enabled: $0) }
                )).accessibilityIdentifier("tvReview.subtitleFallback")
            }.padding(36)
        }.buttonStyle(AppleAccessButtonStyle(expanded: true))
    }
}

private struct TVPandaReview: View {
    @StateObject private var store = PandaSetupViewModelWrapper()
    @FocusState private var prepareFocused: Bool
    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 28) {
                Button("Prepare isolated AllDebrid key") {
                    guard let provider = store.state.providers.first(where: { $0.id == "alldebrid" }) else { return }
                    store.viewModel.selectSetupMode(mode: .debrid)
                    store.selectProvider(provider); store.setAuthMethod("apikey")
                    Task { @MainActor in
                        try? await Task.sleep(for: .milliseconds(200))
                        guard store.state.selectedProvider?.id == "alldebrid" else { return }
                        store.setApiKeyInput("native-tvos-provider-key")
                    }
                }.disabled(store.state.providersLoading).focused($prepareFocused)
                    .accessibilityIdentifier("tvReview.prepareProvider")
                TVPandaSettings(store: store)
            }.padding(48)
        }.buttonStyle(AppleAccessButtonStyle(expanded: true))
            .onAppear { prepareFocused = true }
            .onChange(of: store.state.providersLoading) { _, loading in if !loading { prepareFocused = true } }
    }
}

/// Ktor creates its own URLSession configurations; registration alone does not isolate them.
enum TVCatchupBackendIsolation {
    private static let installation: Void = {
        for (original, replacement) in [
            ("defaultSessionConfiguration", "torveTVDefaultConfiguration"),
            ("ephemeralSessionConfiguration", "torveTVEphemeralConfiguration")
        ] {
            guard let first = class_getClassMethod(URLSessionConfiguration.self, NSSelectorFromString(original)),
                  let second = class_getClassMethod(URLSessionConfiguration.self, NSSelectorFromString(replacement)) else {
                preconditionFailure("TV fixture sessions could not be isolated.")
            }
            method_exchangeImplementations(first, second)
        }
        URLProtocol.registerClass(TVCatchupProtocol.self)
    }()
    static func install() { _ = installation }
    static func configured(_ configuration: URLSessionConfiguration) -> URLSessionConfiguration {
        configuration.protocolClasses = [TVCatchupProtocol.self] + (configuration.protocolClasses ?? [])
            .filter { ObjectIdentifier($0) != ObjectIdentifier(TVCatchupProtocol.self) }
        return configuration
    }
    static func isConfigured(_ configuration: URLSessionConfiguration) -> Bool {
        configuration.protocolClasses?.contains { ObjectIdentifier($0) == ObjectIdentifier(TVCatchupProtocol.self) } == true
    }
}
private extension URLSessionConfiguration {
    @objc class func torveTVDefaultConfiguration() -> URLSessionConfiguration {
        TVCatchupBackendIsolation.configured(torveTVDefaultConfiguration())
    }
    @objc class func torveTVEphemeralConfiguration() -> URLSessionConfiguration {
        TVCatchupBackendIsolation.configured(torveTVEphemeralConfiguration())
    }
}

/// All external fixture requests are intercepted; original track files use loopback HTTP.
final class TVCatchupProtocol: URLProtocol {
    private var forwarded: URLSessionDataTask?
    override class func canInit(with request: URLRequest) -> Bool {
        if TVConnectedFixture.enabled { return !["127.0.0.1", "localhost"].contains(request.url?.host ?? "") }
        if ProcessInfo.processInfo.arguments.contains(where: { $0.hasPrefix("--torve-connected-audit=") }) {
            // Production pages may read configured services, but never send a
            // request, report, purchase, update or deletion during this audit.
            // This is the owner's single running session, so normal auth refresh
            // remains available without duplicating a rotating refresh token.
            let method = request.httpMethod?.uppercased() ?? "GET"
            return !["GET", "HEAD"].contains(method) && !(request.url?.path.hasSuffix("/auth/refresh") ?? false)
        }
        if ProcessInfo.processInfo.arguments.contains(where: { $0.hasPrefix("--torve-tv-gallery=") }) {
            let host = request.url?.host?.lowercased() ?? ""
            let method = request.httpMethod?.uppercased() ?? "GET"
            // Gallery preferences stay in the cloned simulator. Public metadata
            // reads and session refresh remain available for the actual pages.
            return (host == "torve.app" || host.hasSuffix(".torve.app")) &&
                !["GET", "HEAD"].contains(method) && !(request.url?.path.contains("/auth/") ?? false)
        }
        // Home language checks deliberately use live public metadata and loaded
        // posters; account/provider endpoints remain isolated by this protocol.
        if ProcessInfo.processInfo.arguments.contains("--torve-home-language-review"),
           ["api.themoviedb.org", "image.tmdb.org"].contains(request.url?.host?.lowercased() ?? "") { return false }
        return ProcessInfo.processInfo.arguments.contains("--torve-tvos-catchup-review") &&
            !["127.0.0.1", "localhost"].contains(request.url?.host ?? "")
    }
    override class func canonicalRequest(for request: URLRequest) -> URLRequest { request }
    override func startLoading() {
        guard let url = request.url else { return }
        if TVConnectedFixture.enabled && !url.path.hasSuffix("/me/family") {
            var parts = URLComponents(url: url, resolvingAgainstBaseURL: false)!
            parts.scheme = "http"; parts.host = "127.0.0.1"; parts.port = ProcessInfo.processInfo.arguments.contains("--torve-tv-server-fixture") ? 18521 : 18192
            var forward = URLRequest(url: parts.url!); forward.httpMethod = request.httpMethod; forward.httpBody = request.httpBody
            if forward.httpBody == nil, let stream = request.httpBodyStream {
                stream.open(); defer { stream.close() }; var bytes = Data(), buffer = [UInt8](repeating: 0, count: 4096)
                while stream.hasBytesAvailable && bytes.count < 1_048_576 {
                    let count = stream.read(&buffer, maxLength: buffer.count); if count <= 0 { break }; bytes.append(buffer, count: count)
                }; forward.httpBody = bytes
            }
            forward.setValue(url.host, forHTTPHeaderField: "X-Audit-Origin")
            forward.setValue(request.value(forHTTPHeaderField: "Range"), forHTTPHeaderField: "Range")
            forward.setValue(request.value(forHTTPHeaderField: "Content-Type"), forHTTPHeaderField: "Content-Type")
            forwarded = URLSession.shared.dataTask(with: forward) { [weak self] data, response, error in
                guard let self else { return }
                if let error { self.client?.urlProtocol(self, didFailWithError: error); return }
                let reply = HTTPURLResponse(url: url, statusCode: (response as? HTTPURLResponse)?.statusCode ?? 503, httpVersion: "HTTP/1.1", headerFields: (response as? HTTPURLResponse)?.allHeaderFields.reduce(into: [String: String]()) { values, pair in
                    if let key = pair.key as? String { values[key] = String(describing: pair.value) }
                } ?? ["Content-Type":"application/json"])!
                self.client?.urlProtocol(self, didReceive: reply, cacheStoragePolicy: .notAllowed)
                self.client?.urlProtocol(self, didLoad: data ?? Data()); self.client?.urlProtocolDidFinishLoading(self)
            }; forwarded?.resume(); return
        }
        if ProcessInfo.processInfo.arguments.contains(where: { $0.hasPrefix("--torve-connected-audit=") }) {
            let data = Data("{\"detail\":\"Changes are disabled during this private audit.\"}".utf8)
            let reply = HTTPURLResponse(url: url, statusCode: 409, httpVersion: "HTTP/1.1", headerFields: ["Content-Type":"application/json"])!
            client?.urlProtocol(self, didReceive: reply, cacheStoragePolicy: .notAllowed)
            client?.urlProtocol(self, didLoad: data); client?.urlProtocolDidFinishLoading(self); return
        }
        let result: (Int, Any)
        if (ProcessInfo.processInfo.arguments.contains("--torve-german-proof") || ProcessInfo.processInfo.arguments.contains("--torve-tvos-catchup-review")),
           !ProcessInfo.processInfo.arguments.contains("--german-proof-family-locked"),
           url.path.hasSuffix("/me/family"), request.httpMethod == "GET" {
            result = (200, ["configuration": ["enabled": false, "accountId": "native-tvos-catchup-review",
                "kids": [String: Any](), "version": 1], "pinRevision": 0])
        } else if ProcessInfo.processInfo.arguments.contains("--torve-tv-usenet-saved"),
                  url.path.hasSuffix("/me/integrations"), request.httpMethod == "GET" {
            result = (200, [["integration_type": "PANDA_TOKEN", "storage_mode": "account", "has_credentials": true]])
        } else if ProcessInfo.processInfo.arguments.contains("--torve-tv-usenet-saved"),
                  url.path.hasSuffix("/me/integrations/PANDA_TOKEN/credentials"), request.httpMethod == "GET" {
            result = (200, ["credentials": ["config_id": "native-tv-usenet-config"]])
        } else if ProcessInfo.processInfo.arguments.contains("--torve-tv-usenet-saved"),
                  url.host == "panda.torve.app", url.path == "/api/v1/configs/me", request.httpMethod == "GET" {
            result = (200, ["config_id": "native-tv-usenet-config", "config": ["enableUsenet": true,
                "usenetProvider": "generic", "usenetHost": "news.fixture.invalid", "usenetPort": 563,
                "usenetSSL": true, "usenetUsername": "tv-fixture", "usenetPassword": "[redacted]",
                "nzbIndexers": [["type": "scenenzbs", "url": "", "apiKey": "[redacted]"]],
                "downloadClient": "alldebrid", "downloadClientApiKey": "[redacted]"]])
        } else if ProcessInfo.processInfo.arguments.contains("--torve-tv-usenet-saved"),
                  url.host == "panda.torve.app", url.path == "/api/v1/configs/me/secrets" {
            result = (503, ["error": "Fixture secrets deliberately stay on the server"])
        } else if url.host == "panda.torve.app" && url.path == "/api/v1/providers" {
            result = (200, ["providers": [
                ["id": "none", "name": "No provider", "auth_methods": [String]()],
                ["id": "alldebrid", "name": "AllDebrid", "auth_methods": ["apikey"]],
                ["id": "realdebrid", "name": "Real-Debrid", "auth_methods": ["apikey"]]
            ]])
        } else if url.host == "panda.torve.app" && url.path == "/api/v1/schema" {
            result = (200, ["debridServices": ["none", "alldebrid", "realdebrid"], "qualityOptions": ["1080p"],
                "downloadClients": ["none", "alldebrid"], "nzbIndexers": ["none", "newznab"]])
        } else if url.host == "panda.torve.app" && url.path.hasSuffix("/auth/apikey") {
            result = url.path.contains("/alldebrid/") ? (200, ["valid": true]) : (401, ["error": "Rejected fixture key"])
        } else if url.host == "api.alldebrid.com" {
            result = (200, ["status": "success", "data": ["user": ["username": "fixture", "isPremium": true]]])
        } else if url.host == "api.real-debrid.com" {
            result = (401, ["error": "bad_token", "error_code": 8])
        } else { result = (503, ["error": "Unavailable in isolated TV check"]) }
        guard let response = HTTPURLResponse(url: url, statusCode: result.0, httpVersion: "HTTP/1.1",
            headerFields: ["Content-Type": "application/json"]),
              let body = try? JSONSerialization.data(withJSONObject: result.1) else { return }
        client?.urlProtocol(self, didReceive: response, cacheStoragePolicy: .notAllowed)
        client?.urlProtocol(self, didLoad: body)
        client?.urlProtocolDidFinishLoading(self)
    }
    override func stopLoading() { forwarded?.cancel() }
}
#endif
