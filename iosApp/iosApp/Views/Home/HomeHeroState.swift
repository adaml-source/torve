import Foundation

/// Slide values live above lazy cells. Arriving fields update the retained value;
/// selecting another slide never clears it or delays an empty field's recovery.
struct HomeHeroState<Value> {
    private var entries: [String: Value] = [:]
    private(set) var scope = ""
    private(set) var selected: String?

    mutating func configure(scope: String, ids: [String], selected: String?) {
        if self.scope != scope { entries = [:]; self.scope = scope; self.selected = nil }
        let retained = Set(ids)
        entries = entries.filter { retained.contains($0.key) }
        select(selected)
    }
    mutating func seed(_ value: Value, id: String) {
        if entries[id] == nil { entries[id] = value }
    }
    mutating func update(id: String, _ change: (inout Value) -> Void) {
        guard var value = entries[id] else { return }
        change(&value); entries[id] = value
    }
    mutating func select(_ id: String?) {
        selected = id
    }
    func value(id: String) -> Value? { entries[id] }
}

/// One spot for playback, followed by distinct recommendations from this profile.
/// Keep identity resolution independent of the order in which images arrive.
enum HomeSpotlight {
    enum Source: String {
        case trending = "Trending"
        case release = "New releases"
        case upcoming = "Upcoming"
        case popular = "Popular"
        case featured = "Featured"

        // An extension may put a whole back catalogue under a release heading.
        // Never describe a past release as upcoming or an old series as new.
        func verified(year: Int?, releaseDate: String?, today: String) -> Source {
            guard self == .release || self == .upcoming, let current = Int(today.prefix(4)) else { return self }
            let date = String((releaseDate ?? "").prefix(10))
            let released = date.count == 10 && date[date.index(date.startIndex, offsetBy: 4)] == "-"
            if let year = year ?? Int(date.prefix(4)), year < current { return .featured }
            if self == .upcoming { return released && date <= today ? .featured : self }
            if (year ?? current) > current || (released && date > today) { return .upcoming }
            return self
        }

        static func catalogue(_ title: String) -> Source {
            let name = title.lowercased()
            if ["upcoming", "coming soon", "demnächst"].contains(where: name.contains) { return .upcoming }
            if ["trending", "im trend", "tendances"].contains(where: name.contains) { return .trending }
            if ["new releases", "latest releases", "newly released", "neuerscheinungen", "now playing"].contains(where: name.contains) { return .release }
            if ["popular", "beliebt"].contains(where: name.contains) { return .popular }
            return .featured
        }
    }

    struct Pick {
        let id: String
        let aliases: Set<String>
        let series: Bool
        let source: Source
    }

    static func discovery(_ ranked: [Pick], excluding playing: Set<String>, day: Int) -> [Pick] {
        var seen = playing
        var pool = ranked.filter { pick in
            guard seen.isDisjoint(with: pick.aliases) else { return false }
            seen.formUnion(pick.aliases)
            return true
        }
        var result: [Pick] = []
        // Rotate within the leading results once per local day. Keep the order
        // stable on redraws, and alternate movies and shows when possible.
        let priorities: [Source] = [.trending, .release, .upcoming, .popular]
        for category in priorities + Array(repeating: Source.featured, count: 7) {
            guard !pool.isEmpty, result.count < 7 else { break }
            let matches = pool.indices.filter { category == .featured || pool[$0].source == category }
            guard !matches.isEmpty else { continue }
            let alternate = matches.filter { pool[$0].series != result.last?.series }
            let indices = alternate.isEmpty ? matches : alternate
            let index = indices[day % min(3, indices.count)]
            result.append(pool.remove(at: index))
        }
        return result
    }

    static func order(queue: [String], ready: [String]) -> [String] {
        guard let first = queue.first else { return ready }
        return Array(([first] + ready + Array(queue.dropFirst())).prefix(5))
    }
}
