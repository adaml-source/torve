import Foundation

/// A profile-local switch. Missing values enable scanning without changing playback preferences.
enum AppleSourceAudioScanningPreference {
    static func key(owner: String) -> String { "torve.sourceAudioScanning.v1.\(owner)" }
    static func enabled(owner: String, defaults: UserDefaults = .standard) -> Bool {
        (defaults.object(forKey: key(owner: owner)) as? Bool) ?? true
    }
    static func setEnabled(_ enabled: Bool, owner: String, defaults: UserDefaults = .standard) {
        defaults.set(enabled, forKey: key(owner: owner))
    }
}

/// Resolve a cached addon once, accepting headers only. The parser reads the final file,
/// so its separate range requests do not repeatedly submit the addon resolver.
final class AppleSourceInspectionRequest: NSObject, URLSessionDataDelegate, @unchecked Sendable {
    enum Failure: Error { case unavailable, rateLimited }
    private let lock = NSLock()
    private var continuation: CheckedContinuation<URL, Error>?
    private var session: URLSession?
    private var task: URLSessionDataTask?
    private var finished = false
    private var redirects = 0
    private let configuration: URLSessionConfiguration
    init(configuration: URLSessionConfiguration = .ephemeral) { self.configuration = configuration }

    static func isVideoTarget(_ url: URL) -> Bool {
        let path = url.path.lowercased()
        let query = URLComponents(url: url, resolvingAgainstBaseURL: false)?.queryItems ?? []
        return ["http", "https"].contains(url.scheme?.lowercased() ?? "") && url.host != nil &&
            url.host?.lowercased() != "slate.elfhosted.com" && !path.contains("/static/") &&
            !path.contains("/getnzb/") && !["nzb", "torrent"].contains(url.pathExtension.lowercased()) &&
            !query.contains { $0.name.lowercased() == "t" && $0.value?.lowercased() == "get" }
    }

    func resolve(url: URL, headers: [String: String]) async throws -> URL {
        guard Self.isVideoTarget(url) else { throw Failure.unavailable }
        return try await withTaskCancellationHandler(operation: {
            try Task.checkCancellation()
            return try await withCheckedThrowingContinuation { continuation in
                lock.lock()
                guard !finished else { lock.unlock(); continuation.resume(throwing: CancellationError()); return }
                self.continuation = continuation
                var request = URLRequest(url: url)
                headers.forEach { request.setValue($0.value, forHTTPHeaderField: $0.key) }
                request.setValue("bytes=0-0", forHTTPHeaderField: "Range")
                request.setValue("identity", forHTTPHeaderField: "Accept-Encoding")
                request.timeoutInterval = 8
                configuration.timeoutIntervalForRequest = 8
                configuration.timeoutIntervalForResource = 10
                configuration.httpCookieStorage = nil
                configuration.urlCache = nil
                let session = URLSession(configuration: configuration, delegate: self, delegateQueue: nil)
                self.session = session
                let task = session.dataTask(with: request); self.task = task
                lock.unlock()
                task.resume()
            }
        }, onCancel: { self.finish(.failure(CancellationError())) })
    }

    private func finish(_ result: Result<URL, Error>) {
        lock.lock()
        guard !finished else { lock.unlock(); return }
        finished = true
        let continuation = self.continuation; self.continuation = nil
        let task = self.task; self.task = nil
        let session = self.session; self.session = nil
        lock.unlock()
        task?.cancel(); session?.invalidateAndCancel()
        continuation?.resume(with: result)
    }

    func urlSession(_ session: URLSession, dataTask: URLSessionDataTask, didReceive response: URLResponse,
                    completionHandler: @escaping (URLSession.ResponseDisposition) -> Void) {
        defer { completionHandler(.cancel) } // No body, even if Range is ignored.
        guard let http = response as? HTTPURLResponse, let url = http.url else {
            finish(.failure(Failure.unavailable)); return
        }
        if http.statusCode == 429 { finish(.failure(Failure.rateLimited)); return }
        let type = (http.value(forHTTPHeaderField: "Content-Type") ?? "").lowercased()
        guard (200..<300).contains(http.statusCode), Self.isVideoTarget(url),
              !type.contains("json"), !type.contains("html"), !type.contains("nzb"),
              !type.contains("bittorrent") else { finish(.failure(Failure.unavailable)); return }
        finish(.success(url))
    }

    func urlSession(_ session: URLSession, task: URLSessionTask, willPerformHTTPRedirection response: HTTPURLResponse,
                    newRequest request: URLRequest, completionHandler: @escaping (URLRequest?) -> Void) {
        lock.lock(); redirects += 1; let allowed = !finished && redirects <= 4; lock.unlock()
        guard allowed, let target = request.url, Self.isVideoTarget(target) else {
            completionHandler(nil)
            let rateLimited = request.url.map { url in
                url.host == "slate.elfhosted.com" &&
                    URLComponents(url: url, resolvingAgainstBaseURL: false)?.queryItems?
                        .contains { $0.name == "title" && $0.value?.lowercased() == "too many requests" } == true
            } ?? false
            finish(.failure(rateLimited ? Failure.rateLimited : Failure.unavailable)); return
        }
        var redirected = request
        if let source = task.originalRequest?.url,
           source.scheme?.lowercased() != target.scheme?.lowercased() ||
           source.host?.lowercased() != target.host?.lowercased() || source.port != target.port {
            for name in task.originalRequest?.allHTTPHeaderFields?.keys ?? Dictionary<String, String>().keys {
                if !["range", "accept-encoding", "user-agent"].contains(name.lowercased()) {
                    redirected.setValue(nil, forHTTPHeaderField: name)
                }
            }
            redirected.setValue(nil, forHTTPHeaderField: "Authorization")
            redirected.setValue(nil, forHTTPHeaderField: "Cookie")
        }
        completionHandler(redirected)
    }

    func urlSession(_ session: URLSession, task: URLSessionTask, didCompleteWithError error: Error?) {
        if let error { finish(.failure(error)) }
    }
}
