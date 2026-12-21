import SwiftUI

/// A control layer over artwork. Native Liquid Glass supplies refraction and interaction.
/// Older systems use material, while accessibility settings keep the surface opaque.
struct AppleGlassSurface: ViewModifier {
    var radius: CGFloat = 28
    var prominent = false
    var active = false
    var interactive = true
    @Environment(\.isEnabled) private var enabled
    @Environment(\.colorScheme) private var colorScheme
    @Environment(\.accessibilityReduceTransparency) private var reduceTransparency
    @Environment(\.colorSchemeContrast) private var contrast

    private var shape: RoundedRectangle { RoundedRectangle(cornerRadius: radius, style: .continuous) }
    private var solid: Color { colorScheme == .dark ? Color(white: 0.16) : Color(white: 0.95) }

    @ViewBuilder func body(content: Content) -> some View {
        if reduceTransparency || contrast == .increased {
            decorated(content.background(solid, in: shape))
        } else if #available(iOS 26.0, tvOS 26.0, *) {
            decorated(content.glassEffect(.regular
                .tint(prominent && enabled ? AppleAccessTheme.accent.opacity(active ? 0.22 : 0.12) : .clear)
                .interactive(interactive && enabled), in: shape))
        } else {
            decorated(content.background(.regularMaterial, in: shape)
                .background(prominent && enabled ? AppleAccessTheme.accent.opacity(0.08) : .clear, in: shape))
        }
    }

    private func decorated<V: View>(_ content: V) -> some View {
        content
            .overlay(shape.strokeBorder(LinearGradient(
                colors: [Color.white.opacity(active ? 0.65 : 0.25), Color.white.opacity(0.06),
                         Color.white.opacity(active ? 0.28 : 0.12)],
                startPoint: .topLeading, endPoint: .bottomTrailing), lineWidth: 1))
            .overlay(shape.strokeBorder(active ? AppleAccessTheme.accent.opacity(0.8) : .clear,
                                       lineWidth: contrast == .increased ? 3 : 1.5))
            .shadow(color: AppleAccessTheme.accent.opacity(active && enabled ? 0.16 : 0), radius: 18)
            .shadow(color: .black.opacity(colorScheme == .dark ? 0.22 : 0.08), radius: active ? 16 : 9, y: 5)
            .contentShape(shape)
    }
}

/// Keep adjacent glass controls in a single compositor without merging their hit targets.
struct AppleGlassControlGroup<Content: View>: View {
    var spacing: CGFloat = 8
    @ViewBuilder let content: () -> Content
    @Environment(\.accessibilityReduceTransparency) private var reduceTransparency
    var body: some View {
        if #available(iOS 26.0, tvOS 26.0, *), !reduceTransparency {
            GlassEffectContainer(spacing: spacing, content: content)
        } else { content() }
    }
}
