import Foundation
import AVKit
import VLCKit
import UIKit
import Combine
import Observation
import SwiftUI
import shared

struct AppleInitialTrackSelection: Equatable {
    var audioIndex: Int?
    var subtitleIndex: Int?
    var subtitlesEnabled: Bool?
}

// SwiftUI subscribes only when a visible time label or scrubber reads this
// clock. A hidden overlay should not rebuild the video host twice per second.
@MainActor @Observable private final class ApplePlaybackClock {
    var seconds: Double = 0
}

#if os(iOS)
struct ApplePlexQuality {
    let plan: PlexPlaybackQuality
    var policy: ApplePlexQualityPolicy
    var pending: Int32?
    var notice: String?
    var current: PlexQualityOption? { plan.options.first { $0.height == policy.current } }
    func lowerTier(enabled: Bool) -> Int32? {
        // A stored copy avoids a second source of buffering on a busy server.
        policy.lowerTier(plan.options.filter { !$0.transcoded }.map(\.height), enabled: enabled)
            ?? policy.lowerTier(plan.options.map(\.height), enabled: enabled)
    }
    var label: String {
        let tier = Self.title(policy.current)
        return policy.manual ? tier : "Automatic · \(tier)"
    }
    static func title(_ height: Int32) -> String {
        switch height { case 2160: "4K"; case 480: "SD"; default: "\(height)p" }
    }
}
#endif

/// Native HLS/AirPlay and a compatibility engine with real track timing controls.
@MainActor final class ApplePlaybackEngine: NSObject, ObservableObject {
    enum Mode: String, CaseIterable { case compatibility, native }
    struct Track: Identifiable, Equatable {
        let id: Int
        let title: String
        let selected: Bool
        var language: String? = nil
    }
    @Published var mode: Mode = .compatibility
    @Published private(set) var usesNativePlexHDR = false
    // Keep this independent of nativePlexFallback. A manual switch or a
    // fallback can consume the remux route without changing the source.
    @Published private(set) var isPlexVideo = false
    var allowsPictureAdjustments: Bool { !isPlexVideo }
    @Published private(set) var sourceCapabilities: ApplePlaybackSource = .stream
    @Published private(set) var vlcOutput: ApplePlaybackSource.VLCOutput = .standard
    var softwareDecoding: Bool { vlcOutput == .software }
    var standardVLCName: String { sourceCapabilities == .plexUHD ? "VLC · 4K compatibility" : "VLC compatibility" }
    private var localAsset: AVURLAsset?
    private var restoringNativePosition = false
    private(set) var subtitleIdentity: ApplePlaybackIdentity?
    @Published var playing = false
    @Published var buffering = false
    @Published private(set) var seeking = false
    private let clock = ApplePlaybackClock()
    let positionChanges = PassthroughSubject<Double, Never>()
    var position: Double {
        get { clock.seconds }
        set {
            guard newValue != clock.seconds else { return }
            clock.seconds = newValue
            positionChanges.send(newValue)
        }
    }
    @Published var duration: Double = 0
    @Published var failure: String?
    @Published var ended = false
    @Published var audioDelay = 0
    @Published var subtitleDelay = 0
    @Published private(set) var audioTracks: [Track] = []
    @Published private(set) var subtitleTracks: [Track] = []
    @Published private(set) var canSeek = false
    @Published private(set) var settings = ApplePlaybackSettings.load()
    @Published private(set) var streamInfo: [(String, String)] = []
    @Published private(set) var segmentDecision: ApplePlaybackSegmentDecision?
    @Published private(set) var segmentMarkers: [PlaybackSegment] = []
    @Published private(set) var canRecoverSource = false
    @Published private(set) var liveChannel: Channel?
    @Published private(set) var isLiveEdge = false
    @Published private(set) var switchedLiveToVLC = false
    var equalizerEnabled: Bool { settings.eqEnabled }
    var externalVideoAvailable: Bool { httpRelay == nil && liveHeaders.isEmpty }
    var localVideoURL: URL? { sourceCapabilities.isLocalVideo ? url : nil }
    var eqFrequencies: [Double] { eq.bands.map { Double($0.frequency) } }
    var eqPresets: [String] { ["Flat", "Dialogue"] + VLCAudioEqualizer.presets.map(\.name).filter { $0 != "Flat" } }
    let native = AVPlayer()
    private var activeVLC: VLCMediaPlayer?
    var compatibility: VLCMediaPlayer {
        if let activeVLC { return activeVLC }
        #if os(iOS)
        // Nonempty initializer options create a private libVLC instance. Keep
        // per-input decoder and subtitle options on the shared library.
        let player = VLCMediaPlayer(options: sourceCapabilities.allowsSoftwareDecoding ? [] : settings.subtitleOptions)
        #else
        let options = settings.subtitleOptions + sourceCapabilities.decoderOptions(software: softwareDecoding)
        let player = VLCMediaPlayer(options: options)
        #endif
        activeVLC = player
        return player
    }
    private var url: URL?
    private var trackCacheOwner = ""
    private var effectiveURL: URL?
    private var httpRelay: ApplePlaybackHTTPRelay?
    private var liveHeaders: [String: String] = [:]
    #if os(iOS)
    @Published private(set) var plexQuality: ApplePlexQuality?
    private var qualityTask: Task<Void, Never>?
    private var qualityAudioLanguage: String?
    private var qualitySubtitleLanguage: String?
    private var qualityProgress: Double?
    private struct PlexInput {
        let source: URL
        let effective: URL
        let original: URL?
        let fallback: PlexPlaybackFallback?
        let output: ApplePlaybackSource.VLCOutput
        let mode: Mode
        let policy: ApplePlexQualityPolicy
        let tracks: AppleInitialTrackSelection
        let time: Double
    }
    private var qualityRollback: PlexInput?
    private var qualityInitial: PlexInput?
    #endif
    private var nativePlexFallback: PlexPlaybackFallback?
    // The Plex remux and the original file have different containers but share one
    // selected version, playback identity and position. Only pass relay URLs to VLC.
    private var plexOriginal: URL?
    private var triedOriginal = false
    fileprivate weak var videoController: AVPlayerViewController?
    private var missingPictureSince: TimeInterval?
    private var waitingForPlexPicture: Bool {
        guard mode == .native, isPlexVideo, !native.isExternalPlaybackActive,
              let display = videoController, display.player === native else { return false }
        // The native clock can advance with audio alone. Neither a reported
        // resolution nor a prior audio clock tick means AVKit has shown video.
        return !display.isReadyForDisplay
    }
    private var fallback: URL?
    private var usedFallback = false
    private var start: Double = 0
    private var stopping = true
    #if DEBUG
    private var reviewLoads = 0
    private var reviewAudioSample: (attempt: UUID, value: Double)?
    private var reviewOutputActive: Bool {
        !stopping && !ended && failure == nil && !seeking && !restoringNativePosition &&
            pendingVLCStart == nil && pausedTrackPosition == nil
    }
    // Sample the active decoder only. No full-screen presentation is required.
    var reviewVideoOutputReady: Bool {
        guard reviewOutputActive else { return false }
        if mode == .native {
            guard native.currentItem?.status == .readyToPlay, !native.isExternalPlaybackActive,
                  let display = videoController, display.player === native,
                  display.viewIfLoaded?.window != nil else { return false }
            return display.isReadyForDisplay
        }
        guard let player = activeVLC else { return false }
        return player.hasVideoOut && (player.media?.statistics.displayedPictures ?? 0) > 0
    }
    // Poll repeatedly. AVKit exposes a running clock with an enabled audio
    // track, a weaker signal than VLC's buffer count. Neither measures sound.
    var reviewAudioAdvancing: Bool {
        let previous = reviewAudioSample
        reviewAudioSample = nil
        guard reviewOutputActive, resumePlaying else { return false }
        let value: Double
        if mode == .native {
            guard native.timeControlStatus == .playing, !native.isMuted, native.volume > 0,
                  native.currentItem?.tracks.contains(where: {
                      $0.isEnabled && $0.assetTrack?.mediaType == .audio
                  }) == true else { return false }
            value = native.currentTime().seconds
        } else {
            guard let player = activeVLC, (player.audio?.volume ?? 0) > 0 else { return false }
            value = Double(player.media?.statistics.playedAudioBuffers ?? 0)
        }
        guard value.isFinite else { return false }
        reviewAudioSample = (playbackAttempt, value)
        guard let previous, previous.attempt == playbackAttempt else { return false }
        return value > previous.value
    }
    #endif
    private var observers: [NSObjectProtocol] = []
    private var itemObserver: NSKeyValueObservation?
    private var eq = VLCAudioEqualizer()
    private var preferredAudio: Int?
    private var audioChoiceExplicit = false
    private var preferredSubtitle: Int?
    private var subtitlesOff = false
    private var subtitleChoiceExplicit = false
    private var pendingPause = false
    private var pendingTracks = false
    private var externalSubtitles: [URL] = []
    private var downloadedSubtitleFiles: [URL] = []
    private var resumePlaying = true
    private var playbackStarted = false
    private var viewportSize = CGSize.zero
    private var poll: AnyCancellable?
    private var audioOptions: [AVMediaSelectionOption] = []
    private var subtitleOptions: [AVMediaSelectionOption] = []
    private var restoringVLCPosition = false
    private var pausedTrackPosition: Double?
    private var pausedTrackTask: Task<Void, Never>?
    private var pausedTrackGeneration = UUID()
    private var pausedFrameStep: PausedFrameStep?
    private var pausedSeekBuffer: PausedTrackSeek?
    private var preparingPausedFrame = false
    private var pendingVLCStart: Double?
    let videoSurface = AppleVLCVideoSurface()
    #if os(iOS)
    private var pictureInPictureDrawable: AppleVLCPictureInPicture?
    #endif
    private var pendingVLCURL: URL?
    private var needsOrderedStop = false
    private var retiringPlayer: VLCMediaPlayer?
    private var waitingForVideoSurface = false
    private var seekIntendedPlaying = true
    private var nativeSeekGeneration = UUID()
    private var nativeSeekTask: Task<Void, Never>?
    private var preparationTask: Task<Void, Never>?
    private var preparationGeneration = UUID()
    private var contentPreferences: ApplePlaybackPreferenceSession?
    private var audioPreferencesApplied = false
    private var subtitlePreferencesApplied = false
    private var restoringPreferences = false
    private var episodeRuntime: ApplePlaybackSegments?
    private var viewingTracker: PlaybackViewingTracker?
    private var segmentTask: Task<Void, Never>?
    private var segmentsAnalyzed = false
    private var sourceRecovery: AppleSourceRecovery?
    private var recoveryTask: Task<Void, Never>?
    private var firstFrameRecorded = false
    private var health = ApplePlaybackHealth()
    private var liveReconnectBudget = AppleLiveReconnectBudget()
    private var playbackAttempt = UUID()
    private var vlcDelegate: AppleVLCPlaybackDelegate?
    private var recoverySuppressedUntil: Double = 0
    private var seekRecoveryTarget: Double?
    private var seekRecoveryUsed = false
    private var seekDispatchTask: Task<Void, Never>?
    private var seekDispatchGeneration = UUID()
    private var activeSeekTarget: Double?
    private var queuedSeekTarget: Double?
    private var nextInventoryPoll: TimeInterval = 0
    private var cachedInventory: [Track]?
    private var cachedSubtitleInventory: [Track]?
    private var adjustmentsActive = false
    private var deinterlaceActive = false
    #if os(tvOS)
    private let displayMatching = AppleTVDisplayMatching()
    #endif
    override init() {
        super.init()
        videoSurface.onReady = { [weak self] in self?.startPreparedVLC() }
        #if os(tvOS)
        videoSurface.onDetach = { [weak self] in self?.displayMatching.detached() }
        #endif
        #if os(iOS)
        native.audiovisualBackgroundPlaybackPolicy = .continuesIfPossible
        #endif
        try? AVAudioSession.sharedInstance().setCategory(.playback, mode: .moviePlayback)
        poll = Timer.publish(every: 0.5, tolerance: 0.05, on: .main, in: .common).autoconnect().sink { [weak self] _ in
            guard let self, !self.stopping else { return }
            // Health and track queries must not create a player while a
            // download is being inspected or the outgoing player is stopping.
            guard self.mode != .compatibility || self.activeVLC != nil else { return }
            if self.mode == .native, !self.restoringNativePosition, self.native.currentItem?.status == .readyToPlay {
                let currentTime = self.native.currentTime().seconds
                if !self.seeking, !self.waitingForPlexPicture, currentTime.isFinite { self.position = max(0, currentTime) }
                let playing = self.native.rate > 0
                let buffering = self.seeking || self.native.timeControlStatus == .waitingToPlayAtSpecifiedRate
                if self.playing != playing { self.playing = playing }
                if self.buffering != buffering { self.buffering = buffering }
            }
            if self.mode == .compatibility, let player = self.activeVLC {
              let state = player.state
              if state == .playing || state == .paused {
                let duration = max(0, Double(player.media?.length.intValue ?? 0) / 1000)
                if self.duration != duration { self.duration = duration }
                let reported = Double(player.time.intValue) / 1000
                // VLC 4 can keep interpolating time after a paused seek or
                // decoder change, even while its actual state is paused.
                // A pause retains its frame; only explicit seeks may change
                // that position. Never sync a drifting paused clock.
                if state == .playing,
                   !self.seeking,
                   reported >= 0, self.duration <= 0 || reported <= self.duration + 1,
                   self.pausedTrackPosition == nil, self.pendingVLCStart == nil,
                   !self.restoringVLCPosition || (self.failure == nil && reported >= max(0, self.start - 1)) {
                    self.position = reported
                    self.restoringVLCPosition = false
                }
                let canSeek = player.isSeekable && duration > 0
                if self.canSeek != canSeek { self.canSeek = canSeek }
              }
              // Keep transport and health responsive. A local file's inventory
              // changes infrequently once the decoder and language choices settle.
              let now = ProcessInfo.processInfo.systemUptime
              if now >= self.nextInventoryPoll || !self.firstFrameRecorded ||
                    (self.pendingTracks && (!self.audioPreferencesApplied || !self.subtitleTracks.isEmpty)) {
                self.refreshTracks()
                if !self.seeking, self.pausedTrackPosition == nil, self.pendingVLCStart == nil, state == .playing {
                    let videos = player.videoTracks
                    if !videos.isEmpty && !videos.contains(where: \.isSelected) {
                        player.selectTrack(at: 0, type: .video)
                    }
                }
                self.restoreTracksIfReady()
                self.refreshStreamInfo()
                self.nextInventoryPoll = now + (self.sourceCapabilities.isLocalVideo ? 5 : 0.5)
              }
              #if os(iOS)
              self.pictureInPictureDrawable?.updatePlaybackState()
              #elseif os(tvOS)
              self.refreshDisplayMatching()
              #endif
            }
            self.observePlaybackHealth()
            self.observeViewingCoverage()
            self.updateEpisodeSegments()
            #if os(iOS) || os(tvOS)
            iOSPlaybackDiagnostics.shared.update(self)
            #endif
        }
    }
    deinit {
        poll?.cancel()
        observers.forEach(NotificationCenter.default.removeObserver)
    }
    func load(_ input: URL, fallback: URL? = nil, start: Double = 0, token: String? = nil, channel: Channel? = nil, isLive: Bool = false,
              initialTracks: AppleInitialTrackSelection? = nil, subtitleIdentity: ApplePlaybackIdentity? = nil) {
        guard AppleFeatureAccess.allowed else { failure = "Activate Torve Premium to play media on this Apple device."; return }
        stop()
        self.subtitleIdentity = subtitleIdentity
        seekRecoveryTarget = nil; seekRecoveryUsed = false
        liveChannel = channel
        let channelRequest = channel.map { AppleViewModels.shared.nativeFeatures().channelPlaybackRequest(channel: $0) }
        let isOriginalChannel = channel.flatMap { URL(string: $0.url) } == input ||
            channelRequest.flatMap { URL(string: $0.url) } == input
        isLiveEdge = channel == nil ? isLive : isOriginalChannel
        liveReconnectBudget.reset()
        let url = isOriginalChannel ? (channelRequest.flatMap { URL(string: $0.url) } ?? input) : input
        let offlineHLS = url.pathExtension.lowercased() == "movpkg" ||
            (url.isFileURL && ((try? url.resourceValues(forKeys: [.isDirectoryKey]).isDirectory) == true))
        let source = channelRequest == nil ? AppleViewModels.shared.nativeFeatures().consumePlaybackSource(url: url.absoluteString) : nil
        let headers = channelRequest?.headers ?? source?.headers ?? StoragePlayback.shared.take(url) ?? [:]
        if isLiveEdge { liveHeaders = headers }
        nativePlexFallback = source?.nativeFallback
        usesNativePlexHDR = nativePlexFallback != nil
        isPlexVideo = usesNativePlexHDR || (channel == nil && headers.keys.contains {
            $0.caseInsensitiveCompare("X-Plex-Token") == .orderedSame
        })
        sourceCapabilities = .initial(url: url, nativeOnly: offlineHLS, live: isLiveEdge)
        #if os(iOS)
        if sourceCapabilities == .stream, isPlexVideo, !isLiveEdge, source?.isPlexUhd == true {
            sourceCapabilities = .plexUHD
        }
        if isPlexVideo, !isLiveEdge, let plan = source?.qualityPlan {
            plexQuality = ApplePlexQuality(plan: plan, policy: ApplePlexQualityPolicy(current: plan.initialHeight))
        }
        #endif
        // Choose afresh per item, including the next live channel. A manual
        // engine choice applies only to the current item and its retries.
        settings = ApplePlaybackSettings.load()
        let requiresVLC = settings.eqEnabled || settings.hasPictureAdjustments || settings.deinterlace ||
            settings.picture != .source || settings.bufferMs != ApplePlaybackSettings().bufferMs ||
            initialTracks != nil || token != nil
        let directHLS = ApplePlaybackRestartPolicy.prefersNativeLive(url, originalChannel: isOriginalChannel,
            hasHeaders: !headers.isEmpty, requiresVLC: requiresVLC)
        mode = sourceCapabilities == .nativeOnly ? .native : .compatibility
        if directHLS {
            let channels = AppleViewModels.shared.resolve(name: "ChannelsViewModel") as! ChannelsViewModel
            let audioMode = (channels.state.value as! ChannelsUiState).liveAudioOutputMode
            if audioMode != .forceStereoPcm { mode = .native }
        }
        self.url = url
        trackCacheOwner = AppleViewModels.shared.nativeFeatures().owner()
        effectiveURL = nil
        self.fallback = fallback.flatMap { ["http", "https", "file"].contains($0.scheme?.lowercased() ?? "") ? $0 : nil }
        self.start = ApplePlaybackRestartPolicy.position(saved: start, liveEdge: isLiveEdge); usedFallback = false
        resumePlaying = true; preferredAudio = initialTracks?.audioIndex; audioChoiceExplicit = initialTracks?.audioIndex != nil
        preferredSubtitle = initialTracks?.subtitleIndex; subtitlesOff = initialTracks?.subtitlesEnabled == false
        subtitleChoiceExplicit = initialTracks?.subtitlesEnabled != nil
        externalSubtitles = []
        audioDelay = 0; subtitleDelay = 0
        contentPreferences = ApplePlaybackPreferenceSession(token: token)
        if let token {
            let features = AppleViewModels.shared.nativeFeatures(), sessions = AppleViewModels.shared.playback()
            viewingTracker = sessions.viewingTracker(token: token)
            episodeRuntime = features.playbackSegments(sessions: sessions, token: token)
            sourceRecovery = features.sourceRecovery(sessions: sessions, token: token)
            canRecoverSource = sourceRecovery?.available() == true
        } else { viewingTracker = nil; episodeRuntime = nil; sourceRecovery = nil; canRecoverSource = false }
        segmentsAnalyzed = false; segmentDecision = nil; segmentMarkers = []
        let preferences = contentPreferences, generation = preparationGeneration
        buffering = true; position = self.start; duration = 0; failure = nil; ended = false
        #if os(iOS) || os(tvOS)
        iOSPlaybackDiagnostics.shared.begin(self)
        #endif
        trace("load")
        let asset = sourceCapabilities == .inspecting ? AVURLAsset(url: url) : nil
        localAsset = asset
        preparationTask = Task { [weak self] in
            let restored = await preferences?.restore()
            let capabilities = if let asset { await ApplePlaybackSource.inspect(asset) } else { ApplePlaybackSource.stream }
            guard let self, !Task.isCancelled, self.preparationGeneration == generation,
                  preferences == nil || preferences?.owner == AppleViewModels.shared.nativeFeatures().owner() else { return }
            if let restored {
                self.audioDelay = Int(restored.audioDelayMs)
                if let speed = restored.speed { self.settings.speed = speed.doubleValue }
                if let picture = restored.picture { self.settings.picture = .preference(picture) }
                if !self.subtitleChoiceExplicit { self.subtitlesOff = !restored.subtitlesEnabled }
            }
            if asset != nil {
                self.sourceCapabilities = capabilities
                // Inspection only controls whether the manual Apple option is available.
            }
            if !headers.isEmpty {
                let relay = ApplePlaybackHTTPRelay(); self.httpRelay = relay
                do {
                    let address = try await relay.start(url: url, headers: headers)
                    guard !Task.isCancelled, self.preparationGeneration == generation, self.httpRelay === relay else { return }
                    self.effectiveURL = address
                    if let original = self.nativePlexFallback?.originalUrl.flatMap(URL.init(string:)) {
                        self.plexOriginal = try? relay.addFallback(original, for: url, headers: headers)
                    }
                }
                catch {
                    guard !Task.isCancelled, self.preparationGeneration == generation else { return }
                    self.buffering = false; self.failure = "This authenticated source could not be opened. Retry or reconnect the service."
                    #if os(iOS) || os(tvOS)
                    iOSPlaybackDiagnostics.shared.update(self, event: .failed)
                    #endif
                    self.preparationTask = nil; return
                }
                guard !Task.isCancelled, self.preparationGeneration == generation else { return }
            }
            self.preparationTask = nil
            self.reload()
        }
    }
    private func reload() {
        recoveryTask?.cancel(); recoveryTask = nil
        stopEngine(); stopping = false; failure = nil; ended = false; buffering = true
        start = ApplePlaybackRestartPolicy.position(saved: start, liveEdge: isLiveEdge)
        audioPreferencesApplied = false; subtitlePreferencesApplied = false
        playbackStarted = false
        firstFrameRecorded = false
        missingPictureSince = nil
        nextInventoryPoll = 0
        cachedInventory = nil; cachedSubtitleInventory = nil
        adjustmentsActive = false; deinterlaceActive = false
        health.reset(now: ProcessInfo.processInfo.systemUptime, position: start)
        recoverySuppressedUntil = 0
        pendingPause = !resumePlaying && start == 0; pendingTracks = true
        pendingVLCStart = mode == .compatibility && start > 0 ? start : nil
        guard AppleFeatureAccess.allowed else { buffering = false; failure = "Activate Torve Premium to play media on this Apple device."; return }
        audioTracks = []; subtitleTracks = []; audioOptions = []; subtitleOptions = []
        canSeek = false; duration = 0; position = start
        restoringVLCPosition = mode == .compatibility && start > 0
        guard let url = effectiveURL ?? url else { failure = "Invalid playback URL."; buffering = false; return }
        #if os(iOS) || os(tvOS)
        iOSPlaybackDiagnostics.shared.update(self, event: .reloading)
        #endif
        #if DEBUG
        reviewLoads += 1
        #endif
        if mode == .compatibility {
            let input = plexOriginal ?? url
            if !triedOriginal, plexOriginal != nil, let route = nativePlexFallback {
                if let audio = route.originalAudioIndex { preferredAudio = audio.intValue; audioChoiceExplicit = true }
                if let enabled = route.originalSubtitlesEnabled {
                    preferredSubtitle = route.originalSubtitleIndex?.intValue
                    subtitlesOff = !enabled.boolValue; subtitleChoiceExplicit = true
                }
            }
            if nativePlexFallback != nil { triedOriginal = true }
            if retiringPlayer != nil {
                // Wait before creating the next decoder or attaching its view.
                // A new selection replaces the pending request in stopEngine().
                pendingVLCURL = input
                return
            }
            prepareVLC(input)
        } else {
            let item = localAsset.map { AVPlayerItem(asset: $0) } ?? AVPlayerItem(url: nativePlaybackURL(prepared: url))
            restoringNativePosition = start > 0
            itemObserver = item.observe(\.status, options: [.initial, .new]) { [weak self] item, _ in
                Task { @MainActor in
                    guard let self, !self.stopping, self.mode == .native, self.native.currentItem === item else { return }
                    if item.status == .failed { self.recover() }
                    if item.status == .readyToPlay {
                        self.duration = item.duration.seconds.isFinite ? item.duration.seconds : 0
                        if self.start > 0 {
                            let restored = await self.native.seek(to: CMTime(seconds: self.start, preferredTimescale: 1000), toleranceBefore: .zero, toleranceAfter: .zero)
                            guard !self.stopping, self.native.currentItem === item else { return }
                            self.restoringNativePosition = false
                            if !restored && self.sourceCapabilities.isLocalVideo { self.recover(); return }
                        }
                        guard !self.stopping, self.mode == .native, self.native.currentItem === item else { return }
                        self.applyEffects()
                        if self.resumePlaying { self.native.playImmediately(atRate: Float(self.settings.speed)) }
                        self.buffering = false
                        let audio = try? await item.asset.loadMediaSelectionGroup(for: .audible)
                        let subtitles = try? await item.asset.loadMediaSelectionGroup(for: .legible)
                        guard !self.stopping, self.native.currentItem === item, self.mode == .native else { return }
                        self.audioOptions = audio?.options ?? []
                        self.subtitleOptions = subtitles?.options ?? []
                        self.canSeek = self.duration > 0
                        self.refreshTracks()
                        self.restoreTracksIfReady()
                        self.refreshStreamInfo()
                    }
                }
            }
            observers.append(NotificationCenter.default.addObserver(forName: .AVPlayerItemDidPlayToEndTime, object: item, queue: .main) { [weak self] _ in
                Task { @MainActor in
                    guard let self, !self.stopping, self.mode == .native, self.native.currentItem === item else { return }
                    if self.isLiveEdge || self.waitingForPlexPicture { self.recover() }
                    else { self.playing = false; self.ended = true }
                }
            })
            observers.append(NotificationCenter.default.addObserver(forName: .AVPlayerItemFailedToPlayToEndTime, object: item, queue: .main) { [weak self] _ in
                Task { @MainActor in
                    guard let self, !self.stopping, self.mode == .native, self.native.currentItem === item else { return }
                    self.recover()
                }
            })
            native.allowsExternalPlayback = externalVideoAvailable
            native.replaceCurrentItem(with: item)
        }
    }
    private func prepareVLC(_ url: URL) {
        #if os(tvOS)
        displayMatching.prepare(url: url, owner: trackCacheOwner)
        #endif
        // A stopped input can deliver late delegate events. Each attempt
        // owns a fresh player and a delegate fenced to this attempt ID.
        bindVLCDelegate()
        let media = VLCMedia(url: url)
        #if os(iOS)
        if sourceCapabilities.allowsSoftwareDecoding {
            // Only trusted, app-defined flags go here, never URL or playlist data.
            for flag in settings.subtitleOptions + sourceCapabilities.decoderOptions(output: vlcOutput) {
                media?.addOption(":" + flag.dropFirst(2), withFlags: .trusted)
            }
        }
        #endif
        if liveChannel == nil, !isLiveEdge, ["http", "https"].contains(url.scheme?.lowercased() ?? "") {
            // VLC 4's default Matroska reader ignores unverified cue points
            // on non-fast-seekable HTTP inputs and scans forward instead.
            // Use the file's index for VOD; other containers are probed by
            // the normal demuxers. Keep live streams on automatic selection.
            media?.addOption(":demux=mkv_trusted,any")
        }
        #if DEBUG
        if (url.isFileURL || url.host == "127.0.0.1"),
           ProcessInfo.processInfo.arguments.contains("--torve-playback-review") || ProcessInfo.processInfo.arguments.contains("--torve-player-diagnostics") {
            compatibility.libraryInstance.loggers = [PlaybackReviewVLCLogger()]
        }
        #endif
        if !url.isFileURL { media?.addOption(":network-caching=\(settings.bufferMs)") }
        if let preferredAudio { media?.addOption(":audio-track=\(preferredAudio)") }
        else {
            let preferences = ApplePreferencesStore.shared.state
            let language = PlaybackLanguagePolicy.shared.preferredLanguage(preference: preferences.preferredAudioLanguage,
                                                                           appLanguage: preferences.appLanguage.code)
            if !language.isEmpty { media?.addOption(":audio-language=\(language.lowercased())") }
        }
        if subtitlesOff { media?.addOption(":sub-track=-1") }
        else if let preferredSubtitle { media?.addOption(":sub-track=\(preferredSubtitle)") }
        compatibility.media = media
        compatibility.currentAudioPlaybackDelay = audioDelay * 1000
        compatibility.currentVideoSubTitleDelay = subtitleDelay * 1000
        #if os(iOS)
        let drawable = AppleVLCPictureInPicture(surface: videoSurface, player: compatibility)
        pictureInPictureDrawable = drawable
        compatibility.drawable = drawable
        #else
        compatibility.drawable = videoSurface
        #endif
        applyEffects()
        waitingForVideoSurface = true
        startPreparedVLC()
        externalSubtitles.forEach { _ = compatibility.addPlaybackSlave($0, type: .subtitle, enforce: true) }
    }
    private func nativePlaybackURL(prepared: URL) -> URL {
        guard isLiveEdge, let channel = liveChannel, let url, url.pathExtension.lowercased() == "ts" else { return prepared }
        let channels = AppleViewModels.shared.resolve(name: "ChannelsViewModel") as! ChannelsViewModel
        let playlists = (channels.state.value as! ChannelsUiState).playlists
        let xtream = playlists.contains { $0.id == channel.playlistId && $0.type == .xtream }
        let manifest = ApplePlaybackRestartPolicy.nativeLiveURL(url, xtream: xtream)
        guard manifest != url else { return prepared }
        guard let httpRelay else { return manifest }
        // Keep the original route intact for VLC. Never bypass required headers.
        return (try? httpRelay.addFallback(manifest, for: url, headers: liveHeaders)) ?? prepared
    }
    #if os(iOS)
    private func clearPlexQuality() {
        qualityTask?.cancel(); qualityTask = nil
        qualityInitial = nil; qualityRollback = nil; plexQuality = nil
        qualityAudioLanguage = nil; qualitySubtitleLanguage = nil; qualityProgress = nil
    }

    private func plexInput(_ policy: ApplePlexQualityPolicy, at time: Double) -> PlexInput? {
        guard let url, let effectiveURL else { return nil }
        return PlexInput(source: url, effective: effectiveURL, original: plexOriginal, fallback: nativePlexFallback,
            output: vlcOutput, mode: mode, policy: policy,
            tracks: .init(audioIndex: preferredAudio, subtitleIndex: preferredSubtitle, subtitlesEnabled: !subtitlesOff),
            time: time)
    }

    func choosePlexQuality(_ height: Int32?) {
        guard let quality = plexQuality, quality.pending == nil else { return }
        let target = height ?? quality.plan.initialHeight
        if target == quality.policy.current {
            plexQuality?.policy.manual = height != nil
            plexQuality?.policy.unavailable.removeAll()
            plexQuality?.notice = nil
            return
        }
        switchPlexQuality(to: target, manual: height != nil, stalled: false)
    }

    // Probe through the existing authenticated loopback relay. A server that
    // refuses conversion must not tear down the current, still playable input.
    private static func checkPlexQuality(_ address: URL, hls: Bool) async throws {
        var request = URLRequest(url: address, cachePolicy: .reloadIgnoringLocalCacheData, timeoutInterval: 12)
        if !hls { request.setValue("bytes=0-0", forHTTPHeaderField: "Range") }
        let (bytes, response) = try await URLSession.shared.bytes(for: request)
        defer { bytes.task.cancel() }
        guard let http = response as? HTTPURLResponse, (200...299).contains(http.statusCode) else {
            throw URLError(.badServerResponse)
        }
        var iterator = bytes.makeAsyncIterator()
        if hls {
            for char in "#EXTM3U".utf8 {
                guard try await iterator.next() == char else { throw URLError(.cannotDecodeContentData) }
            }
        } else if try await iterator.next() == nil { throw URLError(.zeroByteResource) }
    }

    private func switchPlexQuality(to height: Int32, manual: Bool, stalled: Bool) {
        guard let quality = plexQuality, let option = quality.plan.options.first(where: { $0.height == height }),
              let relay = httpRelay, let origin = url, !stopping, preparationTask == nil, recoveryTask == nil,
              qualityTask == nil, !native.isExternalPlaybackActive, !seeking, pausedTrackPosition == nil,
              trackCacheOwner == AppleViewModels.shared.nativeFeatures().owner(), AppleFeatureAccess.allowed else { return }
        func language(_ tracks: [Track], _ original: [ServerLibraryTrack]?, _ preferred: Int?) -> String? {
            let selected = tracks.first(where: \.selected)
            if let tag = selected?.language, !tag.isEmpty, tag != "und" { return tag }
            guard let index = selected?.id ?? preferred else { return nil }
            return original?.first { $0.playbackIndex?.intValue == index }?.language
        }
        // An intermediate conversion can expose only a single language. Keep
        // the intended tracks until the viewer makes a new selection.
        let audio = qualityAudioLanguage ?? language(audioTracks, quality.current?.audio, preferredAudio)
        let text = subtitlesOff ? nil : (qualitySubtitleLanguage ?? language(subtitleTracks, quality.current?.subtitles, preferredSubtitle))
        let route = option.request(audioLanguage: audio, subtitleLanguage: text, subtitlesOff: subtitlesOff)
        let attempt = playbackAttempt
        plexQuality?.pending = height
        plexQuality?.notice = nil
        qualityTask = Task { @MainActor [weak self] in
            defer {
                if let self, self.playbackAttempt == attempt {
                    self.qualityTask = nil
                    self.plexQuality?.pending = nil
                }
            }
            do {
                guard let target = URL(string: route.url) else { throw URLError(.badURL) }
                let address = try relay.addFallback(target, for: origin, headers: route.headers)
                try await Self.checkPlexQuality(address, hls: option.transcoded)
                guard let self, !Task.isCancelled, self.playbackAttempt == attempt, self.httpRelay === relay,
                      self.trackCacheOwner == AppleViewModels.shared.nativeFeatures().owner(), AppleFeatureAccess.allowed,
                      !self.ended, !self.seeking, self.pausedTrackPosition == nil, !self.native.isExternalPlaybackActive else { return }
                if stalled && (!self.resumePlaying || UIApplication.shared.applicationState != .active ||
                    !PlexQualityToggle.enabled(owner: self.trackCacheOwner) ||
                    !self.health.needsQualityReduction(now: ProcessInfo.processInfo.systemUptime)) { return }
                let frozen = !self.health.recentlyRendered(now: ProcessInfo.processInfo.systemUptime)
                let point = stalled || (frozen && self.resumePlaying) ? self.qualityProgress ?? self.position : self.position
                guard let previous = self.plexInput(quality.policy, at: point) else { return }
                if self.qualityInitial == nil { self.qualityInitial = previous }
                self.qualityRollback = previous
                self.qualityAudioLanguage = audio; self.qualitySubtitleLanguage = text
                let returning = height == quality.plan.initialHeight ? self.qualityInitial : nil
                self.plexOriginal = returning?.original
                self.nativePlexFallback = returning?.fallback
                self.usesNativePlexHDR = returning?.fallback != nil
                // Keep inventory caching and diagnostics bound to the file actually selected.
                self.url = returning?.source ?? target
                self.effectiveURL = returning?.effective ?? address
                self.triedOriginal = true
                self.sourceCapabilities = height == 2160 ? .plexUHD : .stream
                self.vlcOutput = returning?.output ?? .standard
                self.mode = .compatibility
                self.plexQuality?.policy.current = height
                self.plexQuality?.policy.manual = manual
                if !stalled { self.plexQuality?.policy.unavailable.removeAll() }
                self.plexQuality?.notice = stalled ? "Reduced to \(ApplePlexQuality.title(height)) after buffering." : nil
                // Stream indexes belong to a file. Resolve them afresh by language.
                func index(_ tracks: [ServerLibraryTrack], _ tag: String?) -> Int? {
                    guard !option.transcoded, let tag else { return nil }
                    return tracks.first { $0.playbackIndex != nil &&
                        PlaybackTrackSelection.shared.languageMatches(language: $0.language, preference: tag) }?.playbackIndex?.intValue
                }
                self.preferredAudio = index(option.audio, audio)
                self.audioChoiceExplicit = self.preferredAudio != nil
                self.preferredSubtitle = index(option.subtitles, text)
                self.subtitleChoiceExplicit = self.subtitlesOff || self.preferredSubtitle != nil
                self.start = point
                self.seekRecoveryTarget = nil; self.seekRecoveryUsed = false
                self.reload()
            } catch {
                guard let self, !Task.isCancelled, self.playbackAttempt == attempt else { return }
                self.plexQuality?.policy.unavailable.insert(height)
                self.plexQuality?.notice = "Plex couldn’t open \(ApplePlexQuality.title(height)). Your current version is still selected."
            }
        }
    }

    private func restorePlexInput() -> Bool {
        guard let previous = qualityRollback, let failed = plexQuality?.policy.current else { return false }
        qualityRollback = nil
        plexQuality?.policy = previous.policy
        plexQuality?.policy.unavailable.insert(failed)
        plexQuality?.notice = "Plex couldn’t play this version. Returned to \(ApplePlexQuality.title(previous.policy.current))."
        url = previous.source; effectiveURL = previous.effective
        plexOriginal = previous.original; nativePlexFallback = previous.fallback
        usesNativePlexHDR = previous.fallback != nil
        sourceCapabilities = previous.policy.current == 2160 ? .plexUHD : .stream
        vlcOutput = previous.output; mode = previous.mode; triedOriginal = true
        preferredAudio = previous.tracks.audioIndex; audioChoiceExplicit = preferredAudio != nil
        preferredSubtitle = previous.tracks.subtitleIndex; subtitlesOff = previous.tracks.subtitlesEnabled == false
        subtitleChoiceExplicit = preferredSubtitle != nil || subtitlesOff
        start = previous.time
        reload()
        return true
    }
    #endif

    func changeMode(_ value: Mode, output: ApplePlaybackSource.VLCOutput = .standard) {
        guard value == .native ? sourceCapabilities.allowsNative : sourceCapabilities.allowsVLC,
              value == .compatibility || output == .standard,
              output != .software || sourceCapabilities.allowsSoftwareDecoding,
              output != .original || sourceCapabilities == .plexUHD,
              value != mode || output != vlcOutput else { return }
        start = ApplePlaybackRestartPolicy.position(saved: position, liveEdge: isLiveEdge)
        if seeking { resumePlaying = seekIntendedPlaying }
        vlcOutput = output
        switchedLiveToVLC = false
        // Explicitly choosing Apple starts a new attempt. A failed manual
        // remux may return to the original file that was previously working.
        if value == .native, isPlexVideo { triedOriginal = false }
        mode = value
        // An authenticated preparation already in flight will open the chosen mode.
        guard preparationTask == nil else { return }
        if isLiveEdge { liveReconnectBudget.reset(); restartLive(resume: resumePlaying) }
        else { reload() }
    }
    func switchPlayer() {
        if mode == .native || softwareDecoding {
            changeMode(.compatibility)
        } else if sourceCapabilities.allowsNative {
            changeMode(.native)
        } else if sourceCapabilities.isLocalVideo {
            changeMode(.compatibility, output: .software)
        }
    }
    func retry() {
        if isLiveEdge { liveReconnectBudget.reset(); restartLive(resume: true) }
        else { start = position; resumePlaying = true; reload() }
    }
    func stop() {
        #if os(iOS) || os(tvOS)
        iOSPlaybackDiagnostics.shared.update(self, event: .stopped)
        #endif
        preparationGeneration = UUID(); preparationTask?.cancel(); preparationTask = nil
        clearLocalSource()
        StoragePlayback.shared.stop()
        recoveryTask?.cancel(); recoveryTask = nil; segmentTask?.cancel(); segmentTask = nil
        httpRelay?.stop(); httpRelay = nil; effectiveURL = nil
        nativePlexFallback = nil; usesNativePlexHDR = false; isPlexVideo = false; plexOriginal = nil; triedOriginal = false
        liveHeaders = [:]; switchedLiveToVLC = false
        viewingTracker?.discontinuity(); viewingTracker = nil
        liveChannel = nil; isLiveEdge = false; liveReconnectBudget.reset(); sourceRecovery = nil; episodeRuntime = nil; contentPreferences = nil
        segmentDecision = nil
        stopEngine()
        subtitleIdentity = nil
        downloadedSubtitleFiles.forEach { try? FileManager.default.removeItem(at: $0) }
        downloadedSubtitleFiles = []
    }
    private func stopEngine() {
        #if os(iOS)
        qualityTask?.cancel(); qualityTask = nil
        if plexQuality?.pending != nil { plexQuality?.pending = nil }
        qualityProgress = nil
        let hadDrawable = pictureInPictureDrawable != nil
        pictureInPictureDrawable?.endPictureInPicture()
        pictureInPictureDrawable = nil
        #elseif os(tvOS)
        displayMatching.reset()
        let hadDrawable = activeVLC != nil
        #endif
        pendingVLCURL = nil
        playbackAttempt = UUID()
        viewingTracker?.discontinuity()
        activeSeekTarget = nil; queuedSeekTarget = nil
        seekDispatchGeneration = UUID(); seekDispatchTask?.cancel(); seekDispatchTask = nil
        waitingForVideoSurface = false; seeking = false; nativeSeekGeneration = UUID()
        nativeSeekTask?.cancel(); nativeSeekTask = nil
        trace("stop")
        stopping = true
        cancelPausedTrackChange()
        itemObserver?.invalidate(); itemObserver = nil
        observers.forEach(NotificationCenter.default.removeObserver); observers.removeAll()
        restoringNativePosition = false
        native.pause(); native.replaceCurrentItem(with: nil)
        activeVLC?.delegate = nil; vlcDelegate = nil
        let player = activeVLC
        activeVLC = nil
        player?.stop()
        if needsOrderedStop, let player {
            // VLC stops asynchronously. Releasing a running player from
            // its last time callback can reenter VLC with its timer lock held.
            // Retain it through stop and finish on the main actor before
            // starting another input on the same video surface.
            needsOrderedStop = false
            retiringPlayer = player
            Task { @MainActor [weak self] in
                // Allow a queued opening notification to run first. Bound the
                // wait in case an interrupted network input never signals stop.
                for _ in 0..<80 {
                    try? await Task.sleep(for: .milliseconds(25))
                    if player.state == .stopped || player.state == .error { break }
                }
                if hadDrawable { player.drawable = nil }
                guard let self, self.retiringPlayer === player else { return }
                self.retiringPlayer = nil
                if let url = self.pendingVLCURL, !self.stopping, self.mode == .compatibility {
                    self.pendingVLCURL = nil
                    self.prepareVLC(url)
                } else {
                    self.startPreparedVLC()
                }
            }
        } else if hadDrawable { player?.drawable = nil }
        playing = false; buffering = false
    }
    func toggle() {
        viewingTracker?.discontinuity()
        guard AppleFeatureAccess.allowed else { stop(); return }
        if pendingVLCURL != nil {
            resumePlaying.toggle()
            pendingPause = !resumePlaying && start == 0
            return
        }
        if preparationTask != nil || restoringNativePosition || pendingVLCStart != nil {
            resumePlaying.toggle()
            return
        }
        if seeking {
            seekIntendedPlaying.toggle(); resumePlaying = seekIntendedPlaying
            // The latest target still owns the seek; toggling changes its final pause state.
            seek(position)
            return
        }
        cancelPausedTrackChange()
        pendingPause = false
        if playing {
            if mode == .native { native.pause() } else { compatibility.pause() }
            playing = false; resumePlaying = false
        }
        else {
            let now = ProcessInfo.processInfo.systemUptime
            health.deferTimeout(now: now, position: position); resumePlaying = true
            if mode == .native { native.playImmediately(atRate: Float(settings.speed)); playing = true }
            else if compatibility.isSeekable && position > 0 { resumeVLC(at: position, pauseAfterSeek: false) }
            else { compatibility.play(); compatibility.rate = Float(settings.speed); playing = true }
        }
    }
    func seek(_ seconds: Double, userInitiated: Bool = true) {
        guard seconds.isFinite, !stopping, canSeek, duration > 0 else { return }
        viewingTracker?.discontinuity()
        if !seeking { seekIntendedPlaying = playing }
        restoringVLCPosition = false
        // Stay on the same media input. A scrub is an asynchronous seek, never a source reload.
        let value = max(0, min(seconds, max(0, duration - 0.1)))
        seekRecoveryTarget = value; seekRecoveryUsed = false
        health.deferTimeout(now: ProcessInfo.processInfo.systemUptime, position: value)
        recoverySuppressedUntil = ProcessInfo.processInfo.systemUptime + 20
        if userInitiated, let runtime = episodeRuntime {
            let from = Int64(position * 1000), to = Int64(value * 1000)
            Task { try? await runtime.manualSeek(fromMs: from, toMs: to) }
        }
        failure = nil; ended = false
        if activeSeekTarget != nil {
            // Do not send another network seek while the demuxer is still
            // completing one. Repeated taps replace only the queued target.
            queuedSeekTarget = value; position = value; seeking = true; buffering = true
            return
        }
        seekDispatchTask?.cancel()
        let dispatchGeneration = UUID(); seekDispatchGeneration = dispatchGeneration
        // Ignore completion from a superseded seek while a burst of +15/-15 taps accumulates.
        nativeSeekGeneration = UUID(); nativeSeekTask?.cancel(); native.currentItem?.cancelPendingSeeks()
        cancelPausedTrackChange()
        seeking = true; buffering = true; position = value
        if mode == .compatibility && !seekIntendedPlaying { compatibility.audio?.volume = 0 }
        seekDispatchTask = Task { @MainActor [weak self] in
            do { try await Task.sleep(for: .milliseconds(180)) } catch { return }
            guard let self, !self.stopping, self.seekDispatchGeneration == dispatchGeneration else { return }
            self.seekDispatchTask = nil
            self.performSeek(value)
        }
    }
    private func performSeek(_ value: Double) {
        activeSeekTarget = value; queuedSeekTarget = nil
        let intent = seekIntendedPlaying
        if mode == .native {
            nativeSeekTask?.cancel(); native.currentItem?.cancelPendingSeeks()
            let generation = UUID(); nativeSeekGeneration = generation
            seeking = true; buffering = true
            native.seek(to: CMTime(seconds: value, preferredTimescale: 1000), toleranceBefore: .zero, toleranceAfter: .zero) { [weak self] finished in
                Task { @MainActor in
                    guard let self, self.nativeSeekGeneration == generation, !self.stopping else { return }
                    self.nativeSeekTask?.cancel(); self.nativeSeekTask = nil
                    if finished {
                        if self.advanceSeekQueue() { return }
                        self.seeking = false; self.buffering = false
                        self.position = value
                        self.completedSeek(at: value)
                        if intent { self.native.playImmediately(atRate: Float(self.settings.speed)) } else { self.native.pause() }
                    } else if !self.recoverSeek() {
                        self.activeSeekTarget = nil; self.seeking = false; self.buffering = false
                        self.failure = "This source could not seek. Your playback is still open; try a different position."
                    }
                }
            }
            nativeSeekTask = Task { @MainActor [weak self] in
                do { try await Task.sleep(for: .seconds(15)) } catch { return }
                guard let self, self.nativeSeekGeneration == generation, self.seeking, !self.stopping else { return }
                self.nativeSeekGeneration = UUID(); self.native.currentItem?.cancelPendingSeeks()
                self.activeSeekTarget = nil
                self.seeking = false; self.buffering = false
                if !self.recoverSeek() { self.failure = "This source did not finish seeking. Try a different position or switch player." }
            }
        } else {
            if intent { seekPlayingVLC(to: value) }
            else { resumeVLC(at: value, pauseAfterSeek: true) }
            seeking = true
        }
        position = value
    }
    private func advanceSeekQueue() -> Bool {
        activeSeekTarget = nil
        guard let next = queuedSeekTarget else { return false }
        performSeek(next)
        return true
    }
    private func completedSeek(at value: Double) {
        // A backward seek must reset the health clock too; it is not a stalled stream.
        let now = ProcessInfo.processInfo.systemUptime
        health.deferTimeout(now: now, position: value)
        #if os(iOS)
        if plexQuality != nil { qualityProgress = value }
        #endif
        recoverySuppressedUntil = now + 5
    }
    private func seekPlayingVLC(to target: Double) {
        cancelPausedTrackChange(); pendingPause = false
        let player = compatibility, generation = pausedTrackGeneration
        pausedTrackPosition = target; position = target; buffering = true
        // Playing seeks keep the decoder and audio running. Only a paused seek
        // needs the mute/play/restore-pause sequence used for track selection.
        if player.state == .paused { player.play() }
        pausedTrackTask = Task { @MainActor [weak self] in
            guard let self else { return }
            let active = { !Task.isCancelled && !self.stopping && self.compatibility === player && self.pausedTrackGeneration == generation }
            let actual = await self.seekVLC(player, to: target, active: active)
            guard active() else { return }
            self.pausedTrackPosition = nil; self.pausedTrackTask = nil
            if let actual {
                if self.advanceSeekQueue() { return }
                self.seeking = false
                self.position = actual; self.playing = player.state == .playing
                self.buffering = false; self.completedSeek(at: actual)
                player.audio?.volume = Int32(self.settings.volume * 100)
            } else if !self.recoverSeek() {
                self.activeSeekTarget = nil; self.seeking = false
                self.buffering = false
                self.failure = "This position could not be loaded. Try another position or switch player."
            }
        }
    }
    private func recoverSeek() -> Bool {
        guard !seekRecoveryUsed, let target = seekRecoveryTarget,
              let url, ["http", "https"].contains(url.scheme?.lowercased() ?? ""),
              liveChannel == nil, !stopping else { return false }
        seekRecoveryUsed = true
        start = target; resumePlaying = seekIntendedPlaying
        // Reopen the original provider URL once, so expired redirect/range
        // connections do not send a VOD seek into the unrelated source resolver.
        reload()
        return true
    }
    private func startPreparedVLC() {
        guard waitingForVideoSurface, !stopping, mode == .compatibility,
              videoSurface.window != nil, videoSurface.bounds.width > 0, videoSurface.bounds.height > 0 else { return }
        guard retiringPlayer == nil else { return }
        // Both a live tune and a movie backup can retire the decoder
        // inside its final timer callback. Order every started VLC input.
        needsOrderedStop = true
        waitingForVideoSurface = false
        compatibility.play()
    }
    func delay(audio: Bool, delta: Int) {
        guard mode == .compatibility else { return }
        if audio { audioDelay = min(2000, max(-2000, audioDelay + delta)); compatibility.currentAudioPlaybackDelay = audioDelay * 1000 }
        else { subtitleDelay = min(10000, max(-10000, subtitleDelay + delta)); compatibility.currentVideoSubTitleDelay = subtitleDelay * 1000 }
        rememberPlaybackChoices()
    }
    func selectAudio(_ index: Int) {
        guard audioTracks.indices.contains(index) else { return }
        preferredAudio = index
        if !restoringPreferences {
            audioChoiceExplicit = true
            #if os(iOS)
            if plexQuality != nil { qualityAudioLanguage = audioTracks[index].language }
            #endif
            contentPreferences?.audioTag = PlaybackTrackSelection.shared.preferenceTag(language: audioTracks[index].language, label: audioTracks[index].title)
            rememberPlaybackChoices()
        }
        trace("audio-select-\(index)")
        if mode == .compatibility {
            changeVLCTrack({ player in
                guard player.audioTracks.indices.contains(index) else { return }
                player.selectTrack(at: index, type: .audio)
            }, selected: { player in
                player.audioTracks.indices.contains(index) && player.audioTracks[index].isSelected
            })
        }
        else if let item = native.currentItem, audioOptions.indices.contains(index), let group = item.asset.mediaSelectionGroup(forMediaCharacteristic: .audible) { item.select(audioOptions[index], in: group) }
        refreshTracks()
    }
    func selectSubtitle(_ index: Int?) {
        if let index, !subtitleTracks.indices.contains(index) { return }
        preferredSubtitle = index; subtitlesOff = index == nil
        if !restoringPreferences {
            subtitleChoiceExplicit = true
            #if os(iOS)
            if plexQuality != nil { qualitySubtitleLanguage = index.flatMap { subtitleTracks[$0].language } }
            #endif
            contentPreferences?.subtitlesEnabled = index != nil
            contentPreferences?.subtitleTag = index.map { PlaybackTrackSelection.shared.preferenceTag(language: subtitleTracks[$0].language, label: subtitleTracks[$0].title) }
            rememberPlaybackChoices()
        }
        if mode == .compatibility {
            changeVLCTrack({ player in
                if let index { player.selectTrack(at: index, type: .text) } else { player.deselectAllTextTracks() }
            }, selected: { player in
                if let index { return player.textTracks.indices.contains(index) && player.textTracks[index].isSelected }
                return !player.textTracks.contains(where: \.isSelected)
            }, textOnly: true)
        } else if let item = native.currentItem, let group = item.asset.mediaSelectionGroup(forMediaCharacteristic: .legible) {
            item.select(index.flatMap { subtitleOptions.indices.contains($0) ? subtitleOptions[$0] : nil }, in: group)
        }
        refreshTracks()
    }
    // Keep an error delivered during a suspended seek only for that seek.
    // The delegate may already see a stopped decoder when it receives the error.
    private var deferredVLCError = false
    private var seekDecoderFailed: Bool {
        let state = compatibility.state
        return state == .error || (deferredVLCError && (state == .stopping || state == .stopped))
    }
    private func cancelPausedTrackChange() {
        deferredVLCError = false
        pausedTrackGeneration = UUID()
        pausedTrackTask?.cancel(); pausedTrackTask = nil
        pausedFrameStep = nil
        pausedSeekBuffer = nil
        preparingPausedFrame = false
        pausedTrackPosition = nil
        pendingVLCStart = nil
        seeking = false
        guard !stopping else { return }
        activeVLC?.audio?.volume = Int32(settings.volume * 100)
        activeVLC?.rate = Float(settings.speed)
    }
    // Dismissing an error does not confirm the opening seek. A new decoder
    // gets a new attempt ID, and an explicit scrub clears restoringVLCPosition.
    private var failedBookmarkAttempt: UUID?
    private func resumeVLC(at target: Double, pauseAfterSeek: Bool) {
        // Keep the original, complete media timeline. VLC's start-time option
        // can expose a clipped duration and a clock relative to that clip.
        // A completed seek also resets the stale interpolated clock on resume.
        let restoringBookmark = pendingVLCStart != nil ||
            (restoringVLCPosition && failedBookmarkAttempt == playbackAttempt)
        cancelPausedTrackChange(); pendingPause = false
        let player = compatibility, generation = pausedTrackGeneration
        pausedTrackPosition = target; position = target; playing = false; buffering = true
        player.audio?.volume = 0
        if player.state != .playing && (!pauseAfterSeek || player.state != .paused) { player.play() }
        pausedTrackTask = Task { @MainActor [weak self] in
            guard let self else { return }
            let active = { !Task.isCancelled && !self.stopping && self.compatibility === player && self.pausedTrackGeneration == generation }
            let ready = await self.waitForVLC(active: active, timeout: 12) {
                (player.state == .playing || (pauseAfterSeek && player.state == .paused)) && player.isSeekable
            }
            guard active() else { return }
            var restoredPosition: Double? = ready ? await self.seekVLC(player, to: target, pauseOnCompletion: pauseAfterSeek, active: active) : nil
            guard active() else { return }
            #if os(iOS)
            if restoredPosition == nil && self.restorePlexInput() { return }
            #endif
            if restoredPosition == nil && self.recoverSeek() { return }
            // The state callback defers errors to this task during the opening
            // seek. A failed decoder still needs the ordinary source fallback.
            if restoringBookmark && restoredPosition == nil && self.seekDecoderFailed && !self.isPlexVideo {
                self.recover()
                return
            }
            if pauseAfterSeek || restoredPosition == nil {
                if player.state != .paused { player.pause() }
                let paused = await self.waitForVLC(active: active) { player.state == .paused }
                if !paused { restoredPosition = nil }
                guard active() else { return }
            }
            if let actual = restoredPosition {
                self.failedBookmarkAttempt = nil
                if self.advanceSeekQueue() { return }
                self.start = actual; self.restoringVLCPosition = true; self.position = actual
                self.completedSeek(at: actual)
            } else {
                self.activeSeekTarget = nil
                // An unsuccessful opening seek leaves the decoder on an unrelated
                // frame. Keep the bookmark for Retry and the session's next save.
                if restoringBookmark {
                    self.failedBookmarkAttempt = self.playbackAttempt
                } else {
                    let actual = Double(player.time.intValue) / 1000
                    if actual >= 0 { self.position = actual }
                }
                self.failure = self.failure ?? "This source did not finish seeking. Playback is still open; try another position or switch player."
            }
            self.duration = max(0, Double(player.media?.length.intValue ?? 0) / 1000)
            self.canSeek = player.isSeekable && self.duration > 0
            self.pausedTrackPosition = nil; self.pausedTrackTask = nil
            self.playing = restoredPosition != nil && !pauseAfterSeek && player.state == .playing
            self.buffering = false; self.seeking = false
            player.audio?.volume = Int32(self.settings.volume * 100)
            self.refreshTracks(); self.restoreTracksIfReady()
            self.trace("resume-restored-\(restoredPosition != nil)")
        }
    }
    private func changeVLCTrack(_ select: @escaping (VLCMediaPlayer) -> Void, selected: @escaping (VLCMediaPlayer) -> Bool, textOnly: Bool = false) {
        guard !stopping else { return }
        guard !playing, compatibility.isSeekable else { select(compatibility); return }
        if selected(compatibility) { return }
        let manualLocalChange = sourceCapabilities.isLocalVideo && !restoringPreferences
        // VLC 4 can stop its input when selecting a new decoder after a paused
        // seek. Let that decoder drain silently, then restore the paused frame.
        // This uses the same media/player; the source is never opened again.
        let target = pausedTrackPosition ?? position
        cancelPausedTrackChange()
        let player = compatibility, generation = pausedTrackGeneration
        pausedTrackPosition = target
        player.audio?.volume = 0
        // A subtitle toggle needs no new video frame. Playing, seeking twice
        // and stepping the paused decoder can stop a local input in VLC 4.
        let pausedText = textOnly && sourceCapabilities.isLocalVideo && player.state == .paused
        if pausedText { select(player) } else { player.play() }
        pausedTrackTask = Task { @MainActor [weak self] in
            guard let self else { return }
            let active = { !Task.isCancelled && !self.stopping && self.compatibility === player && self.pausedTrackGeneration == generation }
            if pausedText {
                let changed = await self.waitForVLC(active: active) { selected(player) || player.state == .stopped }
                guard active() else { return }
                if changed, player.state == .paused, selected(player) {
                    self.pausedTrackPosition = nil; self.pausedTrackTask = nil
                    self.buffering = false
                    player.audio?.volume = Int32(self.settings.volume * 100)
                    self.refreshTracks(); self.refreshStreamInfo()
                    return
                }
                player.play()
            }
            let ready = await self.waitForVLC(active: active) { player.state == .playing }
            guard active() else { return }
            var restoredPosition: Double? = nil
            // A paused seek can publish its target before VLC has flushed the
            // old decoder. Complete a seek with that decoder running before
            // replacing a track; the playing state alone is not sufficient.
            let prepared: Double? = ready ? await self.seekVLC(player, to: target, active: active) : nil
            guard active() else { return }
            self.trace("paused-track-prepared-\(prepared != nil)")
            if prepared != nil {
                select(player)
                let changed = await self.waitForVLC(active: active) { selected(player) }
                guard active() else { return }
                if changed {
                    restoredPosition = await self.seekVLC(player, to: target, pauseOnCompletion: true, active: active)
                    guard active() else { return }
                }
            }
            // A stopped input cannot be resumed. Reopen at most once per
            // explicit change. Preference restoration never triggers a retry.
            if manualLocalChange && (player.state == .stopping || player.state == .stopped || player.state == .error) {
                self.start = target; self.resumePlaying = false
                self.reload()
                return
            }
            if player.state != .paused { player.pause() }
            _ = await self.waitForVLC(active: active) { player.state == .paused }
            guard active() else { return }
            if let actual = restoredPosition {
                self.start = actual; self.restoringVLCPosition = true; self.position = actual
            } else {
                self.failure = self.failure ?? "This track could not be changed while paused. Resume playback and try again."
            }
            self.playing = false; self.buffering = false
            self.pausedTrackPosition = nil; self.pausedTrackTask = nil
            player.audio?.volume = Int32(self.settings.volume * 100)
            self.refreshTracks()
            self.trace("paused-track-restored")
        }
    }
    private func seekPausedVLC(_ player: VLCMediaPlayer, to target: Double, active: @escaping () -> Bool) async -> Double? {
        // VLC 4 can step beyond the requested frame at non-unit playback rates,
        // especially after rebuilding the subtitle renderer. Decode the paused
        // frame at normal speed, then restore the user's rate before resuming.
        preparingPausedFrame = true
        player.rate = 1
        defer { if active() { preparingPausedFrame = false; player.rate = Float(settings.speed) } }
        for attempt in 0..<2 {
            // VLC retains the old pause date across a seek. After a user has
            // waited while paused, MP4 decoding can treat the new timestamps as
            // late and skip whole keyframes. Refresh that date in the same muted
            // player before seeking; the requested target and pause intent stay fixed.
            if player.state != .playing { player.play() }
            guard await waitForVLC(active: active, timeout: 5, condition: { player.state == .playing }) else { return nil }
            player.pause()
            guard await waitForVLC(active: active, timeout: 5, condition: { player.state == .paused }) else { return nil }
            let completion = PausedTrackSeek()
            pausedSeekBuffer = completion
            defer { if pausedSeekBuffer === completion { pausedSeekBuffer = nil } }
            let offset = Int32(clamping: Int64((target * 1000).rounded()) - Int64(player.time.intValue))
            guard player.jump(withOffset: offset, completion: { Task { @MainActor in
                guard active() else { return }
                completion.finished = true
            } }) else { return nil }
            // The seek callback only acknowledges the new clock. Stepping while
            // the demuxer is still refilling its paused decoder can skip to a
            // later keyframe. Wait for this seek's complete buffering cycle.
            guard await waitForVLC(active: active, timeout: 20, condition: {
                completion.finished && completion.buffered
            }) else { trace("paused-seek-buffer-timeout"); return nil }
            trace("paused-seek-buffer-ready")
            // VLC's statistics are refreshed too slowly to confirm a paused frame.
            // Briefly playing until they change adds about a second to every skip.
            // Step one frame after the seek and wait for its decoder callback instead.
            let frame = PausedFrameStep()
            pausedFrameStep = frame
            defer { if pausedFrameStep === frame { pausedFrameStep = nil } }
            player.gotoNextFrame()
            guard await waitForVLC(active: active, timeout: 10, condition: { frame.result != nil }),
                  frame.result == .success else { trace("paused-seek-frame-failed"); return nil }
            var accurateSince: Double?
            let accurate = await waitForVLC(active: active, timeout: 3) {
                guard player.state == .paused && abs(Double(player.time.intValue) / 1000 - target) < 1 else {
                    accurateSince = nil; return false
                }
                // The frame callback precedes display. Let the output clock
                // settle so the synthetic seek timestamp cannot finish this early.
                let now = ProcessInfo.processInfo.systemUptime
                if let since = accurateSince { return now - since >= 0.15 }
                accurateSince = now
                return false
            }
            guard active() else { return nil }
            if accurate {
                let actual = Double(player.time.intValue) / 1000
                trace("paused-seek-frame-ready-\(actual)")
                return actual
            }
            // Some decoders finish their paused flush at a later keyframe.
            // Now that that frame has drained, correct the same player's position
            // once before considering the more expensive source-reopen recovery.
            trace("paused-seek-frame-mismatch-\(attempt)")
        }
        return nil
    }
    private func seekVLC(_ player: VLCMediaPlayer, to target: Double, pauseOnCompletion: Bool = false, active: @escaping () -> Bool) async -> Double? {
        if pauseOnCompletion && !player.videoTracks.isEmpty {
            return await seekPausedVLC(player, to: target, active: active)
        }
        let completion = PausedTrackSeek()
        let displayedBefore = player.media?.statistics.displayedPictures ?? 0
        let needsVideoFrame = !player.videoTracks.isEmpty
        trace("seek-request-\(target)")
        let offset = Int32(clamping: Int64((target * 1000).rounded()) - Int64(player.time.intValue))
        guard player.jump(withOffset: offset, completion: { Task { @MainActor in
            guard active() else { return }
            completion.finished = true
            self.trace("seek-time-completed")
        } }) else { return nil }
        let requestedAt = ProcessInfo.processInfo.systemUptime
        // VLC can publish the target before the network demuxer has supplied a
        // decoded frame. Pausing at that callback can interrupt the read. Verify
        // the new frame while the muted decoder is running, then restore pause.
        let frameReady = await waitForVLC(active: active, timeout: 20) {
            let elapsed = ProcessInfo.processInfo.systemUptime - requestedAt
            let clock = Double(player.time.intValue) / 1000
            // The decoder continues playing during a network seek. Its callback
            // may arrive after the two-second target window has already elapsed.
            let clockReady = clock >= max(0, target - 2) && clock <= target + elapsed * max(1, self.settings.speed) + 2
            // on_seek publishes the requested timestamp before the demuxer has
            // finished. Frames left in the old renderer can increment statistics
            // then too. Do not dispatch the queued seek until the decoder clock
            // actually advances beyond that synthetic timestamp.
            let advance = min(0.2, max(0.01, (self.duration - target) / 2))
            let clockAdvanced = clock > target + advance
            let pictureReady = !needsVideoFrame || (player.hasVideoOut &&
                (player.media?.statistics.displayedPictures ?? 0) > displayedBefore)
            return completion.finished && clockReady && clockAdvanced && pictureReady
        }
        guard active(), frameReady else { trace("seek-frame-not-ready"); return nil }
        // The cached VLC clock can continue interpolating after pause. Retain the
        // completed decoder position rather than testing that drifting clock.
        let completedPosition = Double(player.time.intValue) / 1000
        trace("seek-frame-ready-\(completedPosition)")
        if pauseOnCompletion {
            player.pause()
            guard await waitForVLC(active: active, timeout: 5, condition: { player.state == .paused }) else { return nil }
        }
        return completedPosition
    }
    private func waitForVLC(active: () -> Bool, timeout: Double = 3, condition: () -> Bool) async -> Bool {
        for _ in 0..<Int(timeout * 20) {
            guard active(), !seekDecoderFailed else { return false }
            if condition() { return true }
            do { try await Task.sleep(nanoseconds: 50_000_000) } catch { return false }
        }
        return false
    }
    private func refreshTracks() {
        let audio: [Track], subtitles: [Track]
        if mode == .compatibility {
            audio = compatibility.audioTracks.enumerated().map { index, track in
                Track(id: index, title: trackTitle(track.trackName, fallback: "Audio track \(index + 1)"), selected: track.isSelected, language: track.language)
            }
            subtitles = compatibility.textTracks.enumerated().map { index, track in
                Track(id: index, title: trackTitle(track.trackName, fallback: "Subtitle track \(index + 1)"), selected: track.isSelected, language: track.language)
            }
        } else {
            let item = native.currentItem
            let audioGroup = item?.asset.mediaSelectionGroup(forMediaCharacteristic: .audible)
            let subtitleGroup = item?.asset.mediaSelectionGroup(forMediaCharacteristic: .legible)
            let selectedAudio = audioGroup.flatMap { item?.currentMediaSelection.selectedMediaOption(in: $0) }
            let selectedSubtitle = subtitleGroup.flatMap { item?.currentMediaSelection.selectedMediaOption(in: $0) }
            audio = audioOptions.enumerated().map { index, option in
                Track(id: index, title: option.displayName, selected: option == selectedAudio, language: option.extendedLanguageTag ?? option.locale?.languageCode)
            }
            subtitles = subtitleOptions.enumerated().map { index, option in
                Track(id: index, title: option.displayName, selected: option == selectedSubtitle, language: option.extendedLanguageTag ?? option.locale?.languageCode)
            }
        }
        if audio == audioTracks && subtitles == subtitleTracks && cachedInventory != nil { return }
        // VLC publishes tracks and their language tags incrementally during opening.
        // A default selected before that inventory arrives is not a final language choice.
        func inventory(_ values: [Track]) -> [String] { values.map { "\($0.id):\($0.language ?? "")" } }
        let audioChanged = inventory(audio) != inventory(audioTracks)
        let subtitlesChanged = inventory(subtitles) != inventory(subtitleTracks)
        if audioChanged && !audioChoiceExplicit {
            audioPreferencesApplied = false; preferredAudio = nil; pendingTracks = true
        }
        if (audioChanged || subtitlesChanged) && !subtitleChoiceExplicit {
            subtitlePreferencesApplied = false; preferredSubtitle = nil; pendingTracks = true
        }
        if audioTracks != audio { audioTracks = audio }
        if subtitleTracks != subtitles { subtitleTracks = subtitles }
        // Save the discovered inventory, never the user's current selection. External
        // subtitles added later do not describe tracks inside this source file.
        if cachedInventory != audio || cachedSubtitleInventory != subtitles,
           tracksReady, !audio.isEmpty, liveChannel == nil, externalSubtitles.isEmpty, !stopping,
           let url, trackCacheOwner == AppleViewModels.shared.nativeFeatures().owner() {
            cachedInventory = audio; cachedSubtitleInventory = subtitles
            AppleSourceTrackCache.shared.recordPlayback(url: url, owner: trackCacheOwner,
                audio: audio.compactMap { $0.language ?? $0.title },
                subtitles: subtitles.compactMap { $0.language ?? $0.title })
        }
    }
    private func trackTitle(_ value: String, fallback: String) -> String {
        let title = value.trimmingCharacters(in: .whitespacesAndNewlines)
        return title.isEmpty ? fallback : title
    }
    func attachSubtitle(_ url: URL) -> Bool {
        guard mode == .compatibility else { return false }
        let success = compatibility.addPlaybackSlave(url, type: .subtitle, enforce: true) == 0
        if success {
            externalSubtitles.append(url); subtitlesOff = false
            // Do not let a pending embedded-track preference turn the new file
            // off on the next inventory update or source reload.
            preferredSubtitle = nil; subtitleChoiceExplicit = true
            subtitlePreferencesApplied = true
            contentPreferences?.subtitlesEnabled = true
            contentPreferences?.subtitleTag = nil
            rememberPlaybackChoices()
            refreshTracks()
        }
        return success
    }
    func downloadSubtitle(_ address: URL) async throws -> Bool {
        guard mode == .compatibility, ["https", "http"].contains(address.scheme?.lowercased() ?? "") else { return false }
        let generation = preparationGeneration, owner = AppleViewModels.shared.nativeFeatures().owner()
        let configuration = URLSessionConfiguration.ephemeral
        configuration.httpCookieStorage = nil; configuration.urlCredentialStorage = nil; configuration.urlCache = nil
        configuration.timeoutIntervalForRequest = 20; configuration.timeoutIntervalForResource = 30
        let session = URLSession(configuration: configuration)
        defer { session.invalidateAndCancel() }
        // Provider download URLs receive no Plex token or playback headers.
        let (bytes, response) = try await session.data(from: address)
        guard !Task.isCancelled, generation == preparationGeneration, !stopping,
              owner == AppleViewModels.shared.nativeFeatures().owner(),
              let response = response as? HTTPURLResponse, response.statusCode == 200,
              !bytes.isEmpty, bytes.count <= 4 * 1024 * 1024,
              let text = String(data: bytes, encoding: .utf8) ?? String(data: bytes, encoding: .isoLatin1),
              !text.trimmingCharacters(in: .whitespacesAndNewlines).lowercased().hasPrefix("<"),
              text.contains("-->") || text.contains("[Events]") else { return false }
        let suffix = text.contains("[Events]") ? "ass" : text.trimmingCharacters(in: .whitespacesAndNewlines).hasPrefix("WEBVTT") ? "vtt" : "srt"
        let local = FileManager.default.temporaryDirectory.appendingPathComponent("torve-subtitle-" + UUID().uuidString).appendingPathExtension(suffix)
        try bytes.write(to: local, options: .atomic)
        guard attachSubtitle(local) else { try? FileManager.default.removeItem(at: local); return false }
        downloadedSubtitleFiles.append(local)
        return true
    }
    func update(_ change: (inout ApplePlaybackSettings) -> Void) {
        change(&settings); settings.save(); applyEffects()
        rememberPlaybackChoices()
    }
    func setPicture(_ picture: ApplePlaybackSettings.Picture) {
        guard settings.picture != picture else { return }
        #if os(iOS)
        if sourceCapabilities.isLocalVideo, mode == .compatibility {
            // Fit and Fill only change scaling. Avoid resetting the aspect
            // ratio, picture filters and other tracks on a playing movie.
            let previous = settings.picture
            settings.picture = picture
            settings.save()
            if let player = activeVLC,
               (previous == .source || previous == .fill), (picture == .source || picture == .fill) {
                player.videoFitMode = picture == .fill ? .larger : .smaller
            } else {
                applyPictureFormat()
            }
            rememberPlaybackChoices()
            return
        }
        #endif
        update { $0.picture = picture }
    }
    private func rememberPlaybackChoices() {
        guard !restoringPreferences else { return }
        contentPreferences?.save(delay: audioDelay, speed: settings.speed, picture: settings.picture.preferenceName)
    }
    func setEqualizerPreset(_ name: String) {
        if let preset = VLCAudioEqualizer.presets.first(where: { $0.name == name }) { eq = VLCAudioEqualizer(preset: preset) }
        else {
            eq = VLCAudioEqualizer()
            eq.bands.forEach { $0.amplification = name == "Dialogue" && $0.frequency >= 500 && $0.frequency <= 4000 ? 4 : 0 }
            if name == "Dialogue" { eq.preAmplification = -4 }
        }
        updateEqualizer {
            $0.eqEnabled = true; $0.eqPreset = name
            $0.eqPreamp = Double(eq.preAmplification)
            $0.eqBands = eq.bands.map { Double($0.amplification) }
        }
    }
    // Dragging a band should only change the audio filter. Persist once at
    // the end of the drag without resending unrelated playback preferences.
    func updateEqualizer(preview: Bool = false, _ change: (inout ApplePlaybackSettings) -> Void) {
        guard mode == .compatibility else { return }
        change(&settings)
        if !preview { settings.save() }
        applyEqualizer()
    }
    private func applyEqualizer() {
        guard let activeVLC else { return }
        eq.preAmplification = Float(settings.eqPreamp)
        for (index, band) in eq.bands.enumerated() where settings.eqBands.indices.contains(index) {
            band.amplification = Float(settings.eqBands[index])
        }
        activeVLC.equalizer = settings.eqEnabled ? eq : nil
    }
    func applySubtitleAppearance(_ value: ApplePlaybackSettings) {
        let rendererChanged = settings.subtitleColor != value.subtitleColor || settings.subtitleBackground != value.subtitleBackground || settings.subtitleBold != value.subtitleBold || settings.subtitlePosition != value.subtitlePosition
        update {
            $0.subtitleScale = value.subtitleScale; $0.subtitleColor = value.subtitleColor
            $0.subtitleBackground = value.subtitleBackground; $0.subtitleBold = value.subtitleBold; $0.subtitlePosition = value.subtitlePosition
        }
        guard mode == .compatibility, rendererChanged else { return }
        // VLC 4's legacy font setters are stubs. Use supported renderer options in
        // a new instance, retaining the drawable, playhead, selected tracks and pause state.
        // Keep the user's intent through reload. While opening, playing is
        // false even if the user still expects playback to start.
        start = position
        reload()
    }
    func applyBuffer(_ milliseconds: Int) {
        guard settings.bufferMs != milliseconds else { return }
        start = position
        update { $0.bufferMs = milliseconds }
        reload()
    }
    func resetVideo() { update { $0.brightness = 1; $0.contrast = 1; $0.saturation = 1; $0.gamma = 1; $0.deinterlace = false } }
    func viewport(_ size: CGSize) { guard size != viewportSize else { return }; viewportSize = size; applyPictureFormat() }
    private func applyPictureFormat() {
        guard mode == .compatibility, activeVLC != nil else { return }
        if settings.picture == .stretch, viewportSize.width > 0, viewportSize.height > 0 {
            compatibility.videoAspectRatio = "\(Int(viewportSize.width)):\(Int(viewportSize.height))"
        } else { compatibility.videoAspectRatio = settings.picture.vlcRatio }
        compatibility.scaleFactor = 0
        compatibility.videoFitMode = settings.picture == .fill ? .larger : .smaller
    }
    private func applyEffects() {
        native.volume = Float(settings.volume)
        if mode == .native {
            if playing { native.rate = Float(settings.speed) }
            applyNativeSubtitleStyle()
            return
        }
        compatibility.rate = preparingPausedFrame ? 1 : Float(settings.speed)
        if liveChannel != nil {
            let channels = AppleViewModels.shared.resolve(name: "ChannelsViewModel") as! ChannelsViewModel
            let audioMode = (channels.state.value as! ChannelsUiState).liveAudioOutputMode
            compatibility.audioMixMode = audioMode == .forceStereoPcm ? .modeStereo : .modeUnset
        }
        let silentRestore = pendingVLCStart != nil || (pausedTrackPosition != nil && (!seeking || !seekIntendedPlaying))
        compatibility.audio?.volume = silentRestore ? 0 : Int32(settings.volume * 100)
        applyPictureFormat()
        compatibility.currentSubTitleFontScale = Float(settings.subtitleScale)
        // A saved live TV filter must not process progressive UHD movie frames.
        let deinterlace = sourceCapabilities != .plexUHD && settings.deinterlace
        if deinterlace != deinterlaceActive {
            compatibility.setDeinterlaceFilter(deinterlace ? "yadif" : nil)
            deinterlaceActive = deinterlace
        }
        applyEqualizer()
        // Build 499 crashed in VLCKit adjust.c / FilterPlanar on a Plex
        // video frame. Do not construct or enable the filter on that input,
        // including before track discovery or when restoring saved settings.
        guard allowsPictureAdjustments, settings.hasPictureAdjustments || adjustmentsActive else { return }
        let filter = compatibility.adjustFilter
        filter.brightness.value = NSNumber(value: settings.brightness)
        filter.contrast.value = NSNumber(value: settings.contrast)
        filter.saturation.value = NSNumber(value: settings.saturation)
        filter.gamma.value = NSNumber(value: settings.gamma)
        filter.isEnabled = settings.hasPictureAdjustments
        adjustmentsActive = settings.hasPictureAdjustments
    }
    private var subtitleControlsVisible = false
    func subtitleControls(_ visible: Bool) {
        guard subtitleControlsVisible != visible else { return }
        subtitleControlsVisible = visible
        if mode == .native { applyNativeSubtitleStyle() }
    }
    private func applyNativeSubtitleStyle() {
        let rgb = settings.subtitleColor.rgb
        let rgba: [NSNumber] = [1, NSNumber(value: Double((rgb >> 16) & 255) / 255), NSNumber(value: Double((rgb >> 8) & 255) / 255), NSNumber(value: Double(rgb & 255) / 255)]
        let attributes: [String: Any] = [
            kCMTextMarkupAttribute_ForegroundColorARGB as String: rgba,
            kCMTextMarkupAttribute_BackgroundColorARGB as String: [settings.subtitleBackground ? 0.65 : 0, 0, 0, 0],
            kCMTextMarkupAttribute_CharacterEdgeStyle as String: kCMTextMarkupCharacterEdgeStyle_Uniform,
            kCMTextMarkupAttribute_RelativeFontSize as String: settings.subtitleScale * 100,
            kCMTextMarkupAttribute_BoldStyle as String: settings.subtitleBold,
            kCMTextMarkupAttribute_OrthogonalLinePositionPercentageRelativeToWritingDirection as String: min(settings.subtitlePosition.linePosition, subtitleControlsVisible ? 65 : 100),
        ]
        if let rule = AVTextStyleRule(textMarkupAttributes: attributes) { native.currentItem?.textStyleRules = [rule] }
    }
    private func observeViewingCoverage() {
        guard position.isFinite, duration.isFinite else { viewingTracker?.discontinuity(); return }
        viewingTracker?.observe(positionMs: Int64(max(0, position) * 1000), durationMs: Int64(max(0, duration) * 1000),
            monotonicMs: Int64(ProcessInfo.processInfo.systemUptime * 1000),
            playing: playing && (mode == .native ? native.timeControlStatus == .playing : compatibility.state == .playing) &&
                !buffering && !seeking && failure == nil && !ended,
            ready: tracksReady && firstFrameRecorded && pausedTrackPosition == nil && pendingVLCStart == nil,
            rate: settings.speed)
    }
    private var tracksReady: Bool {
        mode == .native ? native.currentItem?.status == .readyToPlay :
            (compatibility.state == .playing || compatibility.state == .paused)
    }
    private func restoreTracksIfReady() {
        guard tracksReady, pausedTrackPosition == nil, pendingVLCStart == nil,
              pendingTracks, !audioTracks.isEmpty || !subtitleTracks.isEmpty else { return }
        let preferences = ApplePreferencesStore.shared.state
        var audioLanguage = PlaybackLanguagePolicy.shared.preferredLanguage(preference: preferences.preferredAudioLanguage,
                                                                           appLanguage: preferences.appLanguage.code)
        var subtitleLanguage = preferences.preferredSubtitleLanguage.trimmingCharacters(in: .whitespacesAndNewlines)
        #if os(iOS)
        if let qualityAudioLanguage { audioLanguage = qualityAudioLanguage }
        if let qualitySubtitleLanguage { subtitleLanguage = qualitySubtitleLanguage }
        #endif
        func sharedTracks(_ values: [Track]) -> [TrackDescription] {
            values.map { TrackDescription(id: Int32($0.id), label: $0.title, language: $0.language,
                isSelected: $0.selected, formatHint: nil, channelCount: nil) }
        }
        restoringPreferences = true
        defer { restoringPreferences = false }
        if !audioPreferencesApplied && !audioTracks.isEmpty {
            let choice = preferredAudio.map { KotlinInt(value: Int32($0)) } ?? PlaybackLanguagePolicy.shared.audioId(
                tracks: sharedTracks(audioTracks), preferredLanguage: audioLanguage,
                rememberedTag: contentPreferences?.audioTag)
            trace("audio-preference-\(audioLanguage)-choice-\(choice?.int32Value ?? -1)")
            if let choice, audioTracks.indices.contains(Int(choice.int32Value)) {
                let index = Int(choice.int32Value)
                if !audioTracks[index].selected { selectAudio(index) }
                // Selection is asynchronous in VLC. Confirm it on the next inventory
                // update instead of treating the request itself as success.
                audioPreferencesApplied = audioTracks.indices.contains(index) && audioTracks[index].selected
            } else {
                // Pre-play choices can arrive before VLC publishes the full inventory.
                audioPreferencesApplied = preferredAudio == nil
            }
        }
        if !subtitlePreferencesApplied && audioPreferencesApplied && !subtitleTracks.isEmpty {
            subtitlePreferencesApplied = true
            let selectedAudio = preferredAudio.flatMap { audioTracks.indices.contains($0) ? audioTracks[$0] : nil } ?? audioTracks.first(where: \.selected)
            let audioMatched = audioLanguage.isEmpty || PlaybackTrackSelection.shared.languageMatches(language: selectedAudio?.language, preference: audioLanguage)
            let fallbackLanguage = !audioMatched && preferences.allowSubtitleLanguageFallback ? audioLanguage : nil
            let fallback = fallbackLanguage.flatMap { language in
                PlaybackTrackSelection.shared.subtitleId(tracks: sharedTracks(subtitleTracks), rememberedTag: nil,
                                                        preferredLanguage: language, missingAudioLanguage: nil)
            }
            let choice = preferredSubtitle.map { KotlinInt(value: Int32($0)) } ?? fallback ?? PlaybackTrackSelection.shared.subtitleId(
                tracks: sharedTracks(subtitleTracks), rememberedTag: contentPreferences?.subtitleTag,
                preferredLanguage: subtitleLanguage.isEmpty ? nil : subtitleLanguage, missingAudioLanguage: nil)
            // A remembered 'off' from another source must not disable the newly requested fallback.
            if fallback != nil && !subtitleChoiceExplicit { subtitlesOff = false }
            if subtitlesOff { selectSubtitle(nil) }
            else if let choice {
                let index = Int(choice.int32Value)
                if subtitleTracks.indices.contains(index) { selectSubtitle(index) }
                else { subtitlePreferencesApplied = false }
            }
        }
        pendingTracks = !(audioPreferencesApplied && subtitlePreferencesApplied)
    }
    private func refreshStreamInfo() {
        let vlcName = switch vlcOutput {
        case .standard: standardVLCName
        case .original: "VLC · Original output"
        case .software: "VLC · Software decoding"
        }
        var values: [(String, String)] = [("Player", mode == .native ? "Apple player" : vlcName)]
        if mode == .compatibility {
            if let track = compatibility.videoTracks.first, let video = track.video {
                values.append(("Resolution", "\(video.width) × \(video.height)"))
                values.append(("Video codec", track.codecName()))
                if video.frameRateDenominator > 0 { values.append(("Frame rate", String(format: "%.2f fps", Double(video.frameRate) / Double(video.frameRateDenominator)))) }
            }
            if let track = compatibility.audioTracks.first(where: \.isSelected), let audio = track.audio {
                values.append(("Audio codec", track.codecName()))
                values.append(("Audio", "\(audio.channelsNumber) channels · \(audio.rate) Hz"))
            }
        } else if let item = native.currentItem {
            if item.presentationSize.width > 0 { values.append(("Resolution", "\(Int(item.presentationSize.width)) × \(Int(item.presentationSize.height))")) }
        }
        values.append(("Audio track", audioTracks.first(where: \.selected)?.title ?? "Default"))
        values.append(("Subtitles", subtitleTracks.first(where: \.selected)?.title ?? "Off"))
        #if os(tvOS)
        if mode == .compatibility { values.append(("Frame-rate matching", displayMatching.status)) }
        #endif
        if !values.elementsEqual(streamInfo, by: { $0.0 == $1.0 && $0.1 == $1.1 }) { streamInfo = values }
    }
    #if os(tvOS)
    private func refreshDisplayMatching() {
        guard !ended, failure == nil else { displayMatching.detached(); return }
        guard
              let track = compatibility.videoTracks.first(where: \.isSelected) ?? compatibility.videoTracks.first,
              let video = track.video else { return }
        let code = track.codec
        let codec = String(bytes: [UInt8(truncatingIfNeeded: code), UInt8(truncatingIfNeeded: code >> 8),
            UInt8(truncatingIfNeeded: code >> 16), UInt8(truncatingIfNeeded: code >> 24)], encoding: .ascii) ?? ""
        displayMatching.update(window: videoSurface.window, numerator: video.frameRate,
            denominator: video.frameRateDenominator, codec: codec, profile: Int(track.profile),
            width: video.width, height: video.height)
    }
    #endif
    private func trace(_ event: String) {
        #if DEBUG
        if let compatibility = activeVLC, (url?.isFileURL == true || url?.host == "127.0.0.1"),
           ProcessInfo.processInfo.arguments.contains("--torve-playback-review") || ProcessInfo.processInfo.arguments.contains("--torve-player-diagnostics") {
            print("[TorvePlayerReview] \(event) state=\(compatibility.state.rawValue) position=\(position) clock=\(compatibility.time.intValue) duration=\(duration) frames=\(compatibility.media?.statistics.displayedPictures ?? 0) video=\(compatibility.hasVideoOut) seeking=\(seeking) active=\(activeSeekTarget ?? -1) queued=\(queuedSeekTarget ?? -1)")
        }
        #endif
    }
    #if DEBUG
    #if os(iOS)
    // Diagnostics must not construct an idle decoder during a handoff.
    var reviewVLCState: VLCMediaPlayerState {
        (activeVLC ?? retiringPlayer)?.state ?? .stopped
    }
    #endif
    var reviewState: String {
        if mode == .native {
            return "mode=native;clock=\(native.currentTime().seconds);loads=\(reviewLoads);rate=\(native.rate);styles=\(native.currentItem?.textStyleRules?.count ?? 0);audio=\(audioTracks.first(where: \.selected)?.id ?? -1);subtitle=\(subtitleTracks.first(where: \.selected)?.id ?? -1);subtitlesOff=\(subtitlesOff);position=\(position);duration=\(duration);seeking=\(seeking);buffering=\(buffering);failed=\(failure != nil)"
        }
        guard let compatibility = activeVLC else { return "mode=idle;loads=\(reviewLoads)" }
        let brightness = allowsPictureAdjustments ? (compatibility.adjustFilter.brightness.value as? NSNumber)?.doubleValue ?? -1 : 1
        let frames = compatibility.media?.statistics.displayedPictures ?? 0
        let rendered = frames > 0 && compatibility.hasVideoOut && !videoSurface.subviews.isEmpty
        var qualityReview = ""
        #if os(iOS)
        if let q = plexQuality { qualityReview = ";tier=\(q.policy.current);manual=\(q.policy.manual);transcode=\(q.current?.transcoded == true)" }
        #endif
        return "mode=vlc;loads=\(reviewLoads);ratio=\(compatibility.videoAspectRatio ?? "source");rate=\(compatibility.rate);scale=\(compatibility.currentSubTitleFontScale);eq=\(compatibility.equalizer != nil);preamp=\(compatibility.equalizer?.preAmplification ?? 0);brightness=\(brightness);adjust=\(adjustmentsActive);savedAdjust=\(settings.hasPictureAdjustments);audio=\(audioTracks.first(where: \.selected)?.id ?? -1);subtitle=\(subtitleTracks.first(where: \.selected)?.id ?? -1);subtitlesOff=\(subtitlesOff);trackChange=\(pausedTrackPosition != nil);paused=\(compatibility.state == .paused);position=\(position);duration=\(duration);clock=\(Double(compatibility.time.intValue) / 1000);seeking=\(seeking);buffering=\(buffering);failed=\(failure != nil);frames=\(frames);video=\(compatibility.hasVideoOut);software=\(softwareDecoding);rendered=\(rendered);uhd=\(sourceCapabilities == .plexUHD);output=\(vlcOutput.rawValue);deinterlace=\(deinterlaceActive);savedDeinterlace=\(settings.deinterlace)\(qualityReview)"
    }
    #endif
    private func recover() {
        guard recoveryTask == nil, !stopping else { return }
        if isLiveEdge { recoverLive(); return }
        #if os(iOS)
        if restorePlexInput() { return }
        #endif
        if mode == .compatibility, sourceCapabilities == .plexUHD, vlcOutput == .standard {
            // A device may reject packed output. Retry the very same part
            // once with VLC's default pixel format before any server fallback.
            changeMode(.compatibility, output: .original)
            return
        }
        if mode == .compatibility && sourceCapabilities == .localBoth && !softwareDecoding {
            // Inspection confirmed that the native decoder supports this download.
            // If that fails too, the localVLC branch below prevents a retry loop.
            changeMode(.native)
            return
        }
        if mode == .native && sourceCapabilities == .localBoth {
            sourceCapabilities = .localVLC
            changeMode(.compatibility)
            return
        }
        // A direct Plex file can be unsupported by Apple even without an
        // alternate remux. Return to the same authenticated input in VLC.
        if mode == .native, isPlexVideo, nativePlexFallback == nil, !triedOriginal {
            triedOriginal = true
            changeMode(.compatibility)
            return
        }
        if let source = url, let fallback = nativePlexFallback {
            if mode == .native, !triedOriginal, plexOriginal != nil {
                trace("plex-original-vlc")
                changeMode(.compatibility)
                return
            }
            #if os(iOS)
            if plexQuality?.policy.manual == true {
                failure = "This version couldn’t play. Choose a lower playback quality or try again."
                buffering = false; playing = false
                return
            }
            clearPlexQuality()
            #endif
            nativePlexFallback = nil
            plexOriginal = nil
            if let address = URL(string: fallback.url), let httpRelay,
               let relayed = try? httpRelay.addFallback(address, for: source, headers: fallback.headers) {
                url = address; effectiveURL = relayed; start = position; mode = .native
                usesNativePlexHDR = false
                vlcOutput = .standard
                sourceCapabilities = .stream
                preferredAudio = fallback.audioIndex?.intValue
                audioChoiceExplicit = preferredAudio != nil
                preferredSubtitle = nil
                if let enabled = fallback.subtitlesEnabled {
                    subtitlesOff = !enabled.boolValue; subtitleChoiceExplicit = true
                } else { subtitleChoiceExplicit = false }
                trace("plex-hdr-fallback")
                reload(); return
            }
        }
        if recoverSeek() { return }
        if !usedFallback, let fallback, fallback != url {
            usedFallback = true; start = position; url = fallback
            clearLocalSource()
            httpRelay?.stop(); httpRelay = nil; effectiveURL = nil
            reload(); return
        }
        recoverSource(automatic: true)
    }
    func tryAnotherSource() { recoverSource(automatic: false) }
    private func clearLocalSource() {
        #if os(iOS)
        clearPlexQuality()
        #endif
        localAsset?.cancelLoading(); localAsset = nil
        vlcOutput = .standard; sourceCapabilities = .stream
    }
    private func recoverSource(automatic: Bool) {
        guard recoveryTask == nil, let failedURL = url else { return }
        #if os(iOS) || os(tvOS)
        iOSPlaybackDiagnostics.shared.update(self, event: .recovering)
        #endif
        let savedPosition = position, savedDuration = duration
        let intent = seeking ? seekIntendedPlaying : (playing || resumePlaying)
        let generation = preparationGeneration, recovery = sourceRecovery
        stopEngine(); buffering = true; failure = nil
        let attempt = playbackAttempt
        recoveryTask = Task { [weak self] in
            let candidate = try? await recovery?.recover(url: failedURL.absoluteString,
                durationMs: Int64(savedDuration * 1000), automatic: automatic)
            guard let self, !Task.isCancelled, self.preparationGeneration == generation else { return }
            guard self.playbackAttempt == attempt else { return }
            self.recoveryTask = nil; self.canRecoverSource = recovery?.available() == true
            if let candidate, let address = URL(string: candidate.url), ["http", "https"].contains(address.scheme?.lowercased() ?? "") {
                self.url = address; self.fallback = candidate.fallback.flatMap(URL.init(string:))
                self.httpRelay?.stop(); self.httpRelay = nil; self.effectiveURL = nil
                self.nativePlexFallback = nil; self.usesNativePlexHDR = false; self.isPlexVideo = false; self.plexOriginal = nil; self.triedOriginal = false
                self.clearLocalSource()
                self.mode = .compatibility
                self.usedFallback = false; self.start = savedPosition; self.resumePlaying = intent
                self.segmentsAnalyzed = false; self.segmentDecision = nil; self.segmentMarkers = []
                self.reload()
            } else {
                self.buffering = false; self.playing = false; self.position = savedPosition
                self.failure = "This source could not continue. Your position is saved. Try another source or return to details."
                #if os(iOS) || os(tvOS)
                iOSPlaybackDiagnostics.shared.update(self, event: .failed)
                #endif
            }
        }
    }
    private func restartLive(resume: Bool) {
        guard isLiveEdge, let original = url else { return }
        preparationGeneration = UUID(); preparationTask?.cancel(); preparationTask = nil
        recoveryTask?.cancel(); recoveryTask = nil
        stopEngine()
        httpRelay?.stop(); httpRelay = nil; effectiveURL = nil
        start = 0; position = 0; duration = 0; canSeek = false
        seekRecoveryTarget = nil; seekRecoveryUsed = false
        resumePlaying = resume; ended = false; failure = nil; buffering = true
        let headers = liveHeaders
        guard !headers.isEmpty else { reload(); return }
        let generation = preparationGeneration
        preparationTask = Task { [weak self] in
            guard let self, !Task.isCancelled, self.preparationGeneration == generation else { return }
            let relay = ApplePlaybackHTTPRelay(); self.httpRelay = relay
            do {
                let address = try await relay.start(url: original, headers: headers)
                guard !Task.isCancelled, self.preparationGeneration == generation else { return }
                self.effectiveURL = address; self.preparationTask = nil
                self.reload()
            } catch {
                guard !Task.isCancelled, self.preparationGeneration == generation else { return }
                self.preparationTask = nil; self.stopping = false
                self.recoverLive()
            }
        }
    }
    private func recoverLive() {
        guard recoveryTask == nil else { return }
        let intent = resumePlaying || playing
        let retry = liveReconnectBudget.nextAttempt(canSwitchToVLC: mode == .native && sourceCapabilities.allowsVLC,
            hadOutput: health.hasOutput, externalPlayback: native.isExternalPlaybackActive)
        stopEngine(); httpRelay?.stop(); httpRelay = nil; effectiveURL = nil
        canSeek = false; ended = false
        guard let retry else {
            buffering = false
            failure = "This channel couldn’t play. Try again or choose another channel."
            return
        }
        failure = nil; buffering = true
        let attempt = playbackAttempt
        recoveryTask = Task { @MainActor [weak self] in
            do { try await Task.sleep(for: .seconds(retry.delay)) } catch { return }
            guard let self, !Task.isCancelled, self.playbackAttempt == attempt, self.isLiveEdge else { return }
            self.recoveryTask = nil
            if retry.switchToVLC {
                self.switchedLiveToVLC = true
                self.mode = .compatibility
            }
            self.restartLive(resume: intent)
        }
    }
    private func observePlaybackHealth() {
        guard !ended, failure == nil, recoveryTask == nil else { return }
        let now = ProcessInfo.processInfo.systemUptime
        // A bookmark isn't a seek until VLC plays and resumeVLC takes ownership.
        // Leave opening on the startup deadline, ignoring pre-seek output.
        let blocked = seeking || pausedTrackPosition != nil
        #if os(tvOS)
        let displaySwitch = displayMatching.switching(now: now)
        #else
        let displaySwitch = false
        #endif
        let count: Double?, outputReady: Bool
        var companionAudio: Double?
        if mode == .compatibility {
            let statistics = compatibility.media?.statistics
            let videoExpected = UIApplication.shared.applicationState == .active &&
                (compatibility.hasVideoOut || !compatibility.videoTracks.isEmpty)
            if videoExpected {
                count = Double(statistics?.displayedPictures ?? 0)
                outputReady = compatibility.hasVideoOut && (count ?? 0) > 0
                if compatibility.audioTracks.contains(where: \.isSelected), settings.volume > 0 {
                    companionAudio = Double(statistics?.playedAudioBuffers ?? 0)
                }
            } else {
                count = Double(statistics?.playedAudioBuffers ?? 0)
                outputReady = !compatibility.audioTracks.isEmpty && (count ?? 0) > 0
            }
        } else {
            count = nil
            let missing = waitingForPlexPicture
            let hasVideo = (native.currentItem?.presentationSize.width ?? 0) > 0
            // Only a mounted foreground AVKit surface can attest local display readiness.
            let missingLocalPicture = hasVideo && !native.isExternalPlaybackActive &&
                UIApplication.shared.applicationState == .active &&
                videoController?.player === native && videoController?.viewIfLoaded?.window != nil &&
                videoController?.isReadyForDisplay == false
            outputReady = !missing && !missingLocalPicture && (native.isExternalPlaybackActive ||
                hasVideo ||
                (!sourceCapabilities.isLocalVideo && !audioOptions.isEmpty))
            // A Plex HLS variant can report a size and play audio indefinitely
            // while AVKit has no displayable frame. Ignore pauses, PiP and TV mode changes.
            if missing && native.currentItem?.status == .readyToPlay && !blocked && !displaySwitch &&
                !restoringNativePosition && resumePlaying && UIApplication.shared.applicationState == .active &&
                videoController?.viewIfLoaded?.window != nil {
                let since = missingPictureSince ?? now
                missingPictureSince = since
                if now - since >= 8 { recover(); return }
            } else { missingPictureSince = nil }
        }
        let observation = health.observe(now: now, position: position, renderedCount: count,
            outputReady: outputReady && pendingVLCStart == nil,
            suspended: blocked || displaySwitch || !resumePlaying || now < recoverySuppressedUntil,
            companionAudio: companionAudio)
        if !firstFrameRecorded && health.hasOutput, let url {
            firstFrameRecorded = true
            sourceRecovery?.started(url: url.absoluteString, durationMs: Int64(duration * 1000))
        }
        if mode == .compatibility && observation.progressed && !blocked && pendingVLCStart == nil {
            // Actual presented frames/audio supersede an old cache-progress event.
            if buffering { buffering = false }
            let active = resumePlaying && compatibility.state != .paused
            if playing != active { playing = active }
        }
        if isLiveEdge { liveReconnectBudget.observedStableOutput(observation) }
        if let target = seekRecoveryTarget, !seeking, pausedTrackPosition == nil,
           position >= target + 5, !buffering { seekRecoveryTarget = nil }
        #if os(iOS)
        if let quality = plexQuality {
            if observation.progressed && pendingVLCStart == nil {
                qualityProgress = position
                qualityRollback = nil
            } else if !blocked, !restoringNativePosition, !displaySwitch, resumePlaying, !native.isExternalPlaybackActive,
                      !waitingForPlexPicture, now >= recoverySuppressedUntil, UIApplication.shared.applicationState == .active,
                      duration == 0 || position < duration - 3, health.needsQualityReduction(now: now),
                      let lower = quality.lowerTier(enabled: PlexQualityToggle.enabled(owner: trackCacheOwner)) {
                if qualityTask == nil { switchPlexQuality(to: lower, manual: false, stalled: true) }
                if qualityTask != nil { return }
            }
        }
        #endif
        if observation.needsRecovery { recover() }
    }
    private func updateEpisodeSegments() {
        guard let runtime = episodeRuntime, duration > 0, recoveryTask == nil, !ended else { return }
        if !segmentsAnalyzed && segmentTask == nil, let url, firstFrameRecorded {
            segmentsAnalyzed = true
            let chapters = mode == .compatibility ? (compatibility.currentTitleDescription?.chapterDescriptions ?? []).map {
                MediaChapter(title: $0.name ?? "", startMs: Int64($0.timeOffset.intValue),
                    endMs: Int64($0.timeOffset.intValue) + Int64($0.durationTime.intValue))
            } : []
            let generation = preparationGeneration, length = Int64(duration * 1000)
            segmentTask = Task { [weak self] in
                _ = try? await runtime.analyze(durationMs: length, sourceUrl: url.absoluteString, chapters: chapters)
                guard let self, !Task.isCancelled, self.preparationGeneration == generation else { return }
                self.segmentMarkers = runtime.segments
                self.segmentTask = nil
            }
        }
        let decision = runtime.update(positionMs: Int64(position * 1000), durationMs: Int64(duration * 1000), automaticActions: playing && !seeking && pausedTrackPosition == nil)
        if segmentDecision != decision { segmentDecision = decision }
        if playing && !seeking, let target = decision.automaticSeekMs {
            seek(Double(target.int64Value) / 1000, userInitiated: false)
        }
        if decision.state.markWatched {
            let playhead = Int64(position * 1000), length = Int64(duration * 1000)
            Task { try? await runtime.markWatched(positionMs: playhead, durationMs: length) }
        }
    }
    func skipSegment() {
        guard let target = episodeRuntime?.skipAt(positionMs: Int64(position * 1000), durationMs: Int64(duration * 1000)) else { return }
        seek(Double(target.int64Value) / 1000, userInitiated: false)
    }
    func cancelNextEpisode() { episodeRuntime?.cancelNext() }
    func refreshLiveAudio() { applyEffects() }
    private func bindVLCDelegate() {
        let delegate = AppleVLCPlaybackDelegate(owner: self, attempt: playbackAttempt)
        vlcDelegate = delegate; compatibility.delegate = delegate
    }
    fileprivate func acceptsPlaybackAttempt(_ attempt: UUID) -> Bool {
        !stopping && mode == .compatibility && playbackAttempt == attempt
    }
    fileprivate func didStepVLCFrame(_ player: VLCMediaPlayer, result: VLCMediaPlayerFrameStepResult) {
        guard !stopping, compatibility === player, result != .pending else { return }
        pausedFrameStep?.result = result
    }
    fileprivate func didChangeVLCState(_ newState: VLCMediaPlayerState) {
            guard !self.stopping, self.mode == .compatibility else { return }
            let state = self.compatibility.state
            self.trace("state-\(state.rawValue)")
            // The attempt-fenced delegate can reach the main actor after an
            // opening error has already advanced to stopping or stopped.
            // Keep that terminal event without interrupting a recovered player.
            if state == .error || (newState == .error && (state == .stopped || state == .stopping)) {
                // The pending seek owns its bounded recovery and saved target.
                if self.pausedTrackPosition == nil && !self.seeking { self.recover() }
                else { self.deferredVLCError = true }
                return
            }
            if !self.seeking { self.playing = state == .playing && self.pausedTrackPosition == nil && self.pendingVLCStart == nil }
            if state == .playing || state == .paused {
                self.buffering = self.seeking || self.pausedTrackPosition != nil || self.pendingVLCStart != nil
                self.playbackStarted = true
            }
            if state == .paused && self.pausedTrackPosition == nil &&
                !(self.restoringVLCPosition && self.failedBookmarkAttempt == self.playbackAttempt) {
                let frame = Double(self.compatibility.time.intValue) / 1000
                if frame >= 0, self.duration <= 0 || frame <= self.duration + 1,
                   abs(frame - self.position) <= 1 {
                    self.position = frame
                }
            }
            if state == .playing {
                self.applyEffects()
                if let target = self.pendingVLCStart { self.resumeVLC(at: target, pauseAfterSeek: !self.resumePlaying) }
                else if self.pendingPause { self.pendingPause = false; self.compatibility.pause(); self.playing = false }
            }
            if state == .stopped && self.playbackStarted && !self.seeking && self.pausedTrackPosition == nil && self.pendingVLCStart == nil {
                if self.isLiveEdge { self.recover(); return }
                else if self.duration > 0 && self.position >= self.duration - 2 { self.ended = true }
                else { self.recover(); return }
            }
    }
    fileprivate func didBufferVLC(_ progress: Float) {
            guard !self.stopping, self.mode == .compatibility else { return }
            if let seek = self.pausedSeekBuffer {
                if progress < 1 { seek.bufferingStarted = true; seek.buffered = false }
                else if seek.bufferingStarted { seek.buffered = true }
            }
            let state = self.compatibility.state
            let recentlyRendered = self.health.recentlyRendered(now: ProcessInfo.processInfo.systemUptime)
            let buffering = self.seeking || self.pausedTrackPosition != nil || self.pendingVLCStart != nil ||
                (progress < 1 && !recentlyRendered && state != .paused && state != .stopped && state != .stopping)
            if self.buffering != buffering { self.buffering = buffering }
    }
}

/// Keep the callback's input identity even when VLC delivers it after stop/retry.
private final class AppleVLCPlaybackDelegate: NSObject, VLCMediaPlayerDelegate {
    private weak var owner: ApplePlaybackEngine?
    private let attempt: UUID
    init(owner: ApplePlaybackEngine, attempt: UUID) { self.owner = owner; self.attempt = attempt }
    private func deliver(_ action: @escaping @MainActor (ApplePlaybackEngine) -> Void) {
        let attempt = attempt
        Task { @MainActor [weak owner] in
            guard let owner, owner.acceptsPlaybackAttempt(attempt) else { return }
            action(owner)
        }
    }
    func mediaPlayerStateChanged(_ state: VLCMediaPlayerState) {
        deliver { $0.didChangeVLCState(state) }
    }
    func mediaPlayerBufferingChanged(_ progress: Float) {
        deliver { $0.didBufferVLC(progress) }
    }
    @objc(mediaPlayer:nextFrameSteppedWithResult:)
    func mediaPlayer(_ player: VLCMediaPlayer, nextFrameSteppedWith result: VLCMediaPlayerFrameStepResult) {
        deliver { $0.didStepVLCFrame(player, result: result) }
    }
}

@MainActor private final class PausedTrackSeek {
    var finished = false
    var bufferingStarted = false
    var buffered = false
}
@MainActor private final class PausedFrameStep {
    var result: VLCMediaPlayerFrameStepResult?
}

#if DEBUG
private final class PlaybackReviewVLCLogger: NSObject, VLCLogging {
    var level: VLCLogLevel = .error
    func handleMessage(_ message: String, logLevel: VLCLogLevel, context: VLCLogContext?) {
        // Installed only for original local fixture media. Never print URLs.
        guard !message.contains("://") else { return }
        print("[TorveDecoderReview] \(context?.module ?? "VLC") \(message)")
    }
}
#endif

final class AppleVLCVideoSurface: UIView {
    var onReady: (() -> Void)?
    var onDetach: (() -> Void)?
    override func didMoveToWindow() {
        super.didMoveToWindow()
        if let window {
            contentScaleFactor = window.screen.scale
            setNeedsLayout()
            subviews.forEach { $0.setNeedsLayout() }
            onReady?()
        } else { onDetach?() }
    }
    override func didAddSubview(_ subview: UIView) {
        super.didAddSubview(subview)
        // VLC can attach its renderer asynchronously after UIKit has finished
        // laying out the host. Constrain that initial frame as well as resizes.
        subview.autoresizingMask = [.flexibleWidth, .flexibleHeight]
        subview.frame = bounds
        subview.setNeedsLayout()
    }
    override func layoutSubviews() {
        super.layoutSubviews()
        for renderer in subviews {
            if renderer.frame != bounds { renderer.frame = bounds }
            renderer.setNeedsLayout()
        }
        if window != nil { onReady?() }
    }
}
final class AppleVLCVideoHost: UIView {
    var picture = ApplePlaybackSettings.Picture.source {
        didSet { if oldValue != picture { setNeedsLayout() } }
    }
    var surface: UIView? {
        didSet {
            if oldValue !== surface {
                if oldValue?.superview === self { oldValue?.removeFromSuperview() }
            }
            if let surface, surface.superview !== self {
                // Explicitly lay out the retained surface. Autoresizing an
                // old portrait frame while moving hosts can leave it offscreen.
                surface.autoresizingMask = []
                addSubview(surface)
            }
            setNeedsLayout()
        }
    }
    override func layoutSubviews() {
        super.layoutSubviews()
        guard let surface, surface.superview === self, bounds.width > 0, bounds.height > 0 else { return }
        let fitted = AppleVideoLayout.shared.fit(viewWidth: Double(bounds.width), viewHeight: Double(bounds.height),
                                                 aspectRatio: picture.ratio ?? 0)
        let frame = CGRect(x: fitted.x, y: fitted.y, width: fitted.width, height: fitted.height)
        if surface.frame != frame { surface.frame = frame }
        surface.setNeedsLayout()
        surface.layoutIfNeeded()
    }
}
struct AppleCompatibilityVideo: UIViewRepresentable {
    @ObservedObject var engine: ApplePlaybackEngine
    func makeUIView(context: Context) -> AppleVLCVideoHost {
        let host = AppleVLCVideoHost(); host.backgroundColor = .black; host.isUserInteractionEnabled = false
        host.clipsToBounds = true; host.picture = engine.settings.picture
        engine.videoSurface.backgroundColor = .black; engine.videoSurface.isUserInteractionEnabled = false
        host.surface = engine.videoSurface
        return host
    }
    func updateUIView(_ host: AppleVLCVideoHost, context: Context) {
        if host.surface !== engine.videoSurface || engine.videoSurface.superview !== host { host.surface = engine.videoSurface }
        host.picture = engine.settings.picture
    }
    func sizeThatFits(_ proposal: ProposedViewSize, uiView: AppleVLCVideoHost, context: Context) -> CGSize? {
        guard let width = proposal.width, let height = proposal.height else { return nil }
        return CGSize(width: width, height: height)
    }
    static func dismantleUIView(_ host: AppleVLCVideoHost, coordinator: ()) {
        if host.surface?.superview === host { host.surface?.removeFromSuperview() }
    }
}

struct AppleNativeVideo: UIViewControllerRepresentable {
    let engine: ApplePlaybackEngine
    private var player: AVPlayer { engine.native }
    let picture: ApplePlaybackSettings.Picture
    var matchFrameRate = true
    func makeUIViewController(context: Context) -> AppleNativeVideoContainer {
        #if os(tvOS)
        let controller = TVPlaybackSession.shared.nativeVideoController
        #else
        let controller = AppleNativeVideoContainer()
        #endif
        #if os(tvOS)
        controller.video.appliesPreferredDisplayCriteriaAutomatically = matchFrameRate
        #endif
        engine.videoController = controller.video
        controller.video.player = player
        controller.picture = picture
        return controller
    }
    func updateUIViewController(_ controller: AppleNativeVideoContainer, context: Context) {
        #if os(tvOS)
        if controller.video.appliesPreferredDisplayCriteriaAutomatically != matchFrameRate {
            controller.video.player = nil
            controller.video.appliesPreferredDisplayCriteriaAutomatically = matchFrameRate
        }
        #endif
        if controller.video.player !== player { controller.video.player = player }
        if controller.picture != picture { controller.picture = picture; controller.view.setNeedsLayout() }
    }
    static func dismantleUIViewController(_ controller: AppleNativeVideoContainer, coordinator: ()) {
        #if !os(tvOS)
        controller.video.player = nil
        #endif
    }
}

final class AppleNativeVideoContainer: UIViewController, AVPlayerViewControllerDelegate {
    let video = AVPlayerViewController()
    var picture = ApplePlaybackSettings.Picture.source
    override func viewDidLoad() {
        super.viewDidLoad(); view.backgroundColor = .black; view.isUserInteractionEnabled = false
        video.showsPlaybackControls = false
        #if os(iOS)
        video.delegate = self
        video.allowsPictureInPicturePlayback = true
        video.canStartPictureInPictureAutomaticallyFromInline = true
        #endif
        addChild(video); view.addSubview(video.view); video.didMove(toParent: self)
    }
    #if os(iOS)
    func playerViewController(_ playerViewController: AVPlayerViewController,
                              restoreUserInterfaceForPictureInPictureStopWithCompletionHandler completionHandler: @escaping (Bool) -> Void) {
        let session = iOSPlaybackSession.shared
        guard session.request != nil, playerViewController.player === session.engine.native else {
            completionHandler(false)
            return
        }
        session.restore()
        completionHandler(true)
    }
    #endif
    override func viewDidLayoutSubviews() {
        super.viewDidLayoutSubviews()
        var frame = view.bounds
        if let ratio = picture.ratio {
            let fitted = AppleVideoLayout.shared.fit(viewWidth: Double(frame.width), viewHeight: Double(frame.height), aspectRatio: ratio)
            frame = CGRect(x: fitted.x, y: fitted.y, width: fitted.width, height: fitted.height)
            video.videoGravity = .resize
        } else { video.videoGravity = picture == .fill ? .resizeAspectFill : picture == .stretch ? .resize : .resizeAspect }
        video.view.frame = frame
    }
}
