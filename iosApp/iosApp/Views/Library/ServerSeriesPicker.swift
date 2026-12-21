import SwiftUI
import shared

struct ServerSeriesPicker: View {
    @Environment(\.locale) private var locale
    let entry: ServerLibraryEntry
    let provider: String
    let server: String
    let scope: String
    let select: (ServerLibraryEntry) -> Void
    @StateObject private var store = AppleServerLibraryStore()
    @State private var seasons = false
    private var showingSeasons: Bool { entry.type == "season" || seasons }
    private var show: ServerLibraryEntry? { entry.showEntry() }
    private var parent: ServerLibraryEntry? { showingSeasons ? show : entry.seasonEntry() }
    var body: some View {
        VStack(spacing: 0) {
            Text(show?.title ?? appleLocalizedString("Seasons & Episodes", language: locale.language.languageCode?.identifier ?? "en")).font(.headline).padding(.top, 24).padding(.bottom, 16)
                .accessibilityIdentifier("library.server.picker.heading")
            if entry.type == "episode" && !showingSeasons {
                Button { seasons = true } label: {
                    Label(entry.seasonEntry()?.title ?? appleLocalizedString("Choose season", language: locale.language.languageCode?.identifier ?? "en"), systemImage: "chevron.down")
                }.padding(.bottom, 12).accessibilityIdentifier("library.server.picker.chooseSeason")
            }
            List {
                ForEach(store.state.entries, id: \.id) { item in
                    Button { select(parent.map { item.withParent(parent: $0) } ?? item) } label: {
                        HStack(spacing: 14) {
                            ServerLibraryArtworkView(artwork: item.poster ?? item.backdrop, scope: scope)
                                .frame(width: showingSeasons ? 42 : 104, height: showingSeasons ? 63 : 59)
                                .clipShape(RoundedRectangle(cornerRadius: 5))
                            VStack(alignment: .leading, spacing: 4) {
                                Text(item.title).font(.subheadline).foregroundStyle(.primary)
                                if showingSeasons, let count = item.childCount?.intValue {
                                    Group { if count == 1 { AppleUIText("1 Episode") } else { AppleUIFormatText("%lld Episodes", Int64(count)) } }.font(.caption).foregroundStyle(.secondary)
                                } else if let number = item.index?.intValue {
                                    Text("E\(number)").font(.caption).foregroundStyle(.secondary)
                                }
                            }.frame(maxWidth: .infinity, alignment: .leading)
                            if item.id == (showingSeasons ? entry.seasonEntry()?.id : entry.id) {
                                Image(systemName: "checkmark.circle.fill").foregroundStyle(SVColor.amber)
                            }
                        }.padding(.vertical, 6).contentShape(Rectangle())
                    }.buttonStyle(.plain).listRowBackground(Color.clear)
                        .accessibilityIdentifier("library.server.picker.item.\(item.id)")
                }
                if store.state.isLoading { ProgressView("Loading…").listRowBackground(Color.clear) }
                if store.state.error != nil { Button("Try again") { store.vm.reload() } }
                if !store.state.isLoading && store.state.error == nil && store.state.entries.isEmpty { Text("No items are available on this server.").foregroundStyle(.secondary) }
                if store.state.nextOffset != nil { Button("Load more") { store.vm.loadMore() }.disabled(store.state.isLoading) }
            }.listStyle(.plain).scrollContentBackground(.hidden)
            if let show {
                Button { select(show) } label: {
                    Text("Go to Show").font(.headline).frame(maxWidth: .infinity).padding(.vertical, 14)
                        .background(.white.opacity(0.1), in: Capsule())
                }.buttonStyle(.plain).padding(20).accessibilityIdentifier("library.server.picker.goToShow")
            }
        }.background(.black)
            .task(id: scope + "|" + (parent?.id ?? "")) {
                guard let parent else { return }
                store.vm.open(provider: provider, serverUrl: server, parentId: parent.id, personId: nil, configurationRevision: scope)
            }
    }
}

enum ServerSeriesDate {
    static let parser: DateFormatter = {
        let value = DateFormatter(); value.locale = Locale(identifier: "en_US_POSIX")
        value.dateFormat = "yyyy-MM-dd"; value.timeZone = .current; return value
    }()
}
