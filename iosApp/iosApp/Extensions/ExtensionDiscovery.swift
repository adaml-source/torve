import Foundation
import CoreFoundation

/// Prepare each candidate once. Match incomplete words as well as a title plus year.
struct SearchTitleKey: Sendable {
    private let title: String
    private let tokens: [Substring]

    init(_ title: String, year: Int?) {
        let folded = title.folding(options: [.diacriticInsensitive, .widthInsensitive],
                                   locale: Locale(identifier: "en_US_POSIX")).lowercased()
        let words = folded.split { !$0.isLetter && !$0.isNumber }
        self.title = words.joined(separator: " ")
        tokens = year.map { words + [Substring(String($0))] } ?? words
    }

    func rank(for query: SearchTitleKey) -> Int? {
        guard !query.title.isEmpty else { return nil }
        if title == query.title { return 0 }
        if title.hasPrefix(query.title) { return 1 }
        if query.tokens.allSatisfy({ part in tokens.contains { $0.hasPrefix(part) } }) { return 2 }
        if query.title.count > 1 && title.contains(query.title) { return 3 }
        return nil
    }
}

struct ExtensionLinkEntry: Identifiable, Hashable {
    let manifestURL: URL
    let name: String
    let summary: String
    let capabilities: [String]
    let configurationURL: URL?
    let requiresConfiguration: Bool
    var catalogues: [ExtensionCatalogue] = []
    var searchCompanion: ExtensionCatalogue?
    var manifestID: String = ""
    var id: String { manifestURL.absoluteString }
    var provider: String { manifestURL.host ?? "Extension provider" }

    // The configuration URL can include private credentials. Only present the
    // manifest's display name, never a URL, query, raw error or response body.
    var noticeName: String? {
        let label = name.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !label.isEmpty, label.count <= 90,
              label.rangeOfCharacter(from: .controlCharacters) == nil,
              label.rangeOfCharacter(from: CharacterSet(charactersIn: "/\\?=@")) == nil,
              label.range(of: #"(?i)\b(?:api[ _-]?key|access[ _-]?token|password|bearer)\b|[a-z0-9_-]{32,}"#,
                          options: .regularExpression) == nil else { return nil }
        return label
    }

    func searchTarget(for catalogue: ExtensionCatalogue) -> ExtensionCatalogue? {
        if catalogue.supportsTitleSearch { return catalogue }
        if let searchCompanion, searchCompanion.type == catalogue.type, searchCompanion.supportsTitleSearch { return searchCompanion }
        return catalogues.first { $0.type == catalogue.type && $0.supportsTitleSearch }
    }

    func collection(_ catalogue: ExtensionCatalogue) -> ExtensionLinkEntry {
        var result = self
        result.searchCompanion = searchTarget(for: catalogue)
        result.catalogues = [catalogue]
        return result
    }
}

struct ExtensionCatalogue: Hashable, Identifiable {
    let id: String
    let type: String
    var name: String
    var supportsSearch: Bool = false
    var requiresSearch: Bool = false
    var supportsSkip: Bool = false
    var requiresGenre: Bool = false
    var browseRank: Int = 1
    var initialSearch = ""
    var options: [String: [String]] = [:]
    var parameters: [String: String] = [:]
    // The TMDB extension also declares the standard search extra on its
    // generative route. Never send autocomplete prefixes to an AI service.
    var supportsTitleSearch: Bool {
        supportsSearch && !requiresGenre && id.lowercased().split(separator: ".").last != "aisearch"
    }
    var selectionKey: String {
        type + ":" + id + parameters.keys.sorted().map { ":\($0)=\(parameters[$0]!)" }.joined()
    }
    // TMDB Addon uses the genre transport field for year, language and time-window selectors too.
    var isGenreCatalogue: Bool {
        !["year", "language", "trending"].contains(id.lowercased().split(separator: ".").last.map(String.init) ?? "") &&
            !(options["genre"] ?? []).isEmpty
    }
    var genreOptions: [String] { isGenreCatalogue ? options["genre"] ?? [] : [] }
    var isSelectorCatalogue: Bool {
        ["year", "language"].contains(id.lowercased().split(separator: ".").last.map(String.init) ?? "")
    }
    func genre(_ value: String) -> ExtensionCatalogue {
        var result = self; result.name = value; result.parameters["genre"] = value
        result.requiresGenre = false
        return result
    }
}

enum ExtensionDiscovery {
    static func sources(_ entries: [ExtensionLinkEntry]) -> [ExtensionLinkEntry] {
        let discovery = entries.filter { $0.manifestID != "pw.ers.netflix-catalog" && $0.catalogues.contains { !$0.requiresSearch } }
        return discovery.isEmpty ? entries : discovery
    }
    // Choose once per genre. A short "Latest" feed must not mask a general
    // catalogue later in the manifest or genres unique to another extension.
    private static func genreSources(_ entries: [ExtensionLinkEntry]) -> [(id: String, catalogue: ExtensionCatalogue)] {
        let candidates = sources(entries).flatMap { entry in
            entry.catalogues.filter { !$0.requiresSearch && !$0.genreOptions.isEmpty }.map { (id: entry.id, catalogue: $0) }
        }.sorted { $0.catalogue.browseRank < $1.catalogue.browseRank }
        var seen = Set<String>()
        return candidates.flatMap { source in
            source.catalogue.genreOptions.compactMap { name in
                guard !name.isEmpty, seen.insert(name.lowercased()).inserted else { return nil }
                return (source.id, source.catalogue.genre(name))
            }
        }
    }
    static func genres(_ entries: [ExtensionLinkEntry]) -> [String] {
        genreSources(entries).map { $0.catalogue.name }
    }
    static func plan(_ entries: [ExtensionLinkEntry], genre: String?, genreLimit: Int) -> [ExtensionLinkEntry] {
        let choices = genreSources(entries)
        if let genre {
            guard let match = choices.first(where: { $0.catalogue.name == genre }),
                  var selected = entries.first(where: { $0.id == match.id }) else { return [] }
            selected.catalogues = [match.catalogue]
            return [selected]
        }
        let rows = choices.prefix(max(0, genreLimit))
        return sources(entries).compactMap { entry in
            var selected = entry
            selected.catalogues = entry.catalogues.filter {
                !$0.requiresSearch && !$0.requiresGenre && (choices.isEmpty || !$0.isSelectorCatalogue)
            }
            selected.catalogues += rows.filter { $0.id == entry.id }.map(\.catalogue)
            return selected.catalogues.isEmpty ? nil : selected
        }
    }
}

/// A provider's skip counts its original records, including rows we cannot display.
struct ExtensionCataloguePage {
    let rows: [[String: Any]]
    let rawCount: Int
    let providerIDs: Set<String>

    init(_ data: Data, manifestID: String) throws {
        guard data.count <= 8 * 1024 * 1024,
              let root = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
              let records = root["metas"] as? [Any] else { throw URLError(.cannotParseResponse) }
        rawCount = records.count
        var ids = Set<String>()
        var valid: [[String: Any]] = []
        var reportedError = false
        for case var row as [String: Any] in records {
            if manifestID == "tmdb-addon", let number = row["id"] as? NSNumber,
               CFGetTypeID(number) != CFBooleanGetTypeID(), let id = Int32(number.stringValue), id > 0 {
                row["id"] = String(id)
            }
            guard let id = row["id"] as? String, !id.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty else { continue }
            // This extension can send a placeholder for an upstream failure with HTTP 200.
            if manifestID == "tmdb-addon", id == "tmdb:no-content" {
                let labels = row["genres"] as? [String] ?? []
                if labels.contains("Error") { reportedError = true }
                if records.count == 1, labels.contains("No Results"), !labels.contains("Error") {
                    rows = []; providerIDs = []; return
                }
                // A failed row cannot invalidate other titles on the same page.
                // An error-only response still fails the empty-page guard below.
                continue
            }
            for key in ["name", "poster", "type"] where !(row[key] is String) { row[key] = nil }
            ids.insert(id)
            valid.append(row)
        }
        // A broken payload is recoverable. Only an explicit empty page ends a feed.
        if valid.isEmpty && reportedError { throw URLError(.badServerResponse) }
        guard records.isEmpty || !valid.isEmpty else { throw URLError(.cannotParseResponse) }
        rows = valid
        providerIDs = ids
    }
}

struct ExtensionCataloguePagination: Sendable {
    private(set) var offset = 0
    private(set) var hasMore = false
    private(set) var seenProviderIDs = Set<String>()
    mutating func accept(_ page: ExtensionCataloguePage, supportsSkip: Bool, manifestID: String) {
        hasMore = supportsSkip && !page.providerIDs.isSubset(of: seenProviderIDs)
        seenProviderIDs.formUnion(page.providerIDs)
        // tmdb-addon translates skip into a 20-title page number before it applies
        // its own filters. Accumulating its short responses repeats a prior page.
        if hasMore { offset += manifestID == "tmdb-addon" ? 20 : page.rawCount }
    }
}

/// A small, safe description of a failed catalogue request. Group identical
/// failures across shelves while retaining which requests can be retried.
struct ExtensionCatalogueFailure: Sendable {
    struct Problem: Hashable, Sendable {
        let name: String?
        let messageKey: String
        let status: Int?
    }
    let problem: Problem
    let type: String

    init?(_ error: Error, entry: ExtensionLinkEntry, type: String) {
        let network = error as? URLError
        guard !(error is CancellationError), network?.code != .cancelled else { return nil }
        self.type = type
        let status = (error as? ExtensionCatalogueFetch.HTTPFailure)?.status
        let message: String
        if let status {
            switch status {
            case 408, 504, 524: message = "%@ timed out."
            case 401, 403: message = "%@ denied access. Check the add-on settings."
            // TMDB Addon also sends 404 when an upstream request fails.
            case 404 where entry.manifestID == "tmdb-addon": message = "%@ is temporarily unavailable."
            case 404, 410: message = "The catalogue was not found on %@."
            case 429: message = "%@ is limiting requests. Try again later."
            case 500...599: message = "%@ is temporarily unavailable."
            default: message = "Couldn’t load titles from %@."
            }
        } else if let network {
            switch network.code {
            case .timedOut: message = "%@ timed out."
            case .notConnectedToInternet, .dataNotAllowed, .networkConnectionLost:
                message = "Couldn’t reach %@. Check your internet connection."
            case .cannotParseResponse, .cannotDecodeContentData, .cannotDecodeRawData:
                message = "%@ returned an unreadable catalogue."
            case .badServerResponse: message = "%@ is temporarily unavailable."
            default: message = "Couldn’t connect to %@."
            }
        } else {
            message = error is DecodingError ? "%@ returned an unreadable catalogue." : "Couldn’t load titles from %@."
        }
        problem = Problem(name: entry.noticeName, messageKey: message, status: status)
    }

    static func grouped(_ failures: [Int: Self]) -> [(problem: Problem, types: Set<String>)] {
        var types: [Problem: Set<String>] = [:]
        var ordered: [Problem] = []
        for index in failures.keys.sorted() {
            guard let issue = failures[index] else { continue }
            if types[issue.problem] == nil { ordered.append(issue.problem) }
            types[issue.problem, default: []].insert(issue.type)
        }
        return ordered.map { ($0, types[$0] ?? []) }
    }
}

enum ExtensionCatalogueFetch {
    struct HTTPFailure: Error {
        let status: Int
        let retryAfter: String?
    }

    static func retryDelay(_ error: Error, manifestID: String) -> UInt64? {
        if let failure = error as? HTTPFailure {
            let status = failure.status
            // A tmdb-addon route can return 404 on an upstream exception.
            guard status == 408 || status == 429 || (500...599).contains(status) ||
                    (status == 404 && manifestID == "tmdb-addon") else { return nil }
            if let header = failure.retryAfter {
                guard let seconds = UInt64(header), seconds <= 5 else { return nil }
                return max(1, seconds) * 1_000_000_000
            }
            return 1_000_000_000
        }
        if let network = error as? URLError, [.timedOut, .networkConnectionLost, .cannotConnectToHost,
            .dnsLookupFailed, .cannotFindHost, .cannotParseResponse, .badServerResponse, .cannotDecodeContentData].contains(network.code) {
            return 650_000_000
        }
        return nil
    }

    static func load<T>(force: Bool, manifestID: String, retryWindow: TimeInterval = .infinity,
                        operation: (Bool) async throws -> T) async throws -> T {
        let started = ProcessInfo.processInfo.systemUptime
        try Task.checkCancellation()
        do { return try await operation(force) }
        catch {
            try Task.checkCancellation()
            guard let delay = retryDelay(error, manifestID: manifestID),
                  ProcessInfo.processInfo.systemUptime - started + Double(delay) / 1e9 <= retryWindow else { throw error }
            try await Task.sleep(nanoseconds: delay)
            try Task.checkCancellation()
            return try await operation(true)
        }
    }
}

/// Filter provider JSON before Kotlin mapping. A preview maps only the visible subset.
struct ExtensionDiscoveryFilter: Hashable, Sendable {
    var minimumRating: Double?
    var yearFrom: Int?
    var yearTo: Int?
    var runtimeFrom: Int?
    var runtimeTo: Int?
    var sort = "popularity.desc"
    var activeCount: Int {
        (minimumRating == nil ? 0 : 1) + (yearFrom == nil && yearTo == nil ? 0 : 1) +
            (runtimeFrom == nil && runtimeTo == nil ? 0 : 1) + (sort == "popularity.desc" ? 0 : 1)
    }
    var key: String { "\(minimumRating ?? -1):\(yearFrom ?? -1):\(yearTo ?? -1):\(runtimeFrom ?? -1):\(runtimeTo ?? -1):\(sort)" }
    func data(_ data: Data, limit: Int? = nil, manifestID: String = "") throws -> Data {
        try filteredData(ExtensionCataloguePage(data, manifestID: manifestID), limit: limit)
    }
    func filteredData(_ page: ExtensionCataloguePage, limit: Int? = nil) throws -> Data {
        var rows = page.rows.enumerated().filter { _, value in
            if let minimumRating, (Self.number(value["imdbRating"]) ?? -1) < minimumRating { return false }
            let year = Self.year(value)
            if let yearFrom, (year ?? -1) < Double(yearFrom) { return false }
            if let yearTo, (year ?? .infinity) > Double(yearTo) { return false }
            let runtime = Self.number(value["runtime"]) ?? Double(Self.text(value["runtime"]).split(separator: " ").first ?? "")
            if let runtimeFrom, (runtime ?? -1) < Double(runtimeFrom) { return false }
            if let runtimeTo, (runtime ?? .infinity) > Double(runtimeTo) { return false }
            return true
        }
        if sort != "popularity.desc" {
            rows.sort { left, right in
                let key = sort.hasPrefix("primary_release_date") ? "releaseInfo" : "imdbRating"
                let a = key == "releaseInfo" ? Self.year(left.element) : Self.number(left.element[key])
                let b = key == "releaseInfo" ? Self.year(right.element) : Self.number(right.element[key])
                if a == b { return left.offset < right.offset }
                guard let a else { return false }; guard let b else { return true }
                return sort.hasSuffix(".asc") ? a < b : a > b
            }
        }
        return try JSONSerialization.data(withJSONObject: ["metas": rows.prefix(limit ?? rows.count).map(\.element)])
    }
    private static func text(_ value: Any?) -> String { (value as? String) ?? (value as? NSNumber)?.stringValue ?? "" }
    private static func number(_ value: Any?) -> Double? { Double(text(value)) }
    private static func year(_ value: [String: Any]) -> Double? {
        Double(String(text(value["releaseInfo"] ?? value["year"] ?? value["released"]).prefix(4)))
    }
}
