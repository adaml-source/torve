import SwiftUI

/// Reload retained metadata without replacing the navigation stack or filters.
private struct AppleContentLanguageRefresh: ViewModifier {
    @ObservedObject private var preferences = ApplePreferencesStore.shared
    let refresh: () -> Void

    func body(content: Content) -> some View {
        content.onChange(of: preferences.state.appLanguage.code) { _, _ in refresh() }
    }
}

extension View {
    func onContentLanguageChange(_ refresh: @escaping () -> Void) -> some View {
        modifier(AppleContentLanguageRefresh(refresh: refresh))
    }
}
