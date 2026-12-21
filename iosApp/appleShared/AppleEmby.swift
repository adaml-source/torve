import SwiftUI
import shared

struct AppleEmbyConnectionFields: View {
    @ObservedObject private var preferences = ApplePreferencesStore.shared
    @ObservedObject private var family = AppleFamilyStore.shared
    @State private var server = ""
    @State private var name = ""
    @State private var username = ""
    @State private var password = ""

    var body: some View {
        let state = preferences.state
        let access = family.state.access
        if state.personalDataUserId == nil || !access.loaded || access.isKids || access.needsUnlock {
            Text("Emby connections are available to signed-in adult profiles.")
        } else {
            ForEach(state.embyServers, id: \.url) { connection in
                VStack(alignment: .leading, spacing: 6) {
                    Text(connection.name).font(AppleTypography.headline)
                    Label("Saved to this profile", systemImage: "checkmark").font(AppleTypography.subheadline).foregroundStyle(.secondary)
                    Button("Remove server", role: .destructive) { preferences.vm.disconnectEmby(serverUrl: connection.url) }
                        .disabled(state.embyBusy)
                }
            }
            #if os(tvOS)
            TVSettingsField("Emby server URL", text: $server)
            TVSettingsField("Server name (optional)", text: $name)
            TVSettingsField("Username", text: $username)
            TVSettingsField("Password", text: $password, secure: true)
            #else
            TextField("Emby server URL", text: $server).appleTVTextEntry("Emby server URL", text: $server).keyboardType(.URL).textInputAutocapitalization(.never).autocorrectionDisabled()
            TextField("Server name (optional)", text: $name).appleTVTextEntry("Server name (optional)", text: $name)
            TextField("Username", text: $username).appleTVTextEntry("Username", text: $username).textInputAutocapitalization(.never).autocorrectionDisabled()
            SecureField("Password", text: $password).appleTVTextEntry("Password", text: $password, secure: true)
            #endif
            Button("Save Emby server") {
                preferences.vm.connectEmby(serverUrl: server, username: username, password: password, name: name)
                password = ""
            }.onChange(of: state.embyConnectionRevision) { _, _ in
                if state.embyStatusMessage == "Connected to Emby." {
                    server = ""; name = ""; username = ""
                }
            }.disabled(state.embyBusy || server.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty ||
                username.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
            if state.embyBusy { ProgressView() }
            if let message = state.embyStatusMessage { AppleUIText(message).foregroundStyle(.secondary) }
        }
    }
}

struct AppleEmbyTitleLookup {
    let key: String
    let availability: EmbyAvailability

    @MainActor static func key(item: MediaItem?, state: SettingsUiState) -> String? {
        guard let item, let owner = state.personalDataUserId, !state.embyServerUrl.isEmpty,
              !item.isContentPlaceholder, !item.isStubDetail, item.catalogueNotice == nil,
              AppleViewModels.shared.nativeFeatures().canOpenExternalLibrary() else { return nil }
        return [owner, state.embyServerUrl, String(state.embyConnectionRevision), item.id,
                item.type.name, item.tmdbId?.stringValue ?? "", item.imdbId ?? ""].joined(separator: "|")
    }

    @MainActor static func load(key: String?, item: MediaItem?) async -> AppleEmbyTitleLookup? {
        guard let key, let item else { return nil }
        let features = AppleViewModels.shared.nativeFeatures()
        let owner = features.owner()
        guard let value = try? await features.embyAvailability(item: item), !Task.isCancelled,
              features.owner() == owner, features.canOpenExternalLibrary() else { return nil }
        return AppleEmbyTitleLookup(key: key, availability: value)
    }

    func hasCopy(isSeries: Bool, season: Int32?, episode: Int32?) -> Bool {
        guard isSeries else { return availability.titleAvailable }
        guard let season, let episode else { return false }
        return availability.episodeKeys.contains("s\(season)e\(episode)")
    }
}

struct AppleEmbyBadge: View {
    let available: Bool
    var provider = "Emby"
    var compact = false
    var body: some View {
        let tint: Color = available ? .green : .red
        Text(provider)
            #if os(tvOS)
            .font(AppleTypography.caption.weight(.semibold))
            #else
            .font(compact ? .system(size: 10, weight: .semibold) : .caption2.weight(.semibold))
            #endif
            .foregroundStyle(tint)
            .padding(.horizontal, compact ? 4 : 5).padding(.vertical, compact ? 2 : 3)
            .background(.black.opacity(0.9), in: RoundedRectangle(cornerRadius: 5))
            .overlay { RoundedRectangle(cornerRadius: 5).strokeBorder(tint.opacity(0.7)) }
            .accessibilityLabel(available ? Text("Available on \(provider)") : Text("Unavailable on \(provider)"))
            .accessibilityIdentifier("detail.\(provider.lowercased())")
    }
}

struct AppleJellyfinTitleLookup {
    let key: String
    let availability: LibraryServerAvailability

    @MainActor static func key(item: MediaItem?, state: SettingsUiState) -> String? {
        guard let item, let owner = state.personalDataUserId, state.jellyfinConfigured,
              AppleViewModels.shared.nativeFeatures().canOpenExternalLibrary() else { return nil }
        return [owner, state.jellyfinServerUrl, state.selectedJellyfinUserId ?? "", String(state.jellyfinServerRevision),
                item.id, item.type.name, item.tmdbId?.stringValue ?? "", item.imdbId ?? ""].joined(separator: "|")
    }

    @MainActor static func load(key: String?, item: MediaItem?) async -> AppleJellyfinTitleLookup? {
        guard let key, let item else { return nil }
        let features = AppleViewModels.shared.nativeFeatures()
        let owner = features.owner()
        guard let value = try? await features.jellyfinAvailability(item: item), !Task.isCancelled,
              features.owner() == owner, features.canOpenExternalLibrary() else { return nil }
        return AppleJellyfinTitleLookup(key: key, availability: value)
    }

    func hasCopy(isSeries: Bool, season: Int32?, episode: Int32?) -> Bool {
        guard isSeries else { return availability.playableKeys.contains("movie") }
        guard let season, let episode else { return false }
        return availability.playableKeys.contains("s\(season)e\(episode)")
    }
}
