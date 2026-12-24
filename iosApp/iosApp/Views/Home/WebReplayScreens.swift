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
    private var openRelated: ((String) -> Void)? {
        // Keep related games in the same navigation stack as the iPad player presenter.
        if #available(iOS 26.0, *), UIDevice.current.userInterfaceIdiom == .pad {
            return { router.navigate(to: .webReplay(id: $0)) }
        }
        return nil
    }
    var body: some View {
        AppleWebReplayDetail(id: id, openRelated: openRelated, play: { url, title, token in
            router.navigate(to: .player(streamUrl: url, title: title, playbackToken: token))
        }).localizedNavigationTitle("Sports Replay")
    }
}
