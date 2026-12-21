import Foundation
import CryptoKit
import SwiftUI
import shared

// Only an origin is stored. Paths are relative to that origin and take numeric TMDB IDs.
struct WatchWebsite: Codable, Equatable, Identifiable {
    let origin: String
    var movie = "/movie/{tmdb}"
    var series = "/tv/{tmdb}?s={season}&e={episode}"
    var id: String { "web:" + origin }
    var name: String { URL(string: origin)?.host ?? origin }

    static func make(address: String, movie: String, series: String) -> Self? {
        let input = address.trimmingCharacters(in: .whitespacesAndNewlines)
        let normalized = input.contains("://") ? input : "https://" + input
        guard let parts = URLComponents(string: normalized), parts.scheme?.lowercased() == "https",
              let host = parts.host, host.contains("."), !host.contains("%"),
              parts.user == nil, parts.password == nil, parts.port == nil,
              parts.query == nil, parts.fragment == nil, ["", "/"].contains(parts.path),
              let origin = parts.url?.absoluteString.trimmingCharacters(in: CharacterSet(charactersIn: "/"))
        else { return nil }
        let site = Self(origin: origin.lowercased(), movie: movie, series: series)
        guard movie.contains("{tmdb}"), series.contains("{tmdb}"), series.contains("{season}"),
              series.contains("{episode}"), site.link(tmdb: 1, isSeries: false) != nil,
              site.link(tmdb: 1, isSeries: true, season: 1, episode: 1) != nil else { return nil }
        return site
    }

    func link(tmdb: Int, isSeries: Bool, season: Int32? = nil, episode: Int32? = nil) -> URL? {
        guard tmdb > 0 else { return nil }
        var path = isSeries ? series : movie
        if isSeries {
            guard let season, season >= 0, let episode, episode > 0 else { return nil }
            path = path.replacingOccurrences(of: "{season}", with: String(season))
                       .replacingOccurrences(of: "{episode}", with: String(episode))
        }
        path = path.replacingOccurrences(of: "{tmdb}", with: String(tmdb))
        guard path.hasPrefix("/"), !path.hasPrefix("//"), !path.contains(".."),
              path.range(of: #"^[a-zA-Z0-9._/?=&~-]+$"#, options: .regularExpression) != nil,
              let url = URL(string: origin + path), url.scheme == "https", url.host == name,
              url.user == nil, url.password == nil, url.port == nil else { return nil }
        return url
    }
}

struct WatchNowOrder: Codable, Equatable {
    enum Mode: String, Codable, CaseIterable {
        case automatic = "Automatic", custom = "My order", ask = "Ask every time"
    }
    var mode: Mode = .automatic
    var sites: [WatchWebsite] = []
    var order: [String] = []
    static let builtins = ["offline", "plex", "jellyfin", "emby", "extensions"]
    var ids: [String] { ordered(Self.builtins + sites.map(\.id)) }
    func ordered(_ available: [String]) -> [String] {
        var seen = Set<String>()
        return (order + available).filter { available.contains($0) && seen.insert($0).inserted }
    }
    func label(_ key: String) -> String {
        switch key {
        case "offline": return "Downloads"
        case "plex": return "Plex"
        case "jellyfin": return "Jellyfin"
        case "emby": return "Emby"
        case "extensions": return "Streaming extensions"
        default: return sites.first { $0.id == key }?.name ?? "Website"
        }
    }
    func decision(_ available: [String]) -> String? {
        guard mode != .automatic else { return nil }
        let matches = ordered(available)
        if mode == .ask && matches.count > 1 { return nil }
        return matches.first
    }
}

@MainActor final class WatchNowStore: ObservableObject {
    static let shared = WatchNowStore()
    @Published private var cache: [String: WatchNowOrder] = [:]
    private func key(_ owner: String) -> String {
        "watchNow.order." + SHA256.hash(data: Data(owner.utf8)).map { String(format: "%02x", $0) }.joined()
    }
    func read(_ owner: String) -> WatchNowOrder {
        guard !owner.isEmpty else { return WatchNowOrder() }
        if let value = cache[owner] { return value }
        guard let data = UserDefaults.standard.data(forKey: key(owner)),
              let value = try? JSONDecoder().decode(WatchNowOrder.self, from: data) else { return WatchNowOrder() }
        return value
    }
    func save(_ value: WatchNowOrder, owner: String) {
        guard !owner.isEmpty, owner == AppleViewModels.shared.nativeFeatures().owner(),
              let data = try? JSONEncoder().encode(value) else { return }
        UserDefaults.standard.set(data, forKey: key(owner))
        cache[owner] = value
    }
}

struct WatchNowSettings: View {
    @ObservedObject private var preferences = ApplePreferencesStore.shared
    @ObservedObject private var family = AppleFamilyStore.shared
    @ObservedObject private var store = WatchNowStore.shared
    @State private var addingSite = false
    private var owner: String { AppleViewModels.shared.nativeFeatures().owner() }
    private var selection: WatchNowOrder { store.read(owner) }
    private var keys: [String] {
        #if os(tvOS)
        return selection.ids.filter { $0 != "offline" && !$0.hasPrefix("web:") }
        #else
        return selection.ids
        #endif
    }
    private func change(_ update: (inout WatchNowOrder) -> Void) {
        var next = selection
        update(&next)
        store.save(next, owner: owner)
    }
    private func move(_ source: String, _ amount: Int) {
        guard let index = keys.firstIndex(of: source), keys.indices.contains(index + amount) else { return }
        var order = keys
        order.swapAt(index, index + amount)
        change { $0.order = order; $0.mode = .custom }
    }
    private func status(_ source: String) -> String? {
        let state = preferences.state
        switch source {
        case "extensions": return state.hasStreamAddon ? nil : "Not connected"
        case "plex", "jellyfin", "emby":
            return state.serverLibraries.contains { $0.provider == source } ? nil : "Not connected"
        case "offline": return "When saved on this device"
        default: return "Opens in browser"
        }
    }
    var body: some View {
        let access = family.state.access
        Group {
            if preferences.state.personalDataUserId == owner, !owner.isEmpty, access.loaded, !access.isKids, !access.needsUnlock {
                List {
                    Section {
                        ForEach(WatchNowOrder.Mode.allCases, id: \.self) { mode in
                            Button {
                                change { $0.mode = mode }
                            } label: {
                                HStack {
                                    Text(LocalizedStringKey(mode.rawValue))
                                    Spacer()
                                    if selection.mode == mode { Image(systemName: "checkmark").foregroundStyle(AppleAccessTheme.accent) }
                                }.contentShape(Rectangle())
                            }
                            .accessibilityAddTraits(selection.mode == mode ? .isSelected : [])
                            .accessibilityIdentifier("watchNow.\(mode)")
                        }
                    } footer: {
                        Text("Applies to this profile on this device. Choosing a source manually overrides this order.")
                    }
                    if selection.mode == .custom {
                        Section {
                            ForEach(keys, id: \.self) { source in
                                HStack(spacing: 12) {
                                    Text("\((keys.firstIndex(of: source) ?? 0) + 1)").monospacedDigit()
                                        .foregroundStyle(AppleAccessTheme.accent)
                                    VStack(alignment: .leading, spacing: 3) {
                                        Text(selection.label(source))
                                        if let text = status(source) { Text(LocalizedStringKey(text)).font(.caption).foregroundStyle(.secondary) }
                                    }
                                    Spacer()
                                    moveButton(source, up: true)
                                    moveButton(source, up: false)
                                }
                            }
                        } header: { Text("First choice to last") } footer: {
                            Text("Torve skips unavailable copies. Extensions search using your playback settings.")
                        }
                    }
                    WatchNowQualitySection()
                    #if os(iOS)
                    Section {
                        ForEach(selection.sites) { site in
                            HStack {
                                Label(site.name, systemImage: "safari")
                                Spacer()
                                Button(role: .destructive) {
                                    change { value in
                                        value.sites.removeAll { $0 == site }
                                        value.order.removeAll { $0 == site.id }
                                    }
                                } label: { Image(systemName: "trash").frame(width: 44, height: 44) }
                                .buttonStyle(.borderless).accessibilityLabel("Remove \(site.name)")
                            }
                        }
                        Button { addingSite = true } label: { Label("Add website", systemImage: "plus") }
                            .accessibilityIdentifier("watchNow.website")
                    } header: { Text("Websites") } footer: {
                        Text("Use a website that supports TMDB links. Open it from the title menu, or include it in My order.")
                    }
                    #endif
                }
                #if os(iOS)
                .tint(AppleAccessTheme.accent)
                .sheet(isPresented: $addingSite) {
                    WatchWebsiteForm { site in
                        change { value in
                            if let index = value.sites.firstIndex(where: { $0.id == site.id }) { value.sites[index] = site }
                            else { value.order = value.ids + [site.id]; value.sites.append(site) }
                        }
                    }.id(owner)
                }
                #endif
            } else {
                ContentUnavailableView("Watch Now", systemImage: "lock", description: Text("Use an unlocked adult profile to change source priority."))
            }
        }.navigationTitle("Watch Now")
    }

    private func moveButton(_ source: String, up: Bool) -> some View {
        Button { move(source, up ? -1 : 1) } label: {
            Image(systemName: up ? "arrow.up" : "arrow.down").frame(minWidth: 44, minHeight: 44)
        }
        #if os(iOS)
        .buttonStyle(.borderless)
        #else
        .buttonStyle(TVSettingsButtonStyle(expanded: false))
        #endif
        .disabled(source == (up ? keys.first : keys.last))
        .accessibilityIdentifier("watchNow.\(source).\(up ? "up" : "down")")
        .accessibilityLabel(up ? "Move \(selection.label(source)) up" : "Move \(selection.label(source)) down")
    }
}

#if os(iOS)
private struct WatchWebsiteForm: View {
    var add: (WatchWebsite) -> Void
    @Environment(\.dismiss) private var dismiss
    @State private var address = ""
    @State private var movie = "/movie/{tmdb}"
    @State private var series = "/tv/{tmdb}?s={season}&e={episode}"
    private var site: WatchWebsite? { WatchWebsite.make(address: address, movie: movie, series: series) }
    var body: some View {
        NavigationStack {
            Form {
                Section {
                    TextField("https://example.org", text: $address).keyboardType(.URL).accessibilityIdentifier("watchNow.address")
                } header: { Text("Website address") } footer: {
                    Text("Enter a trusted HTTPS domain without any passwords or private links. Only the title ID and episode numbers are shared when you open it.")
                }
                Section {
                    LabeledContent("Movie") { TextField("Movie path", text: $movie, axis: .vertical) }
                    LabeledContent("Series") { TextField("Episode path", text: $series, axis: .vertical) }
                } header: { Text("TMDB link format") } footer: {
                    Text("Use {tmdb} for the title ID. Series also need {season} and {episode}. Playback and sign-in happen in the browser.")
                }
                if !address.isEmpty && site == nil { Text("Check the domain and link format. Paths must start with a single slash.").foregroundStyle(.secondary) }
            }
            .autocorrectionDisabled().textInputAutocapitalization(.never)
            .navigationTitle("Add website").navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("Cancel") { dismiss() } }
                ToolbarItem(placement: .confirmationAction) {
                    Button("Save") { if let site { add(site); dismiss() } }.disabled(site == nil)
                }
            }
        }
    }
}
#endif

private struct WatchNowQualitySection: View {
    @ObservedObject private var preferences = ApplePreferencesStore.shared
    private var rules: WatchNowQuality { preferences.state.watchNowQuality }
    private let sizes: [Int32] = [0, 256, 512, 1024, 2048, 3072, 4096, 5120, 6144, 8192, 10240,
                                  12288, 15360, 20480, 25600, 30720, 40960, 51200, 61440, 81920, 102400]
    private func selection(_ key: KeyPath<WatchNowQuality, Int32>) -> Binding<Int32> {
        Binding(get: { rules[keyPath: key] }, set: { value in
            let current = rules
            preferences.vm.setWatchNowQuality(preferred: key == \.preferred ? value : current.preferred,
                torrent: key == \.torrent ? value : current.torrent, minMb: key == \.minMb ? value : current.minMb,
                maxMb: key == \.maxMb ? value : current.maxMb)
        })
    }

    private func sizeLabel(_ mb: Int32) -> String {
        if mb == 0 { return "No limit" }
        return mb < 1024 ? "\(mb) MB" : "\(mb / 1024) GB"
    }
    private func quality(_ title: LocalizedStringKey, _ key: KeyPath<WatchNowQuality, Int32>) -> some View {
        Picker(title, selection: selection(key)) {
            Text(key == \.preferred ? "Automatic" : "Same as above").tag(Int32(0))
            Text("4K").tag(Int32(2160))
            Text("1080p").tag(Int32(1080))
            Text("720p").tag(Int32(720))
        }
        .accessibilityIdentifier(key == \.preferred ? "watchNow.quality" : "watchNow.torrentQuality")
    }

    var body: some View {
        Section {
            quality("Preferred quality", \.preferred)
            #if os(iOS)
            PlexQualityToggle(owner: AppleViewModels.shared.nativeFeatures().owner())
            #endif
        } header: { Text("Video versions") } footer: {
            #if os(iOS)
            Text("Preferred quality sets the starting version. On Plex, Automatic can step down if playback stalls. Choosing a quality in the player locks it for this video.")
            #else
            Text("Prefer this version on Plex, Jellyfin, Emby and streaming extensions. If missing, try the nearest lower quality first.")
            #endif
        }
        Section {
            quality("Quality", \.torrent)
            Picker("Minimum size", selection: selection(\.minMb)) {
                ForEach(sizes.filter { rules.maxMb == 0 || $0 <= rules.maxMb }, id: \.self) { Text(sizeLabel($0)).tag($0) }
            }.accessibilityIdentifier("watchNow.minimum")
            Picker("Maximum size", selection: selection(\.maxMb)) {
                ForEach(sizes.filter { $0 == 0 || $0 >= rules.minMb }, id: \.self) { Text(sizeLabel($0)).tag($0) }
            }.accessibilityIdentifier("watchNow.maximum")
            if rules.torrent == 2160 || (rules.torrent == 0 && rules.preferred == 2160) {
                Toggle("Allow 4K extension autoplay", isOn: Binding(get: { preferences.state.allow4kAuto },
                    set: { preferences.vm.setAllow4kAuto(enabled: $0) }))
            }
        } header: { Text("Torrent and cached file autoplay") } footer: {
            Text("Limits apply per file. When a limit is set, files with unknown sizes require manual selection. Your playback quality and network limits still apply.")
        }
    }
}
