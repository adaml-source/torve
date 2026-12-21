import SwiftUI

/// The same semantic roles are used in TV pages, sheets and shared Apple screens.
/// iPhone keeps its Dynamic Type styles; TV uses a small reading-distance scale.
enum AppleTypography {
    #if os(tvOS)
    static let largeTitle = Font.system(size: 44, weight: .semibold)
    static let title = Font.system(size: 44, weight: .semibold)
    static let title2 = Font.system(size: 32, weight: .semibold)
    static let title3 = Font.system(size: 28, weight: .semibold)
    static let headline = Font.system(size: 24, weight: .semibold)
    static let body = Font.system(size: 24)
    static let callout = Font.system(size: 24)
    static let subheadline = Font.system(size: 23)
    static let footnote = Font.system(size: 23)
    static let caption = Font.system(size: 23)
    static let caption2 = Font.system(size: 23)
    #else
    static let largeTitle = Font.largeTitle
    static let title = Font.title
    static let title2 = Font.title2
    static let title3 = Font.title3
    static let headline = Font.headline
    static let body = Font.body
    static let callout = Font.callout
    static let subheadline = Font.subheadline
    static let footnote = Font.footnote
    static let caption = Font.caption
    static let caption2 = Font.caption2
    #endif
}

extension View {
    @ViewBuilder func appleTVTextEntry(_ title: String, text: Binding<String>, secure: Bool = false,
                                      commit: ((String) -> Void)? = nil) -> some View {
        #if os(tvOS)
        TVTextEntryControl(title: title, text: text, secure: secure, commit: commit)
        #else
        self
        #endif
    }
    @ViewBuilder func applePageTitle(_ title: String) -> some View {
        #if os(tvOS)
        modifier(TVLibraryNavigationChrome(title: title))
        #else
        navigationTitle(title)
        #endif
    }
}

/// Shared settings keep native iPhone forms. TV uses the same glass controls,
/// spacing and focus surfaces as Settings, without native Form row wrappers.
struct AppleSettingsForm<Content: View>: View {
    private let content: Content
    init(@ViewBuilder content: () -> Content) { self.content = content() }
    var body: some View {
        #if os(tvOS)
        ScrollView {
            VStack(alignment: .leading, spacing: TVLayout.contentGap) { content }
                .padding(TVLayout.pageInset).frame(maxWidth: 1400, alignment: .leading)
                .frame(maxWidth: .infinity, alignment: .center)
        }.font(AppleTypography.body).foregroundStyle(AppleAccessTheme.text)
            .buttonStyle(TVSettingsButtonStyle()).toggleStyle(TVSettingsToggleStyle())
            .frame(maxWidth: .infinity, maxHeight: .infinity)
            .background(AppleAccessTheme.background.ignoresSafeArea())
        #else
        Form { content }
        #endif
    }
}

#if os(tvOS)
enum TVLayout {
    static let pageInset: CGFloat = 48
    static let panelInset: CGFloat = 32
    static let groupInset: CGFloat = 24
    static let sectionGap: CGFloat = 32
    static let contentGap: CGFloat = 24
    static let rowGap: CGFloat = 16
    static let labelGap: CGFloat = 12
    static let controlHeight: CGFloat = 66
    static let compactHeight: CGFloat = 56
    static let controlFont = Font.system(size: 24, weight: .medium)
    static let compactFont = Font.system(size: 23, weight: .medium)
}

/// Install at every TV entry point, including sheets opened outside the main root.
/// Specialized poster/player controls can override this without changing text colors.
struct TVPageDefaults: ViewModifier {
    func body(content: Content) -> some View {
        content.font(AppleTypography.body)
            .frame(maxWidth: .infinity, maxHeight: .infinity)
            .background(AppleAccessTheme.background.ignoresSafeArea())
            .foregroundStyle(AppleAccessTheme.text)
            .tint(AppleAccessTheme.text)
            .buttonStyle(AppleAccessButtonStyle())
            .toggleStyle(TVSettingsToggleStyle())
    }
}

#endif
