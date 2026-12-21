import SwiftUI
import shared

private struct TVEditorTarget: Identifiable { let id: String }

@MainActor final class TVHomeLayoutStore: ObservableObject {
    let vm: HomeViewModel
    @Published var sections: [HomeSectionConfig] = []
    @Published var custom: [CustomSection] = []
    @Published var order: [String] = []
    @Published var state: HomeUiState
    private var collectors: [Closeable] = []
    init() {
        let viewModel = AppleViewModels.shared.resolve(name: "HomeViewModel") as! HomeViewModel
        vm = viewModel
        state = viewModel.state.value as! HomeUiState
        sections = vm.sectionConfigs.value as? [HomeSectionConfig] ?? []
        custom = vm.customSections.value as? [CustomSection] ?? []
        order = vm.homeLayoutOrder.value as? [String] ?? []
        collectors = [
            FlowCollectorHelper.shared.collect(flow: vm.state) { [weak self] value in Task { @MainActor in if let state = value as? HomeUiState { self?.state = state } } },
            FlowCollectorHelper.shared.collect(flow: vm.sectionConfigs) { [weak self] value in Task { @MainActor in self?.sections = value as? [HomeSectionConfig] ?? [] } },
            FlowCollectorHelper.shared.collect(flow: vm.customSections) { [weak self] value in Task { @MainActor in self?.custom = value as? [CustomSection] ?? [] } },
            FlowCollectorHelper.shared.collect(flow: vm.homeLayoutOrder) { [weak self] value in Task { @MainActor in self?.order = value as? [String] ?? [] } }
        ]
    }
    deinit { collectors.forEach { $0.close() } }
    var keys: [String] {
        let all = sections.filter { $0.section.configurable }.sorted { $0.order < $1.order }.map { "section:" + $0.section.name } + custom.sorted { $0.order < $1.order }.map { "custom:" + $0.id }
        return order.filter { all.contains($0) } + all.filter { !order.contains($0) }
    }
    func title(_ key: String) -> String {
        if let row = sections.first(where: { "section:" + $0.section.name == key }) { return row.customTitle ?? row.section.defaultTitle }
        return custom.first { "custom:" + $0.id == key }?.title ?? "Custom row"
    }
    var previewRows: [AppleHomeLayoutEntry] {
        var entries = AppleHomeLayoutPolicy.shared.editorRows(state: state, configs: sections, customSections: custom, layoutOrder: order)
        let known = Set(entries.map(\.key))
        for row in AppleHomeLayoutPolicy.shared.rows(state: state, configs: sections, customSections: custom, layoutOrder: order) where !known.contains(row.key) {
            entries.append(AppleHomeLayoutEntry(key: row.key, title: row.title, subtitle: "", enabled: true, section: row.section, presetId: row.presetId))
        }
        return entries.filter { !["ACTORS", "DIRECTORS", "ON_NOW", "STREAMING_SERVICES", "SEARCH_BAR", "ADDON_SHELVES", "MDBLIST_SHELVES"].contains($0.section?.name ?? "") }
    }
}

struct TVAppearanceCustomization: View {
    @ObservedObject private var preferences = ApplePreferencesStore.shared
    @State private var preset: TVEditorTarget?
    @State private var homeRows = false
    @State private var background = false
    var body: some View {
        TVFocusPreviewSettings()
        TVSettingsGroup("Episode badges") {
            Toggle("Show remaining episodes", isOn: Binding(get: { preferences.state.showRemainingEpisodes },
                set: { preferences.vm.setShowRemainingEpisodes(enabled: $0) }))
                .accessibilityIdentifier("appearance.remainingEpisodes")
        }
        TVSettingsGroup("Rail spacing") {
            Text("Adjust the vertical space between content rows on Home, Movies and TV Shows. Changes save automatically.")
                .font(AppleTypography.caption).foregroundStyle(AppleAccessTheme.muted)
            TVChoicePicker(title: "Rail spacing", identifier: "appearance.railSpacing",
                selection: Binding(
                    get: { preferences.state.railSpacingDp.map { String($0.intValue) } ?? "default" },
                    set: { value in
                        if let points = Int32(value) { preferences.vm.setRailSpacingDp(points: points) }
                        else { preferences.vm.resetRailSpacing() }
                    }),
                options: [TVChoiceOption(id: "default", label: "Default (24 pt)")] +
                    stride(from: 0, through: 64, by: 4).map { TVChoiceOption(id: String($0), label: "\($0) pt") },
                settingsRow: true)
        }
        TVSettingsGroup("Card appearance · throughout the app") {
            Text("The default applies to catalogues, Search and library cards. Home rows can use their own preset. Page grid controls can override poster counts.")
                .font(AppleTypography.caption).foregroundStyle(AppleAccessTheme.muted)
            TVChoicePicker(title: "Default card preset", identifier: "appearance.defaultPreset",
                selection: Binding(get: { preferences.state.globalDefaultPresetId ?? "" }, set: { preferences.vm.setDefaultCardStylePreset(presetId: $0) }),
                options: preferences.state.cardStylePresets.map { TVChoiceOption(id: $0.presetId, label: $0.name) }, settingsRow: true)
            ForEach(preferences.state.cardStylePresets, id: \.presetId) { item in
                Button { preset = TVEditorTarget(id: item.presetId) } label: {
                    HStack { Text("Edit " + item.name); Spacer(); Image(systemName: "slider.horizontal.3") }
                }.accessibilityIdentifier("appearance.edit." + item.presetId)
            }
            Button("Create card preset") {
                let id = preferences.vm.createCardStylePreset(name: "Custom style", style: preferences.cardStyle, isBuiltIn: false)
                preset = TVEditorTarget(id: id)
            }.accessibilityIdentifier("appearance.createPreset")
        }
        TVSettingsGroup("App background") {
            Button("Choose a glow or your own image") { background = true }.accessibilityIdentifier("settings.background")
        }
        TVSettingsGroup("Home rows") {
            Text("Add custom discovery rows, move rows, change their names, and assign a separate card layout to each row.")
                .font(AppleTypography.caption).foregroundStyle(AppleAccessTheme.muted)
            Button("Arrange & customize Home") { homeRows = true }.accessibilityIdentifier("appearance.homeRows")
        }
        .fullScreenCover(item: $preset) { TVCardPresetEditor(id: $0.id) }
        .fullScreenCover(isPresented: $homeRows) { TVHomeRowsEditor() }
        .fullScreenCover(isPresented: $background) {
            VStack(alignment: .leading, spacing: 16) {
                HStack { Text("App background").font(AppleTypography.title2.bold()); Spacer(); Button("Done") { background = false }.buttonStyle(TVSettingsButtonStyle(expanded: false)) }.padding(.horizontal, 32)
                AppleBackgroundSettings()
            }.padding(48).applePersonalBackground().onExitCommand { background = false }
                .buttonStyle(TVSettingsButtonStyle())
        }
    }
}

private struct TVEditorPage<Content: View>: View {
    let title: String
    @ViewBuilder var content: () -> Content
    @Environment(\.dismiss) private var dismiss
    var body: some View {
        VStack(spacing: 28) {
            HStack { AppleUIText(title).font(AppleTypography.title2); Spacer(); Button("Done") { dismiss() }.buttonStyle(TVSettingsButtonStyle(expanded: false)) }
            ScrollView { VStack(alignment: .leading, spacing: 24, content: content).padding(16) }
        }.padding(TVLayout.pageInset).frame(width: 1350).frame(maxWidth: .infinity, maxHeight: .infinity)
            .background(AppleAccessTheme.background).buttonStyle(TVSettingsButtonStyle())
            .toggleStyle(TVSettingsToggleStyle()).onExitCommand { dismiss() }
    }
}

struct TVCardPresetEditor: View {
    let id: String
    @ObservedObject private var preferences = ApplePreferencesStore.shared
    @State private var name = ""
    private var preset: CardStylePreset? { preferences.state.cardStylePresets.first { $0.presetId == id } }
    private var style: CardStyle { preferences.style(presetID: id) }
    private func edit(_ field: String, _ value: String) { AppleViewModels.shared.nativeFeatures().editCardPreset(presetId: id, field: field, value: value) }
    private func choice(_ title: String, field: String, value: String, options: [(String, String)]) -> some View {
        TVChoicePicker(title: title, identifier: "appearance." + field, selection: Binding(get: { value }, set: { edit(field, $0) }),
            options: options.map { TVChoiceOption(id: $0.0, label: $0.1) }, settingsRow: true)
    }
    private let corners = [("TOP_LEFT", "Top left"), ("TOP_RIGHT", "Top right"), ("BOTTOM_LEFT", "Bottom left"), ("BOTTOM_RIGHT", "Bottom right"), ("BELOW", "Below artwork")]
    var body: some View {
        TVEditorPage(title: "Card appearance") {
            HStack(alignment: .top, spacing: 40) {
                AppleMediaCard(title: "Sample title", artwork: nil, releaseYear: 2026, width: 170,
                    ratings: [AppleRatingValue(provider: "IMDB", value: "8.4"), AppleRatingValue(provider: "ROTTEN_TOMATOES", value: "93%")], presetID: id) {}
                    .disabled(true).allowsHitTesting(false).accessibilityHidden(true)
                VStack(alignment: .leading, spacing: 20) {
                    Text("Live preview").font(AppleTypography.body.weight(.semibold))
                    Text("Preview values are examples. Changes save to this preset and update every row using it.")
                        .font(AppleTypography.caption).foregroundStyle(AppleAccessTheme.muted)
                    TVSettingsField("Preset name", text: $name)
                    Button("Save name") { preferences.vm.renameCardStylePreset(presetId: id, name: name) }.disabled(name.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
                    Button("Duplicate preset") { _ = preferences.vm.duplicateCardStylePreset(presetId: id) }
                }
            }.padding(.bottom, 12)
            TVSettingsGroup("Layout & size") {
                choice("Artwork layout", field: "orientation", value: style.size.orientation.name, options: [("PORTRAIT", "Poster"), ("LANDSCAPE", "Landscape"), ("SQUARE", "Square")])
                choice("Card size", field: "size", value: style.size.preset.name, options: [("XS", "Extra small"), ("S", "Small"), ("M", "Medium"), ("L", "Large"), ("XL", "Extra large")])
                choice("Posters per row", field: "postersPerRow", value: String(style.appearance.postersPerRow), options: [("0", "Automatic")] + (1...12).map { (String($0), String($0)) })
                choice("Space between cards", field: "spacing", value: String(style.appearance.cardSpacingDp), options: [8, 12, 16, 20, 24, 32, 40, 48].map { (String($0), String($0)) })
                choice("Rounded corners", field: "radius", value: String(style.appearance.cornerRadiusDp), options: [0, 4, 8, 12, 16, 24, 32].map { (String($0), String($0)) })
            }
            TVSettingsGroup("Title, year & ratings") {
                choice("Content title", field: "title", value: style.appearance.titlePosition.name, options: [("BELOW", "Below artwork"), ("OVERLAY_BOTTOM", "On artwork"), ("HIDDEN", "Hidden")])
                choice("Release year", field: "year", value: style.appearance.showYear ? style.appearance.yearPosition.name : "HIDDEN", options: [("HIDDEN", "Hidden")] + corners)
                choice("Rating pills", field: "ratings", value: style.ratingPrefs.pillPosition == .outside ? "BELOW" : style.appearance.ratingPosition.name, options: corners)
                choice("Maximum rating pills", field: "ratingsCount", value: String(style.ratingPrefs.maxRatingsOnCard), options: (0...3).map { (String($0), $0 == 0 ? "Hidden" : String($0)) })
                Toggle("Show ratings on landscape cards", isOn: Binding(get: { style.ratingPrefs.allowRatingsOnLandscapeCards }, set: { edit("landscapeRatings", String($0)) }))
                Text("IMDb stays first; Rotten Tomatoes follows when available and space allows. TMDB remains a fallback.")
                    .font(AppleTypography.caption).foregroundStyle(AppleAccessTheme.muted)
            }
        }.onAppear { name = preset?.name ?? "Custom style" }
    }
}

struct TVHomeRowsEditor: View {
    @StateObject private var home = TVHomeLayoutStore()
    @State private var editing: TVEditorTarget?
    @State private var adding = false
    @ObservedObject private var preferences = ApplePreferencesStore.shared
    var body: some View {
        TVEditorPage(title: "Home rows") {
            TVFocusPreviewSettings()
            TVHomeFocusPreviewSettings(home: home)
            TVSettingsGroup("Featured heroes") {
                Toggle("Home", isOn: Binding(get: { home.sections.first { $0.section == .hero }?.enabled ?? true },
                    set: { home.vm.toggleSection(section: .hero, enabled: $0) })).accessibilityIdentifier("hero.home.enabled")
                Toggle("Movies", isOn: Binding(get: { preferences.state.moviesHeroEnabled },
                    set: { preferences.vm.setCatalogueHeroEnabled(mediaType: "movie", enabled: $0) })).accessibilityIdentifier("hero.movies.enabled")
                Toggle("TV Shows", isOn: Binding(get: { preferences.state.showsHeroEnabled },
                    set: { preferences.vm.setCatalogueHeroEnabled(mediaType: "tv", enabled: $0) })).accessibilityIdentifier("hero.shows.enabled")
                Text("Turn off a featured spotlight to start that page at its rows.").font(AppleTypography.caption).foregroundStyle(AppleAccessTheme.muted)
            }.toggleStyle(TVSettingsToggleStyle())
            Button("Add custom row") { adding = true }.accessibilityIdentifier("appearance.addRow")
            ForEach(Array(home.keys.enumerated()), id: \.element) { index, key in
                HStack(spacing: 18) {
                    Button { editing = TVEditorTarget(id: key) } label: { HStack { Text(home.title(key)); Spacer(); Image(systemName: "slider.horizontal.3") } }
                    Button { AppleViewModels.shared.nativeFeatures().moveHomeRow(key: key, direction: -1) } label: { Image(systemName: "arrow.up") }.frame(width: 72).disabled(index == 0).accessibilityLabel("Move " + home.title(key) + " up")
                    Button { AppleViewModels.shared.nativeFeatures().moveHomeRow(key: key, direction: 1) } label: { Image(systemName: "arrow.down") }.frame(width: 72).disabled(index == home.keys.count - 1).accessibilityLabel("Move " + home.title(key) + " down")
                }
            }
        }.fullScreenCover(item: $editing) { target in
            if target.id.hasPrefix("custom:") { TVCustomHomeRowEditor(home: home, id: String(target.id.dropFirst(7))) }
            else { TVBuiltInRowEditor(home: home, key: target.id) }
        }.fullScreenCover(isPresented: $adding) { TVCustomHomeRowEditor(home: home, id: UUID().uuidString) }
    }
}

struct TVHomeFocusPreviewSettings: View {
    @ObservedObject var home: TVHomeLayoutStore
    @ObservedObject private var preview = TVFocusPreviewStore.shared
    var body: some View {
        if !preview.global {
            TVSettingsGroup("Focus Preview · Home rows") {
                ForEach(home.previewRows, id: \.key) { row in
                    TVFocusPreviewToggle(title: row.title, key: row.key,
                        defaultValue: TVFocusPreviewStore.rowDefault(section: row.section?.name ?? "", presetID: row.presetId))
                }
            }
        }
    }
}

private struct TVBuiltInRowEditor: View {
    @ObservedObject var home: TVHomeLayoutStore
    let key: String
    @ObservedObject private var preferences = ApplePreferencesStore.shared
    @State private var name = ""
    private var row: HomeSectionConfig? { home.sections.first { "section:" + $0.section.name == key } }
    var body: some View {
        TVEditorPage(title: "Customize row") {
            if let row {
                TVSettingsGroup("Home row") {
                    Toggle("Show on Home", isOn: Binding(get: { row.enabled }, set: { home.vm.toggleSection(section: row.section, enabled: $0) }))
                    if !["ACTORS", "DIRECTORS", "ON_NOW", "STREAMING_SERVICES", "SEARCH_BAR", "ADDON_SHELVES", "MDBLIST_SHELVES", "SPORTS_REPLAYS"].contains(row.section.name) {
                        TVFocusPreviewToggle(title: "Focus Preview", key: key,
                            defaultValue: TVFocusPreviewStore.rowDefault(section: row.section.name, presetID: row.presetId))
                    }
                    TVSettingsField("Row title", text: $name)
                    Button("Save title") { home.vm.updateSectionOrder(configs: home.sections.map { $0.section == row.section ? HomeSectionConfig(section: row.section, enabled: row.enabled, order: row.order, customTitle: name.isEmpty ? nil : name, presetId: row.presetId, catalogueRows: row.catalogueRows) : $0 }) }
                    if row.section != .sportsReplays {
                        TVChoicePicker(title: "Card appearance", identifier: "appearance.rowPreset", selection: Binding(get: { row.presetId ?? "global" }, set: { AppleViewModels.shared.nativeFeatures().setHomeRowPreset(key: key, presetId: $0) }),
                            options: [TVChoiceOption(id: "global", label: "App default")] + preferences.state.cardStylePresets.map { TVChoiceOption(id: $0.presetId, label: $0.name) }, settingsRow: true)
                    }
                    Text("Focus Preview uses expanded artwork and a synopsis. Other card options apply when Focus Preview is off.").font(AppleTypography.caption).foregroundStyle(AppleAccessTheme.muted)
                }
            }
        }.onAppear { name = row?.customTitle ?? row?.section.defaultTitle ?? "" }
    }
}

private struct TVCustomHomeRowEditor: View {
    @ObservedObject var home: TVHomeLayoutStore
    let id: String
    @ObservedObject private var preferences = ApplePreferencesStore.shared
    @Environment(\.dismiss) private var dismiss
    @State private var title = ""
    @State private var type = "movie"
    @State private var sort = "popularity.desc"
    @State private var minimum = ""
    @State private var from = ""
    @State private var to = ""
    @State private var preset = "global"
    @State private var genres: Set<Int32> = []
    @State private var prompt = ""
    @State private var generated: CustomSectionFilters?
    @State private var generatedThemes: [String] = []
    @State private var generating = false
    @State private var generationError: String?
    private var existing: CustomSection? { home.custom.first { $0.id == id } }
    private var minimumRating: Float? { Float(minimum.replacingOccurrences(of: ",", with: ".")) }
    private var genreOptions: [(Int32, String)] {
        let common: [(Int32, String)] = [(16, "Animation"), (35, "Comedy"), (80, "Crime"), (99, "Documentary"), (18, "Drama"), (10751, "Family"), (9648, "Mystery"), (37, "Western")]
        return type == "both" ? common : common + (type == "tv" ? [(10759, "Action & Adventure"), (10765, "Sci-Fi & Fantasy"), (10764, "Reality"), (10762, "Kids")] : [(28, "Action"), (12, "Adventure"), (14, "Fantasy"), (27, "Horror"), (878, "Sci-Fi"), (53, "Thriller"), (10749, "Romance")])
    }
    private var valid: Bool {
        !generating && generationError == nil && (prompt.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty || generated != nil) &&
        !title.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty && (minimum.isEmpty || (minimumRating.map { (0...10).contains($0) } ?? false)) &&
        (from.isEmpty || (Int32(from).map { (1880...2200).contains($0) } ?? false)) && (to.isEmpty || (Int32(to).map { (1880...2200).contains($0) } ?? false)) &&
        (from.isEmpty || to.isEmpty || (Int32(from) ?? 0) <= (Int32(to) ?? 0))
    }
    var body: some View {
        TVEditorPage(title: existing == nil ? "New custom Home row" : "Custom Home row") {
            TVSettingsGroup("AI Search") {
                TVSettingsField("Describe the row", text: $prompt).disabled(generating)
                Button(generating ? "Generating…" : "Generate filters") { generateFilters() }
                    .disabled(generating || prompt.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
                    .accessibilityIdentifier("home.custom.generate")
                if !generatedThemes.isEmpty { Text(generatedThemes.joined(separator: " · ")).foregroundStyle(.secondary) }
                if let generationError { AppleUIText(generationError).foregroundStyle(.secondary) }
            }
            TVSettingsGroup("Content") {
                TVSettingsField("Row title", text: $title)
                TVChoicePicker(title: "Content type", identifier: "home.custom.type", selection: Binding(get: { type }, set: { type = $0; genres = [] }), options: [TVChoiceOption(id: "movie", label: "Movies"), TVChoiceOption(id: "tv", label: "TV shows"), TVChoiceOption(id: "both", label: "Movies & TV shows")], settingsRow: true)
                TVChoicePicker(title: "Order titles", identifier: "home.custom.sort", selection: $sort, options: [TVChoiceOption(id: "ai", label: "AI order"), TVChoiceOption(id: "popularity.desc", label: "Most popular"), TVChoiceOption(id: "vote_average.desc", label: "Highest rated"), TVChoiceOption(id: "primary_release_date.desc", label: "Newest first")], settingsRow: true)
                HStack(spacing: 24) { TVSettingsField("Minimum TMDB rating · 0–10", text: $minimum); TVSettingsField("From year", text: $from); TVSettingsField("To year", text: $to) }
            }
            TVSettingsGroup("Genres") {
                LazyVGrid(columns: [GridItem(.flexible()), GridItem(.flexible()), GridItem(.flexible())], spacing: 16) {
                    ForEach(genreOptions, id: \.0) { value, label in Button { if !genres.insert(value).inserted { genres.remove(value) } } label: { HStack { AppleUIText(label); Spacer(); if genres.contains(value) { Image(systemName: "checkmark") } } }.buttonStyle(TVSettingsButtonStyle(selected: genres.contains(value))) }
                }
            }
            TVSettingsGroup("Appearance") {
                TVFocusPreviewToggle(title: "Focus Preview", key: "custom:" + id,
                    defaultValue: TVFocusPreviewStore.rowDefault(section: "", presetID: preset == "global" ? nil : preset))
                TVChoicePicker(title: "Card preset", identifier: "home.custom.preset", selection: $preset, options: [TVChoiceOption(id: "global", label: "App default")] + preferences.state.cardStylePresets.map { TVChoiceOption(id: $0.presetId, label: $0.name) }, settingsRow: true)
                if let existing { Toggle("Show on Home", isOn: Binding(get: { existing.enabled }, set: { home.vm.updateCustomSection(section: existing.doCopy(id: existing.id, title: existing.title, mediaType: existing.mediaType, filters: existing.filters, order: existing.order, enabled: $0, presetId: existing.presetId)) })) }
            }
            Button("Save row") {
                AppleViewModels.shared.nativeFeatures().saveCustomHomeRow(id: id, title: title, type: type, sort: sort,
                    genres: genres.sorted().map { KotlinInt(int: $0) }, minimum: minimumRating ?? 0,
                    from: Int32(from) ?? 0, to: Int32(to) ?? 0, presetId: preset, generated: generated)
                dismiss()
            }.disabled(!valid).accessibilityIdentifier("home.custom.save")
            if existing != nil { Button("Delete row") { home.vm.deleteCustomSection(sectionId: id); dismiss() }.foregroundStyle(.red) }
        }.onAppear {
            if let row = existing { title = row.title; type = row.mediaType; sort = row.filters.sortBy == "first_air_date.desc" ? "primary_release_date.desc" : row.filters.sortBy; minimum = row.filters.minRating.map { String($0.floatValue) } ?? ""; from = row.filters.yearFrom.map { String($0.int32Value) } ?? ""; to = row.filters.yearTo.map { String($0.int32Value) } ?? ""; preset = row.presetId ?? "global"; genres = Set(row.filters.genreIds.map { $0.int32Value }) }
        }.onChange(of: prompt) { _, _ in
            generated = nil; generatedThemes = []; generationError = nil
        }
    }

    private func generateFilters() {
        let query = prompt.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !query.isEmpty, !generating else { return }
        generating = true
        generationError = nil
        let owner = AppleViewModels.shared.nativeFeatures().owner()
        let settings = preferences.state
        Task { @MainActor in
            defer { generating = false }
            do {
                let search = AppleViewModels.shared.keywordSearch()
                let result: KeywordSearchResult
                if settings.activeAiApiKey.isEmpty {
                    result = try await search.searchCatalogueForCustomRow(phrase: query, preferredMediaType: type)
                } else {
                    result = try await search.searchForCustomRow(provider: settings.aiProvider, apiKey: settings.activeAiApiKey, phrase: query)
                }
                guard owner == AppleViewModels.shared.nativeFeatures().owner() else { return }
                let filters = result.customRowFilters()
                generated = filters
                generatedThemes = result.inferredKeywordTerms
                if title.isEmpty { title = result.title }
                if let mediaType = result.mediaType { type = mediaType }
                genres = Set(filters.genreIds.map { $0.int32Value })
                sort = filters.sortBy == "first_air_date.desc" ? "primary_release_date.desc" : filters.sortBy
                if let rating = filters.minRating { minimum = String(rating.floatValue) }
                from = filters.yearFrom.map { String($0.int32Value) } ?? ""
                to = filters.yearTo.map { String($0.int32Value) } ?? ""
            } catch {
                if owner == AppleViewModels.shared.nativeFeatures().owner() { generationError = error.localizedDescription }
            }
        }
    }
}
