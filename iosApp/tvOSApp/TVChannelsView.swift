import SwiftUI
import shared
import VLCKit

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
    let editableGroups: [String]
    let hiddenGroups: Set<String>
    let counts: [String: Int]
    let adult: Bool
    let quality: String
    let events: String
    let sort: String
    let loadingGuide: Bool
    let suspended: Bool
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

    @State private var guide = false
    @State private var query = ""
    @State private var schedule = TVScheduleCache()
    @State private var start: Int64?
    @State private var cursor: Int64?
    @State private var lastRow: String?
    @State private var restoreGroup = false
    @State private var returnTo: String?
    @State private var panel: LivePanel?
    @State private var panelParent: LivePanel?
    @State private var option: TVGuideSelection?
    @State private var requestedFocus: String?
    @State private var current = Date()
    @StateObject private var tuner = TVGuideTuner()
    @Environment(\.scenePhase) private var scenePhase
    @AppStorage("tv.live.previews") private var previews = true
    @AppStorage("tv.live.muted") private var muted = false
    private let gold = AppleAccessTheme.accent
    private let secondary = Color(white: 0.70)
    private let base = Color(red: 0.044, green: 0.051, blue: 0.071)
    private var focused: String { focus.wrappedValue ?? "" }
    private var groupFocus: Int? { focused.hasPrefix("channel_group_") ? Int(focused.dropFirst(14)) : nil }
    private var selectedIndex: Int {
        if mode == "favorites" { return 0 }
        if mode == "recent" { return 1 }
        return selectedGroup.flatMap { visibleGroups.firstIndex(of: $0) }.map { $0 + 3 } ?? 2
    }
    private var country: String { selectedCountry.map { ChannelCountry.label($0) } ?? "All countries" }
    private var category: String { groupLabel(allGroups[selectedIndex]) }
    private var activeRow: TVRow? {
        let id = channelFocus ?? lastRow
        return rows.first { $0.id == id } ?? rows.first
    }
    private var axis: TVGuideAxis {
        TVGuideAxis(now: Int64(current.timeIntervalSince1970 * 1000), first: guideStart,
                    last: guideEnd, anchor: start, selection: cursor)
    }
    private var previewID: String? {
        guard guide, previews, !suspended, panel == nil, scenePhase == .active,
              let id = channelFocus, activeRow?.id == id else { return nil }
        return "\(selectedPlaylist ?? ""):\(guideRevision):\(id):\(muted)"
    }

    var body: some View {
        let window = axis
        ZStack(alignment: .trailing) {
            base.ignoresSafeArea()
            VStack(spacing: 0) {
                if guide { banner(window).frame(height: 174) }
                controls(window)
                Rectangle().fill(.white.opacity(0.10)).frame(height: 2)
                HStack(spacing: 16) {
                    if !guide {
                        sidebar.frame(width: 336)
                        Rectangle().fill(.white.opacity(0.16)).frame(width: 2)
                    }
                    channelTable(window)
                }.padding(.top, guide ? 2 : 12)
                footer
            }
            .disabled(panel != nil)
            .accessibilityHidden(panel != nil)
            if let panel {
                Color.black.opacity(0.64).ignoresSafeArea()
                options(panel, window)
            }
        }
        .onExitCommand { goBack() }
        .task {
            while !Task.isCancelled {
                current = Date()
                try? await Task.sleep(for: .seconds(15))
            }
        }
        .task(id: previewID) {
            tuner.stop()
            guard let token = previewID, let id = channelFocus else { return }
            try? await Task.sleep(for: .milliseconds(950))
            guard !Task.isCancelled, token == previewID, AppleFeatureAccess.allowed,
                  let channel = presenter.previewChannel(id: id, revision: guideRevision) else { return }
            let request = AppleViewModels.shared.nativeFeatures().channelPlaybackRequest(channel: channel)
            guard let url = URL(string: request.url) else { return }
            await tuner.tune(url, headers: request.headers, muted: muted)
        }
        .task(id: focused) {
            if let id = channelFocus { lastRow = id; restoreGroup = false }
            guard let index = groupFocus else { return }
            restoreGroup = true
            guard index != selectedIndex else { return }
            try? await Task.sleep(for: .milliseconds(190))
            if !Task.isCancelled, groupFocus == index { select(index) }
        }
        .onChange(of: guide) { _, value in
            if mode != "favorites" && mode != "recent" {
                presenter.channelMode(value: value ? "guide" : "live")
            }
        }
        .onChange(of: query) { _, value in presenter.channelSearch(value: value) }
        .onChange(of: selectedPlaylist) { _, _ in lastRow = nil; start = nil; cursor = nil }
        .onDisappear { tuner.stop() }
        #if DEBUG && targetEnvironment(simulator)
        .task(id: rows.first?.id) {
            let args = ProcessInfo.processInfo.arguments
            guard args.contains("--sample-live-guide"), !rows.isEmpty,
                  let step = args.first(where: { $0.hasPrefix("--review-live=") })?.split(separator: "=").last else { return }
            try? await Task.sleep(for: .seconds(1))
            guard !Task.isCancelled else { return }
            switch step {
            case "filters": open(.filters)
            case "more": open(.more)
            case "guide", "later", "groups", "toolbar":
                guide = true
                toList()
                try? await Task.sleep(for: .seconds(1))
                guard !Task.isCancelled else { return }
                if step == "later", let row = activeRow {
                    for _ in 0..<8 { shift(shows(row), forward: true) }
                } else if step == "groups" || step == "toolbar" {
                    goBack()
                    try? await Task.sleep(for: .milliseconds(500))
                    if step == "toolbar", !Task.isCancelled { goBack() }
                }
            default: toList()
            }
        }
        #endif

    }

    private func select(_ index: Int) {
        guard allGroups.indices.contains(index) else { return }
        if !query.isEmpty { query = "" }
        lastRow = nil
        presenter.channelMode(value: index == 0 ? "favorites" : index == 1 ? "recent" : "live")
        if index >= 2 { presenter.group(value: index == 2 ? "" : allGroups[index]) }
    }

    private func moveFocus(_ target: String) {
        requestedFocus = target
        DispatchQueue.main.async {
            if requestedFocus == target { focus.wrappedValue = target }
        }
    }

    private func toList() {
        if restoreGroup && !guide { moveFocus("channel_group_\(selectedIndex)") }
        else if let row = activeRow { moveFocus("channel_" + row.id) }
        else if !guide { moveFocus("channel_group_\(selectedIndex)") }
    }

    private func goBack() {
        if panel != nil { close(); return }
        if channelFocus != nil {
            guide = false
            restoreGroup = true
            toList()
        } else if groupFocus != nil {
            restoreGroup = true
            moveFocus("channels_groups")
        } else { backToMenu() }
    }

    private func toolbarButton(_ key: String, _ symbol: String?, _ title: String, selected: Bool = false,
                               action: @escaping () -> Void) -> some View {
        let id = "channels_" + key
        let hit = focused == id
        return Button(action: action) {
            HStack(spacing: 9) {
                if let symbol { Image(systemName: symbol).font(.system(size: 23)) }
                Text(LocalizedStringKey(title)).lineLimit(1).minimumScaleFactor(0.72)
                if key == "groups" { Image(systemName: "chevron.down").font(.system(size: 17)) }
            }
            .font(.system(size: 26, weight: .medium))
            .foregroundStyle(hit ? .black : selected ? gold : Color.white.opacity(0.85))
            .padding(.horizontal, 12).frame(height: 58)
            .background(hit ? gold : Color.clear, in: RoundedRectangle(cornerRadius: 10))
            .overlay(alignment: .bottom) {
                if selected && !hit { Capsule().fill(gold).frame(height: 4).padding(.horizontal, 10) }
            }
            .contentShape(Rectangle())
        }.buttonStyle(TVGuideButtonStyle()).focused(focus, equals: id)
            .onMoveCommand { direction in
                if direction == .down { toList() }
                if direction == .up { backToMenu() }
            }
    }

    private func controls(_ window: TVGuideAxis) -> some View {
        HStack(spacing: 8) {
            toolbarButton("groups", "rectangle.split.2x1", guide ? (selectedCountry == nil ? category : "\(country) · \(category)") : country) {
                if guide { guide = false; restoreGroup = true; toList() }
                else { open(.country) }
            }.frame(maxWidth: 350, alignment: .leading)
            toolbarButton("live", "list.bullet", "Channels", selected: !guide) {
                guide = false; restoreGroup = false; toList()
            }
            toolbarButton("guide", "rectangle.split.2x2", "Guide", selected: guide) {
                guide = true; restoreGroup = false; toList()
            }
            if guide {
                Divider().frame(height: 34)
                toolbarButton("now", nil, "Now") { start = nil; cursor = nil; toList() }
                toolbarButton("evening", nil, "Tonight") {
                    let time = Calendar.current.date(bySettingHour: 20, minute: 0, second: 0, of: current) ?? current
                    jump(time, window)
                }
                toolbarButton("date", "calendar", "Date") { open(.date) }
            }
            Spacer(minLength: 0)
            toolbarButton("search", "magnifyingglass", "Search", selected: !query.isEmpty) { open(.search) }
            toolbarButton("filters", "slider.horizontal.3", "Filters", selected: quality != "ALL" || sort != "DEFAULT" || events != "active") { open(.filters) }
            toolbarButton("more", "ellipsis", "More") { open(.more) }
        }.frame(height: 76).focusSection()
    }

    private func jump(_ date: Date, _ window: TVGuideAxis) {
        let value = Int64(date.timeIntervalSince1970 * 1000)
        start = window.clamp(value / TVGuideAxis.step * TVGuideAxis.step)
        cursor = value
        restoreGroup = false
        toList()
    }

    private var sidebar: some View {
        let names = allGroups
        let selected = selectedIndex
        return VStack(alignment: .leading, spacing: 4) {
            Text("Groups").font(.system(size: 24, weight: .medium)).foregroundStyle(secondary)
                .padding(.horizontal, 20).frame(height: 56)
            ScrollViewReader { reader in
                ScrollView {
                    LazyVStack(spacing: 4) {
                        ForEach(names.indices, id: \.self) { i in
                            groupButton(i, name: names[i], selected: selected == i).id("channel_group_\(i)")
                            if i == 2 { Divider().padding(.vertical, 8) }
                        }
                    }.padding(.horizontal, 10)
                }.scrollIndicators(.hidden)
                    .onAppear { reader.scrollTo("channel_group_\(selected)", anchor: .center) }
                    .onChange(of: requestedFocus) { _, id in
                        if let id, id.hasPrefix("channel_group_") { reader.scrollTo(id, anchor: .center) }
                    }
                    .onChange(of: selected) { _, i in
                        if groupFocus == nil { reader.scrollTo("channel_group_\(i)", anchor: .center) }
                    }
            }
        }.background(Color.white.opacity(0.055), in: RoundedRectangle(cornerRadius: 15))
            .focusSection()
    }

    private func groupButton(_ i: Int, name: String, selected: Bool) -> some View {
        let hit = groupFocus == i
        return Button {
            if !selected { select(i) }
            else { restoreGroup = false; toList() }
        } label: {
            HStack(spacing: 10) {
                if i < 3 { Image(systemName: ["star","clock.arrow.circlepath","list.bullet"][i]) }
                Text(groupLabel(name)).font(.system(size: 24, weight: .medium)).lineLimit(1).minimumScaleFactor(0.75)
                Spacer(minLength: 2)
                if let count = counts[name] {
                    Text(count.formatted()).font(.system(size: 20)).foregroundStyle(selected || hit ? gold : secondary)
                }
            }.padding(.horizontal, 16).frame(height: 62)
                .foregroundStyle(selected || hit ? gold : .white)
                .background(selected || hit ? gold.opacity(0.12) : .clear, in: RoundedRectangle(cornerRadius: 11))
                .overlay(alignment: .leading) { if selected { Capsule().fill(gold).frame(width: 5, height: 40) } }
                .overlay { if hit { RoundedRectangle(cornerRadius: 11).strokeBorder(gold, lineWidth: 3) } }
                .contentShape(Rectangle())
        }.buttonStyle(TVGuideButtonStyle()).focused(focus, equals: "channel_group_\(i)")
            .contextMenu { if i >= 3 { Button("Hide group") { presenter.hideGroup(name: name) } } }
            .onMoveCommand { direction in
                if direction == .left || (direction == .up && i == 0) { restoreGroup = true; moveFocus("channels_groups") }
                if direction == .right && selected { restoreGroup = false; toList() }
            }
    }


    private var countryCodes: [String] { Array(Set(countryByGroup.values.filter { !$0.isEmpty })).sorted { ChannelCountry.label($0) < ChannelCountry.label($1) } }
    private var visibleGroups: [String] { groups.filter { selectedCountry == nil || countryByGroup[$0] == selectedCountry } }
    private var allGroups: [String] { ["Favorites", "Recent", "All channels"] + visibleGroups }
    private var channelFocus: String? {
        guard let id = focus.wrappedValue else { return nil }
        guard id.hasPrefix("channel_"), !id.hasPrefix("channel_group_") else { return nil }
        return String(id.dropFirst(8))
    }
    private func shows(_ row: TVRow) -> [TVProgramme] {
        schedule.entries(row, revision: guideRevision, presenter: presenter)
    }
    private func groupLabel(_ group: String) -> String {
        if ["Favorites", "Recent", "All channels"].contains(group) && !visibleGroups.contains(group) {
            let language = ApplePreferencesStore.shared.state.appLanguage.code
            return appleLocalizedString(group == "Recent" ? "Recently watched" : group, language: language)
        }
        let normalized = group.decomposedStringWithCompatibilityMapping
            .replacingOccurrences(of: "(?i)\\b(?:RAW|[1-4][0-9]{3}P)\\b", with: " ", options: .regularExpression)
        var label = normalized.trimmingCharacters(in: CharacterSet(charactersIn: "#*|_-/& "))
        if let code = selectedCountry ?? countryByGroup[group], let country = Locale(identifier: "en").localizedString(forRegionCode: code), label.lowercased().hasPrefix(country.lowercased()) {
            label = String(label.dropFirst(country.count)).trimmingCharacters(in: CharacterSet(charactersIn: "|:–- "))
        }
        label = label.replacingOccurrences(of: "\\s+", with: " ", options: .regularExpression)
        return label.isEmpty ? group : label
    }


    private func shift(_ entries: [TVProgramme], forward: Bool) {
        guard let offset = axis.move(in: entries, forward: forward) else { return }
        cursor = offset.time
        start = offset.start
    }

    private func channelTable(_ window: TVGuideAxis) -> some View {
        GeometryReader { geo in
            let column: CGFloat = guide ? 376 : min(370, geo.size.width * 0.28)
            let lane = max(1, geo.size.width - column)
            let header: CGFloat = guide ? 50 : 64
            let height = max(72, floor((geo.size.height - header) / 7))
            let marker = window.x(window.now, lane)
            VStack(spacing: 0) {
                HStack(spacing: 0) {
                    Text("Channel").padding(.leading, 22).frame(width: column, alignment: .leading)
                    if guide { timeline(window, width: lane) }
                    else {
                        columnLabel("On now", width: lane * 0.59)
                        columnLabel("Up next", width: lane * 0.41)
                    }
                }.font(.system(size: 24, weight: .medium)).foregroundStyle(secondary)
                    .frame(height: header)
                    .background(guide ? Color.clear : Color.white.opacity(0.075), in: RoundedRectangle(cornerRadius: 9))
                if rows.isEmpty { empty }
                else {
                    ScrollViewReader { reader in
                        ScrollView {
                            LazyVStack(spacing: 0) {
                                ForEach(Array(rows.enumerated()), id: \.element.id) { index, row in
                                    stationRow(row, window, index: index, column: column, lane: lane, height: height)
                                        .id("channel_" + row.id)
                                }
                            }
                        }.scrollIndicators(.hidden)
                            .onChange(of: requestedFocus) { _, id in
                                if let id, id.hasPrefix("channel_"), !id.hasPrefix("channel_group_") {
                                    reader.scrollTo(id, anchor: .center)
                                }
                            }
                    }.focusSection()
                }
            }
            .overlay(alignment: .topLeading) {
                if guide, marker >= 0, marker < lane {
                    Capsule().fill(gold.opacity(0.78)).frame(width: 2, height: max(1, geo.size.height - header + 6))
                        .shadow(color: .black, radius: 1).offset(x: column + marker - 1.5, y: header - 6)
                        .allowsHitTesting(false).accessibilityHidden(true)
                }
            }
        }
    }

    private func columnLabel(_ title: LocalizedStringKey, width: CGFloat) -> some View {
        Text(title).padding(.leading, 20).frame(width: width, height: 42, alignment: .leading)
            .overlay(alignment: .leading) { Rectangle().fill(.white.opacity(0.28)).frame(width: 2) }
    }

    private var empty: some View {
        VStack(spacing: 22) {
            if busy { ProgressView(); Text("Loading channels…") }
            else {
                if let error { Text(error).lineLimit(3) }
                else { AppleUIText(playlists.isEmpty ? "Add a channel source" : "No channels match this selection") }
                Button(playlists.isEmpty ? "Add playlist" : error != nil ? "Retry" : "Reset filters") {
                    if playlists.isEmpty { add() }
                    else if error != nil { presenter.refresh() }
                    else { reset() }
                }.focused(focus, equals: "channels_empty")
            }
        }.font(.system(size: 28)).frame(maxWidth: .infinity, maxHeight: .infinity)
    }

    private func stationRow(_ row: TVRow, _ window: TVGuideAxis, index: Int, column: CGFloat, lane: CGFloat, height: CGFloat) -> some View {
        let entries = shows(row)
        let active = channelFocus == row.id
        let live = entries.first { $0.left <= window.now && window.now < $0.right }
        let next = entries.first { $0.left > window.now }
        let target = guide ? window.programme(entries) : live
        let chosen = active && guide ? target?.id : nil
        let tint = index.isMultiple(of: 2)
        return Button {
            if guide, let target, target.id != live?.id {
                option = TVGuideSelection(channel: row, programme: target)
                open(.programme)
            } else { watch(row) }
        } label: {
            HStack(spacing: 0) {
                stationName(row, width: column, ordinal: index + 1).frame(height: height).background(guide ? Color.clear : .white.opacity(0.035))
                if guide { laneView(entries, window, width: lane, height: height, chosen: chosen, active: active) }
                else {
                    nowPlaying(live, window, active: active).frame(width: lane * 0.59, alignment: .leading)
                    VStack(alignment: .leading, spacing: 5) {
                        Text(next?.title ?? "—").font(.system(size: 26)).foregroundStyle(.white.opacity(0.84))
                        if let next { Text(clock(next.left)).font(.system(size: 21)).foregroundStyle(secondary) }
                    }.padding(.horizontal, 20).frame(width: lane * 0.41, height: height, alignment: .leading)
                        .overlay(alignment: .leading) { Rectangle().fill(.white.opacity(0.15)).frame(width: 2) }
                }
            }.frame(width: column + lane, height: height, alignment: .leading).lineLimit(1).clipped()
                .background(active && !guide ? gold.opacity(0.14) : !guide && tint ? .white.opacity(0.037) : Color.clear)
                .overlay(alignment: .bottomLeading) {
                    Rectangle().fill(.white.opacity(0.125)).frame(width: guide ? column - 18 : column + lane, height: 1.5)
                }
                .overlay {
                    if active && (!guide || chosen == nil) { RoundedRectangle(cornerRadius: 14).strokeBorder(gold, lineWidth: 4) }
                }.contentShape(Rectangle()).clipped()
        }.buttonStyle(TVGuideButtonStyle()).focused(focus, equals: "channel_" + row.id)
            .contextMenu {
                Button("Watch live") { watch(row) }
                if let target {
                    Button("Programme details") { option = TVGuideSelection(channel: row, programme: target); open(.programme) }
                    if target.replay { Button("Replay from start") { replay(row, target) } }
                }
                Button(row.favorite ? "Remove favorite" : "Add favorite") { presenter.favoriteChannel(id: row.id) }
                if guide { Button(muted ? "Unmute previews" : "Mute previews") { muted.toggle() } }
                Button("Hide channel") { presenter.hideChannel(id: row.id) }
            }
            .onMoveCommand { direction in
                switch direction {
                case .up where row.id == rows.first?.id: moveFocus(guide ? "channels_guide" : "channels_live")
                case .left, .right:
                    if guide {
                        shift(entries, forward: direction == .right)
                    } else if direction == .left { restoreGroup = true; toList() }
                default: break
                }
            }
    }

    private func stationName(_ row: TVRow, width: CGFloat, ordinal: Int) -> some View {
        let label = TVChannelLabel(row.title, country: selectedCountry ?? selectedGroup.flatMap { countryByGroup[$0] })
        return HStack(spacing: 11) {
            Text(String(row.channelNumber ?? ordinal)).font(.system(size: 20)).monospacedDigit().foregroundStyle(secondary)
                .frame(width: 54, alignment: .trailing).minimumScaleFactor(0.68)
            AppleCachedImage(url: row.artwork.flatMap(URL.init(string:))) { phase in
                if case .success(let image) = phase { image.resizable().scaledToFit() }
                else { Text(label.initials).font(.system(size: 22, weight: .bold)).foregroundStyle(gold) }
            }.padding(4).frame(width: 82, height: 54).background(.white.opacity(0.065), in: RoundedRectangle(cornerRadius: 8))
            VStack(alignment: .leading, spacing: 4) {
                Text(label.title).font(.system(size: 25, weight: .medium)).lineLimit(label.quality == nil ? 2 : 1)
                    .minimumScaleFactor(0.78)
                if let detail = label.quality {
                    Text(detail).font(.system(size: 20)).foregroundStyle(secondary).minimumScaleFactor(0.75)
                }
            }
            if row.favorite { Image(systemName: "star.fill").font(.system(size: 18)).foregroundStyle(gold) }
        }.foregroundStyle(.white).padding(.horizontal, 13).frame(width: width, alignment: .leading)
    }

    private func nowPlaying(_ live: TVProgramme?, _ window: TVGuideAxis, active: Bool) -> some View {
        VStack(alignment: .leading, spacing: 6) {
            HStack(spacing: 10) {
                if active { Image(systemName: "play.fill").font(.system(size: 19)) }
                Text(live?.title ?? (active ? "Watch live" : "—")).font(.system(size: 27, weight: .medium))
            }.foregroundStyle(active ? gold : Color.white)
            if let live {
                HStack(spacing: 16) {
                    Text("\(clock(live.left)) – \(clock(live.right))")
                    GeometryReader { bar in
                        Capsule().fill(.white.opacity(0.17)).overlay(alignment: .leading) {
                            Capsule().fill(active ? gold : secondary)
                                .frame(width: bar.size.width * CGFloat(window.now - live.left) / CGFloat(max(1, live.right - live.left)))
                        }
                    }.frame(width: 136, height: 5)
                    if active { Text("\((live.right - window.now + 59999) / 60000) min left") }
                }.font(.system(size: 20)).foregroundStyle(secondary).minimumScaleFactor(0.8)
            }
        }.padding(.horizontal, 20).frame(maxHeight: .infinity, alignment: .leading)
            .overlay(alignment: .leading) { Rectangle().fill(.white.opacity(0.15)).frame(width: 2) }
    }

    private func laneView(_ entries: [TVProgramme], _ window: TVGuideAxis, width: CGFloat, height: CGFloat, chosen: String?, active: Bool) -> some View {
        let visible = entries.filter { $0.right > window.start && $0.left < window.end }
        return ZStack(alignment: .leading) {
            if visible.isEmpty {
                Text(active ? "Watch live" : "—").font(.system(size: 23)).foregroundStyle(secondary).padding(.leading, 18)
            }
            ForEach(visible) { entry in
                let left = max(0, window.x(entry.left, width))
                let right = min(width, window.x(entry.right, width))
                let selected = chosen == entry.id
                let onAir = entry.left <= window.now && window.now < entry.right
                programmeCell(entry, width: max(2, right - left - 6), height: height - 7, selected: selected, airing: onAir)
                    .overlay(alignment: .bottomLeading) {
                        if onAir {
                            Capsule().fill(selected ? .black.opacity(0.65) : gold).frame(width: max(0, window.x(window.now, width) - left), height: 4)
                        }
                    }.offset(x: left)
            }
        }.frame(width: width, height: height, alignment: .leading).clipped()
    }

    private func programmeCell(_ item: TVProgramme, width: CGFloat, height: CGFloat, selected: Bool, airing: Bool) -> some View {
        HStack(spacing: 9) {
            if selected && width > 165 {
                Image(systemName: airing ? "play.fill" : "info.circle").font(.system(size: 19))
            }
            if width > 42 {
                VStack(alignment: .leading, spacing: 3) {
                    Text(item.title).font(.system(size: 24, weight: selected ? .semibold : .regular))
                    if width > 82 {
                        Text(width > 204 ? "\(clock(item.left)) – \(clock(item.right))" : clock(item.left))
                            .font(.system(size: 20)).opacity(0.76)
                    }
                }
            }
        }.padding(.horizontal, min(14, width * 0.12)).frame(width: width, height: height, alignment: .leading)
            .foregroundStyle(selected ? .black : Color.white.opacity(airing ? 1 : 0.86))
            .background(selected ? gold : .white.opacity(airing ? 0.13 : 0.067), in: RoundedRectangle(cornerRadius: 9))
            .clipped()
    }


    private func banner(_ window: TVGuideAxis) -> some View {
        let row = activeRow
        let entries = row.map(shows) ?? []
        let item = window.programme(entries)
        let onAir = item.map { $0.left <= window.now && window.now < $0.right } ?? true
        let title = row.map { TVChannelLabel($0.title, country: selectedCountry ?? selectedGroup.flatMap { countryByGroup[$0] }).title } ?? category
        return GeometryReader { geo in
            let width = geo.size.width * 0.48
            ZStack(alignment: .leading) {
                if tuner.playing || tuner.connecting {
                    TVPreviewSurface(view: tuner.surface).id(ObjectIdentifier(tuner.surface))
                        .frame(width: width, height: width * 9 / 16)
                        // Bias the crop towards the upper third, where presenters' faces usually sit.
                        .offset(y: width * 0.045)
                        .frame(width: width, height: 244).clipped()
                        .overlay {
                            LinearGradient(stops: [.init(color: base, location: 0), .init(color: .clear, location: 0.38)],
                                           startPoint: .leading, endPoint: .trailing)
                        }.overlay {
                            LinearGradient(stops: [.init(color: base, location: 0.06), .init(color: .clear, location: 0.30),
                                                   .init(color: .clear, location: 0.66), .init(color: base, location: 0.97)],
                                           startPoint: .top, endPoint: .bottom)
                        }.opacity(tuner.playing ? 1 : 0)
                        .offset(x: geo.size.width - width + 82)
                        .animation(.easeInOut(duration: 0.25), value: tuner.playing)
                        .allowsHitTesting(false)
                }
                VStack(alignment: .leading, spacing: 9) {
                    HStack(spacing: 20) {
                        Text(title).foregroundStyle(gold)
                        if let item {
                            Text("\(clock(item.left)) – \(clock(item.right))")
                            if onAir { Text("\((item.right - window.now + 59999) / 60000) min left").foregroundStyle(secondary) }
                            else { Text(window.date(item.left).formatted(.dateTime.weekday().month().day())).foregroundStyle(secondary) }
                        }
                    }.font(.system(size: 24, weight: .medium))
                    Text(item?.title ?? (row == nil ? "Programme guide" : "Watch live"))
                        .font(.system(size: 48, weight: .semibold)).minimumScaleFactor(0.73)
                    if let item, !item.description.isEmpty {
                        Text(item.description).font(.system(size: 25)).foregroundStyle(.white.opacity(0.8)).lineLimit(2)
                    } else if let next = entries.first(where: { $0.left > (item?.left ?? window.time) }) {
                        Text("\(clock(next.left))   \(next.title)").font(.system(size: 25)).foregroundStyle(secondary)
                    }
                }.lineLimit(1).frame(width: geo.size.width * 0.60, alignment: .leading)
                if tuner.playing {
                    HStack(spacing: 8) {
                        Image(systemName: muted ? "speaker.slash.fill" : "dot.radiowaves.left.and.right")
                        Text("Live")
                    }.font(.system(size: 19, weight: .semibold)).shadow(radius: 3)
                        .offset(x: geo.size.width * 0.64, y: 58)
                }
            }.frame(width: geo.size.width, height: geo.size.height, alignment: .leading)
                .foregroundStyle(.white)
        }.allowsHitTesting(false)
    }

    private var footer: some View {
        HStack(spacing: 15) {
            if guide, let row = activeRow, let item = axis.programme(shows(row)),
               !(item.left <= axis.now && axis.now < item.right) { hint("OK", "Details") }
            else { hint("OK", "Watch live") }
            hint("Hold OK", "Options")
            hint("Back", channelFocus != nil ? "Groups" : groupFocus != nil ? "Controls" : "Menu")
            Spacer()
            if busy || loadingGuide {
                ProgressView().controlSize(.small)
                Text(loadingGuide ? "Updating guide…" : "Loading channels…")
            } else if let error {
                Text(error).lineLimit(1)
            } else if guide && !Calendar.current.isDateInToday(axis.date(axis.time)) {
                Text(axis.date(axis.time).formatted(.dateTime.weekday(.wide).day().month()))
            } else {
                Text("\(category)   ·   \(rows.count) channels").lineLimit(1)
            }
        }.font(.system(size: 21)).foregroundStyle(secondary).frame(height: 53)
    }

    private func hint(_ key: LocalizedStringKey, _ action: LocalizedStringKey) -> some View {
        HStack(spacing: 9) {
            Text(key).padding(.horizontal, 12).padding(.vertical, 5).background(.white.opacity(0.1), in: RoundedRectangle(cornerRadius: 6))
                .foregroundStyle(.white)
            Text(action)
        }
    }

    private func watch(_ row: TVRow) {
        tuner.stop()
        panel = nil
        lastRow = row.id
        play(row.id)
    }

    private func replay(_ row: TVRow, _ item: TVProgramme) {
        tuner.stop()
        panel = nil
        lastRow = row.id
        presenter.replay(channelId: row.id, start: item.start)
    }


    private enum LivePanel: String {
        case more = "More", filters = "Filters", quality = "Quality", country = "Country"
        case events = "Events", sort = "Sort by", source = "Channel source", date = "Date"
        case search = "Search", programme = "Programme details", groups = "Manage groups"
    }

    private func open(_ target: LivePanel) {
        tuner.stop()
        if panel == nil { returnTo = focused }
        panelParent = panel
        panel = target
    }

    private func close(all: Bool = false) {
        if let parent = panelParent, !all {
            let key = panel?.rawValue ?? ""
            panel = parent
            panelParent = nil
            moveFocus("choice_" + key)
        } else {
            panel = nil
            panelParent = nil
            moveFocus(returnTo ?? (guide ? "channels_guide" : "channels_live"))
        }
    }

    private func reset() {
        query = ""
        presenter.qualityChannel(value: "ALL")
        presenter.sortChannels(value: "DEFAULT")
        presenter.eventChannels(value: "active")
        setCountry("")
    }

    private var rule: some View {
        Rectangle().fill(.white.opacity(0.1)).frame(height: 2).padding(.horizontal, 22).padding(.vertical, 8)
    }

    private func options(_ page: LivePanel, _ window: TVGuideAxis) -> some View {
        VStack(alignment: .leading, spacing: 12) {
            Text(LocalizedStringKey(page.rawValue)).font(.system(size: 44, weight: .semibold)).padding(.horizontal, 22)
            Text(selectedCountry == nil ? category : "\(country)  /  \(category)").lineLimit(1).font(.system(size: 25)).foregroundStyle(secondary)
                .padding(.horizontal, 22).padding(.bottom, 8)
            rule
            ScrollView {
                LazyVStack(spacing: 4) {
                    panelRows(page, window)
                }.padding(.vertical, 3)
            }.id(page).scrollIndicators(.hidden)
            rule
            HStack(spacing: 54) {
                hint("OK", focused.contains("preview") ? "Toggle" : "Choose")
                hint("Back", panelParent == nil ? "Close" : "Return")
            }.font(.system(size: 22)).foregroundStyle(secondary).padding(.horizontal, 22)
        }.padding(.vertical, 24).padding(.horizontal, 32).frame(width: 684)
            .background(Color(red: 0.083, green: 0.095, blue: 0.121).ignoresSafeArea())
            .foregroundStyle(.white).focusSection()
    }

    @ViewBuilder private func panelRows(_ page: LivePanel, _ window: TVGuideAxis) -> some View {
        switch page {
        case .filters:
            choice("Quality", value: quality == "ALL" ? "All qualities" : quality, first: true) { open(.quality) }
            choice("Country", value: country) { open(.country) }
            choice("Events", value: eventName(events)) { open(.events) }
            choice("Sort by", value: sortName(sort)) { open(.sort) }
            rule
            choice("Reset filters", icon: "arrow.clockwise") { reset() }
        case .more:
            choice("Channel previews", toggle: previews, first: true) { previews.toggle() }
            choice("Mute previews", toggle: muted) { muted.toggle() }
            rule
            choice("Channel source", value: playlists.first { $0.id == selectedPlaylist }?.title ?? "") { open(.source) }
            choice("Refresh guide", icon: "arrow.clockwise") { presenter.refreshGuide(); close() }
            choice("Manage groups") { open(.groups) }
            choice("Sources and guide") { close(); manage() }
            rule
            choice("Show adult channels", toggle: adult) { presenter.showAdult(value: !adult) }
        case .groups:
            if editableGroups.isEmpty {
                choice("Sources and guide", first: true) { close(all: true); manage() }
            } else {
                ForEach(editableGroups, id: \.self) { name in
                    choice(groupLabel(name), toggle: !hiddenGroups.contains(name), first: name == editableGroups.first, key: name) {
                        presenter.hideGroup(name: name)
                    }
                }
            }
        case .search:
            TVTextEntryControl(title: "Search channels", text: $query, search: true)
                .focused(focus, equals: "live_search").onAppear { moveFocus("live_search") }
            if !query.isEmpty {
                choice("Show results", value: String(rows.count)) { close(); restoreGroup = false; toList() }
                choice("Clear search", icon: "xmark") { query = ""; close() }
            }
        case .country:
            choice("All countries", checked: selectedCountry == nil, first: true) { setCountry("") }
            ForEach(countryCodes, id: \.self) { code in
                choice(ChannelCountry.label(code), checked: code == selectedCountry) { setCountry(code) }
            }
        case .quality:
            ForEach(["ALL", "HD", "FHD", "UHD"], id: \.self) { q in
                choice(q == "ALL" ? "All qualities" : q, checked: quality == q, first: q == "ALL") {
                    presenter.qualityChannel(value: q); close()
                }
            }
        case .sort:
            ForEach(["DEFAULT", "NAME_AZ", "NAME_ZA", "RECENTLY_ADDED"], id: \.self) { value in
                choice(sortName(value), checked: sort == value, first: value == "DEFAULT") {
                    presenter.sortChannels(value: value); close()
                }
            }
        case .events:
            ForEach(["active", "all", "finished"], id: \.self) { value in
                choice(eventName(value), checked: events == value, first: value == "active") {
                    presenter.eventChannels(value: value); close()
                }
            }
        case .source:
            ForEach(playlists) { playlist in
                choice(playlist.title, checked: playlist.id == selectedPlaylist, first: playlist.id == playlists.first?.id) {
                    presenter.playlist(id: playlist.id); close(all: true)
                }
            }
            choice("Add playlist", icon: "plus", first: playlists.isEmpty) { close(all: true); add() }
            choice("Refresh channels", icon: "arrow.clockwise") { close(all: true); presenter.refresh() }
        case .date:
            choice("Now", first: true) { close(); start = nil; cursor = nil; toList() }
            ForEach(-7...7, id: \.self) { offset in
                if let date = Calendar.current.date(byAdding: .day, value: offset, to: current),
                   let day = Calendar.current.dateInterval(of: .day, for: date),
                   day.end > window.date(window.lower), day.start < window.date(window.upper + TVGuideAxis.span) {
                    choice(date.formatted(.dateTime.weekday(.wide).day().month()), checked: day.contains(window.date(window.time))) {
                        close(); jump(date, window)
                    }
                }
            }
        case .programme:
            if let option {
                let item = option.programme
                Text(item.title).font(.system(size: 32, weight: .semibold))
                Text("\(clock(item.left)) – \(clock(item.right))").font(.system(size: 24)).foregroundStyle(secondary)
                Text(item.description).font(.system(size: 25)).padding(20)
                choice("Watch live", icon: "play.fill", first: true) { watch(option.channel) }
                if item.replay { choice("Replay from start", icon: "gobackward") { replay(option.channel, item) } }
            }
        }
    }

    private func setCountry(_ code: String) {
        presenter.country(value: code)
        presenter.channelMode(value: "live")
        presenter.group(value: "")
        if panel != nil { close() }
    }

    private func sortName(_ value: String) -> String {
        switch value {
        case "NAME_AZ": "Name A–Z"
        case "NAME_ZA": "Name Z–A"
        case "RECENTLY_ADDED": "Recently added"
        default: "Live first"
        }
    }

    private func eventName(_ value: String) -> String {
        value == "finished" ? "Finished" : value == "all" ? "All events" : "Live & upcoming"
    }

    private func choice(_ label: String, value: String? = nil, icon: String = "chevron.right",
                        toggle: Bool? = nil, checked: Bool? = nil, first: Bool = false, key: String? = nil,
                        perform: @escaping () -> Void) -> some View {
        let id = "choice_" + (key ?? label)
        let hit = focused == id
        return Button(action: perform) {
            HStack(spacing: 16) {
                Text(LocalizedStringKey(label)).font(.system(size: 28, weight: .medium))
                Spacer(minLength: 10)
                if let value { Text(LocalizedStringKey(value)).font(.system(size: 24)).foregroundStyle(hit ? gold : secondary) }
                if let toggle {
                    Capsule().fill(toggle ? gold : Color.white.opacity(0.2)).frame(width: 62, height: 34)
                        .overlay(alignment: toggle ? .trailing : .leading) {
                            Circle().fill(toggle ? Color.black.opacity(0.82) : Color.white).frame(width: 26).padding(4)
                        }
                        .accessibilityLabel(toggle ? "On" : "Off")
                } else if let checked {
                    if checked { Image(systemName: "checkmark").foregroundStyle(gold) }
                } else {
                    Image(systemName: icon).font(.system(size: 20)).foregroundStyle(hit ? gold : secondary)
                }
            }.lineLimit(1).minimumScaleFactor(0.73).padding(.horizontal, 22).frame(height: 76)
                .foregroundStyle(hit ? gold : Color.white)
                .background(hit ? gold.opacity(0.11) : .clear, in: RoundedRectangle(cornerRadius: 13))
                .overlay { if hit { RoundedRectangle(cornerRadius: 13).strokeBorder(gold, lineWidth: 3) } }
                .contentShape(Rectangle())
        }.buttonStyle(TVGuideButtonStyle()).focused(focus, equals: id)
            .onAppear { if first && requestedFocus?.hasPrefix("choice_") != true { moveFocus(id) } }
    }


    private func timeline(_ axis: TVGuideAxis, width: CGFloat) -> some View {
        let x = axis.x(axis.now, width)
        let showsNow = x >= 0 && x < width
        let badgeWidth: CGFloat = 124
        let badgeX = min(max(0, x - badgeWidth / 2), width - badgeWidth)
        return ZStack(alignment: .leading) {
            ForEach(0..<4, id: \.self) { index in
                let tick = axis.firstTick + Int64(index) * TVGuideAxis.step
                let tickX = axis.x(tick, width)
                if tickX + 112 < width && (!showsNow || tickX + 116 < badgeX || tickX > badgeX + badgeWidth + 8) {
                    Text(clock(tick))
                        .font(.system(size: 23)).monospacedDigit().foregroundStyle(AppleAccessTheme.muted)
                        .lineLimit(1).minimumScaleFactor(0.75).frame(width: 120, alignment: .leading).offset(x: tickX + 4)
                }
            }
            if showsNow {
                Text(clock(axis.now)).font(.system(size: 23).bold()).monospacedDigit()
                    .frame(width: badgeWidth, height: 38).background(AppleAccessTheme.accent, in: Capsule())
                    .foregroundStyle(.black).offset(x: badgeX).accessibilityIdentifier("guide.currentTime")
            }
        }.frame(width: width, height: 44, alignment: .leading)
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
        quality = boundary < parts.count ? parts[boundary...].joined(separator: " ").replacingOccurrences(of: "(LOW BIT)", with: "· Low bitrate") : nil
    }
}

private struct TVGuideAxis {
    static let step: Int64 = 1_800_000
    static let span = 4 * step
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

/// Keep preview playback independent from history, Up Next and the full-screen player.
@MainActor private final class TVGuideTuner: ObservableObject {
    @Published private(set) var playing = false
    @Published private(set) var connecting = false
    private(set) var surface = UIView()
    private var player: VLCMediaPlayer?
    private var relay: ApplePlaybackHTTPRelay?
    private var attempt = UUID()

    func tune(_ url: URL, headers: [String: String], muted: Bool) async {
        stop()
        guard ["http", "https", "rtsp", "udp", "rtp"].contains(url.scheme?.lowercased() ?? "") else { return }
        let token = attempt
        surface = UIView()
        surface.isUserInteractionEnabled = false
        connecting = true
        var address = url
        if !headers.isEmpty {
            let route = ApplePlaybackHTTPRelay()
            relay = route
            do { address = try await route.start(url: url, headers: headers) }
            catch { if attempt == token { stop() }; return }
        }
        guard token == attempt, !Task.isCancelled else { return }
        let input = VLCMedia(url: address)
        input?.addOption(":network-caching=900")
        if muted { input?.addOption(":no-audio") }
        let video = VLCMediaPlayer(options: [])
        player = video
        video.drawable = surface
        video.media = input
        video.audio?.volume = muted ? 0 : 100
        video.play()
        for _ in 0..<60 {
            try? await Task.sleep(for: .milliseconds(200))
            guard token == attempt, !Task.isCancelled else { return }
            if video.state == .error { break }
            if video.hasVideoOut && !surface.subviews.isEmpty {
                connecting = false
                playing = true
                // A short stream can end while the same row is still focused.
                while !Task.isCancelled, attempt == token, video.state != .error, video.state != .stopped, video.hasVideoOut {
                    try? await Task.sleep(for: .seconds(1))
                }
                break
            }
        }
        if attempt == token { stop() }
    }

    func stop() {
        attempt = UUID()
        player?.stop()
        player?.drawable = nil
        player = nil
        relay?.stop()
        relay = nil
        if playing { playing = false }
        if connecting { connecting = false }
    }
}

private struct TVPreviewSurface: UIViewRepresentable {
    let view: UIView
    func makeUIView(context: Context) -> UIView { view }
    func updateUIView(_ uiView: UIView, context: Context) {}
}
