import Foundation
import Network

struct NewsLogin: Sendable {
    let host: String
    let port: UInt16
    let tls: Bool
    let user: String
    let password: String
}

final class NewsSocket: @unchecked Sendable {
    private static let queue = DispatchQueue(label: "app.torve.news.network", attributes: .concurrent)
    private let connection: NWConnection
    private var buffer = Data()

    init(_ connection: NWConnection) {
        self.connection = connection
        connection.start(queue: Self.queue)
    }

    deinit { close() }
    func close() { connection.cancel() }

    private func deadline() -> DispatchWorkItem {
        let timer = DispatchWorkItem { [weak self] in self?.close() }
        Self.queue.asyncAfter(deadline: .now() + 25, execute: timer)
        return timer
    }

    func write(_ bytes: Data) async throws {
        let timer = deadline()
        defer { timer.cancel() }
        try await withCheckedThrowingContinuation { (reply: CheckedContinuation<Void, Error>) in
            connection.send(content: bytes, completion: .contentProcessed { error in
                if let error { reply.resume(throwing: error) } else { reply.resume() }
            })
        }
    }

    func read(until marker: String, limit: Int) async throws -> Data {
        let timer = deadline()
        defer { timer.cancel() }
        let terminator = Data(marker.utf8)
        var from = buffer.startIndex
        // One TCP read can contain both the short status and most of the article.
        // Apply the bound to this frame, leaving subsequent frames buffered.
        while true {
            if let range = buffer.range(of: terminator, in: from..<buffer.endIndex) {
                guard range.lowerBound - buffer.startIndex <= limit else { throw NewsFailure.invalid }
                let result = Data(buffer[..<range.lowerBound])
                buffer = Data(buffer[range.upperBound...])
                return result
            }
            guard buffer.count < limit + terminator.count else { throw NewsFailure.invalid }
            from = max(buffer.startIndex, buffer.endIndex - terminator.count + 1)
            let bytes: Data = try await withCheckedThrowingContinuation { reply in
                connection.receive(minimumIncompleteLength: 1, maximumLength: 128 * 1024) { data, _, _, error in
                    if let data, !data.isEmpty { reply.resume(returning: data) }
                    else { reply.resume(throwing: error ?? NWError.posix(.ECONNRESET)) }
                }
            }
            buffer.append(bytes)
        }
    }

    private func status(_ command: String? = nil) async throws -> Int {
        if let command { try await write(Data((command + "\r\n").utf8)) }
        let line = try await read(until: "\r\n", limit: 2048)
        return Int(String(decoding: line.prefix(3), as: UTF8.self)) ?? 0
    }

    static func connect(_ login: NewsLogin) async throws -> NewsSocket {
        guard !login.host.isEmpty, let port = NWEndpoint.Port(rawValue: login.port), login.port > 0 else {
            throw NewsFailure.connection
        }
        guard !login.user.isEmpty, !login.password.isEmpty,
              [login.user, login.password].allSatisfy({ $0.utf8.count <= 490 && $0.rangeOfCharacter(from: .controlCharacters) == nil })
        else { throw NewsFailure.login }
        let socket = NewsSocket(NWConnection(host: NWEndpoint.Host(login.host), port: port,
                                             using: login.tls ? .tls : .tcp))
        guard [200, 201].contains(try await socket.status()) else { throw NewsFailure.connection }
        let challenge = try await socket.status("AUTHINFO USER " + login.user)
        if challenge == 381 {
            guard try await socket.status("AUTHINFO PASS " + login.password) == 281 else { throw NewsFailure.login }
        } else if challenge != 281 { throw NewsFailure.login }
        return socket
    }

    func article(_ id: String) async throws -> NewsArticle {
        let code = try await status("BODY <" + id + ">")
        if code == 430 || code == 423 { throw NewsFailure.missing }
        if code == 480 || code == 481 { throw NewsFailure.login }
        guard code == 222 else { throw NewsFailure.connection }
        var body = try await read(until: "\r\n.\r\n", limit: 12 * 1024 * 1024)
        body.append(contentsOf: [13, 10])
        return try NewsArticle.decode(body)
    }
}

/// A bounded set of persistent connections, one command at a time per connection.
actor NewsPool {
    private let login: NewsLogin
    private let limit: Int
    private var open = 0
    private var idle: [NewsSocket] = []
    private var waiters: [CheckedContinuation<Void, Never>] = []
    private var stopped = false

    init(login: NewsLogin, limit: Int) { self.login = login; self.limit = min(6, max(1, limit)) }

    func stop() {
        stopped = true
        for socket in idle { socket.close() }
        idle.removeAll()
        for waiter in waiters { waiter.resume() }
        waiters.removeAll()
    }

    func load(_ id: String) async throws -> NewsArticle {
        while !stopped && idle.isEmpty && open >= limit {
            await withCheckedContinuation { waiters.append($0) }
        }
        if stopped || Task.isCancelled { throw CancellationError() }
        defer { if !waiters.isEmpty { waiters.removeFirst().resume() } }
        let existing = idle.popLast()
        if existing == nil { open += 1 }
        var socket = existing
        do {
            if socket == nil { socket = try await NewsSocket.connect(login) }
            guard let active = socket, !stopped else { throw CancellationError() }
            let article = try await active.article(id)
            guard !stopped else { throw CancellationError() }
            idle.append(active)
            return article
        } catch {
            socket?.close(); open -= 1
            if let failure = error as? NewsFailure { throw failure }
            if stopped || Task.isCancelled { throw CancellationError() }
            // The server may have closed a connection while the viewer paused.
            if existing != nil { return try await load(id) }
            throw NewsFailure.connection
        }
    }
}

/// Bound memory regardless of video length. The reader can seek to the tail
/// (e.g. MP4 moov atom) without retrieving the entire video first.
actor NewsVideo {
    let pool: NewsPool
    let ids: [String]
    let name: String
    let length: Int
    private let stride: Int
    private let ahead: Int
    private var pending: [Int: Task<NewsArticle, Error>] = [:]
    private var recent: [Int: NewsArticle] = [:]
    private var order: [Int] = []
    private var bytes = 0
    private var closed = false

    init(pool: NewsPool, ids: [String], name: String, parallel: Int) async throws {
        guard let id = ids.first else { throw NewsFailure.nzb }
        let first = try await pool.load(id)
        guard first.offset == 0, first.total >= first.data.count else { throw NewsFailure.invalid }
        self.pool = pool; self.ids = ids; self.name = name
        length = first.total; stride = first.data.count; ahead = min(4, max(0, parallel - 1))
        recent[0] = first; order = [0]; bytes = first.data.count
    }

    func stop() async {
        closed = true
        for task in pending.values { task.cancel() }
        pending.removeAll(); recent.removeAll(); order.removeAll()
        await pool.stop()
    }

    private func block(_ index: Int) async throws -> NewsArticle {
        if closed { throw CancellationError() }
        if let hit = recent[index] { return hit }
        let task: Task<NewsArticle, Error>
        if let work = pending[index] { task = work }
        else {
            let id = ids[index]
            task = Task { [pool] in try await pool.load(id) }
            pending[index] = task
        }
        defer { pending[index] = nil }
        let part = try await task.value
        guard !closed, part.total == length else { throw NewsFailure.invalid }
        if recent[index] == nil {
            recent[index] = part; bytes += part.data.count; order.append(index)
            while bytes > 24 * 1024 * 1024 && order.count > 1 {
                bytes -= recent.removeValue(forKey: order.removeFirst())?.data.count ?? 0
            }
        }
        return part
    }

    func read(at offset: Int, through end: Int) async throws -> Data {
        guard offset >= 0, offset <= end, end < length else { throw NewsFailure.invalid }
        var lower = 0, upper = ids.count - 1
        var index = min(offset / stride, upper)
        while lower <= upper {
            let part = try await block(index)
            if offset < part.offset { upper = index - 1 }
            else if offset >= part.offset + part.data.count { lower = index + 1 }
            else {
                if end >= part.offset + part.data.count && pending.count < ahead {
                    for next in (index + 1)..<min(index + 1 + ahead, ids.count) where recent[next] == nil && pending[next] == nil {
                        Task { _ = try? await self.block(next) }
                    }
                }
                let start = offset - part.offset
                return part.data.subdata(in: start..<min(end - part.offset + 1, part.data.count))
            }
            index = (lower + upper) / 2
        }
        throw NewsFailure.missing
    }
}
