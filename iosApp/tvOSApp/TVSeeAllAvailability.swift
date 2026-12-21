import SwiftUI
import shared

/// Snapshot rows resolve through the existing metadata cache, using real IDs.
struct TVRowLibraryAvailability: View {
    let row: TVRow
    @ObservedObject private var metadata = TVFocusPreviewMetadata.shared
    @ObservedObject private var preferences = ApplePreferencesStore.shared
    private var configured: Bool {
        preferences.state.plexConnected || preferences.state.jellyfinConfigured || !preferences.state.embyServerUrl.isEmpty
    }
    var body: some View {
        Group {
            if let item = metadata.item(row) { TVSeeAllAvailability(item: item) }
            else { Color.clear.frame(height: configured ? 32 : 0) }
        }.task(id: metadata.key(row)) {
            if configured { await metadata.warm(row, force: true) }
        }
    }
}

/// Connected-library status belongs to the focused title's hero, never its poster.
struct TVSeeAllAvailability: View {
    let item: MediaItem
    @ObservedObject private var preferences = ApplePreferencesStore.shared
    @ObservedObject private var family = AppleFamilyStore.shared
    @State private var plex: (key: String, available: Bool, languages: [String])?
    @State private var jellyfin: AppleJellyfinTitleLookup?
    @State private var emby: AppleEmbyTitleLookup?
    private var allowed: Bool { family.state.access.loaded && !family.state.access.isKids && !family.state.access.needsUnlock }
    private var jellyfinKey: String? { allowed ? AppleJellyfinTitleLookup.key(item: item, state: preferences.state) : nil }
    private var embyKey: String? { allowed ? AppleEmbyTitleLookup.key(item: item, state: preferences.state) : nil }
    private var plexKey: String? {
        let state = preferences.state, features = AppleViewModels.shared.nativeFeatures()
        guard allowed, state.plexConnected, features.canOpenExternalLibrary(), !item.isContentPlaceholder,
              !item.isStubDetail, item.catalogueNotice == nil else { return nil }
        return [features.owner(), String(state.plexServerRevision), state.plexServerUrl,
                state.plexServers.map(\.url).joined(separator: ","), item.id, item.type.name,
                item.tmdbId?.stringValue ?? "", item.imdbId ?? ""].joined(separator: "|")
    }
    var body: some View {
        HStack(spacing: 14) {
            if let key = plexKey {
                badge("Plex", available: plex?.key == key ? plex?.available : nil,
                    languages: plex?.key == key ? plex?.languages ?? [] : [])
            }
            if let key = jellyfinKey {
                badge("Jellyfin", available: jellyfin?.key == key ? jellyfin?.availability.titleAvailable?.boolValue : nil)
            }
            if let key = embyKey {
                badge("Emby", available: emby?.key == key ? emby?.availability.titleStatus?.boolValue : nil)
            }
        }.frame(height: 32, alignment: .leading)
            .task(id: plexKey) {
                let key = plexKey
                guard let key else { plex = nil; return }
                do { try await Task.sleep(for: .milliseconds(200)) } catch { return }
                let features = AppleViewModels.shared.nativeFeatures()
                let value = try? await features.plexAvailability(item: item, season: 0, episodes: [])
                guard !Task.isCancelled, key == plexKey else { return }
                plex = value.map { (key, $0.titleAvailable, []) }
                guard value?.titleAvailable == true, item.type == .movie,
                      let match = try? await features.plexCatalogMatch(item: item) else { return }
                let languages = (try? await features.plexMovieAudioLanguages(item: item, match: match)) ?? []
                guard !Task.isCancelled, key == plexKey else { return }
                plex = (key, true, languages)
            }
            .task(id: jellyfinKey) {
                let key = jellyfinKey
                do { try await Task.sleep(for: .milliseconds(200)) } catch { return }
                let value = await AppleJellyfinTitleLookup.load(key: key, item: item)
                if !Task.isCancelled, key == jellyfinKey { jellyfin = value }
            }
            .task(id: embyKey) {
                let key = embyKey
                do { try await Task.sleep(for: .milliseconds(200)) } catch { return }
                let value = await AppleEmbyTitleLookup.load(key: key, item: item)
                if !Task.isCancelled, key == embyKey { emby = value }
            }
    }
    private func badge(_ provider: String, available: Bool?, languages: [String] = []) -> some View {
        let tint: Color = available.map { $0 ? .green : .red } ?? AppleAccessTheme.muted
        let options = SourceLanguages.shared.allOptions()
        let flags = Array(Set(languages.compactMap { code in
            SourceLanguages.shared.normalize(value: code).flatMap { normalized in options.first { $0.code == normalized }?.flag }
        })).sorted()
        return HStack(spacing: 8) {
            Text(provider).font(AppleTypography.caption.weight(.semibold)).foregroundStyle(tint)
            ForEach(Array(flags.prefix(3)), id: \.self) { Text($0).font(AppleTypography.caption) }
        }.padding(.horizontal, 8).padding(.vertical, 3)
            .background(.black.opacity(0.75), in: RoundedRectangle(cornerRadius: 6))
            .overlay { RoundedRectangle(cornerRadius: 6).strokeBorder(tint.opacity(0.7)) }
            .accessibilityElement(children: .ignore)
            .accessibilityLabel(Text(available.map { $0 ? "Available on \(provider)" : "Unavailable on \(provider)" } ?? "\(provider) availability not confirmed"))
            .accessibilityValue(Text(flags.joined(separator: " ")))
            .accessibilityIdentifier("seeAll.hero." + provider.lowercased())
    }
}
