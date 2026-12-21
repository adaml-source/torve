import Foundation
import CryptoKit

/// Small presentation records complement the existing encoded-image cache.
/// Scope includes profile, language and installed-provider configuration.
actor HomeHeroCache {
    static let shared = HomeHeroCache()
    struct Record: Codable, Sendable {
        let source: String
        let json: String
        let checksum: String
        let saved: Date
        func isFresh(at now: Date = Date()) -> Bool { (0...300).contains(now.timeIntervalSince(saved)) }
    }
    private struct Envelope: Codable {
        var ids: [String]
        var records: [String: Record]
    }
    private let directory: URL
    private let clock: @Sendable () -> Date
    private let retention: TimeInterval = 7 * 24 * 3600
    private var generation = 0
    init(directory: URL? = nil, clock: @escaping @Sendable () -> Date = { Date() }) {
        self.directory = directory ?? FileManager.default.urls(for: .cachesDirectory, in: .userDomainMask)[0]
            .appendingPathComponent("TorveHomeHero-v1", isDirectory: true)
        self.clock = clock
    }
    private func file(_ scope: String) -> URL { directory.appendingPathComponent(Self.digest(scope)) }
    private static func digest(_ text: String) -> String {
        SHA256.hash(data: Data(text.utf8)).map { String(format: "%02x", $0) }.joined()
    }
    private func envelope(_ scope: String) -> Envelope? {
        let file = file(scope)
        guard let size = try? file.resourceValues(forKeys: [.fileSizeKey]).fileSize, size <= 512 * 1024,
              let data = try? Data(contentsOf: file), var value = try? JSONDecoder().decode(Envelope.self, from: data),
              value.ids.count <= 7, Set(value.ids).count == value.ids.count else { return nil }
        let now = clock()
        value.records = value.records.filter { value.ids.contains($0.key) &&
            (0...retention).contains(now.timeIntervalSince($0.value.saved)) &&
            Self.digest($0.value.json) == $0.value.checksum }
        return value
    }
    func records(scope: String) -> [String: Record] { envelope(scope)?.records ?? [:] }
    func containsCohort(scope: String, ids: [String]) -> Bool {
        orderedCohort(scope: scope, ids: ids) != nil
    }
    func orderedCohort(scope: String, ids: [String]) -> [String]? {
        guard !ids.isEmpty, let value = envelope(scope), value.ids.count == ids.count,
              Set(value.ids) == Set(ids), ids.allSatisfy({ value.records[$0] != nil }) else { return nil }
        return value.ids
    }
    /// A clear invalidates pending UI writers as well as the existing files.
    func version() -> Int { generation }
    func store(scope: String, ids: [String], id: String, source: String, json: String, version: Int) {
        guard version == generation, ids.count <= 7, ids.contains(id),
              var object = try? JSONSerialization.jsonObject(with: Data(json.utf8)) as? [String: Any] else { return }
        var value = envelope(scope) ?? Envelope(ids: ids, records: [:])
        if let previous = value.records[id], previous.source == source,
           let old = try? JSONSerialization.jsonObject(with: Data(previous.json.utf8)) as? [String: Any] {
            for key in ["logoUrl", "backdropUrl", "titlelessBackdropUrl", "ratings"] where object[key] == nil || object[key] is NSNull {
                object[key] = old[key]
            }
            if var ratings = object["ratings"] as? [String: Any], let oldRatings = old["ratings"] as? [String: Any] {
                for (key, rating) in oldRatings where ratings[key] == nil || ratings[key] is NSNull { ratings[key] = rating }
                object["ratings"] = ratings
            }
        }
        // Opening details still resolves their complete record independently.
        object["cast"] = []; object["seasons"] = []; object["artworkPreviews"] = [:]
        object.removeValue(forKey: "posterPreviewBase64")
        if let overview = object["overview"] as? String { object["overview"] = String(overview.prefix(320)) }
        guard let data = try? JSONSerialization.data(withJSONObject: object), data.count <= 64 * 1024,
              let text = String(data: data, encoding: .utf8) else { return }
        value.ids = ids; value.records = value.records.filter { ids.contains($0.key) }
        value.records[id] = Record(source: source, json: text, checksum: Self.digest(text), saved: clock())
        do {
            try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
            try JSONEncoder().encode(value).write(to: file(scope), options: .atomic)
            #if os(iOS)
            try? FileManager.default.setAttributes([.protectionKey: FileProtectionType.completeUntilFirstUserAuthentication], ofItemAtPath: file(scope).path)
            #endif
            let files = (try? FileManager.default.contentsOfDirectory(at: directory, includingPropertiesForKeys: [.contentModificationDateKey])) ?? []
            if files.count > 16 {
                let sorted = files.sorted { ((try? $0.resourceValues(forKeys: [.contentModificationDateKey]).contentModificationDate) ?? .distantPast) < ((try? $1.resourceValues(forKeys: [.contentModificationDateKey]).contentModificationDate) ?? .distantPast) }
                for file in sorted.prefix(files.count - 16) { try? FileManager.default.removeItem(at: file) }
            }
        } catch { } // A failed cache write must not interrupt Home.
    }
    func clear() {
        generation += 1
        try? FileManager.default.removeItem(at: directory)
    }
}
