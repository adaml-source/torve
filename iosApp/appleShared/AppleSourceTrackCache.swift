import Foundation
import CryptoKit
import Combine
import shared

/// Only normalized track languages and hashed, owner-scoped file identities are persisted.
/// URLs, titles, credentials and track names never enter the cache file.
@MainActor final class AppleSourceTrackCache: ObservableObject {
    static let shared = AppleSourceTrackCache()
    struct Entry: Codable, Equatable {
        let audio: [String]
        let subtitles: [String]
        let checkedAt: Date
    }
    @Published private(set) var revision = 0
    private var entries: [String: Entry] = [:]
    private var playbackAliases: [String: String] = [:]
    private let file: URL
    private let lifetime: TimeInterval = 7 * 24 * 60 * 60
    init(file: URL? = nil) {
        self.file = file ?? FileManager.default.urls(for: .cachesDirectory, in: .userDomainMask)[0]
            .appendingPathComponent("source-tracks-v1.json")
        if let data = try? Data(contentsOf: self.file), data.count < 1024 * 1024,
           let saved = try? JSONDecoder().decode([String: Entry].self, from: data) { entries = saved }
        prune()
    }
    private static func digest(_ value: String) -> String {
        SHA256.hash(data: Data(value.utf8)).map { String(format: "%02x", $0) }.joined()
    }
    static func urlKey(_ url: URL, owner: String) -> String {
        digest(owner + "\nurl\n" + url.absoluteString)
    }
    static func key(_ stream: ParsedStream, owner: String) -> String? {
        // A torrent hash alone is not a file: different episodes share a season pack.
        if let hash = stream.infoHash, !hash.isEmpty, let index = stream.fileIdx {
            return digest(owner + "\nfile\n" + hash.lowercased() + "\n" + index.stringValue)
        }
        guard let address = stream.directUrl, let url = URL(string: address) else { return nil }
        // Keep the complete URL when no immutable file identity exists. Dropping query
        // parameters could merge different files or authenticated provider accounts.
        return urlKey(url, owner: owner)
    }
    func entry(key: String?) -> Entry? {
        guard let key, let entry = entries[key], Date().timeIntervalSince(entry.checkedAt) < lifetime,
              entry.checkedAt <= Date() else { return nil }
        return entry
    }
    func applying(to stream: ParsedStream, owner: String) -> ParsedStream {
        guard let entry = entry(key: Self.key(stream, owner: owner)) else { return stream }
        return SourceLanguages.shared.withVerifiedTracks(stream: stream, audio: entry.audio, subtitles: entry.subtitles)
    }
    func associate(stream: ParsedStream, url: URL, owner: String) {
        guard let key = Self.key(stream, owner: owner) else { return }
        if playbackAliases.count > 256 { playbackAliases.removeAll() }
        playbackAliases[Self.urlKey(url, owner: owner)] = key
    }
    func recordPlayback(url: URL, owner: String, audio: [String], subtitles: [String]) {
        let key = Self.urlKey(url, owner: owner)
        save(audio: audio, subtitles: subtitles, keys: [key] + (playbackAliases[key].map { [$0] } ?? []))
    }
    func save(audio: [String], subtitles: [String], keys: [String]) {
        let normalize: ([String]) -> [String] = { values in
            Array(Set(values.compactMap { SourceLanguages.shared.normalize(value: $0) })).sorted()
        }
        let audio = normalize(audio), subtitles = normalize(subtitles)
        var changed = false
        for key in Set(keys) {
            if let previous = entry(key: key), previous.audio == audio, previous.subtitles == subtitles { continue }
            entries[key] = Entry(audio: audio, subtitles: subtitles, checkedAt: Date()); changed = true
        }
        guard changed else { return }
        prune()
        if let data = try? JSONEncoder().encode(entries) { try? data.write(to: file, options: .atomic) }
        revision += 1
    }
    private func prune() {
        let now = Date()
        entries = entries.filter { now.timeIntervalSince($0.value.checkedAt) >= 0 && now.timeIntervalSince($0.value.checkedAt) < lifetime }
        if entries.count > 500 {
            entries = Dictionary(uniqueKeysWithValues: entries.sorted { $0.value.checkedAt > $1.value.checkedAt }.prefix(500).map { ($0.key, $0.value) })
        }
    }
    #if DEBUG
    func clearForReview() { entries.removeAll(); try? FileManager.default.removeItem(at: file); revision += 1 }
    #endif
}
