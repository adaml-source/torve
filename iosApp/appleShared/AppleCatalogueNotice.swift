import SwiftUI
import shared

struct AppleCatalogueNotice: View {
    let message: String
    #if os(iOS)
    @Environment(AppRouter.self) private var router
    #else
    @State private var settings = false
    #endif
    var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            Label("Extension needs attention", systemImage: "exclamationmark.triangle").font(AppleTypography.headline)
            AppleUIText(message).font(AppleTypography.body).foregroundStyle(.secondary).fixedSize(horizontal: false, vertical: true)
            #if os(iOS)
            Button("Manage extensions") { router.navigate(to: .addonManager) }
            #else
            Button("Manage extensions") { settings = true }
                .fullScreenCover(isPresented: $settings) { TVSettingsPanel(initialSection: "Content sources") }
            #endif
        }.padding(20).frame(maxWidth: .infinity, alignment: .leading)
            .background(.regularMaterial, in: RoundedRectangle(cornerRadius: 18))
            .accessibilityElement(children: .contain).accessibilityIdentifier("catalogue.notice")
    }
}
