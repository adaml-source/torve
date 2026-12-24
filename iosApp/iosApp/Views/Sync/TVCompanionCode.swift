import Foundation

struct TVCompanionCode {
    enum Action { case signIn, pair }
    private(set) var action: Action = .signIn
    var value = ""

    var code: String? {
        let trimmed = value.trimmingCharacters(in: .whitespacesAndNewlines)
        guard trimmed.utf8.count == 6, trimmed.utf8.allSatisfy({
            (48...57).contains($0) || (65...90).contains($0) || (97...122).contains($0)
        }) else { return nil }
        return trimmed.uppercased()
    }

    mutating func choose(_ next: Action) {
        guard action != next else { return }
        value = ""
        action = next
    }

    mutating func scan(_ raw: String) -> Bool {
        value = ""
        guard let separator = raw.firstIndex(of: ":") else { return false }
        let next: Action
        switch raw[..<separator] {
        case "torve-signin": next = .signIn
        case "torve-pair": next = .pair
        default: return false
        }
        value = String(raw[raw.index(after: separator)...])
        guard let code else { value = ""; return false }
        action = next
        value = code
        return true
    }
}
