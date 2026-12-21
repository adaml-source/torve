import SwiftUI
import shared

struct TVRatingSettings: View {
    @ObservedObject private var preferences = ApplePreferencesStore.shared
    private var prefs: RatingDisplayPrefs { preferences.state.ratingPrefs }
    private var order: [RatingSource] { prefs.providerOrder as? [RatingSource] ?? [] }
    private var weights: [RatingSource: KotlinInt] { prefs.torveWeights as? [RatingSource: KotlinInt] ?? [:] }
    @State private var resetting = false
    @State private var weightDrafts: [String: String] = [:]
    @State private var omdbKey = ""

    var body: some View {
        TVSettingsGroup("OMDB") {
            Text("OMDB provides additional ratings data (IMDb, Rotten Tomatoes, Metacritic). Get a free key at omdbapi.com.")
                .font(AppleTypography.caption).foregroundStyle(AppleAccessTheme.muted)
            TVSettingsField("OMDB API Key", text: $omdbKey, secure: true).accessibilityIdentifier("ratings.omdb.key")
            Button("Save") { preferences.vm.setOmdbApiKey(key: omdbKey); omdbKey = "" }
                .disabled(omdbKey.isEmpty || preferences.state.omdbValidating).accessibilityIdentifier("ratings.omdb.save")
            Button("Verify") { preferences.vm.validateOmdbApiKey() }
                .disabled(preferences.state.omdbApiKey.isEmpty || preferences.state.omdbValidating).accessibilityIdentifier("ratings.omdb.verify")
            if preferences.state.omdbValidating { ProgressView("Validating...") }
            if let result = preferences.state.omdbValidationResult { AppleUIText(result == "valid" ? "Key is valid" : result) }
            else if !preferences.state.omdbApiKey.isEmpty { Text("API key saved on your account").foregroundStyle(AppleAccessTheme.muted) }
        }
        TVSettingsGroup("Display Options") {
            Toggle("Show Ratings on Detail Page", isOn: Binding(get: { prefs.showRatingsOnDetailPage }, set: { update(detail: $0) }))
            Toggle("TORVE Score on Detail Page", isOn: Binding(get: { prefs.showTorveScoreOnDetailPage }, set: { update(detailScore: $0) }))
            Toggle("TORVE Score on Cards", isOn: Binding(get: { prefs.showTorveScoreOnCards }, set: { update(cardScore: $0) }))
            Toggle("Ratings on Landscape Cards", isOn: Binding(get: { prefs.allowRatingsOnLandscapeCards }, set: { update(landscape: $0) }))
            TVChoicePicker(title: "Rating Pill Position", identifier: "ratings.position",
                selection: Binding(get: { prefs.pillPosition.name }, set: { update(position: $0 == "INSIDE" ? .inside : .outside) }),
                options: [TVChoiceOption(id: "INSIDE", label: "Inside Card"), TVChoiceOption(id: "OUTSIDE", label: "Outside Card")], settingsRow: true)
            TVChoicePicker(title: "Pill Style", identifier: "ratings.style",
                selection: Binding(get: { prefs.pillStyle.name }, set: { update(style: $0 == "LETTER" ? .letter : .icon) }),
                options: [TVChoiceOption(id: "ICON", label: "With Icon"), TVChoiceOption(id: "LETTER", label: "With Letter")], settingsRow: true)
            TVChoicePicker(title: "Max Ratings on Card", identifier: "ratings.maximum",
                selection: Binding(get: { String(prefs.maxRatingsOnCard) }, set: { if let count = Int32($0) { update(maximum: count) } }),
                options: (1...9).map { TVChoiceOption(id: String($0), label: String($0)) }, settingsRow: true)
        }
        TVSettingsGroup("TORVE Score Weights") {
            Text("Adjust how much each rating source contributes to the combined TORVE score.")
                .font(AppleTypography.caption).foregroundStyle(AppleAccessTheme.muted)
            ForEach(weights.keys.sorted { $0.displayName < $1.displayName }, id: \.name) { source in
                TVSettingsField(source.displayName, text: Binding(get: { weightDrafts[source.name] ?? String(weights[source]?.int32Value ?? 0) }, set: { value in
                    weightDrafts[source.name] = value
                    if let weight = Int32(value), (0...100).contains(weight) {
                        var updated = weights; updated[source] = KotlinInt(int: weight); update(newWeights: updated)
                    }
                })).accessibilityIdentifier("ratings.weight." + source.name)
            }
            Button("Reset Weights") { weightDrafts = [:]; update(newWeights: MediaRatingsKt.defaultTorveWeights()) }
        }
        TVSettingsGroup("Rating Sources") {
            ForEach(Array(order.enumerated()), id: \.element.name) { index, source in
                VStack(alignment: .leading, spacing: 12) {
                    Toggle(source.displayName, isOn: Binding(get: { prefs.enabledProviders.contains(source) }, set: { enabled in
                        var sources = prefs.enabledProviders as? [RatingSource] ?? []
                        if enabled && !sources.contains(source) { sources.append(source) }
                        if !enabled { sources.removeAll { $0 == source } }
                        update(enabled: sources)
                    })).accessibilityIdentifier("ratings.enabled." + source.name)
                    HStack(spacing: 20) {
                        Button { move(index, by: -1) } label: { Label("Move up", systemImage: "arrow.up") }.disabled(index == 0)
                        Button { move(index, by: 1) } label: { Label("Move down", systemImage: "arrow.down") }.disabled(index == order.count - 1)
                    }
                }
            }
        }
        Button("Reset to Defaults", role: .destructive) { resetting = true }
            .appleConfirmationDialog("Reset rating settings?", isPresented: $resetting, titleVisibility: .visible) {
                Button("Reset", role: .destructive) { weightDrafts = [:]; preferences.vm.updateRatingPrefs(prefs: AppleViewModels.shared.defaultRatingPreferences()) }
                Button("Cancel", role: .cancel) {}
            }
    }
    private func move(_ index: Int, by offset: Int) {
        var values = order
        guard values.indices.contains(index), values.indices.contains(index + offset) else { return }
        let source = values.remove(at: index); values.insert(source, at: index + offset); update(newOrder: values)
    }
    private func update(detail: Bool? = nil, detailScore: Bool? = nil, cardScore: Bool? = nil, landscape: Bool? = nil,
                        position: RatingPillPosition? = nil, style: RatingPillStyle? = nil, maximum: Int32? = nil,
                        newWeights: [RatingSource: KotlinInt]? = nil, enabled: [RatingSource]? = nil, newOrder: [RatingSource]? = nil) {
        preferences.vm.updateRatingPrefs(prefs: prefs.doCopy(showRatingsOnDetailPage: detail ?? prefs.showRatingsOnDetailPage,
            showTorveScoreOnDetailPage: detailScore ?? prefs.showTorveScoreOnDetailPage,
            showTorveScoreOnCards: cardScore ?? prefs.showTorveScoreOnCards, torveWeights: newWeights ?? prefs.torveWeights,
            enabledProviders: enabled ?? prefs.enabledProviders, providerOrder: newOrder ?? prefs.providerOrder,
            maxRatingsOnCard: maximum ?? prefs.maxRatingsOnCard, allowRatingsOnLandscapeCards: landscape ?? prefs.allowRatingsOnLandscapeCards,
            pillStyle: style ?? prefs.pillStyle, pillPosition: position ?? prefs.pillPosition))
    }
}
