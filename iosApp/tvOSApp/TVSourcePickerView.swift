import SwiftUI
import shared

struct TVChoiceOption: Identifiable {
    let id: String
    let label: String
}

/// Typed settings use the same fixed-size trigger and remote choice sheet.
struct TVValuePicker<Value: Equatable>: View {
    let title: String
    let identifier: String
    @Binding var selection: Value
    let options: [(Value, String)]
    var body: some View {
        TVChoicePicker(title: title, identifier: identifier,
            selection: Binding(get: { options.firstIndex { $0.0 == selection }.map(String.init) ?? "" },
                               set: { if let index = Int($0), options.indices.contains(index) { selection = options[index].0 } }),
            options: options.enumerated().map { TVChoiceOption(id: String($0.offset), label: $0.element.1) }, settingsRow: true)
    }
}

/// A long choice list gets a full remote-navigable sheet instead of off-screen segments.
struct TVChoicePicker: View {
    let title: String
    let identifier: String
    @Binding var selection: String
    let options: [TVChoiceOption]
    var icon: String? = nil
    var focusBinding: FocusState<String?>.Binding? = nil
    var requestInitialFocus = false
    var onFocus: ((Bool) -> Void)? = nil
    var settingsRow = false
    var valueOnly = false
    var clearSelectionHistory: (() -> Void)? = nil
    var move: ((MoveCommandDirection) -> Void)? = nil
    @State private var choosing = false
    @FocusState private var triggerFocused: String?
    @FocusState private var choiceFocused: String?
    private var triggerBinding: FocusState<String?>.Binding { focusBinding ?? $triggerFocused }
    private var trigger: some View {
        Button { choosing = true } label: {
            if let icon {
                Image(systemName: icon).font(AppleTypography.body).frame(width: 24, height: 24)
                    .accessibilityLabel(title)
                    .accessibilityValue(options.first(where: { $0.id == selection })?.label ?? selection)
            } else if valueOnly {
                HStack(spacing: 12) {
                    Text(LocalizedStringKey(options.first(where: { $0.id == selection })?.label ?? title))
                        .font(.system(size: 24, weight: .medium)).lineLimit(1).frame(maxWidth: .infinity, alignment: .leading)
                    Image(systemName: "chevron.down").font(.system(size: 18)).foregroundStyle(AppleAccessTheme.muted)
                }
            } else if settingsRow {
                HStack(spacing: 24) {
                    Text(LocalizedStringKey(title)).font(AppleTypography.body.weight(.medium))
                    Spacer(minLength: 24)
                    Text(LocalizedStringKey(options.first(where: { $0.id == selection })?.label ?? selection))
                        .font(AppleTypography.body).foregroundStyle(AppleAccessTheme.muted).lineLimit(1)
                    Image(systemName: "chevron.right").font(.system(size: 18)).foregroundStyle(AppleAccessTheme.muted)
                }
            } else {
            VStack(alignment: .leading, spacing: 6) {
                Text(LocalizedStringKey(title)).font(AppleTypography.callout)
                Text(LocalizedStringKey(options.first(where: { $0.id == selection })?.label ?? title)).lineLimit(2)
            }.frame(maxWidth: .infinity, alignment: .leading)
            }
        }.modifier(TVChoiceMove(action: move))
    }
    var body: some View {
        Group {
            if settingsRow { trigger.buttonStyle(TVSettingsButtonStyle()) }
            else { trigger.buttonStyle(AppleAccessButtonStyle(compact: icon != nil)) }
        }.accessibilityLabel(LocalizedStringKey(title))
            .accessibilityValue(options.first(where: { $0.id == selection })?.label ?? selection)
            .focused(triggerBinding, equals: identifier)
            .accessibilityIdentifier(identifier)
            .fullScreenCover(isPresented: $choosing, onDismiss: { triggerBinding.wrappedValue = identifier }) {
                VStack(alignment: .leading, spacing: 24) {
                    HStack {
                        Text(LocalizedStringKey(title)).font(AppleTypography.title2)
                        Spacer()
                        Button("Done") { choosing = false }
                    }
                    if let clearSelectionHistory {
                        Button("Clear search history") { clearSelectionHistory(); choosing = false }
                            .buttonStyle(AppleAccessButtonStyle(compact: true))
                            .accessibilityIdentifier(identifier + ".clear")
                    }
                    ScrollView {
                        LazyVStack(spacing: 14) {
                            ForEach(options) { option in
                                Button { selection = option.id; choosing = false } label: {
                                    HStack {
                                        Text(LocalizedStringKey(option.label))
                                        Spacer()
                                        if selection == option.id { Image(systemName: "checkmark") }
                                    }.frame(maxWidth: .infinity)
                                }.buttonStyle(TVSettingsButtonStyle(selected: selection == option.id))
                                    .focused($choiceFocused, equals: option.id)
                                    .accessibilityIdentifier(identifier + ".option." + option.id)
                            }
                        }.padding(12)
                    }
                }.padding(48).frame(width: 1000)
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
                    .background(AppleAccessTheme.background)
                    .buttonStyle(TVSettingsButtonStyle(expanded: false))
                    .onAppear { choiceFocused = options.contains(where: { $0.id == selection }) ? selection : options.first?.id }
                    .onExitCommand { choosing = false }
            }
            .onChange(of: triggerBinding.wrappedValue) { _, value in onFocus?(value == identifier) }
            .onAppear { if requestInitialFocus { triggerBinding.wrappedValue = identifier } }
    }
}

private struct TVChoiceMove: ViewModifier {
    var action: ((MoveCommandDirection) -> Void)?
    @ViewBuilder func body(content: Content) -> some View {
        if let action { content.onMoveCommand(perform: action) } else { content }
    }
}

struct TVPlaybackLanguageSettings: View {
    var settingsRows = false
    @ObservedObject private var preferences = ApplePreferencesStore.shared
    private var preferred: String {
        let value = preferences.state.preferredAudioLanguage.lowercased()
        if value.isEmpty || value == "system" { return "system" }
        if value == "any" { return "any" }
        return PlaybackLanguagePolicy.shared.preferredLanguage(preference: value,
            appLanguage: preferences.state.appLanguage.code)
    }
    var body: some View {
        TVChoicePicker(title: "Preferred audio language", identifier: "playback.preferredLanguage",
            selection: Binding(get: { preferred }, set: { preferences.vm.setPreferredAudioLanguage(language: $0) }),
            options: [TVChoiceOption(id: "system", label: "Use app language"), TVChoiceOption(id: "any", label: "Any language")] +
                SourceLanguages.shared.allOptions().map { TVChoiceOption(id: $0.code, label: $0.label) }, requestInitialFocus: !settingsRows, settingsRow: settingsRows)
            .onAppear { preferences.vm.refreshSettings() }
        Toggle("Include matching subtitles", isOn: Binding(
            get: { preferences.state.allowSubtitleLanguageFallback },
            set: { preferences.vm.setAllowSubtitleLanguageFallback(enabled: $0) }
        )).accessibilityIdentifier("playback.subtitleFallback")
        Text("Choose audio automatically. Allow matching subtitles to include sources with subtitles in this language when matching audio is unavailable.")
            .font(AppleTypography.caption).foregroundStyle(AppleAccessTheme.muted).fixedSize(horizontal: false, vertical: true)
    }
}

/// Observes the same VM as TelevisionRoot, including cancel/retry and cloud preparation.
/// The existing Apple inspector/cache is shared with iPhone; source rows only show audio.
struct TVSourcePickerView: View {
    @ObservedObject var wrapper: DetailViewModelWrapper
    let onSelect: (ParsedStream) -> Void
    @ObservedObject private var preferences = ApplePreferencesStore.shared
    var body: some View {
        TVSourcePickerContent(streams: wrapper.state.streams as? [ParsedStream] ?? [],
            loading: wrapper.state.isLoadingStreams || wrapper.state.isLoadingMoreSources,
            opening: wrapper.state.isResolving || wrapper.state.preparing != nil || wrapper.waitingForProviderRecovery,
            preparingTitle: wrapper.state.preparing?.title, preparingStartedAt: wrapper.state.preparing?.startedAt,
            openingStream: wrapper.selectedSource ?? wrapper.state.autoPlayStream, resolveError: wrapper.waitingForProviderRecovery ? nil : wrapper.sourceOpeningError,
            searchError: wrapper.state.streamsError, autoSelect: preferences.state.autoPlayEnabled, onSelect: onSelect,
            onCancel: { wrapper.cancelSourceLookup() }, onRetry: { wrapper.retrySelectedSource() },
            onRefresh: { wrapper.retrySources() }, onHide: { wrapper.dismissStreamPicker() }, sourceStatistics: wrapper.state.sourceStatistics,
            hiddenBySettings: wrapper.state.streamFilterHiddenCount,
            playbackContext: "\(wrapper.state.mediaItem?.id ?? "")|\(wrapper.state.streamContextSeason?.int32Value ?? -1)|\(wrapper.state.streamContextEpisode?.int32Value ?? -1)")
            .onAppear { wrapper.onSourceSheetOpened() }
    }
}

struct TVSourcePickerContent: View {
    let streams: [ParsedStream]
    var loading = false
    var opening = false
    var preparingTitle: String? = nil
    var preparingStartedAt: Int64? = nil
    var openingStream: ParsedStream? = nil
    var resolveError: String? = nil
    var searchError: String? = nil
    var autoSelect = false
    let onSelect: (ParsedStream) -> Void
    var onCancel: () -> Void = {}
    var onRetry: () -> Void = {}
    var onRefresh: () -> Void = {}
    var onHide: () -> Void = {}
    var sourceStatistics: [ProviderSourceStat] = []
    var hiddenBySettings: Int32 = 0
    var playbackContext = ""
    @FocusState private var recoveryFocused: Bool
    @State private var repairSection = "Connections"
    @State private var repairContext = ""
    @State private var showRepair = false
    @State private var showStatistics = false
    @ObservedObject private var preferences = ApplePreferencesStore.shared
    @ObservedObject private var cache = AppleSourceTrackCache.shared
    @StateObject private var inspection = AppleSourceTrackInspection()
    @State private var sort = "DEFAULT"
    @State private var quality = ""
    @State private var sourceKind = "ALL"
    @State private var language = "PREFERRED"
    @State private var cachedOnly = false
    @State private var autoAttempted = false
    @State private var manuallyOpenedStream: ParsedStream?
    private var activeOpeningStream: ParsedStream? {
        AppleOpeningSourcePolicy.source(manual: manuallyOpenedStream, automatic: openingStream,
            preparingTitle: preparingTitle, candidates: streams, title: { $0.title })
    }
    private var owner: String { AppleViewModels.shared.nativeFeatures().owner() }
    private var scansAudio: Bool { preferences.sourceAudioScanningEnabled(owner: owner) }
    private var enriched: [ParsedStream] { streams.map { cache.applying(to: $0, owner: owner) } }
    private var preferredLanguage: String {
        PlaybackLanguagePolicy.shared.preferredLanguage(preference: preferences.state.preferredAudioLanguage,
            appLanguage: preferences.state.appLanguage.code)
    }
    private var effectiveLanguage: String { language == "PREFERRED" ? preferredLanguage : language }
    private var candidates: [ParsedStream] {
        AppleViewModels.shared.nativeFeatures().sortedSources(sources: enriched, mode: sort,
            quality: quality, cachedOnly: cachedOnly)
            .filter { SourceFilters.shared.matches(stream: $0, filter: sourceKind) }
    }
    private var visible: [ParsedStream] {
        candidates.filter { stream in
            if !effectiveLanguage.isEmpty && effectiveLanguage != "UNKNOWN",
               scansAudio, AppleSourceTrackInspection.readableURL(stream) != nil, !stream.trackLanguagesVerified { return false }
            return SourceLanguages.shared.matchesPreference(stream: stream, language: effectiveLanguage,
                allowSubtitles: preferences.state.allowSubtitleLanguageFallback)
        }
    }
    private var inspectionID: String {
        owner + "\n\(preferences.audioScanningRevision)\n\(opening || resolveError != nil)\n" + candidates.compactMap { AppleSourceTrackCache.key($0, owner: owner) }.joined(separator: "\n")
    }
    private var languageOptions: [TVChoiceOption] {
        [TVChoiceOption(id: "PREFERRED", label: preferredLanguage.isEmpty ? "Any audio" : "Audio · " + preferredLanguage.uppercased()),
         TVChoiceOption(id: "", label: "All languages")] +
            SourceLanguages.shared.options(streams: enriched).map { TVChoiceOption(id: $0.code, label: $0.label) } +
            [TVChoiceOption(id: "UNKNOWN", label: "Unknown / unspecified")]
    }
    private func recover(_ notice: SourceLookupNotice) {
        switch notice.target {
        case "clear":
            language = ""; quality = ""; cachedOnly = false; sourceKind = "ALL"
        case "retry": onRefresh()
        default:
            switch notice.target {
            case "extensions": repairSection = "Content sources"
            case "indexers": repairSection = "Usenet"
            case "playback": repairSection = "Source filters"
            default: repairSection = "Connections"
            }
            repairContext = owner + "|" + playbackContext
            showRepair = true
        }
    }

    var body: some View {
        let matches = visible
        let notice = SourceLookupPresentation.shared.notice(returned: Int32(streams.count), visible: Int32(matches.count),
            loading: loading || inspection.checking || opening || resolveError != nil, hidden: hiddenBySettings,
            error: searchError, rows: sourceStatistics, offline: AppleNetworkMonitor.shared.wasOffline)
        VStack(alignment: .leading, spacing: 20) {
            HStack {
                VStack(alignment: .leading, spacing: 6) {
                    Text("Select source").font(AppleTypography.title2)
                    if !matches.isEmpty {
                        AppleUIText("\(matches.count) matching sources").font(AppleTypography.caption).foregroundStyle(AppleAccessTheme.muted)
                    }
                }
                Spacer()
                if !sourceStatistics.isEmpty {
                    Button("Source statistics") { showStatistics = true }.accessibilityIdentifier("sources.stats")
                }
                Button("Close", action: onHide).disabled(opening).accessibilityIdentifier("sources.close")
            }.buttonStyle(AppleAccessButtonStyle(compact: true))
            if let notice {
                Text(LocalizedStringKey(notice.title)).font(AppleTypography.title3.weight(.bold))
                    .accessibilityAddTraits(.isHeader).accessibilityIdentifier("sources.empty")
                AppleUIText(notice.detail).font(AppleTypography.body).foregroundStyle(AppleAccessTheme.muted)
                    .fixedSize(horizontal: false, vertical: true)
                Button { recover(notice) } label: { AppleUIText(notice.action) }
                    .buttonStyle(AppleAccessButtonStyle(tone: .primary, compact: true))
                    .focused($recoveryFocused).accessibilityIdentifier("sources.recover")
                    .onAppear { recoveryFocused = true }
            } else if !streams.isEmpty && !opening {
            HStack(spacing: 14) {
                TVChoicePicker(title: "Sources", identifier: "sources.provider", selection: $sourceKind,
                    options: SourceFilters.shared.options(streams: enriched).map { TVChoiceOption(id: $0.key, label: $0.label) },
                    requestInitialFocus: true, settingsRow: true, valueOnly: true)
                TVChoicePicker(title: "Sort", identifier: "sources.sort", selection: $sort, options: [
                    TVChoiceOption(id: "DEFAULT", label: "Best"), TVChoiceOption(id: "SIZE_DESC", label: "Largest"),
                    TVChoiceOption(id: "SIZE_ASC", label: "Smallest")], settingsRow: true, valueOnly: true)
                TVChoicePicker(title: "Quality", identifier: "sources.quality", selection: $quality,
                    options: [TVChoiceOption(id: "", label: "Quality")] + Array(Set(streams.map(\.quality))).sorted().map { TVChoiceOption(id: $0, label: $0) },
                    settingsRow: true, valueOnly: true)
                TVChoicePicker(title: "Audio", identifier: "sources.language", selection: $language,
                    options: languageOptions, settingsRow: true, valueOnly: true)
                Button { cachedOnly.toggle() } label: {
                    HStack(spacing: 10) {
                        Image(systemName: cachedOnly ? "checkmark.icloud.fill" : "icloud")
                        Text("Cached").lineLimit(1).fixedSize()
                    }.frame(maxWidth: .infinity)
                }.buttonStyle(TVSettingsButtonStyle(selected: cachedOnly))
                    .accessibilityIdentifier("sources.cached").accessibilityLabel("Cached sources only")
                    .accessibilityValue(cachedOnly ? "On" : "Off")
            }.disabled(opening)
            AppleUIText(!scansAudio ? "Using provider language hints. Enable Scan source audio in Playback settings to verify ready files."
                : preferences.state.allowSubtitleLanguageFallback
                ? "Matching audio or subtitles. Readable files are checked before matching."
                : "Matching audio only. Readable files are checked before matching.")
                .font(AppleTypography.caption).foregroundStyle(AppleAccessTheme.muted)
            Divider().overlay(.white.opacity(0.08))
            }
            if loading {
                ProgressView("Searching your enabled providers…").accessibilityIdentifier("sources.searching")
            }
            if inspection.checking {
                ProgressView("Checking source tracks… \(inspection.completed) checked")
                    .accessibilityIdentifier("sources.checkingTracks")
            } else {
                if inspection.remaining > 0 {
                    Button("Check more sources (\(inspection.remaining) remaining)") { inspection.start(candidates, owner: owner) }
                }
                if inspection.unavailable > 0 {
                    AppleUIText("\(inspection.unavailable) sources could not be checked. All languages will show them.")
                        .font(AppleTypography.callout).foregroundStyle(.secondary)
                    Button("Retry track checks") { inspection.start(candidates, owner: owner, retry: true) }
                }
            }
            if opening {
                AppleSourceOpeningCard(releaseTitle: activeOpeningStream?.title ?? preparingTitle,
                    context: AppleSourceProgressContext(activeOpeningStream), startedAt: preparingStartedAt, onCancel: onCancel)
            } else if let resolveError {
                Text(AppleSourceOpeningMessage.text(resolveError))
                    .accessibilityIdentifier("sources.playbackError")
                HStack(spacing: 24) {
                    Button("Try source again", action: onRetry)
                    Button("Refresh sources", action: onRefresh)
                }
            }
            ForEach(Array(matches.enumerated()), id: \.offset) { index, stream in
                Button { manuallyOpenedStream = stream; onSelect(stream) } label: {
                    VStack(alignment: .leading, spacing: 8) {
                        if index == 0 && sort == "DEFAULT" && resolveError == nil && !loading {
                            Text("Top match").font(AppleTypography.caption.weight(.bold)).foregroundStyle(AppleAccessTheme.action)
                        }
                        Text(stream.title).font(AppleTypography.body.weight(.semibold)).lineLimit(2)
                        HStack(spacing: 20) {
                            Text("Audio: " + SourceLanguages.shared.label(stream: stream))
                            AppleUIText(stream.trackLanguagesVerified ? "Tracks checked" : "Language hints · unverified")
                        }.font(AppleTypography.caption).foregroundStyle(AppleAccessTheme.muted)
                        HStack(spacing: 16) {
                            Text(SourceFilters.shared.providerLabel(stream: stream))
                            if let size = stream.size { Text(size).monospacedDigit() }
                            if stream.isCached { Label("Cached", systemImage: "checkmark.icloud.fill") }
                        }.font(AppleTypography.caption).foregroundStyle(AppleAccessTheme.muted)
                        AppleSourceFormatBadges(stream: stream)
                    }.frame(maxWidth: .infinity, alignment: .leading)
                }.disabled(opening).accessibilityIdentifier("sources.row.\(index)")
            }
        }.padding(28).modifier(AppleGlassSurface(radius: 28, interactive: false))
            .buttonStyle(AppleAccessButtonStyle(expanded: true, compact: true)).toggleStyle(TVSettingsToggleStyle())
            .sheet(isPresented: $showStatistics, onDismiss: { recoveryFocused = notice != nil }) {
                VStack { Button("Done") { showStatistics = false }; SourceStatisticsView(rows: sourceStatistics) }.padding(36)
            }
            .fullScreenCover(isPresented: $showRepair, onDismiss: {
                if repairContext == owner + "|" + playbackContext { onRefresh() }
            }) {
                TVSettingsPanel(initialSection: repairSection)
            }
            .task(id: inspectionID) {
                guard !opening, resolveError == nil else { inspection.cancel(); return }
                inspection.start(candidates, owner: owner, automatic: true)
                attemptAutomaticSelection()
            }
            .onChange(of: cache.revision) { _, _ in attemptAutomaticSelection() }
            .onChange(of: loading) { _, busy in if busy { manuallyOpenedStream = nil } else { attemptAutomaticSelection() } }
            .onChange(of: owner) { _, _ in manuallyOpenedStream = nil }
            .onExitCommand { if opening { onCancel() } else { onHide() } }
            .onDisappear { inspection.cancel() }
    }
    private func attemptAutomaticSelection() {
        guard autoSelect, !autoAttempted, !loading, !opening, resolveError == nil,
              let source = visible.first else { return }
        // Readable files cannot pass a specific-language filter until their tracks are verified.
        autoAttempted = true
        manuallyOpenedStream = source
        inspection.cancel()
        onSelect(source)
    }
    private func sourceInformation(_ stream: ParsedStream) -> String {
        let parts: [String?] = [stream.addonName, stream.quality, stream.size, stream.isCached ? "Cached" : nil]
        return parts.compactMap { $0 }.joined(separator: " · ")
    }
}
