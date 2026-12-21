import SwiftUI
import shared

struct WebReplayBrowserScreen: View {
    @Environment(AppRouter.self) private var router
    var body: some View {
        AppleWebReplayBrowser(configure: { router.navigate(to: .webReplaySettings) },
            open: { router.navigate(to: .webReplay(id: $0.id)) })
            .localizedNavigationTitle("Sports Replays")
    }
}
struct WebReplayDetailScreen: View {
    let id: String
    @Environment(AppRouter.self) private var router
    var body: some View {
        AppleWebReplayDetail(id: id, play: { url, title, token in
            router.navigate(to: .player(streamUrl: url, title: title, playbackToken: token))
        }).localizedNavigationTitle("Sports Replay")
    }
}
