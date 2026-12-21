import SwiftUI
import shared

struct TVNowStreamingContent: View {
    @StateObject private var store = AppleStreamingServicesStore()
    @ObservedObject private var preferences = ApplePreferencesStore.shared
    var presetId: String? = nil
    var browse = false
    var focusBinding: FocusState<String?>.Binding? = nil
    let configure: () -> Void
    let open: (MediaItem) -> Void
    var body: some View {
        AppleMetadataAvailabilityNotice()
    }
    @ViewBuilder private func posters(_ items: [MediaItem]) -> some View {
        ForEach(items, id: \.appleGridID) { item in
            AppleMediaCard(title: item.title, artwork: preferences.style(presetID: presetId).size.orientation == .landscape ? item.backdropUrl ?? item.posterUrl : item.posterUrl, releaseYear: item.year?.intValue,
                width: 200, ratings: preferences.ratings(item), mediaID: item.id,
                mediaType: item.type == .series ? "tv" : "movie", presetID: presetId,
                focusBinding: focusBinding, focusID: "streaming_\(item.appleGridID)", focusScaleLimit: 1.04) { open(item) }
        }
    }
}

struct TVNowStreamingBrowse: View {
    @Environment(\.dismiss) private var dismiss
    @StateObject private var store = AppleStreamingServicesStore()
    @State private var mediaType = "movie"
    @FocusState private var focus: String?
    let configure: () -> Void
    let open: (MediaItem) -> Void
    var body: some View {
        VStack(alignment: .leading, spacing: TVLayout.sectionGap) {
            HStack {
                Text("Streaming services").font(AppleTypography.title)
                Spacer()
                Button("Done") { dismiss() }.accessibilityIdentifier("streaming.done")
            }
            AppleMetadataAvailabilityNotice()
            Spacer()
        }.padding(TVLayout.pageInset)
            .background(AppleAccessTheme.background)
            .buttonStyle(AppleAccessButtonStyle())
            .onExitCommand { dismiss() }
    }
}

/// The Settings entry and Home cog both open this same editor and shared preferences.
struct TVStreamingServicesSettings: View {
    @StateObject private var store = AppleStreamingServicesStore()
    @ObservedObject private var preferences = ApplePreferencesStore.shared
    private let regions = ["US", "GB", "DE", "FR", "CA", "AU", "JP", "KR", "ES", "IT", "BR", "MX", "IN", "TR"]
    var body: some View {
        AppleMetadataAvailabilityNotice()
    }
}
