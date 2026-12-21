#if DEBUG && os(iOS)
import SwiftUI
import Foundation
import shared

/// Exercises the production wizard and repositories with an isolated local account.
/// Panda HTTP requests are handled in-process, including persisted PATCH updates.
struct ApplePandaSetupReview: View {
    @State private var ready = false
    @State private var failure: String?
    var body: some View {
        Group {
            if ready {
                if ProcessInfo.processInfo.arguments.contains("--torve-sports-review") { AppleSportsReview() }
                else { PandaSetupReviewHome() }
            }
            else if let failure { Text(failure) }
            else { ProgressView("Preparing isolated Panda check") }
        }.task {
            guard !ready else { return }
            do {
                let auth = AppleViewModels.shared.auth()
                if (try await auth.getCurrentUser()) == nil {
                    let result = try await auth.signInViaPairing(accessToken: "native-library-test-only-access",
                        refreshToken: "native-library-test-only-refresh", expiresInSeconds: 3600,
                        userId: "native-local-library-review", email: "native-library@example.invalid",
                        displayName: "Local Panda check", isVerified: true, deviceId: nil)
                    guard result.success else { failure = "Could not prepare the isolated Panda account."; return }
                }
                guard (try await auth.getAuthenticatedUser())?.id == "native-local-library-review" else {
                    failure = "Panda check requires the isolated simulator account."; return
                }
                ready = true
            } catch { failure = "Could not prepare the isolated Panda account." }
        }
    }
}

private struct PandaSetupReviewHome: View {
    @StateObject private var wrapper = PandaSetupViewModelWrapper()
    var body: some View {
        NavigationStack {
            List {
                NavigationLink("Open Panda setup") { PandaSetupScreen() }
                NavigationLink("Open Connection center") { AppleConnectionCenterScreen() }
                Text("Restored indexers: \(wrapper.state.nzbIndexers.filter { $0.type != "none" }.count); keys: \(wrapper.state.nzbIndexers.filter { !$0.apiKey.isEmpty }.count)")
                    .accessibilityIdentifier("pandaReview.restored")
                TimelineView(.periodic(from: .now, by: 1)) { _ in
                    Text("Saved indexers: \(LocalPandaBackendIsolation.savedCount)")
                        .accessibilityIdentifier("pandaReview.saved")
                    Text("Saved providers: \(LocalPandaBackendIsolation.savedProviderCount)")
                        .accessibilityIdentifier("pandaReview.savedProviders")
                }
            }
        }
    }
}

final class LocalPandaBackendIsolation: URLProtocol {
    private static let storageKey = "native-panda-indexer-review"
    private static let lock = NSLock()
    private static var config: [String: Any] {
        guard let data = UserDefaults.standard.data(forKey: storageKey),
              let value = try? JSONSerialization.jsonObject(with: data) as? [String: Any] else { return [:] }
        return value
    }
    static var savedCount: Int {
        lock.lock(); defer { lock.unlock() }
        return (config["nzbIndexers"] as? [[String: Any]])?.count ?? 0
    }
    static var savedProviderCount: Int {
        lock.lock(); defer { lock.unlock() }
        return (config["debridConnections"] as? [[String: Any]])?.count ?? 0
    }
    override class func canInit(with request: URLRequest) -> Bool {
        let hosts = ["panda.torve.app", "api.real-debrid.com", "api.alldebrid.com"]
        return ProcessInfo.processInfo.arguments.contains("--torve-panda-indexer-review") && hosts.contains(request.url?.host ?? "")
    }
    override class func canonicalRequest(for request: URLRequest) -> URLRequest { request }
    override func startLoading() {
        guard let url = request.url else { return }
        Self.lock.lock()
        let result: (Int, [String: Any])
        let method = request.httpMethod ?? "GET"
        if url.host == "api.real-debrid.com" {
            // Reproduce a revoked/invalid token with the provider's real error shape.
            result = (401, ["error": "bad_token", "error_code": 8])
        } else if url.host == "api.alldebrid.com" {
            result = (200, ["status": "success", "data": ["user": ["username": "fixture", "isPremium": true]]])
        } else if url.host != "panda.torve.app" {
            result = (401, ["error": "Invalid fixture credential"])
        } else if method == "POST" && url.path.hasSuffix("/auth/apikey") {
            let key = requestBody()?["api_key"] as? String ?? ""
            result = key.hasPrefix("native-provider-") ? (200, ["valid": true]) : (401, ["error": "Invalid fixture credential"])
        } else if url.path.hasSuffix("/manifest.json") {
            result = (200, ["id": "com.torve.panda", "name": "Local Panda check", "version": "1.0.0",
                "resources": ["stream"], "types": ["movie", "series"], "catalogs": []])
        } else if method == "POST" && url.path == "/api/v1/configs" {
            result = save(create: true)
        } else if method == "PATCH" && url.path == "/api/v1/configs/me" {
            result = save(create: false)
        } else if url.path == "/api/v1/configs/me/secrets" {
            let rows = (Self.config["nzbIndexers"] as? [[String: Any]] ?? []).map { row in
                ["type": row["type"] ?? "", "url": row["url"] ?? "", "api_key": row["apiKey"] ?? ""]
            }
            let providers = (Self.config["debridConnections"] as? [[String: Any]] ?? []).map { row in
                ["provider": row["provider"] ?? "", "api_key": row["apiKey"] ?? "", "enabled": row["enabled"] ?? true]
            }
            result = (200, ["config_id": "native-panda-config", "nzb_indexers": rows,
                "debrid_api_key": Self.config["debridApiKey"] ?? "", "debrid_connections": providers])
        } else if url.path == "/api/v1/configs/me" && !Self.config.isEmpty {
            var redacted = Self.config
            redacted["nzbIndexers"] = (redacted["nzbIndexers"] as? [[String: Any]] ?? []).map { row in
                var value = row; value["apiKey"] = "[redacted]"; return value
            }
            redacted["nzbIndexerApiKey"] = "[redacted]"
            redacted["debridConnections"] = (redacted["debridConnections"] as? [[String: Any]] ?? []).map { row in
                var value = row; value["apiKey"] = "[redacted]"; return value
            }
            if !(redacted["debridApiKey"] as? String ?? "").isEmpty { redacted["debridApiKey"] = "[redacted]" }
            result = (200, ["config_id": "native-panda-config", "config": redacted])
        } else { result = (503, ["error": "Unavailable in isolated Panda check"]) }
        Self.lock.unlock()
        guard let response = HTTPURLResponse(url: url, statusCode: result.0, httpVersion: "HTTP/1.1",
            headerFields: ["Content-Type": "application/json"]),
              let data = try? JSONSerialization.data(withJSONObject: result.1) else { return }
        client?.urlProtocol(self, didReceive: response, cacheStoragePolicy: .notAllowed)
        client?.urlProtocol(self, didLoad: data)
        client?.urlProtocolDidFinishLoading(self)
    }
    private func requestBody() -> [String: Any]? {
        var body = request.httpBody ?? Data()
        if body.isEmpty, let stream = request.httpBodyStream {
            stream.open(); defer { stream.close() }
            var buffer = [UInt8](repeating: 0, count: 4096)
            while stream.hasBytesAvailable {
                let count = stream.read(&buffer, maxLength: 4096)
                if count <= 0 { break }; body.append(contentsOf: buffer.prefix(count))
            }
        }
        return (try? JSONSerialization.jsonObject(with: body)) as? [String: Any]
    }
    private func save(create: Bool) -> (Int, [String: Any]) {
        guard let patch = requestBody() else {
            return (400, ["error": "Missing configuration body"])
        }
        var saved = create ? [:] : Self.config
        for (key, value) in patch where !(value is NSNull) { saved[key] = value }
        guard let data = try? JSONSerialization.data(withJSONObject: saved) else { return (400, ["error": "Invalid configuration"]) }
        UserDefaults.standard.set(data, forKey: Self.storageKey)
        if create { return (200, ["panda_token": "native-panda-manifest", "config_id": "native-panda-config",
            "manifest_url": "https://panda.torve.app/u/native-panda-manifest/manifest.json", "management_token": "native-panda-management"]) }
        return (200, ["config_id": "native-panda-config", "config": saved])
    }
    override func stopLoading() {}
}
#endif
