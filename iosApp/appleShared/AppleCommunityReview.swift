#if DEBUG
import SwiftUI
import Foundation
import ObjectiveC
import shared

/// Simulator-only entry into production screens. All external requests go to the
/// task-owned loopback fixture; it never signs into or writes to a real account.
struct AppleCommunityReview: View {
    @State private var ready = false
    @State private var failure: String?
    @State private var playback: String?
    @State private var token: String?
    #if os(iOS)
    @State private var router = AppRouter()
    #endif
    var body: some View {
        Group {
            if ready { reviewedContent }
            else if let failure { Text(failure).accessibilityIdentifier("community.failure") }
            else { ProgressView("Preparing isolated community checks") }
        }.preferredColorScheme(.dark).task {
            guard !ready else { return }
            do {
                let auth = AppleViewModels.shared.auth()
                let id = "native-community-review"
                if (try await auth.getCurrentUser()) == nil {
                    let result = try await auth.signInViaPairing(accessToken: "community-test-only-access",
                        refreshToken: "community-test-only-refresh", expiresInSeconds: 3600, userId: id,
                        email: "community@example.invalid", displayName: "Community check", isVerified: true, deviceId: nil)
                    guard result.success else { failure = "Isolated sign-in failed"; return }
                }
                guard (try await auth.getAuthenticatedUser())?.id == id else { failure = "Requires its isolated simulator account"; return }
                let settings = ApplePreferencesStore.shared.vm
                settings.setTmdbCatalogueEnabled(enabled: true)
                settings.setTmdbEnrichmentEnabled(enabled: true)
                settings.setOmdbApiKey(key: "fixture-key")
                let background = AppleBackgroundStore.shared
                background.activate(owner: AppleViewModels.shared.nativeFeatures().owner())
                if let value = ProcessInfo.processInfo.arguments.first(where: { $0.hasPrefix("--torve-review-background=") })?.split(separator: "=").last,
                   let preset = AppleBackgroundPreset(rawValue: String(value)) {
                    if preset == .image { await background.importAddress("https://fixture.invalid/personal.png") }
                    else { background.select(preset) }
                }
                let watching = AppleViewModels.shared.resolve(name: "WatchingHubViewModel") as! WatchingHubViewModel
                watching.setHideSpoilers(enabled: true)
                if ProcessInfo.processInfo.arguments.contains(where: { $0.hasPrefix("--torve-community-page=return") }) || ProcessInfo.processInfo.arguments.contains("--torve-community-playback") {
                    settings.setAutoPlayEnabled(enabled: ProcessInfo.processInfo.arguments.contains("--torve-community-page=returnautoplay"))
                    let addons = AppleViewModels.shared.resolve(name: "AddonViewModel") as! AddonViewModel
                    let manifest = "https://fixture.invalid/manifest.json"
                    if !(addons.state.value as! AddonUiState).addons.contains(where: { $0.manifestUrl == manifest }) {
                        addons.setInstallUrl(url: manifest); addons.installAddon()
                        let deadline = Date().addingTimeInterval(20)
                        while Date() < deadline {
                            let state = addons.state.value as! AddonUiState
                            if state.addons.contains(where: { $0.manifestUrl == manifest }) { break }
                            if state.installError != nil { throw NSError(domain: "Fixture extension", code: 1) }
                            try await Task.sleep(for: .milliseconds(100))
                        }
                    }
                }
                if ProcessInfo.processInfo.arguments.contains("--torve-watchlist-ratings-review") {
                    let list = AppleViewModels.shared.resolve(name: "WatchlistViewModel") as! WatchlistViewModel
                    for id in [1001, 1002, 1003, 43] {
                        let type = id == 43 ? "SERIES" : "MOVIE"
                        let title = id == 43 ? "Series return check" : "Ratings fixture \(id)"
                        let item = AppleCatalogueDetail.shared.decode(value: "{\"id\":\"\(id)\",\"tmdbId\":\(id),\"imdbId\":\"tt\(id)\",\"type\":\"\(type)\",\"title\":\"\(title)\",\"rating\":7.0,\"year\":2026}")
                        list.addToWatchlist(mediaItem: item, syncTrakt: false, syncSimkl: false)
                    }
                    try await Task.sleep(for: .milliseconds(600))
                }
                ready = true
            } catch { failure = "Could not prepare isolated account" }
        }
    }
    @ViewBuilder private var reviewedContent: some View {
        let page = ProcessInfo.processInfo.arguments.first { $0.hasPrefix("--torve-community-page=") }?.split(separator: "=").last.map(String.init) ?? "menu"
        if page == "menu" { menu } else {
        #if os(iOS)
        if page == "phone" { ContentView() } else {
        NavigationStack {
            switch page {
            case "downloads": DownloadCatalogueScreen()
            case "saved": AppleSavedCollectionsScreen()
            case "mdblist": AppleMdbListScreen()
            case "collection": AppleCollectionScreen(collectionID: 99)
            case "actor": PersonScreen(personId: 99)
            case "home": HomeScreen()
            case "appearance": SettingsScreen(group: .appearance)
            case "movies": CatalogScreen(mediaType: "movie")
            case "shows": CatalogScreen(mediaType: "tv")
            case "detail": DetailScreen(mediaId: "42", mediaType: "movie")
            case "moderation": moderationReview
            case "ai-consent": AppleAIConsentReview()
            case "returnmovie", "returnautoplay": AppleReturnReview(series: false)
            case "returnseries": AppleReturnReview(series: true)
            case "chooser": AppleCollectionChooser(movieID: 42, collectionID: 99, collectionName: "Character MCU Collection", title: "Character Movie")
            case "homelayout": HomeLayoutScreen()
            case "background": AppleBackgroundSettings()
            case "notice": AppleCatalogueNotice(message: "The selected Gemini Model is invalid or not found. Choose a valid model in the extension’s settings.")
            case "artwork": artworkReview
            default: menu
            }
        }.environment(router).iosRetainedPlayback()
        }
        #else
        NavigationStack {
            switch page {
            case "saved": AppleSavedCollectionsScreen()
            case "mdblist": AppleMdbListScreen()
            case "collection": AppleCollectionScreen(collectionID: 99)
            case "actor": TVPersonScreen(personID: 99)
            case "home": TelevisionRoot()
            case "appearance": TVSettingsPanel(initialSection: "Appearance")
            case "detail", "returnmovie", "returnautoplay": TelevisionRoot(initialItem: reviewMovie)
            case "moderation": moderationReview
            case "ai-consent": AppleAIConsentReview()
            case "returnseries": TelevisionRoot(initialItem: AppleCatalogueDetail.shared.decode(value: "{\"id\":\"43\",\"tmdbId\":43,\"imdbId\":\"tt43\",\"type\":\"SERIES\",\"title\":\"Series return check\"}"))
            case "chooser": AppleCollectionChooser(movieID: 42, collectionID: 99, collectionName: "Character MCU Collection", title: "Character Movie")
            case "background": AppleBackgroundSettings()
            case "notice": AppleCatalogueNotice(message: "The selected Gemini Model is invalid or not found. Choose a valid model in the extension’s settings.")
            case "artwork": artworkReview
            default: menu
            }
        }
        #endif
        }
    }
    private var artworkReview: some View {
        ScrollView {
            LazyVStack(spacing: 30) {
                ForEach(1..<36) { id in
                    AppleMediaCard(title: "Stable artwork \(id)", artwork: "http://127.0.0.1:18188/seed\(id).png", width: 160,
                        mediaID: String(id), mediaType: "movie") {}
                }
            }.padding(30)
        }.applePersonalBackground()
    }
    private var reviewMovie: MediaItem {
        AppleCatalogueDetail.shared.decode(value: """
        {"id":"42","tmdbId":42,"imdbId":"tt42","type":"MOVIE","title":"Character Movie","overview":"A short movie outline.","posterUrl":"http://127.0.0.1:18188/poster.png"}
        """)
    }
    private var moderationReview: some View {
        ScrollView {
            ContentCommunityPanel(item: reviewMovie, reviewComments: [
                ContentComment(id: 1, comment: "A thoughtful review of an original short film.", spoiler: false,
                    createdAt: "2026-11-18T06:00:00Z", likes: 0, userRating: nil,
                    user: ContentCommentUser(username: "compliance_fixture_author", name: "Compliance fixture author")),
                ContentComment(id: 2, comment: "A second review for report and hide checks.", spoiler: false,
                    createdAt: "2026-11-18T06:00:00Z", likes: 0, userRating: nil,
                    user: ContentCommentUser(username: "compliance_fixture_second", name: "Second fixture author"))
            ]).padding(24)
        }
    }
    private var menu: some View {
        #if os(iOS)
        NavigationStack(path: $router.homePath) {
            links.navigationDestination(for: Route.self) { route in
                switch route {
                case .detail(let id, let type): DetailScreen(mediaId: id, mediaType: type)
                default: EmptyView()
                }
            }
        }.environment(router).iosRetainedPlayback()
        #else
        NavigationStack { links }.fullScreenCover(isPresented: Binding(get: { playback != nil }, set: { if !$0 { playback = nil } })) {
            if let playback { ApplePlayerView(url: "http://127.0.0.1:18188/playback.mp4", title: playback, token: token) }
        }
        #endif
    }
    private var links: some View {
        List {
            #if os(iOS)
            NavigationLink("Actor filmography") { PersonScreen(personId: 99) }.accessibilityIdentifier("community.actor")
            NavigationLink("Home") { ContentView() }.accessibilityIdentifier("community.home")
            #else
            NavigationLink("Actor filmography") { TVPersonScreen(personID: 99) }.accessibilityIdentifier("community.actor")
            NavigationLink("Home") { TelevisionRoot() }.accessibilityIdentifier("community.home")
            #endif
            NavigationLink("MDBList") { AppleMdbListScreen() }.accessibilityIdentifier("community.mdblist")
            NavigationLink("Whole collection") { AppleCollectionScreen(collectionID: 99) }.accessibilityIdentifier("community.collection")
            NavigationLink("Saved collections") { AppleSavedCollectionsScreen() }.accessibilityIdentifier("community.saved")
            Button("Play movie") { play("movie") }.accessibilityIdentifier("community.movie")
            Button("Play exact episode") { play("episode") }.accessibilityIdentifier("community.episode")
            Button("Play without metadata") { play("missing") }.accessibilityIdentifier("community.missing")
        }.navigationTitle("Community feature checks")
    }
    private func play(_ kind: String) {
        let detail = AppleViewModels.shared.resolve(name: "DetailViewModel") as! DetailViewModel
        if kind == "episode" {
            detail.loadExtensionDetail(json: """
            {"id":"community-show","imdbId":"tt43","type":"SERIES","title":"Episode playback check","overview":"Wrong series plot","seasons":[{"seasonNumber":1,"episodeCount":1,"episodes":[{"episodeNumber":1,"overview":"Wrong season plot"}]},{"seasonNumber":2,"episodeCount":2,"episodes":[{"episodeNumber":1,"overview":"Exact episode plot: the team returns home."},{"episodeNumber":2,"overview":"Future episode spoiler"}]}]}
            """)
            detail.selectEpisodeForPlayback(season: 2, episode: 1)
        } else {
            detail.loadExtensionDetail(json: """
            {"id":"community-movie","imdbId":"tt42","type":"MOVIE","title":"Movie playback check","overview":"Movie plot: a traveller discovers a hidden garden."}
            """)
        }
        token = kind == "missing" ? nil : (detail.state.value as? DetailUiState).flatMap { AppleViewModels.shared.playback().begin(state: $0) }
        let title = kind == "episode" ? "Episode playback check" : "Movie playback check"
        #if os(iOS)
        iOSPlaybackSession.shared.present(url: "http://127.0.0.1:18188/playback.mp4", title: title, token: token)
        #else
        playback = title
        #endif
    }
}

private struct AppleAIConsentReview: View {
    @State private var result = "No permission requested"
    var body: some View {
        VStack(spacing: 24) {
            Text("AI sharing check").font(.title2)
            Text(result).accessibilityIdentifier("compliance.ai.result")
            Button("Request AI sharing permission") {
                Task {
                    do {
                        let allowed = try await AppleAiConsent.shared.request(provider: "CHATGPT")
                        result = "Permission result: \(allowed)"
                    } catch { result = "Permission request cancelled" }
                }
            }.accessibilityIdentifier("compliance.ai.request")
        }.padding(30)
    }
}

#if os(iOS)
private struct AppleReturnReview: View {
    let series: Bool
    @State private var router = AppRouter()
    var body: some View {
        NavigationStack(path: $router.homePath) {
            DetailScreen(mediaId: series ? "43" : "42", mediaType: series ? "tv" : "movie")
                .navigationDestination(for: Route.self) { route in
                    switch route {
                    case .person(let id): PersonScreen(personId: id)
                    case .detail(let id, let type): DetailScreen(mediaId: id, mediaType: type)
                    default: EmptyView()
                    }
                }
        }.environment(router)
    }
}
#endif

enum AppleCommunityBackendIsolation {
    private static let once: Void = {
        for (original, replacement) in [("defaultSessionConfiguration", "communityDefaultConfiguration"), ("ephemeralSessionConfiguration", "communityEphemeralConfiguration")] {
            let a = class_getClassMethod(URLSessionConfiguration.self, NSSelectorFromString(original))!
            let b = class_getClassMethod(URLSessionConfiguration.self, NSSelectorFromString(replacement))!
            method_exchangeImplementations(a, b)
        }
        URLProtocol.registerClass(AppleCommunityProtocol.self)
    }()
    static func install() { _ = once }
    static func configure(_ value: URLSessionConfiguration) -> URLSessionConfiguration {
        value.protocolClasses = [AppleCommunityProtocol.self] + (value.protocolClasses ?? [])
        return value
    }
}
private extension URLSessionConfiguration {
    @objc class func communityDefaultConfiguration() -> URLSessionConfiguration { AppleCommunityBackendIsolation.configure(communityDefaultConfiguration()) }
    @objc class func communityEphemeralConfiguration() -> URLSessionConfiguration { AppleCommunityBackendIsolation.configure(communityEphemeralConfiguration()) }
}
private final class AppleCommunityProtocol: URLProtocol {
    private var forwardTask: URLSessionDataTask?
    override class func canInit(with request: URLRequest) -> Bool {
        ProcessInfo.processInfo.arguments.contains("--torve-community-review") && !["localhost", "127.0.0.1"].contains(request.url?.host ?? "")
    }
    override class func canonicalRequest(for request: URLRequest) -> URLRequest { request }
    override func startLoading() {
        guard let original = request.url, var parts = URLComponents(url: original, resolvingAgainstBaseURL: false) else { return }
        parts.scheme = "http"; parts.host = "127.0.0.1"; parts.port = 18188; parts.path = "/mock" + parts.path
        guard let url = parts.url else { return }
        var forward = URLRequest(url: url); forward.httpMethod = request.httpMethod; forward.httpBody = request.httpBody
        if forward.httpBody == nil, let stream = request.httpBodyStream {
            stream.open(); defer { stream.close() }
            var bytes = Data(), buffer = [UInt8](repeating: 0, count: 4096)
            while stream.hasBytesAvailable && bytes.count < 1_048_576 {
                let count = stream.read(&buffer, maxLength: buffer.count)
                if count <= 0 { break }
                bytes.append(buffer, count: count)
            }
            forward.httpBody = bytes
        }
        forward.setValue(request.value(forHTTPHeaderField: "Content-Type"), forHTTPHeaderField: "Content-Type")
        forwardTask = URLSession.shared.dataTask(with: forward) { [weak self] data, response, error in
            guard let self else { return }
            if let error { self.client?.urlProtocol(self, didFailWithError: error); return }
            let http = response as? HTTPURLResponse
            let headers = http?.allHeaderFields.reduce(into: [String: String]()) { $0[String(describing: $1.key)] = String(describing: $1.value) }
            guard let reply = HTTPURLResponse(url: original, statusCode: http?.statusCode ?? 503, httpVersion: "HTTP/1.1", headerFields: headers) else { return }
            self.client?.urlProtocol(self, didReceive: reply, cacheStoragePolicy: .notAllowed)
            self.client?.urlProtocol(self, didLoad: data ?? Data()); self.client?.urlProtocolDidFinishLoading(self)
        }; forwardTask?.resume()
    }
    override func stopLoading() { forwardTask?.cancel() }
}
#endif
