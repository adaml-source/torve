import SwiftUI
import shared

/// Series are containers: choose a season and episode before opening playback.
struct TVJellyfinEpisodes: View {
    let series: JellyfinBrowseItem
    @ObservedObject var store: AppleJellyfinStore
    @Environment(\.dismiss) private var dismiss
    @State private var episodes: [JellyfinBrowseItem] = []
    @State private var season = 1
    @State private var busy = false
    @State private var message: String?
    @State private var refresh = 0
    @FocusState private var focused: String?
    private var owner: String { AppleViewModels.shared.nativeFeatures().owner() }
    private var seasons: [Int] { Set(episodes.map { $0.parentIndexNumber?.intValue ?? 1 }).sorted() }
    private var visible: [JellyfinBrowseItem] { episodes.filter { ($0.parentIndexNumber?.intValue ?? 1) == season } }
    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: TVLayout.contentGap) {
                HStack(spacing: TVLayout.rowGap) {
                    Button { dismiss() } label: { Label("Back", systemImage: "chevron.left") }
                    Text(series.name).font(AppleTypography.title).lineLimit(2)
                    Spacer()
                    Button { refresh += 1 } label: { Label("Refresh", systemImage: "arrow.clockwise") }.disabled(busy)
                }.buttonStyle(AppleAccessButtonStyle(compact: true))
                if busy { ProgressView("Loading episodes…") }
                if let message { Text(message).foregroundStyle(AppleAccessTheme.muted); Button("Try again") { refresh += 1 } }
                if !seasons.isEmpty {
                    TVValuePicker(title: "Season", identifier: "jellyfin.season", selection: $season,
                        options: seasons.map { ($0, $0 == 0 ? "Specials" : "Season \($0)") })
                }
                ForEach(visible, id: \.id) { episode in
                    Button { Task { await store.play(episode) } } label: {
                        HStack(spacing: TVLayout.contentGap) {
                            Image(systemName: "play.circle").frame(width: 36)
                            VStack(alignment: .leading, spacing: TVLayout.labelGap) {
                                Text(episode.name).font(AppleTypography.headline).lineLimit(2)
                                Text(String(format: "S%02dE%02d", episode.parentIndexNumber?.intValue ?? 1, episode.indexNumber?.intValue ?? 0))
                                    .font(AppleTypography.caption).foregroundStyle(AppleAccessTheme.muted)
                            }
                            Spacer(); Image(systemName: "play.fill")
                        }
                    }.focused($focused, equals: episode.id).accessibilityIdentifier("jellyfin.episode." + episode.id)
                }
                if !busy && message == nil && episodes.isEmpty { Text("No episodes are available in this library yet.").foregroundStyle(AppleAccessTheme.muted) }
                if let error = store.message { Text(error).foregroundStyle(AppleAccessTheme.muted) }
            }.padding(TVLayout.pageInset)
        }.buttonStyle(TVSettingsButtonStyle()).background(AppleAccessTheme.background.ignoresSafeArea())
            .task(id: "\(owner)|\(series.id)|\(refresh)") {
                let account = owner; busy = true; message = nil; episodes = []
                do {
                    let result = try await store.vm.seriesEpisodes(seriesId: series.id)
                    guard !Task.isCancelled, account == owner else { return }
                    episodes = result; if !seasons.contains(season) { season = seasons.first ?? 1 }
                    focused = visible.first { $0.id == focused }?.id ?? visible.first?.id
                } catch { if !Task.isCancelled && account == owner { message = "Could not load episodes. Check the Jellyfin connection and try again." } }
                if account == owner { busy = false }
            }
            .onChange(of: season) { _, _ in focused = visible.first?.id }
            .onExitCommand { dismiss() }
            .tvRetainedPlayback()
            .fullScreenCover(isPresented: Binding(get: { store.playbackURL != nil }, set: { if !$0 { store.playbackURL = nil } }), onDismiss: { TVPlaybackSession.shared.presentationDidDismiss() }) {
                if let url = store.playbackURL { ApplePremiumFeature(.playback) { ApplePlayerView(url: url, title: store.playbackTitle) } }
            }
            .sheet(isPresented: $store.needsPlaybackAccess) { NavigationStack { AppleSubscriptionView() } }
    }
}
