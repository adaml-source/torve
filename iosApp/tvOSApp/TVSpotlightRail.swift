import SwiftUI
import AVKit
import shared

/// In preview rows only the focused title expands. Featured always uses landscape artwork.
struct TVSpotlightRail: View {
    let rows: [TVRow]
    let prefix: String
    var focus: FocusState<String?>.Binding
    var appeared: ((TVRow) -> Void)? = nil
    var presetID: String? = nil
    var featured = false
    var verticalMove: ((String, MoveCommandDirection) -> Void)? = nil
    var availability: ((TVRow) -> MediaItem?)? = nil
    var seeAllTitle = ""
    var seeAll: (() -> Void)? = nil
    let select: (TVRow) -> Void
    @ObservedObject private var metadata = TVFocusPreviewMetadata.shared
    @ObservedObject private var preferences = ApplePreferencesStore.shared
    @ObservedObject private var configuration = ExtensionCardRatingsConfiguration.shared
    @ObservedObject private var preview = TVFocusPreviewStore.shared
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @StateObject private var trailer = TVTrailerSession()
    @Environment(\.scenePhase) private var phase
    @Environment(\.accessibilityVoiceOverEnabled) private var voiceOver
    private var previewKey: String {
        guard phase == .active, let item = selected else { return "" }
        return metadata.key(item) + "|\(item.id)|\(preview.trailers)|\(preview.delay)|\(preview.sound)|\(voiceOver)"
    }
    private var selected: TVRow? {
        let id = TVFocusPreviewSelection.selectedID(ids: rows.map(\.id), prefix: prefix, focus: focus.wrappedValue)
        return rows.first { $0.id == id }
    }
    private var height: CGFloat { featured ? 360 : preview.size.height }
    var body: some View {
        VStack(alignment: .leading, spacing: 18) {
            ScrollViewReader { scroll in
                ScrollView(.horizontal) {
                    LazyHStack(alignment: .top, spacing: 20) {
                        ForEach(rows) { row in
                            let expanded = featured || selected?.id == row.id
                            let id = prefix + "_" + row.id
                            Button { select(row) } label: { artwork(row, expanded: expanded, focused: focus.wrappedValue == id) }
                                .buttonStyle(TVSpotlightButtonStyle()).focusEffectDisabled()
                                .focused(focus, equals: id).id(id)
                                .accessibilityLabel(row.title + (row.subtitle.isEmpty ? "" : ", " + row.subtitle))
                                .accessibilityIdentifier("spotlight." + id)
                                .contextMenu {
                                    Button("Watch trailer") { trailer.start(row, manual: true, sound: true, delay: 0) }
                                    Button("Details") { select(row) }
                                }
                                .onAppear { appeared?(row) }
                                .task(id: metadata.key(row) + configuration.revision) { await metadata.warm(row) }
                                .modifier(TVSpotlightVerticalMove(id: id, action: verticalMove))
                        }
                        if let seeAll {
                            TVSeeAllCard(title: seeAllTitle, width: height * 2 / 3, height: height,
                                focus: focus, focusID: prefix + ".seeAll", action: seeAll)
                                .modifier(TVSpotlightVerticalMove(id: prefix + ".seeAll", action: verticalMove))
                        }
                    }.padding(6)
                }.frame(height: height + 12).scrollIndicators(.hidden).scrollClipDisabled()
                    .onChange(of: focus.wrappedValue) { _, value in
                        guard let value, value == prefix + ".seeAll" || rows.contains(where: { value == prefix + "_" + $0.id }) else { return }
                        withAnimation(reduceMotion ? nil : .easeOut(duration: 0.18)) {
                            scroll.scrollTo(value, anchor: .leading)
                        }
                    }
                    .task(id: (focus.wrappedValue ?? "") + "|\(height)") {
                        guard let value = focus.wrappedValue,
                              value == prefix + ".seeAll" || rows.contains(where: { value == prefix + "_" + $0.id }) else { return }
                        // The expanded last poster changes the content bounds.
                        // Align again once that layout animation has completed.
                        do { try await Task.sleep(for: .milliseconds(reduceMotion ? 30 : 220)) } catch { return }
                        guard !Task.isCancelled, value == focus.wrappedValue else { return }
                        withAnimation(reduceMotion ? nil : .easeOut(duration: 0.16)) {
                            scroll.scrollTo(value, anchor: .leading)
                        }
                    }
            }
            if !featured, let item = selected {
                VStack(alignment: .leading, spacing: 9) {
                    HStack(spacing: 14) {
                        Text(metadata.item(item)?.title.nonEmpty ?? item.title).font(AppleTypography.title3).lineLimit(1)
                        if !item.subtitle.isEmpty { Text(item.subtitle).font(AppleTypography.caption).foregroundStyle(AppleAccessTheme.muted).lineLimit(1) }
                        AppleRatingRow(values: resolvedRatings(item), compact: true)
                        Spacer(minLength: 0)
                    }
                    if let seed = availability?(item) {
                        TVSeeAllAvailability(item: seed)
                    } else {
                        TVRowLibraryAvailability(row: item)
                    }
                    if let overview = metadata.item(item)?.overview?.nonEmpty ?? item.overview?.nonEmpty {
                        AppleScrollingSynopsis(text: overview).frame(maxWidth: 1100, alignment: .leading)
                            .accessibilityIdentifier("spotlight.synopsis")
                    }
                }.frame(maxWidth: .infinity, alignment: .topLeading)
                    .accessibilityElement(children: .contain).accessibilityIdentifier("spotlight.summary." + prefix)
            }
        }.animation(reduceMotion ? nil : .easeOut(duration: 0.18), value: selected?.id)
            .task(id: previewKey) {
                guard !trailer.expanded, !trailer.handoff else { return }
                trailer.stop()
                guard phase == .active, let row = selected, ["movie", "tv"].contains(row.mediaType) else { return }
                if preview.trailers && !voiceOver {
                    trailer.start(row, manual: false, sound: preview.sound, delay: preview.delay)
                }
                do { try await Task.sleep(for: .milliseconds(210)) } catch { return }
                await metadata.warm(row, force: true)
            }
            .onChange(of: phase) { _, value in if value != .active { trailer.stop() } }
            .onDisappear { if !trailer.expanded { trailer.stop() } }
            .onPlayPauseCommand {
                guard let row = selected else { return }
                trailer.start(row, manual: true, sound: true, delay: 0)
            }
            .fullScreenCover(isPresented: $trailer.expanded, onDismiss: {
                if selected?.id != trailer.rowID || !preview.trailers { trailer.stop() }
                else { trailer.player?.isMuted = !preview.sound; trailer.player?.play() }
            }) {
                if let player = trailer.player {
                    VideoPlayer(player: player).ignoresSafeArea()
                        .onAppear { player.isMuted = false; player.play() }
                        .onExitCommand { trailer.expanded = false }
                }
            }
            .sheet(isPresented: $trailer.handoff) {
                if let key = trailer.videoID { TVTrailerHandoff(videoID: key, title: trailer.title) }
            }
            .alert("No trailer available", isPresented: $trailer.unavailable) { Button("OK", role: .cancel) {} }
    }
    private func resolvedRatings(_ row: TVRow) -> [AppleRatingValue] {
        let style = preferences.style(presetID: presetID)
        let enriched = metadata.item(row).map { preferences.ratings($0, style: style) } ?? []
        let values = enriched + row.ratings.filter { supplied in !enriched.contains { $0.provider == supplied.provider } }
            .map { AppleRatingValue(provider: $0.provider, value: $0.value) }
        // Expanding a portrait poster must not turn off its configured badges.
        return preferences.visibleRatings(values, landscape: style.size.orientation == .landscape, style: style)
    }
    private func artwork(_ row: TVRow, expanded: Bool, focused: Bool) -> some View {
        let width = expanded ? height * 16 / 9 : height * 2 / 3
        let detail = focused ? metadata.item(row) : nil
        let address = expanded ? detail?.titlelessBackdropUrl ?? detail?.backdropUrl ?? row.backdrop ?? row.artwork : row.artwork
        return ZStack(alignment: .bottomLeading) {
            RoundedRectangle(cornerRadius: 18).fill(AppleAccessTheme.surface)
            AppleCachedImage(url: address.flatMap(URL.init(string:)), maxPixelSize: expanded ? 1280 : AppleArtworkRequest.posterPixels) {
                $0.resizable().scaledToFill()
            } placeholder: {
                Image(systemName: "film").font(.system(size: 42)).foregroundStyle(AppleAccessTheme.muted)
            }.frame(width: width, height: height).clipped()
            if expanded {
                LinearGradient(colors: [.clear, .black.opacity(0.9)], startPoint: .top, endPoint: .bottom)
                    .frame(height: height / 2)
                AppleMediaTitle(title: detail?.title.nonEmpty ?? row.title, logoURL: detail?.logoUrl ?? row.logo,
                    maximumWidth: width * 0.68, mediaID: row.targetId, mediaType: row.mediaType, compact: true,
                    artworkHeight: height * 0.24, catalogueItem: detail)
                    .padding(22).accessibilityHidden(true)
            }
            if row.watched {
                Image(systemName: "checkmark.circle.fill").foregroundStyle(AppleAccessTheme.action)
                    .font(AppleTypography.body).padding(14).frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topTrailing)
            }
            if let remaining = row.remainingEpisodes, remaining > 0 {
                Text("+\(remaining)").font(AppleTypography.caption.bold()).foregroundStyle(.white)
                    .padding(.horizontal, 10).padding(.vertical, 6).background(.red, in: RoundedRectangle(cornerRadius: 8))
                    .padding(14).frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topTrailing)
            }
            if row.progress > 0 {
                ProgressView(value: min(1, Double(row.progress))).tint(AppleAccessTheme.accent)
                    .padding(.horizontal, 20).padding(.bottom, 7).frame(maxHeight: .infinity, alignment: .bottom)
                    .accessibilityLabel("Playback position")
            }
            if focused, row.id == trailer.rowID, let player = trailer.player, !trailer.expanded {
                TVPreviewSurface(player: player).frame(width: width, height: height)
                    .background(.black).opacity(trailer.ready ? 1 : 0).allowsHitTesting(false)
                    .animation(reduceMotion ? nil : .easeIn(duration: 0.25), value: trailer.ready)
                    .accessibilityIdentifier("spotlight.trailer")
            }
        }.frame(width: width, height: height).clipShape(RoundedRectangle(cornerRadius: 18))
            .overlay(RoundedRectangle(cornerRadius: 18).strokeBorder(focused ? Color.white : .clear, lineWidth: 3))
            .shadow(color: .black.opacity(focused ? 0.3 : 0), radius: 12, y: 8)
    }
}

private struct TVSpotlightVerticalMove: ViewModifier {
    let id: String
    var action: ((String, MoveCommandDirection) -> Void)?
    @ViewBuilder func body(content: Content) -> some View {
        if let action {
            content.onMoveCommand { if $0 == .up || $0 == .down { action(id, $0) } }
        } else { content }
    }
}

private struct TVSpotlightButtonStyle: ButtonStyle {
    func makeBody(configuration: Configuration) -> some View {
        configuration.label.opacity(configuration.isPressed ? 0.86 : 1)
    }
}

/// The preview belongs to the focused card and never enters history or the main playback queue.
@MainActor final class TVTrailerSession: ObservableObject {
    @Published private(set) var player: AVPlayer?
    @Published private(set) var ready = false
    @Published var expanded = false
    @Published var handoff = false
    @Published var unavailable = false
    private var relay: ApplePlaybackHTTPRelay?
    private var generation = UUID()
    private var end: NSObjectProtocol?
    private var failure: NSObjectProtocol?
    private var loading: Task<Void, Never>?
    private(set) var videoID: String?
    private(set) var title = ""
    private(set) var rowID = ""

    func stop() {
        generation = UUID()
        loading?.cancel()
        loading = nil
        if let end { NotificationCenter.default.removeObserver(end) }
        if let failure { NotificationCenter.default.removeObserver(failure) }
        end = nil; failure = nil
        player?.pause(); player?.replaceCurrentItem(with: nil)
        player = nil; ready = false; expanded = false
        relay?.stop(); relay = nil
        rowID = ""
    }

    private func allowed(_ route: ServerLibraryPlayback) -> URL? {
        guard let url = URL(string: route.url), let source = URL(string: route.connection.url),
              let scheme = url.scheme?.lowercased(), ["https","http"].contains(scheme),
              let host = url.host?.lowercased(), !host.isEmpty, url.user == nil, url.password == nil else { return nil }
        if route.requestHeadersForPlayer().isEmpty && scheme == "https" { return url }
        let port = scheme == "https" ? 443 : 80
        return scheme == source.scheme?.lowercased() && host == source.host?.lowercased() &&
            (url.port ?? port) == (source.port ?? port) ? url : nil
    }
    func start(_ row: TVRow, manual: Bool, sound: Bool, delay: Double) {
        if rowID == row.id && ready && manual { expanded = true; return }
        stop()
        let token = generation
        rowID = row.id
        title = row.title
        videoID = nil
        let features = AppleViewModels.shared.nativeFeatures()
        let owner = features.owner()
        let language = ApplePreferencesStore.shared.state.appLanguage.code
        let deadline = ContinuousClock.now.advanced(by: .seconds(manual ? 0 : delay))
        loading = Task { [weak self] in
            guard let self else { return }
            @MainActor func current() -> Bool {
                !Task.isCancelled && self.generation == token && owner == features.owner() &&
                    language == ApplePreferencesStore.shared.state.appLanguage.code
            }
            @MainActor func fallback() {
                guard current() else { return }
                self.stop()
                guard manual else { return }
                if self.videoID != nil { self.handoff = true } else { self.unavailable = true }
            }
            if !manual {
                do { try await Task.sleep(for: .milliseconds(260)) } catch { return }
            }
            let media: URL
            #if DEBUG && targetEnvironment(simulator)
            let sample = ProcessInfo.processInfo.arguments.contains("--torve-focus-preview-review=clip")
            #else
            let sample = false
            #endif
            if !sample {
                let metadata = TVFocusPreviewMetadata.shared
                var value = metadata.item(row)
                if value == nil {
                    value = try? await features.extensionMetadata(mediaId: row.targetId, type: row.mediaType, language: language)
                }
                guard current(), let item = value else { fallback(); return }
                self.videoID = item.trailerKey?.nonEmpty
                if manual && self.videoID == nil {
                    self.videoID = try? await features.personalCatalogueTrailer(item: item, language: language)
                }
                guard current(), let library = AppleViewModels.shared.resolve(name: "ServerLibrary") as? ServerLibrary,
                      let route = try? await library.previewTrailer(item: item), current(),
                      let url = self.allowed(route) else { fallback(); return }
                let headers = route.requestHeadersForPlayer()
                var address = url
                if !headers.isEmpty {
                    let relay = ApplePlaybackHTTPRelay()
                    self.relay = relay
                    guard let local = try? await relay.start(url: url, headers: headers), current() else { fallback(); return }
                    address = local
                }
                media = address
            } else {
                #if DEBUG && targetEnvironment(simulator)
                media = URL.documentsDirectory.appending(path: "preview-check.mp4")
                #else
                return
                #endif
            }
            let asset = AVURLAsset(url: media)
            guard (try? await asset.load(.isPlayable)) == true, current() else { fallback(); return }
            let preview = AVPlayer(playerItem: AVPlayerItem(asset: asset))
            preview.allowsExternalPlayback = false
            preview.isMuted = !manual && !sound
            if let group = try? await asset.loadMediaSelectionGroup(for: .legible) {
                preview.currentItem?.select(nil, in: group)
            }
            guard current() else { return }
            self.player = preview
            let finish: @Sendable (Notification) -> Void = { [weak self] _ in
                Task { @MainActor in
                    guard let self, self.generation == token else { return }
                    self.stop()
                }
            }
            self.end = NotificationCenter.default.addObserver(forName: .AVPlayerItemDidPlayToEndTime,
                object: preview.currentItem, queue: .main, using: finish)
            self.failure = NotificationCenter.default.addObserver(forName: .AVPlayerItemFailedToPlayToEndTime,
                object: preview.currentItem, queue: .main, using: finish)
            do { try await Task.sleep(until: deadline, clock: .continuous) } catch { return }
            guard current() else { return }
            preview.play()
            for _ in 0..<100 {
                guard current() else { return }
                if preview.status == .failed || preview.currentItem?.status == .failed { break }
                if preview.timeControlStatus == .playing && preview.currentTime().seconds > 0 {
                    self.ready = true
                    if manual { self.expanded = true }
                    return
                }
                do { try await Task.sleep(for: .milliseconds(100)) } catch { return }
            }
            fallback()
        }
    }
}

private struct TVPreviewSurface: UIViewRepresentable {
    final class Surface: UIView {
        override class var layerClass: AnyClass { AVPlayerLayer.self }
    }
    let player: AVPlayer
    func makeUIView(context: Context) -> Surface { Surface() }
    func updateUIView(_ uiView: Surface, context: Context) {
        guard let layer = uiView.layer as? AVPlayerLayer else { return }
        layer.player = player
        let size = player.currentItem?.presentationSize ?? .zero
        layer.videoGravity = size.height > 0 && size.width / size.height < 1.55 ? .resizeAspect : .resizeAspectFill
    }
    static func dismantleUIView(_ uiView: Surface, coordinator: ()) { (uiView.layer as? AVPlayerLayer)?.player = nil }
}
