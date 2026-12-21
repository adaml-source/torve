import Foundation
import Network

/// Device-only HTTP range adapter for AVPlayer and VLC. Each session gets a new
/// path, and the URL contains no indexer key, message ID or news credentials.
@MainActor final class NewsVideoGateway {
    private let listener: NWListener
    private let video: NewsVideo
    private let valid: @MainActor () -> Bool
    private let path: String
    private let mime: String
    private var clients: [UUID: NewsSocket] = [:]
    private var stopped = false
    private var lastRequest = Date()
    private(set) var address = ""

    init(video: NewsVideo, valid: @escaping @MainActor () -> Bool) throws {
        self.video = video
        self.valid = valid
        let tcp = NWParameters.tcp
        tcp.requiredLocalEndpoint = .hostPort(host: .ipv4(.loopback), port: .any)
        listener = try NWListener(using: tcp)
        let ext = (video.name as NSString).pathExtension.lowercased()
        path = "/" + UUID().uuidString + "/video." + ext
        mime = ["mp4":"video/mp4","m4v":"video/mp4","mkv":"video/x-matroska","mov":"video/quicktime",
                "webm":"video/webm","ts":"video/mp2t","m2ts":"video/mp2t","avi":"video/x-msvideo"][ext] ?? "video/mpeg"
    }

    func start() async throws -> String {
        listener.newConnectionHandler = { [weak self] connection in
            Task { @MainActor in
                guard let self, !self.stopped, self.clients.count < 8, self.valid() else { connection.cancel(); return }
                let id = UUID(), socket = NewsSocket(connection)
                self.clients[id] = socket
                defer { socket.close(); self.clients[id] = nil }
                try? await self.serve(socket)
            }
        }
        listener.start(queue: .main)
        for _ in 0..<100 {
            // The requested wildcard port can be zero until the listener binds.
            if let port = listener.port, port.rawValue > 0 {
                address = "http://127.0.0.1:\(port.rawValue)\(path)"
                Task { [weak self] in
                    while self?.stopped == false {
                        try? await Task.sleep(for: .seconds(5))
                        guard let self else { return }
                        if !self.valid() || (self.clients.isEmpty && Date().timeIntervalSince(self.lastRequest) > 300) {
                            self.stop()
                        }
                    }
                }
                return address
            }
            try await Task.sleep(for: .milliseconds(20))
        }
        stop()
        throw NewsFailure.connection
    }

    func stop() {
        guard !stopped else { return }
        stopped = true
        listener.cancel()
        clients.values.forEach { $0.close() }
        Task { [video] in await video.stop() }
    }

    nonisolated static func range(_ value: String, length: Int) -> ClosedRange<Int>? {
        guard length > 0, value.hasPrefix("bytes=") else { return nil }
        let fields = value.dropFirst(6).split(separator: "-", omittingEmptySubsequences: false)
        guard fields.count == 2 else { return nil }
        if fields[0].isEmpty {
            guard let suffix = Int(fields[1]), suffix > 0 else { return nil }
            return max(0, length - suffix)...(length - 1)
        }
        guard let start = Int(fields[0]), start >= 0, start < length,
              let last = fields[1].isEmpty ? length - 1 : Int(fields[1]), last >= start else { return nil }
        return start...min(length - 1, last)
    }

    private func serve(_ socket: NewsSocket) async throws {
        let header = try await socket.read(until: "\r\n\r\n", limit: 16384)
        let lines = String(decoding: header, as: UTF8.self).components(separatedBy: "\r\n")
        let parts = lines[0].split(separator: " ")
        guard parts.count == 3, parts[1] == path, ["GET", "HEAD"].contains(String(parts[0])), valid() else {
            try await socket.write(Data("HTTP/1.1 404 Not Found\r\nConnection: close\r\nContent-Length: 0\r\n\r\n".utf8))
            return
        }
        lastRequest = Date()
        let length = video.length
        let spec = lines.first { $0.lowercased().hasPrefix("range:") }?.dropFirst(6).trimmingCharacters(in: .whitespaces)
        guard let interval = Self.range(spec?.lowercased() ?? "bytes=0-", length: length) else {
            try await socket.write(Data("HTTP/1.1 416 Range Not Satisfiable\r\nContent-Range: bytes */\(length)\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".utf8))
            return
        }
        var response = spec == nil ? "HTTP/1.1 200 OK\r\n" : "HTTP/1.1 206 Partial Content\r\n"
        if spec != nil { response += "Content-Range: bytes \(interval.lowerBound)-\(interval.upperBound)/\(length)\r\n" }
        response += "Content-Type: \(mime)\r\nAccept-Ranges: bytes\r\nContent-Length: \(interval.count)\r\nCache-Control: no-store\r\nConnection: close\r\n\r\n"
        try await socket.write(Data(response.utf8))
        guard parts[0] == "GET" else { return }
        var cursor = interval.lowerBound
        while cursor <= interval.upperBound && !stopped && valid() {
            let bytes = try await video.read(at: cursor, through: interval.upperBound)
            guard !bytes.isEmpty, !stopped, valid() else { return }
            try await socket.write(bytes)
            cursor += bytes.count
            lastRequest = Date()
        }
    }
}
