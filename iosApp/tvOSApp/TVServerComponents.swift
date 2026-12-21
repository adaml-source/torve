import SwiftUI
import shared

private struct TVServerPosterFocusKey: EnvironmentKey { static let defaultValue = false }
private extension EnvironmentValues {
    var serverPosterFocused: Bool {
        get { self[TVServerPosterFocusKey.self] }
        set { self[TVServerPosterFocusKey.self] = newValue }
    }
}

struct TVServerPoster: View {
    let entry: ServerLibraryEntry
    let scope: String
    var serverTitle = ""
    @ObservedObject private var preferences = ApplePreferencesStore.shared
    @ObservedObject private var ratingConfiguration = ExtensionCardRatingsConfiguration.shared
    @StateObject private var metadata = TVServerPosterMetadata()
    @Environment(\.serverPosterFocused) private var focused
    private var language: String { preferences.state.appLanguage.code }
    private var media: MediaItem? {
        guard let seed = entry.presentation?.mediaItem else { return nil }
        if entry.presentation?.filteredImdbScore != nil { return seed }
        return metadata.value(seed, scope: scope, language: language, apiKey: preferences.state.mdblistApiKey) ?? seed
    }
    private var ratingDescription: String {
        guard let media else { return "" }
        let values: [AppleRatingValue] = preferences.ratings(media)
        return values.map { value in value.provider + " " + value.value }.joined(separator: ", ")
    }
    private var requestKey: String {
        [scope, entry.id, language, ratingConfiguration.revision, String(preferences.state.mdblistApiKey.hashValue)].joined(separator: "|")
    }
    var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            Color.clear.aspectRatio(entry.type == "episode" ? 16 / 9 : 2 / 3, contentMode: .fit)
                .overlay { ServerLibraryArtworkView(artwork: entry.poster ?? entry.backdrop, scope: scope, publicURL: entry.presentation?.mediaItem.posterUrl) }
                .clipShape(RoundedRectangle(cornerRadius: 14))
                .overlay(alignment: .topLeading) {
                    if let quality = entry.quality { Text(quality).font(AppleTypography.caption.weight(.semibold)).padding(8).background(.black.opacity(0.8), in: RoundedRectangle(cornerRadius: 6)).padding(10) }
                }
                .overlay(alignment: .topTrailing) {
                    if entry.watched { Image(systemName: "checkmark.circle.fill").foregroundStyle(AppleAccessTheme.accent).padding(12) }
                }
                .overlay(RoundedRectangle(cornerRadius: 14).strokeBorder(focused ? AppleAccessTheme.accent : .clear, lineWidth: 3))
            Text(entry.title).font(AppleTypography.callout.weight(.medium)).lineLimit(2).frame(maxWidth: .infinity, alignment: .leading)
            if let year = entry.year { Text(year.stringValue).font(AppleTypography.caption).foregroundStyle(.secondary) }
            if let media, !preferences.ratings(media).isEmpty {
                AppleRatingRow(values: preferences.ratings(media), compact: true)
            } else if let rating = entry.presentation?.rating, rating.doubleValue > 0 {
                Text(String(format: "%@ %.1f", serverTitle, rating.doubleValue)).font(AppleTypography.caption).foregroundStyle(.secondary)
            }
        }.foregroundStyle(.white).padding(8)
            .accessibilityElement(children: .ignore).accessibilityLabel([entry.title, entry.year?.stringValue, entry.quality].compactMap { $0 }.joined(separator: ", "))
            .accessibilityValue(ratingDescription)
            .task(id: requestKey) {
                guard entry.presentation?.filteredImdbScore == nil, let seed = entry.presentation?.mediaItem else { return }
                await metadata.load(seed, scope: scope, language: language, apiKey: preferences.state.mdblistApiKey)
            }
            .task(id: focused ? requestKey : "") {
                guard focused, let artwork = entry.backdrop else { return }
                do { try await Task.sleep(for: .milliseconds(300)) } catch { return }
                let features = AppleViewModels.shared.nativeFeatures()
                guard !Task.isCancelled, features.canOpenExternalLibrary() else { return }
                let key = scope + "|" + artwork.url
                if PlexLibraryImages.shared.cached(key: key) == nil {
                    _ = try? await PlexLibraryImages.shared.image(artwork, address: artwork.url, key: key)
                }
            }
    }
}

struct TVServerPosterStyle: ButtonStyle {
    @Environment(\.isFocused) private var focused
    func makeBody(configuration: Configuration) -> some View {
        configuration.label.environment(\.serverPosterFocused, focused).opacity(configuration.isPressed ? 0.8 : 1).focusEffectDisabled()
    }
}

struct TVServerArtworkTile: View {
    let artwork: ServerLibraryArtwork?
    let title: String
    let scope: String
    var subtitle = ""
    var portrait = false
    @Environment(\.serverPosterFocused) private var focused
    var body: some View {
        VStack(alignment: portrait ? .center : .leading, spacing: 12) {
            ServerLibraryArtworkView(artwork: artwork, scope: scope)
                .frame(width: portrait ? 150 : 300, height: portrait ? 150 : 169)
                .clipShape(RoundedRectangle(cornerRadius: portrait ? 75 : 12))
                .overlay(RoundedRectangle(cornerRadius: portrait ? 75 : 12).strokeBorder(focused ? AppleAccessTheme.accent : .clear, lineWidth: 3))
            Text(title).font(AppleTypography.callout).lineLimit(2)
            if !subtitle.isEmpty { Text(subtitle).font(AppleTypography.caption).foregroundStyle(.secondary).lineLimit(2) }
        }.frame(width: portrait ? 180 : 300).padding(8)
    }
}

extension View {
    @ViewBuilder func tvServerBackdropProbe(position: CGFloat, offset: CGFloat) -> some View {
        #if DEBUG
        self.accessibilityElement(children: .ignore).accessibilityIdentifier("server.detail.backdrop")
            .accessibilityValue("content=\(position);offset=\(offset)")
            .accessibilityHidden(!ProcessInfo.processInfo.arguments.contains("--torve-tv-server-fixture"))
        #else
        self.accessibilityHidden(true)
        #endif
    }
}

struct TVServerTitle: View {
    let title: String
    let logo: ServerLibraryArtwork?
    let publicLogo: String?
    let scope: String
    @State private var logoReady = false
    var body: some View {
        ZStack(alignment: .leading) {
            Text(title).font(.system(size: 46, weight: .bold)).lineLimit(3).opacity(logoReady ? 0 : 1)
            if logo != nil || publicLogo != nil {
                ServerLibraryArtworkView(artwork: logo, scope: scope, publicURL: publicLogo, fit: true,
                    onImage: { logoReady = $0 != nil }).frame(maxWidth: 560).frame(height: 120)
            }
        }.frame(maxWidth: .infinity, alignment: .leading)
            .accessibilityRepresentation { Text(title).accessibilityIdentifier("server.detail.title") }
    }
}

/// Visible posters join a small, cancellable queue; server presentation always remains immediately usable.
@MainActor final class TVServerPosterMetadata: ObservableObject {
    private struct Snapshot { let item: MediaItem; let date: Date }
    private static var cache: [String: Snapshot] = [:]
    private static var active = 0
    @Published private var item: MediaItem?
    private var loadedKey: String?
    private static func key(_ seed: MediaItem, scope: String, language: String, apiKey: String) -> String {
        [AppleViewModels.shared.nativeFeatures().owner(), scope, seed.type.name, seed.id, language,
            ExtensionCardRatingsConfiguration.shared.revision, String(apiKey.hashValue)].joined(separator: "|")
    }
    static func cached(_ seed: MediaItem, scope: String, language: String, apiKey: String) -> MediaItem? {
        guard let value = cache[key(seed, scope: scope, language: language, apiKey: apiKey)], Date().timeIntervalSince(value.date) < 120 else { return nil }
        return value.item
    }
    func value(_ seed: MediaItem, scope: String, language: String, apiKey: String) -> MediaItem? {
        loadedKey == Self.key(seed, scope: scope, language: language, apiKey: apiKey) ? item : Self.cached(seed, scope: scope, language: language, apiKey: apiKey)
    }
    func load(_ seed: MediaItem, scope: String, language: String, apiKey: String) async {
        let key = Self.key(seed, scope: scope, language: language, apiKey: apiKey)
        if let cached = Self.cached(seed, scope: scope, language: language, apiKey: apiKey) { item = cached; loadedKey = key; return }
        do {
            try await Task.sleep(for: .milliseconds(400))
            while Self.active >= 2 { try await Task.sleep(for: .milliseconds(150)) }
        } catch { return }
        guard !Task.isCancelled else { return }
        Self.active += 1; defer { Self.active -= 1 }
        let features = AppleViewModels.shared.nativeFeatures(), owner = features.owner()
        guard features.canOpenExternalLibrary() else { return }
        let library = AppleViewModels.shared.resolve(name: "ServerLibrary") as! ServerLibrary
        let enriched = (try? await library.enrich(seed: seed, language: language)) ?? seed
        guard !Task.isCancelled, owner == features.owner(), key == Self.key(seed, scope: scope, language: language, apiKey: apiKey) else { return }
        item = enriched; loadedKey = key
        let rated = (try? await library.enrichRatings(seed: enriched, apiKey: apiKey)) ?? enriched
        guard !Task.isCancelled, features.canOpenExternalLibrary(), owner == features.owner(), key == Self.key(seed, scope: scope, language: language, apiKey: apiKey) else { return }
        item = rated; loadedKey = key; Self.cache[key] = Snapshot(item: rated, date: Date())
        if Self.cache.count > 128, let oldest = Self.cache.min(by: { $0.value.date < $1.value.date })?.key { Self.cache.removeValue(forKey: oldest) }
    }
}

struct TVServerChildren: View {
    let parent: ServerLibraryEntry
    let connection: ServerLibraryConnection
    let scope: String
    let open: (ServerLibraryEntry) -> Void
    let focus: FocusState<String?>.Binding
    var firstLoaded: (ServerLibraryEntry?) -> Void = { _ in }
    @StateObject private var store = TVServerLibraryStore()
    var body: some View {
        VStack(alignment: .leading, spacing: 22) {
            Text(LocalizedStringKey(parent.type == "season" ? "Episodes" : "Seasons")).font(AppleTypography.title2)
            ScrollView(.horizontal, showsIndicators: false) {
                LazyHStack(alignment: .top, spacing: 24) {
                    ForEach(store.state.entries, id: \.id) { child in
                        Button { open(child.withParent(parent: parent)) } label: {
                            TVServerPoster(entry: child, scope: scope, serverTitle: connection.title).frame(width: parent.type == "season" ? 320 : 200)
                        }.buttonStyle(TVServerPosterStyle()).focused(focus, equals: "child." + child.id)
                            .accessibilityIdentifier("server.child." + child.id)
                    }
                    if store.state.nextOffset != nil { Button("Load more") { store.vm.loadMore() }.disabled(store.state.isLoading) }
                }.padding(8)
            }.focusSection()
            if store.state.isLoading { ProgressView("Loading library…") }
            if store.state.error != nil { Button("Try again") { store.vm.reload() } }
        }.onChange(of: store.state.entries, initial: true) { _, values in firstLoaded(values.first.map { $0.withParent(parent: parent) }) }
        .task(id: scope + "|" + parent.id) {
            store.vm.open(provider: connection.provider, serverUrl: connection.url, parentId: parent.id,
                personId: nil, configurationRevision: scope)
        }
    }
}
