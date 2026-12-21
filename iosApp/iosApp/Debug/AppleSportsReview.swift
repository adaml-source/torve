#if DEBUG && os(iOS)
import SwiftUI
import Foundation
import shared

/// The production Sports screen and Ktor/Newznab parser with in-process indexer responses.
struct AppleSportsReview: View {
    @StateObject private var wrapper = PandaSetupViewModelWrapper()
    @State private var open = false
    var body: some View {
        NavigationStack {
            List {
                Button("One indexer unavailable") { prepare(allFailed: false) }
                Button("Both indexers unavailable") { prepare(allFailed: true) }
            }
            .navigationDestination(isPresented: $open) {
                AppleLibraryBrowserView(kind: "sports")
                    .toolbar { ToolbarItem(placement: .bottomBar) {
                        Button("Recover indexers") { LocalSportsBackendIsolation.setMode("healthy") }
                    } }
            }
        }.preferredColorScheme(.dark)
    }
    private func prepare(allFailed: Bool) {
        LocalSportsBackendIsolation.setMode(allFailed ? "failed" : "partial")
        while wrapper.state.nzbIndexers.count > 1 { wrapper.removeIndexer(wrapper.state.nzbIndexers.count - 1) }
        wrapper.setIndexerType(0, "scenenzbs")
        wrapper.setIndexerUrl(0, "")
        wrapper.setIndexerApiKey(0, "sports-review-first")
        wrapper.addIndexer()
        wrapper.setIndexerType(1, "custom")
        wrapper.setIndexerUrl(1, "https://videothek.io/api")
        wrapper.setIndexerApiKey(1, "sports-review-second")
        open = true
    }
}

final class LocalSportsBackendIsolation: URLProtocol {
    private static let lock = NSLock()
    private static var mode = "partial"
    static func setMode(_ value: String) { lock.lock(); mode = value; lock.unlock() }
    override class func canInit(with request: URLRequest) -> Bool {
        ProcessInfo.processInfo.arguments.contains("--torve-sports-review") &&
            ["treasure-maps.com", "videothek.io"].contains(request.url?.host ?? "")
    }
    override class func canonicalRequest(for request: URLRequest) -> URLRequest { request }
    override func startLoading() {
        guard let url = request.url else { return }
        Self.lock.lock(); let mode = Self.mode; Self.lock.unlock()
        let denied = mode == "failed" || (mode == "partial" && url.host == "videothek.io")
        let offset = URLComponents(url: url, resolvingAgainstBaseURL: false)?.queryItems?.first { $0.name == "offset" }?.value
        let formatter = DateFormatter(); formatter.dateFormat = "yyyy.MM.dd"; formatter.timeZone = TimeZone(secondsFromGMT: 0)
        let date = formatter.string(from: Date())
        let titles = url.host == "treasure-maps.com" ? [
            "NBA.\(date).Lakers.vs.Celtics.1080p", "NBA.2K27.PS5", "Basketball.Wives.S01E01",
            "F1.The.Movie.2025", "NBA.Documentary.\(date)", "Inside.the.NBA.\(date)"
        ] : ["UFC.\(date).Main.Card.1080p"]
        let items = titles.enumerated().map { index, title in
            "<item><title>\(title)</title><guid>\(index)</guid><link>https://\(url.host ?? "fixture.invalid")/fixture/\(index)</link><newznab:attr name=\"category\" value=\"5060\"/></item>"
        }.joined()
        let body = denied ? "Indexer's fixture quota reached" : "<rss xmlns:newznab=\"https://newznab.com/DTD/2010/feeds/attributes/\"><channel>\(offset == "0" ? items : "")</channel></rss>"
        guard let response = HTTPURLResponse(url: url, statusCode: denied ? 429 : 200, httpVersion: "HTTP/1.1",
            headerFields: ["Content-Type": "application/xml"]) else { return }
        client?.urlProtocol(self, didReceive: response, cacheStoragePolicy: .notAllowed)
        client?.urlProtocol(self, didLoad: Data(body.utf8)); client?.urlProtocolDidFinishLoading(self)
    }
    override func stopLoading() {}
}
#endif
