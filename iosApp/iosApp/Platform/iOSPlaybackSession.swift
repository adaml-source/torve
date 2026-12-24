import SwiftUI
import Combine
import shared

/// One in-memory session owns the source. Navigation only changes its presentation.
/// Provider URLs and playback tokens never enter persisted preferences.
@MainActor final class iOSPlaybackSession: ObservableObject {
    static let shared = iOSPlaybackSession()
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
    @Published private var visibility = iOSPlaybackVisibility()
    var minimized: Bool { request != nil && visibility.location == .minimized }
    var showPlayer: Bool { request != nil && visibility.location == .fullScreen }
    private var subscriptions: Set<AnyCancellable> = []
    private var lastSaved: Double = 0
    private var pendingChannel: Task<Void, Never>?
    var hasPendingChannel: Bool { pendingChannel != nil }
    private var saving = false
    private var finished = false
    private var offlineFile: OfflineFile?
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
        if let request, request.isLive == isLive, request.url == url, request.title == title, request.token == token, request.owner == owner,
           initialTracks == nil || request.initialTracks == initialTracks {
            return request.id
        }
        stop()
        let item = Request(url: url, title: title, fallback: fallback, token: token, owner: owner, onNext: onNext, onChannel: onChannel, isLive: isLive, initialTracks: initialTracks, subtitleIdentity: subtitleIdentity)
        request = item; lastSaved = start; saving = false; finished = false
        let channels = AppleViewModels.shared.resolve(name: "ChannelsViewModel") as! ChannelsViewModel
        let live = isLive ? (channels.state.value as! ChannelsUiState).selectedChannel : nil
        if let live { channels.recordChannelViewed(channel: live) }
        if let address = URL(string: url) { engine.load(address, fallback: URL(string: fallback), start: start, token: token, channel: live, isLive: isLive, initialTracks: initialTracks, subtitleIdentity: subtitleIdentity) }
        return item.id
    }
    func present(url: String, title: String, fallback: String = "", token: String? = nil,
                 offlineFile: OfflineFile? = nil, onNext: ((ApplePlaybackIdentity) -> Void)? = nil, isLive: Bool = false, initialTracks: AppleInitialTrackSelection? = nil,
                 subtitleIdentity: ApplePlaybackIdentity? = nil) {
        guard AppleFeatureAccess.allowed else { return }
        // A second Channels tap can arrive while the cover is opening, or
        // while the first channel is minimized. Keep its presentation ID.
        if isLive, let current = activeLiveRequest, let address = URL(string: url) {
            let accepted = ContinuousClock.now
            let channels = AppleViewModels.shared.resolve(name: "ChannelsViewModel") as! ChannelsViewModel
            if let selected = (channels.state.value as? ChannelsUiState)?.selectedChannel {
                scheduleChannel(selected, address: address, title: title, current: current, channels: channels, accepted: accepted)
                restore()
                return
            }
        }
        let start = token.map { Double(AppleViewModels.shared.playback().startPositionMs(token: $0)) / 1000 } ?? 0
        _ = begin(url: url, title: title, fallback: fallback, token: token, start: start, onNext: onNext,
                  onChannel: isLive ? { [weak self] direction in self?.changeChannel(direction: direction) } : nil, isLive: isLive, initialTracks: initialTracks,
                  subtitleIdentity: subtitleIdentity)
        self.offlineFile = offlineFile
        restore()
    }
    private var activeLiveRequest: Request? {
        guard let request, request.isLive, request.owner == AppleViewModels.shared.nativeFeatures().owner(),
              AppleFeatureAccess.allowed else { return nil }
        return request
    }
    func changeChannel(direction: Int32) {
        guard let current = activeLiveRequest else { return }
        let accepted = ContinuousClock.now
        let channels = AppleViewModels.shared.resolve(name: "ChannelsViewModel") as! ChannelsViewModel
        // selectAdjacentChannel already updates the guide. Every press must
        // advance from the latest selection, even during decoder startup.
        guard let channel = channels.selectAdjacentChannel(direction: direction),
              let address = URL(string: channel.url) else { return }
        scheduleChannel(channel, address: address, title: channel.name, current: current, channels: channels, accepted: accepted)
    }
    func playChannel(_ channel: Channel, replayURL: String? = nil, programmeTitle: String? = nil) {
        guard let current = activeLiveRequest,
              let address = URL(string: replayURL ?? channel.url) else { return }
        let accepted = ContinuousClock.now
        let channels = AppleViewModels.shared.resolve(name: "ChannelsViewModel") as! ChannelsViewModel
        channels.selectChannel(channel: channel)
        scheduleChannel(channel, address: address, title: programmeTitle ?? channel.name, current: current,
                        channels: channels, accepted: accepted, replay: replayURL != nil)
    }
    private func scheduleChannel(_ channel: Channel, address: URL, title: String, current: Request,
                                 channels: ChannelsViewModel, accepted: ContinuousClock.Instant, replay: Bool = false) {
        let replacingPending = hasPendingChannel
        pendingChannel?.cancel()
        pendingChannel = nil
        var updated = Request(url: address.absoluteString, title: title, fallback: "", token: nil,
            owner: current.owner, onNext: nil, onChannel: current.onChannel, isLive: true)
        updated.id = current.id; request = updated; lastSaved = 0
        // A quick reversal can return to the exact input still playing underneath the pending choice.
        if replacingPending, !replay, title == channel.name, address == URL(string: channel.url),
           engine.liveChannel == channel, engine.isLiveEdge, engine.playing, !engine.buffering,
           !engine.ended, engine.failure == nil { return }

        // Selection and a busy main actor already consume part of the 200 ms settling window.
        let deadline = accepted.advanced(by: .milliseconds(200))
        pendingChannel = Task { [weak self] in
            do { try await Task.sleep(until: deadline, clock: .continuous) } catch { return }
            guard let self, !Task.isCancelled else { return }
            self.pendingChannel = nil
            guard self.activeLiveRequest?.id == current.id else { return }
            channels.recordChannelViewed(channel: channel)
            self.engine.load(address, channel: channel)
        }
    }
    func minimize(id: UUID?) {
        guard let request, id == request.id else { return }
        persist(finish: false)
        visibility.minimize()
    }
    func restore() {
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
    }
    func stop() {
        pendingChannel?.cancel(); pendingChannel = nil
        guard request != nil else { return }
        persist(finish: true)
        AppleNewsServerPlayer.shared.stop(url: request?.url)
        request = nil; visibility.stop()
        engine.stop(); offlineFile = nil; AppleUsageReporter.playbackActive = false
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

// On iPadOS 26 the presented view controller owns the scene lock preference.
// Keep the playback session, engine, controls and request identity in SwiftUI.
@available(iOS 26.0, *)
private final class iPadPlayerHost: UIHostingController<iOSPlayerContent> {
    var didClose: (() -> Void)?
    override func viewDidDisappear(_ animated: Bool) {
        super.viewDidDisappear(animated)
        // The player can dismiss itself before the presenter observes the minimize.
        guard isBeingDismissed || presentingViewController == nil else { return }
        let close = didClose
        didClose = nil
        close?()
    }
    override var prefersInterfaceOrientationLocked: Bool {
        ApplePlaybackPresentation.supportedOrientations != .allButUpsideDown
    }
}

private struct iOSPlayerContent: View {
    @ObservedObject var session: iOSPlaybackSession
    var body: some View {
        if let request = session.request {
            ApplePlayerView(url: request.url, title: request.title, fallback: request.fallback,
                            token: request.token, onNext: request.onNext, onChannel: request.onChannel, isLive: request.isLive,
                            presentedRequestID: request.id)
                .id(request.id).ignoresSafeArea().statusBarHidden()
        }
    }
}

@available(iOS 26.0, *)
private struct iPadPlayerPresentation: UIViewControllerRepresentable {
    @ObservedObject var session: iOSPlaybackSession
    final class Presenter: UIViewController {
        weak var host: iPadPlayerHost?
        override func viewDidAppear(_ animated: Bool) {
            super.viewDidAppear(animated)
            update(iOSPlaybackSession.shared)
        }
        func update(_ session: iOSPlaybackSession) {
            if session.showPlayer {
                guard host == nil, viewIfLoaded?.window != nil, presentedViewController == nil else { return }
                let player = iPadPlayerHost(rootView: iOSPlayerContent(session: session))
                // Match the dark SwiftUI cover so primary playback titles remain white over video.
                player.overrideUserInterfaceStyle = .dark
                player.modalPresentationStyle = .fullScreen
                player.didClose = { [weak self] in
                    self?.host = nil
                    session.presentationDidDismiss()
                }
                host = player
                present(player, animated: true)
            } else if let player = host, !player.isBeingDismissed {
                player.dismiss(animated: true)
            }
        }
    }
    func makeUIViewController(context: Context) -> Presenter { Presenter() }
    func updateUIViewController(_ presenter: Presenter, context: Context) { presenter.update(session) }
}

private struct iOSRetainedPlayback: ViewModifier {
    @ObservedObject private var session = iOSPlaybackSession.shared
    func body(content: Content) -> some View {
        let surface = content.safeAreaInset(edge: .bottom, spacing: 0) {
            if session.minimized, let request = session.request {
                iOSNowPlayingBar(session: session, engine: session.engine, title: request.title)
            }
        }
        #if DEBUG
        .overlay(alignment: .topLeading) {
            if !session.showPlayer && (ProcessInfo.processInfo.arguments.contains("--torve-player-diagnostics") || ProcessInfo.processInfo.arguments.contains("--torve-playback-review")) {
                iOSPlaybackSessionDiagnostics(session: session, engine: session.engine)
            }
        }
        #endif
        if #available(iOS 26.0, *), UIDevice.current.userInterfaceIdiom == .pad {
            surface.background(iPadPlayerPresentation(session: session))
        } else {
            surface.fullScreenCover(isPresented: Binding(get: { session.showPlayer }, set: { if !$0 { session.presentationClosed() } }),
                                    onDismiss: { session.presentationDidDismiss() }) {
                iOSPlayerContent(session: session)
            }
        }
    }
}

#if DEBUG
private struct iOSPlaybackSessionDiagnostics: View {
    @ObservedObject var session: iOSPlaybackSession
    @ObservedObject var engine: ApplePlaybackEngine
    private var decoderStopped: Bool {
        engine.mode == .native ? engine.native.currentItem == nil && engine.native.rate == 0 : engine.reviewVLCState == .stopped
    }
    var body: some View {
        // Decoder shutdown is asynchronous and stops the normal engine publishers.
        // Read its actual state periodically, including after Stop, in review builds.
        TimelineView(.periodic(from: .now, by: 0.25)) { context in
            Text("Playback session diagnostics").font(.system(size: 1)).opacity(0.01).allowsHitTesting(false)
                .accessibilityValue("active=\(session.request != nil);playing=\(engine.playing);decoderStopped=\(decoderStopped);decoderState=\(engine.reviewVLCState.rawValue);observedAt=\(context.date.timeIntervalSince1970);" + engine.reviewState)
                .accessibilityIdentifier("nowPlaying.review.state")
        }
    }
}
#endif

private struct iOSNowPlayingBar: View {
    @ObservedObject var session: iOSPlaybackSession
    @ObservedObject var engine: ApplePlaybackEngine
    let title: String
    var body: some View {
        HStack(spacing: 8) {
            Button { session.restore() } label: {
                HStack(spacing: 12) {
                    Image(systemName: "play.rectangle.fill").font(.title2).foregroundStyle(AppleAccessTheme.accent)
                    VStack(alignment: .leading, spacing: 3) {
                        Text(title).font(.subheadline.weight(.semibold)).lineLimit(1)
                        AppleUIText(engine.ended ? "Finished · return to player" : engine.playing ? "Playing · return to player" : "Paused · return to player")
                            .font(.caption).foregroundStyle(.secondary).lineLimit(1)
                    }.frame(maxWidth: .infinity, alignment: .leading)
                }.frame(minHeight: 48).contentShape(Rectangle())
            }.accessibilityLabel("Return to \(title)").accessibilityIdentifier("nowPlaying.return")
            Text(elapsed).font(.caption.monospacedDigit()).foregroundStyle(.secondary)
                .accessibilityIdentifier("nowPlaying.elapsed")
            Button { engine.toggle() } label: { Image(systemName: engine.playing ? "pause.fill" : "play.fill").frame(width: 44, height: 48) }
                .disabled(engine.ended).accessibilityLabel(engine.playing ? "Pause" : "Play").accessibilityIdentifier("nowPlaying.playPause")
            Button { session.stop() } label: { Image(systemName: "stop.fill").frame(width: 44, height: 48) }
                .accessibilityLabel("Stop playback").accessibilityIdentifier("nowPlaying.stop")
        }.buttonStyle(.plain).foregroundStyle(.primary).padding(.horizontal, 14).padding(.vertical, 6)
            .modifier(AppleGlassSurface(radius: 22)).frame(maxWidth: 720)
            .padding(.horizontal, 12).padding(.vertical, 6)
    }
    private var elapsed: String {
        let seconds = max(0, Int(engine.position.isFinite ? engine.position : 0))
        return seconds >= 3600 ? String(format: "%d:%02d:%02d", seconds / 3600, (seconds / 60) % 60, seconds % 60) : String(format: "%d:%02d", seconds / 60, seconds % 60)
    }
}

extension View {
    func iosRetainedPlayback() -> some View { modifier(iOSRetainedPlayback()) }
}
