import SwiftUI
import WebKit
import shared
struct TrailerPlayerSheet: View {
    let videoID: String
    var title = "Trailer"
    var searchURL: URL? = nil
    @State private var failure: YouTubePlaybackFailure?
    @State private var ready = false
    @State private var autoplayBlocked = false
    @State private var attempt = UUID()
    @State private var showWebsite = false
    @State private var fullscreen = false
    @StateObject private var presentation = ApplePlaybackPresentation()
    @Environment(\.dismiss) private var dismiss
    var body: some View {
        NavigationStack {
            Group {
                if failure == .ownerRestricted, let url = watchURL {
                    VStack(spacing: 0) {
                        if !fullscreen { Text("This video’s owner requires playback on YouTube.")
                            .font(.callout).foregroundStyle(.secondary).padding(12)
                        }
                        ReplayYouTubeWebsite(url: url)
                    }
                    .accessibilityIdentifier("youtube.ownerRestricted")
                    .toolbar { ToolbarItem(placement: .primaryAction) { Link("Open YouTube", destination: url) } }
                } else if let failure {
                    ContentUnavailableView {
                        Label("Watch on YouTube", systemImage: "play.rectangle")
                    } description: {
                        AppleUIText(failure == .unavailable
                             ? "This video may be private or removed. Check its availability on YouTube."
                             : "This video could not start here. Try again or watch it on YouTube.")
                    } actions: {
                        if failure == .loadFailed {
                            Button("Try again", action: reload).buttonStyle(.borderedProminent)
                                .accessibilityIdentifier("youtube.retry")
                        }
                        Button("Watch on YouTube") { showWebsite = true }.buttonStyle(.bordered)
                            .accessibilityIdentifier("youtube.website")
                        if let searchURL { Link("Search YouTube", destination: searchURL) }
                    }
                } else {
                    VStack(spacing: 0) {
                        YouTubeTrailer(videoID: videoID, onEnded: { dismiss() },
                            onUnavailable: { failure = $0 }, onReady: { ready = true },
                            onAutoplayBlocked: { ready = true; autoplayBlocked = true },
                            onPlaying: { ready = true; autoplayBlocked = false })
                            .id(attempt).frame(maxWidth: .infinity, maxHeight: .infinity)
                        if !fullscreen { HStack(spacing: 12) {
                            if !ready {
                                ProgressView("Loading YouTube…")
                            } else {
                                AppleUIText(autoplayBlocked ? "Tap Play in the video to start. Use YouTube’s settings for captions and quality."
                                     : "Tap the video for YouTube controls. Captions and quality are in Settings.")
                                    .font(.caption).foregroundStyle(.secondary)
                            }
                            Spacer(minLength: 4)
                            Button("Reload", action: reload).accessibilityIdentifier("youtube.reload")
                        }.padding(12) }
                    }.background(.black).preferredColorScheme(.dark)
                }
            }.localizedNavigationTitle(title).navigationBarTitleDisplayMode(.inline)
                .toolbar { ToolbarItem(placement: .cancellationAction) { Button("Close") { dismiss() } } }
                .toolbar {
                    if failure == nil || failure == .ownerRestricted { ToolbarItem(placement: .primaryAction) {
                        Button { setFullscreen(true) } label: { Image(systemName: "arrow.up.left.and.arrow.down.right") }
                            .accessibilityLabel("Full screen").accessibilityIdentifier("youtube.fullscreen")
                    } }
                }
                .toolbar(fullscreen ? .hidden : .visible, for: .navigationBar)
                .ignoresSafeArea(fullscreen ? .all : [])
                .overlay(alignment: .topLeading) {
                    if fullscreen {
                        Button { setFullscreen(false) } label: {
                            Image(systemName: "arrow.down.right.and.arrow.up.left")
                                .font(.title3.weight(.semibold)).padding(14).background(.black.opacity(0.65), in: Circle())
                        }.tint(.white).padding(12).accessibilityLabel("Exit full screen")
                            .accessibilityIdentifier("youtube.fullscreen.exit")
                    }
                }
        }.statusBarHidden(fullscreen)
        .onAppear { presentation.start() }
        .onDisappear { presentation.stop() }
        .sheet(isPresented: $showWebsite) {
            if let url = URL(string: "https://www.youtube.com/watch?v=\(videoID)") { ReplayYouTubeBrowserSheet(url: url) }
        }.task(id: attempt) {
            try? await Task.sleep(for: .seconds(15))
            if !Task.isCancelled && !ready && failure == nil { failure = .loadFailed }
        }
    }
    private func setFullscreen(_ enabled: Bool) {
        #if DEBUG
        AppleScrollPerformanceMetrics.event(enabled ? "youtube.fullscreen.enter" : "youtube.fullscreen.exit", id: videoID)
        #endif
        fullscreen = enabled
        presentation.fullscreenOrientation(enabled)
    }
    private func reload() {
        ready = false; failure = nil; autoplayBlocked = false; attempt = UUID()
    }
    private var watchURL: URL? { URL(string: "https://www.youtube.com/watch?v=\(videoID)") }
}

struct PhoneServerTrailer: Identifiable {
    let server: ServerLibraryConnection
    let trailer: ServerLibraryTrailer
    var id: String { "\(server.key):\(trailer.id)" }
}

struct PhoneTitleTrailerSheet: View {
    let item: MediaItem?
    let name: String
    let year: Int?
    let language: String
    var initialTrailers: [PhoneServerTrailer] = []
    let loadTrailers: () async -> [PhoneServerTrailer]
    let playServerTrailer: (ServerLibraryPlayback) -> Void
    @Environment(\.dismiss) private var dismiss
    @State private var serverTrailers: [PhoneServerTrailer] = []
    @State private var resolvedYouTubeKey: String?
    @State private var selectedYouTube: YouTubeChoice?
    @State private var showSearch = false
    @State private var checkingServer = true
    @State private var checkingYouTube = true
    @State private var openingServer: String?
    @State private var failedServer: String?
    @State private var openingTask: Task<Void, Never>?

    private struct YouTubeChoice: Identifiable { let id: String }
    private var features: AppleNativeFeatures { AppleViewModels.shared.nativeFeatures() }
    private var trailers: [PhoneServerTrailer] {
        var seen = Set<String>()
        return (initialTrailers + serverTrailers).filter { seen.insert($0.id).inserted }
    }
    private var youtubeKey: String? { [item?.trailerKey, resolvedYouTubeKey].compactMap { $0 }.first(where: Self.validYouTubeKey) }
    private var searchURL: URL? { Self.youtubeSearchURL(name: name, year: year) }

    @MainActor static func youtubeSearchURL(name: String, year: Int?) -> URL? {
        guard AppleViewModels.shared.nativeFeatures().canOpenExternalLibrary(),
              !name.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty else { return nil }
        var url = URLComponents(string: "https://www.youtube.com/results")
        let query = [name, year.map(String.init), "official trailer"].compactMap { $0 }.joined(separator: " ")
        url?.queryItems = [URLQueryItem(name: "search_query", value: query)]
        return url?.url
    }

    var body: some View {
        NavigationStack {
            List {
                ForEach(trailers) { candidate in
                    Button { open(candidate) } label: {
                        HStack(spacing: 12) {
                            Image(systemName: "play.rectangle")
                            VStack(alignment: .leading) {
                                Text(candidate.trailer.title)
                                Text(candidate.server.title).font(.caption).foregroundStyle(.secondary)
                            }
                            Spacer()
                            if openingServer == candidate.id { ProgressView() }
                        }
                    }.disabled(openingServer != nil)
                    if failedServer == candidate.id { AppleUIText("Couldn’t play from this server. Check the connection and selected tracks, then try again.") }
                }
                if let youtubeKey, !trailers.contains(where: { $0.trailer.videoKey == youtubeKey }) {
                    Button { selectedYouTube = YouTubeChoice(id: youtubeKey) } label: {
                        AppleUILabel("Watch on YouTube", systemImage: "play.rectangle.fill")
                    }.accessibilityIdentifier("detail.trailer.youtube")
                }
                if let searchURL {
                    Button { showSearch = true } label: { AppleUILabel("Search YouTube", systemImage: "magnifyingglass") }
                        .accessibilityIdentifier("detail.trailer.search")
                        .sheet(isPresented: $showSearch) { ReplayYouTubeBrowserSheet(url: searchURL, title: "Trailer") }
                }
                if checkingServer || checkingYouTube { ProgressView() }
                else if trailers.isEmpty && youtubeKey == nil && searchURL == nil { AppleUIText("Trailer unavailable") }
            }
            .localizedNavigationTitle("Trailer").navigationBarTitleDisplayMode(.inline)
            .toolbar { ToolbarItem(placement: .cancellationAction) { Button("Close") { dismiss() } } }
        }
        .task {
            let owner = features.owner()
            let result = await loadTrailers()
            guard !Task.isCancelled, owner == features.owner() else { return }
            serverTrailers = result; checkingServer = false
        }
        .task {
            defer { checkingYouTube = false }
            guard let item, youtubeKey == nil else { return }
            resolvedYouTubeKey = try? await features.personalCatalogueTrailer(item: item, language: language)
        }
        .sheet(item: $selectedYouTube) { choice in TrailerPlayerSheet(videoID: choice.id, searchURL: searchURL) }
        .onDisappear { openingTask?.cancel() }
    }

    private static func validYouTubeKey(_ key: String) -> Bool {
        key.range(of: "^[A-Za-z0-9_-]{11}$", options: .regularExpression) != nil
    }

    private func open(_ choice: PhoneServerTrailer) {
        if let key = choice.trailer.videoKey, Self.validYouTubeKey(key) {
            selectedYouTube = YouTubeChoice(id: key); return
        }
        guard AppleFeatureAccess.allowed, openingServer == nil else { return }
        let owner = features.owner()
        openingServer = choice.id; failedServer = nil
        openingTask = Task { @MainActor in
            defer { openingServer = nil }
            let service = AppleViewModels.shared.resolve(name: "ServerLibrary") as! ServerLibrary
            let route = try? await service.playback(provider: choice.server.provider, serverUrl: choice.server.url,
                id: choice.trailer.id, audioId: nil, subtitleId: nil, preferNativeHdr10: true)
            guard !Task.isCancelled, owner == features.owner(), AppleFeatureAccess.allowed else { return }
            guard let route, features.stageServerLibraryPlayback(route: route, expectedOwner: owner) else {
                failedServer = choice.id; return
            }
            playServerTrailer(route)
            dismiss()
        }
    }
}

/// Normal YouTube browsing remains inside Torve, including when no exact video was found.
struct ReplayYouTubeBrowserSheet: View {
    let url: URL
    var title = "YouTube highlights"
    @Environment(\.dismiss) private var dismiss
    var body: some View {
        NavigationStack {
            ReplayYouTubeWebsite(url: url)
                .localizedNavigationTitle(title).navigationBarTitleDisplayMode(.inline)
                .toolbar {
                    ToolbarItem(placement: .cancellationAction) { Button("Back to Torve") { dismiss() } }
                    ToolbarItem(placement: .primaryAction) { Link("Open YouTube", destination: url) }
                }
        }
    }
}
private struct ReplayYouTubeWebsite: UIViewRepresentable {
    let url: URL
    func makeCoordinator() -> Coordinator { Coordinator() }
    func makeUIView(context: Context) -> WKWebView {
        let config = WKWebViewConfiguration()
        config.preferences.isElementFullscreenEnabled = true
        config.allowsInlineMediaPlayback = true
        config.mediaTypesRequiringUserActionForPlayback = []
        let web = WKWebView(frame: .zero, configuration: config)
        web.accessibilityIdentifier = "youtube.website"
        web.navigationDelegate = context.coordinator
        web.uiDelegate = context.coordinator
        web.load(URLRequest(url: url))
        return web
    }
    func updateUIView(_ uiView: WKWebView, context: Context) { }
    static func dismantleUIView(_ web: WKWebView, coordinator: Coordinator) {
        web.stopLoading(); web.loadHTMLString("", baseURL: nil)
        web.navigationDelegate = nil; web.uiDelegate = nil
    }
    final class Coordinator: NSObject, WKNavigationDelegate, WKUIDelegate {
        func webView(_ webView: WKWebView, decidePolicyFor navigationAction: WKNavigationAction,
                     decisionHandler: @escaping (WKNavigationActionPolicy) -> Void) {
            guard let url = navigationAction.request.url, url.scheme == "https", let host = url.host?.lowercased(),
                  host == "youtube.com" || host.hasSuffix(".youtube.com") || host == "youtu.be" ||
                    host == "consent.google.com" || host == "accounts.google.com" else { decisionHandler(.cancel); return }
            // HTTPS pages stay in this web view; app/intent schemes are cancelled above.
            decisionHandler(.allow)
        }
        func webView(_ webView: WKWebView, createWebViewWith configuration: WKWebViewConfiguration,
                     for navigationAction: WKNavigationAction, windowFeatures: WKWindowFeatures) -> WKWebView? {
            if navigationAction.targetFrame == nil { webView.load(navigationAction.request) }
            return nil
        }
    }
}
struct YouTubeTrailer: UIViewRepresentable {
    let videoID: String
    let onEnded: () -> Void
    let onUnavailable: (YouTubePlaybackFailure) -> Void
    let onReady: () -> Void
    let onAutoplayBlocked: () -> Void
    let onPlaying: () -> Void
    func makeCoordinator() -> Coordinator { Coordinator(onEnded: onEnded, onUnavailable: onUnavailable,
        onReady: onReady, onAutoplayBlocked: onAutoplayBlocked, onPlaying: onPlaying) }
    func makeUIView(context: Context) -> WKWebView {
        let config = WKWebViewConfiguration(); config.allowsInlineMediaPlayback = true
        config.preferences.isElementFullscreenEnabled = true
        config.mediaTypesRequiringUserActionForPlayback = []
        config.userContentController.add(context.coordinator, name: "trailer")
        let web = WKWebView(frame: .zero, configuration: config); web.isOpaque = false; web.backgroundColor = .black
        web.navigationDelegate = context.coordinator
        web.accessibilityIdentifier = "youtube.player.\(videoID)"
        #if DEBUG
        AppleScrollPerformanceMetrics.event("youtube.created", id: videoID)
        #endif
        guard let page = YouTubeEmbedDocument(videoID: videoID,
            bundleIdentifier: Bundle.main.bundleIdentifier ?? "com.torve.app") else {
            DispatchQueue.main.async { context.coordinator.failed() }
            return web
        }
        web.loadHTMLString(page.html, baseURL: page.origin)
        return web
    }
    func updateUIView(_ uiView: WKWebView, context: Context) {}
    static func dismantleUIView(_ web: WKWebView, coordinator: Coordinator) {
        #if DEBUG
        AppleScrollPerformanceMetrics.event("youtube.destroyed", id: web.accessibilityIdentifier ?? "")
        #endif
        coordinator.active = false
        web.evaluateJavaScript("if(window.player){player.stopVideo();player.destroy();}")
        web.stopLoading(); web.navigationDelegate = nil
        web.configuration.userContentController.removeScriptMessageHandler(forName: "trailer")
    }
    final class Coordinator: NSObject, WKScriptMessageHandler, WKNavigationDelegate {
        let onEnded: () -> Void
        let onUnavailable: (YouTubePlaybackFailure) -> Void
        let onReady: () -> Void
        let onAutoplayBlocked: () -> Void
        let onPlaying: () -> Void
        var active = true
        init(onEnded: @escaping () -> Void, onUnavailable: @escaping (YouTubePlaybackFailure) -> Void, onReady: @escaping () -> Void,
             onAutoplayBlocked: @escaping () -> Void, onPlaying: @escaping () -> Void) {
            self.onEnded = onEnded; self.onUnavailable = onUnavailable; self.onReady = onReady
            self.onAutoplayBlocked = onAutoplayBlocked; self.onPlaying = onPlaying
        }
        func userContentController(_ userContentController: WKUserContentController, didReceive message: WKScriptMessage) {
            guard active, message.frameInfo.isMainFrame, let body = message.body as? [String: Any] else { return }
            switch body["event"] as? String {
            case "ended": onEnded()
            case "error": failed(YouTubePlaybackFailure(playerError: body["code"] as? Int ?? 0))
            case "ready": onReady()
            case "autoplayBlocked": onAutoplayBlocked()
            case "playing": onPlaying()
            default: break
            }
        }
        func failed(_ failure: YouTubePlaybackFailure = .loadFailed) { if active { onUnavailable(failure) } }
        func webView(_ webView: WKWebView, didFailProvisionalNavigation navigation: WKNavigation!, withError error: Error) {
            if (error as NSError).code != NSURLErrorCancelled { failed() }
        }
        func webView(_ webView: WKWebView, didFail navigation: WKNavigation!, withError error: Error) {
            if (error as NSError).code != NSURLErrorCancelled { failed() }
        }
        func webViewWebContentProcessDidTerminate(_ webView: WKWebView) { failed() }
    }
}
