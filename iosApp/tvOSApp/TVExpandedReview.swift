#if DEBUG && os(tvOS)
import SwiftUI
import shared

enum TVExpandedReceipt {
    static func write(_ name: String, _ report: [String: Any]) {
        guard let data = try? JSONSerialization.data(withJSONObject: report, options: [.sortedKeys]) else { return }
        try? data.write(to: FileManager.default.urls(for: .documentDirectory, in: .userDomainMask)[0].appendingPathComponent(name), options: .atomic)
    }
}

@MainActor enum TVFocusPreviewChecks {
    static func run() -> [String: Bool] {
        let suite = "Torve.FocusPreview.Checks." + UUID().uuidString
        let defaults = UserDefaults(suiteName: suite)!
        defer { defaults.removePersistentDomain(forName: suite) }
        var owner = "account/profile-a"
        let store = TVFocusPreviewStore(defaults: defaults, owner: { owner })
        var checks: [String: Bool] = [:]
        checks["globalDefaultsOff"] = !store.global
        checks["trailerDefaults"] = !store.trailers && !store.sound && store.delay == 2.5
        store.set("trailers", true); store.set("sound", true); store.setDelay("5.0")
        store.set("section:HERO", false); store.set("section:UP_NEXT", true)
        store.set("page:movies", true); store.set("page:shows", false)
        checks["individualRowsIndependent"] = !store.enabled("section:HERO", defaultValue: true) && store.enabled("section:UP_NEXT")
        checks["individualPagesIndependent"] = store.enabled("page:movies") && !store.enabled("page:shows")
        store.set("global", true)
        checks["globalOverridesEveryKey"] = ["section:HERO", "page:shows", "page:library", "new:row"].allSatisfy { store.enabled($0) }
        checks["globalRetainsChoices"] = !store.individual("section:HERO", defaultValue: true) && store.individual("section:UP_NEXT") && !store.individual("page:shows")
        let reopened = TVFocusPreviewStore(defaults: defaults, owner: { owner })
        checks["persistsAcrossRelaunch"] = reopened.global && reopened.individual("page:movies")
        checks["trailerPreferences"] = reopened.trailers && reopened.sound && reopened.delay == 5
        reopened.set("global", false)
        checks["disablingGlobalRestoresChoices"] = !reopened.enabled("section:HERO", defaultValue: true) && reopened.enabled("section:UP_NEXT") && !reopened.enabled("page:shows")
        owner = "account/profile-b"
        checks["switchingProfileDoesNotLeakBeforeActivation"] = !reopened.global && !reopened.enabled("page:movies")
        checks["privateTrailerPreferences"] = !reopened.trailers && !reopened.sound && reopened.delay == 2.5
        reopened.set("global", true)
        owner = "account/profile-a"; reopened.activate()
        checks["profilesSaveSeparately"] = !reopened.global && reopened.enabled("page:movies") && !reopened.enabled("page:shows")
        let rows = [["movie:a", "movie:b"], ["movie:c", "movie:d"]]
        func expanded(_ focus: String?) -> [String] {
            rows.compactMap { TVFocusPreviewSelection.selectedID(ids: $0, prefix: "grid", focus: focus) }
        }
        checks["menuFocusExpandsNoPosters"] = expanded("menu_home").isEmpty
        checks["noFocusExpandsNoPosters"] = expanded(nil).isEmpty
        checks["onlyFocusedPosterExpands"] = expanded("grid_movie:b") == ["movie:b"]
        checks["changingRowsCollapsesPreviousPreview"] = expanded("grid_movie:d") == ["movie:d"]
        checks["focusMustMatchRowPrefix"] = TVFocusPreviewSelection.selectedID(ids: rows[0], prefix: "section:HERO", focus: "grid_movie:a") == nil
        return checks
    }
}

struct TVFocusPreviewReview: View {
    @StateObject private var home = TVHomeLayoutStore()
    @ObservedObject private var preview = TVFocusPreviewStore.shared
    @State private var ready = false
    @FocusState private var reviewFocus: String?
    private var mode: String { ProcessInfo.processInfo.arguments.first { $0.hasPrefix("--torve-focus-preview-review=") }?.components(separatedBy: "=").last ?? "global" }
    var body: some View {
        VStack(alignment: .leading, spacing: 24) {
            Text(mode == "rows" ? "Home layouts · Focus Preview" : "Appearance · Focus Preview").font(.system(size: 34, weight: .semibold))
            if ready {
                ScrollView {
                    VStack(alignment: .leading, spacing: 24) {
                        if mode == "clip" {
                            let row = TVRow(id: "check", title: "Focus preview", subtitle: "2026", artwork: nil, mediaType: "movie",
                                season: 0, episode: 0, progress: 0, targetId: "local-trailer-check", backdrop: nil, logo: nil,
                                overview: String(repeating: "A letter arrives from the edge of the city. Inside, a map traces a forgotten road across the river and into a valley of abandoned villages. ", count: 4) + "End of preview.",
                                ratings: [], watched: false, favorite: false, programmes: [], status: "", year: 2026)
                            TVSpotlightRail(rows: [row], prefix: "review", focus: $reviewFocus) { _ in }
                                .onAppear { reviewFocus = "review_check" }
                        } else if mode == "rows" { TVHomeFocusPreviewSettings(home: home) }
                        else { TVFocusPreviewSettings() }
                    }.padding(16)
                }
            } else { ProgressView() }
        }.padding(56).frame(width: 1350).frame(maxWidth: .infinity, maxHeight: .infinity)
            .background(AppleAccessTheme.background).buttonStyle(TVSettingsButtonStyle()).toggleStyle(TVSettingsToggleStyle())
            .task {
                try? await Task.sleep(for: .seconds(2))
                preview.activate(); preview.set("global", mode == "global")
                if mode == "clip" || mode == "trailers" { preview.set("trailers", true) }
                preview.set("page:movies", true); preview.set("page:shows", false); preview.set("page:library", true)
                preview.set("section:HERO", true); preview.set("section:UP_NEXT", false); preview.set("section:CONTINUE_WATCHING", true)
                ready = true
                let checks = TVFocusPreviewChecks.run()
                TVExpandedReceipt.write("focus-preview-checks.json", ["checks": checks, "passed": checks.values.allSatisfy { $0 },
                    "mode": mode, "global": preview.global, "individualControlsVisible": !preview.global])
            }
    }
}

/// Original spoken-language fixtures exercise the production inspector, source
/// picker, shared resolver and player. No audio track is manually selected here.
struct TVGermanProofReview: View {
    @StateObject private var detail = DetailViewModelWrapper()
    @ObservedObject private var preferences = ApplePreferencesStore.shared
    @ObservedObject private var cache = AppleSourceTrackCache.shared
    @State private var ready = false
    @State private var selected: ParsedStream?
    @State private var address: String?
    private var arguments: [String] { ProcessInfo.processInfo.arguments }
    private var owner: String { AppleViewModels.shared.nativeFeatures().owner() }
    private var streams: [ParsedStream] {
        var files = [("English.2026.2160p.WEB-DL.English", "english.mp4"),
                     ("Misleading.2026.2160p.WEB-DL.German", "misleading.mp4"),
                     ("Subtitles.only.2026.2160p.German", "subtitles.mkv")]
        if !arguments.contains("--german-proof-no-match") { files.append(("Original.bilingual.2026.1080p.WEB-DL.English.German", "bilingual.mp4")) }
        return files.map { title, file in
            StreamParser.shared.parse(stream: StremioStream(name: "Original language test media", title: title,
                infoHash: nil, infoHashSnake: nil, hash: nil, fileIdx: nil,
                url: "http://127.0.0.1:18186/" + file, externalUrl: nil, magnet: nil, ytId: nil,
                behaviorHints: nil, description: nil), fallbackAddonName: "Original language test media",
                addonBaseUrl: "http://original-language-extension.invalid/manifest.json")
        }
    }
    var body: some View {
        Group {
            if !ready { ProgressView("Preparing language check") }
            else if arguments.contains("--german-proof-family-locked") { AppleFamilyControlsScreen() }
            else if arguments.contains("--german-proof-settings") { TVSettingsPanel(initialSection: "Playback") }
            else if let address { ApplePlayerView(url: address, title: "Original bilingual test · English default / Deutsch available") }
            else {
                TVSourcePickerContent(streams: streams,
                    opening: detail.state.isResolving,
                    resolveError: detail.sourceOpeningError,
                    autoSelect: preferences.state.autoPlayEnabled && !arguments.contains("--german-proof-sources-only"),
                    onSelect: { source in
                        selected = source
                        TVExpandedReceipt.write("german-selection.json", ["title": source.title,
                            "verified": source.trackLanguagesVerified, "audio": source.languages,
                            "subtitles": source.subtitleLanguages, "preferred": preferences.state.preferredAudioLanguage,
                            "automatic": preferences.state.autoPlayEnabled])
                        detail.resolveStream(source)
                    }).padding(48)
            }
        }.background(AppleAccessTheme.background)
            .task {
                guard !ready else { return }
                // Account preferences deliberately do not persist for guests.
                // Use the existing network-isolated test identity, never a real account.
                guard TVCatchupBackendIsolation.isConfigured(URLSessionConfiguration.default) else { return }
                let auth = AppleViewModels.shared.auth()
                if (try? await auth.getCurrentUser()) == nil {
                    _ = try? await auth.signInViaPairing(accessToken: "native-tvos-test-only-access",
                        refreshToken: "native-tvos-test-only-refresh", expiresInSeconds: 3600,
                        userId: "native-tvos-catchup-review", email: "tvos-check@example.invalid",
                        displayName: "TV fixture", isVerified: true, deviceId: nil)
                }
                guard (try? await auth.getAuthenticatedUser())?.id == "native-tvos-catchup-review" else { return }
                try? await AppleViewModels.shared.familyControls().initialize()
                try? await AppleViewModels.shared.familyControls().refreshRemote()
                try? await Task.sleep(for: .seconds(2))
                preferences.vm.setPreferredAudioLanguage(language: "de")
                preferences.vm.setAutoPlayEnabled(enabled: true)
                preferences.vm.setCachedOnly(enabled: false)
                preferences.vm.setAllowSubtitleLanguageFallback(enabled: false)
                preferences.setSourceAudioScanningEnabled(true, owner: owner)
                cache.clearForReview()
                try? await Task.sleep(for: .seconds(1))
                preferences.vm.refreshSettings()
                try? await Task.sleep(for: .seconds(1))
                guard preferences.state.preferredAudioLanguage.lowercased() == "de",
                      preferences.state.autoPlayEnabled, !preferences.state.allowSubtitleLanguageFallback else { return }
                ready = true
                for _ in 0..<200 {
                    let enriched = streams.map { cache.applying(to: $0, owner: owner) }
                    TVExpandedReceipt.write("german-inspection.json", ["selected": selected?.title ?? "",
                        "resolved": address != nil, "autoPlay": preferences.state.autoPlayEnabled,
                        "preferred": preferences.state.preferredAudioLanguage,
                        "resolveError": detail.sourceOpeningError ?? "",
                        "subtitleFallback": preferences.state.allowSubtitleLanguageFallback,
                        "streams": enriched.map { ["title": $0.title, "verified": $0.trackLanguagesVerified,
                            "audio": $0.languages, "subtitles": $0.subtitleLanguages] as [String: Any] }])
                    do { try await Task.sleep(for: .milliseconds(250)) } catch { return }
                }
            }
            .onChange(of: detail.state.resolvedStream?.url) { _, value in
                if let value { address = value }
            }
    }
}
#endif
