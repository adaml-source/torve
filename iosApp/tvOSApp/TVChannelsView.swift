import SwiftUI
import shared

/// Lists scroll around focus, with the first and last rows clamped to the content edges.
struct TVChannelsView: View {
    let rows: [TVRow]
    let groups: [String]
    let playlists: [TVRow]
    let countryByGroup: [String: String]
    let selectedCountry: String?
    let selectedGroup: String?
    let selectedPlaylist: String?
    let mode: String
    let busy: Bool
    let guideRevision: Int64
    let guideStart: Int64?
    let guideEnd: Int64?
    let error: String?
    let presenter: AppleTvPresenter
    let focus: FocusState<String?>.Binding
    let manage: () -> Void
    let add: () -> Void
    let backToMenu: () -> Void
    let play: (String) -> Void
    @State private var groupsVisible = true
    @State private var query = ""
    @State private var schedule = TVScheduleCache()
    @State private var start: Int64?
    @State private var cursor: Int64?
    @State private var lastRow: String?
    @State private var exitingLane = false
    @State private var restoringLane = false
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @State private var selectedProgramme: TVGuideSelection?
    @State private var savedFocus: String?
    @State private var filterChoice = "ALL"
    private var countryCodes: [String] { Array(Set(countryByGroup.values.filter { !$0.isEmpty })).sorted { ChannelCountry.label($0) < ChannelCountry.label($1) } }
    private var visibleGroups: [String] { groups.filter { selectedCountry == nil || countryByGroup[$0] == selectedCountry } }
    private var allGroups: [String] { ["Favorites", "Recent", "All channels"] + visibleGroups }
    private var channelFocus: String? {
        guard let id = focus.wrappedValue else { return nil }
        if id.hasPrefix("lane_") { return String(id.dropFirst(5)) }
        guard id.hasPrefix("channel_"), !id.hasPrefix("channel_group_") else { return nil }
        return String(id.dropFirst(8))
    }
    private func shows(_ row: TVRow) -> [TVProgramme] {
        schedule.entries(row, revision: guideRevision, presenter: presenter)
    }
    private func preview(_ axis: TVGuideAxis) -> TVGuideSelection? {
        let id = channelFocus ?? lastRow
        guard let row = rows.first(where: { $0.id == id }) ?? rows.first else { return nil }
        let entries = shows(row)
        guard let item = axis.programme(entries) else { return nil }
        return TVGuideSelection(channel: row, programme: item)
    }
    private func groupLabel(_ group: String) -> String {
        let normalized = group.decomposedStringWithCompatibilityMapping
            .replacingOccurrences(of: "(?i)\\b(?:RAW|[1-4][0-9]{3}P)\\b", with: " ", options: .regularExpression)
        var label = normalized.trimmingCharacters(in: CharacterSet(charactersIn: "#*|_-/& "))
        if let code = selectedCountry, let country = Locale(identifier: "en").localizedString(forRegionCode: code), label.lowercased().hasPrefix(country.lowercased()) {
            label = String(label.dropFirst(country.count)).trimmingCharacters(in: CharacterSet(charactersIn: "|:–- "))
        }
        label = label.replacingOccurrences(of: "\\s+", with: " ", options: .regularExpression)
        return label.isEmpty ? group : label
    }

    private var selectedGroupID: String {
        if mode == "favorites" { return "channel_group_0" }
        if mode == "recent" { return "channel_group_1" }
        return "channel_group_\(allGroups.firstIndex(of: selectedGroup ?? "") ?? 2)"
    }

    private var toolbar: some View {
        HStack(spacing: 20) {
            Button("Live") { presenter.channelMode(value: "live") }
                .buttonStyle(TVSettingsButtonStyle(selected: mode != "guide", expanded: false))
                .focused(focus, equals: "channels_live").accessibilityIdentifier("channels.live")
            Button("Guide") {
                if mode == "guide", let row = rows.first(where: { $0.id == lastRow }) ?? rows.first {
                    focus.wrappedValue = "lane_\(row.id)"
                } else { presenter.channelMode(value: "guide") }
            }
                .buttonStyle(TVSettingsButtonStyle(selected: mode == "guide", expanded: false))
                .focused(focus, equals: "channels_guide").accessibilityIdentifier("channels.guide")
            TVTextEntryControl(title: "Search channels", text: $query, search: true)
                .focused(focus, equals: "channels_search")
                .accessibilityIdentifier("channels.search")
                .onChange(of: query) { _, value in presenter.channelSearch(value: value) }
            TVChoicePicker(title: "Filter channels", identifier: "channels_filter",
                selection: Binding(get: { filterChoice }, set: { choice in
                    filterChoice = choice
                    if choice.hasPrefix("sort:") { presenter.sortChannels(value: String(choice.dropFirst(5))) }
                    else { presenter.qualityChannel(value: choice) }
                }), options: [TVChoiceOption(id: "ALL", label: "All qualities"),
                    TVChoiceOption(id: "HD", label: "HD"), TVChoiceOption(id: "FHD", label: "Full HD"),
                    TVChoiceOption(id: "UHD", label: "4K"), TVChoiceOption(id: "sort:DEFAULT", label: "Playlist order"),
                    TVChoiceOption(id: "sort:NAME_AZ", label: "A–Z"), TVChoiceOption(id: "sort:NAME_ZA", label: "Z–A")],
                icon: "line.3.horizontal.decrease", focusBinding: focus)
            Button { groupsVisible.toggle(); if groupsVisible { focus.wrappedValue = selectedGroupID } } label: { Label("Groups", systemImage: "sidebar.left") }.focused(focus, equals: "channels_groups")
            TVChoicePicker(title: "Manage channels", identifier: "channels_manage",
                selection: Binding(get: { selectedPlaylist ?? "" }, set: { choice in
                    switch choice {
                    case "action:add": DispatchQueue.main.asyncAfter(deadline: .now() + 0.3, execute: add)
                    case "action:refresh": presenter.refresh()
                    case "action:manage": DispatchQueue.main.asyncAfter(deadline: .now() + 0.3, execute: manage)
                    default: presenter.playlist(id: choice)
                    }
                }), options: playlists.map { TVChoiceOption(id: $0.id, label: $0.title) } + [
                    TVChoiceOption(id: "action:add", label: "Add playlist"),
                    TVChoiceOption(id: "action:refresh", label: "Refresh playlist & guide"),
                    TVChoiceOption(id: "action:manage", label: "Manage channels")],
                icon: "slider.horizontal.3", focusBinding: focus)
            if busy && rows.isEmpty { ProgressView() }
        }
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 18) {
            toolbar
            if let error {
                HStack(spacing: 24) { AppleUILabel(error, systemImage: "exclamationmark.circle"); Button("Retry") { presenter.refresh() } }.font(AppleTypography.callout).foregroundStyle(.secondary)
            }
            HStack(alignment: .top, spacing: 32) {
                if groupsVisible {
                    VStack(alignment: .leading, spacing: 12) {
                        TVChoicePicker(title: "Country", identifier: "channels_country",
                            selection: Binding(get: { selectedCountry ?? "" }, set: { presenter.country(value: $0) }),
                            options: [TVChoiceOption(id: "", label: "All countries")] + countryCodes.map { TVChoiceOption(id: $0, label: ChannelCountry.label($0)) },
                            focusBinding: focus, settingsRow: true, valueOnly: true)
                        groupList
                    }.frame(width: 300).transition(.move(edge: .leading).combined(with: .opacity))
                }
                VStack(alignment: .leading, spacing: 0) {
                    if rows.isEmpty && !busy {
                        VStack(alignment: .leading, spacing: 24) {
                            AppleUIText(playlists.isEmpty ? "Add your channels" : "No channels in this view").font(AppleTypography.title2.bold())
                            AppleUIText(playlists.isEmpty ? "Connect an M3U or Xtream playlist to watch live TV and browse its guide." : "Choose another group, clear the search or change the quality filter.").font(AppleTypography.callout).foregroundStyle(.secondary)
                            if playlists.isEmpty { Button("Add playlist", action: add).focused(focus, equals: "channels_add") }
                        }.padding(32)
                    } else {
                        TimelineView(.periodic(from: .now, by: 30)) { tick in
                            let axis = TVGuideAxis(now: Int64(tick.date.timeIntervalSince1970 * 1000),
                                                   first: guideStart, last: guideEnd, anchor: start, selection: cursor)
                            VStack(spacing: 10) {
                                if mode == "guide" { guideControls(axis) }
                                channelList(axis)
                            }
                        }
                    }
                }.frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topLeading)
            }
        }
        .animation(reduceMotion ? nil : .easeInOut(duration: 0.2), value: groupsVisible)
        .onChange(of: selectedPlaylist) { _, _ in
            start = nil
            cursor = nil
            lastRow = nil
            selectedProgramme = nil
        }
        .onChange(of: focus.wrappedValue) { previous, current in
            // The focus engine handles Left before onMoveCommand when the channel
            // button is visible. Consume that move in the timeline while browsing.
            if restoringLane {
                if current?.hasPrefix("lane_") == true { restoringLane = false }
                return
            }
            defer { exitingLane = false }
            guard !exitingLane, mode == "guide", cursor != nil,
                  let id = channelFocus, previous == "lane_\(id)", current == "channel_\(id)",
                  let row = rows.first(where: { $0.id == id }) else { return }
            let axis = TVGuideAxis(now: Int64(Date().timeIntervalSince1970 * 1000),
                                   first: guideStart, last: guideEnd, anchor: start, selection: cursor)
            if let target = axis.move(in: shows(row), forward: false) {
                cursor = target.time
                start = target.start
                restoringLane = true
                focus.wrappedValue = previous
            }
        }
        .onChange(of: guideRevision) { _, _ in
            guard let id = channelFocus, !rows.contains(where: { $0.id == id }) else { return }
            focus.wrappedValue = rows.first.map { "channel_\($0.id)" } ?? "channels_guide"
        }
        .onMoveCommand { direction in
            let id = focus.wrappedValue ?? ""
            if direction == .right && id.hasPrefix("channel_group_") {
                focus.wrappedValue = rows.first.map { "channel_\($0.id)" }
            } else if direction == .left && id.hasPrefix("channel_") && !id.hasPrefix("channel_group_") {
                groupsVisible = true; focus.wrappedValue = selectedGroupID
            }
        }
        .onExitCommand {
            if let id = channelFocus, focus.wrappedValue == "lane_\(id)" {
                exitingLane = true
                focus.wrappedValue = "channel_\(id)"
            }
            else if !(focus.wrappedValue?.hasPrefix("channels_") ?? false) { focus.wrappedValue = mode == "guide" ? "channels_guide" : "channels_live" }
            else { backToMenu() }
        }
        .fullScreenCover(item: $selectedProgramme, onDismiss: { DispatchQueue.main.asyncAfter(deadline: .now() + 0.2) { focus.wrappedValue = savedFocus } }) { selection in
            VStack(alignment: .leading, spacing: 24) {
                Text(selection.programme.title).font(AppleTypography.title.bold())
                Text(selection.channel.title).foregroundStyle(.secondary)
                Text("\(clock(selection.programme.start)) – \(clock(selection.programme.end))").monospacedDigit()
                ScrollView {
                    Text(selection.programme.description).font(AppleTypography.body).frame(maxWidth: .infinity, alignment: .leading)
                }.frame(maxHeight: 300)
                HStack(spacing: 24) {
                    Button("Watch live") { selectedProgramme = nil; play(selection.channel.id) }
                    if selection.programme.replay { Button("Replay from start") { selectedProgramme = nil; presenter.replay(channelId: selection.channel.id, start: selection.programme.start) } }
                    Button("Close") { selectedProgramme = nil }
                }
            }.padding(48).frame(width: 1100).frame(maxWidth: .infinity, maxHeight: .infinity)
                .background(AppleAccessTheme.background).buttonStyle(TVSettingsButtonStyle(expanded: false))
                .onExitCommand { selectedProgramme = nil }
        }
    }
    private var groupList: some View {
        ScrollViewReader { scroll in
            ScrollView {
                LazyVStack(alignment: .leading, spacing: 12) {
                    ForEach(Array(allGroups.enumerated()), id: \.offset) { index, group in
                        Button {
                            if index < 2 { presenter.channelMode(value: index == 0 ? "favorites" : "recent") }
                            else { presenter.channelMode(value: mode == "guide" ? "guide" : "live"); presenter.group(value: index == 2 ? "" : group) }
                        } label: {
                            Text(index < 3 ? group : groupLabel(group)).font(AppleTypography.body.weight(.medium)).lineLimit(2)
                        }.buttonStyle(TVSettingsButtonStyle(selected: selectedGroup == group || index == 0 && mode == "favorites" || index == 1 && mode == "recent" || index == 2 && selectedGroup == nil && ["live", "guide"].contains(mode), verticalPadding: 10))
                            .frame(maxWidth: .infinity, alignment: .leading).focused(focus, equals: "channel_group_\(index)").id("channel_group_\(index)")
                            .contextMenu { if index > 2 { Button("Hide group") { presenter.hideGroup(name: group) } } }
                    }
                }.padding(.horizontal, 12).padding(.vertical, 16)
            }.scrollIndicators(.hidden).onChange(of: focus.wrappedValue) { _, id in
                guard let id, id.hasPrefix("channel_group_"), let index = Int(id.dropFirst("channel_group_".count)) else { return }
                withAnimation(.easeOut(duration: 0.15)) { scroll.scrollTo(id, anchor: index == 0 ? .top : index == allGroups.count - 1 ? .bottom : .center) }
            }
        }
    }
    private func guideControls(_ axis: TVGuideAxis) -> some View {
        HStack(spacing: 16) {
            VStack(alignment: .leading, spacing: 4) {
                if let selection = preview(axis) {
                    Text(selection.programme.title).font(AppleTypography.body.bold()).lineLimit(1)
                    Text("\(selection.channel.title) · \(clock(selection.programme.start)) – \(clock(selection.programme.end))")
                        .font(AppleTypography.caption).foregroundStyle(AppleAccessTheme.muted).lineLimit(1)
                    if selection.programme.replay {
                        Label("Replay available", systemImage: "gobackward").font(AppleTypography.caption)
                    }
                } else {
                    Text(busy ? "Loading guide…" : "Programme information unavailable")
                        .font(AppleTypography.callout).foregroundStyle(AppleAccessTheme.muted)
                }
            }.frame(maxWidth: .infinity, alignment: .leading)
                .accessibilityIdentifier("channels.guide.preview")
            Button { presenter.refreshGuide() } label: { Image(systemName: "arrow.clockwise") }
                .accessibilityLabel("Refresh guide").focused(focus, equals: "channels_refresh")
                .disabled(busy || selectedPlaylist == nil)
            Button { jump(-1, axis) } label: { Image(systemName: "chevron.left") }
                .accessibilityLabel("Earlier programmes").focused(focus, equals: "channels_earlier")
                .disabled(axis.start <= axis.lower)
            Button("Now") { start = nil; cursor = nil }
                .focused(focus, equals: "channels_now").accessibilityIdentifier("guide.now")
            Button { jump(1, axis) } label: { Image(systemName: "chevron.right") }
                .accessibilityLabel("Later programmes").focused(focus, equals: "channels_later")
                .disabled(axis.start >= axis.upper)
        }.buttonStyle(AppleAccessButtonStyle(compact: true)).frame(height: 90)
    }

    private func jump(_ direction: Int64, _ axis: TVGuideAxis) {
        let target = axis.clamp(axis.start + direction * TVGuideAxis.span)
        start = target
        cursor = target
    }

    private func channelList(_ axis: TVGuideAxis) -> some View {
        GeometryReader { geometry in
            let guide = mode == "guide"
            let column: CGFloat = guide ? 328 : geometry.size.width - 24
            let lane = max(360, geometry.size.width - column - 44)
            ScrollViewReader { scroll in
                VStack(spacing: 4) {
                    if guide {
                        HStack(spacing: 20) {
                            Text(axis.date(axis.time), format: .dateTime.weekday().day().month())
                                .font(AppleTypography.callout.weight(.semibold))
                                .frame(width: column, alignment: .leading)
                                .accessibilityIdentifier("guide.date")
                            timeline(axis, width: lane)
                        }.padding(.horizontal, 12)
                    }
                    ScrollView {
                        LazyVStack(spacing: 9) {
                            ForEach(rows) { row in
                                channelRow(row, axis: axis, column: column, lane: lane)
                                    .id("channel_\(row.id)")
                            }
                        }.padding(.horizontal, 12).padding(.vertical, 10)
                    }.scrollIndicators(.hidden)
                    .onChange(of: channelFocus) { _, id in
                        guard let id, let index = rows.firstIndex(where: { $0.id == id }) else { return }
                        lastRow = id
                        withAnimation(reduceMotion ? nil : .easeOut(duration: 0.15)) {
                            scroll.scrollTo("channel_\(id)", anchor: index == 0 ? .top : index == rows.count - 1 ? .bottom : .center)
                        }
                    }
                }
            }
        }
    }

    private func channelRow(_ row: TVRow, axis: TVGuideAxis, column: CGFloat, lane: CGFloat) -> some View {
        let entries = shows(row)
        let guide = mode == "guide"
        let active = focus.wrappedValue == "channel_\(row.id)"
        let current = entries.first { $0.left <= axis.now && $0.right > axis.now }
        let name = TVChannelLabel(row.title, country: selectedCountry ?? selectedGroup.flatMap { countryByGroup[$0] })
        return HStack(spacing: 20) {
            Button { savedFocus = "channel_\(row.id)"; play(row.id) } label: {
                HStack(spacing: 14) {
                    AppleCachedImage(url: row.artwork.flatMap(URL.init(string:))) { phase in
                        if case .success(let image) = phase { image.resizable().scaledToFit() }
                        else {
                            Text(name.initials).font(.system(size: 21, weight: .bold)).foregroundStyle(AppleAccessTheme.accent)
                                .frame(width: 56, height: 50).background(AppleAccessTheme.accent.opacity(0.12), in: RoundedRectangle(cornerRadius: 10))
                        }
                    }.frame(width: 56, height: 52)
                    VStack(alignment: .leading, spacing: 3) {
                        Text(name.title).font(AppleTypography.callout.weight(.semibold)).lineLimit(guide && name.quality == nil ? 2 : 1)
                            .minimumScaleFactor(0.8)
                        if let quality = name.quality {
                            Text(quality).font(.system(size: 19, weight: .medium)).foregroundStyle(AppleAccessTheme.muted).lineLimit(1)
                        }
                    }.frame(maxWidth: .infinity, alignment: .leading)
                    if row.favorite { Image(systemName: "star.fill").font(AppleTypography.caption).foregroundStyle(AppleAccessTheme.accent) }
                    if !guide {
                        if let current {
                            VStack(alignment: .leading, spacing: 6) {
                                Text(current.title).font(AppleTypography.callout.weight(.medium)).lineLimit(1)
                                HStack(spacing: 14) {
                                    Text("\(clock(current.start)) – \(clock(current.end))").monospacedDigit()
                                        .font(AppleTypography.caption).foregroundStyle(AppleAccessTheme.muted)
                                    ProgressView(value: Double(axis.now - current.left) / Double(current.right - current.left))
                                        .tint(AppleAccessTheme.accent).frame(maxWidth: 180)
                                }
                            }.frame(width: column * 0.48, alignment: .leading)
                        } else if entries.isEmpty && !row.subtitle.isEmpty {
                            Text(row.subtitle).font(AppleTypography.callout).foregroundStyle(AppleAccessTheme.muted).lineLimit(1)
                        }
                        Image(systemName: "play.fill").font(AppleTypography.caption).foregroundStyle(AppleAccessTheme.accent)
                    }
                }.padding(.horizontal, 14).frame(width: column, height: guide ? 82 : 94, alignment: .leading)
                    .background(AppleAccessTheme.accent.opacity(active ? 0.17 : 0), in: RoundedRectangle(cornerRadius: 14))
                    .overlay(RoundedRectangle(cornerRadius: 14).strokeBorder(active ? AppleAccessTheme.accent : .clear, lineWidth: 3))
                    .contentShape(Rectangle())
            }.buttonStyle(TVGuideButtonStyle()).focused(focus, equals: "channel_\(row.id)")
                .accessibilityLabel("Watch \(row.title) live")
                .accessibilityValue(guide ? "" : current?.title ?? row.subtitle)
                .contextMenu {
                    Button(row.favorite ? "Remove favorite" : "Add favorite") { presenter.favoriteChannel(id: row.id) }
                    Button("Hide channel") { presenter.hideChannel(id: row.id) }
                }
            if guide {
                programmeLane(row, entries: entries, axis: axis, width: lane)
            }
        }
    }

    private func timeline(_ axis: TVGuideAxis, width: CGFloat) -> some View {
        let x = axis.x(axis.now, width)
        let showsNow = x >= 0 && x < width
        let badgeWidth: CGFloat = 142
        let badgeX = min(max(0, x - badgeWidth / 2), width - badgeWidth)
        return ZStack(alignment: .leading) {
            ForEach(0..<6, id: \.self) { index in
                let tick = axis.firstTick + Int64(index) * TVGuideAxis.step
                let tickX = axis.x(tick, width)
                if tickX + 112 < width && (!showsNow || tickX + 116 < badgeX || tickX > badgeX + badgeWidth + 8) {
                    Text(clock(tick))
                        .font(AppleTypography.caption).monospacedDigit().foregroundStyle(AppleAccessTheme.muted)
                        .lineLimit(1).minimumScaleFactor(0.75).frame(width: 120, alignment: .leading).offset(x: tickX + 4)
                }
            }
            if showsNow {
                Text(clock(axis.now)).font(AppleTypography.caption.bold()).monospacedDigit()
                    .frame(width: badgeWidth, height: 38).background(AppleAccessTheme.accent, in: Capsule())
                    .foregroundStyle(.black).offset(x: badgeX).accessibilityIdentifier("guide.currentTime")
            }
        }.frame(width: width, height: 44, alignment: .leading)
    }

    // Keep a stable native focus target per channel. Moving the time window never
    // removes the focused view, even on a station with a gap in its schedule.
    private func programmeLane(_ row: TVRow, entries: [TVProgramme], axis: TVGuideAxis, width: CGFloat) -> some View {
        let focused = focus.wrappedValue == "lane_\(row.id)"
        let selected = axis.programme(entries)
        let visible = entries.filter { $0.right > axis.start && $0.left < axis.end }
        return Button {
            if let selected {
                savedFocus = "lane_\(row.id)"
                selectedProgramme = TVGuideSelection(channel: row, programme: selected)
            } else { play(row.id) }
        } label: {
            ZStack(alignment: .leading) {
                if visible.isEmpty {
                    Text("—").foregroundStyle(AppleAccessTheme.muted).padding(.leading, 14)
                }
                ForEach(visible) { programme in
                    let left = max(0, axis.x(programme.left, width))
                    let right = min(width, axis.x(programme.right, width))
                    programmeCell(programme, width: max(2, right - left - 6),
                                  selected: focused && programme.id == selected?.id,
                                  airing: programme.left <= axis.now && axis.now < programme.right)
                        .offset(x: left + 3)
                }
                if axis.now >= axis.start && axis.now < axis.end {
                    Capsule().fill(AppleAccessTheme.accent).frame(width: 4, height: 9)
                        .offset(x: axis.x(axis.now, width), y: 38).accessibilityHidden(true)
                }
            }.frame(width: width, height: 82, alignment: .leading)
                .overlay(RoundedRectangle(cornerRadius: 12).strokeBorder(focused && selected == nil ? AppleAccessTheme.accent : .clear, lineWidth: 3))
                .contentShape(Rectangle())
        }.buttonStyle(TVGuideButtonStyle()).focused(focus, equals: "lane_\(row.id)")
            .accessibilityLabel(selected.map { "\($0.title), \(clock($0.start)) – \(clock($0.end)), \(row.title)" } ?? row.title)
            .accessibilityValue(selected.map { $0.left <= axis.now && axis.now < $0.right ? "Airing now" : "" } ?? "Watch live")
            .onMoveCommand { direction in
                switch direction {
                case .right:
                    if let target = axis.move(in: entries, forward: true) {
                        cursor = target.time
                        start = target.start
                    }
                case .up, .down:
                    guard let index = rows.firstIndex(where: { $0.id == row.id }) else { return }
                    let next = index + (direction == .down ? 1 : -1)
                    if rows.indices.contains(next) { focus.wrappedValue = "lane_\(rows[next].id)" }
                    else if next < 0 { focus.wrappedValue = "channels_now" }
                default: break
                }
            }
    }

    private func programmeCell(_ item: TVProgramme, width: CGFloat, selected: Bool, airing: Bool) -> some View {
        VStack(alignment: .leading, spacing: 3) {
            if width > 64 {
                Text(item.title).font(AppleTypography.caption.weight(.semibold))
                    .lineLimit(width >= 190 ? 1 : 2).minimumScaleFactor(0.85)
                if width >= 190 {
                    Text(width >= 280 ? "\(clock(item.start)) – \(clock(item.end))" : clock(item.start))
                        .font(.system(size: 19)).monospacedDigit().opacity(0.8).lineLimit(1)
                }
            }
        }.foregroundStyle(selected ? .black : airing ? AppleAccessTheme.accent : AppleAccessTheme.text)
            .padding(.horizontal, width > 64 ? 12 : 0).frame(width: width, height: 80, alignment: .leading)
            .background(selected ? AppleAccessTheme.accent : airing ? AppleAccessTheme.accent.opacity(0.15) : Color.primary.opacity(0.07),
                        in: RoundedRectangle(cornerRadius: 12))
            .clipped()
    }

    private func clock(_ ms: Int64) -> String {
        Date(timeIntervalSince1970: Double(ms) / 1000).formatted(date: .omitted, time: .shortened)
    }
}

private struct TVGuideButtonStyle: ButtonStyle {
    func makeBody(configuration: Configuration) -> some View {
        configuration.label.opacity(configuration.isPressed ? 0.8 : 1).focusEffectDisabled()
    }
}

private struct TVGuideSelection: Identifiable {
    let id = UUID()
    let channel: TVRow
    let programme: TVProgramme
}

private extension TVProgramme {
    var left: Int64 { displayStart ?? start }
    var right: Int64 { displayEnd ?? end }
}

private final class TVScheduleCache {
    private final class Entry: NSObject {
        let items: [TVProgramme]
        init(_ items: [TVProgramme]) { self.items = items }
    }
    private let cache = NSCache<NSString, Entry>()
    private var revision: Int64?
    init() { cache.countLimit = 64 }

    func entries(_ row: TVRow, revision: Int64, presenter: AppleTvPresenter) -> [TVProgramme] {
        if self.revision != revision {
            cache.removeAllObjects()
            self.revision = revision
        }
        let key = row.id as NSString
        if let hit = cache.object(forKey: key) { return hit.items }
        let entries = presenter.tvSchedule(channelId: row.id, revision: revision).map {
            TVProgramme(id: $0.id, title: $0.title, start: $0.start, end: $0.end,
                        description: $0.description_, replay: $0.replay, displayStart: $0.displayStart, displayEnd: $0.displayEnd)
        }
        cache.setObject(Entry(entries), forKey: key)
        return entries
    }
}

private struct TVChannelLabel {
    let title: String
    let quality: String?
    var initials: String { String(title.split(separator: " ").prefix(2).compactMap(\.first)).uppercased() }

    init(_ raw: String, country: String?) {
        var label = raw.precomposedStringWithCompatibilityMapping.trimmingCharacters(in: .whitespaces)
        if let country, country.count == 2, label.prefix(2).uppercased() == country.uppercased(),
           let first = label.dropFirst(2).first, ":|".contains(first) {
            label = String(label.dropFirst(3)).trimmingCharacters(in: .whitespaces)
        }
        let parts = label.split(separator: " ")
        var boundary = parts.endIndex
        while boundary > 1 {
            let tag = parts[boundary - 1].uppercased()
            if ["SD","HD","FHD","UHD","4K","8K","RAW","720P","1080P","2160P","3840P","(720P)","(1080P)"].contains(tag) {
                boundary -= 1
            } else if boundary > 2 && tag == "BIT)" && parts[boundary - 2].uppercased() == "(LOW" {
                boundary -= 2
            } else { break }
        }
        title = boundary > 0 ? parts[..<boundary].joined(separator: " ") : raw
        quality = boundary < parts.count ? parts[boundary...].joined(separator: " ") : nil
    }
}

private struct TVGuideAxis {
    static let step: Int64 = 1_800_000
    static let span = 6 * step
    let now: Int64
    let lower: Int64
    let upper: Int64
    let start: Int64
    let time: Int64
    var end: Int64 { start + Self.span }
    var firstTick: Int64 { (start + Self.step - 1) / Self.step * Self.step }
    func clamp(_ value: Int64) -> Int64 { min(upper, max(lower, value)) }
    func date(_ ms: Int64) -> Date { Date(timeIntervalSince1970: Double(ms) / 1000) }
    func x(_ ms: Int64, _ width: CGFloat) -> CGFloat { CGFloat(ms - start) / CGFloat(Self.span) * width }

    init(now: Int64, first: Int64?, last: Int64?, anchor: Int64?, selection: Int64?) {
        self.now = now
        let week: Int64 = 7 * 86_400_000
        lower = max(now - week, min(now, first ?? now)) / Self.step * Self.step
        upper = max(lower, min(now + week, max(now, last ?? now)) - Self.span)
        start = min(upper, max(lower, anchor ?? now / Self.step * Self.step))
        time = min(start + Self.span - 1, max(start, selection ?? now))
    }

    func programme(_ entries: [TVProgramme]) -> TVProgramme? {
        entries.first { $0.right > time && $0.left < end } ??
            entries.last { $0.left < end && $0.right > start }
    }

    func move(in entries: [TVProgramme], forward: Bool) -> (time: Int64, start: Int64)? {
        let current = programme(entries)
        let next = forward ? entries.first { $0.left >= (current?.right ?? end) } :
            entries.last { $0.right <= (current?.left ?? start) }
        // Traverse a long broadcast and genuine gaps without trapping focus on this channel.
        if forward, let current, current.right > end, start < upper {
            let target = clamp(min(end, current.right - Self.step))
            return (target, target)
        }
        if !forward, let current, current.left < start, start > lower, current.right - current.left > Self.span {
            let target = clamp(max(start - Self.span, current.left))
            return (target, target)
        }
        guard let next else {
            let target = clamp(start + (forward ? Self.span : -Self.span))
            return target == start ? nil : (target, target)
        }
        var anchor = start
        if next.left < start || next.left >= end || (forward && next.right > end) {
            // Slide by the newly exposed duration, preserving familiar neighbouring cells.
            let leading = next.left / Self.step * Self.step
            let trailing = (next.right + Self.step - 1) / Self.step * Self.step - Self.span
            anchor = forward ? min(leading, trailing) : leading
        }
        let target = clamp(anchor)
        guard next.right > target && next.left < target + Self.span else { return nil }
        return (max(target, next.left), target)
    }
}
