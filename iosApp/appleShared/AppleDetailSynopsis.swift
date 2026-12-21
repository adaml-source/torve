import SwiftUI
import shared

/// A single detail-page synopsis; artwork explicitly opts out of this content.
struct AppleDetailSynopsis: View {
    let item: MediaItem
    @StateObject private var localization = AppleMediaLocalization()
    @ObservedObject private var preferences = ApplePreferencesStore.shared
    @State private var story: ApplePlaybackSynopsis?
    @State private var storyKey: String?
    @State private var expanded = false
    private var language: String { preferences.state.appLanguage.code }
    private var mediaType: String { item.type == .series ? "tv" : "movie" }
    private var identity: String { item.tmdbId.map { String($0.int32Value) } ?? AppleDetailNavigation.shared.mediaId(item: item) }
    private var lookupKey: String { AppleMediaLocalization.key(identity, mediaType, language) + ":" + AppleViewModels.shared.nativeFeatures().owner() }
    private var localized: MediaItem? { localization.value(id: identity, type: mediaType, language: language) }
    private var localizedOverview: String? {
        guard let text = localized?.overview, !text.isEmpty else { return nil }
        return text
    }
    private var overview: String {
        // An installed extension owns its language and may complete a saved
        // card after this view mounts. Never let an earlier empty fallback
        // suppress the provider description that arrives in place.
        if ExtensionRuntimePolicy.shared.userMetadataOnly { return item.overview ?? "" }
        let savedStory = storyKey == lookupKey ? story?.overview : nil
        return savedStory?.isEmpty == false ? savedStory! : localizedOverview ?? item.overview ?? ""
    }
    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            if !overview.isEmpty {
                HStack {
                    Text("Synopsis").font(AppleTypography.headline)
                    Spacer()
                    if overview.count > 240 {
                        Button(expanded ? "Show less" : "Read full synopsis") { expanded.toggle() }
                            .accessibilityIdentifier("detail.synopsis.more")
                    }
                }
                Text(overview).font(AppleTypography.body).foregroundStyle(.secondary)
                    .lineLimit(expanded ? nil : 6).fixedSize(horizontal: false, vertical: true)
                    .accessibilityIdentifier("detail.synopsis.text")
                    #if DEBUG && os(iOS)
                    .background(ApplePosterLatencyProbe(url: "synopsis:" + lookupKey,
                        ready: localized?.overview?.isEmpty == false && overview == localized?.overview,
                        stage: "synopsis").id(lookupKey))
                    #endif
                if storyKey == lookupKey, let source = story?.source { Text(source).font(AppleTypography.caption).foregroundStyle(.secondary).accessibilityIdentifier("detail.synopsis.source") }
            }
        }.task(id: lookupKey) {
            let key = lookupKey, selectedLanguage = language
            story = nil; storyKey = nil; expanded = false
            if ExtensionRuntimePolicy.shared.userMetadataOnly { return }
            // Share the explicit-language card cache; a full-detail refresh or
            // a longer English plot must not hold up the selected translation.
            await localization.load(id: identity, type: mediaType, language: selectedLanguage)
            guard !Task.isCancelled, key == lookupKey else { return }
            guard selectedLanguage == "en" else { return }
            let result = try? await AppleViewModels.shared.nativeFeatures().fullSynopsis(item: item, season: nil, episode: nil, fallback: localized?.overview ?? item.overview ?? "")
            guard !Task.isCancelled, key == lookupKey else { return }
            story = result; storyKey = key
        }
    }
}

#if os(tvOS)
/// Remote focus advances through readable portions of a long plot, including a
/// single-paragraph source. Each focused portion fits within a TV reader pane.
struct AppleTVReadableText: View {
    let text: String
    let identifier: String
    let prefix: String
    let upTarget: String
    var downTarget: String? = nil
    var font: Font = AppleTypography.body
    let focus: FocusState<String?>.Binding
    private var portions: [String] {
        text.components(separatedBy: "\n\n").flatMap { paragraph -> [String] in
            var result: [String] = [], current = ""
            for word in paragraph.split(whereSeparator: \.isWhitespace) {
                if current.count + word.count > 320 && !current.isEmpty { result.append(current); current = "" }
                current += (current.isEmpty ? "" : " ") + word
            }
            if !current.isEmpty { result.append(current) }
            return result
        }
    }
    private func target(_ index: Int) -> String { index == 0 ? prefix : "\(prefix).\(index)" }
    var body: some View {
        let parts = portions
        VStack(alignment: .leading, spacing: 16) {
            ForEach(parts.indices, id: \.self) { index in
                Text(parts[index]).font(font).fixedSize(horizontal: false, vertical: true)
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .focusable().focused(focus, equals: target(index)).focusEffectDisabled()
                    .accessibilityIdentifier(index == 0 ? identifier : "\(identifier).\(index)")
                    .onMoveCommand { direction in
                        if direction == .up { focus.wrappedValue = index == 0 ? upTarget : target(index - 1) }
                        if direction == .down {
                            if index + 1 < parts.count { focus.wrappedValue = target(index + 1) }
                            else if let downTarget { focus.wrappedValue = downTarget }
                        }
                    }
            }
        }.task(id: text) {
            await Task.yield()
            guard !Task.isCancelled else { return }
            focus.wrappedValue = prefix
        }
    }
}
#endif
