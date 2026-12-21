#if DEBUG
import SwiftUI

/// Exercises the production player and return bar with an original local film.
struct TVPlaybackRetentionReview: View {
    @ObservedObject private var session = TVPlaybackSession.shared
    @ObservedObject private var engine = TVPlaybackSession.shared.engine
    @State private var presented = false
    var body: some View {
        VStack(alignment: .leading, spacing: 24) {
            Text("Playback continuity check").font(AppleTypography.title)
            Button("Play original local film") {
                _ = session.begin(url: "http://127.0.0.1:18174/playback.mp4", title: "Original local film",
                    fallback: "", token: nil, start: 0, onNext: nil, onChannel: nil)
                if ProcessInfo.processInfo.arguments.contains("--review-engine=native") { engine.changeMode(.native) }
                presented = true
            }.accessibilityIdentifier("retention.start")
            Text("Playback state").accessibilityIdentifier("retention.state")
                .accessibilityValue(engine.reviewState + ";session=\(session.request?.id.uuidString ?? "none");playing=\(engine.playing);minimized=\(session.minimized);active=\(session.request != nil)")
            Spacer()
        }.padding(48).frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topLeading)
            .fullScreenCover(isPresented: $presented, onDismiss: { session.presentationDidDismiss() }) {
                ApplePlayerView(url: "http://127.0.0.1:18174/playback.mp4", title: "Original local film")
            }
    }
}
#endif
