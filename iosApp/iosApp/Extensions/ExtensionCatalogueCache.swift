import Foundation
import CryptoKit

/// Cache only explicitly installed catalogue URLs, scoped to the active account/profile.
/// Raw responses coalesce Home/See All requests; small previews survive a process restart.
actor ExtensionCatalogueCache {
    static let shared = ExtensionCatalogueCache()
    struct Preview: Sendable { let data: Data; let isFresh: Bool }
    private struct Entry { let data: Data; let saved: Date }
    private struct Payload: Sendable { let data: Data; let preview: Data }
    private struct Flight { let id: UUID; let task: Task<Payload, Error> }
    private let directory: URL
    private let clock: @Sendable () -> Date
    private let fetch: @Sendable (URL) async throws -> Data
    private var generation = 0
    private var responses: [String: Entry] = [:]
    private var previews: [String: Entry] = [:]
    private var flights: [String: Flight] = [:]
    private let freshSeconds: TimeInterval = 300
    private let retainedSeconds: TimeInterval = 172800
    private let maximumBytes = 24 * 1024 * 1024

    init(directory: URL? = nil, clock: @escaping @Sendable () -> Date = { Date() },
         fetch: @escaping @Sendable (URL) async throws -> Data = {
             try await ExtensionLinkLoader().data($0, maximumBytes: 8 * 1024 * 1024, catalogue: true)
         }) {
        self.directory = directory ?? FileManager.default.urls(for: .cachesDirectory, in: .userDomainMask)[0]
            .appendingPathComponent("TorveCatalogue-v1", isDirectory: true)
        self.clock = clock; self.fetch = fetch
    }
    private func key(_ owner: String, _ url: URL) -> String {
        SHA256.hash(data: Data((owner + "\n" + url.absoluteString).utf8)).map { String(format: "%02x", $0) }.joined()
    }
    func preview(owner: String, url: URL) -> Preview? {
        let key = key(owner, url), now = clock()
        if let entry = previews[key], (0...retainedSeconds).contains(now.timeIntervalSince(entry.saved)) {
            return Preview(data: entry.data, isFresh: now.timeIntervalSince(entry.saved) <= freshSeconds)
        }
        let file = directory.appendingPathComponent(key)
        guard let attributes = try? file.resourceValues(forKeys: [.contentModificationDateKey, .fileSizeKey]),
              let saved = attributes.contentModificationDate, (0...retainedSeconds).contains(now.timeIntervalSince(saved)),
              (attributes.fileSize ?? Int.max) <= 1024 * 1024,
              let data = try? Data(contentsOf: file) else { return nil }
        previews[key] = Entry(data: data, saved: saved); trim()
        return Preview(data: data, isFresh: now.timeIntervalSince(saved) <= freshSeconds)
    }
    func data(owner: String, url: URL, force: Bool = false, persist: Bool = true) async throws -> Data {
        let key = key(owner, url), session = generation
        if !force, let entry = responses[key], (0...freshSeconds).contains(clock().timeIntervalSince(entry.saved)) { return entry.data }
        let flight: Flight
        if let current = flights[key] { flight = current }
        else {
            let fetch = self.fetch
            let task = Task {
                let data = try await fetch(url)
                return Payload(data: data, preview: try Self.previewData(data))
            }
            flight = Flight(id: UUID(), task: task); flights[key] = flight
        }
        do {
            let payload = try await flight.task.value
            guard generation == session else { throw CancellationError() }
            if flights[key]?.id == flight.id {
                let saved = clock()
                responses[key] = Entry(data: payload.data, saved: saved)
                previews[key] = Entry(data: payload.preview, saved: saved)
                flights[key] = nil; trim()
                if persist && payload.preview.count <= 1024 * 1024 { store(payload.preview, key: key, saved: saved) }
            }
            try Task.checkCancellation()
            return payload.data
        } catch {
            if flights[key]?.id == flight.id { flights[key] = nil }
            throw error
        }
    }

    // A typed prefix has just one consumer. Keep cancellation attached to the
    // caller all the way through URLSession, and keep search URLs off disk.
    func titleSearch<T>(owner: String, url: URL, force: Bool,
                        load: @Sendable () async throws -> Data,
                        decode: @Sendable (Data) async throws -> T) async throws -> T {
        let key = key(owner, url), session = generation
        try Task.checkCancellation()
        let cached = responses[key].flatMap {
            !force && (0...freshSeconds).contains(clock().timeIntervalSince($0.saved)) ? $0.data : nil
        }
        let data: Data
        if let cached { data = cached } else { data = try await load() }
        try Task.checkCancellation()
        // Some providers return a successful HTTP response containing an error.
        // Only a page the consumer can use may replace the previous good response.
        let result = try await decode(data)
        try Task.checkCancellation()
        guard session == generation else { throw CancellationError() }
        if cached == nil {
            responses[key] = Entry(data: data, saved: clock())
            trim()
        }
        return result
    }

    func clear() {
        generation += 1
        flights.values.forEach { $0.task.cancel() }; flights.removeAll()
        responses.removeAll(); previews.removeAll()
        try? FileManager.default.removeItem(at: directory)
    }
    nonisolated static func previewData(_ data: Data) throws -> Data {
        guard data.count <= 8 * 1024 * 1024,
              var object = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
              let rows = object["metas"] as? [Any] else { throw URLError(.cannotParseResponse) }
        object["metas"] = Array(rows.prefix(24))
        return try JSONSerialization.data(withJSONObject: object)
    }
    private func trim() {
        while responses.count > 48 || responses.values.reduce(0, { $0 + $1.data.count }) > maximumBytes {
            guard let key = responses.min(by: { $0.value.saved < $1.value.saved })?.key else { break }
            responses[key] = nil
        }
        while previews.count > 128 || previews.values.reduce(0, { $0 + $1.data.count }) > maximumBytes {
            guard let key = previews.min(by: { $0.value.saved < $1.value.saved })?.key else { break }
            previews[key] = nil
        }
    }
    private func store(_ data: Data, key: String, saved: Date) {
        do {
            try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
            let file = directory.appendingPathComponent(key)
            try data.write(to: file, options: .atomic)
            try FileManager.default.setAttributes([.modificationDate: saved], ofItemAtPath: file.path)
            let files = try FileManager.default.contentsOfDirectory(at: directory,
                includingPropertiesForKeys: [.contentModificationDateKey], options: .skipsHiddenFiles)
            if files.count > 128 {
                let ordered = files.sorted { ((try? $0.resourceValues(forKeys: [.contentModificationDateKey]).contentModificationDate) ?? .distantPast) < ((try? $1.resourceValues(forKeys: [.contentModificationDateKey]).contentModificationDate) ?? .distantPast) }
                for file in ordered.prefix(files.count - 128) { try? FileManager.default.removeItem(at: file) }
            }
        } catch { } // A cache write must never delay or fail a usable catalogue.
    }
}
