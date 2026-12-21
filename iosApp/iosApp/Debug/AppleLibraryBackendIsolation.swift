#if DEBUG && os(iOS)
import Foundation
import ObjectiveC

/// Explicitly attach the local protocol to sessions created by the native Ktor
/// engine. Registering a protocol alone did not isolate its existing sessions.
enum AppleLibraryBackendIsolation {
    private static let installation: Void = {
        for (original, replacement) in [
            ("defaultSessionConfiguration", "torveLibraryDefaultConfiguration"),
            ("ephemeralSessionConfiguration", "torveLibraryEphemeralConfiguration")
        ] {
            guard let first = class_getClassMethod(URLSessionConfiguration.self, NSSelectorFromString(original)),
                  let second = class_getClassMethod(URLSessionConfiguration.self, NSSelectorFromString(replacement)) else {
                preconditionFailure("The local backend protocol could not be installed.")
            }
            method_exchangeImplementations(first, second)
        }
        URLProtocol.registerClass(LocalLibraryBackendIsolation.self)
    }()

    static func install() { _ = installation }

    static func configured(_ configuration: URLSessionConfiguration) -> URLSessionConfiguration {
        configuration.protocolClasses = [LocalLibraryBackendIsolation.self] +
            (configuration.protocolClasses ?? []).filter { ObjectIdentifier($0) != ObjectIdentifier(LocalLibraryBackendIsolation.self) }
        return configuration
    }

    static func isConfigured(_ configuration: URLSessionConfiguration) -> Bool {
        configuration.protocolClasses?.contains { ObjectIdentifier($0) == ObjectIdentifier(LocalLibraryBackendIsolation.self) } == true
    }

    static var pairingRequests: Int { LocalLibraryBackendIsolation.pairingRequests }
    static func releaseArtworkFailure() { LocalLibraryBackendIsolation.releaseArtworkFailure() }
}

private extension URLSessionConfiguration {
    @objc class func torveLibraryDefaultConfiguration() -> URLSessionConfiguration {
        AppleLibraryBackendIsolation.configured(torveLibraryDefaultConfiguration())
    }
    @objc class func torveLibraryEphemeralConfiguration() -> URLSessionConfiguration {
        AppleLibraryBackendIsolation.configured(torveLibraryEphemeralConfiguration())
    }
}

private final class LocalLibraryBackendIsolation: URLProtocol {
    private static let lock = NSLock()
    private static var pairingCount = 0
    private static var artworkAttempts: [String: Int] = [:]
    private static var artworkReleased = false
    private static var seasonFailed = false
    static func releaseArtworkFailure() { lock.lock(); artworkReleased = true; lock.unlock() }
    static var pairingRequests: Int { lock.lock(); defer { lock.unlock() }; return pairingCount }

    override class func canInit(with request: URLRequest) -> Bool {
        if ProcessInfo.processInfo.arguments.contains("--torve-season-failure-review"),
           request.url?.host == "api.torve.app", request.url?.path == "/apple-metadata/v1/tv/95480/season/3" {
            lock.lock(); defer { lock.unlock() }
            if !seasonFailed { return true }
        }
        if request.url?.host == "api.torve.app", let path = request.url?.path,
           path.hasPrefix("/apple-metadata/v1/images/") {
            lock.lock(); defer { lock.unlock() }
            if ProcessInfo.processInfo.arguments.contains("--torve-artwork-refresh-review"), !artworkReleased { return true }
            if ProcessInfo.processInfo.arguments.contains("--torve-artwork-recovery-review"),
               (artworkAttempts[path] ?? 0) < 2 { return true }
        }
        // Live metadata is public and carries no simulator account credentials.
        // Continue isolating /me and every account route on the same host.
        if ProcessInfo.processInfo.arguments.contains("--torve-metadata-live-review"),
           request.url?.host?.lowercased() == "api.torve.app",
           request.url?.path.hasPrefix("/apple-metadata/v1/") == true { return false }
        if ProcessInfo.processInfo.arguments.contains(AppleKidsPlaybackReview.flag) {
            let host = request.url?.host?.lowercased() ?? ""
            return host != "127.0.0.1" && host != "localhost"
        }
        return request.url?.host?.lowercased() == "api.torve.app"
    }
    override class func canonicalRequest(for request: URLRequest) -> URLRequest { request }
    private var delayedReview: DispatchWorkItem?
    override func startLoading() {
        if let url = request.url, url.path == "/apple-metadata/v1/tv/95480/season/3" {
            Self.lock.lock(); Self.seasonFailed = true; Self.lock.unlock()
            let response = HTTPURLResponse(url: url, statusCode: 503, httpVersion: "HTTP/1.1", headerFields: ["Content-Type": "application/json"])!
            FileHandle.standardOutput.write(Data("SEASON_REVIEW injected HTTP 503\n".utf8))
            client?.urlProtocol(self, didReceive: response, cacheStoragePolicy: .notAllowed)
            client?.urlProtocol(self, didLoad: Data("{}".utf8)); client?.urlProtocolDidFinishLoading(self); return
        }
        if let url = request.url, url.path.hasPrefix("/apple-metadata/v1/images/") {
            Self.lock.lock()
            let attempt = (Self.artworkAttempts[url.path] ?? 0) + 1
            Self.artworkAttempts[url.path] = attempt
            Self.lock.unlock()
            let status = attempt == 1 ? 429 : 503
            let response = HTTPURLResponse(url: url, statusCode: status, httpVersion: "HTTP/1.1",
                headerFields: ["Content-Type": "application/json", "Retry-After": "2"])!
            FileHandle.standardOutput.write(Data("ARTWORK_REVIEW injected HTTP \(status)\n".utf8))
            client?.urlProtocol(self, didReceive: response, cacheStoragePolicy: .notAllowed)
            client?.urlProtocol(self, didLoad: Data("{}".utf8)); client?.urlProtocolDidFinishLoading(self); return
        }
        if ProcessInfo.processInfo.arguments.contains(AppleKidsPlaybackReview.flag), let url = request.url {
            let (code, headers, data) = AppleKidsPlaybackReview.response(request)
            let response = HTTPURLResponse(url: url, statusCode: code, httpVersion: "HTTP/1.1", headerFields: headers)!
            client?.urlProtocol(self, didReceive: response, cacheStoragePolicy: .notAllowed)
            client?.urlProtocol(self, didLoad: data); client?.urlProtocolDidFinishLoading(self); return
        }
        if ProcessInfo.processInfo.arguments.contains("--torve-metadata-live-review"),
           let url = request.url, url.path == "/auth/refresh" {
            // Large audits outlive the isolated account's access-token lifetime.
            // Exercise its normal refresh path so Family verification remains active.
            let body = "{\"user\":{\"id\":\"native-local-library-review\",\"email\":\"native-library@example.invalid\",\"display_name\":\"Local preferences check\",\"is_verified\":true},\"tokens\":{\"access_token\":\"native-library-test-only-access\",\"refresh_token\":\"native-library-test-only-refresh\",\"expires_in\":900}}"
            let response = HTTPURLResponse(url: url, statusCode: 200, httpVersion: "HTTP/1.1", headerFields: ["Content-Type": "application/json"])!
            FileHandle.standardOutput.write(Data("METADATA_REVIEW isolated session refreshed\n".utf8))
            client?.urlProtocol(self, didReceive: response, cacheStoragePolicy: .notAllowed)
            client?.urlProtocol(self, didLoad: Data(body.utf8)); client?.urlProtocolDidFinishLoading(self); return
        }
        if (ProcessInfo.processInfo.arguments.contains("--torve-queue-review") ||
            ProcessInfo.processInfo.arguments.contains("--torve-channel-navigation-review") ||
            ProcessInfo.processInfo.arguments.contains("--torve-metadata-live-review")),
           let url = request.url, url.path.hasSuffix("/me/family") {
            let account = ProcessInfo.processInfo.arguments.contains("--torve-queue-review")
                ? "native-continue-watching-review" : "native-local-library-review"
            let body = "{\"configuration\":{\"enabled\":false,\"accountId\":\"\(account)\",\"kids\":{},\"version\":1},\"pinRevision\":0}"
            let response = HTTPURLResponse(url: url, statusCode: 200, httpVersion: "HTTP/1.1", headerFields: ["Content-Type": "application/json"])!
            client?.urlProtocol(self, didReceive: response, cacheStoragePolicy: .notAllowed)
            client?.urlProtocol(self, didLoad: Data(body.utf8)); client?.urlProtocolDidFinishLoading(self); return
        }
        if ProcessInfo.processInfo.arguments.contains("--torve-g-discovery-review"), let url = request.url {
            let family = url.path == "/me/family"
            let body = family ? "{\"configuration\":{\"enabled\":false,\"accountId\":\"native-g-depth-review\",\"kids\":{},\"version\":1},\"pinRevision\":0}" : "{\"error\":\"Isolated G profile review has no account backend\"}"
            let deliver = DispatchWorkItem { [weak self] in
                guard let self, let response = HTTPURLResponse(url: url, statusCode: family ? 200 : 503,
                    httpVersion: "HTTP/1.1", headerFields: ["Content-Type": "application/json"]) else { return }
                self.client?.urlProtocol(self, didReceive: response, cacheStoragePolicy: .notAllowed)
                self.client?.urlProtocol(self, didLoad: Data(body.utf8))
                self.client?.urlProtocolDidFinishLoading(self)
            }
            delayedReview = deliver
            DispatchQueue.global().asyncAfter(deadline: .now() + (family ? 1.5 : 0), execute: deliver)
            return
        }
        if ProcessInfo.processInfo.arguments.contains("--torve-onboarding-review"),
           let url = request.url {
            let result = AppleOnboardingBackend.response(path: url.path)
            guard let response = HTTPURLResponse(url: url, statusCode: result.status,
                httpVersion: "HTTP/1.1", headerFields: ["Content-Type": "application/json"]) else { return }
            client?.urlProtocol(self, didReceive: response, cacheStoragePolicy: .notAllowed)
            client?.urlProtocol(self, didLoad: result.data)
            client?.urlProtocolDidFinishLoading(self)
            return
        }
        guard let url = request.url, let response = HTTPURLResponse(url: url, statusCode: 503,
            httpVersion: "HTTP/1.1", headerFields: ["Content-Type": "application/json"]) else { return }
        if url.path == "/me/pairings" {
            Self.lock.lock(); Self.pairingCount += 1; Self.lock.unlock()
        }
        client?.urlProtocol(self, didReceive: response, cacheStoragePolicy: .notAllowed)
        client?.urlProtocol(self, didLoad: Data("{\"error\":\"Local library check has no backend\"}".utf8))
        client?.urlProtocolDidFinishLoading(self)
    }
    override func stopLoading() { delayedReview?.cancel() }
}
#endif
