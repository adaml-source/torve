import SwiftUI
import UIKit

enum AppleAccessTheme {
    static let background = Color(uiColor: UIColor { $0.userInterfaceStyle == .light ? UIColor(red: 0.96, green: 0.96, blue: 0.97, alpha: 1) : UIColor(red: 9/255, green: 11/255, blue: 16/255, alpha: 1) })
    static let surface = Color(uiColor: UIColor { traits in
        if traits.userInterfaceStyle == .light {
            #if os(tvOS)
            return UIColor(white: 1, alpha: 1)
            #else
            return .secondarySystemGroupedBackground
            #endif
        }
        return UIColor(red: 25/255, green: 28/255, blue: 35/255, alpha: 1)
    })
    static let text = Color.primary
    static let muted = Color.secondary
    static let accent = Color(red: 1, green: 202/255, blue: 83/255)
    static let action = Color(uiColor: UIColor { $0.userInterfaceStyle == .light
        ? UIColor(red: 0.50, green: 0.31, blue: 0.02, alpha: 1)
        : UIColor(red: 1, green: 202/255, blue: 83/255, alpha: 1) })
    static let border = Color.primary.opacity(0.12)
    #if os(tvOS)
    static let controlFont = TVLayout.controlFont
    static let panelTitleFont = AppleTypography.title2
    static let noteFont = AppleTypography.caption
    static let controlHeight = TVLayout.controlHeight
    static let panelPadding = TVLayout.panelInset
    #else
    static let controlFont = Font.body.weight(.medium)
    static let panelTitleFont = Font.title2.weight(.semibold)
    static let noteFont = Font.footnote
    static let controlHeight: CGFloat = 48
    static let panelPadding: CGFloat = 24
    #endif
}

/// Keep the original white-and-gold artwork legible on optional light surfaces.
struct TorveBrandmark: View {
    @Environment(\.colorScheme) private var colorScheme
    var body: some View {
        Image("TorveWordmark").resizable().scaledToFit()
            .padding(.horizontal, colorScheme == .light ? 12 : 0)
            .padding(.vertical, colorScheme == .light ? 6 : 0)
            .background(colorScheme == .light ? Color(white: 0.08) : .clear,
                        in: RoundedRectangle(cornerRadius: 12, style: .continuous))
            .accessibilityLabel("Torve")
    }
}

/// Clear controls retain their labels in every tint, focus and disabled state.
struct AppleAccessButtonStyle: ButtonStyle {
    enum Tone: Equatable { case primary, secondary, quiet }
    var tone: Tone = .secondary
    var expanded = false
    var compact = false
    private var controlHeight: CGFloat {
        #if os(tvOS)
        compact ? TVLayout.compactHeight : AppleAccessTheme.controlHeight
        #else
        compact ? 44 : AppleAccessTheme.controlHeight
        #endif
    }
    private var controlFont: Font {
        #if os(tvOS)
        compact ? TVLayout.compactFont : AppleAccessTheme.controlFont
        #else
        compact ? .system(size: 20, weight: .medium) : AppleAccessTheme.controlFont
        #endif
    }
    @Environment(\.isEnabled) private var enabled
    @Environment(\.isFocused) private var focused
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    func makeBody(configuration: Configuration) -> some View {
        let highlighted = enabled && (focused || configuration.isPressed)
        return surface(configuration.label
            .font(controlFont)
            .foregroundStyle(enabled ? (tone == .primary ? Color.black : AppleAccessTheme.text) : Color.primary.opacity(0.42))
            .padding(.horizontal, tone == .quiet || compact ? 16 : 24)
            .padding(.vertical, compact ? 6 : 10)
            .frame(minWidth: controlHeight, maxWidth: expanded ? .infinity : nil,
                   minHeight: controlHeight), highlighted: highlighted)
            #if os(iOS)
            .scaleEffect(reduceMotion ? 1 : configuration.isPressed ? 0.98 : focused ? 1.025 : 1)
            #endif
            .animation(reduceMotion ? nil : .easeOut(duration: 0.18), value: highlighted)
            .focusEffectDisabled()
    }

    @ViewBuilder private func surface<V: View>(_ label: V, highlighted: Bool) -> some View {
        if tone == .primary && enabled {
            label.background(AppleAccessTheme.accent, in: Capsule())
                .overlay(Capsule().strokeBorder(highlighted ? Color.primary : .clear, lineWidth: 3).padding(-5))
                .contentShape(Capsule())
        } else if tone == .quiet && !highlighted { label.contentShape(Capsule()) }
        else { label.modifier(AppleGlassSurface(radius: controlHeight / 2,
                                                prominent: tone == .primary, active: highlighted)) }
    }
}

struct AppleAccessPanel<Content: View>: View {
    private let content: Content
    init(@ViewBuilder content: () -> Content) { self.content = content() }
    var body: some View {
        content
            .padding(AppleAccessTheme.panelPadding)
            .frame(maxWidth: .infinity, alignment: .leading)
            .background(AppleAccessTheme.surface, in: RoundedRectangle(cornerRadius: 24))
            .overlay(RoundedRectangle(cornerRadius: 24).strokeBorder(Color.white.opacity(0.08), lineWidth: 1))
    }
}

struct AppleAccessIntroduction: View {
    var signedIn = false
    var body: some View {
        VStack(alignment: .leading, spacing: 24) {
            TorveBrandmark()
                #if os(tvOS)
                .frame(width: 224, height: 64, alignment: .leading)
                #else
                .frame(width: 150, height: 44, alignment: .leading)
                #endif
                .accessibilityLabel("Torve")
            AppleUIText(signedIn ? "Your Apple access" : "Your library.\nEvery screen.")
                #if os(tvOS)
                .font(.system(size: 52, weight: .semibold))
                #else
                .font(AppleTypography.largeTitle.weight(.semibold))
                #endif
                .foregroundStyle(AppleAccessTheme.text)
                .fixedSize(horizontal: false, vertical: true)
            AppleUIText(signedIn ? "Manage your subscription and the devices you use." : "Pick up where you left off.")
                .foregroundStyle(AppleAccessTheme.muted)
                .lineSpacing(4)
                .fixedSize(horizontal: false, vertical: true)
            if signedIn { HStack(spacing: 16) {
                Image(systemName: "iphone")
                Image(systemName: "ipad")
                Image(systemName: "appletv")
                Text("iPhone · iPad · Apple TV")
            }
            .font(AppleAccessTheme.noteFont)
            .foregroundStyle(AppleAccessTheme.muted)
            Text("One account · No Apple device limit")
                .font(AppleAccessTheme.noteFont)
                .foregroundStyle(AppleAccessTheme.text)
            }
        }
    }
}
