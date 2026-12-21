import Foundation
import Combine
import shared

enum ChannelCountry {
    static var other: String { CategoryNameCleaner.shared.otherCountryFilter }

    static func filters(for categories: [ChannelCategory]) -> [String] {
        let values = Set(categories.map { AppleChannelBrowsePolicy.shared.countryCode(category: $0) ?? other })
        return values.subtracting([other]).sorted { label($0) < label($1) } + (values.contains(other) ? [other] : [])
    }

    static func label(_ code: String?) -> String {
        guard let code, !code.isEmpty, code != other else { return String(localized: "Other") }
        let normalized = code.uppercased() == "UK" ? "GB" : code.uppercased()
        let letters = normalized.unicodeScalars
        let flag = letters.count == 2 && letters.allSatisfy({ (65...90).contains(Int($0.value)) })
            ? letters.compactMap { UnicodeScalar(127397 + $0.value) }.map { String($0) }.joined() : ""
        return "\(flag) \(Locale.current.localizedString(forRegionCode: normalized) ?? normalized)".trimmingCharacters(in: .whitespaces)
    }
}

/// Keep the Kotlin collection bridge and country lookups out of scrolling
/// and switch bindings. Only publish changes that affect this list.
@MainActor
final class LiveCategoryIndex: ObservableObject {
    struct Country: Identifiable, Equatable {
        let id: String
        let label: String
        let names: [String]
        let enabledCount: Int
        let total: Int
        let matchesByName: Bool

        func matching(_ term: String) -> Country? {
            guard !term.isEmpty, !label.localizedCaseInsensitiveContains(term) else { return self }
            let matches = names.filter { $0.localizedCaseInsensitiveContains(term) }
            guard !matches.isEmpty else { return nil }
            return Country(id: id, label: label, names: matches, enabledCount: enabledCount, total: total, matchesByName: true)
        }
    }

    @Published private(set) var sections: [Country] = []
    @Published private(set) var hidden: Set<String> = []
    private var labels = [String: String]()
    private var all: [Country] = []
    private var query = ""
    private weak var last: ChannelsUiState?

    func update(_ state: ChannelsUiState) {
        guard state !== last else { return }
        last = state
        let disabled = Set(state.hiddenCategories)
        var groups = [String: [String]]()
        for category in state.allCategories {
            groups[category.countryCode ?? "", default: []].append(category.name)
        }
        let next = groups.map { code, names in
            let label = labels[code] ?? ChannelCountry.label(code)
            labels[code] = label
            let visible = names.reduce(0) { count, name in count + (disabled.contains(name) ? 0 : 1) }
            return Country(id: code, label: label, names: names, enabledCount: visible, total: names.count, matchesByName: false)
        }.sorted { a, b in
            if a.id.isEmpty != b.id.isEmpty { return b.id.isEmpty }
            return a.label < b.label
        }
        if hidden != disabled { hidden = disabled }
        guard next != all else { return }
        all = next
        applyFilter()
    }

    func search(_ text: String) {
        let term = text.trimmingCharacters(in: .whitespacesAndNewlines)
        guard term != query else { return }
        query = term
        applyFilter()
    }

    private func applyFilter() {
        sections = query.isEmpty ? all : all.compactMap { $0.matching(query) }
    }
}
