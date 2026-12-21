import SwiftUI
import shared

/// Seasons stay on their show; episodes stay on their season, using the same server and owner.
struct ServerLibraryChildrenSection: View {
    let parent: ServerLibraryEntry
    let provider: String
    let server: String
    let scope: String
    let revision: String
    let playEpisode: (ServerLibraryEntry) -> Void
    let openEntry: (ServerLibraryEntry) -> Void
    @ObservedObject var downloads: ServerLibraryDownloadStore
    var episodesLoaded: ([ServerLibraryEntry]) -> Void = { _ in }
    @StateObject private var store = AppleServerLibraryStore()
    private var episodes: Bool { parent.type == "season" }
    private var state: ServerLibraryUiState { store.state }
    private var count: Int? {
        if !state.isLoading && state.nextOffset == nil && state.error == nil { return state.entries.count }
        return state.totalCount?.intValue ?? parent.childCount?.intValue
    }
    var body: some View {
        VStack(alignment: .leading, spacing: 16) {
            Text(count.map { "\($0) \(episodes ? ($0 == 1 ? "Episode" : "Episodes") : ($0 == 1 ? "Season" : "Seasons"))" } ?? (episodes ? "Episodes" : "Seasons"))
                .font(.title3.weight(.semibold)).accessibilityAddTraits(.isHeader)
                .accessibilityIdentifier("library.server.contentsHeading").id("library.server.contents")
            if episodes {
                LazyVStack(spacing: 0) {
                    ForEach(state.entries, id: \.id) { episode in
                        HStack(alignment: .center, spacing: 10) {
                            Button { openEntry(episode.withParent(parent: parent)) } label: { episodeRow(episode) }.buttonStyle(.plain)
                                .accessibilityIdentifier("library.server.episode.\(episode.id)")
                            Button { playEpisode(episode) } label: { Image(systemName: "play.circle.fill").font(.title2).frame(width: 36, height: 48) }
                                .accessibilityLabel("Play \(episode.title)").accessibilityIdentifier("library.server.episode.play.\(episode.id)")
                            ServerLibraryDownloadControl(entry: episode.withParent(parent: parent), provider: provider, server: server,
                                connectionID: scope, store: downloads, episodeRow: true)
                        }.padding(.vertical, 10)
                        Divider().overlay(.white.opacity(0.04))
                    }
                }
            } else {
                ScrollView(.horizontal, showsIndicators: false) {
                    LazyHStack(alignment: .top, spacing: 12) {
                        ForEach(state.entries, id: \.id) { season in
                            Button { openEntry(season.withParent(parent: parent)) } label: {
                                VStack(alignment: .leading, spacing: 6) {
                                    ServerLibraryArtworkView(artwork: season.poster ?? season.backdrop, scope: scope)
                                        .frame(width: 120, height: 180).clipShape(RoundedRectangle(cornerRadius: 9))
                                    Text(season.title).font(.subheadline).lineLimit(2)
                                    if let episodes = season.childCount?.intValue { Group { if episodes == 1 { AppleUIText("1 Episode") } else { AppleUIFormatText("%lld Episodes", Int64(episodes)) } }.font(.caption).foregroundStyle(.secondary) }
                                }.frame(width: 120, alignment: .top)
                            }.buttonStyle(.plain).accessibilityIdentifier("library.server.season.\(season.id)")
                        }
                    }
                }
            }
            if state.isLoading { ProgressView(episodes ? "Loading episodes…" : "Loading seasons…") }
            if state.error != nil {
                VStack(alignment: .leading, spacing: 8) { AppleUIText(episodes ? "Couldn’t load episodes." : "Couldn’t load seasons.").foregroundStyle(.secondary); Button("Try again") { store.vm.reload() } }
            } else if !state.isLoading && state.entries.isEmpty { AppleUIText(episodes ? "No episodes are available on this server." : "No seasons are available on this server.").foregroundStyle(.secondary) }
            if state.nextOffset != nil { Button(episodes ? "Load more episodes" : "Load more seasons") { store.vm.loadMore() }.disabled(state.isLoading) }
        }
            .onChange(of: state.entries, initial: true) { _, entries in
                if episodes { episodesLoaded(entries.map { $0.withParent(parent: parent) }) }
            }
            .task(id: scope + "|" + parent.id + "|" + revision) {
                store.vm.open(provider: provider, serverUrl: server, parentId: parent.id, personId: nil, configurationRevision: scope + "|" + revision)
            }
    }
    private func episodeRow(_ episode: ServerLibraryEntry) -> some View {
        HStack(alignment: .top, spacing: 12) {
            ServerLibraryArtworkView(artwork: episode.poster ?? episode.backdrop, scope: scope)
                .frame(width: 112, height: 63).clipped().clipShape(RoundedRectangle(cornerRadius: 7))
                .overlay(alignment: .topTrailing) {
                    if let number = episode.index?.intValue { Text("E\(number)").font(.caption2.weight(.bold)).padding(4).background(.black.opacity(0.8), in: RoundedRectangle(cornerRadius: 4)).padding(4) }
                }
                .overlay(alignment: .bottomLeading) {
                    if episode.watched { Image(systemName: "checkmark.circle.fill").foregroundStyle(SVColor.amber).padding(4) }
                }
            VStack(alignment: .leading, spacing: 3) {
                Text(episode.title).font(.subheadline.weight(.medium)).foregroundStyle(.primary).lineLimit(2)
                if let raw = episode.premiereDate, let date = Self.dateParser.date(from: raw) { Text(date, style: .date).font(.caption).foregroundStyle(.secondary) }
                if !episode.summary.isEmpty { Text(episode.summary).font(.caption).foregroundStyle(.secondary).lineLimit(2) }
            }.frame(maxWidth: .infinity, alignment: .leading)
        }.frame(maxWidth: .infinity, alignment: .leading).contentShape(Rectangle())
    }
    private static let dateParser: DateFormatter = {
        let value = DateFormatter(); value.locale = Locale(identifier: "en_US_POSIX"); value.dateFormat = "yyyy-MM-dd"; value.timeZone = .current; return value
    }()
}
