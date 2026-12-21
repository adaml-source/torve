import Foundation
import CryptoKit

/// Small rating records only. Visible-card requests share work and never occupy
/// the foreground detail lane. Unobserved queued work does not hit a provider.
actor ExtensionRatingCache {
    typealias Fetch = @Sendable () async -> Data?
    private struct Entry: Codable { let saved: Date; let data: Data? }
    private final class Flight {
        let fetch: Fetch
        var waiters: [UUID: CheckedContinuation<Data?, Never>] = [:]
        var running = false
        init(_ fetch: @escaping Fetch) { self.fetch = fetch }
    }
    private let directory: URL
    private let clock: @Sendable () -> Date
    private let concurrency: Int
    private var entries: [String: Entry] = [:]
    private var flights: [String: Flight] = [:]
    private var queue: [String] = []
    private var active = 0
    private var writesUntilPrune = 1
    init(directory: URL, concurrency: Int = 2, clock: @escaping @Sendable () -> Date = { Date() }) {
        self.directory = directory; self.concurrency = max(1, concurrency); self.clock = clock
    }
    static func key(owner: String, source: String, language: String, type: String, id: String) -> String {
        let digest = SHA256.hash(data: Data([owner, source, language, type, id].joined(separator: "\n").utf8))
        let digits = Array("0123456789abcdef".utf8)
        var bytes = [UInt8]()
        bytes.reserveCapacity(64)
        for byte in digest { bytes.append(digits[Int(byte >> 4)]); bytes.append(digits[Int(byte & 15)]) }
        return String(decoding: bytes, as: UTF8.self)
    }
    func value(key: String, fetch: @escaping Fetch) async -> Data? {
        guard !Task.isCancelled else { return nil }
        let waiter = UUID()
        return await withTaskCancellationHandler(operation: {
            await withCheckedContinuation { continuation in
                guard !Task.isCancelled else { continuation.resume(returning: nil); return }
                if let entry = cached(key) { continuation.resume(returning: entry.data); return }
                if flights[key] == nil { flights[key] = Flight(fetch); queue.append(key) }
                flights[key]?.waiters[waiter] = continuation
                drain()
            }
        }, onCancel: { Task { await self.cancel(key, waiter) } })
    }
    func put(key: String, data: Data) {
        guard data.count <= 4096 else { return }
        let entry = Entry(saved: clock(), data: data); entries[key] = entry; persist(entry, key)
        // A foreground detail result repairs all waiting cards immediately.
        if let flight = flights[key] {
            for waiter in flight.waiters.values { waiter.resume(returning: data) }; flight.waiters = [:]
            if !flight.running { flights[key] = nil; queue.removeAll { $0 == key } }
        }
        trim()
    }
    private func cached(_ key: String) -> Entry? {
        if entries[key] == nil, let data = try? Data(contentsOf: directory.appendingPathComponent(key)), data.count < 8192,
           let entry = try? JSONDecoder().decode(Entry.self, from: data) { entries[key] = entry }
        guard let entry = entries[key], clock().timeIntervalSince(entry.saved) < (entry.data == nil ? 60 : 300) else { entries[key] = nil; return nil }
        return entry
    }
    private func cancel(_ key: String, _ waiter: UUID) {
        guard let flight = flights[key] else { return }
        flight.waiters.removeValue(forKey: waiter)?.resume(returning: nil)
        if flight.waiters.isEmpty && !flight.running { flights[key] = nil; queue.removeAll { $0 == key } }
    }
    private func drain() {
        while active < concurrency, !queue.isEmpty {
            let key = queue.removeFirst()
            guard let flight = flights[key], !flight.waiters.isEmpty else { continue }
            flight.running = true; active += 1
            Task {
                let value = await flight.fetch()
                complete(key, flight, value)
            }
        }
    }
    private func complete(_ key: String, _ flight: Flight, _ data: Data?) {
        active -= 1
        // A later foreground result wins over an earlier background request.
        let value: Data?
        if flight.waiters.isEmpty, let entry = entries[key], entry.data != nil { value = entry.data }
        else {
            value = data.flatMap { $0.count <= 4096 ? $0 : nil }
            let entry = Entry(saved: clock(), data: value); entries[key] = entry
            if value != nil { persist(entry, key) }
        }
        for waiter in flight.waiters.values { waiter.resume(returning: value) }
        if flights[key] === flight { flights[key] = nil }
        trim(); drain()
    }
    private func trim() {
        while entries.count > 512, let oldest = entries.min(by: { $0.value.saved < $1.value.saved })?.key { entries[oldest] = nil }
    }
    private func persist(_ entry: Entry, _ key: String) {
        do {
            try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
            try JSONEncoder().encode(entry).write(to: directory.appendingPathComponent(key), options: .atomic)
            writesUntilPrune -= 1
            guard writesUntilPrune <= 0 else { return }
            writesUntilPrune = 32
            let files = try FileManager.default.contentsOfDirectory(at: directory, includingPropertiesForKeys: [.contentModificationDateKey])
            if files.count > 480 {
                let oldest = files.sorted { ((try? $0.resourceValues(forKeys: [.contentModificationDateKey]).contentModificationDate) ?? .distantPast) < ((try? $1.resourceValues(forKeys: [.contentModificationDateKey]).contentModificationDate) ?? .distantPast) }
                for file in oldest.prefix(files.count - 480) { try? FileManager.default.removeItem(at: file) }
            }
        } catch { } // Cache failure must not affect catalogue rendering.
    }
}
