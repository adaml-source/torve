import Foundation

/// Manual source identity survives title collisions and catalogue refreshes.
/// An earlier autoplay suggestion must not hide status for the source just tapped.
enum AppleOpeningSourcePolicy {
    static func source<Source>(manual: Source?, automatic: Source?, preparingTitle: String?,
                               candidates: [Source], title: (Source) -> String) -> Source? {
        if let preparingTitle {
            if let manual, title(manual) == preparingTitle { return manual }
            if let automatic, title(automatic) == preparingTitle { return automatic }
            return candidates.first { title($0) == preparingTitle }
        }
        return manual ?? automatic
    }
}
