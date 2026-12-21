import SwiftUI
import shared

struct StreamingServicesScreen: View {
    @StateObject private var store = AppleStreamingServicesStore()
    @Environment(AppRouter.self) private var router

    var body: some View {
        List {
            Section {
                Text("Choose which services appear in Now streaming. Available services and their country come from your installed Streaming Catalogs extension.")
                    .foregroundStyle(.secondary)
                Button("Configure streaming extension") { router.navigate(to: .addonManager) }
                    .accessibilityIdentifier("streaming.extensions")
            }
            Section("Your Services") {
                ForEach(store.availableServices) { service in
                    Toggle(isOn: Binding(
                        get: { store.selectedServiceIds.contains(service.id) },
                        set: { store.toggle(service, enabled: $0) }
                    )) {
                        HStack(spacing: 14) {
                            AppleCachedImage(url: store.logo(service.id)) { image in
                                image.resizable().scaledToFit()
                            } placeholder: {
                                Text(service.name).font(.caption.weight(.bold)).multilineTextAlignment(.center)
                            }.frame(width: 64, height: 48)
                                .background(service.brandColor, in: RoundedRectangle(cornerRadius: 10))
                                .clipShape(RoundedRectangle(cornerRadius: 10))
                            Text(service.name)
                        }
                    }.tint(SVColor.amber).accessibilityIdentifier("streaming.service.\(service.id)")
                }
                if store.availableServices.isEmpty {
                    Text("Install and enable Streaming Catalogs in Extensions to browse your streaming services.")
                        .foregroundStyle(.secondary)
                }
            }
        }.localizedNavigationTitle("Streaming Services")
            .task { store.catalogue.activate(); store.home.refreshProviderLogos() }
    }
}
