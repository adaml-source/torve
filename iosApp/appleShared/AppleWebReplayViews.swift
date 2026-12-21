import SwiftUI
import shared

private struct ReplayPersonalBackground: ViewModifier {
    func body(content: Content) -> some View {
        #if os(iOS)
        content.frame(maxWidth: .infinity, maxHeight: .infinity).applePersonalBackground()
        #else
        content.background(AppleAccessTheme.background)
        #endif
    }
}

struct AppleReplaySelection: Identifiable { let id: String }
struct WebReplayPlayback: Identifiable {
    let id = UUID()
    let url: String
    let title: String
    let token: String
}

struct AppleWebReplayCard: View {
    let event: ReplayEvent
    var width: CGFloat? = nil
    let open: () -> Void
    var body: some View {
        Button(action: open) {
            VStack(alignment: .leading, spacing: 8) {
                AppleWebReplayArtwork(event: event)
                Text(event.title).font(AppleTypography.subheadline.weight(.medium)).lineLimit(2).multilineTextAlignment(.leading)
                    #if os(tvOS)
                    .padding(.horizontal, 12)
                    #endif
                Text([event.competition.isEmpty ? event.sport : event.competition, event.date].filter { !$0.isEmpty }.joined(separator: " · "))
                    .font(AppleTypography.caption).foregroundStyle(.secondary).lineLimit(1)
                    #if os(tvOS)
                    .padding(.horizontal, 12).padding(.bottom, 12)
                    #endif
            }.frame(width: width, alignment: .leading).foregroundStyle(AppleAccessTheme.text)
        }
        #if os(tvOS)
        .buttonStyle(TVLibraryTileStyle())
        .fixedSize(horizontal: false, vertical: true)
        #else
        .buttonStyle(.plain)
        #endif
        .accessibilityIdentifier("replays.event.\(event.id)")
    }
}
private struct AppleWebReplayArtwork: View {
    let event: ReplayEvent
    var body: some View {
        AppleCachedImage(url: event.artwork.flatMap(URL.init(string:))) { image in
            image.resizable().scaledToFit()
        } placeholder: {
            ZStack { AppleAccessTheme.surface; Image(systemName: "sportscourt").font(AppleTypography.largeTitle).foregroundStyle(.secondary) }
        }.aspectRatio(16 / 9, contentMode: .fit).frame(maxWidth: .infinity)
            .background(AppleAccessTheme.surface).clipShape(RoundedRectangle(cornerRadius: 14))
    }
}

struct AppleWebReplayRail: View {
    @ObservedObject var store: AppleWebReplayStore
    let title: String
    let browse: () -> Void
    let configure: () -> Void
    let open: (ReplayEvent) -> Void
    #if os(tvOS)
    var focusBinding: FocusState<String?>.Binding? = nil
    var moveAbove: ((String) -> Void)? = nil
    var moveBelow: (() -> Void)? = nil
    @State private var lastReplayFocus: String?
    private let width: CGFloat = 300
    private let inset: CGFloat = 0
    #else
    private let width: CGFloat = 240
    private let inset: CGFloat = 16
    #endif
    var body: some View {
        if store.state?.enabled == true {
            VStack(alignment: .leading, spacing: 14) {
                HStack(spacing: 12) {
                    #if os(tvOS)
                    RoundedRectangle(cornerRadius: 2).fill(AppleAccessTheme.accent).frame(width: 3, height: 24).accessibilityHidden(true)
                    #endif
                    Text(LocalizedStringKey(title)).font(AppleTypography.title3.weight(.semibold))
                    Spacer()
                    Button(action: configure) { Image(systemName: "gearshape") }.accessibilityLabel("Manage replay websites")
                        .accessibilityIdentifier("replays.configure")
                        #if os(tvOS)
                        .modifier(WebReplayFocus(binding: focusBinding, id: "webreplays.configure", move: { moveFromHeader($0, from: "webreplays.configure") }))
                        #endif
                    #if !os(tvOS)
                    Button(action: browse) { PhoneShelfAction() }.accessibilityIdentifier("replays.seeAll")
                    #endif
                }.padding(.horizontal, inset)
                if let state = store.state, !state.events.isEmpty {
                    ScrollView(.horizontal, showsIndicators: false) {
                        LazyHStack(alignment: .top, spacing: 16) {
                            ForEach(Array(state.events.prefix(20)), id: \.id) { event in
                                AppleWebReplayCard(event: event, width: width) { open(event) }
                                    #if os(tvOS)
                                    .modifier(WebReplayFocus(binding: focusBinding, id: "webreplays.\(event.id)"))
                                    .onMoveCommand { direction in
                                        if direction == .up {
                                            lastReplayFocus = "webreplays.\(event.id)"
                                            focusBinding?.wrappedValue = "webreplays.configure"
                                        } else if direction == .down { moveBelow?() }
                                    }
                                    #endif
                            }
                            #if os(tvOS)
                            if let focusBinding {
                                TVSeeAllCard(title: title, width: width, height: width * 9 / 16 + 108,
                                    focus: focusBinding, focusID: "webreplays.browse", action: browse)
                                    .onMoveCommand { direction in
                                        if direction == .up { lastReplayFocus = "webreplays.browse"; focusBinding.wrappedValue = "webreplays.configure" }
                                        else if direction == .down { moveBelow?() }
                                    }
                            }
                            #endif
                        }.padding(.horizontal, inset).padding(.vertical, 10)
                    }.scrollClipDisabled()
                }
                if store.state?.loading == true { HStack { ProgressView(); Text("Checking replay websites…").font(AppleTypography.caption).foregroundStyle(.secondary) }.padding(.horizontal, inset) }
                if store.state?.websites.isEmpty == true {
                    Button("Add your first replay website", action: configure).padding(.horizontal, inset)
                } else if store.state?.events.isEmpty == true, store.state?.loading != true {
                    Text("No replays are available yet. Open Websites to browse or manage your sources.")
                        .font(AppleTypography.callout).foregroundStyle(.secondary).padding(.horizontal, inset)
                }
            }.accessibilityIdentifier("home.webReplays")
        }
    }
    #if os(tvOS)
    private func moveFromHeader(_ direction: MoveCommandDirection, from id: String) {
        if direction == .up { moveAbove?(id) }
        else if direction == .down {
            let ids = (store.state?.events ?? []).prefix(20).map { "webreplays.\($0.id)" } + ["webreplays.browse"]
            if let target = lastReplayFocus.flatMap({ ids.contains($0) ? $0 : nil }) ?? ids.first {
                focusBinding?.wrappedValue = target
            } else { moveBelow?() }
        }
    }
    #endif
}

struct AppleWebReplayBrowser: View {
    @StateObject private var store = AppleWebReplayStore()
    @Environment(\.dismiss) private var dismiss
    @State private var query = ""
    @State private var website = ""
    @State private var sport = ""
    @State private var selection: AppleReplaySelection?
    var configure: () -> Void
    var open: ((ReplayEvent) -> Void)? = nil
    private var events: [ReplayEvent] {
        (store.state?.events ?? []).filter {
            (website.isEmpty || $0.websiteId == website) && (sport.isEmpty || $0.sport == sport) &&
            (query.isEmpty || $0.title.localizedCaseInsensitiveContains(query) || $0.competition.localizedCaseInsensitiveContains(query))
        }
    }
    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 20) {
                #if os(tvOS)
                HStack { Button { dismiss() } label: { Label("Back", systemImage: "chevron.left") }.accessibilityIdentifier("replays.back"); Text("Sports Replays").font(AppleTypography.title2); Spacer() }
                #endif
                HStack { TextField("Search teams, races or events", text: $query).appleTVTextEntry("Search teams, races or events", text: $query); Button(action: configure) { Image(systemName: "gearshape") }.accessibilityLabel("Manage replay websites") }
                HStack {
                    #if os(tvOS)
                    TVValuePicker(title: "Website", identifier: "replays.website", selection: $website,
                        options: [("", "All websites")] + (store.state?.websites ?? []).map { ($0.id, $0.name) })
                    TVValuePicker(title: "Sport", identifier: "replays.sport", selection: $sport,
                        options: [("", "All sports")] + Array(Set((store.state?.events ?? []).map(\.sport))).sorted().map { ($0, $0) })
                    #else
                    Picker("Website", selection: $website) {
                        Text("All websites").tag("")
                        ForEach(store.state?.websites ?? [], id: \.id) { Text($0.name).tag($0.id) }
                    }
                    Picker("Sport", selection: $sport) {
                        Text("All sports").tag("")
                        ForEach(Array(Set((store.state?.events ?? []).map(\.sport))).sorted(), id: \.self) { Text($0).tag($0) }
                    }
                    #endif
                }
                #if os(iOS)
                .pickerStyle(.menu)
                #endif
                if store.state?.enabled != true {
                    Button("Enable Sports Replays in settings", action: configure)
                } else {
                    LazyVGrid(columns: [GridItem(.adaptive(minimum: minimumWidth), spacing: 20)], alignment: .leading, spacing: 24) {
                        ForEach(events, id: \.id) { event in
                            AppleWebReplayCard(event: event) {
                                if let open { open(event) } else { selection = AppleReplaySelection(id: event.id) }
                            }
                        }
                    }
                    if store.state?.loading == true { ProgressView("Checking replay websites…") }
                    if store.state?.error != nil {
                        Text("Some websites need a browser. Your available replays stay here while you refresh.").font(AppleTypography.callout).foregroundStyle(.secondary)
                        Button("Try again") { store.catalogue.reload() }
                    }
                    if events.isEmpty && store.state?.loading != true {
                        Text("No matching replays. Try another filter or add a website.").foregroundStyle(.secondary)
                    }
                    if store.state?.hasMore == true && store.state?.loading != true {
                        Button("Load more replays") { store.catalogue.loadMore() }.frame(maxWidth: .infinity, minHeight: 44)
                            .accessibilityIdentifier("replays.loadMore")
                    }
                }
            }.padding(contentPadding).padding(.bottom, 32)
        }.modifier(ReplayPersonalBackground()).foregroundStyle(AppleAccessTheme.text)
            .refreshable { store.catalogue.reload() }
            .fullScreenCover(item: $selection) { selected in AppleWebReplayDetail(id: selected.id) }
            .onChange(of: store.state?.owner) { _, _ in query = ""; website = ""; sport = ""; selection = nil }
            #if os(tvOS)
            .tvRetainedPlayback()
            .onExitCommand { dismiss() }
            #endif
    }
    private var minimumWidth: CGFloat {
        #if os(tvOS)
        return 260
        #else
        return 160
        #endif
    }
    private var contentPadding: CGFloat {
        #if os(tvOS)
        return TVLayout.pageInset
        #else
        return 16
        #endif
    }
}

struct AppleWebReplayDetail: View {
    let id: String
    var play: ((String, String, String) -> Void)? = nil
    @StateObject private var store = AppleWebReplayStore()
    @ObservedObject private var downloads = AppleReplayDownloads.shared
    @State private var downloading: String?
    @State private var downloadIssue: String?
    @Environment(\.dismiss) private var dismiss
    @Environment(\.openURL) private var openURL
    @State private var event: ReplayEvent?
    @State private var sources: [ReplaySourceOption] = []
    @State private var error: String?
    @State private var loading = false
    @State private var resolving: String?
    @State private var playback: WebReplayPlayback?
    @State private var showAccess = false
    @State private var action: Task<Void, Never>?
    @State private var viewOwner = ""
    @State private var sourcesLoadedAt: Date?
    @State private var resumePosition: Int64 = 0
    @State private var highlightSelection: AppleReplayHighlightSelection?
    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 20) {
                #if os(tvOS)
                HStack { Text("Sports Replay").font(AppleTypography.largeTitle); Spacer(); Button("Done") { dismiss() } }
                #endif
                if let event, viewOwner == AppleViewModels.shared.nativeFeatures().owner() {
                    AppleWebReplayArtwork(event: event).frame(maxWidth: 700)
                    Text(event.title).font(AppleTypography.title2.weight(.semibold))
                    Text([event.competition.isEmpty ? event.sport : event.competition, event.date].filter { !$0.isEmpty }.joined(separator: " · ")).foregroundStyle(.secondary)
                    if resumePosition > 0 { AppleUIText("Resume from \(resumeTime)").font(AppleTypography.subheadline).foregroundStyle(.secondary) }
                    Button { highlightSelection = AppleReplayHighlightSelection(event: event, game: nil) } label: {
                        Label("Highlights on YouTube", systemImage: "play.rectangle")
                    }.buttonStyle(AppleAccessButtonStyle())
                    Text("Playback sources").font(AppleTypography.headline)
                    Text("Choose a source by host, quality or commentary. Find saved replays in Library → Downloads → Sports.")
                        .font(AppleTypography.callout).foregroundStyle(.secondary)
                    #if os(tvOS)
                    Text("Direct video files only. Keep Torve open until the download finishes. Apple TV may clear files to free up space.")
                        .font(AppleTypography.callout).foregroundStyle(.secondary)
                    #endif
                    ForEach(sources, id: \.id) { option in
                        VStack(alignment: .leading, spacing: 10) {
                            if let game = option.gameTitle, !game.isEmpty { Text(game).font(AppleTypography.headline).foregroundStyle(AppleAccessTheme.text) }
                            Button { resolve(event, option) } label: {
                                AppleUILabel(resolving == option.id ? "Preparing replay…" : "Play · \(ReplaySourceLabels.shared.title(option: option, options: sources))", systemImage: "play.fill")
                                    .font(AppleTypography.headline).frame(maxWidth: .infinity, minHeight: 44)
                            }.buttonStyle(AppleAccessButtonStyle()).buttonBorderShape(.roundedRectangle(radius: 18)).tint(AppleAccessTheme.accent)
                                .disabled(resolving != nil || downloading != nil || loading)
                            downloadControl(event, option)
                            Text(ReplaySourceLabels.shared.detail(option: option)).font(AppleTypography.subheadline).foregroundStyle(.secondary)
                            if let game = option.gameTitle, sources.first(where: { $0.gameTitle == game })?.id == option.id {
                                Button { highlightSelection = AppleReplayHighlightSelection(event: event, game: game) } label: {
                                    Label("Game highlights", systemImage: "play.rectangle")
                                }.buttonStyle(AppleAccessButtonStyle())
                            }
                        }.padding(16).frame(maxWidth: .infinity, alignment: .leading)
                            .background(AppleAccessTheme.surface, in: RoundedRectangle(cornerRadius: 22))
                    }
                    Button("Refresh sources") { action?.cancel(); action = Task { await load(force: true) } }
                        .disabled(loading || resolving != nil || downloading != nil)
                    #if os(iOS)
                    Button("Open website") { if let url = URL(string: event.pageUrl) { openURL(url) } }
                    #else
                    if error != nil {
                        Text("Scan to open the replay website on your phone.").font(AppleTypography.callout)
                        TVQRCode(value: event.pageUrl).frame(width: 220, height: 220)
                    }
                    #endif
                }
                if loading { ProgressView("Finding playback sources…") }
                if let error { AppleUIText(error).font(AppleTypography.callout).foregroundStyle(.secondary); Button("Refresh sources") { action?.cancel(); action = Task { await load(force: true) } } }
            }.padding(detailPadding).padding(.bottom, 32)
        }.modifier(ReplayPersonalBackground()).foregroundStyle(AppleAccessTheme.text)
            .task(id: id) { await load() }
            .task(id: viewOwner) { downloadIssue = nil; await downloads.refresh() }
            #if os(iOS)
            .onReceive(NotificationCenter.default.publisher(for: .torveDownloadsChanged)) { _ in
                Task { await downloads.refresh() }
            }
            #endif
            .onDisappear { action?.cancel(); action = nil }
            .onChange(of: store.state?.owner) { _, value in
                if value != nil && value != viewOwner { highlightSelection = nil; event = nil; sources = []; action?.cancel(); action = Task { await load() } }
            }
            .sheet(item: $highlightSelection) { value in AppleReplayHighlights(event: value.event, game: value.game, catalogue: store.catalogue) }
            .fullScreenCover(item: $playback, onDismiss: {
                #if os(tvOS)
                TVPlaybackSession.shared.presentationDidDismiss()
                #endif
            }) { value in ApplePlayerView(url: value.url, title: value.title, token: value.token) }
            .sheet(isPresented: $showAccess) { ApplePremiumFeature(.playback) { Color.clear.onAppear { showAccess = false } } }
            #if os(tvOS)
            .tvRetainedPlayback()
            .onExitCommand { dismiss() }
            #endif
    }
    @ViewBuilder private func downloadControl(_ event: ReplayEvent, _ option: ReplaySourceOption) -> some View {
        let plan = ReplayDownloads.shared.plan(owner: viewOwner, event: event, option: option)
        let saved = downloads.rows.first { $0.id == plan.id }
        let busy = downloading == option.id
        let ready = saved?.status == .completed
        let queued = saved != nil && saved?.status != .failed
        let label = busy ? "Preparing download…" : ready ? "Downloaded" : queued ? "In Downloads" : saved == nil ? "Download" : "Retry download"
        Button { download(event, option, plan) } label: {
            AppleUILabel(label, systemImage: ready ? "checkmark.circle.fill" : "arrow.down.circle")
                .frame(maxWidth: .infinity, minHeight: 44)
        }.buttonStyle(AppleAccessButtonStyle(tone: .secondary))
            .accessibilityIdentifier("replays.download." + option.id)
            .disabled(queued || loading || resolving != nil || downloading != nil)
        if let downloadIssue, downloadIssue == option.id {
            Text("This source couldn’t be downloaded. Try a different source or check your available storage.")
                .font(AppleTypography.callout).foregroundStyle(.secondary)
        } else if saved?.status == .failed {
            Text("Download failed. Retry or choose another source.").font(AppleTypography.callout).foregroundStyle(.secondary)
        }
    }

    private func download(_ event: ReplayEvent, _ option: ReplaySourceOption, _ plan: Download) {
        guard AppleFeatureAccess.allowed else { showAccess = true; return }
        let owner = viewOwner
        guard owner == AppleViewModels.shared.nativeFeatures().owner() else { return }
        action?.cancel()
        downloading = option.id
        downloadIssue = nil
        action = Task { @MainActor in
            defer { downloading = nil }
            do {
                let stream = try await store.catalogue.resolve(event: event, option: option)
                guard ReplayDownloads.shared.supports(stream: stream, allowHls: isPhoneOrTablet) else { throw URLError(.unsupportedURL) }
                try await downloads.start(plan, stream: stream, expectedOwner: owner)
            } catch {
                if !Task.isCancelled && owner == viewOwner { downloadIssue = option.id }
            }
        }
    }
    private var isPhoneOrTablet: Bool {
        #if os(iOS)
        return true
        #else
        return false
        #endif
    }
    private var detailPadding: CGFloat {
        #if os(tvOS)
        return TVLayout.pageInset
        #else
        return 16
        #endif
    }
    private var resumeTime: String {
        let seconds = max(0, Int(resumePosition / 1000))
        return seconds >= 3600 ? String(format: "%d:%02d:%02d", seconds / 3600, seconds / 60 % 60, seconds % 60)
            : String(format: "%d:%02d", seconds / 60, seconds % 60)
    }
    @MainActor private func readProgress(owner: String) async {
        let saved = try? await AppleViewModels.shared.playback().replayProgress(id: id)
        guard !Task.isCancelled, owner == AppleViewModels.shared.nativeFeatures().owner() else { return }
        resumePosition = saved.flatMap { $0.durationMs > 0 && Double($0.positionMs) < Double($0.durationMs) * 0.95 ? $0.positionMs : nil } ?? 0
    }
    @MainActor private func load(force: Bool = false) async {
        let activeOwner = AppleViewModels.shared.nativeFeatures().owner()
        let direct = sources.contains { ["mp4", "m3u8", "mkv", "mpd", "mov", "webm"].contains(URL(string: $0.url)?.pathExtension.lowercased() ?? "") }
        if !force, viewOwner == activeOwner, event?.id == id, !sources.isEmpty,
           let sourcesLoadedAt, Date().timeIntervalSince(sourcesLoadedAt) < (direct ? 30 : 300) {
            await readProgress(owner: activeOwner); return
        }
        viewOwner = AppleViewModels.shared.nativeFeatures().owner()
        let owner = viewOwner
        loading = true; error = nil
        defer { if owner == viewOwner { loading = false } }
        #if DEBUG && os(tvOS)
        if TVConnectedFixture.enabled {
            event = TVConnectedFixture.replayEvent; sources = TVConnectedFixture.replaySources; sourcesLoadedAt = Date(); return
        }
        #endif
        do {
            let value = try await store.catalogue.event(id: id)
            guard !Task.isCancelled, owner == AppleViewModels.shared.nativeFeatures().owner() else { return }
            guard let value else { event = nil; sources = []; error = "This replay is unavailable. Enable its website in Sports Replays settings or open the catalogue again."; return }
            event = value
            let options = try await store.catalogue.sources(event: value)
            guard !Task.isCancelled, owner == AppleViewModels.shared.nativeFeatures().owner() else { return }
            sources = options
            sourcesLoadedAt = Date()
            await readProgress(owner: owner)
            if options.isEmpty { error = "This replay needs its website. Open it below or choose another replay." }
        } catch { if !Task.isCancelled && owner == AppleViewModels.shared.nativeFeatures().owner() { self.error = "This replay needs its website. Open it below or choose another replay." } }
    }
    private func resolve(_ event: ReplayEvent, _ option: ReplaySourceOption) {
        guard AppleFeatureAccess.allowed else { showAccess = true; return }
        action?.cancel(); resolving = option.id; error = nil
        let owner = AppleViewModels.shared.nativeFeatures().owner()
        action = Task { @MainActor in
            defer { resolving = nil }
            do {
                guard let stream = try await store.catalogue.resolveAvailable(event: event, preferred: option, options: sources) else {
                    error = "This replay needs its website. Open it below or choose another replay."; return
                }
                guard !Task.isCancelled, owner == AppleViewModels.shared.nativeFeatures().owner() else { return }
                let token = try await AppleViewModels.shared.playback().beginReplay(event: event, stream: stream)
                guard !Task.isCancelled, owner == AppleViewModels.shared.nativeFeatures().owner() else { return }
                guard let token else { error = "This replay is unavailable in the active profile."; return }
                if let play { play(stream.url, event.title, token) }
                else { playback = WebReplayPlayback(url: stream.url, title: event.title, token: token) }
            } catch { if !Task.isCancelled && owner == AppleViewModels.shared.nativeFeatures().owner() { self.error = "This replay needs its website. Open it below or choose another replay." } }
        }
    }
}

#if os(tvOS)
private struct WebReplayFocus: ViewModifier {
    let binding: FocusState<String?>.Binding?
    let id: String
    var move: ((MoveCommandDirection) -> Void)? = nil
    @ViewBuilder func body(content: Content) -> some View {
        if let binding {
            if let move { content.focused(binding, equals: id).onMoveCommand(perform: move) }
            else { content.focused(binding, equals: id) }
        } else { content }
    }
}
#endif


private struct AppleReplayHighlightSelection: Identifiable {
    let id = UUID()
    let event: ReplayEvent
    let game: String?
}

private struct AppleReplayHighlights: View {
    let event: ReplayEvent
    let game: String?
    let catalogue: WebReplayCatalogue
    @Environment(\.dismiss) private var dismiss
    @Environment(\.openURL) private var openURL
    @State private var videos: [ReplayHighlight] = []
    @State private var loading = true
    @State private var selected: ReplayHighlight?
    #if os(iOS)
    @State private var playback: YouTubePlayerSelection?
    #endif
    @State private var showYouTubeBrowser = false
    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 20) {
                HStack { Text("Highlights").font(AppleTypography.title.bold()); Spacer(); Button("Done") { dismiss() } }
                Text(game ?? event.title).font(AppleTypography.headline)
                Text([ReplayHighlights.shared.channelName(event: event), event.date].filter { !$0.isEmpty }.joined(separator: " · ")).foregroundStyle(.secondary)
                if loading { ProgressView("Finding highlights…") }
                ForEach(videos, id: \.id) { video in
                    VStack(alignment: .leading, spacing: 8) {
                        Button {
                            #if os(iOS)
                            playback = YouTubePlayerSelection(id: video.id, title: video.spoilerFreeTitle)
                            #else
                            selected = video
                            #endif
                        } label: {
                            HStack(alignment: .center, spacing: 12) {
                                Image(systemName: "play.rectangle.fill")
                                    .font(.system(size: 26)).frame(width: 44, height: 52)
                                    .background(AppleAccessTheme.surface, in: RoundedRectangle(cornerRadius: 14))
                                VStack(alignment: .leading, spacing: 6) {
                                    Text(video.matchupLabel.isEmpty ? video.contentLabel : video.matchupLabel).font(AppleTypography.headline)
                                    Text("\(video.contentLabel) · \(video.durationLabel)").font(AppleTypography.subheadline.weight(.medium)).foregroundStyle(AppleAccessTheme.action)
                                    if !video.contextLabel.isEmpty { Text(video.contextLabel).font(AppleTypography.caption).foregroundStyle(.secondary) }
                                    AppleUIText([video.channel, video.isOfficial ? "Official channel" : "YouTube creator", video.publishedLabel].filter { !$0.isEmpty }.joined(separator: " · ")).font(AppleTypography.caption).foregroundStyle(.secondary)
                                }.frame(maxWidth: .infinity, alignment: .leading)
                                Image(systemName: "play.fill").foregroundStyle(AppleAccessTheme.accent)
                            }.padding(16).frame(maxWidth: .infinity, minHeight: 100, alignment: .leading)
                        }
                        #if os(iOS)
                        .buttonStyle(.plain)
                        .accessibilityIdentifier("replay.highlight.\(video.id)")
                        .background(AppleAccessTheme.surface, in: RoundedRectangle(cornerRadius: 20))
                        .overlay(RoundedRectangle(cornerRadius: 20).stroke(AppleAccessTheme.border, lineWidth: 1))
                        #else
                        .buttonStyle(AppleAccessButtonStyle()).buttonBorderShape(.roundedRectangle(radius: 20))
                        #endif
                    }
                }
                if !loading && videos.isEmpty {
                    AppleUIText(game == nil && event.title.localizedCaseInsensitiveContains("replays")
                         ? "Choose Game highlights beside a matchup, or browse YouTube below."
                         : "No highlight could be confirmed for this matchup and date yet.").foregroundStyle(.secondary)
                }
                #if os(tvOS)
                if let selected {
                    TVQRCode(value: selected.url).frame(width: 220, height: 220)
                    Button("Open in YouTube") { if let url = URL(string: "youtube://watch?v=\(selected.id)") { openURL(url) } }
                    Text("Scan to watch on your phone, or open YouTube on Apple TV.").font(AppleTypography.callout).foregroundStyle(.secondary)
                } else {
                    TVQRCode(value: ReplayHighlights.shared.searchUrl(event: event, game: game)).frame(width: 220, height: 220)
                    Text("Scan to browse the official channel’s highlights.").font(AppleTypography.callout).foregroundStyle(.secondary)
                }
                #else
                Button("Browse YouTube · may reveal results") { showYouTubeBrowser = true }
                    .buttonStyle(AppleAccessButtonStyle()).buttonBorderShape(.roundedRectangle(radius: 18))
                #endif
                #if os(iOS)
                Text("Matchup, coverage and runtime are shown without scores or results. Highlights play inside Torve.").font(AppleTypography.caption).foregroundStyle(.secondary)
                #else
                Text("YouTube opens separately on Apple TV. Full-event viewing progress stays separate.").font(AppleTypography.caption).foregroundStyle(.secondary)
                #endif
            }.padding(32)
        }.modifier(ReplayPersonalBackground()).foregroundStyle(AppleAccessTheme.text)
            .task {
                let owner = AppleViewModels.shared.nativeFeatures().owner()
                let results = (try? await catalogue.highlights(event: event, game: game)) ?? []
                guard !Task.isCancelled, owner == AppleViewModels.shared.nativeFeatures().owner() else { return }
                videos = results; loading = false
            }
            #if os(iOS)
            .fullScreenCover(item: $playback) { video in
                TrailerPlayerSheet(videoID: video.id, title: video.title).id(video.id)
            }
            .sheet(isPresented: $showYouTubeBrowser) {
                if let url = URL(string: ReplayHighlights.shared.searchUrl(event: event, game: game)) { ReplayYouTubeBrowserSheet(url: url) }
            }
            #endif
            #if os(tvOS)
            .buttonStyle(AppleAccessButtonStyle())
            .onExitCommand { dismiss() }
            #endif
    }
}
