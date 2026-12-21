#if DEBUG && os(iOS)
import SwiftUI
import shared

/// Production pages with live catalogue results and a real shared Home loader.
struct AppleGridLayoutReview: View {
    @State private var router = AppRouter()
    var body: some View {
        NavigationStack {
            List {
                NavigationLink("Search") { SearchScreen() }.accessibilityIdentifier("gridReview.search")
                NavigationLink("See All") { SeeAllScreen(title: "Popular Movies", category: "POPULAR_MOVIES", mediaType: "movie") }
                    .accessibilityIdentifier("gridReview.seeAll")
                NavigationLink("Home row counts") { AppleHomeRowCountReview() }.accessibilityIdentifier("gridReview.home")
            }.navigationTitle("Poster layout check")
        }.environment(router)
    }
}

private struct AppleHomeRowCountReview: View {
    @StateObject private var home = HomeViewModelWrapper()
    var body: some View {
        List {
            ForEach(["popular-movies", "top-rated"], id: \.self) { id in
                Text(String(home.state.shelves.first(where: { $0.id == id })?.items.count ?? 0))
                    .accessibilityIdentifier("gridReview.home.count.\(id)")
            }
        }.navigationTitle("Live Home counts")
    }
}
#endif
