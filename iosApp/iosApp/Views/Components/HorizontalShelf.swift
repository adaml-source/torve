import SwiftUI
import shared

struct HorizontalShelf: View {
    var preferSuppliedArtwork = false
    @ObservedObject private var preferences = ApplePreferencesStore.shared
    @Environment(\.dynamicTypeSize) private var dynamicTypeSize
    let items: [MediaItem]
    let onItemTap: (MediaItem) -> Void
    var cardWidth: CGFloat? = nil
    var presetId: String? = nil
    var discovery = false
    var onItemAppear: ((MediaItem) -> Void)? = nil

    private func prepareArtwork(after item: MediaItem? = nil) async {
        let start = item.flatMap { current in items.firstIndex(where: { $0.appleShelfID == current.appleShelfID }) } ?? 0
        let landscape = preferences.style(presetID: presetId).size.orientation == .landscape
        await ApplePosterPreparation.prepare(Array(items.dropFirst(start).prefix(12)),
            language: preferences.state.appLanguage.code, landscape: landscape)
    }

    private func width(available: CGFloat) -> CGFloat {
        if let cardWidth { return cardWidth }
        let style = preferences.style(presetID: presetId)
        // Explicit sizes and per-row presets remain authoritative.
        guard discovery, style.size.preset == .m, style.size.orientation == .portrait, presetId == nil else {
            return preferences.width(presetID: presetId)
        }
        let spacing = CGFloat(style.appearance.cardSpacingDp)
        let count: CGFloat = dynamicTypeSize.isAccessibilitySize ? 2 : 3
        return min(dynamicTypeSize.isAccessibilitySize ? 210 : 160, max(100, (available - 32 - spacing * (count - 1)) / count))
    }

    var body: some View {
        ScrollView(.horizontal, showsIndicators: false) {
            LazyHStack(alignment: .top, spacing: CGFloat(preferences.style(presetID: presetId).appearance.cardSpacingDp)) {
                ForEach(items, id: \.appleShelfID) { item in
                    if let notice = item.catalogueNotice {
                        AppleCatalogueNotice(message: notice).frame(width: 320)
                    } else {
                    Button { onItemTap(item) } label: {
                        PosterCard(item: item, presetId: presetId, preferSuppliedArtwork: preferSuppliedArtwork)
                            .containerRelativeFrame(.horizontal) { available, _ in width(available: available) }
                    }
                    .buttonStyle(.plain)
                    .accessibilityIdentifier("shelf.title.\(item.appleShelfID)")
                    .onAppear { onItemAppear?(item) }
                    .task(id: item.appleShelfID + ":" + preferences.state.appLanguage.code + ":\(preferences.style(presetID: presetId).size.orientation == .landscape)") {
                        // Look ahead within the current row as it scrolls into view.
                        await prepareArtwork(after: item)
                    }
                    }
                }
            }
            .padding(.horizontal)
        }
    }
}

extension MediaItem {
    var appleShelfID: String { "\(type.name):\(id)" }
}
