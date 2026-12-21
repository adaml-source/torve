import Foundation
import Network

/// A session-only loopback adapter for sources requiring HTTP headers. Both players use
/// ordinary URLs; credentials stay in memory and are removed when the upstream origin changes.
@MainActor final class ApplePlaybackHTTPRelay {
    private struct Route { let url: URL; let headers: [String: String] }
    private let prefix = UUID().uuidString
    private let queue = DispatchQueue(label: "com.torve.playback.http")
    private var listener: NWListener?
    private var routes: [String: Route] = [:]
    private var routeKeys: [URL: String] = [:]
    private var connections: [UUID: NWConnection] = [:]
    private var tasks: [UUID: Task<Void, Never>] = [:]
    private var ready: CheckedContinuation<UInt16, Error>?
    private var port: UInt16?
    private var stopped = false
    private var inspectionByteLimit: Int?
    private var inspectionBytes = 0
    private var inspectionRequests = 0
    func start(url: URL, headers: [String: String], inspectionByteLimit: Int? = nil) async throws -> URL {
        self.inspectionByteLimit = inspectionByteLimit
        guard !stopped, ["http", "https"].contains(url.scheme?.lowercased() ?? "") else { throw URLError(.badURL) }
        let parameters = NWParameters.tcp
        parameters.requiredLocalEndpoint = .hostPort(host: "127.0.0.1", port: .any)
        let service = try NWListener(using: parameters)
        listener = service
        service.newConnectionHandler = { [weak self] connection in
            Task { @MainActor in self?.accept(connection) }
        }
        let assigned: UInt16 = try await withCheckedThrowingContinuation { continuation in
            ready = continuation
            service.stateUpdateHandler = { [weak self, weak service] state in
                Task { @MainActor in
                    guard let self, let continuation = self.ready else { return }
                    switch state {
                    case .ready:
                        self.ready = nil
                        if let port = service?.port?.rawValue { continuation.resume(returning: port) }
                        else { continuation.resume(throwing: URLError(.cannotConnectToHost)) }
                    case .failed(let error): self.ready = nil; continuation.resume(throwing: error)
                    case .cancelled: self.ready = nil; continuation.resume(throwing: CancellationError())
                    default: break
                    }
                }
            }
            service.start(queue: queue)
        }
        guard !stopped else { throw CancellationError() }
        port = assigned
        return try route(url, headers: headers)
    }
    func addFallback(_ url: URL, for source: URL, headers: [String: String]) throws -> URL {
        guard PlaybackRedirectDelegate.sameOrigin(url, source) else { throw URLError(.badURL) }
        return try route(url, headers: headers)
    }
    func stop() {
        stopped = true
        listener?.cancel(); listener = nil
        if let ready { self.ready = nil; ready.resume(throwing: CancellationError()) }
        tasks.values.forEach { $0.cancel() }; tasks.removeAll()
        connections.values.forEach { $0.cancel() }; connections.removeAll()
        routes.removeAll(); routeKeys.removeAll()
    }
    private func route(_ url: URL, headers: [String: String]) throws -> URL {
        guard let port, !stopped, routes.count < 8192 || routeKeys[url] != nil else { throw URLError(.dataLengthExceedsMaximum) }
        let key = routeKeys[url] ?? UUID().uuidString + (url.pathExtension.isEmpty ? "" : "." + url.pathExtension)
        let safe = headers.filter { !$0.key.contains(where: { $0 == "\r" || $0 == "\n" }) && !$0.value.contains(where: { $0 == "\r" || $0 == "\n" }) }
        routeKeys[url] = key; routes[key] = Route(url: url, headers: safe)
        guard let address = URL(string: "http://127.0.0.1:\(port)/\(prefix)/\(key)") else { throw URLError(.badURL) }
        return address
    }
    private func accept(_ connection: NWConnection) {
        guard !stopped else { connection.cancel(); return }
        if let limit = inspectionByteLimit {
            guard inspectionBytes < limit, inspectionRequests < 16 else { connection.cancel(); return }
            inspectionRequests += 1
        }
        let id = UUID(); connections[id] = connection
        connection.start(queue: queue)
        tasks[id] = Task { [weak self] in
            guard let self else { connection.cancel(); return }
            defer { connection.cancel(); self.connections[id] = nil; self.tasks[id] = nil }
            var sentHeaders = false
            do {
                var input = Data()
                while input.range(of: Data("\r\n\r\n".utf8)) == nil {
                    let chunk = try await receive(connection)
                    guard !chunk.isEmpty, input.count + chunk.count <= 32768 else { throw URLError(.badServerResponse) }
                    input.append(chunk)
                }
                guard let text = String(data: input, encoding: .utf8) else { throw URLError(.badServerResponse) }
                let lines = text.components(separatedBy: "\r\n")
                let parts = lines[0].split(separator: " ")
                guard parts.count == 3, ["GET", "HEAD"].contains(String(parts[0])),
                      String(parts[1]).hasPrefix("/\(prefix)/"),
                      let target = routes[String(parts[1]).dropFirst(prefix.count + 2).description] else {
                    try await send(Data("HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".utf8), to: connection)
                    return
                }
                var request = URLRequest(url: target.url)
                request.httpMethod = String(parts[0])
                target.headers.forEach { request.setValue($0.value, forHTTPHeaderField: $0.key) }
                request.setValue("identity", forHTTPHeaderField: "Accept-Encoding")
                for line in lines.dropFirst() {
                    guard let colon = line.firstIndex(of: ":") else { continue }
                    let name = line[..<colon].lowercased()
                    if ["range", "if-range"].contains(name) {
                        request.setValue(line[line.index(after: colon)...].trimmingCharacters(in: .whitespaces), forHTTPHeaderField: String(line[..<colon]))
                    }
                }
                // Deliver URLSession's data chunks with backpressure. Iterating AsyncBytes
                // byte by byte on the UI actor cannot keep up with high-bitrate server files.
                let transfer = PlaybackHTTPTransfer(request: request)
                defer { transfer.cancel() }
                let http = try await transfer.response()
                let contentType = http.value(forHTTPHeaderField: "Content-Type") ?? "application/octet-stream"
                let manifest = request.httpMethod == "GET" && (200..<300).contains(http.statusCode) &&
                    (target.url.pathExtension.lowercased() == "m3u8" || contentType.lowercased().contains("mpegurl"))
                if manifest {
                    var data = Data()
                    while let chunk = try await transfer.next() {
                        try accountInspectionBytes(chunk.count)
                        guard data.count + chunk.count <= 1024 * 1024 else { throw URLError(.dataLengthExceedsMaximum) }
                        data.append(chunk)
                    }
                    guard let playlist = String(data: data, encoding: .utf8) else { throw URLError(.cannotDecodeContentData) }
                    let base = http.url ?? target.url
                    let rewritten = try rewrite(playlist, base: base,
                        headers: PlaybackRedirectDelegate.sameOrigin(base, target.url) ? target.headers : [:])
                    let body = Data(rewritten.utf8)
                    try await send(responseHead(http, type: contentType, length: body.count), to: connection); sentHeaders = true
                    try await send(body, to: connection)
                } else {
                    let length = http.value(forHTTPHeaderField: "Content-Length").flatMap(Int.init)
                    try await send(responseHead(http, type: contentType, length: length), to: connection); sentHeaders = true
                    if request.httpMethod == "GET" {
                        while let chunk = try await transfer.next() {
                            try accountInspectionBytes(chunk.count)
                            try await send(chunk, to: connection)
                        }
                    }
                }
            } catch {
                if !sentHeaders && !Task.isCancelled {
                    try? await send(Data("HTTP/1.1 502 Bad Gateway\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".utf8), to: connection)
                }
            }
        }
    }
    private func responseHead(_ response: HTTPURLResponse, type: String, length: Int?) -> Data {
        var text = "HTTP/1.1 \(response.statusCode) \(HTTPURLResponse.localizedString(forStatusCode: response.statusCode))\r\nContent-Type: \(type)\r\nCache-Control: no-store\r\nConnection: close\r\n"
        if let length { text += "Content-Length: \(length)\r\n" }
        for name in ["Accept-Ranges", "Content-Range"] {
            if let value = response.value(forHTTPHeaderField: name) { text += "\(name): \(value)\r\n" }
        }
        return Data((text + "\r\n").utf8)
    }
    private func accountInspectionBytes(_ count: Int) throws {
        guard let limit = inspectionByteLimit else { return }
        inspectionBytes += count
        guard inspectionBytes <= limit else { throw URLError(.dataLengthExceedsMaximum) }
    }
    private func rewrite(_ playlist: String, base: URL, headers: [String: String]) throws -> String {
        let expression = try NSRegularExpression(pattern: "URI=\"([^\"]+)\"")
        func translated(_ text: String) throws -> String {
            guard let url = URL(string: text, relativeTo: base)?.absoluteURL, ["http", "https"].contains(url.scheme?.lowercased() ?? "") else { throw URLError(.badURL) }
            return try route(url, headers: PlaybackRedirectDelegate.sameOrigin(url, base) ? headers : [:]).absoluteString
        }
        return try playlist.components(separatedBy: "\n").map { line in
            let trimmed = line.trimmingCharacters(in: .whitespacesAndNewlines)
            if trimmed.isEmpty { return line }
            if !trimmed.hasPrefix("#") { return try translated(trimmed) }
            var result = line
            for match in expression.matches(in: line, range: NSRange(line.startIndex..., in: line)).reversed() {
                guard let value = Range(match.range(at: 1), in: line), let range = Range(match.range(at: 1), in: result) else { continue }
                result.replaceSubrange(range, with: try translated(String(line[value])))
            }
            return result
        }.joined(separator: "\n")
    }
    private func receive(_ connection: NWConnection) async throws -> Data {
        try await withCheckedThrowingContinuation { continuation in
            connection.receive(minimumIncompleteLength: 1, maximumLength: 8192) { data, _, _, error in
                if let error { continuation.resume(throwing: error) } else { continuation.resume(returning: data ?? Data()) }
            }
        }
    }
    private func send(_ data: Data, to connection: NWConnection) async throws {
        try await withCheckedThrowingContinuation { (continuation: CheckedContinuation<Void, Error>) in
            connection.send(content: data, completion: .contentProcessed { error in
                if let error { continuation.resume(throwing: error) } else { continuation.resume() }
            })
        }
    }
}

private class PlaybackRedirectDelegate: NSObject, URLSessionTaskDelegate {
    static func sameOrigin(_ lhs: URL, _ rhs: URL) -> Bool {
        lhs.scheme?.lowercased() == rhs.scheme?.lowercased() && lhs.host?.lowercased() == rhs.host?.lowercased() &&
            (lhs.port ?? (lhs.scheme == "https" ? 443 : 80)) == (rhs.port ?? (rhs.scheme == "https" ? 443 : 80))
    }
    func urlSession(_ session: URLSession, task: URLSessionTask, willPerformHTTPRedirection response: HTTPURLResponse,
                    newRequest request: URLRequest, completionHandler: @escaping (URLRequest?) -> Void) {
        var redirected = request
        if let source = task.originalRequest?.url, let target = request.url, !Self.sameOrigin(source, target) {
            for header in task.originalRequest?.allHTTPHeaderFields?.keys ?? Dictionary<String, String>().keys {
                if !["range", "accept-encoding", "user-agent"].contains(header.lowercased()) { redirected.setValue(nil, forHTTPHeaderField: header) }
            }
            redirected.setValue(nil, forHTTPHeaderField: "Authorization"); redirected.setValue(nil, forHTTPHeaderField: "Cookie")
        }
        completionHandler(redirected)
    }
}

/// A single upstream request. Bound the background delegate queue itself: suspending
/// a URLSession task does not discard data callbacks that have already been queued.
/// The main actor never waits on this condition; it drains chunks asynchronously.
private final class PlaybackHTTPTransfer: PlaybackRedirectDelegate, URLSessionDataDelegate {
    private enum Completion { case finished; case failure(Error) }
    private let lock = NSCondition()
    private var session: URLSession!
    private var task: URLSessionDataTask!
    private var started = false
    private var chunks: [Data] = []
    private var bufferedBytes = 0
    private var httpResponse: HTTPURLResponse?
    private var completion: Completion?
    private var responseWaiter: CheckedContinuation<HTTPURLResponse, Error>?
    private var bodyWaiter: CheckedContinuation<Data?, Error>?
    private let highWater = 256 * 1024

    init(request: URLRequest) {
        super.init()
        let configuration = URLSessionConfiguration.ephemeral
        // Ephemeral sessions still have a private in-memory URLCache. Cacheable
        // streams without a known length can accumulate the entire replay there,
        // even while our delegate queue applies backpressure to the decoder.
        configuration.urlCache = nil
        configuration.requestCachePolicy = .reloadIgnoringLocalCacheData
        configuration.timeoutIntervalForRequest = 25
        configuration.timeoutIntervalForResource = 24 * 60 * 60
        configuration.httpCookieStorage = nil
        let queue = OperationQueue()
        queue.name = "com.torve.playback.upstream"
        queue.maxConcurrentOperationCount = 1
        session = URLSession(configuration: configuration, delegate: self, delegateQueue: queue)
        task = session.dataTask(with: request)
        task.prefersIncrementalDelivery = true
    }

    func response() async throws -> HTTPURLResponse {
        try await withTaskCancellationHandler(operation: {
            try await withCheckedThrowingContinuation { continuation in
                lock.lock()
                if let response = httpResponse {
                    lock.unlock(); continuation.resume(returning: response)
                } else if let completion {
                    lock.unlock()
                    switch completion {
                    case .failure(let error): continuation.resume(throwing: error)
                    case .finished: continuation.resume(throwing: URLError(.badServerResponse))
                    }
                } else {
                    responseWaiter = continuation
                    if !started { started = true; task.resume() }
                    lock.unlock()
                }
            }
        }, onCancel: { self.cancel() })
    }

    func next() async throws -> Data? {
        try await withTaskCancellationHandler(operation: {
            try await withCheckedThrowingContinuation { continuation in
                lock.lock()
                if !chunks.isEmpty {
                    let data = chunks.removeFirst()
                    bufferedBytes -= data.count
                    lock.broadcast()
                    lock.unlock(); continuation.resume(returning: data)
                } else if let completion {
                    lock.unlock()
                    switch completion {
                    case .failure(let error): continuation.resume(throwing: error)
                    case .finished: continuation.resume(returning: nil)
                    }
                } else {
                    bodyWaiter = continuation
                    lock.unlock()
                }
            }
        }, onCancel: { self.cancel() })
    }

    func cancel() {
        lock.lock()
        completion = .failure(CancellationError())
        chunks.removeAll(); bufferedBytes = 0
        let response = responseWaiter; responseWaiter = nil
        let body = bodyWaiter; bodyWaiter = nil
        lock.broadcast(); lock.unlock()
        response?.resume(throwing: CancellationError())
        body?.resume(throwing: CancellationError())
        task.cancel(); session.invalidateAndCancel()
    }

    func urlSession(_ session: URLSession, dataTask: URLSessionDataTask,
                    didReceive response: URLResponse,
                    completionHandler: @escaping (URLSession.ResponseDisposition) -> Void) {
        guard let http = response as? HTTPURLResponse else {
            finish(error: URLError(.badServerResponse)); completionHandler(.cancel); return
        }
        lock.lock()
        guard completion == nil else { lock.unlock(); completionHandler(.cancel); return }
        httpResponse = http
        let waiter = responseWaiter; responseWaiter = nil
        lock.unlock()
        waiter?.resume(returning: http)
        completionHandler(.allow)
    }

    func urlSession(_ session: URLSession, dataTask: URLSessionDataTask, didReceive data: Data) {
        guard !data.isEmpty else { return }
        lock.lock()
        // This runs only on our serial URLSession delegate worker. Waiting here
        // propagates the decoder's pace upstream instead of retaining a replay
        // in `chunks`. Cancellation wakes the worker even if the decoder left.
        while completion == nil && bufferedBytes >= highWater { lock.wait() }
        guard completion == nil else { lock.unlock(); return }
        if let waiter = bodyWaiter {
            bodyWaiter = nil
            lock.unlock(); waiter.resume(returning: data)
        } else {
            chunks.append(data); bufferedBytes += data.count
            lock.unlock()
        }
    }

    func urlSession(_ session: URLSession, task: URLSessionTask, didCompleteWithError error: Error?) {
        finish(error: error)
        session.finishTasksAndInvalidate()
    }

    func urlSession(_ session: URLSession, dataTask: URLSessionDataTask,
                    willCacheResponse proposedResponse: CachedURLResponse,
                    completionHandler: @escaping (CachedURLResponse?) -> Void) {
        completionHandler(nil)
    }

    private func finish(error: Error?) {
        lock.lock()
        guard completion == nil else { lock.unlock(); return }
        if let error { completion = .failure(error) }
        else { completion = .finished }
        let response = responseWaiter; responseWaiter = nil
        let body = bodyWaiter; bodyWaiter = nil
        lock.broadcast(); lock.unlock()
        response?.resume(throwing: error ?? URLError(.badServerResponse))
        if let error { body?.resume(throwing: error) } else { body?.resume(returning: nil) }
    }
}
