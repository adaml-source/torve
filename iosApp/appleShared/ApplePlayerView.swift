import SwiftUI
import AVKit
import UIKit
import shared

struct ApplePlayerView: View {
    let url: String
    let title: String
    var fallback: String = ""
    var token: String? = nil
    var onNext: ((ApplePlaybackIdentity) -> Void)? = nil
    var onChannel: ((Int32) -> Void)? = nil
    var isLive = false
    var initialTracks: AppleInitialTrackSelection? = nil
    var subtitleIdentity: ApplePlaybackIdentity? = nil
    @Environment(\.dismiss) private var dismiss
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    #if os(iOS)
    var presentedRequestID: UUID? = nil
    @ObservedObject private var engine = iOSPlaybackSession.shared.engine
    @State private var retainedID: UUID?
    #else
    @ObservedObject private var engine = TVPlaybackSession.shared.engine
    @State private var retainedID: UUID?
    #endif
    @StateObject private var presentation = ApplePlaybackPresentation()
    @ObservedObject private var playbackPreferences = ApplePreferencesStore.shared
    private var raiseSubtitles: Bool {
        playbackPreferences.state.keepSubtitlesAboveControls && controls &&
            engine.subtitleTracks.contains(where: \.selected)
    }
    @State private var loaded = false
    @State private var locked = false
    @State private var controls = true
    @State private var timing: Bool? = nil
    @State private var panel: ApplePlayerPanel?
    @State private var synopsisRevealed = false
    @State private var fullSynopsis: ApplePlaybackSynopsis?
    @State private var synopsisLoading = false
    @State private var hideSynopsis = true
    @State private var panelHistory: [ApplePlayerPanel] = []
    @State private var hasPlayed = false
    private var showPauseStory: Bool {
        controls && hasPlayed && !engine.playing && !engine.buffering && !engine.seeking &&
        !engine.ended && engine.failure == nil && !seeking && panel == nil && timing == nil &&
        !locked && !engine.isLiveEdge && !isLive
    }
    @State private var seeking = false
    @State private var scrubPosition: Double = 0
    @State private var lastSaved: Double = 0
    @State private var saving = false
    @State private var finished = false
    @State private var next: ApplePlaybackIdentity?
    @State private var countdown = 10
    @State private var cancelledNext = false
    @State private var nextReady = false
    @State private var preparingNext = false
    @State private var hideTask: Task<Void, Never>?
    @FocusState private var playerFocus: String?
    private let sessions = AppleViewModels.shared.playback()
    private var transportSize: CGFloat {
        #if os(tvOS)
        56
        #else
        46
        #endif
    }
    // Title and library access are decided before source selection. The player
    // consumes the provider URL; the app's Family gate owns profile boundaries.
    var body: some View {
        ZStack {
            Color.black.ignoresSafeArea()
            GeometryReader { geometry in
                Group {
                    if engine.mode == .native {
                        AppleNativeVideo(engine: engine, picture: engine.settings.picture,
                            matchFrameRate: playbackPreferences.frameRateMatchingEnabled(owner: AppleViewModels.shared.nativeFeatures().owner()))
                    }
                    else {
                        AppleCompatibilityVideo(engine: engine)
                    }
                }.frame(width: geometry.size.width, height: geometry.size.height).clipped()
                    .onAppear {
                        engine.viewport(geometry.size)
                        engine.subtitleControls(raiseSubtitles)
                    }
                    .onChange(of: raiseSubtitles) { _, visible in engine.subtitleControls(visible) }
                    .onChange(of: geometry.size) { _, size in engine.viewport(size) }
            }.ignoresSafeArea().allowsHitTesting(false).accessibilityHidden(true)
            // Only this surface handles picture taps. Controls are separate siblings above it.
            Color.clear.contentShape(Rectangle()).ignoresSafeArea()
                .onTapGesture { pictureTapped() }
                .accessibilityLabel(controls ? "Hide playback controls" : "Show playback controls")
                .accessibilityAddTraits(.isButton)
                .accessibilityAction { pictureTapped() }
                .accessibilityIdentifier("player.surface")
                #if os(tvOS)
                .focusable(!controls && panel == nil && timing == nil)
                .focused($playerFocus, equals: "surface")
                #endif
            if engine.buffering {
                ProgressView(engine.seeking ? "Seeking…" : "Buffering…").tint(.white).padding(16)
                    .background(.black.opacity(0.4), in: Capsule())
                    .offset(y: -80).allowsHitTesting(false)
            }
            Group {
                if showPauseStory {
                    ApplePauseStory(title: title, token: token, identity: engine.subtitleIdentity, duration: engine.duration,
                                    position: engine.position, speed: engine.settings.speed)
                        .id(token ?? title).transition(.opacity).allowsHitTesting(false)
                }
            }.animation(reduceMotion ? nil : .easeInOut(duration: 0.26), value: showPauseStory)
            if controls && timing == nil && panel == nil && !engine.ended && !locked {
                playerControls.transition(.opacity)
            }
            if locked && controls {
                VStack { HStack { Spacer(); Button { locked = false; revealControls() } label: {
                    Label("Unlock", systemImage: "lock.open").font(AppleTypography.callout.weight(.semibold))
                        .padding(.horizontal, 16).frame(minHeight: 44).contentShape(Capsule())
                        .modifier(AppleGlassSurface(radius: 22))
                }.buttonStyle(ApplePlayerButtonStyle()).accessibilityIdentifier("player.unlock") }; Spacer() }.padding(20)
            }
            if let audio = timing {
                VStack { Spacer(); delayStrip(audio: audio).padding(.horizontal, 24).padding(.bottom, 32) }
            }
            if let error = engine.failure {
                ViewThatFits(in: .vertical) {
                    failureActions(error).fixedSize(horizontal: false, vertical: true)
                    ScrollView { failureActions(error).frame(maxWidth: .infinity) }
                }.padding(24)
            }
            if engine.ended {
                VStack(spacing: 24) {
                    AppleUIText(next == nil ? "Playback finished" : "Up Next").font(AppleTypography.title2.bold())
                    if let next {
                        Text("\(next.title) · S\(next.season?.int32Value ?? 0) E\(next.episode?.int32Value ?? 0)")
                        Button(shouldAutoplayNext ? "Play next episode (\(countdown)s)" : "Play next episode") { advance(next) }.buttonStyle(AppleAccessButtonStyle(tone: .primary)).tvPlayerFocus($playerFocus, "ended.next")
                        if shouldAutoplayNext { Button("Cancel autoplay") { cancelAutoplay() } }
                    }
                    Button("Back to details") { stopPlayback() }.tvPlayerFocus($playerFocus, "ended.back")
                }.padding(32).background(.ultraThinMaterial, in: RoundedRectangle(cornerRadius: 24)).padding(24)
            }
            if let panel { panelOverlay(panel) }
            #if DEBUG
            if !ProcessInfo.processInfo.arguments.contains("--torve-local-playback-profile"),
               ProcessInfo.processInfo.arguments.contains("--torve-playback-review") || ProcessInfo.processInfo.arguments.contains("--torve-player-diagnostics") {
                Text("Playback diagnostics").font(.system(size: 1)).opacity(0.01).allowsHitTesting(false)
                    .accessibilityValue(engine.reviewState + ";touchLocked=\(locked);subtitleContext=\(engine.subtitleIdentity != nil);audioLanguage=\(engine.audioTracks.first(where: \.selected)?.language ?? "");subtitleLanguage=\(engine.subtitleTracks.first(where: \.selected)?.language ?? "")").accessibilityIdentifier("player.review.state")
            }
            #endif
            if !engine.ended && timing == nil && panel == nil && !locked {
                VStack { Spacer(); HStack { Spacer()
                    VStack(alignment: .trailing, spacing: 12) {
                        if engine.segmentDecision?.state.showSkipAction == true {
                            Button(engine.segmentDecision?.state.activeActionSegment?.type == .recap ? "Skip recap" : "Skip intro") { engine.skipSegment(); revealControls() }
                                .accessibilityIdentifier("player.segment.skip")
                                .tvPlayerFocus($playerFocus, "segment.skip")
                        }
                        if engine.segmentDecision?.showNext == true, let next {
                            Button(shouldAutoplayNext ? "Next episode · \(countdown)s" : "Next episode") { advance(next) }
                                .accessibilityIdentifier("player.next")
                                .tvPlayerFocus($playerFocus, "segment.next")
                            if engine.segmentDecision?.state.extraSceneRemains == true { Text("An extra scene remains").font(AppleTypography.caption) }
                            if shouldAutoplayNext { Button("Keep watching") { cancelAutoplay() }.accessibilityIdentifier("player.next.cancel").tvPlayerFocus($playerFocus, "segment.cancel") }
                        }
                    }.buttonStyle(AppleAccessButtonStyle(tone: .secondary))
                }.padding(.trailing, 24).padding(.bottom, controls ? 190 : 32) }
            }
        }
        .buttonStyle(ApplePlayerButtonStyle())
        .preferredColorScheme(.dark)
        .foregroundStyle(.white)
        .tint(AppleAccessTheme.accent)
        #if os(tvOS)
        .onPlayPauseCommand { engine.toggle(); revealControls() }
        .onChange(of: playerFocus) { _, target in
            if target?.hasPrefix("segment.") == true { hideTask?.cancel() }
            else { scheduleHide() }
        }
        .onMoveCommand { direction in
            if panel == .synopsis {
                // Done and Reveal are in separate columns. Give the remote a
                // deterministic vertical route between them across the drawer.
                if playerFocus == "panel.done" && direction == .down && hideSynopsis && !synopsisRevealed &&
                    (fullSynopsis ?? token.flatMap({ sessions.synopsis(token: $0) }))?.overview.isEmpty == false {
                    playerFocus = "synopsis.reveal"
                } else if playerFocus == "panel.done" && direction == .down {
                    playerFocus = "synopsis.body"
                } else if playerFocus == "synopsis.reveal" && direction == .up {
                    playerFocus = "panel.done"
                }
                return
            }
            guard panel == nil && timing == nil else { return }
            let wasHidden = !controls
            revealControls()
            guard !wasHidden else { return }
            switch (playerFocus, direction) {
            case ("playPause", .up): playerFocus = "close"
            case ("playPause", .down), ("rewind", .down), ("forward", .down):
                playerFocus = segmentFocusTarget ?? "player.audio"
            case ("close", .down): playerFocus = "playPause"
            case ("segment.skip", .up), ("segment.next", .up), ("segment.cancel", .up): playerFocus = "playPause"
            case ("segment.skip", .down), ("segment.next", .down), ("segment.cancel", .down): playerFocus = "player.audio"
            case ("player.synopsis", .up), ("player.audio", .up), ("player.subtitles", .up), ("player.video", .up), ("player.settings", .up), ("picture", .up), ("player.stop", .up), ("player.lock", .up):
                playerFocus = segmentFocusTarget ?? "playPause"
            default: break
            }
        }
        .onExitCommand {
            if panel != nil { panel = nil }
            else if timing != nil { timing = nil; revealControls() }
            else if controls { close() }
            else { revealControls() }
        }
        #endif
        .onAppear {
            guard !loaded else { return }
            loaded = true; presentation.start()
            #if os(tvOS)
            playerFocus = "playPause"
            #endif
            guard let url = URL(string: url), ["https", "http", "file"].contains(url.scheme?.lowercased() ?? "") else {
                engine.failure = "This source has an invalid playback address. Choose another source."
                return
            }
            let start = token.map { Double(sessions.startPositionMs(token: $0)) / 1000 } ?? 0
            #if os(iOS)
            if let presentedRequestID {
                // The retained session already started the decoder. A delayed
                // onAppear must never reopen the previously selected channel.
                guard iOSPlaybackSession.shared.request?.id == presentedRequestID else { return }
                retainedID = presentedRequestID
            } else {
                retainedID = iOSPlaybackSession.shared.begin(url: url.absoluteString, title: title, fallback: fallback, token: token, start: start, onNext: onNext, onChannel: onChannel, isLive: isLive, initialTracks: initialTracks, subtitleIdentity: subtitleIdentity)
            }
            if engine.ended { complete() }
            #else
            retainedID = TVPlaybackSession.shared.begin(url: url.absoluteString, title: title, fallback: fallback, token: token,
                start: start, onNext: onNext, onChannel: onChannel, isLive: isLive, initialTracks: initialTracks, subtitleIdentity: subtitleIdentity)
            if engine.ended { complete() }
            #endif
            scheduleHide()
        }
        #if DEBUG && os(tvOS)
        .task {
            guard ProcessInfo.processInfo.arguments.contains("--torve-german-proof") else { return }
            for _ in 0..<240 {
                let selected = engine.audioTracks.first(where: { $0.selected })
                let german = selected.map { PlaybackTrackSelection.shared.languageMatches(language: $0.language, preference: "de") } ?? false
                let passed = german && engine.playing && engine.position >= 5 && !engine.buffering && engine.failure == nil
                TVExpandedReceipt.write("german-playback.json", ["passed": passed,
                    "playing": engine.playing, "position": engine.position, "buffering": engine.buffering,
                    "failed": engine.failure != nil, "engine": engine.reviewState,
                    "selectedLanguage": selected?.language ?? "", "selectedTitle": selected?.title ?? "",
                    "tracks": engine.audioTracks.map { ["language": $0.language ?? "", "title": $0.title, "selected": $0.selected] as [String: Any] }])
                if passed {
                    try? await Task.sleep(for: .seconds(3))
                    if ProcessInfo.processInfo.arguments.contains("--german-proof-audio-panel") { panel = .audio }
                    return
                }
                do { try await Task.sleep(for: .milliseconds(250)) } catch { return }
            }
        }
        .task {
            guard ProcessInfo.processInfo.arguments.contains("--torve-tv-status-review") else { return }
            for _ in 0..<200 {
                let passed = engine.playing && engine.position >= 3 && !engine.buffering && engine.failure == nil
                let report: [String: Any] = ["passed": passed, "playing": engine.playing, "position": engine.position,
                    "buffering": engine.buffering, "failed": engine.failure != nil, "engine": engine.reviewState]
                if let data = try? JSONSerialization.data(withJSONObject: report, options: [.sortedKeys]) {
                    try? data.write(to: FileManager.default.urls(for: .documentDirectory, in: .userDomainMask)[0].appendingPathComponent("tvos-playback.json"), options: .atomic)
                }
                if passed { return }
                do { try await Task.sleep(for: .milliseconds(200)) } catch { return }
            }
        }
        #endif
        .onChange(of: engine.ended) { _, ended in if ended {
            hideTask?.cancel(); controls = false; complete()
            #if os(tvOS)
            playerFocus = next == nil ? "ended.back" : "ended.next"
            #endif
        } }
        .onChange(of: engine.segmentDecision?.showNext == true) { _, visible in if visible { prepareNext() } }
        .onChange(of: token) { _, _ in hasPlayed = false }
        .onChange(of: engine.playing, initial: true) { _, playing in
            if playing { hasPlayed = true }
            AppleUsageReporter.playbackActive = playing
            if !playing && !engine.ended && timing == nil { revealControls() }
            else { scheduleHide() }
        }
        .onChange(of: engine.buffering) { _, _ in scheduleHide() }
        .onChange(of: panel) { _, _ in scheduleHide() }
        .onDisappear {
            hideTask?.cancel(); presentation.stop()
            #if !os(iOS)
            TVPlaybackSession.shared.minimize(id: retainedID)
            #endif
        }
        .task(id: shouldAutoplayNext) {
            guard shouldAutoplayNext else { return }
            while !Task.isCancelled && countdown > 0 {
                do { try await Task.sleep(for: .seconds(1)) } catch { return }
                if engine.playing || engine.ended { countdown -= 1 }
            }
            if let next, shouldAutoplayNext, !Task.isCancelled { advance(next) }
        }
    }
    private func failureActions(_ error: String) -> some View {
        VStack(spacing: 20) {
            Image(systemName: "exclamationmark.circle").font(AppleTypography.largeTitle)
            AppleUIText(error).multilineTextAlignment(.center)
            VStack(spacing: 16) {
                if engine.canSeek { Button("Return to player") { engine.failure = nil; revealControls() } }
                #if os(iOS)
                if engine.plexQuality != nil {
                    Button("Playback quality") { open(.quality) }.accessibilityIdentifier("player.failure.quality")
                }
                #endif
                Button("Try again") { engine.retry() }
                if engine.canRecoverSource { Button("Try another source at this position") { engine.tryAnotherSource() } }
                if engine.sourceCapabilities.allowsVLC {
                    Button { engine.switchPlayer() } label: {
                        AppleUIText(engine.sourceCapabilities == .localVLC && !engine.softwareDecoding ? "Try software decoding" : "Switch player")
                    }.accessibilityIdentifier("player.switch")
                }
                #if os(iOS)
                if let url = engine.localVideoURL {
                    OpenOfflineVideo(url: url) { if engine.playing { engine.toggle() } }
                }
                #endif
                Button(engine.isLiveEdge ? "Choose another channel" : "Choose another source") { stopPlayback() }
            }
        }.padding(24).background(.ultraThinMaterial, in: RoundedRectangle(cornerRadius: 24))
    }

    private func transportStep(forward: Bool) -> some View {
        let channel = engine.isLiveEdge && engine.liveChannel != nil && onChannel != nil
        let icon = channel ? (forward ? "forward.end.fill" : "backward.end.fill") : (forward ? "goforward.15" : "gobackward.15")
        let label = channel ? (forward ? "Next channel" : "Previous channel") : (forward ? "Forward 15 seconds" : "Rewind 15 seconds")
        let identifier = channel ? (forward ? "player.channel.next" : "player.channel.previous") : (forward ? "player.forward" : "player.rewind")
        return Button {
            if channel { onChannel?(forward ? 1 : -1) }
            else { engine.seek(engine.position + (forward ? 15 : -15)) }
            revealControls()
        } label: {
            Image(systemName: icon).font(.system(size: channel ? 24 : 28, weight: .medium))
                .frame(width: transportSize, height: transportSize).contentShape(Rectangle())
        }
        .disabled(!channel && !engine.canSeek)
        .accessibilityLabel(Text(LocalizedStringKey(label)))
        .accessibilityIdentifier(identifier)
        .tvPlayerFocus($playerFocus, forward ? "forward" : "rewind")
    }

    private func transportControls(spacing: CGFloat) -> some View {
        HStack(spacing: spacing) {
            transportStep(forward: false)
            Button { engine.toggle(); revealControls() } label: {
                Image(systemName: engine.playing ? "pause.fill" : "play.fill")
                    #if os(tvOS)
                    .font(.system(size: 27, weight: .medium)).frame(width: 56, height: 56)
                    #else
                    .font(.system(size: showPauseStory ? 21 : 27, weight: .semibold))
                    .frame(width: 64, height: showPauseStory ? 44 : 64)
                    .contentShape(Rectangle())
                    .foregroundStyle(.white)
                    .shadow(color: .black.opacity(0.8), radius: 2, y: 1)
                    #endif
            }
                #if os(tvOS)
                .buttonStyle(ApplePlayerButtonStyle())
                #else
                .buttonStyle(.plain)
                #endif
                .accessibilityLabel(engine.playing ? "Pause" : "Play").accessibilityIdentifier("player.playPause")
                .tvPlayerFocus($playerFocus, "playPause")
            transportStep(forward: true)
        }
    }

    @ViewBuilder private var playbackTimeline: some View {
        #if os(iOS)
        if engine.canSeek {
            Slider(value: Binding(get: { min(seeking ? scrubPosition : engine.position, max(1, engine.duration)) }, set: {
                scrubPosition = $0
                if !seeking { engine.seek($0); revealControls() }
            }), in: 0...max(1, engine.duration), onEditingChanged: { editing in
                if editing { scrubPosition = engine.position; seeking = true; hideTask?.cancel() }
                else { engine.seek(scrubPosition); seeking = false; revealControls() }
            }).accessibilityLabel("Playback position").accessibilityIdentifier("player.seek")
        }
        #else
        if engine.duration > 0 {
            ProgressView(value: min(engine.position, engine.duration), total: engine.duration)
                .progressViewStyle(.linear).frame(height: 4).clipShape(Capsule())
        }
        #endif
        if engine.duration > 0 && !engine.segmentMarkers.isEmpty {
            GeometryReader { bounds in
                ForEach(engine.segmentMarkers, id: \.id) { marker in
                    let start = min(1, max(0, Double(marker.startMs) / 1000 / engine.duration))
                    let end = min(1, max(start, Double(marker.endMs) / 1000 / engine.duration))
                    Capsule().fill(marker.type == .postCredit ? Color.green : AppleAccessTheme.accent.opacity(0.75))
                        .frame(width: max(2, bounds.size.width * (end - start)), height: 3)
                        .offset(x: bounds.size.width * start)
                }
            }.frame(height: 3).allowsHitTesting(false).accessibilityHidden(true)
        }
        HStack {
            Text(time(seeking ? scrubPosition : engine.position)).accessibilityIdentifier("player.elapsed")
            Spacer()
            AppleUIText(engine.duration > 0 ? "−" + time(max(0, engine.duration - engine.position)) :
                (engine.isLiveEdge ? "LIVE" : "Replay"))
        }.font(AppleTypography.caption.monospacedDigit()).foregroundStyle(.white.opacity(0.65))
    }

    private var playerControls: some View {
        GeometryReader { geometry in
            let landscape = geometry.size.width > geometry.size.height
            VStack(spacing: 0) {
                HStack(spacing: 10) {
                    Button { close() } label: { Image(systemName: "chevron.left").font(AppleTypography.headline) }
                        .accessibilityLabel(backLabel).accessibilityIdentifier("player.close")
                        .tvPlayerFocus($playerFocus, "close")
                    VStack(alignment: .leading, spacing: 3) {
                        if !showPauseStory || geometry.size.width > 600 {
                            Text(engine.liveChannel?.name ?? title).font(AppleTypography.subheadline.weight(.semibold)).lineLimit(1)
                        } else { Spacer().frame(height: 1) }
                        if !showPauseStory {
                            AppleUIText(engine.isLiveEdge ? "Live" : "Now playing")
                                .font(AppleTypography.caption2).foregroundStyle(.white.opacity(0.6))
                        }
                    }.frame(maxWidth: .infinity, alignment: .leading)
                    #if os(iOS)
                    Button { open(.picture) } label: { Text(engine.settings.picture.shortTitle).font(AppleTypography.caption.weight(.semibold)) }
                        .accessibilityLabel("Picture format").accessibilityValue(engine.settings.picture.title)
                        .accessibilityIdentifier("player.picture")
                        .tvPlayerFocus($playerFocus, "picture")
                    if engine.liveChannel != nil {
                        Button { open(.channels) } label: { Image(systemName: "list.bullet.rectangle") }
                            .accessibilityLabel("Channel guide").accessibilityIdentifier("player.guide")
                    }
                    Button { presentation.rotate(); revealControls() } label: { Image(systemName: "rotate.right") }
                        .accessibilityLabel(landscape ? "Rotate to portrait" : "Rotate to landscape")
                        .accessibilityIdentifier("player.orientation")
                    #endif
                }
                Spacer(minLength: 8)
                transportControls(spacing: showPauseStory ? 18 : (landscape ? 44 : 32))
                if !showPauseStory { Spacer(minLength: 8) }
                VStack(spacing: 4) {
                    playbackTimeline
                    if !engine.isLiveEdge && !engine.canSeek && !engine.buffering && engine.position > 1 {
                        Text("Seeking is unavailable for this source. Try another playback source.")
                            .font(AppleTypography.caption).foregroundStyle(.white.opacity(0.75))
                            .accessibilityIdentifier("player.seekingUnavailable")
                    }
                    HStack(spacing: landscape ? 18 : 4) {
                        chromeAction("Audio", icon: "speaker.wave.2", id: "player.audio") { open(.audio) }
                        chromeAction("Subtitles", icon: "captions.bubble", id: "player.subtitles") { open(.subtitles) }
                        chromeAction("Video", icon: "slider.horizontal.3", id: "player.video") { open(.video) }
                        #if os(tvOS)
                        chromeAction("Format", icon: "aspectratio", id: "picture") { open(.picture) }
                        #endif
                        if !isLive { chromeAction("Synopsis", icon: "text.alignleft", id: "player.synopsis") { open(.synopsis) } }
                        chromeAction("More", icon: "ellipsis", id: "player.settings") { open(.settings) }
                        #if os(tvOS)
                        chromeAction("Stop", icon: "stop.fill", id: "player.stop") { stopPlayback() }
                        chromeAction("Lock", icon: "lock.open", id: "player.lock") { locked = true; revealControls() }
                        #else
                        Spacer(minLength: 0)
                        #endif
                        #if os(iOS)
                        if engine.mode == .native && engine.externalVideoAvailable { ApplePlayerAirPlay().frame(width: 44, height: 44).accessibilityLabel("AirPlay") }
                        #endif
                        #if os(iOS)
                        Button { locked = true; revealControls() } label: {
                            Image(systemName: "lock.open").font(.system(size: 19, weight: .medium))
                                .frame(width: 44, height: 44).contentShape(Rectangle())
                        }
                            .buttonStyle(ApplePlayerButtonStyle()).accessibilityLabel("Lock playback controls").accessibilityIdentifier("player.lock")
                        #endif
                    }.padding(.top, landscape ? 2 : 8)
                }
            }.padding(.horizontal, landscape ? 24 : 16).padding(.vertical, landscape ? 8 : 16)
                .background {
                    LinearGradient(stops: [.init(color: .black.opacity(0.65), location: 0), .init(color: .clear, location: 0.28), .init(color: .clear, location: 0.6), .init(color: .black.opacity(0.75), location: 1)], startPoint: .top, endPoint: .bottom)
                        .ignoresSafeArea().allowsHitTesting(false)
                }
        }
    }
    private func chromeAction(_ title: String, icon: String, id: String, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            VStack(spacing: 5) {
                #if os(tvOS)
                Image(systemName: icon).font(.system(size: 25, weight: .medium))
                AppleUIText(title).font(TVLayout.compactFont).foregroundStyle(.white.opacity(0.9))
                #else
                Image(systemName: icon).font(.system(size: 19, weight: .medium))
                AppleUIText(title).font(.system(size: 10, weight: .medium)).foregroundStyle(.white.opacity(0.72))
                #endif
            }
            #if os(tvOS)
            .frame(width: 112, height: 76)
            #else
            .frame(minWidth: 44, minHeight: 48)
            #endif
            .contentShape(Rectangle())
        }.buttonStyle(ApplePlayerButtonStyle()).accessibilityLabel(title == "More" ? "Playback settings" : title).accessibilityIdentifier(id == "picture" ? "player.picture" : id)
            .tvPlayerFocus($playerFocus, id)
    }
    @ViewBuilder private func panelOverlay(_ selected: ApplePlayerPanel) -> some View {
        #if os(iOS)
        if selected == .equalizer {
            GeometryReader { geometry in
                let compact = geometry.size.height < 500
                VStack(spacing: compact ? 2 : 10) {
                    ApplePlayerEqualizer(engine: engine, back: popPanel, close: dismissPanel)
                    if compact {
                        HStack(spacing: 16) {
                            transportControls(spacing: 4)
                            VStack(spacing: 0) { playbackTimeline }
                        }.padding(.horizontal, 12)
                    } else {
                        VStack(spacing: 0) { playbackTimeline }.padding(.horizontal, 12)
                        transportControls(spacing: 32)
                    }
                }
                .padding(.horizontal, compact ? 24 : 10)
                .padding(.vertical, compact ? 4 : 12)
                .background(Color.black.ignoresSafeArea())
                .buttonStyle(.plain)
                .accessibilityAddTraits(.isModal)
                .accessibilityAction(.escape, dismissPanel)
            }
        } else {
            panelDrawer(selected)
        }
        #else
        panelDrawer(selected)
        #endif
    }
    private func panelDrawer(_ selected: ApplePlayerPanel) -> some View {
        GeometryReader { geometry in
            let landscape = geometry.size.width > geometry.size.height
            #if os(tvOS)
            let drawerWidth = min(560, geometry.size.width * 0.4)
            let drawerHeight = geometry.size.height - 48
            let drawerMargin: CGFloat = 24
            let headingFont = Font.system(size: 28, weight: .semibold)
            #else
            let drawerWidth = landscape ? min(380, geometry.size.width * 0.48) : geometry.size.width - 24
            let drawerHeight = landscape ? geometry.size.height - 16 : min(geometry.size.height * 0.76, 660)
            let drawerMargin: CGFloat = landscape ? 8 : 12
            let headingFont = Font.headline
            #endif
            ZStack(alignment: landscape ? .trailing : .bottom) {
                Color.black.opacity(0.12).ignoresSafeArea().contentShape(Rectangle()).onTapGesture { dismissPanel() }
                VStack(spacing: 0) {
                    HStack(spacing: 12) {
                        if !panelHistory.isEmpty {
                            Button(action: popPanel) { Image(systemName: "chevron.left").frame(width: 32, height: 44) }
                                .accessibilityLabel("Back to previous playback settings").accessibilityIdentifier("player.panel.back")
                        }
                        Text(selected.title).font(headingFont).frame(maxWidth: .infinity, alignment: .leading)
                        Button("Done") { dismissPanel() }.font(AppleTypography.callout.weight(.semibold))
                            .frame(minWidth: 44, minHeight: 44).accessibilityIdentifier("player.panel.done")
                            .tvPlayerFocus($playerFocus, "panel.done")
                    }.padding(.horizontal, 24).padding(.vertical, 16)
                    Divider().overlay(.white.opacity(0.08)).padding(.horizontal, 20)
                    ScrollView {
                        #if os(iOS)
                        if selected == .channels {
                            ApplePlayerLivePanel(engine: engine, close: dismissPanel).padding(20)
                        } else {
                            playbackPanelContent(selected)
                        }
                        #else
                        playbackPanelContent(selected)
                        #endif
                        #if os(iOS)
                        if selected == .settings {
                            Toggle("Lock orientation", isOn: Binding(get: { presentation.orientationLocked }, set: { _ in presentation.toggleOrientationLock() }))
                                .accessibilityIdentifier("player.orientationLock").padding(.horizontal, 20).padding(.bottom, 16)
                        }
                        #endif
                        if selected == .settings, isLive, let onChannel {
                            HStack { Button("Previous channel") { dismissPanel(); onChannel(-1) }; Button("Next channel") { dismissPanel(); onChannel(1) } }.padding(20)
                        }
                    }.id(selected).accessibilityIdentifier("player.panel.scroll")
                }.frame(width: drawerWidth, height: drawerHeight)
                    .background(.ultraThinMaterial, in: RoundedRectangle(cornerRadius: 26))
                    .overlay(RoundedRectangle(cornerRadius: 26).strokeBorder(.white.opacity(0.13), lineWidth: 0.7))
                    .padding(drawerMargin).buttonStyle(ApplePlayerMenuButtonStyle(compact: true, expanded: false))
            }.transition(.opacity)
        }
    }
    private func pushPanel(_ selected: ApplePlayerPanel) {
        if panelHistory.last == selected { panelHistory.removeLast() }
        else if let panel, panel != selected { panelHistory.append(panel) }
        panel = selected
    }
    private func popPanel() {
        if let previous = panelHistory.popLast() { panel = previous }
        else { dismissPanel() }
    }
    private func dismissPanel() { panel = nil; panelHistory = []; revealControls() }
    private func showTiming(_ audio: Bool) {
        hideTask?.cancel(); timing = audio; controls = false; panel = nil; panelHistory = []
        #if os(tvOS)
        playerFocus = "delay.plus"
        #endif
    }
    private func delayStrip(audio: Bool) -> some View {
        #if os(tvOS)
        let spacing: CGFloat = 24
        let valueWidth: CGFloat = 120
        let valueFont = Font.system(size: 24, weight: .medium)
        #else
        let spacing: CGFloat = 8
        let valueWidth: CGFloat = 64
        let valueFont = Font.callout
        #endif
        return HStack(spacing: spacing) {
            Button { engine.delay(audio: audio, delta: -50) } label: { Image(systemName: "minus").frame(minWidth: 44, minHeight: 44) }
                .accessibilityLabel("Earlier by 50 milliseconds").accessibilityIdentifier("player.delay.minus")
                .tvPlayerFocus($playerFocus, "delay.minus")
            Text("\(audio ? engine.audioDelay : engine.subtitleDelay) ms").font(valueFont).monospacedDigit()
                .frame(minWidth: valueWidth).accessibilityLabel(audio ? "Audio delay" : "Subtitle delay")
                .accessibilityValue("\(audio ? engine.audioDelay : engine.subtitleDelay) milliseconds")
                .accessibilityIdentifier("player.delay.value")
            Button { engine.delay(audio: audio, delta: 50) } label: { Image(systemName: "plus").frame(minWidth: 44, minHeight: 44) }
                .accessibilityLabel("Later by 50 milliseconds").accessibilityIdentifier("player.delay.plus")
                .tvPlayerFocus($playerFocus, "delay.plus")
            Button { engine.delay(audio: audio, delta: -(audio ? engine.audioDelay : engine.subtitleDelay)) } label: { Text("Reset").frame(minHeight: 40) }
                .tvPlayerFocus($playerFocus, "delay.reset")
            Button { timing = nil; revealControls() } label: { Text("Done").frame(minHeight: 40) }.accessibilityIdentifier("player.delay.done")
                .tvPlayerFocus($playerFocus, "delay.done")
        }.buttonStyle(ApplePlayerMenuButtonStyle(compact: true, expanded: false)).font(AppleTypography.callout.weight(.medium))
            .padding(.horizontal, spacing).padding(.vertical, spacing / 2)
            .modifier(AppleGlassSurface(radius: 26, interactive: false))
    }
    private func complete() {
        guard let token else { return }
        Task {
            try? await sessions.save(token: token, positionMs: Int64(max(0, engine.position) * 1000), durationMs: Int64(engine.duration * 1000), finish: false)
            prepareNext()
        }
    }
    @ViewBuilder private func playbackPanelContent(_ selected: ApplePlayerPanel) -> some View {
        if selected == .synopsis {
            let story = fullSynopsis ?? token.flatMap { sessions.synopsis(token: $0) }
            VStack(alignment: .leading, spacing: 20) {
                Text(story?.title ?? title).font(AppleTypography.headline)
                if hideSynopsis && !synopsisRevealed && story?.overview.isEmpty == false {
                    Text("Synopsis hidden by your spoiler setting.").foregroundStyle(.secondary)
                    Button("Show synopsis") {
                        synopsisRevealed = true
                        #if os(tvOS)
                        playerFocus = "synopsis.body"
                        #endif
                    }.accessibilityIdentifier("player.synopsis.reveal")
                        .tvPlayerFocus($playerFocus, "synopsis.reveal")
                } else {
                    #if os(tvOS)
                    AppleTVReadableText(text: story?.overview.isEmpty == false ? story!.overview : "Synopsis is unavailable for this source.",
                        identifier: "player.synopsis.text", prefix: "synopsis.body", upTarget: "panel.done", focus: $playerFocus)
                    #else
                    AppleUIText(story?.overview.isEmpty == false ? story!.overview : "Synopsis is unavailable for this source.")
                        .fixedSize(horizontal: false, vertical: true)
                        .accessibilityIdentifier("player.synopsis.text")
                    #endif
                    if let source = story?.source { Text(source).font(AppleTypography.caption).foregroundStyle(.secondary).accessibilityIdentifier("player.synopsis.source") }
                }
                if synopsisLoading { ProgressView("Finding a fuller synopsis…").font(AppleTypography.caption).accessibilityIdentifier("player.synopsis.loading") }
            }.padding(24).task(id: "\(token ?? "")|\(AppleViewModels.shared.nativeFeatures().owner())|\(ApplePreferencesStore.shared.state.appLanguage.code)") {
                synopsisRevealed = false; fullSynopsis = nil; synopsisLoading = true
                defer { synopsisLoading = false }
                hideSynopsis = (try? await AppleViewModels.shared.nativeFeatures().playbackSpoilersHidden())?.boolValue ?? true
                guard let token else { return }
                let result = try? await AppleViewModels.shared.nativeFeatures().playbackSynopsis(sessions: sessions, token: token)
                guard !Task.isCancelled, sessions.identity(token: token) != nil else { return }
                fullSynopsis = result
            }
        } else if selected == .subtitleSearch {
            AppleSubtitleSearch(engine: engine, token: token, onClose: { pushPanel(.subtitles) })
        } else {
            ApplePlayerPanelContent(engine: engine, panel: selected, canSearch: token != nil || engine.subtitleIdentity != nil,
                changePanel: pushPanel, timing: showTiming, close: dismissPanel, stop: stopAction)
                .id(selected).padding(20)
        }
    }
    private func prepareNext() {
        guard let token, !preparingNext, next == nil, ApplePreferencesStore.shared.state.nextEpisodeMode != .off else { return }
        preparingNext = true
        Task {
            next = try? await AppleViewModels.shared.nativeFeatures().nextEpisode(sessions: sessions, token: token)
            preparingNext = false; nextReady = next != nil
        }
    }
    private var shouldAutoplayNext: Bool {
        nextReady && !cancelledNext && ApplePreferencesStore.shared.state.autoPlayNextEpisodeEnabled &&
            ApplePreferencesStore.shared.state.nextEpisodeMode != .off && (engine.ended || engine.segmentDecision?.automaticNext == true)
    }
    private func cancelAutoplay() { cancelledNext = true; engine.cancelNextEpisode() }
    private var backLabel: String {
        #if os(iOS)
        "Minimize playback and return"
        #else
        "Return to browsing; keep playback"
        #endif
    }
    private var stopAction: (() -> Void)? { stopPlayback }
    private func advance(_ identity: ApplePlaybackIdentity) {
        cancelledNext = true
        #if os(iOS)
        let continuation = token.map { sessions.prepareContinuation(token: $0, next: identity) } ?? identity
        iOSPlaybackSession.shared.stop()
        if let onNext { onNext(continuation) } else { dismiss() }
        #else
        let continuation = token.map { sessions.prepareContinuation(token: $0, next: identity) } ?? identity
        if let onNext { TVPlaybackSession.shared.finish { onNext(continuation) } }
        else { TVPlaybackSession.shared.stop() }
        dismiss()
        #endif
    }
    private func close() {
        hideTask?.cancel()
        #if os(iOS)
        iOSPlaybackSession.shared.minimize(id: retainedID)
        #else
        TVPlaybackSession.shared.minimize(id: retainedID)
        #endif
        dismiss()
    }
    private func stopPlayback() {
        hideTask?.cancel()
        #if os(iOS)
        iOSPlaybackSession.shared.stop()
        #else
        TVPlaybackSession.shared.stop()
        #endif
        dismiss()
    }
    private func save(finish: Bool) {
        #if os(iOS)
        iOSPlaybackSession.shared.persist(finish: finish)
        return
        #else
        TVPlaybackSession.shared.persist(finish: finish)
        #endif
    }
    private func pictureTapped() {
        guard timing == nil, panel == nil, !engine.ended, engine.failure == nil else { return }
        if controls { hideTask?.cancel(); setControls(false) }
        else { revealControls() }
    }
    private func revealControls() { setControls(true); scheduleHide() }
    private func setControls(_ visible: Bool) {
        let changed = controls != visible
        withAnimation(reduceMotion ? nil : .easeOut(duration: 0.18)) { controls = visible }
        #if os(tvOS)
        if changed && panel == nil && timing == nil { playerFocus = visible ? "playPause" : "surface" }
        #endif
    }
    private var canHideControls: Bool {
        controls && engine.playing && !engine.buffering && !engine.ended && engine.failure == nil && timing == nil && panel == nil && !seeking && playerFocus?.hasPrefix("segment.") != true && !UIAccessibility.isVoiceOverRunning
    }
    private func open(_ selected: ApplePlayerPanel) {
        hideTask?.cancel(); panelHistory = []; panel = selected
        #if os(tvOS)
        playerFocus = "panel.done"
        #endif
    }
    private var segmentFocusTarget: String? {
        if engine.segmentDecision?.state.showSkipAction == true { return "segment.skip" }
        if engine.segmentDecision?.showNext == true && next != nil { return "segment.next" }
        return nil
    }
    private func scheduleHide() {
        hideTask?.cancel()
        guard canHideControls else { return }
        hideTask = Task {
            do { try await Task.sleep(for: .seconds(5)) } catch { return }
            if !Task.isCancelled && canHideControls { setControls(false) }
        }
    }
    private func time(_ seconds: Double) -> String { let value = max(0, Int(seconds.isFinite ? seconds : 0)); return value >= 3600 ? String(format: "%d:%02d:%02d", value / 3600, (value / 60) % 60, value % 60) : String(format: "%d:%02d", value / 60, value % 60) }
}

private extension View {
    @ViewBuilder func tvPlayerFocus(_ focus: FocusState<String?>.Binding, _ value: String) -> some View {
        #if os(tvOS)
        self.focused(focus, equals: value)
        #else
        self
        #endif
    }
}

/// Keep iOS playback chrome light while preserving comfortable tap targets.
private struct ApplePlayerButtonStyle: ButtonStyle {
    @Environment(\.isEnabled) private var enabled
    @Environment(\.isFocused) private var focused
    func makeBody(configuration: Configuration) -> some View {
        configuration.label.font(AppleTypography.callout.weight(.semibold)).foregroundStyle(.white)
            #if os(tvOS)
            .padding(.horizontal, 10).padding(.vertical, 4)
            .frame(minWidth: TVLayout.compactHeight, minHeight: TVLayout.compactHeight)
            #else
            .padding(.horizontal, 4).padding(.vertical, 4)
            .frame(minWidth: 44, minHeight: 44)
            #endif
            #if os(tvOS)
            .modifier(AppleGlassSurface(radius: 32, active: focused || configuration.isPressed))
            #else
            .contentShape(Rectangle())
            .shadow(color: .black.opacity(0.8), radius: 2, y: 1)
            .opacity(configuration.isPressed ? 0.6 : 1)
            #endif
            .opacity(enabled ? 1 : 0.4)
            .focusEffectDisabled()
    }
}

#if os(iOS)
private struct ApplePlayerAirPlay: UIViewRepresentable {
    func makeUIView(context: Context) -> AVRoutePickerView {
        let picker = AVRoutePickerView()
        picker.prioritizesVideoDevices = true
        picker.tintColor = .white
        picker.activeTintColor = UIColor(AppleAccessTheme.accent)
        return picker
    }
    func updateUIView(_ view: AVRoutePickerView, context: Context) { }
}
#endif

private struct AppleSubtitleSearch: View {
    @ObservedObject var engine: ApplePlaybackEngine
    let token: String?
    var onClose: (() -> Void)? = nil
    @State private var language = ""
    @State private var items: [AppleSubtitleResult] = []
    @State private var busy = false
    @State private var message: String?
    @Environment(\.dismiss) private var dismiss
    private var identity: ApplePlaybackIdentity? {
        token.flatMap { AppleViewModels.shared.playback().identity(token: $0) } ?? engine.subtitleIdentity
    }
    var body: some View {
        VStack(alignment: .leading, spacing: 24) {
            if onClose == nil {
                HStack { Text("Find subtitles").font(AppleTypography.title2.bold()); Spacer(); Button("Close") { dismiss() } }
            }
            TextField("Language code (en, de, fr…)", text: $language).appleTVTextEntry("Language code (en, de, fr…)", text: $language).font(.system(size: 22))
            Button("Search") { search() }.disabled(identity == nil || busy)
            if busy { ProgressView() }
            if let message { AppleUIText(message).font(.system(size: 20)).foregroundStyle(.secondary) }
            ScrollView { LazyVStack(alignment: .leading, spacing: 16) {
                ForEach(items, id: \.id) { subtitle in
                    Button {
                        Task {
                            busy = true; defer { busy = false }
                            let features = AppleViewModels.shared.nativeFeatures(), owner = features.owner(), selected = identity
                            let value: String?
                            if let direct = subtitle.url { value = direct }
                            else if let fileID = subtitle.fileId { value = try? await features.subtitleURL(fileId: fileID.int32Value) }
                            else { value = nil }
                            guard !Task.isCancelled, owner == features.owner(), selected == identity else { return }
                            if let value, let url = URL(string: value), (try? await engine.downloadSubtitle(url)) == true {
                                if let onClose { onClose() } else { dismiss() }
                            } else { message = "This subtitle could not be downloaded or opened. Try another result." }
                        }
                    } label: {
                        VStack(alignment: .leading, spacing: 8) {
                            Text(subtitle.title).font(.system(size: 22)).lineLimit(2)
                            Text([subtitle.language, subtitle.provider, subtitle.forced ? "Forced only" : nil].compactMap { $0 }.joined(separator: " · "))
                                .font(.system(size: 18)).foregroundStyle(.secondary)
                        }
                    }.disabled(busy)
                }
            } }
        }.padding(24).buttonStyle(ApplePlayerMenuButtonStyle()).task {
            let preferences = ApplePreferencesStore.shared.state
            language = preferences.preferredSubtitleLanguage.isEmpty ? preferences.appLanguage.code : preferences.preferredSubtitleLanguage
            search()
        }
    }
    private func search() {
        guard let identity, !busy else { return }
        busy = true; message = nil
        Task {
            defer { busy = false }
            let features = AppleViewModels.shared.nativeFeatures(), owner = features.owner()
            do {
                let page: AppleSubtitlePage
                if let token { page = try await features.subtitleResults(sessions: AppleViewModels.shared.playback(), token: token, language: language) }
                else { page = try await features.librarySubtitles(identity: identity, language: language, expectedOwner: owner) }
                guard !Task.isCancelled, owner == features.owner(), identity == self.identity else { return }
                items = page.results
                message = page.message ?? (items.isEmpty ? "No subtitles returned. Check your language or OpenSubtitles connection in Settings." : nil)
            }
            catch { message = "Could not search subtitles. Check the connection and try again." }
        }
    }
}
