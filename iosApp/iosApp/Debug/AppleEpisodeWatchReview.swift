#if DEBUG && os(iOS)
import SwiftUI
import shared

/// Runs the production selector and repositories in the existing isolated review account.
struct AppleEpisodeWatchReview: View {
    @StateObject private var wrapper = DetailViewModelWrapper()

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 16) {
                    Text("Episode watch controls").font(.title2)
                    EpisodeSelector(wrapper: wrapper, onOpenSources: { _, _ in })
                }.padding(16)
            }.background(AppleAccessTheme.background.ignoresSafeArea())
        }.preferredColorScheme(.dark).task {
            let fixture = """
            {"id":"ios-episode-watch-review","type":"SERIES","title":"Episode watch controls",
             "seasons":[{"seasonNumber":22,"episodeCount":3,"episodes":[
                {"episodeNumber":1,"name":"First episode"},
                {"episodeNumber":4,"name":"Fourth episode"},
                {"episodeNumber":7,"name":"Seventh episode"}]}]}
            """
            wrapper.viewModel.loadExtensionDetail(json: fixture)
            wrapper.viewModel.selectExtensionSeason(number: 22)
        }
    }
}
#endif
