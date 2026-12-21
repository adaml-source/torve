import Foundation

/// Bounded local evidence. An unfinished session is not, by itself, proof of a crash.
@MainActor final class ApplePlaybackJournal {
    enum Event: String, Codable {
        case started, checkpoint, memoryWarning, background, foreground, reloading, recovering, failed, stopped
    }
    struct Snapshot: Codable, Equatable {
        enum Engine: String, Codable { case compatibility, native }
        enum State: String, Codable { case preparing, playing, paused, buffering, failed, ended }
        let engine: Engine
        let state: State
        let positionSeconds: Int
        let durationSeconds: Int
        let footprintMiB: Int?
        let live: Bool
    }
    struct Entry: Codable {
        let date: Date
        let event: Event
        let snapshot: Snapshot
    }
    struct Session: Codable {
        let build: String
        let started: Date
        var stopped: Date?
        var entries: [Entry]
    }
    struct Record: Codable {
        var version = 1
        var previous: Session?
        var current: Session?
    }
    private(set) var record = Record()
    private let file: URL
    private let build: String
    private let writes = DispatchQueue(label: "com.torve.playback.journal", qos: .utility)
    private var lastCheckpoint = Date.distantPast

    init(file: URL, build: String) {
        self.file = file; self.build = build
        if let size = try? file.resourceValues(forKeys: [.fileSizeKey]).fileSize, size <= 65_536,
           let bytes = try? Data(contentsOf: file),
           let saved = try? JSONDecoder().decode(Record.self, from: bytes), saved.version == 1 {
            record.previous = saved.current ?? saved.previous
        }
        persist()
    }

    func begin(_ snapshot: Snapshot, at date: Date = Date()) {
        record.current = Session(build: build, started: date, entries: [])
        append(.started, snapshot: snapshot, at: date)
    }

    func append(_ event: Event, snapshot: Snapshot, at date: Date = Date()) {
        guard var current = record.current, current.stopped == nil else { return }
        if event == .checkpoint {
            let elapsed = date.timeIntervalSince(lastCheckpoint)
            guard elapsed < 0 || elapsed >= 15 else { return }
        }
        lastCheckpoint = date
        current.entries.append(Entry(date: date, event: event, snapshot: snapshot))
        current.entries = Array(current.entries.suffix(24))
        if event == .stopped { current.stopped = date }
        record.current = current
        persist()
    }

    var summary: String {
        let encoder = JSONEncoder(); encoder.outputFormatting = [.prettyPrinted, .sortedKeys]
        encoder.dateEncodingStrategy = .iso8601
        return (try? encoder.encode(record)).flatMap { String(data: $0, encoding: .utf8) } ?? "Unavailable"
    }

    private func persist() {
        guard let data = try? JSONEncoder().encode(record) else { return }
        let file = file
        writes.async {
            do {
                try FileManager.default.createDirectory(at: file.deletingLastPathComponent(), withIntermediateDirectories: true)
                try data.write(to: file, options: .atomic)
            } catch { } // Diagnostics must never interrupt playback.
        }
    }

    /// Wait only in the command-line persistence checks, never in the player.
    func flushForVerification() { writes.sync {} }
}
