enum PhoneTab: String, CaseIterable {
    case home = "Home", browse = "Browse", search = "Search", channels = "Channels", library = "Library"

    static func order(from saved: String) -> [PhoneTab] {
        var tabs = [PhoneTab]()
        for item in saved.split(separator: ",") {
            if let tab = PhoneTab(rawValue: String(item)), !tabs.contains(tab) { tabs.append(tab) }
        }
        return tabs + allCases.filter { !tabs.contains($0) }
    }

    func moved(in tabs: [PhoneTab], to index: Int) -> [PhoneTab] {
        guard let source = tabs.firstIndex(of: self), tabs.indices.contains(index) else { return tabs }
        var reordered = tabs
        reordered.remove(at: source)
        reordered.insert(self, at: index)
        return reordered
    }
}
