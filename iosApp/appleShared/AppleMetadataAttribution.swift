import SwiftUI
import shared

enum AppleMetadataCapabilities {
    static let availability = false
}

/// Visible alongside catalogue data as required by the metadata providers.
struct AppleMetadataAttribution: View {
    #if os(tvOS)
    @State private var creditURL: String?
    #endif
    var body: some View {
        if !ExtensionRuntimePolicy.shared.userMetadataOnly {
        VStack(alignment: .leading, spacing: 6) {
            #if os(tvOS)
            HStack {
                Text("Metadata provided by")
                Button("TheTVDB") { creditURL = "https://thetvdb.com" }
                Text("and")
                Button("Trakt") { creditURL = "https://trakt.tv" }
            }
            .sheet(isPresented: Binding(get: { creditURL != nil }, set: { if !$0 { creditURL = nil } })) {
                VStack(spacing: 24) {
                    Text(creditURL ?? "").font(AppleTypography.title2)
                    TVQRCode(value: creditURL ?? "").frame(width: 340, height: 340)
                    Button("Done") { creditURL = nil }
                }.padding(48)
            }
            #else
            HStack(spacing: 4) {
                Text("Metadata provided by")
                Link("TheTVDB", destination: URL(string: "https://thetvdb.com")!)
                Text("and")
                Link("Trakt", destination: URL(string: "https://trakt.tv")!)
            }
            #endif
            Text("Please consider adding missing information or subscribing to TheTVDB.")
        }
        .font(AppleTypography.caption).foregroundStyle(.secondary)
        .accessibilityIdentifier("metadata.attribution")
        }
    }
}

struct AppleMetadataAvailabilityNotice: View {
    var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            Label("Availability is unavailable", systemImage: "info.circle").font(AppleTypography.headline)
            Text("The current metadata providers do not supply streaming-service availability for this app. Search and title details are available.")
                .foregroundStyle(.secondary)
            AppleMetadataAttribution()
        }.padding().accessibilityIdentifier("metadata.availability.unavailable")
    }
}
