import SwiftUI
import shared

struct HomeNowStreamingRow: View {
    let title: String
    let presetId: String?
    @StateObject private var store = AppleStreamingServicesStore()
    @Environment(AppRouter.self) private var router

    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            SectionHeader(title: title) { router.navigate(to: .nowStreaming) }
                .accessibilityIdentifier("streaming.seeAll")
            AppleStreamingServiceFilters(store: store) { router.navigate(to: .streamingServices) }
            if !store.state.items.isEmpty {
                HorizontalShelf(preferSuppliedArtwork: true, items: Array(store.state.items.prefix(20)),
                    onItemTap: { router.navigate(to: .media($0)) }, presetId: presetId, discovery: true)
            }
            NowStreamingStatus(store: store)
        }
        .task { store.catalogue.activate() }
    }
}

struct NowStreamingBrowseScreen: View {
    @StateObject private var store = AppleStreamingServicesStore()
    @Environment(AppRouter.self) private var router
    @State private var mediaType = "all"
    private var items: [MediaItem] {
        store.state.items.filter { mediaType == "all" || ($0.type == .series ? "series" : "movie") == mediaType }
    }
    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 16) {
                AppleStreamingServiceFilters(store: store) { router.navigate(to: .streamingServices) }
                Picker("Content type", selection: $mediaType) {
                    Text("All").tag("all")
                    Text("Movies").tag("movie")
                    Text("TV Shows").tag("series")
                }.pickerStyle(.segmented).padding(.horizontal)
                    .accessibilityIdentifier("streaming.mediaType")
                LazyVGrid(columns: [GridItem(.adaptive(minimum: 112), spacing: 12)], alignment: .leading, spacing: 20) {
                    ForEach(items, id: \.appleGridID) { item in
                        Button { router.navigate(to: .media(item)) } label: {
                            PosterCard(item: item, preferSuppliedArtwork: true)
                        }.buttonStyle(.plain).accessibilityIdentifier("streaming.result.\(item.appleGridID)")
                    }
                }.padding(.horizontal)
                NowStreamingStatus(store: store)
                if items.isEmpty && !store.state.items.isEmpty && !store.state.loading {
                    Text("No titles match this filter.").font(.callout).foregroundStyle(.secondary).padding(.horizontal)
                }
                if store.state.hasMore && !store.state.loading {
                    Button("Load more results") { store.catalogue.loadMore() }
                        .frame(maxWidth: .infinity, minHeight: 44).padding(.horizontal)
                        .accessibilityIdentifier("streaming.loadMore")
                }
            }.padding(.bottom, 24)
        }.localizedNavigationTitle("Now streaming").applePersonalBackground()
            .refreshable { store.catalogue.refresh() }
    }
}

private struct NowStreamingStatus: View {
    @ObservedObject var store: AppleStreamingServicesStore
    var body: some View {
        Group {
            if let error = store.state.error {
                HStack {
                    AppleUIText(error).font(.callout).foregroundStyle(.secondary)
                    Button("Try again") { store.catalogue.refresh() }.frame(minHeight: 44)
                }
            } else if !store.state.enabled {
                Text("Install and enable Streaming Catalogs in Extensions to browse your streaming services.")
                    .font(.callout).foregroundStyle(.secondary)
            } else if store.services.isEmpty {
                Text("Use the cog to choose your favourite streaming services.").font(.callout).foregroundStyle(.secondary)
            } else if store.state.loading && store.state.items.isEmpty {
                Text("Loading your streaming catalogues…").font(.callout).foregroundStyle(.secondary)
            } else if store.state.items.isEmpty {
                Text("No titles are available from these services. Check your extension configuration or choose another service.")
                    .font(.callout).foregroundStyle(.secondary)
            }
        }.padding(.horizontal)
    }
}
