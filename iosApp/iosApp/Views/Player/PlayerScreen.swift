import SwiftUI
import shared
struct PlayerScreen: View {
    let streamUrl: String
    let title: String
    var fallbackUrl = ""
    var playbackToken: String? = nil
    var isLive = false
    @Environment(AppRouter.self) private var router
    @State private var submitted = false
    var body: some View {
        // Pending premium routes launch through the root host after access is granted.
        Color.clear.task {
            guard !submitted, AppleFeatureAccess.allowed else { return }
            submitted = true
            router.back()
            router.navigate(to: isLive ? .channelPlayer(channelUrl: streamUrl, channelName: title) :
                .player(streamUrl: streamUrl, title: title, fallbackUrl: fallbackUrl, playbackToken: playbackToken))
        }.applePremiumFeature(.playback).navigationTitle(title)
    }
}
