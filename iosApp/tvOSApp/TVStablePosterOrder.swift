/// Background metadata and paging must not move cards already being browsed.
/// Explicit sort/filter choices start a new ordered snapshot.
struct TVStablePosterOrder {
    private(set) var ids: [String] = []
    mutating func update(_ incoming: [String], reset: Bool = false) {
        var seen = Set<String>()
        let unique = incoming.filter { seen.insert($0).inserted }
        if reset { ids = unique; return }
        let present = Set(unique)
        let retained = ids.filter { present.contains($0) }
        let retainedSet = Set(retained)
        ids = retained + unique.filter { !retainedSet.contains($0) }
    }
    func ordered<T>(_ items: [T], id: (T) -> String) -> [T] {
        var copy = self
        copy.update(items.map(id))
        let byID = Dictionary(items.map { (id($0), $0) }, uniquingKeysWith: { first, _ in first })
        return copy.ids.compactMap { byID[$0] }
    }
}
