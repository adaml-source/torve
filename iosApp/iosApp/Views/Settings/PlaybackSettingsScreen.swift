import SwiftUI
import shared

struct PlaybackSettingsScreen: View {
    @StateObject private var wrapper = SettingsViewModelWrapper()
    @ObservedObject private var preferences = ApplePreferencesStore.shared
    private var owner: String { AppleViewModels.shared.nativeFeatures().owner() }

    private let codecOptions = ["HEVC Preferred", "H.264 Only", "Any"]
    private let hdrOptions = ["Prefer HDR", "SDR Only", "Auto"]
    private let qualityOptions = ["480p", "720p", "1080p", "2160p (4K)", "Remux 4K"]

    var body: some View {
        List {
            Section {
                NavigationLink { WatchNowSettings() } label: {
                    Label("Watch Now priority", systemImage: "list.number")
                }.accessibilityIdentifier("playback.priority")
            }
            languageSection
            autoPlaySection
            Section("OpenSubtitles") {
                AppleOpenSubtitlesSettings(state: wrapper.state, model: wrapper.viewModel)
                    .id(wrapper.state.personalDataUserId)
            }
            codecSection
            hdrSection
            qualitySection
            cacheSection
            Section("Source organization") {
                NavigationLink(value: Route.streamGroups) { Label("Stream Groups", systemImage: "folder") }
                NavigationLink(value: Route.regexPatterns) { Label("Regex Patterns", systemImage: "textformat.abc") }
            }
        }
        .localizedNavigationTitle("Playback")
        .accessibilityIdentifier("settings.playback.page")
    }

    // MARK: - Auto-Play

    private var languageSection: some View {
        Section {
            Picker("Preferred audio language", selection: Binding(
                get: {
                    let value = wrapper.state.preferredAudioLanguage.lowercased()
                    if value.isEmpty || value == "system" { return "system" }
                    if value == "any" { return "any" }
                    return PlaybackLanguagePolicy.shared.preferredLanguage(preference: value, appLanguage: wrapper.state.appLanguage.code)
                },
                set: { wrapper.viewModel.setPreferredAudioLanguage(language: $0) }
            )) {
                Text("Use app language").tag("system")
                Text("Any language").tag("any")
                ForEach(SourceLanguages.shared.allOptions(), id: \.code) { option in
                    AppleUIText(option.label).tag(option.code)
                }
            }
            .accessibilityIdentifier("playback.preferredLanguage")
            Toggle("Include matching subtitles", isOn: Binding(
                get: { wrapper.state.allowSubtitleLanguageFallback },
                set: { wrapper.viewModel.setAllowSubtitleLanguageFallback(enabled: $0) }
            ))
            .accessibilityIdentifier("playback.subtitleFallback")
            Toggle("Scan source audio", isOn: Binding(
                get: { preferences.sourceAudioScanningEnabled(owner: owner) },
                set: { preferences.setSourceAudioScanningEnabled($0, owner: owner) }
            ))
            .accessibilityIdentifier("playback.scanSourceAudio")
        } header: {
            Text("Playback language")
        } footer: {
            Text("Select your preferred audio automatically. Scanning checks audio tracks in small batches of cached or ready sources. Uncached videos are checked when ready to play. Turn scanning off to use provider language hints without background checks. Matching subtitles can be included when matching audio is unavailable.")
        }
    }

    private var autoPlaySection: some View {
        Section {
            Toggle("Auto-Play Best Stream", isOn: Binding(
                get: { wrapper.state.autoPlayEnabled },
                set: { wrapper.viewModel.setAutoPlayEnabled(enabled: $0) }
            ))
            Toggle("Auto-Play Next Episode", isOn: Binding(
                get: { wrapper.state.autoPlayNextEpisodeEnabled },
                set: { wrapper.viewModel.setAutoPlayNextEpisodeEnabled(enabled: $0) }
            )).accessibilityIdentifier("settings.autoplayNext")
        } footer: {
            Text("Auto-play best stream picks the highest-scored stream. Auto-play next episode continues to the next episode when playback finishes.")
        }
    }

    // MARK: - Codec

    private var codecSection: some View {
        Section("Codec Preference") {
            Picker("Codec", selection: Binding(
                get: {
                    switch wrapper.state.codecPreference {
                    case .hevcPreferred: return 0
                    case .h264Only: return 1
                    default: return 2
                    }
                },
                set: { index in
                    let pref: CodecPreference
                    switch index {
                    case 0: pref = .hevcPreferred
                    case 1: pref = .h264Only
                    default: pref = .any
                    }
                    wrapper.viewModel.setCodecPreference(pref: pref)
                }
            )) {
                ForEach(0..<codecOptions.count, id: \.self) { index in
                    Text(codecOptions[index]).tag(index)
                }
            }
            .pickerStyle(.segmented)
        }
    }

    // MARK: - HDR

    private var hdrSection: some View {
        Section("HDR Mode") {
            Picker("HDR", selection: Binding(
                get: {
                    switch wrapper.state.hdrMode {
                    case .preferHdr: return 0
                    case .sdrOnly: return 1
                    default: return 2
                    }
                },
                set: { index in
                    let mode: HdrMode
                    switch index {
                    case 0: mode = .preferHdr
                    case 1: mode = .sdrOnly
                    default: mode = .auto_
                    }
                    wrapper.viewModel.setHdrMode(mode: mode)
                }
            )) {
                ForEach(0..<hdrOptions.count, id: \.self) { index in
                    Text(hdrOptions[index]).tag(index)
                }
            }
            .pickerStyle(.segmented)
        }
    }

    // MARK: - Quality

    private var qualitySection: some View {
        Section {
            Picker("Max Quality", selection: Binding(get: { wrapper.state.maxQuality.name }, set: { AppleViewModels.shared.nativeFeatures().quality(maximum: true, name: $0) })) {
                ForEach(["REMUX_4K", "UHD_4K", "FHD_1080P", "HD_720P", "SD_480P", "UNKNOWN"], id: \.self) { Text($0.replacingOccurrences(of: "_", with: " ")).tag($0) }
            }
            Picker("Min Quality", selection: Binding(get: { wrapper.state.minQuality.name }, set: { AppleViewModels.shared.nativeFeatures().quality(maximum: false, name: $0) })) {
                ForEach(["REMUX_4K", "UHD_4K", "FHD_1080P", "HD_720P", "SD_480P", "UNKNOWN"], id: \.self) { Text($0.replacingOccurrences(of: "_", with: " ")).tag($0) }
            }

            if let maxSize = wrapper.state.maxFileSizeMb {
                HStack {
                    Text("Max File Size")
                    Spacer()
                    Text("\(maxSize) MB")
                        .foregroundColor(.secondary)
                }
            }

            Toggle("HDR Content", isOn: Binding(
                get: { wrapper.state.hdrEnabled },
                set: { wrapper.viewModel.setHdrEnabled(enabled: $0) }
            ))

            Toggle("Hide watched titles", isOn: Binding(
                get: { wrapper.state.hideWatched }, set: { wrapper.viewModel.setHideWatched(enabled: $0) }))
                .accessibilityIdentifier("settings.hideWatched")
            Toggle("Exclude season packs", isOn: Binding(
                get: { wrapper.state.excludeSeasonPacks }, set: { wrapper.viewModel.setExcludeSeasonPacks(enabled: $0) }))
                .accessibilityIdentifier("settings.excludeSeasonPacks")
            Toggle("Keep subtitles above controls", isOn: Binding(
                get: { wrapper.state.keepSubtitlesAboveControls }, set: { wrapper.viewModel.setKeepSubtitlesAboveControls(enabled: $0) }))
                .accessibilityIdentifier("settings.keepSubtitlesAboveControls")
            Toggle("Cached Streams Only", isOn: Binding(
                get: { wrapper.state.cachedOnly },
                set: { wrapper.viewModel.setCachedOnly(enabled: $0) }
            ))
        } header: {
            Text("Quality Limits")
        } footer: {
            Text("Restrict streams to your preferred quality range. Cached-only mode ensures instant playback through your debrid service.")
        }
    }

    // MARK: - Cache

    private var cacheSection: some View {
        Section {
            Toggle("Deduplicate Results", isOn: Binding(
                get: { wrapper.state.dedupeResults },
                set: { wrapper.viewModel.setDedupeResultsEnabled(enabled: $0) }
            ))
        } footer: {
            Text("Remove duplicate streams from different addons that point to the same source.")
        }
    }
}
