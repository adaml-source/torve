import SwiftUI
import shared

/// The same watch-session summary as iOS, arranged for the TV reading distance.
struct TVWatchStatistics: View {
    @StateObject private var wrapper = StatsViewModelWrapper()
    @Environment(\.locale) private var locale
    private let columns = Array(repeating: GridItem(.flexible(), spacing: 24), count: 3)

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 28) {
                HStack {
                    Spacer()
                    Button { wrapper.refresh() } label: { Label("Refresh", systemImage: "arrow.clockwise") }
                        .buttonStyle(AppleAccessButtonStyle(compact: true))
                        .disabled(wrapper.state.isLoading).accessibilityIdentifier("stats.refresh")
                }
                if wrapper.state.isLoading {
                    ProgressView("Loading stats...").accessibilityIdentifier("stats.loading")
                } else if let error = wrapper.state.error {
                    TVServiceCard(title: "Stats", message: error, icon: "chart.bar") {
                        Button("Retry") { wrapper.refresh() }.accessibilityIdentifier("stats.retry")
                    }
                } else {
                    LazyVGrid(columns: columns, spacing: 24) {
                        metric("Movies", value: String(wrapper.state.totalMovies), icon: "film", id: "movies")
                        metric("Episodes", value: String(wrapper.state.totalEpisodes), icon: "tv", id: "episodes")
                        metric("Watch Time", value: duration(wrapper.state.totalMinutes), icon: "clock", id: "total")
                        metric("This Week", value: duration(wrapper.state.thisWeekMinutes), icon: "calendar", id: "week")
                        metric("This Month", value: duration(wrapper.state.thisMonthMinutes), icon: "calendar.badge.clock", id: "month")
                    }
                    if wrapper.state.longestStreak > 0 {
                        TVSettingsGroup("Longest Streak") {
                            Text(wrapper.state.longestStreak, format: .number).font(AppleTypography.title)
                            Text("Days").foregroundStyle(AppleAccessTheme.muted)
                        }
                    }
                    if !wrapper.state.topGenres.isEmpty {
                        TVSettingsGroup("Top Genres") {
                            ForEach(wrapper.state.topGenres, id: \.name) { genre in
                                HStack { AppleUIText(genre.name); Spacer(); Text(String(genre.count)) }
                            }
                        }
                    }
                }
            }.padding(48).frame(maxWidth: .infinity, alignment: .leading)
        }.modifier(TVLibraryNavigationChrome(title: "Stats"))
    }

    private func metric(_ title: String, value: String, icon: String, id: String) -> some View {
        VStack(alignment: .leading, spacing: 18) {
            Label(LocalizedStringKey(title), systemImage: icon).font(AppleTypography.body)
                .foregroundStyle(AppleAccessTheme.muted)
            Text(value).font(AppleTypography.title).lineLimit(1).minimumScaleFactor(0.75)
        }.padding(28).frame(maxWidth: .infinity, minHeight: 160, alignment: .leading)
            .modifier(AppleGlassSurface(radius: 24, interactive: false))
            .accessibilityElement(children: .combine).accessibilityIdentifier("stats." + id)
    }
    private func duration(_ minutes: Int64) -> String {
        let formatter = DateComponentsFormatter()
        var calendar = Calendar.current
        calendar.locale = locale
        formatter.calendar = calendar
        formatter.allowedUnits = [.hour, .minute]
        formatter.unitsStyle = .short
        return formatter.string(from: TimeInterval(max(0, minutes)) * 60) ?? "0"
    }
}

/// Reuses iOS recommendations and opens the normal TV detail/player route.
struct TVMoodMatcher: View {
    @StateObject private var wrapper = MoodMatcherViewModelWrapper()
    @ObservedObject private var preferences = ApplePreferencesStore.shared
    @State private var selected: MediaItem?
    @State private var showingSources = false
    @FocusState private var focusedMood: String?
    @State private var returnMood: String?
    private let columns = Array(repeating: GridItem(.flexible(), spacing: 24), count: 3)

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 28) {
                if !preferences.state.tmdbCatalogueEnabled {
                    TVServiceCard(title: "Choose your catalogue", message: "Enable optional catalogue browsing or add your own catalogue extension.", icon: "rectangle.stack.badge.plus") {
                        Button("Content sources") { showingSources = true }
                            .accessibilityIdentifier("mood.catalogue.setup")
                    }
                } else if let mood = wrapper.state.selectedMood {
                    HStack(spacing: 24) {
                        Text(mood.emoji).font(AppleTypography.title)
                        Text(LocalizedStringKey(mood.label)).font(AppleTypography.title2)
                        Spacer()
                        Button("Reset") { returnMood = mood.name; wrapper.clearMood() }
                            .disabled(wrapper.state.isLoading).buttonStyle(TVSettingsButtonStyle(expanded: false))
                            .accessibilityIdentifier("mood.reset")
                    }
                    if wrapper.state.isLoading {
                        ProgressView("Finding matches...").accessibilityIdentifier("mood.loading")
                    } else if let error = wrapper.state.error {
                        TVServiceCard(title: "Mood Match", message: error, icon: "sparkles") {
                            Button("Try Again") { wrapper.selectMood(mood) }.accessibilityIdentifier("mood.retry")
                        }
                    } else if wrapper.state.results.isEmpty {
                        Text("No matches found. Try a different mood!").foregroundStyle(AppleAccessTheme.muted)
                            .accessibilityIdentifier("mood.empty")
                    } else {
                        ScrollView(.horizontal) {
                            HStack(alignment: .top, spacing: 32) {
                                ForEach(wrapper.state.results, id: \.item.appleGridID) { result in
                                    AppleMediaCard(title: result.item.title, artwork: result.item.posterUrl,
                                        releaseYear: result.item.year?.intValue, width: 220,
                                        mediaID: result.item.tmdbId.map { String($0.int32Value) } ?? result.item.id,
                                        mediaType: result.item.type == .series ? "tv" : "movie") { selected = result.item }
                                }
                            }.padding(24)
                        }.accessibilityIdentifier("mood.results")
                    }
                } else {
                    Text("How are you feeling?").font(AppleTypography.title2)
                    Text("Pick a mood and we'll find the perfect watch.").font(AppleTypography.body)
                        .foregroundStyle(AppleAccessTheme.muted)
                    LazyVGrid(columns: columns, spacing: 24) {
                        ForEach(Mood.entries, id: \.name) { mood in
                            Button { returnMood = mood.name; wrapper.selectMood(mood) } label: {
                                VStack(alignment: .leading, spacing: 18) {
                                    Text(mood.emoji).font(AppleTypography.title)
                                    Text(LocalizedStringKey(mood.label)).font(AppleTypography.title3).lineLimit(2)
                                }.padding(28).frame(maxWidth: .infinity, minHeight: 170, alignment: .leading)
                            }.buttonStyle(TVLibraryTileStyle()).focused($focusedMood, equals: mood.name)
                                .accessibilityIdentifier("mood.choice." + mood.name)
                        }
                    }.onAppear { focusedMood = returnMood ?? Mood.entries.first?.name }
                }
            }.padding(48).frame(maxWidth: .infinity, alignment: .leading)
        }.modifier(TVLibraryNavigationChrome(title: "Mood Match"))
            .fullScreenCover(isPresented: $showingSources) { TVSettingsPanel(initialSection: "Content sources") }
            .fullScreenCover(isPresented: Binding(get: { selected != nil }, set: { if !$0 { selected = nil } })) {
                if let selected { TelevisionRoot(initialItem: selected) }
            }
    }
}
