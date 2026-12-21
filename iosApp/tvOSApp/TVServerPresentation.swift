import Foundation

/// Pure presentation rules also exercised by the native regression checks.
enum TVServerPresentation {
    static func serverName(_ value: String, ordinal: Int, serverLabel: String = "Server") -> String {
        let name = value.trimmingCharacters(in: .whitespacesAndNewlines)
        let address = name.contains("://") || name.lowercased().contains(".plex.direct") ||
            name.range(of: #"^\d{1,3}(\.\d{1,3}){3}(:\d+)?$"#, options: .regularExpression) != nil
        return name.isEmpty || address ? "\(serverLabel) \(ordinal)" : name
    }
    static func metadata(year: Int?, runtimeMinutes: Int?, certification: String?, quality: String?, locale: Locale = .current) -> String {
        var parts = [year.map(String.init)] .compactMap { $0 }
        if let minutes = runtimeMinutes, minutes > 0 {
            parts.append(Duration.seconds(minutes * 60).formatted(.units(allowed: [.hours, .minutes], width: .abbreviated).locale(locale)))
        }
        parts += [certification, quality].compactMap { $0?.trimmingCharacters(in: .whitespacesAndNewlines) }.filter { !$0.isEmpty }
        return parts.joined(separator: "  ·  ")
    }
    static func canRate(serverRating: Bool, tmdbID: Int?) -> Bool { serverRating || (tmdbID ?? 0) > 0 }
}
