import SwiftUI
import shared

struct CalendarScreen: View {
    @StateObject private var wrapper = CalendarViewModelWrapper()
    @Environment(AppRouter.self) private var router
    @State private var currentSectionLabel: String?

    private var showsCalendar: Bool {
        wrapper.state.traktConnected && !wrapper.state.isLoading &&
            wrapper.state.error == nil && !wrapper.state.episodes.isEmpty
    }

    var body: some View {
        Group {
            if !wrapper.state.traktConnected {
                traktNotConnected
            } else if wrapper.state.isLoading {
                VStack {
                    Spacer()
                    ProgressView("Loading calendar...")
                        .tint(SVColor.amber)
                    Spacer()
                }
            } else if let error = wrapper.state.error {
                errorView(error)
            } else if wrapper.state.episodes.isEmpty {
                emptyState
            } else {
                calendarList
            }
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .applePersonalBackground()
        .localizedNavigationTitle(showsCalendar ? "" : "Calendar")
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            if #available(iOS 26.0, *) {
                ToolbarItem(placement: .topBarLeading) {
                    currentDateTitle
                }
                .sharedBackgroundVisibility(.hidden)
            } else {
                ToolbarItem(placement: .topBarLeading) {
                    currentDateTitle
                }
            }
            ToolbarItem(placement: .primaryAction) {
                Button { wrapper.refresh() } label: {
                    Image(systemName: "arrow.clockwise")
                }
                .accessibilityLabel("Refresh calendar")
            }
        }
        .onChange(of: showsCalendar) { _, _ in currentSectionLabel = nil }
    }

    @ViewBuilder private var currentDateTitle: some View {
        if showsCalendar, let section = groupedSections.first(where: { $0.label == currentSectionLabel }) {
            sectionTitle(section)
                .font(.headline)
                .foregroundStyle(section.label == "Today" ? SVColor.amber : SVColor.onSurface)
                .lineLimit(1).fixedSize(horizontal: true, vertical: false)
                .accessibilityAddTraits(.isHeader)
                .accessibilityIdentifier("calendar.currentDate")
        }
    }

    // MARK: - Trakt Not Connected

    private var traktNotConnected: some View {
        VStack(spacing: 16) {
            Image(systemName: "calendar.badge.clock")
                .font(.system(size: 36, weight: .medium))
                .foregroundStyle(AppleAccessTheme.action)
                .frame(width: 80, height: 80).background(AppleAccessTheme.accent.opacity(0.13), in: Circle())
            Text("Connect Trakt")
                .font(.title2)
                .fontWeight(.semibold)
            Text("Connect your Trakt.tv account to see upcoming episodes from shows you watch.")
                .foregroundColor(SVColor.onSurfaceVariant)
                .multilineTextAlignment(.center)
                .padding(.horizontal, 32)
            Button { router.navigate(to: .traktSettings) } label: {
                Label("Trakt Settings", systemImage: "link").font(.headline)
                    .padding(.horizontal, 22).frame(minHeight: 48)
                    .foregroundStyle(.black).background(AppleAccessTheme.accent, in: Capsule())
            }.buttonStyle(.plain)
        }
    }

    // MARK: - Error View

    private func errorView(_ error: String) -> some View {
        VStack(spacing: 12) {
            Image(systemName: "exclamationmark.triangle")
                .font(.largeTitle)
                .foregroundColor(SVColor.error)
            AppleUIText(error)
                .foregroundColor(SVColor.onSurfaceVariant)
                .multilineTextAlignment(.center)
            Button("Retry") { wrapper.refresh() }
                .buttonStyle(.borderedProminent)
                .tint(SVColor.amber)
        }
        .padding()
    }

    // MARK: - Empty State

    private var emptyState: some View {
        VStack(spacing: 16) {
            Image(systemName: "calendar")
                .font(.system(size: 60))
                .foregroundColor(SVColor.onSurfaceVariant)
            Text("No Upcoming Episodes")
                .font(.title2)
                .fontWeight(.semibold)
            Text("No new episodes are airing in the next 33 days for shows you watch on Trakt.")
                .foregroundColor(SVColor.onSurfaceVariant)
                .multilineTextAlignment(.center)
                .padding(.horizontal, 32)
        }
    }

    // MARK: - Calendar List

    /// Converts the Kotlin Map<String, List<TraktCalendarEpisode>> to a Swift-friendly array of tuples.
    private var groupedSections: [(label: String, episodes: [TraktCalendarEpisode])] {
        let dict = wrapper.state.groupedEpisodes
        var result: [(label: String, episodes: [TraktCalendarEpisode])] = []
        for key in dict.keys {
            guard let label = key as? String,
                  let list = dict[label] as? [TraktCalendarEpisode] else { continue }
            result.append((label, list))
        }
        return result.sorted { a, b in
            let first = a.episodes.compactMap { CalendarEpisodeCard.airDate($0.firstAired) }.min() ?? .distantFuture
            let second = b.episodes.compactMap { CalendarEpisodeCard.airDate($0.firstAired) }.min() ?? .distantFuture
            return first < second
        }
    }

    private var calendarList: some View {
        let sections = groupedSections
        return ScrollViewReader { proxy in
        ScrollView {
            VStack(alignment: .leading, spacing: 24) {
                // Keep the large page title in the scroll content so changing the
                // compact date never changes the navigation bar's height or offset.
                Text("Calendar").font(.largeTitle.bold())
                    .accessibilityAddTraits(.isHeader)
                ScrollView(.horizontal, showsIndicators: false) {
                    HStack(spacing: 8) {
                        ForEach(sections, id: \.label) { section in
                            if let date = section.episodes.first.flatMap({ CalendarEpisodeCard.airDate($0.firstAired) }) {
                                let active = section.label == (currentSectionLabel ?? sections.first?.label)
                                Button {
                                    withAnimation(.easeInOut(duration: 0.25)) {
                                        proxy.scrollTo("episodes-" + section.label, anchor: .top)
                                    }
                                } label: {
                                    VStack(spacing: 3) {
                                        Text(date, format: .dateTime.weekday(.abbreviated)).font(.caption)
                                        Text(date, format: .dateTime.day()).font(.headline)
                                    }.frame(minWidth: 46, minHeight: 58)
                                        .foregroundStyle(active ? .black : Color.primary)
                                        .background(active ? AppleAccessTheme.accent : Color.primary.opacity(0.07),
                                                    in: RoundedRectangle(cornerRadius: 12))
                                }.buttonStyle(.plain).accessibilityLabel(sectionTitle(section))
                            }
                        }
                    }
                }
                LazyVStack(alignment: .leading, spacing: 0) {
                    ForEach(sections, id: \.label) { section in
                        VStack(alignment: .leading, spacing: 12) {
                            HStack {
                                sectionTitle(section)
                                Spacer()
                                Text(section.episodes.count, format: .number).font(.caption).foregroundStyle(.secondary)
                            }.font(.headline).foregroundStyle(section.label == "Today" ? SVColor.amber : SVColor.onSurface)
                                .accessibilityAddTraits(.isHeader)
                            ForEach(Array(section.episodes.enumerated()), id: \.offset) { _, episode in
                                episodeRow(episode)
                            }
                        }
                        // Include the gap in the current day's bounds, keeping its
                        // title until the next header actually reaches the top.
                        .padding(.bottom, 24)
                        .id("episodes-" + section.label)
                        .background {
                            GeometryReader { geometry in
                                Color.clear.preference(key: CalendarSectionFrames.self,
                                    value: [section.label: geometry.frame(in: .named("calendarScroll"))])
                            }
                        }
                    }
                }
            }.padding(16)
        }
        .coordinateSpace(name: "calendarScroll")
        .onPreferenceChange(CalendarSectionFrames.self) { frames in
            let label = CalendarSectionFrames.currentLabel(in: frames)
            if currentSectionLabel != label { currentSectionLabel = label }
        }
        .accessibilityIdentifier("calendar.content")
        .refreshable { wrapper.refresh() }
        }
    }

    private func sectionTitle(_ section: (label: String, episodes: [TraktCalendarEpisode])) -> Text {
        if section.label == "Today" || section.label == "Tomorrow" {
            return Text(LocalizedStringKey(section.label))
        } else if let date = section.episodes.first.flatMap({ CalendarEpisodeCard.airDate($0.firstAired) }) {
            return Text(date, format: .dateTime.weekday(.wide).month(.wide).day())
        } else {
            return Text(section.label)
        }
    }

    // MARK: - Episode Row

    private func episodeRow(_ episode: TraktCalendarEpisode) -> some View {
        CalendarEpisodeCard(showTitle: episode.showTitle, season: Int(episode.season),
            episode: Int(episode.episode), episodeTitle: episode.episodeTitle,
            firstAired: episode.firstAired, mediaID: episode.showTmdbId.map { String($0.int32Value) }) {
            if let tmdbId = episode.showTmdbId?.int32Value {
                AppleDetailSelection.retainCard(id: String(tmdbId), type: "tv", title: episode.showTitle, poster: nil, backdrop: nil)
                router.navigate(to: .detail(mediaId: String(tmdbId), mediaType: "tv"))
            }
        }
        .disabled(episode.showTmdbId == nil)
    }
}

private struct CalendarSectionFrames: PreferenceKey {
    static var defaultValue: [String: CGRect] { [:] }

    static func reduce(value: inout [String: CGRect], nextValue: () -> [String: CGRect]) {
        value.merge(nextValue(), uniquingKeysWith: { _, new in new })
    }

    static func currentLabel(in frames: [String: CGRect]) -> String? {
        frames.filter { $0.value.minY <= 0 && $0.value.maxY > 0 }
            .max { $0.value.minY < $1.value.minY }?.key
    }
}

/// The calendar and Your Shows share artwork, typography and episode identity.
struct CalendarEpisodeCard: View {
    let showTitle: String
    let season: Int
    let episode: Int
    let episodeTitle: String
    let firstAired: String?
    let mediaID: String?
    var posters: [String] = []
    var backdrops: [String] = []
    var status: String? = nil
    var progress: Double? = nil
    let open: () -> Void
    @ScaledMetric(relativeTo: .body) private var posterWidth: CGFloat = 56
    @Environment(\.dynamicTypeSize) private var dynamicTypeSize

    var body: some View {
        Button(action: open) {
            HStack(spacing: 12) {
                AppleMediaArtwork(candidates: posters, mediaID: mediaID, mediaType: "tv", landscape: false)
                    .frame(width: posterWidth, height: posterWidth * 1.5).clipped()
                    .clipShape(RoundedRectangle(cornerRadius: 8)).accessibilityHidden(true)
                VStack(alignment: .leading, spacing: 8) {
                    Text(showTitle).font(.headline).lineLimit(dynamicTypeSize.isAccessibilitySize ? nil : 2)
                    ViewThatFits(in: .horizontal) {
                        HStack(alignment: .firstTextBaseline, spacing: 8) { episodeBadge; episodeName }
                        VStack(alignment: .leading, spacing: 6) { episodeBadge; episodeName }
                    }
                    if let status {
                        AppleUIText(status).font(.caption).foregroundStyle(.white.opacity(0.85))
                    }
                    if let date = firstAired.flatMap(Self.airDate) {
                        HStack(spacing: 5) {
                            Image(systemName: "clock")
                            Text(date, style: .time)
                        }.font(.caption).foregroundStyle(.white.opacity(0.85))
                    }
                    if let progress {
                        ProgressView(value: min(max(progress, 0), 1)).tint(SVColor.amber)
                            .accessibilityLabel("Episode progress")
                    }
                }.frame(maxWidth: .infinity, alignment: .leading)
                Image(systemName: "chevron.right").font(.caption.weight(.semibold)).foregroundStyle(.white.opacity(0.8))
            }.padding(12).frame(maxWidth: .infinity, minHeight: 108, alignment: .leading)
                .foregroundStyle(.white)
                .background {
                    GeometryReader { geometry in
                        Group {
                            if mediaID != nil || !backdrops.isEmpty {
                                AppleMediaArtwork(candidates: backdrops, mediaID: mediaID, mediaType: "tv", landscape: true)
                            } else { SVColor.surfaceVariant }
                        }
                            .frame(width: geometry.size.width, height: geometry.size.height).clipped()
                            .overlay {
                                LinearGradient(colors: [.black.opacity(0.8), .black.opacity(0.6), .black.opacity(0.45)],
                                               startPoint: .leading, endPoint: .trailing)
                            }
                    }.accessibilityHidden(true)
                }
                .clipShape(RoundedRectangle(cornerRadius: 16))
                .overlay { RoundedRectangle(cornerRadius: 16).strokeBorder(.white.opacity(0.08), lineWidth: 1) }
                .contentShape(RoundedRectangle(cornerRadius: 16))
        }.buttonStyle(.plain).accessibilityElement(children: .combine)
            .accessibilityIdentifier("calendar.episode.\(mediaID ?? showTitle).\(season).\(episode)")
    }

    private var episodeBadge: some View {
        Text(String(format: "S%02dE%02d", season, episode)).font(.caption2.weight(.bold))
            .padding(.horizontal, 8).padding(.vertical, 3)
            .foregroundStyle(.black).background(SVColor.amber, in: RoundedRectangle(cornerRadius: 4))
    }
    private var episodeName: some View {
        Text(episodeTitle).font(.subheadline).lineLimit(dynamicTypeSize.isAccessibilitySize ? nil : 2)
    }
    static func airDate(_ value: String) -> Date? {
        fractionalDateFormatter.date(from: value) ?? dateFormatter.date(from: value)
    }
    private static let fractionalDateFormatter: ISO8601DateFormatter = {
        let formatter = ISO8601DateFormatter()
        formatter.formatOptions = [.withInternetDateTime, .withFractionalSeconds]
        return formatter
    }()
    private static let dateFormatter = ISO8601DateFormatter()
}
