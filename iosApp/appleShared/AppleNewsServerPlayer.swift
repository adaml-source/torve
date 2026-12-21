import Foundation
import shared

/// The KMP resolver calls this only for a selected NZB. Never send provider
/// credentials to the indexer, the player, or an extension.
final class AppleNewsServerPlayer: NSObject, AppleNewsPlayer, URLSessionTaskDelegate, @unchecked Sendable {
    static let shared = AppleNewsServerPlayer()
    @MainActor private var gateway: NewsVideoGateway?
    @MainActor private var opening: Task<Void, Never>?

    func start(request: NewsPlaybackRequest) {
        Task { @MainActor in
            self.opening?.cancel()
            self.opening = Task { await self.open(request) }
        }
    }

    @MainActor func stop(url: String?) {
        guard let gateway, gateway.address == url else { return }
        gateway.stop()
        self.gateway = nil
    }

    @MainActor private func open(_ request: NewsPlaybackRequest) async {
        let server = request.server
        let owner = request.owner
        let policy = AppleViewModels.shared.familyControls().sessionKey()
        let valid: @MainActor () -> Bool = {
            AppleViewModels.shared.nativeFeatures().owner() == owner &&
                AppleViewModels.shared.familyControls().sessionKey() == policy
        }
        guard request.active, valid(), !Task.isCancelled,
              let port = UInt16(exactly: server.port), port > 0 else { request.finish(result: "connection"); return }
        let login = NewsLogin(host: server.host, port: port, tls: server.tls, user: server.username, password: server.password)
        let pool = NewsPool(login: login, limit: Int(server.connections))
        do {
            let (name, ids) = try await manifest(request.nzbUrl, season: Int(request.season), episode: Int(request.episode))
            guard valid(), request.active, !Task.isCancelled else { throw CancellationError() }
            let video = try await NewsVideo(pool: pool, ids: ids, name: name, parallel: Int(server.connections))
            let adapter = try NewsVideoGateway(video: video, valid: valid)
            let url = try await adapter.start()
            guard valid(), request.active, !Task.isCancelled else { adapter.stop(); throw CancellationError() }
            gateway?.stop()
            gateway = adapter
            request.finish(result: url)
        } catch {
            await pool.stop()
            request.finish(result: (error as? NewsFailure)?.rawValue ?? "connection")
        }
    }

    private func manifest(_ link: String, season: Int, episode: Int) async throws -> (String, [String]) {
        guard let url = URL(string: link), ["https", "http"].contains(url.scheme?.lowercased()),
              url.host != nil, url.user == nil, url.password == nil else { throw NewsFailure.nzb }
        let config = URLSessionConfiguration.ephemeral
        config.urlCache = nil; config.httpCookieStorage = nil; config.urlCredentialStorage = nil
        config.timeoutIntervalForRequest = 15; config.timeoutIntervalForResource = 35
        let client = URLSession(configuration: config, delegate: self, delegateQueue: nil)
        defer { client.invalidateAndCancel() }
        let (bytes, response) = try await client.bytes(from: url)
        let limit = 16 * 1024 * 1024
        guard (response as? HTTPURLResponse)?.statusCode == 200, response.expectedContentLength <= limit else {
            throw NewsFailure.nzb
        }
        var data = Data()
        for try await byte in bytes {
            guard data.count < limit else { throw NewsFailure.nzb }
            data.append(byte)
        }
        return try NewsManifest.select(data, season: season, episode: episode)
    }

    func urlSession(_ session: URLSession, task: URLSessionTask, willPerformHTTPRedirection response: HTTPURLResponse,
                    newRequest request: URLRequest, completionHandler: @escaping (URLRequest?) -> Void) {
        guard let source = task.originalRequest?.url, let target = request.url, source.host == target.host,
              source.scheme == target.scheme, source.port == target.port, target.user == nil, target.password == nil
        else { completionHandler(nil); return }
        completionHandler(request)
    }
}
