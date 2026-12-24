import SwiftUI
import shared

struct HomeLayoutScreen: View {
    @StateObject private var home = HomeViewModelWrapper()
    @StateObject private var extensions = AddonViewModelWrapper()
    @ObservedObject private var preferences = ApplePreferencesStore.shared

    private var layoutEntries: [AppleHomeLayoutEntry] {
        home.layoutEntries.filter { entry in
            guard ExtensionRuntimePolicy.shared.userMetadataOnly, let section = entry.section else { return true }
            return !HomeViewModelWrapper.requiresBuiltInCatalogue(section)
        }
    }

    var body: some View {
        List {
            Section {
                Text("Choose the rows you use. Tap Edit to reorder catalogue and custom rows alongside the other Home rows.")
                    .font(.callout).foregroundStyle(.secondary)
                if ExtensionRuntimePolicy.shared.userMetadataOnly {
                    Text("Discovery rows come from your installed extensions. Their catalogue rows appear below.")
                        .font(.callout).foregroundStyle(.secondary)
                }
            }
            Section("Featured heroes") {
                Toggle("Home", isOn: Binding(get: { home.sectionConfigs.first { $0.section == .hero }?.enabled ?? true },
                    set: { home.viewModel.toggleSection(section: .hero, enabled: $0) })).accessibilityIdentifier("hero.home.enabled")
                Toggle("Movies", isOn: Binding(get: { preferences.state.moviesHeroEnabled },
                    set: { preferences.vm.setCatalogueHeroEnabled(mediaType: "movie", enabled: $0) })).accessibilityIdentifier("hero.movies.enabled")
                Toggle("TV Shows", isOn: Binding(get: { preferences.state.showsHeroEnabled },
                    set: { preferences.vm.setCatalogueHeroEnabled(mediaType: "tv", enabled: $0) })).accessibilityIdentifier("hero.shows.enabled")
                Text("Show the featured spotlight on each page. Turn it off to start at the rows.").font(.footnote).foregroundStyle(.secondary)
            }
            Section("Home rows") {
                ForEach(layoutEntries, id: \.key) { entry in
                    if let section = entry.section,
                       let config = home.sectionConfigs.first(where: { $0.section == section }) {
                        builtInRow(config)
                    } else if entry.key.hasPrefix("addon:") {
                        catalogueRow(entry)
                    } else {
                        customRow(entry)
                    }
                }.onMove { home.moveLayoutRows(from: $0, to: $1, entries: layoutEntries) }
            }
            Section {
                if home.state.addonShelves.isEmpty {
                    AppleUIText(home.state.isLoading ? "Loading catalogue rows…" : "Catalogue rows appear here when your enabled extensions return titles.")
                        .font(.footnote).foregroundStyle(.secondary)
                }
                Button("Refresh catalogues") { home.refresh() }.disabled(home.state.isLoading)
            }
            Button("Restore default layout", role: .destructive) { home.viewModel.resetSections() }
        }
        .localizedNavigationTitle("Home layout")
        .toolbar { EditButton().accessibilityIdentifier("home.layout.edit") }
        .accessibilityIdentifier("home.layout")
    }

    private func builtInRow(_ config: HomeSectionConfig) -> some View {
        VStack(alignment: .leading, spacing: 12) {
            Toggle(isOn: Binding(get: { config.enabled }, set: { home.viewModel.toggleSection(section: config.section, enabled: $0) })) {
                if let title = config.customTitle { Text(title) }
                else { Text(LocalizedStringKey(config.section.defaultTitle)) }
            }
                .accessibilityIdentifier("home.layout.section.\(config.section.name)")
            if sharesUpNextRow(config) {
                Text("Continue Watching and Up Next share one row on Home, called Up Next. It appears where Continue Watching is placed.")
                    .font(.caption).foregroundStyle(.secondary).accessibilityIdentifier("home.layout.sharedRow.\(config.section.name)")
            }
            if config.section == .addonShelves {
                AppleUIText(config.enabled ? "Each catalogue has its own row here. Tap its name to change the title or appearance." : "Turn on to show your selected catalogue rows on Home.")
                    .font(.caption).foregroundStyle(.secondary)
            }
            if supportsCardStyle(config.section) {
                Picker("Card appearance", selection: Binding(get: { config.presetId ?? "global" }, set: {
                    home.viewModel.updateSectionPreset(section: config.section, presetId: $0 == "global" ? nil : $0)
                })) {
                    Text("Default appearance").tag("global")
                    ForEach(preferences.state.cardStylePresets, id: \.presetId) { preset in Text(preset.name).tag(preset.presetId) }
                }.font(.callout).accessibilityIdentifier("home.layout.preset.\(config.section.name)")
            }
        }
    }

    /// Home merges the two rows only while both are switched on.
    private func sharesUpNextRow(_ config: HomeSectionConfig) -> Bool {
        let shared: [HomeSection] = [.continueWatching, .upNext]
        return shared.contains(config.section) &&
            home.sectionConfigs.filter { shared.contains($0.section) && $0.enabled }.count == shared.count
    }

    private func catalogueRow(_ entry: AppleHomeLayoutEntry) -> some View {
        HStack(spacing: 12) {
            NavigationLink {
                HomeCatalogueRowEditor(home: home, shelfID: String(entry.key.dropFirst("addon:".count)),
                                       providerName: providerName(entry))
            } label: {
                VStack(alignment: .leading, spacing: 4) {
                    Text(entry.title)
                    Text(providerName(entry) + " · " + entry.subtitle)
                        .font(.caption).foregroundStyle(.secondary)
                    if home.sectionConfigs.first(where: { $0.section == .addonShelves })?.enabled == false {
                        Text("Hidden while Addon Catalogs is off").font(.caption).foregroundStyle(.secondary)
                    }
                }
            }.accessibilityIdentifier("home.layout.catalogue.\(entry.key)")
            Toggle("Show \(entry.title) on Home", isOn: Binding(get: { entry.enabled }, set: {
                home.viewModel.setAddonShelfVisible(shelfId: String(entry.key.dropFirst("addon:".count)), visible: $0)
            })).labelsHidden().accessibilityIdentifier("home.layout.visible.\(entry.key)")
        }
    }

    private func customRow(_ entry: AppleHomeLayoutEntry) -> some View {
        NavigationLink(value: Route.customSectionEditor) {
            VStack(alignment: .leading, spacing: 4) {
                Text(entry.title)
                AppleUIText(entry.enabled ? "Custom row" : "Custom row · Hidden").font(.caption).foregroundStyle(.secondary)
            }
        }
    }

    private func providerName(_ entry: AppleHomeLayoutEntry) -> String {
        let shelf = String(entry.key.dropFirst("addon:".count))
        return extensions.state.addons.sorted { $0.manifest.id.count > $1.manifest.id.count }
            .first { shelf.hasPrefix($0.manifest.id + "-") }?.manifest.name ?? "External catalogue"
    }

    private func supportsCardStyle(_ section: HomeSection) -> Bool {
        section.shelfId != nil || [.watchlist, .watchlistMovies, .watchlistTv, .recommended,
            .recentlyWatched, .hiddenGems, .addonShelves, .mdblistShelves].contains(section)
    }
}

private struct HomeCatalogueRowEditor: View {
    @ObservedObject var home: HomeViewModelWrapper
    let shelfID: String
    let providerName: String
    @ObservedObject private var preferences = ApplePreferencesStore.shared
    @Environment(\.dismiss) private var dismiss
    @State private var title = ""
    @State private var preset = "inherit"
    private var shelf: CatalogShelf? { home.state.addonShelves.first { $0.id == shelfID } }
    private var entry: AppleHomeLayoutEntry? { home.layoutEntries.first { $0.key == "addon:" + shelfID } }

    var body: some View {
        Form {
            Section("Catalogue row") {
                Text(providerName).foregroundStyle(.secondary)
                TextField("Row title", text: $title).accessibilityIdentifier("home.catalogue.title")
                Picker("Card appearance", selection: $preset) {
                    Text("Use Addon Catalogs appearance").tag("inherit")
                    ForEach(preferences.state.cardStylePresets, id: \.presetId) { item in Text(item.name).tag(item.presetId) }
                }.accessibilityIdentifier("home.catalogue.preset")
            }
            Section("Content") {
                if let shelf { AppleUIText("\(shelf.items.count) titles currently loaded").foregroundStyle(.secondary) }
                Text("Choose which catalogue rows appear in Home Layout. Services, filters and the titles within each catalogue are configured with its provider.")
                    .font(.footnote).foregroundStyle(.secondary)
                NavigationLink("Manage extension") { AddonManagerScreen() }
            }
            Section {
                Button("Restore row defaults") { title = shelf.map { AppleHomeLayoutPolicy.shared.catalogueTitle(shelf: $0) } ?? ""; preset = "inherit" }
            }
        }
        .navigationTitle("Catalogue row").navigationBarTitleDisplayMode(.inline)
        .toolbar {
            ToolbarItem(placement: .confirmationAction) {
                Button("Save") {
                    home.viewModel.updateAddonShelfAppearance(shelfId: shelfID,
                        title: title.trimmingCharacters(in: .whitespacesAndNewlines) == shelf.map({ AppleHomeLayoutPolicy.shared.catalogueTitle(shelf: $0) }) ? nil : title,
                        presetId: preset == "inherit" ? nil : preset)
                    dismiss()
                }.disabled(title.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty || shelf == nil)
                    .accessibilityIdentifier("home.catalogue.save")
            }
        }
        .onAppear { title = entry?.title ?? shelf?.title ?? ""; preset = entry?.presetId ?? "inherit" }
    }
}
