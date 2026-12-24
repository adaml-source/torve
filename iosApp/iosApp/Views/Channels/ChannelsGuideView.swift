import SwiftUI
import UIKit
import shared
struct ChannelsGuideView: View {
    @ObservedObject var wrapper: ChannelsViewModelWrapper
    var groupName: String? = nil
    var searchQuery: String = ""
    var groupCountry: String? = nil
    var isVisible = true
    var playbackRows: [EnrichedChannel]? = nil
    var playingID: String? = nil
    // The full-screen player has its own SwiftUI root. Its guide retunes in place.
    let onWatch: (Channel, String) -> Void
    @Environment(\.verticalSizeClass) private var verticalSizeClass
    @ScaledMetric(relativeTo: .body) private var rowHeight: CGFloat = 78
    @ScaledMetric(relativeTo: .caption) private var timeBadgeWidth: CGFloat = 82
    @ScaledMetric(relativeTo: .caption) private var headerHeight: CGFloat = 36
    // Only the navigation strip and visible lanes observe individual pan updates.
    @State private var position = GuideScrollPosition()
    @State private var selectedProgramme: GuideProgrammeSelection?
    @State private var pendingPlayback: (channel: Channel, url: String)?
    @Environment(\.horizontalSizeClass) private var widthClass
    private var channelWidth: CGFloat { widthClass == .regular ? 178 : 114 }
    private var pointsPerMinute: CGFloat { widthClass == .regular ? 4 : 3 }
    private var compactHeight: Bool { verticalSizeClass == .compact }
    private var timelineHeaderHeight: CGFloat { headerHeight * (compactHeight ? 0.8125 : 1) }
    private var channels: [EnrichedChannel] {
        if let playbackRows { return playbackRows }
        return wrapper.viewModel.filterVisibleLiveChannels(channels: wrapper.state.guideChannels).filter { value in
            AppleChannelBrowsePolicy.shared.isDisplayable(channel: value.channel) &&
                (groupName.map { AppleChannelBrowsePolicy.shared.belongsToCategory(channel: value.channel, categoryName: $0) } ?? true) &&
                (searchQuery.isEmpty || value.channel.name.localizedCaseInsensitiveContains(searchQuery))
        }
    }

    var body: some View {
        let visible = channels
        let loading = wrapper.isRefreshingGuide || wrapper.state.isLoadingChannels
        let bounds = wrapper.state.guideTimelineBounds()
        let playback = playbackRows != nil
        return GeometryReader { geometry in
            let axis = GuideTimeline(bounds: bounds, pointsPerMinute: pointsPerMinute,
                                     viewport: max(120, geometry.size.width - channelWidth), playback: playback)
            VStack(spacing: 0) {
                GuideNavigation(position: position, axis: axis, refreshing: wrapper.isRefreshingGuide,
                                canRefresh: wrapper.canRefreshGuide, refresh: { wrapper.refreshGuide() })
                    .padding(.horizontal, 10)
                if loading && visible.isEmpty {
                    HStack(spacing: 8) {
                        ProgressView().controlSize(.small)
                        if let progress = wrapper.state.epgRefreshProgress, progress.programmesParsed > 0 {
                            Text("Reading guide…")
                            Text(Int(progress.programmesParsed), format: .number).monospacedDigit()
                        } else { Text("Loading guide…") }
                    }.font(.callout).accessibilityElement(children: .combine).accessibilityIdentifier("guide.loading")
                } else if !loading, let error = wrapper.state.guideError {
                    HStack { AppleUIText(error).font(.callout).foregroundStyle(.secondary); Spacer(); Button("Try again") { wrapper.refreshGuide() } }.padding(.horizontal, 16)
                } else if !playback, !loading, let loaded = wrapper.state.epgState as? EpgStateLoaded,
                          loaded.matchedChannelCount == 0, loaded.unmatchedChannelCount > 0, !visible.isEmpty {
                    NavigationLink(value: Route.channelsSettings) {
                        Label("No matching listings in this group. Check guide sources.", systemImage: "calendar.badge.exclamationmark")
                    }.font(.callout).padding(.horizontal, 16)
                } else if !playback && !loading && wrapper.state.epgState is EpgStateNotConfigured {
                    NavigationLink(value: Route.channelsSettings) {
                        Label("Manage playlists and guide", systemImage: "calendar.badge.plus")
                    }.font(.callout)
                }
                TimelineView(.animation(minimumInterval: 30, paused: !isVisible)) { context in
                    ScrollViewReader { reader in
                    ScrollView(.vertical) {
                        LazyVStack(spacing: 0, pinnedViews: [.sectionHeaders]) {
                            Section {
                                ForEach(visible, id: \.appleBrowseID) { value in
                                    if playback {
                                        PlaybackGuideLane(value: value, wrapper: wrapper, tick: context.date, active: isVisible) { slots, fetching in
                                            guideRow(value, now: context.date, axis: axis, loading: loading || fetching, resolved: slots)
                                        }
                                    } else {
                                        guideRow(value, now: context.date, axis: axis, loading: loading)
                                    }
                                }
                            } header: {
                                HStack(spacing: 0) {
                                    Text("Channel").font(.caption.weight(.semibold)).foregroundStyle(.secondary)
                                        .padding(.leading, 12).frame(width: channelWidth, height: timelineHeaderHeight, alignment: .leading)
                                    GuideTimelineScroll(position: position, axis: axis) { offset in
                                        timeline(now: context.date, axis: axis, horizontalOffset: offset)
                                    }.frame(width: axis.viewport, height: timelineHeaderHeight)
                                }.background(.ultraThinMaterial).environment(\.colorScheme, .dark)
                            }
                        }
                    }.accessibilityIdentifier("channels.guide.grid")
                    .task(id: playingID) {
                        if let playingID, visible.contains(where: { $0.channel.appleBrowseID == playingID }) {
                            await Task.yield()
                            reader.scrollTo(playingID, anchor: .center)
                        }
                    }
                    .overlay {
                        if visible.isEmpty && !loading && wrapper.state.guideError == nil {
                            ContentUnavailableView("No channels in this view", systemImage: "tv", description: Text("Change the search or enable countries and categories in Manage."))
                        }
                    }
                }
                }
            }
        }.frame(maxWidth: .infinity, maxHeight: .infinity)
        .sheet(item: $selectedProgramme, onDismiss: {
            if let pending = pendingPlayback {
                pendingPlayback = nil
                play(pending.channel, url: pending.url)
            }
        }) { selection in programmeDetails(selection) }
    }

    private func timeline(now: Date, axis: GuideTimeline, horizontalOffset: CGFloat) -> some View {
        let viewportWidth = axis.viewport
        let currentX = axis.x(now)
        let showClock = currentX >= horizontalOffset && currentX <= min(axis.width, horizontalOffset + viewportWidth)
        let badgeWidth = min(timeBadgeWidth, viewportWidth - 8)
        let inset = badgeWidth / 2 + 4
        let clockCentre = min(max(horizontalOffset + inset, currentX), horizontalOffset + viewportWidth - inset)
        return ZStack(alignment: .topLeading) {
            ForEach(axis.ticks(at: horizontalOffset), id: \.self) { index in
                let tick = CGFloat(index) * 30 * pointsPerMinute
                if tick >= horizontalOffset - 1 && tick + 80 <= horizontalOffset + viewportWidth &&
                    (!showClock || tick >= clockCentre + inset || tick + 80 <= clockCentre - inset) {
                    Text(axis.date(at: tick), style: .time)
                        .font(.caption.weight(.medium)).monospacedDigit().foregroundStyle(.secondary)
                        .lineLimit(1).minimumScaleFactor(0.7)
                        .frame(width: 80, height: timelineHeaderHeight, alignment: .leading).offset(x: tick + 5)
                }
            }
            if showClock {
                Text(now, style: .time).font(.caption.weight(.bold)).monospacedDigit()
                    .lineLimit(1).minimumScaleFactor(0.6)
                    .padding(.horizontal, 6).padding(.vertical, 3).frame(width: badgeWidth)
                    .background(AppleAccessTheme.accent, in: Capsule()).foregroundStyle(.black)
                    .position(x: clockCentre, y: timelineHeaderHeight / 2)
                    .accessibilityIdentifier("guide.currentTime")
                Rectangle().fill(AppleAccessTheme.accent).frame(width: 2, height: 6)
                    .offset(x: currentX, y: timelineHeaderHeight - 6).accessibilityHidden(true)
            }
        }.frame(width: axis.width, height: timelineHeaderHeight, alignment: .topLeading).clipped()
    }

    private func channelCell(_ channel: Channel) -> some View {
        let label = ChannelBrowseLabels.channel(channel, country: groupCountry)
        return Button { play(channel, url: channel.url) } label: {
            VStack(alignment: .leading, spacing: 5) {
                HStack(spacing: 6) {
                    ChannelMark(channel: channel, name: label.name, size: 23)
                    if let tag = label.quality {
                        Text(tag).font(.caption2.weight(.bold)).foregroundStyle(.secondary)
                    }
                    if playingID == channel.appleBrowseID {
                        Image(systemName: "speaker.wave.2.fill").foregroundStyle(AppleAccessTheme.accent)
                    }
                    if channel.isFavorite { Image(systemName: "star.fill").font(.caption2).foregroundStyle(AppleAccessTheme.accent) }
                }
                Text(label.name).font(.caption.weight(.semibold)).lineLimit(2).truncationMode(.middle)
            }.frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .leading)
                .padding(.leading, 12).padding(.trailing, 7).contentShape(Rectangle())
        }.buttonStyle(.plain).accessibilityLabel("Watch \(channel.name) live")
            .contextMenu { Button(channel.isFavorite ? "Remove favorite" : "Add favorite") { wrapper.toggleFavorite(channel) } }
    }

    // Resolve only the lazy rows on screen. Horizontal scrolling updates the hosted
    // SwiftUI lanes without bridging or sorting the playlist and schedules per frame.
    private func guideRow(_ channel: EnrichedChannel, now: Date, axis: GuideTimeline, loading: Bool, resolved: [GuideProgrammeSlot]? = nil) -> some View {
        let values = resolved ?? wrapper.viewModel.guideProgrammeSlotsForChannel(channel: channel.channel)
        return HStack(spacing: 0) {
            channelCell(channel.channel).frame(width: channelWidth, height: rowHeight)
            GuideTimelineScroll(position: position, axis: axis) { offset in
                programmeLane(channel, values: values, now: now, axis: axis, horizontalOffset: offset, loading: loading)
            }.frame(width: axis.viewport, height: rowHeight)
        }
    }

    private func programmeLane(_ channel: EnrichedChannel, values: [GuideProgrammeSlot], now: Date,
                               axis: GuideTimeline, horizontalOffset: CGFloat, loading: Bool) -> some View {
        let viewportWidth = axis.viewport
        let inView = axis.visibleSlots(values, at: horizontalOffset)
        return ZStack(alignment: .topLeading) {
            ForEach(axis.ticks(at: horizontalOffset), id: \.self) { index in
                Rectangle().fill(Color.secondary.opacity(0.08)).frame(width: 1, height: rowHeight).offset(x: CGFloat(index) * 30 * pointsPerMinute)
            }
            if inView.isEmpty {
                Group {
                    if loading {
                        RoundedRectangle(cornerRadius: 9).fill(.primary.opacity(0.05)).padding(4).accessibilityHidden(true)
                    } else {
                        Text("—").foregroundStyle(.tertiary).padding(.leading, 16)
                            .accessibilityLabel("Programme information unavailable")
                    }
                }.frame(width: viewportWidth, height: rowHeight, alignment: .leading).offset(x: horizontalOffset)
            }
            ForEach(inView, id: \.startTime) { slot in
                let programme = slot.programme
                let left = max(0, axis.x(date(slot.startTime)))
                let right = min(axis.width, axis.x(date(slot.endTime)))
                let gap = min(4, max(0, right - left) / 4)
                let width = max(0, right - left - gap)
                let labelInset = max(0, horizontalOffset - left)
                let readable = min(width - labelInset, viewportWidth - max(0, left - horizontalOffset))
                let isCurrent = date(slot.startTime) <= now && date(slot.endTime) > now
                Button { selectedProgramme = GuideProgrammeSelection(channel: channel.channel, programme: programme) } label: {
                    VStack(alignment: .leading, spacing: 4) {
                        if readable > 54 {
                            Text(programme.title).font(.subheadline.weight(.semibold))
                                .lineLimit(readable > 85 ? 2 : 1).minimumScaleFactor(0.85)
                                .foregroundStyle(isCurrent ? AppleAccessTheme.accent : .primary)
                        }
                        if readable > 76 {
                            Text(readable > 155 ? "\(time(programme.startTime)) – \(time(programme.endTime))" : time(programme.startTime))
                                .font(.caption2).monospacedDigit()
                                .foregroundStyle(.secondary).lineLimit(1)
                        }
                    }.frame(width: max(0, readable - 18), alignment: .leading)
                        .padding(.leading, labelInset + 9)
                        .frame(width: width, height: rowHeight - 8, alignment: .leading)
                        .background(isCurrent ? AppleAccessTheme.accent.opacity(0.15) : Color.primary.opacity(0.065),
                                    in: RoundedRectangle(cornerRadius: 10))
                        .contentShape(Rectangle())
                }.buttonStyle(.plain).frame(width: width, height: rowHeight - 8)
                    .clipped()
                    .offset(x: left + gap / 2, y: 4)
                    .accessibilityLabel("\(programme.title), \(time(programme.startTime)) to \(time(programme.endTime))")
            }
            let currentX = axis.x(now)
            if currentX >= horizontalOffset && currentX <= horizontalOffset + viewportWidth {
                // Keep the live marker in the gutter, clear of titles as the clock advances.
                Capsule().fill(AppleAccessTheme.accent.opacity(0.85)).frame(width: 2, height: 6)
                    .offset(x: currentX, y: rowHeight - 7).allowsHitTesting(false).accessibilityHidden(true)
            }
        }.frame(width: axis.width, height: rowHeight, alignment: .topLeading).clipped()
    }

    private func programmeDetails(_ selection: GuideProgrammeSelection) -> some View {
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 16) {
                    let label = ChannelBrowseLabels.channel(selection.channel, country: groupCountry)
                    HStack(spacing: 12) {
                        ChannelMark(channel: selection.channel, name: label.name, size: 38)
                        VStack(alignment: .leading, spacing: 4) {
                            Text(label.name).font(.subheadline.weight(.semibold))
                            Text("\(time(selection.programme.startTime)) – \(time(selection.programme.endTime))")
                                .font(.subheadline).monospacedDigit().foregroundStyle(.secondary)
                        }
                    }
                    Text(selection.programme.title).font(.title2.bold()).accessibilityIdentifier("guide.programme.title")
                    if let subtitle = selection.programme.subTitle, !subtitle.isEmpty { Text(subtitle).font(.headline) }
                    if let description = selection.programme.description_, !description.isEmpty { Text(description) }
                    Button { pendingPlayback = (selection.channel, selection.channel.url); selectedProgramme = nil } label: { Label("Watch live", systemImage: "play.fill").frame(maxWidth: .infinity, minHeight: 46).contentShape(Rectangle()) }
                        .font(.headline).foregroundStyle(.black)
                        .background(AppleAccessTheme.accent, in: Capsule())
                        .buttonStyle(.plain).accessibilityIdentifier("guide.watchLive")
                    if let replay = wrapper.viewModel.resolveCatchupUrl(channel: selection.channel, programme: selection.programme) {
                        Button { pendingPlayback = (selection.channel, replay); selectedProgramme = nil } label: { Label("Replay from start", systemImage: "backward.end.fill").frame(maxWidth: .infinity) }
                            .buttonStyle(.bordered).accessibilityIdentifier("guide.replay")
                    }
                    let favorite = wrapper.state.guideChannels.first { $0.channel.appleBrowseID == selection.channel.appleBrowseID }?.channel ?? selection.channel
                    Button { wrapper.toggleFavorite(favorite) } label: {
                        AppleUILabel(favorite.isFavorite ? "Remove favorite" : "Add favorite", systemImage: favorite.isFavorite ? "star.fill" : "star")
                            .frame(maxWidth: .infinity, minHeight: 44)
                    }
                }.padding(24).frame(maxWidth: .infinity, alignment: .leading)
            }.applePersonalBackground().navigationBarTitleDisplayMode(.inline)
                .toolbar { ToolbarItem(placement: .confirmationAction) { Button("Done") { selectedProgramme = nil }.accessibilityIdentifier("guide.programme.done") } }
        }.presentationDetents([.medium, .large])
    }

    private func play(_ channel: Channel, url: String) {
        onWatch(channel, url)
    }
    private func date(_ epoch: Int64) -> Date { Date(timeIntervalSince1970: Double(epoch) / 1000) }
    private func time(_ epoch: Int64) -> String { date(epoch).formatted(date: .omitted, time: .shortened) }
}

private struct GuideNavigation: View {
    @ObservedObject var position: GuideScrollPosition
    let axis: GuideTimeline
    let refreshing: Bool
    let canRefresh: Bool
    let refresh: () -> Void

    var body: some View {
        let offset = axis.offset(for: position.leading)
        HStack(spacing: 4) {
            Button { position.jump(to: offset - axis.jump, on: axis) } label: { Image(systemName: "chevron.left").frame(width: 44, height: 44) }
                .disabled(offset < 0.5)
                .accessibilityLabel("Earlier programmes").accessibilityIdentifier("guide.earlier")
            Text(axis.date(at: offset), format: .dateTime.weekday().day().month()).font(.subheadline.weight(.semibold))
                .lineLimit(1).minimumScaleFactor(0.75).accessibilityIdentifier("guide.date")
            Spacer(minLength: 0)
            Button { refresh() } label: {
                ZStack {
                    if refreshing {
                        ProgressView().controlSize(.small).accessibilityIdentifier("guide.refreshing")
                    } else { Image(systemName: "arrow.clockwise") }
                }.frame(width: 44, height: 44).contentShape(Rectangle())
            }
            .disabled(!canRefresh)
            .accessibilityLabel("Refresh guide").accessibilityIdentifier("guide.refresh")
            Button { position.showNow() } label: {
                Text("Now").font(.subheadline.bold()).padding(.horizontal, 14).padding(.vertical, 7)
                    .background(AppleAccessTheme.accent.opacity(0.14), in: Capsule())
                    .frame(minHeight: 44)
            }.accessibilityIdentifier("guide.now")
            Button { position.jump(to: offset + axis.jump, on: axis) } label: { Image(systemName: "chevron.right").frame(width: 44, height: 44) }
                .disabled(offset >= axis.maxOffset - 0.5)
                .accessibilityLabel("Later programmes").accessibilityIdentifier("guide.later")
        }
    }
}

private struct GuideProgrammeSelection: Identifiable {
    let id = UUID()
    let channel: Channel
    let programme: EpgProgramme
}

/// Use absolute time throughout. Changing the width or loading an earlier listing
/// must not move the programme being read to a different time.
private struct GuideTimeline {
    let start: Date
    let pointsPerMinute: CGFloat
    let viewport: CGFloat
    let width: CGFloat
    var maxOffset: CGFloat { max(0, width - viewport) }
    var jump: CGFloat { 180 * pointsPerMinute }

    init(bounds: GuideTimelineBounds?, pointsPerMinute: CGFloat, viewport: CGFloat, playback: Bool = false, now: Date = Date()) {
        self.pointsPerMinute = pointsPerMinute
        self.viewport = viewport
        // The playing group may be outside the main screen's in-memory snapshot.
        // Keep the entire allowed range scrollable while individual rows hydrate.
        let first = playback ? now.addingTimeInterval(-7 * 86400) : bounds.map { Date(timeIntervalSince1970: Double($0.startMs) / 1000) } ?? now
        let last = playback ? now.addingTimeInterval(7 * 86400) : bounds.map { Date(timeIntervalSince1970: Double($0.endMs) / 1000) } ?? now
        // Retain the guide's one-week safety limit for malformed provider timestamps.
        let earliest = max(now.addingTimeInterval(-7 * 86400), min(now, first))
        start = Calendar.current.dateInterval(of: .hour, for: earliest)?.start ?? earliest
        let end = min(now.addingTimeInterval(7 * 86400), max(now, last))
        width = max(viewport, ceil(CGFloat(end.timeIntervalSince(start) / 60) * pointsPerMinute))
    }

    func x(_ time: Date) -> CGFloat { CGFloat(time.timeIntervalSince(start) / 60) * pointsPerMinute }
    func date(at x: CGFloat) -> Date { start.addingTimeInterval(Double(x / pointsPerMinute) * 60) }
    func offset(for time: Date) -> CGFloat { min(maxOffset, max(0, x(time))) }

    func ticks(at offset: CGFloat) -> Range<Int> {
        let step = 30 * pointsPerMinute
        return Int(offset / step)..<(Int((offset + viewport) / step) + 1)
    }

    // Display slots are sorted and non-overlapping, including across midnight.
    func visibleSlots(_ slots: [GuideProgrammeSlot], at offset: CGFloat) -> ArraySlice<GuideProgrammeSlot> {
        let left = Int64(date(at: offset).timeIntervalSince1970 * 1000)
        let right = Int64(date(at: offset + viewport).timeIntervalSince1970 * 1000)
        var lower = 0
        var upper = slots.count
        while lower < upper {
            let middle = (lower + upper) / 2
            if slots[middle].endTime <= left { lower = middle + 1 }
            else { upper = middle }
        }
        var end = lower
        while end < slots.count && slots[end].startTime < right { end += 1 }
        return slots[lower..<end]
    }
}

private final class GuideScrollPosition: ObservableObject {
    @Published var leading = Date().addingTimeInterval(-180)
    weak var active: UIScrollView?

    func takeControl(_ scroll: UIScrollView?) {
        guard active !== scroll else { return }
        let previous = active
        active = scroll
        if let previous, previous.isDecelerating {
            previous.setContentOffset(previous.contentOffset, animated: false)
        }
    }

    func jump(to offset: CGFloat, on axis: GuideTimeline) {
        takeControl(nil)
        leading = axis.date(at: min(axis.maxOffset, max(0, offset)))
    }

    func showNow() {
        takeControl(nil)
        leading = Date().addingTimeInterval(-180)
    }
}

/// Native horizontal pans cancel button taps and yield vertical drags to the guide.
/// Every visible lane shares the leading time, leaving the channel column fixed.
private struct GuideTimelineScroll<Content: View>: UIViewControllerRepresentable {
    @ObservedObject var position: GuideScrollPosition
    let axis: GuideTimeline
    @ViewBuilder let content: (CGFloat) -> Content
    func makeCoordinator() -> Coordinator { Coordinator(self) }
    func makeUIViewController(context: Context) -> GuideScrollController<Content> {
        let controller = GuideScrollController(content: content(axis.offset(for: position.leading)), width: axis.width)
        controller.loadViewIfNeeded(); controller.scroll.delegate = context.coordinator
        return controller
    }
    func updateUIViewController(_ controller: GuideScrollController<Content>, context: Context) {
        context.coordinator.parent = self
        let offset = axis.offset(for: position.leading)
        controller.host.rootView = content(offset)
        controller.contentWidth = axis.width
        controller.requestedOffset = offset
        controller.view.layoutIfNeeded()
        controller.applyOffset()
    }
    final class Coordinator: NSObject, UIScrollViewDelegate {
        var parent: GuideTimelineScroll
        init(_ parent: GuideTimelineScroll) { self.parent = parent }
        func scrollViewWillBeginDragging(_ scroll: UIScrollView) {
            parent.position.takeControl(scroll)
        }
        func scrollViewDidScroll(_ scroll: UIScrollView) {
            guard parent.position.active === scroll, scroll.isDragging || scroll.isDecelerating else { return }
            let value = min(max(0, scroll.contentOffset.x), parent.axis.maxOffset)
            if abs(parent.axis.offset(for: parent.position.leading) - value) > 0.25 {
                parent.position.leading = parent.axis.date(at: value)
            }
        }
    }
}

private final class GuideScrollController<Content: View>: UIViewController {
    let scroll = UIScrollView()
    let host: UIHostingController<Content>
    private var widthConstraint: NSLayoutConstraint?
    var contentWidth: CGFloat {
        didSet {
            if oldValue != contentWidth { widthConstraint?.constant = contentWidth }
        }
    }
    var requestedOffset: CGFloat = 0
    init(content: Content, width: CGFloat) {
        host = UIHostingController(rootView: content); contentWidth = width
        super.init(nibName: nil, bundle: nil)
    }
    required init?(coder: NSCoder) { fatalError("init(coder:) is not used") }
    override func viewDidLayoutSubviews() { super.viewDidLayoutSubviews(); applyOffset() }
    func applyOffset() {
        guard scroll.bounds.width > 0, !scroll.isDragging, !scroll.isDecelerating else { return }
        let target = min(max(0, requestedOffset), max(0, contentWidth - scroll.bounds.width))
        if abs(scroll.contentOffset.x - target) > 0.5 { scroll.setContentOffset(CGPoint(x: target, y: 0), animated: false) }
    }
    override func viewDidLoad() {
        super.viewDidLoad()
        view.backgroundColor = .clear; scroll.backgroundColor = .clear; host.view.backgroundColor = .clear
        scroll.showsHorizontalScrollIndicator = false; scroll.alwaysBounceVertical = false
        scroll.isDirectionalLockEnabled = true; scroll.canCancelContentTouches = true
        view.addSubview(scroll); addChild(host); scroll.addSubview(host.view); host.didMove(toParent: self)
        scroll.translatesAutoresizingMaskIntoConstraints = false; host.view.translatesAutoresizingMaskIntoConstraints = false
        let width = host.view.widthAnchor.constraint(equalToConstant: contentWidth)
        widthConstraint = width
        NSLayoutConstraint.activate([
            scroll.leadingAnchor.constraint(equalTo: view.leadingAnchor), scroll.trailingAnchor.constraint(equalTo: view.trailingAnchor),
            scroll.topAnchor.constraint(equalTo: view.topAnchor), scroll.bottomAnchor.constraint(equalTo: view.bottomAnchor),
            host.view.leadingAnchor.constraint(equalTo: scroll.contentLayoutGuide.leadingAnchor), host.view.trailingAnchor.constraint(equalTo: scroll.contentLayoutGuide.trailingAnchor),
            host.view.topAnchor.constraint(equalTo: scroll.contentLayoutGuide.topAnchor), host.view.bottomAnchor.constraint(equalTo: scroll.contentLayoutGuide.bottomAnchor),
            width, host.view.heightAnchor.constraint(equalTo: scroll.frameLayoutGuide.heightAnchor)
        ])
    }
}

private struct PlaybackGuideLane<Content: View>: View {
    let value: EnrichedChannel
    @ObservedObject var wrapper: ChannelsViewModelWrapper
    let tick: Date
    let active: Bool
    var content: ([GuideProgrammeSlot], Bool) -> Content
    @State private var resolved: [GuideProgrammeSlot]?
    private var key: String {
        [value.channel.appleBrowseID, String(active), String(wrapper.isRefreshingGuide),
         String(Int(tick.timeIntervalSince1970 / 300))].joined(separator: "|")
    }
    var body: some View {
        content(resolved ?? wrapper.viewModel.guideProgrammeSlotsForChannel(channel: value.channel), resolved == nil)
            .task(id: key) {
                guard active else { return }
                let items = try? await wrapper.viewModel.playbackSlots(channel: value.channel)
                if !Task.isCancelled { resolved = items ?? [] }
            }
    }
}
