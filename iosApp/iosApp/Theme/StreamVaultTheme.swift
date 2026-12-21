import SwiftUI

enum SVColor {
    static let amber = AppleAccessTheme.accent
    static let emerald = Color(red: 0.2, green: 0.78, blue: 0.55)
    static let obsidian = AppleAccessTheme.background
    static let surface = Color(uiColor: .secondarySystemBackground)
    static let surfaceVariant = Color(uiColor: .tertiarySystemBackground)
    static let onSurface = Color.primary
    static let onSurfaceVariant = Color.secondary
    static let error = Color(red: 0.93, green: 0.29, blue: 0.29)
    static let rating = Color.yellow
}

enum SVFont {
    static let heroTitle = Font.largeTitle.bold()
    static let sectionTitle = Font.title3.weight(.semibold)
    static let cardTitle = Font.subheadline.weight(.medium)
    static let caption = Font.caption
    static let pill = Font.caption.weight(.semibold)
}
