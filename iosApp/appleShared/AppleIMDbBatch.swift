import Foundation
import CryptoKit

/// Torve's public ratings endpoint accepts up to 12 explicit movie/TV IDs.
/// Only public identities and scores are shared across cards, never provider
/// records, profile data, search text or authenticated URLs.
actor AppleIMDbBatch {
    struct Title: Hashable, Sendable {
        let kind: String
        let imdb: String?
        let tmdb: Int?

        init?(series: Bool, imdb: String?, tmdb: Int?, id: String) {
            let raw = id.hasPrefix("imdb:") ? String(id.dropFirst(5)) : id
            let explicit = Self.validID(raw) ? raw : nil
            let external = imdb.flatMap { $0.isEmpty ? nil : $0 } ?? explicit
            if let external, !Self.validID(external) || (explicit != nil && external != explicit) { return nil }
            let embedded = id.hasPrefix("tmdb:") ? Int(id.dropFirst(5)) : nil
            if let embedded, let tmdb, embedded != tmdb { return nil }
            let numeric = tmdb ?? embedded
            guard external != nil || numeric != nil else { return nil }
            if let numeric, !(1...Int(Int32.max)).contains(numeric) { return nil }
            self.imdb = external
            self.tmdb = numeric
            kind = series ? "tv" : "movie"
        }

        static func validID(_ value: String) -> Bool {
            value.hasPrefix("tt") && (7...14).contains(value.utf8.count) &&
                value.utf8.dropFirst(2).allSatisfy { (48...57).contains($0) }
        }
        var key: String { kind + ":" + (tmdb.map(String.init) ?? imdb ?? "") }
        var digest: String {
            let identity = "\(kind)|\(tmdb ?? 0)|\(imdb ?? "")"
            return Data(SHA256.hash(data: Data(identity.utf8))).base64EncodedString()
        }
    }

    struct Score: Codable, Sendable, Equatable {
        let imdbScore: Double
        let imdbVotes: Int
    }
    struct Detail: Sendable, Equatable {
        let tmdb: Int
        let imdb: String
        let critics: Int?
    }
    private var detailRows: [Title: (value: Detail, expiry: Date)] = [:]

    private struct Response: Decodable {
        struct Row: Decodable, Equatable {
            let media_type: String
            let id: Int
            let imdb_id: String?
            struct Values: Decodable, Equatable {
                let imdbScore: Double?
                let imdbVotes: Int?
                let rottenTomatoesScore: Int?
                private enum CodingKeys: CodingKey { case imdbScore, imdbVotes, rottenTomatoesScore }
                init(from decoder: Decoder) throws {
                    let values = try decoder.container(keyedBy: CodingKeys.self)
                    imdbScore = try? values.decode(Double.self, forKey: .imdbScore)
                    imdbVotes = try? values.decode(Int.self, forKey: .imdbVotes)
                    rottenTomatoesScore = try? values.decode(Int.self, forKey: .rottenTomatoesScore)
                }
            }
            let ratings: Values?

            func detail(for title: Title) -> Detail? {
                guard media_type == title.kind, (1...Int(Int32.max)).contains(id),
                      let imdb_id, Title.validID(imdb_id),
                      title.imdb == nil || title.imdb == imdb_id,
                      title.tmdb == nil || title.tmdb == id else { return nil }
                let critics = ratings?.rottenTomatoesScore.flatMap { (0...100).contains($0) ? $0 : nil }
                return Detail(tmdb: id, imdb: imdb_id, critics: critics)
            }

            func score(for title: Title) -> Score? {
                guard media_type == title.kind, id > 0, let imdb_id, Title.validID(imdb_id),
                      title.imdb == nil || title.imdb == imdb_id,
                      title.tmdb == nil || title.tmdb == id,
                      let score = ratings?.imdbScore, score > 0, score <= 10,
                      let votes = ratings?.imdbVotes, votes > 0, votes <= Int(Int32.max) else { return nil }
                return Score(imdbScore: score, imdbVotes: votes)
            }
        }
        // A bad field on one provider record must not invalidate its neighbours.
        private struct Entry: Decodable {
            let row: Row?
            init(from decoder: Decoder) throws { row = try? Row(from: decoder) }
        }
        private let items: [Entry]
        var rows: [Row] { items.compactMap(\.row) }
    }
    typealias Fetch = @Sendable ([String]) async throws -> Data
    static let shared = AppleIMDbBatch(snapshot: FileManager.default.urls(for: .cachesDirectory, in: .userDomainMask)
        .first?.appendingPathComponent("TorvePublicScores-v1.plist"), preview: { keys in
            try await request(keys, cachedOnly: true)
        })
    // The upstream provider paces both identity and rating lookups. A pair
    // of cold 12-title batches can take over 30 seconds. Deliver smaller
    // groups progressively and allow room for the server's own queue.
    static let batchSize = 4
    static let timeout: TimeInterval = 40
    private let fetch: Fetch
    private let preview: Fetch?
    private var previewQueue = Set<Title>()
    private var previewChecks = [Title: Date]()
    private var previewing = false
    private struct Entry: Codable { let value: Score?; let expiry: Date }
    private var cache: [String: Entry] = [:]
    private let snapshot: URL?
    private var restored = false
    private var saving = false
    private var waiters: [Title: [UUID: CheckedContinuation<Score?, Never>]] = [:]
    private var queued: [Title] = []
    private var running = Set<Title>()
    private var scheduled = false
    private var active = 0
    private var retryAfter = Date.distantPast
    private var retried = Set<Title>()
    private var consecutiveFailures = 0

    init(snapshot: URL? = nil, preview: Fetch? = nil, fetch: @escaping Fetch = { keys in
        try await AppleIMDbBatch.request(keys, cachedOnly: false)
    }) { self.fetch = fetch; self.snapshot = snapshot; self.preview = preview }

    private static func request(_ keys: [String], cachedOnly: Bool) async throws -> Data {
        let base = "https://api.torve.app/apple-metadata/v1/ratings" + (cachedOnly ? "/cached" : "")
        guard let url = URL(string: base + "?ids=" + keys.joined(separator: ",")) else { throw URLError(.badURL) }
        var request = URLRequest(url: url, cachePolicy: .reloadIgnoringLocalCacheData, timeoutInterval: cachedOnly ? 3 : Self.timeout)
        request.httpShouldHandleCookies = false
        let (data, response) = try await URLSession.shared.data(for: request)
        guard (response as? HTTPURLResponse)?.statusCode == 200, data.count < 128 * 1024 else { throw URLError(.badServerResponse) }
        return data
    }

    // Load once off the main actor. Persist only validated public scores under
    // hashed identities. Never persist misses, catalogue data or personal data.
    private func restore() {
        restored = true
        guard let snapshot, let data = try? Data(contentsOf: snapshot, options: .mappedIfSafe), data.count < 256 * 1024,
              let entries = try? PropertyListDecoder().decode([String: Entry].self, from: data), entries.count <= 1024 else { return }
        let now = Date()
        cache = entries.filter { _, entry in
            guard let score = entry.value, score.imdbScore > 0, score.imdbScore <= 10,
                  score.imdbVotes > 0, score.imdbVotes <= Int(Int32.max) else { return false }
            return entry.expiry > now && entry.expiry.timeIntervalSince(now) <= 3600
        }
    }

    private func saveSoon() {
        guard let snapshot, !saving else { return }
        saving = true
        Task {
            try? await Task.sleep(for: .milliseconds(750))
            saving = false
            let now = Date()
            let valid = cache.filter { $0.value.expiry > now && $0.value.value != nil }
            if let data = try? PropertyListEncoder().encode(valid) {
                try? data.write(to: snapshot, options: .atomic)
            }
        }
    }

    // A cold provider lookup can take seconds. Never queue a shelf of known
    // scores behind it. This path reads cached scores only and cannot initiate
    // provider requests for posters that haven't been scrolled into view.
    func prime(_ titles: [Title]) {
        guard let preview, !Task.isCancelled else { return }
        if !restored { restore() }
        let now = Date()
        if previewChecks.count > 1024 { previewChecks = previewChecks.filter { $0.value > now } }
        for title in titles {
            if let entry = cache[title.digest], entry.value != nil, entry.expiry > now { continue }
            if let until = previewChecks[title], until > now { continue }
            previewChecks[title] = now.addingTimeInterval(60)
            previewQueue.insert(title)
        }
        guard !previewing, !previewQueue.isEmpty else { return }
        previewing = true
        Task {
            defer { previewing = false }
            while !previewQueue.isEmpty {
                try? await Task.sleep(for: .milliseconds(55))
                let batch = Array(previewQueue.prefix(64))
                previewQueue.subtract(batch)
                guard let data = try? await preview(Array(Set(batch.map(\.key))).sorted()),
                      let response = try? JSONDecoder().decode(Response.self, from: data) else { continue }
                let rows = response.rows
                for title in batch {
                    if let row = Self.match(title, in: rows) { admit(row, for: title) }
                }
            }
        }
    }

    private static func match(_ title: Title, in rows: [Response.Row]) -> Response.Row? {
        let matches = rows.filter { $0.score(for: title) != nil }
        return matches.allSatisfy { $0 == matches.first } ? matches.first : nil
    }

    private func admit(_ row: Response.Row, for title: Title) {
        guard let value = row.score(for: title) else { return }
        let entry = Entry(value: value, expiry: Date().addingTimeInterval(3600))
        // A verified row joins only these exact aliases, including across
        // simultaneous catalogue, hero, and detail requests.
        let aliases = [title, Title(series: title.kind == "tv", imdb: nil, tmdb: row.id, id: ""),
                       Title(series: title.kind == "tv", imdb: row.imdb_id, tmdb: nil, id: ""),
                       Title(series: title.kind == "tv", imdb: row.imdb_id, tmdb: row.id, id: "")]
        for alias in Set(aliases.compactMap({ $0 })) {
            if let value = row.detail(for: alias) {
                detailRows[alias] = (value, entry.expiry)
            }
            cache[alias.digest] = entry
            if waiters[alias] != nil {
                queued.removeAll { $0 == alias }
                finish(alias, value)
            }
        }
        trim()
        saveSoon()
    }

    // Keep cross-IDs in memory only. A title can have a critics score without an IMDb vote count.
    func detail(_ title: Title) async -> Detail? {
        guard !Task.isCancelled else { return nil }
        if let row = detailRows[title], row.expiry > Date() { return row.value }
        if !restored { restore() }
        if (cache[title.digest]?.expiry ?? .distantPast) <= Date() {
            _ = await score(title)
            if let row = detailRows[title], row.expiry > Date() { return row.value }
            return nil
        }
        // A restored poster score deliberately carries no identifiers or other providers.
        guard cache[title.digest]?.value != nil, !Task.isCancelled,
              let data = try? await fetch([title.key]),
              let response = try? JSONDecoder().decode(Response.self, from: data) else { return nil }
        return rememberDetail(title, rows: response.rows)
    }

    @discardableResult
    private func rememberDetail(_ title: Title, rows: [Response.Row]) -> Detail? {
        let matches = rows.compactMap { $0.detail(for: title) }
        guard let value = matches.first, matches.allSatisfy({ $0 == value }) else { return nil }
        detailRows[title] = (value, Date().addingTimeInterval(3600))
        return value
    }

    private func trim() {
        if detailRows.count > 1024 {
            detailRows = Dictionary(uniqueKeysWithValues: detailRows.sorted { $0.value.expiry > $1.value.expiry }
                .prefix(768).map { ($0.key, $0.value) })
        }
        if cache.count > 1024 {
            let oldest = cache.sorted { $0.value.expiry < $1.value.expiry }.prefix(128)
            for entry in oldest { cache[entry.key] = nil }
        }
    }

    func retryMissing() {
        cache = cache.filter { $0.value.value != nil }
        previewChecks.removeAll()
        retryAfter = .distantPast
        consecutiveFailures = 0
    }

    func shouldRetry(_ title: Title) -> Bool {
        guard let entry = cache[title.digest] else { return true }
        return entry.value != nil || entry.expiry.timeIntervalSinceNow <= 15
    }

    func score(_ title: Title) async -> Score? {
        guard !Task.isCancelled else { return nil }
        if !restored { restore() }
        if let entry = cache[title.digest], entry.expiry > Date() { return entry.value }
        prime([title])
        if consecutiveFailures >= 3 && Date() < retryAfter { return nil }
        let token = UUID()
        return await withTaskCancellationHandler {
            await withCheckedContinuation { continuation in
                guard !Task.isCancelled else { continuation.resume(returning: nil); return }
                if waiters[title] == nil && !running.contains(title) { queued.append(title) }
                waiters[title, default: [:]][token] = continuation
                schedule()
            }
        } onCancel: { Task { await self.cancel(title, token) } }
    }

    private func cancel(_ title: Title, _ token: UUID) {
        waiters[title]?.removeValue(forKey: token)?.resume(returning: nil)
        if waiters[title]?.isEmpty == true {
            waiters[title] = nil
            queued.removeAll { $0 == title }
            retried.remove(title)
        }
    }

    private func schedule() {
        guard !scheduled, active < 2, !queued.isEmpty else { return }
        scheduled = true
        Task {
            let delay = active == 0 ? (previewing ? 240 : 65) : 320
            try? await Task.sleep(for: .milliseconds(delay))
            while retryAfter > Date(), !queued.isEmpty {
                try? await Task.sleep(for: .seconds(max(0, retryAfter.timeIntervalSinceNow)))
            }
            scheduled = false
            let batch = Array(queued.prefix(Self.batchSize))
            guard !batch.isEmpty else { return }
            queued.removeFirst(batch.count)
            running.formUnion(batch)
            active += 1
            schedule()
            let response: Response?
            do {
                let keys = Array(Set(batch.map(\.key))).sorted()
                let data = try await fetch(keys)
                response = try JSONDecoder().decode(Response.self, from: data)
            } catch {
                response = nil
            }
            active -= 1
            if response == nil {
                consecutiveFailures += 1
                retryAfter = Date().addingTimeInterval(consecutiveFailures < 3 ? 1 : 15)
            } else {
                consecutiveFailures = 0
                retryAfter = .distantPast
            }
            let rows = response?.rows ?? []
            for title in batch {
                running.remove(title)
                rememberDetail(title, rows: rows)
                if let row = Self.match(title, in: rows) {
                    admit(row, for: title)
                    continue
                }
                if let entry = cache[title.digest], let value = entry.value, entry.expiry > Date() {
                    finish(title, value)
                    continue
                }
                let returned = rows.contains { row in
                    row.media_type == title.kind && (title.tmdb == row.id || (title.imdb != nil && title.imdb == row.imdb_id))
                }
                // A valid record with no votes is different from a missing
                // record. Retry omissions once, behind other visible work.
                if !returned, consecutiveFailures < 3, waiters[title] != nil, retried.insert(title).inserted {
                    queued.append(title)
                    continue
                }
                let entry = Entry(value: nil, expiry: Date().addingTimeInterval(returned ? 90 : 15))
                if response != nil { cache[title.digest] = entry }
                finish(title, nil)
            }
            trim()
            // Only open the circuit after repeated transport failures. No
            // single timeout can discard work belonging to other shelves.
            if consecutiveFailures >= 3 {
                for title in queued { finish(title, nil) }
                queued.removeAll()
            }
            schedule()
        }
    }

    private func finish(_ title: Title, _ value: Score?) {
        retried.remove(title)
        guard let pending = waiters.removeValue(forKey: title) else { return }
        for waiter in pending.values { waiter.resume(returning: value) }
    }
}


/// Presentation only. Never substitute a displayed certificate for a Family policy proof.
actor AppleTitleClassifications {
    static let shared = AppleTitleClassifications()
    struct Certificate: Sendable, Equatable { let country: String; let rating: String }
    private struct Result: Decodable {
        struct Region: Decodable {
            struct Release: Decodable { let certification: String? }
            let iso_3166_1: String
            let rating: String?
            let release_dates: [Release]?
        }
        let results: [Region]
    }
    private var saved: [String: (ratings: [Certificate], expires: Date)] = [:]

    static func clean(_ raw: String?) -> String? {
        guard let text = raw?.trimmingCharacters(in: .whitespacesAndNewlines),
              (1...24).contains(text.count), !text.contains(where: { $0.isNewline }),
              !["NONE", "NULL", "N/A", "UNKNOWN", "NOT RATED", "UNRATED", "NR", "TBD", "-"].contains(text.uppercased())
        else { return nil }
        return text
    }

    static func decode(_ data: Data, series: Bool) throws -> [Certificate] {
        let result = try JSONDecoder().decode(Result.self, from: data)
        return result.results.flatMap { row -> [Certificate] in
            let values = series ? [row.rating] : (row.release_dates ?? []).map(\.certification)
            return values.compactMap { raw in
                guard let rating = clean(raw), row.iso_3166_1.count == 2 else { return nil }
                return Certificate(country: row.iso_3166_1.uppercased(), rating: rating)
            }
        }
    }

    func lookup(series: Bool, id: Int) async -> [Certificate] {
        guard (1...Int(Int32.max)).contains(id), !Task.isCancelled else { return [] }
        let path = series ? "tv/\(id)/content_ratings" : "movie/\(id)/release_dates"
        if let result = saved[path], result.expires > Date() { return result.ratings }
        guard let url = URL(string: "https://api.torve.app/apple-metadata/v1/" + path) else { return [] }
        do {
            let (data, response) = try await URLSession.shared.data(for: URLRequest(url: url, timeoutInterval: 8))
            guard (response as? HTTPURLResponse)?.statusCode == 200, data.count < 128 * 1024 else { return [] }
            let ratings = try Self.decode(data, series: series)
            if saved.count >= 200 { saved.removeAll(keepingCapacity: true) }
            saved[path] = (ratings, Date().addingTimeInterval(ratings.isEmpty ? 300 : 3600))
            return ratings
        } catch { return [] }
    }
}
