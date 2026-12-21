import SwiftUI

/// UIKit retains navigation titles even when SwiftUI's locale changes. Resolve
/// the title to a new String so the navigation preference updates immediately.
private struct LocalizedNavigationTitle: ViewModifier {
    @Environment(\.locale) private var locale
    let key: String

    func body(content: Content) -> some View {
        let language = locale.language.languageCode?.identifier ?? "en"
        let bundle = Bundle.main.path(forResource: language, ofType: "lproj")
            .flatMap(Bundle.init(path:)) ?? Bundle.main
        content.navigationTitle(bundle.localizedString(forKey: key, value: key, table: nil))
    }
}

extension View {
    func localizedNavigationTitle(_ key: String) -> some View {
        modifier(LocalizedNavigationTitle(key: key))
    }
}
