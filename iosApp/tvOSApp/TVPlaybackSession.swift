import SwiftUI
import Combine
import shared

/// Presentation changes never own or reload the media engine.
/// A return tapped during dismissal waits for that dismissal to finish.
struct TVPlaybackVisibility {
    enum Location: Equatable { case stopped, fullScreen, minimized }
    private(set) var location: Location = .stopped
    private(set) var isDismissing = false
    private var returnPending = false

    mutating func show() {
        if isDismissing {
            location = .minimized
            returnPending = true
        } else {
            location = .fullScreen
            returnPending = false
        }
    }

    mutating func minimize() {
        guard location != .stopped else { return }
        if location == .fullScreen { isDismissing = true }
        location = .minimized
        returnPending = false
    }

    mutating func stop() {
        if location == .fullScreen { isDismissing = true }
        location = .stopped
        returnPending = false
    }

    mutating func didDismiss() {
        guard isDismissing else { return }
        isDismissing = false
        if returnPending && location == .minimized { location = .fullScreen }
        returnPending = false
    }
}

@MainActor final class TVPlaybackSession: ObservableObject {
    static let shared = TVPlaybackSession()
    struct Request: Identifiable {
        var id = UUID()
        let url: String
        let title: String
        let fallback: String
        let token: String?
        let owner: String
        let onNext: ((ApplePlaybackIdentity) -> Void)?
        let onChannel: ((Int32) -> Void)?
        let isLive: Bool
        var initialTracks: AppleInitialTrackSelection? = nil
        var subtitleIdentity: ApplePlaybackIdentity? = nil
    }
    @Published private(set) var request: Request?
    @Published private var visibility = TVPlaybackVisibility()
    @Published private(set) var restoredHost: UUID?
    // AVKit's presentation controller also owns teardown behavior. Keep it with
    // the session so closing a page cannot rewind the retained native player.
    lazy var nativeVideoController = AppleNativeVideoContainer()
    var minimized: Bool { request != nil && visibility.location == .minimized }
    var showPlayer: Bool { request != nil && visibility.location == .fullScreen }
    private var subscriptions: Set<AnyCancellable> = []
    private var lastSaved: Double = 0
    private var saving = false
    private var finished = false
    private var continuation: (() -> Void)?
    lazy var engine: ApplePlaybackEngine = {
        let player = ApplePlaybackEngine()
        player.positionChanges.sink { [weak self] value in
            guard let self, self.request != nil, abs(value - self.lastSaved) >= 10 else { return }
            self.persist(finish: false)
        }.store(in: &subscriptions)
        player.$playing.removeDuplicates().sink { AppleUsageReporter.playbackActive = $0 }.store(in: &subscriptions)
        player.$ended.filter { $0 }.sink { [weak self] _ in self?.persist(finish: false) }.store(in: &subscriptions)
        Timer.publish(every: 1, on: .main, in: .common).autoconnect().sink { [weak self] _ in
            guard let self, let request = self.request else { return }
            if request.owner != AppleViewModels.shared.nativeFeatures().owner() || !AppleFeatureAccess.allowed { self.stop() }
        }.store(in: &subscriptions)
        return player
    }()

    func begin(url: String, title: String, fallback: String, token: String?, start: Double,
               onNext: ((ApplePlaybackIdentity) -> Void)?, onChannel: ((Int32) -> Void)?, isLive: Bool = false,
               initialTracks: AppleInitialTrackSelection? = nil, subtitleIdentity: ApplePlaybackIdentity? = nil) -> UUID {
        let owner = AppleViewModels.shared.nativeFeatures().owner()
        if let request, request.url == url, request.title == title, request.token == token, request.owner == owner,
           initialTracks == nil || request.initialTracks == initialTracks,
           subtitleIdentity == nil || request.subtitleIdentity == subtitleIdentity {
            visibility.show()
            return request.id
        }
        stop()
        let item = Request(url: url, title: title, fallback: fallback, token: token, owner: owner, onNext: onNext, onChannel: onChannel, isLive: isLive, initialTracks: initialTracks, subtitleIdentity: subtitleIdentity)
        request = item; restoredHost = nil; visibility = TVPlaybackVisibility(); visibility.show(); lastSaved = start; saving = false; finished = false
        let channels = AppleViewModels.shared.resolve(name: "ChannelsViewModel") as! ChannelsViewModel
        let live = isLive ? (channels.state.value as! ChannelsUiState).selectedChannel : nil
        if let live { channels.recordChannelViewed(channel: live) }
        if let address = URL(string: url) { engine.load(address, fallback: URL(string: fallback), start: start, token: token, channel: live, isLive: isLive, initialTracks: initialTracks, subtitleIdentity: subtitleIdentity) }
        return item.id
    }
    private var activeLiveRequest: Request? {
        guard let request, request.isLive, request.owner == AppleViewModels.shared.nativeFeatures().owner(),
              AppleFeatureAccess.allowed else { return nil }
        return request
    }
    func changeChannel(direction: Int32) {
        guard let current = activeLiveRequest else { return }
        let channels = AppleViewModels.shared.resolve(name: "ChannelsViewModel") as! ChannelsViewModel
        // The shared adjacent operation has already selected this channel and scheduled its guide lookup.
        guard let channel = channels.selectAdjacentChannel(direction: direction),
              let address = URL(string: channel.url) else { return }
        loadChannel(channel, address: address, title: channel.name, current: current, channels: channels)
    }
    func playChannel(_ channel: Channel, replayURL: String? = nil, programmeTitle: String? = nil) {
        guard let current = activeLiveRequest,
              let address = URL(string: replayURL ?? channel.url) else { return }
        let channels = AppleViewModels.shared.resolve(name: "ChannelsViewModel") as! ChannelsViewModel
        channels.selectChannel(channel: channel)
        loadChannel(channel, address: address, title: programmeTitle ?? channel.name, current: current, channels: channels)
    }
    private func loadChannel(_ channel: Channel, address: URL, title: String, current: Request, channels: ChannelsViewModel) {
        channels.recordChannelViewed(channel: channel)
        var updated = Request(url: address.absoluteString, title: title, fallback: "", token: nil,
            owner: current.owner, onNext: nil, onChannel: current.onChannel, isLive: true)
        updated.id = current.id; request = updated; lastSaved = 0
        engine.load(address, channel: channel)
    }
    func minimize(id: UUID?) {
        guard let request, id == request.id, visibility.location == .fullScreen else { return }
        persist(finish: false)
        visibility.minimize()
    }
    func restore(host: UUID) {
        restoredHost = host
        guard request != nil else { return }
        visibility.show()
    }
    func presentationClosed() {
        // The binding may be written after an explicit Back or Stop action.
        guard showPlayer else { return }
        minimize(id: request?.id)
    }
    func presentationDidDismiss() {
        visibility.didDismiss()
        let next = continuation; continuation = nil; next?()
    }
    func finish(then action: @escaping () -> Void) {
        let owner = request?.owner
        stop()
        continuation = {
            guard owner == AppleViewModels.shared.nativeFeatures().owner(), AppleFeatureAccess.allowed else { return }
            action()
        }
    }
    func stop() {
        continuation = nil
        guard request != nil else { return }
        persist(finish: true)
        AppleNewsServerPlayer.shared.stop(url: request?.url)
        request = nil; restoredHost = nil; visibility.stop()
        engine.stop(); AppleUsageReporter.playbackActive = false
    }
    func persist(finish: Bool) {
        guard !finished, let item = request, let token = item.token,
              engine.position.isFinite, engine.duration.isFinite, engine.duration > 0,
              finish || !saving else { return }
        let position = Int64(max(0, engine.position) * 1000), duration = Int64(engine.duration * 1000)
        if finish { finished = true }
        saving = true; lastSaved = engine.position
        Task {
            do {
                try await AppleViewModels.shared.playback().save(token: token, positionMs: position, durationMs: duration, finish: finish)
                NotificationCenter.default.post(name: .torvePlaybackProgressSaved, object: nil)
            } catch { }
            if self.request?.id == item.id { saving = false }
        }
    }
}



/// Every presentation host may show a return bar. Only the bar explicitly used
/// to restore owns the restored player cover, preventing competing presenters.
private struct TVRetainedPlayback: ViewModifier {
    @ObservedObject private var session = TVPlaybackSession.shared
    @State private var host = UUID()
    @FocusState private var barFocus: String?
    func body(content: Content) -> some View {
        content.safeAreaInset(edge: .top, spacing: 0) {
            if session.minimized {
                HStack {
                    Spacer()
                    Button { barFocus = "return" } label: {
                        Label("Now playing", systemImage: "line.3.horizontal")
                    }.buttonStyle(TVSettingsButtonStyle(expanded: false, horizontalPadding: 20, verticalPadding: 8))
                        .focused($barFocus, equals: "shortcut")
                        .accessibilityIdentifier("nowPlaying.shortcut")
                        .accessibilityHint("Jump directly to playback controls")
                }.padding(.horizontal, 64).padding(.top, 8).padding(.bottom, 4).focusSection()
            }
        }.safeAreaInset(edge: .bottom, spacing: 0) {
            if session.minimized, let request = session.request {
                TVNowPlayingBar(session: session, engine: session.engine, title: request.title, host: host, focus: $barFocus)
            }
        }
        .fullScreenCover(isPresented: Binding(get: { session.showPlayer && session.restoredHost == host },
            set: { if !$0 && session.restoredHost == host { session.presentationClosed() } }),
            onDismiss: { session.presentationDidDismiss() }) {
            if let request = session.request {
                ApplePlayerView(url: request.url, title: request.title, fallback: request.fallback, token: request.token,
                    onNext: request.onNext, onChannel: request.onChannel, isLive: request.isLive,
                    initialTracks: request.initialTracks, subtitleIdentity: request.subtitleIdentity).id(request.id)
            }
        }
        .onPlayPauseCommand {
            guard session.minimized else { return }
            if ["return", "playPause", "stop"].contains(barFocus ?? "") { session.engine.toggle() }
            else { barFocus = "return" }
        }
    }
}
private struct TVNowPlayingBar: View {
    @ObservedObject var session: TVPlaybackSession
    @ObservedObject var engine: ApplePlaybackEngine
    let title: String
    let host: UUID
    let focus: FocusState<String?>.Binding
    var body: some View {
        HStack(spacing: 20) {
            Button { session.restore(host: host) } label: {
                HStack(spacing: 16) {
                    Image(systemName: "play.rectangle").font(.system(size: 26))
                    VStack(alignment: .leading, spacing: 3) {
                        Text(title).font(AppleTypography.callout.weight(.semibold)).lineLimit(1)
                        AppleUIText(engine.ended ? "Finished · return to playback" : engine.playing ? "Playing · return to playback" : "Paused · return to playback")
                            .font(AppleTypography.caption).foregroundStyle(AppleAccessTheme.muted)
                    }
                }.frame(maxWidth: .infinity, minHeight: 54, alignment: .leading)
            }.accessibilityLabel("Return to playback").accessibilityIdentifier("nowPlaying.return")
                .focused(focus, equals: "return")
                .onMoveCommand { move(from: "return", direction: $0) }
            Button { engine.toggle() } label: {
                Label(engine.playing ? "Pause" : "Play", systemImage: engine.playing ? "pause.fill" : "play.fill")
                    .frame(width: 122, height: 54)
            }.disabled(engine.ended).accessibilityIdentifier("nowPlaying.playPause")
                .focused(focus, equals: "playPause")
                .onMoveCommand { move(from: "playPause", direction: $0) }
            Button { session.stop() } label: {
                Label("Stop", systemImage: "stop.fill").frame(width: 122, height: 54)
            }.accessibilityIdentifier("nowPlaying.stop")
                .focused(focus, equals: "stop")
                .onMoveCommand { move(from: "stop", direction: $0) }
        }.buttonStyle(TVSettingsButtonStyle(expanded: false, horizontalPadding: 16, verticalPadding: 4))
            .padding(12).modifier(AppleGlassSurface(radius: 24, interactive: false))
            .padding(.horizontal, 64).padding(.bottom, 20).padding(.top, 8).focusSection()
    }
    private func move(from origin: String, direction: MoveCommandDirection) {
        let target: String
        if direction == .up { target = "shortcut" }
        else if direction == .left { target = origin == "stop" && !engine.ended ? "playPause" : "return" }
        else if direction == .right { target = origin == "return" && !engine.ended ? "playPause" : "stop" }
        else { target = origin }
        DispatchQueue.main.async { focus.wrappedValue = target }
    }
}
extension View {
    func tvRetainedPlayback() -> some View { modifier(TVRetainedPlayback()) }
}
