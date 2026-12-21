import SwiftUI
import shared

struct SettingsScreen: View {
    var group: SettingsGroup? = nil
    @StateObject private var wrapper = SettingsViewModelWrapper()
    @StateObject private var profiles = ProfileViewModelWrapper()
    @ObservedObject private var preferences = ApplePreferencesStore.shared
    @ObservedObject private var accountSync = AppleAccountSyncStore.shared
    @ObservedObject private var health = AppleHealthStore.shared

    @State private var showClearCacheConfirmation = false
    @State private var aiKey = ""
    @State private var personalTmdbKey = ""
    @State private var personalTmdbConfigured = false
    @State private var personalTmdbBusy = false
    @State private var personalTmdbError: String?

    var body: some View {
        AppleFamilySettingsGuard {
        Group {
            if group == .playback { PlaybackSettingsScreen() }
            else if let group { settingsPage(group) }
            else { directory }
        }
        .applePersonalBackground()
        }
    }

    private var directory: some View {
        List {
            Section {
                NavigationLink(value: Route.profile) {
                    HStack(spacing: 14) {
                        Image(systemName: "face.smiling").font(.title2).foregroundStyle(.black)
                            .frame(width: 42, height: 42).background(AppleAccessTheme.accent, in: Circle())
                        VStack(alignment: .leading, spacing: 4) {
                            Group {
                                if let profile = profiles.state.activeProfile { Text(profile.name) }
                                else { Text("Profile") }
                            }.font(.headline)
                            Text("Manage profiles").font(.subheadline).foregroundStyle(.secondary)
                        }
                    }.padding(.vertical, 10)
                }.listRowBackground(Color.clear).accessibilityIdentifier("settings.profile")
            }
            Section {
                NavigationLink { AppleFamilyControlsScreen() } label: {
                    HStack(spacing: 14) {
                        Image(systemName: "person.2").font(.title3).frame(width: 26).foregroundStyle(AppleAccessTheme.action)
                        Text("Profiles & Family").font(.body.weight(.semibold))
                    }.padding(.vertical, 12)
                }.listRowBackground(Color.clear)
                ForEach(SettingsGroup.allCases) { group in
                    NavigationLink(value: Route.settingsGroup(group)) {
                        HStack(alignment: .top, spacing: 14) {
                            Image(systemName: group.icon).font(.title3).foregroundStyle(AppleAccessTheme.action)
                                .frame(width: 26).padding(.top, 2)
                            VStack(alignment: .leading, spacing: 4) {
                                Text(LocalizedStringKey(group.title)).font(.body.weight(.medium))
                                Text(LocalizedStringKey(group.summary)).font(.subheadline).foregroundStyle(.secondary)
                                    .fixedSize(horizontal: false, vertical: true)
                            }
                        }.padding(.vertical, 6)
                    }.listRowBackground(Color.clear).accessibilityIdentifier("settings.group.\(group.rawValue)")
                }
            }
        }
        .listStyle(.plain).scrollContentBackground(.hidden)
        .localizedNavigationTitle("Settings").navigationBarTitleDisplayMode(.inline)
        .onAppear { profiles.loadProfiles() }
    }

    private func settingsPage(_ group: SettingsGroup) -> some View {
        List {
            switch group {
            case .account:
                Section {
                    NavigationLink { AppleFamilyControlsScreen() } label: { Label("Profiles & Family", systemImage: "person.2") }
                    NavigationLink(value: Route.profile) { Label("Profiles", systemImage: "person.2") }
                    NavigationLink(value: Route.profileTab) { Label("Profile & statistics", systemImage: "chart.bar") }
                    NavigationLink { AppleSubscriptionView() } label: { Label("Subscription", systemImage: "checkmark.seal") }
                }
                accountSection
            case .connections:
                mediaServers
                Section("Storage") {
                    NavigationLink { AppleStorageView() } label: { Label("Cloud storage", systemImage: "externaldrive") }
                }
                Section("Catalogues & playback sources") {
                    NavigationLink(value: Route.addonManager) {
                        Label("Extensions", systemImage: "puzzlepiece.extension")
                    }
                    NavigationLink(value: Route.mdbListSettings) {
                        Label("MDBList catalogues", systemImage: "list.star")
                    }
                    NavigationLink(value: Route.usenetSettings) {
                        Label("Usenet indexers & playback", systemImage: "server.rack")
                    }.accessibilityIdentifier("settings.usenet")
                }
                servicesSection
            case .appearance:
                appearanceSection
                contentSection
                Section {
                    NavigationLink(value: Route.ratingSettings) { Label("Ratings", systemImage: "star.leadinghalf.filled") }
                }
            case .playback:
                EmptyView() // Rendered by the canonical PlaybackSettingsScreen above.
            case .downloads:
                Section {
                    DownloadFolderButton()
                    NavigationLink(value: Route.downloads) { Label("Downloads", systemImage: "arrow.down.circle") }
                    NavigationLink(value: Route.downloadCatalogue) { Label("Download catalogue", systemImage: "externaldrive") }
                }
                storageSection
            case .advanced:
                dataSection
                aiSection
                aboutSection
            }
        }
        .localizedNavigationTitle(group.title)
        .onAppear { if group == .connections { wrapper.viewModel.refreshSettings() } }
        .confirmationDialog("Clear Cache?", isPresented: $showClearCacheConfirmation) {
            Button("Clear", role: .destructive) {
                wrapper.viewModel.clearCache()
                Task { await ExtensionCatalogueCache.shared.clear(); await AppleArtworkCache.shared.clear() }
            }
        } message: {
            Text("This will clear all cached images and metadata. Your saved data will not be affected.")
        }
    }

    // MARK: - Quick Links

    private func connectionLabel(_ title: String, icon: String, route: Route, connected: Bool? = nil) -> some View {
        HStack {
            VStack(alignment: .leading, spacing: 6) {
                Label(LocalizedStringKey(title), systemImage: icon)
                if let entry = health.attention(for: route).first {
                    AppleUIText(entry.message ?? "Open settings to update this connection.")
                        .font(.caption).foregroundStyle(.secondary).lineLimit(2)
                }
            }
            Spacer()
            if !health.attention(for: route).isEmpty { AppleConnectionWarningBadge() }
            else if let connected {
                Text(LocalizedStringKey(connected ? "Connected" : "Not connected"))
                    .font(.caption).foregroundStyle(connected ? SVColor.emerald : Color.secondary)
            }
        }
    }


    // MARK: - Account

    private var accountSection: some View {
        Section("Account") {
            NavigationLink(value: Route.account) {
                HStack {
                    VStack(alignment: .leading, spacing: 6) {
                        Label("Account & Sync", systemImage: "person.crop.circle")
                        if accountSync.isRunning || accountSync.needsAttention {
                            AppleUIText(accountSync.progress.message).font(.caption).foregroundStyle(.secondary)
                        }
                    }
                    Spacer()
                    if accountSync.isRunning { ProgressView() }
                    else if accountSync.needsAttention { AppleConnectionWarningBadge() }
                }
            }.accessibilityIdentifier("settings.account")
            NavigationLink(value: Route.devices) {
                Label("Devices", systemImage: "laptopcomputer.and.iphone")
            }
            NavigationLink(value: Route.manageDevices) {
                Label("Manage Devices", systemImage: "desktopcomputer")
            }
            // Recovery card surfaces only when 2+ transferable provider
            // categories have no local credentials. Self-hides otherwise.
            // Its "Receive credentials" button is a NavigationLink to
            // Route.transferReceive — works inside this NavigationStack.
            RestoreSetupRecoveryCard()
            NavigationLink(value: Route.transferSend) {
                Label("Send credentials to another device", systemImage: "square.and.arrow.up.on.square")
            }
            NavigationLink(value: Route.transferReceive) {
                Label("Receive credentials from another device", systemImage: "square.and.arrow.down.on.square")
            }
            NavigationLink(value: Route.transferDiagnostics) {
                Label("Transfer diagnostics", systemImage: "stethoscope")
            }
        }
    }

    // MARK: - Content

    private var contentSection: some View {
        Section("Content") {
            NavigationLink(value: Route.homeLayout) {
                Label("Home Layout", systemImage: "square.grid.2x2")
            }.accessibilityIdentifier("settings.homeLayout")
            NavigationLink(value: Route.streamingServices) {
                Label("Streaming Services", systemImage: "play.tv")
            }
            NavigationLink(value: Route.customSectionEditor) {
                Label("Custom Sections", systemImage: "rectangle.stack")
            }
        }
    }

    // MARK: - Services

    private var mediaServers: some View {
        Section {
            serverLink("Plex", count: preferences.state.plexServers.count,
                       connected: preferences.state.plexAccountConnected) { ApplePlexServerSettings() }
            serverLink("Jellyfin", count: preferences.state.jellyfinServers.count,
                       connected: wrapper.state.jellyfinSaved) { AppleJellyfinServerSettings() }
            serverLink("Emby", count: preferences.state.embyServers.count) { AppleEmbyConnectionFields() }
        } header: {
            Text("Media servers")
        } footer: {
            Text("Connect a server to browse its movies and shows in Library. Extensions can add catalogues or playback sources separately.")
        }
    }

    private func serverLink<Fields: View>(_ name: String, count: Int, connected: Bool = false,
                                         @ViewBuilder fields: @escaping () -> Fields) -> some View {
        NavigationLink {
            AppleFamilySettingsGuard {
                List {
                    Section {
                        fields().id(preferences.state.personalDataUserId)
                    }
                    if name == "Jellyfin" {
                        NavigationLink(value: Route.integrations) {
                            Label("Browsing & account settings", systemImage: "person.crop.circle")
                        }
                    }
                    if count > 0 {
                        Label("Open Library and select your server to browse.", systemImage: "books.vertical")
                            .font(.subheadline).foregroundStyle(.secondary)
                    }
                }.navigationTitle(name).navigationBarTitleDisplayMode(.inline)
            }
        } label: {
            HStack {
                Label(name, systemImage: "externaldrive.connected.to.line.below")
                Spacer()
                Group {
                    if count > 0 { Text("Saved · \(count)") }
                    else if connected { Text("Account linked") }
                    else { Text("Set up") }
                }.font(.subheadline).foregroundStyle(.secondary)
            }.frame(minHeight: 44)
        }.accessibilityIdentifier("settings.server.\(name)")
    }

    @ViewBuilder private var servicesSection: some View {
        Section {
            NavigationLink(value: Route.traktSettings) {
                connectionLabel("Trakt.tv", icon: "list.bullet", route: .traktSettings, connected: wrapper.state.traktConnected)
            }
            NavigationLink(value: Route.simklSettings) {
                connectionLabel("SIMKL", icon: "chart.bar", route: .simklSettings, connected: wrapper.state.simklConnected)
            }
        } header: {
            Text("Watch history & progress")
        } footer: {
            Text("Continue Watching uses this profile’s progress. Open a tracking account to check its sync settings.")
        }
        Section("Live TV & devices") {
            NavigationLink(value: Route.channelsSettings) {
                Label("Channels", systemImage: "antenna.radiowaves.left.and.right")
            }.accessibilityIdentifier("settings.channels")
            NavigationLink(value: Route.webReplaySettings) { Label("Sports Replays", systemImage: "sportscourt") }
                .accessibilityIdentifier("settings.webReplays")
            NavigationLink(value: Route.companion) { Label("TV companion", systemImage: "appletvremote.gen1") }
                .accessibilityIdentifier("settings.tvCompanion")
        }
        Section("Advanced") {
            NavigationLink(value: Route.integrations) {
                connectionLabel("All integrations", icon: "link", route: .integrations)
            }
            NavigationLink(value: Route.automationConnections) {
                connectionLabel("Media automation", icon: "externaldrive.badge.plus", route: .automationConnections)
            }.accessibilityIdentifier("settings.automation")
        }
    }

    // MARK: - Playback

    // MARK: - AI Features

    private var aiSection: some View {
        Section {
            Picker("AI Provider", selection: Binding(
                get: { wrapper.state.aiProvider.name },
                set: { AppleViewModels.shared.nativeFeatures().setAiProvider(name: $0) }
            )) {
                Text("Claude").tag("CLAUDE")
                Text("ChatGPT").tag("CHATGPT")
                Text("Gemini").tag("GEMINI")
                Text("Perplexity").tag("PERPLEXITY")
                Text("DeepSeek").tag("DEEPSEEK")
            }

            HStack {
                Text("API Key")
                Spacer()
                if wrapper.state.activeAiApiKey.isEmpty {
                    Text("Not configured")
                        .font(.caption)
                        .foregroundColor(.secondary)
                } else {
                    Text("Configured")
                        .font(.caption)
                        .foregroundColor(SVColor.emerald)
                }
            }
            SecureField("New API key", text: $aiKey).textInputAutocapitalization(.never).autocorrectionDisabled()
            Button("Save API key") { wrapper.viewModel.setActiveAiApiKey(key: aiKey); aiKey = "" }.disabled(aiKey.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
            LabeledContent("Personal TMDB key") {
                Text(personalTmdbConfigured ? "Configured" : "Not configured").foregroundStyle(.secondary)
            }
            SecureField("TMDB API key (v3)", text: $personalTmdbKey).textInputAutocapitalization(.never).autocorrectionDisabled()
            Button("Save TMDB key") { changePersonalTmdbKey(remove: false) }
                .disabled(personalTmdbBusy || personalTmdbKey.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
            if personalTmdbConfigured {
                Button("Remove TMDB key", role: .destructive) { changePersonalTmdbKey(remove: true) }
                    .disabled(personalTmdbBusy)
            }
            if let personalTmdbError { AppleUIText(personalTmdbError).foregroundStyle(.red) }
        } header: {
            Text("AI Features")
        } footer: {
            Text("The AI provider key powers suggestions. A personal TMDB key enables catalogue-backed AI Search.")
        }
        .task(id: wrapper.state.personalDataUserId) {
            personalTmdbKey = ""
            personalTmdbError = nil
            personalTmdbConfigured = (try? await AppleViewModels.shared.nativeFeatures().hasPersonalTmdbKey()) == true
        }
    }

    private func changePersonalTmdbKey(remove: Bool) {
        personalTmdbBusy = true
        personalTmdbError = nil
        let value = personalTmdbKey
        Task {
            defer { personalTmdbBusy = false }
            do {
                let features = AppleViewModels.shared.nativeFeatures()
                if remove { try await features.removePersonalTmdbKey() }
                else { try await features.savePersonalTmdbKey(value: value) }
                personalTmdbConfigured = !remove
                personalTmdbKey = ""
            } catch {
                personalTmdbError = remove ? "Could not remove the TMDB key." : "Enter a valid 32-character TMDB v3 key."
            }
        }
    }

    // MARK: - Appearance

    @ViewBuilder private var appearanceSection: some View {
        Section("Appearance") {
            NavigationLink { AppleBackgroundSettings() } label: { Label("App background", systemImage: "paintpalette") }
                .accessibilityIdentifier("settings.background")
            NavigationLink(value: Route.cardStyleSettings) { Label("Card appearance", systemImage: "rectangle.portrait") }
                .accessibilityIdentifier("settings.cardAppearance")
            Picker("Theme", selection: Binding(
                get: { preferences.themeMode },
                set: { preferences.setThemeMode($0) }
            )) {
                Text("System").tag(ThemeMode.system)
                Text("Light").tag(ThemeMode.light)
                Text("Dark").tag(ThemeMode.dark)
            }
            .pickerStyle(.menu).accessibilityIdentifier("settings.theme")
            .accessibilityValue(preferences.themeLabel)

            Picker("Language", selection: Binding(
                get: { preferences.state.appLanguage },
                set: { preferences.vm.setAppLanguage(language: $0) }
            )) {
                Text(verbatim: "English").tag(AppLanguage.english)
                Text(verbatim: "Deutsch").tag(AppLanguage.german)
                Text(verbatim: "Français").tag(AppLanguage.french)
                Text(verbatim: "Español").tag(AppLanguage.spanish)
                Text(verbatim: "Italiano").tag(AppLanguage.italian)
                Text(verbatim: "Português").tag(AppLanguage.portuguese)
                Text(verbatim: "Türkçe").tag(AppLanguage.turkish)
            }
            .accessibilityIdentifier("settings.language")
        }
        Section {
            Toggle("Show remaining episodes", isOn: Binding(get: { preferences.state.showRemainingEpisodes },
                set: { preferences.vm.setShowRemainingEpisodes(enabled: $0) }))
                .accessibilityIdentifier("appearance.remainingEpisodes")
            Text("Show the number of aired episodes left to watch on Up Next and started shows.").font(.caption).foregroundStyle(.secondary)
            HStack {
                Text("Rail spacing")
                Spacer()
                Text(preferences.railSpacingLabel).foregroundStyle(.secondary).monospacedDigit()
                    .accessibilityIdentifier("appearance.railSpacing.value")
            }
            Slider(value: Binding(
                get: { Double(preferences.railSpacing) },
                set: { preferences.vm.setRailSpacingDp(points: Int32($0)) }
            ), in: 0...64, step: 4) {
                Text("Rail spacing")
            } minimumValueLabel: {
                Image(systemName: "rectangle.compress.vertical").accessibilityLabel("Compact")
            } maximumValueLabel: {
                Image(systemName: "rectangle.expand.vertical").accessibilityLabel("Spacious")
            }
            .accessibilityIdentifier("appearance.railSpacing")
            .accessibilityValue(preferences.railSpacingLabel)
            Button("Use default spacing") { preferences.vm.resetRailSpacing() }
                .accessibilityIdentifier("appearance.railSpacing.reset")
                .disabled(preferences.state.railSpacingDp == nil)
        } footer: {
            Text("Adjust the vertical space between content rows on Home, Movies and TV Shows. Changes save automatically.")
        }
    }

    // MARK: - Data

    private var dataSection: some View {
        Section("Data") {
            NavigationLink(value: Route.backupSync) {
                Label("Backup & Sync", systemImage: "arrow.triangle.2.circlepath")
            }
        }
    }

    // MARK: - Storage

    private var storageSection: some View {
        Section {
            Button {
                showClearCacheConfirmation = true
            } label: {
                HStack {
                    Label("Clear Cache", systemImage: "trash")
                    Spacer()
                    if wrapper.state.cacheCleared {
                        Text("Cleared")
                            .font(.caption)
                            .foregroundColor(SVColor.emerald)
                    }
                }
            }
        } header: {
            Text("Storage")
        } footer: {
            Text("Clears cached images and metadata. Your saved data, downloads, and preferences are not affected.")
        }
    }

    // MARK: - About

    private var aboutSection: some View {
        Section("About") {
            NavigationLink(value: Route.diagnostics) {
                Label("Diagnostics", systemImage: "stethoscope")
            }
            NavigationLink(value: Route.privacyPolicy) {
                Label("Privacy Policy", systemImage: "hand.raised")
            }
            NavigationLink(value: Route.legal) {
                Label("Legal", systemImage: "doc.text")
            }
            HStack {
                Text("Version")
                Spacer()
                AppleUIText(Bundle.main.infoDictionary?["CFBundleShortVersionString"] as? String ?? "1.0")
                    .foregroundColor(.secondary)
            }
        }
    }

}

enum SettingsGroup: String, CaseIterable, Identifiable, Hashable {
    case account, connections, appearance, playback, downloads, advanced
    var id: String { rawValue }
    var title: String {
        switch self {
        case .account: return "Account & profiles"
        case .connections: return "Libraries & extensions"
        case .appearance: return "Appearance & discovery"
        case .playback: return "Playback"
        case .downloads: return "Downloads & storage"
        case .advanced: return "Advanced & support"
        }
    }
    var summary: String {
        switch self {
        case .account: return "Account, subscription and devices"
        case .connections: return "Sources, trackers and media servers"
        case .appearance: return "Theme, language, Home and cards"
        case .playback: return "Autoplay, languages and stream quality"
        case .downloads: return "Offline viewing and cache"
        case .advanced: return "Backup, AI, diagnostics and help"
        }
    }
    var icon: String {
        switch self {
        case .account: return "person.crop.circle"
        case .connections: return "link"
        case .appearance: return "paintpalette"
        case .playback: return "play.circle"
        case .downloads: return "arrow.down.circle"
        case .advanced: return "slider.horizontal.3"
        }
    }
}
