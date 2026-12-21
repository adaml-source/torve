
import SwiftUI
import shared
struct StreamPickerView: View {
    let streams: [ParsedStream]
    let isResolving: Bool
    let onStreamSelected: (ParsedStream) -> Void
    let onDismiss: () -> Void
    var onDownload: ((ParsedStream) -> Void)? = nil
    var onPlayOnDevice: (() -> Void)? = nil
    var onPlaySourceOnDevice: ((ParsedStream) -> Void)? = nil
    var isLoading: Bool = false
    var searchError: String? = nil
    var onRetry: (() -> Void)? = nil
    var preparing: PreparingStreamState? = nil
    var openingStream: ParsedStream? = nil
    var resolveError: String? = nil
    var onCancelResolution: (() -> Void)? = nil
    var onRetryResolution: (() -> Void)? = nil
    var sourceStatistics: [ProviderSourceStat] = []
    var onPlayPlex: (() -> Void)? = nil
    var openingPlex = false
    var plexError: String? = nil
    var hiddenBySettings: Int32 = 0
    var playbackContext = ""
    var offline: Bool? = nil
    @State private var repair: SourceRepair?
    @State private var repairOwner = ""
    @State private var repairContext = ""
    @State private var showStatistics = false
    @State private var sort = "DEFAULT"
    @State private var quality = ""
    @State private var cached = false
    @State private var language = "PREFERRED"
    @State private var sourceFilter = "ALL"
    @State private var manuallyOpenedStream: ParsedStream?
    @State private var showLanguageHelp = false
    @State private var showSortOptions = false
    @Environment(\.dynamicTypeSize) private var dynamicTypeSize
    @ObservedObject private var preferences = ApplePreferencesStore.shared
    @ObservedObject private var trackCache = AppleSourceTrackCache.shared
    @StateObject private var inspection = AppleSourceTrackInspection()
    private var openingSource: Bool { isResolving || preparing != nil }
    private var activeOpeningStream: ParsedStream? {
        AppleOpeningSourcePolicy.source(manual: manuallyOpenedStream, automatic: openingStream,
            preparingTitle: preparing?.title, candidates: streams, title: { $0.title })
    }
    private var owner: String { AppleViewModels.shared.nativeFeatures().owner() }
    private var audioScanningEnabled: Bool { preferences.sourceAudioScanningEnabled(owner: owner) }
    private var enriched: [ParsedStream] { streams.map { trackCache.applying(to: $0, owner: owner) } }
    private var candidates: [ParsedStream] {
        AppleViewModels.shared.nativeFeatures().sortedSources(sources: enriched, mode: sort, quality: quality, cachedOnly: cached)
            .filter { SourceFilters.shared.matches(stream: $0, filter: sourceFilter) }
    }
    private var inspectionID: String {
        owner + "\n\(audioScanningEnabled)\n\(openingSource || openingPlex || resolveError != nil)\n" + candidates.compactMap { AppleSourceTrackCache.key($0, owner: owner) }.joined(separator: "\n")
    }
    private var preferredLanguage: String {
        PlaybackLanguagePolicy.shared.preferredLanguage(preference: preferences.state.preferredAudioLanguage,
                                                       appLanguage: preferences.state.appLanguage.code)
    }
    private var effectiveLanguage: String { language == "PREFERRED" ? preferredLanguage : language }
    private var languageOptions: [SourceLanguageOption] { SourceLanguages.shared.allOptions() }
    private var providerTitle: String {
        if sourceFilter == "ALL" { return "Sources" }
        if sourceFilter == "USENET" { return "Usenet" }
        return SourceFilters.shared.options(streams: enriched).first { $0.key == sourceFilter }?.label ?? "Sources"
    }
    private var audioTitle: String {
        if language.isEmpty { return "Audio" }
        if language == "PREFERRED" { return "Preferred" }
        if language == "UNKNOWN" { return "Unknown" }
        return languageOptions.first { $0.code == language }?.label ?? language
    }
    private var filterBar: some View {
        HStack(spacing: 6) {
            Menu {
                Picker("Source type or provider", selection: $sourceFilter) {
                    ForEach(SourceFilters.shared.options(streams: enriched), id: \.key) { option in
                        if ["ALL", "TORRENT", "USENET", "PANDA"].contains(option.key) { AppleUIText(option.key == "PANDA" ? "Usenet service" : option.label).tag(option.key) }
                        else { Text(option.label).tag(option.key) }
                    }
                }
                if let onPlayPlex {
                    Divider()
                    Button("Plex", systemImage: "play.tv") { inspection.cancel(); onPlayPlex() }
                        .disabled(openingSource || openingPlex)
                        .accessibilityIdentifier("sources.playPlex")
                }
            } label: { SourceFilterControl(title: providerTitle, icon: "line.3.horizontal.decrease", active: sourceFilter != "ALL") }
                .accessibilityLabel("Source type or provider").accessibilityValue(providerTitle).accessibilityIdentifier("sources.provider")
            Button { showSortOptions = true } label: {
                SourceFilterControl(title: sort == "SIZE_DESC" ? "Largest" : sort == "SIZE_ASC" ? "Smallest" : "Best", icon: "arrow.up.arrow.down", active: sort != "DEFAULT")
            }
                .accessibilityLabel("Sort order").accessibilityValue(sort == "SIZE_DESC" ? "Largest first" : sort == "SIZE_ASC" ? "Smallest first" : "Recommended").accessibilityIdentifier("sources.sort")
                .popover(isPresented: $showSortOptions, arrowEdge: .top) {
                    SourceSortOptions(selection: $sort)
                        .dynamicTypeSize(dynamicTypeSize)
                        .presentationCompactAdaptation(.popover)
                }
            Menu {
                Picker("Quality", selection: $quality) {
                    Text("All qualities").tag("")
                    ForEach(Array(Set(streams.map(\.quality))).sorted(), id: \.self) { Text($0).tag($0) }
                }
            } label: { SourceFilterControl(title: quality.isEmpty ? "Quality" : quality, icon: "sparkles.tv", active: !quality.isEmpty) }
                .accessibilityLabel("Quality").accessibilityValue(quality.isEmpty ? "All qualities" : quality).accessibilityIdentifier("sources.quality")
            Menu {
                Picker("Audio language", selection: $language) {
                    AppleUIText(preferredLanguage.isEmpty ? "Playback setting · any language" : "Playback setting · \(preferredLanguage)").tag("PREFERRED")
                    Text("All languages").tag("")
                    ForEach(languageOptions, id: \.code) { AppleUIText($0.label).tag($0.code) }
                    if enriched.contains(where: { SourceLanguages.shared.codes(stream: $0).isEmpty }) { Text("Unknown / unspecified").tag("UNKNOWN") }
                }
                Divider()
                Button("About audio matching", systemImage: "info.circle") { showLanguageHelp = true }
            } label: { SourceFilterControl(title: audioTitle, icon: "waveform", active: !language.isEmpty) }
                .accessibilityLabel("Audio language").accessibilityValue(language.isEmpty ? "All languages" : audioTitle).accessibilityIdentifier("sources.language")
            Button { cached.toggle() } label: {
                SourceFilterControl(title: "Cached", icon: cached ? "checkmark.icloud.fill" : "icloud", active: cached)
            }.accessibilityLabel("Cached sources only").accessibilityValue(cached ? "On" : "Off").accessibilityIdentifier("sources.cached")
        }
        .buttonStyle(.plain).padding(.horizontal, 16).padding(.vertical, 10)
        .accessibilityIdentifier("sources.filters")
    }
    private var sorted: [ParsedStream] {
        candidates.filter { stream in
            // A readable file is checked before a strict language match. Failed and
            // pending checks stay available under All languages, never as a false match.
            if audioScanningEnabled, !effectiveLanguage.isEmpty && effectiveLanguage != "UNKNOWN",
               AppleSourceTrackInspection.readableURL(stream) != nil, !stream.trackLanguagesVerified { return false }
            return SourceLanguages.shared.matchesPreference(stream: stream, language: effectiveLanguage,
                allowSubtitles: preferences.state.allowSubtitleLanguageFallback)
        }
    }
    private var openingCard: some View {
        AppleSourceOpeningCard(releaseTitle: activeOpeningStream?.title ?? preparing?.title,
            context: AppleSourceProgressContext(activeOpeningStream), startedAt: preparing?.startedAt,
            onCancel: onCancelResolution)
            .padding(.horizontal, 16).padding(.vertical, 8)
    }
    private struct SourceRepair: Identifiable {
        let id: String
        var root: Route {
            switch id {
            case "extensions": return .addonManager
            case "indexers": return .usenetSettings
            case "playback": return .playbackSettings
            default: return .settingsGroup(.connections)
            }
        }
    }

    private func recover(_ notice: SourceLookupNotice) {
        switch notice.target {
        case "clear":
            language = ""; quality = ""; cached = false; sourceFilter = "ALL"
        case "retry": onRetry?()
        default:
            repairOwner = owner
            repairContext = playbackContext
            repair = SourceRepair(id: notice.target)
        }
    }

    private func recovery(_ notice: SourceLookupNotice) -> some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 14) {
                Image(systemName: notice.target == "clear" ? "line.3.horizontal.decrease.circle" :
                    notice.target == "retry" ? "magnifyingglass" : "link")
                    .font(.title2.bold()).foregroundStyle(AppleAccessTheme.action)
                    .frame(width: 50, height: 50).background(AppleAccessTheme.accent.opacity(0.13), in: Circle())
                    .accessibilityHidden(true)
                Text(LocalizedStringKey(notice.title)).font(.title2.bold())
                    .accessibilityAddTraits(.isHeader).accessibilityIdentifier("sources.empty")
                AppleUIText(notice.detail).font(.body).foregroundStyle(.secondary)
                    .fixedSize(horizontal: false, vertical: true)
                if notice.target != "retry" || onRetry != nil {
                    Button { recover(notice) } label: {
                        Text(LocalizedStringKey(notice.action)).font(.headline)
                            .multilineTextAlignment(.center).padding(10)
                            .frame(maxWidth: .infinity, minHeight: 50)
                            .foregroundStyle(.black).background(AppleAccessTheme.accent, in: Capsule())
                    }.buttonStyle(.plain).accessibilityIdentifier("sources.recover")
                }
                if let onPlayPlex, streams.isEmpty {
                    Button("Play with Plex", systemImage: "play.tv", action: onPlayPlex)
                        .frame(minHeight: 44).accessibilityIdentifier("sources.playPlex")
                }
                if !sourceStatistics.isEmpty { statisticsButton }
            }.frame(maxWidth: 540, alignment: .leading).padding(22)
                .frame(maxWidth: .infinity, alignment: .center)
        }.frame(maxHeight: .infinity, alignment: .top)
    }

    private var statisticsButton: some View {
        Button("Source statistics", systemImage: "chart.bar") { showStatistics = true }
            .font(.subheadline).foregroundStyle(.secondary).frame(minHeight: 44)
            .accessibilityIdentifier("sources.stats")
    }

    var body: some View {
        let results = sorted
        let busy = isLoading || openingSource || openingPlex || inspection.checking || resolveError != nil
        let notice = SourceLookupPresentation.shared.notice(returned: Int32(streams.count), visible: Int32(results.count),
            loading: busy, hidden: hiddenBySettings, error: searchError, rows: sourceStatistics,
            offline: offline ?? AppleNetworkMonitor.shared.wasOffline)
        NavigationStack {
            VStack(spacing: 0) {
                if openingPlex {
                    ProgressView("Opening Plex…").font(.caption).padding(8)
                } else if let plexError {
                    Text(LocalizedStringKey(plexError)).font(.callout).foregroundStyle(.secondary).padding(12)
                        .accessibilityIdentifier("sources.plexError")
                }
                if let notice {
                    recovery(notice)
                } else {
                if !streams.isEmpty && !openingSource && !openingPlex {
                    filterBar
                    HStack(spacing: 18) {
                        if let onPlayOnDevice {
                            Button("Play on device", systemImage: "tv", action: onPlayOnDevice)
                                .font(.subheadline).frame(minHeight: 44).accessibilityIdentifier("sources.playOnDevice")
                        }
                        if !sourceStatistics.isEmpty { statisticsButton }
                    }
                }
                if isLoading {
                    ProgressView("Searching your enabled source providers…")
                        .font(.caption).padding(8).accessibilityIdentifier("sources.searching")
                }
                if !streams.isEmpty && sourceStatistics.contains(where: { $0.failed }) {
                    Text("Some providers couldn’t finish. Available results are shown.")
                        .font(.caption).foregroundStyle(.secondary).padding(.horizontal)
                        .accessibilityIdentifier("sources.searchExplanation")
                } else if let searchError, !streams.isEmpty && !isLoading {
                    AppleUIText(searchError.hasPrefix("error_streams_") ? searchError : "Choose another source or quality.")
                        .font(.callout).foregroundStyle(.secondary)
                        .padding(12).accessibilityIdentifier("sources.searchExplanation")
                }
                if resolveError == nil && audioScanningEnabled && !openingSource && inspection.checking {
                    ProgressView("Checking source tracks… \(inspection.completed) checked")
                        .font(.caption).padding(8).accessibilityIdentifier("sources.checkingTracks")
                } else if resolveError == nil && audioScanningEnabled && !openingSource && inspection.rateLimited {
                    Text("Audio checking paused by your provider. Try again later.")
                        .font(.caption).foregroundStyle(.secondary).padding(8)
                } else if resolveError == nil && audioScanningEnabled && !openingSource && inspection.remaining > 0 {
                    Button("Check more sources (\(inspection.remaining) remaining)") { inspection.start(candidates, owner: owner) }
                        .font(.caption).padding(8)
                } else if resolveError == nil && audioScanningEnabled && !openingSource && effectiveLanguage.isEmpty && inspection.completed == 0 && candidates.contains(where: { !$0.trackLanguagesVerified && AppleSourceTrackInspection.readableURL($0) != nil }) {
                    Button("Check audio tracks") { inspection.start(candidates, owner: owner) }
                        .font(.caption).padding(8).disabled(isLoading)
                }
                if audioScanningEnabled && !openingSource && !inspection.checking && inspection.unavailable > 0 {
                    HStack {
                        AppleUIText("\(inspection.unavailable) sources could not be checked. Use All languages to see them.")
                        Button("Retry") { inspection.start(candidates, owner: owner, retry: true) }
                    }.font(.caption2).foregroundStyle(.secondary).padding(.horizontal, 16)
                }
                if openingSource {
                    if dynamicTypeSize.isAccessibilitySize {
                        ScrollView { openingCard }.frame(maxHeight: .infinity)
                    } else { openingCard }
                } else if let resolveError {
                    VStack(spacing: 8) {
                        Text(AppleSourceOpeningMessage.text(resolveError))
                            .font(.callout).accessibilityIdentifier("sources.playbackError")
                        HStack {
                            if let onRetryResolution { Button("Try source again", action: onRetryResolution) }
                            if let onRetry { Button("Refresh sources", action: onRetry) }
                        }.font(.callout)
                    }.padding(12)
                }
                    if !results.isEmpty && (!openingSource || !dynamicTypeSize.isAccessibilitySize) { List {
                        ForEach(Array(results.enumerated()), id: \.offset) { index, stream in
                            HStack(spacing: 8) {
                                StreamRow(stream: stream, recommended: index == 0 && sort == "DEFAULT" && resolveError == nil && !isLoading) { inspection.cancel(); manuallyOpenedStream = stream; onStreamSelected(stream) }
                                if onPlaySourceOnDevice != nil || onDownload != nil {
                                    Menu {
                                        if let onPlaySourceOnDevice {
                                            Button("Play this source on device", systemImage: "tv") { onPlaySourceOnDevice(stream) }
                                                .accessibilityIdentifier("sources.playSourceOnDevice")
                                        }
                                        if let onDownload { Button("Download for offline playback", systemImage: "arrow.down.circle") { onDownload(stream) } }
                                    } label: {
                                        Image(systemName: "ellipsis").frame(width: 44, height: 44)
                                    }
                                    .accessibilityLabel("Source actions")
                                }
                            }
                            .listRowSeparator(.hidden).listRowBackground(Color.clear).listRowInsets(EdgeInsets(top: 5, leading: 16, bottom: 5, trailing: 16))
                        }
                    }.listStyle(.plain).disabled(openingSource || openingPlex) }
                    else { Spacer(minLength: 0) }
                }
            }.localizedNavigationTitle("Select source").navigationBarTitleDisplayMode(.inline)
            .tint(AppleAccessTheme.action)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("Close") { onDismiss() } }
                if !results.isEmpty {
                    ToolbarItem(placement: .primaryAction) {
                        Text("\(results.count) of \(streams.count)").font(.caption)
                            .foregroundStyle(.secondary).accessibilityIdentifier("sources.count")
                    }
                }
            }
        }
        .sheet(item: $repair, onDismiss: {
            guard owner == repairOwner, playbackContext == repairContext else { return }
            onRetry?()
        }) { destination in
            ContentView(initialTab: .settings, settingsRoot: destination.root)
                .safeAreaInset(edge: .bottom) {
                    Button("Back to sources") { repair = nil }.font(.headline)
                        .frame(maxWidth: .infinity, minHeight: 50).background(.regularMaterial)
                }
        }
        .sheet(isPresented: $showStatistics) {
            NavigationStack { SourceStatisticsView(rows: sourceStatistics).toolbar { ToolbarItem(placement: .confirmationAction) { Button("Done") { showStatistics = false } } } }
        }
        .task(id: inspectionID) {
            if audioScanningEnabled && !openingSource && !openingPlex && resolveError == nil { inspection.start(candidates, owner: owner, automatic: true) }
            else { inspection.cancel() }
        }
        .onDisappear { inspection.cancel() }
        #if DEBUG
        .task {
            if ProcessInfo.processInfo.arguments.contains("--torve-functional-review") &&
                ProcessInfo.processInfo.arguments.contains("--torve-source-sort-review") {
                try? await Task.sleep(for: .milliseconds(600))
                if !Task.isCancelled { showSortOptions = true }
            }
        }
        #endif
        .onChange(of: isLoading) { _, loading in if loading { manuallyOpenedStream = nil } }
        .onChange(of: owner) { _, _ in manuallyOpenedStream = nil }
        .alert("Audio matching", isPresented: $showLanguageHelp) {
            Button("OK", role: .cancel) { }
        } message: {
            Text("Cached and ready sources are checked in small batches. Uncached videos are checked when ready to play. Turn Scan source audio off in Settings → Playback to use provider hints without background checks. Your playback language setting still applies.")
        }
    }


}

/// A bounded choice list avoids the system Menu's press-and-drag presentation.
private struct SourceSortOptions: View {
    @Binding var selection: String
    @Environment(\.dismiss) private var dismiss
    private let options = [("DEFAULT", "Recommended"), ("SIZE_DESC", "Largest first"), ("SIZE_ASC", "Smallest first")]

    var body: some View {
        VStack(alignment: .leading, spacing: 4) {
            Text("Sort order").font(.subheadline.weight(.semibold)).foregroundStyle(.secondary)
                .padding(.horizontal, 12).padding(.vertical, 8).accessibilityAddTraits(.isHeader)
            ForEach(options, id: \.0) { option in
                Button {
                    selection = option.0
                    dismiss()
                } label: {
                    HStack(spacing: 12) {
                        Text(option.1).font(.body).fixedSize(horizontal: false, vertical: true)
                        Spacer(minLength: 0)
                        Image(systemName: "checkmark").font(.body.weight(.semibold))
                            .foregroundStyle(AppleAccessTheme.action).opacity(selection == option.0 ? 1 : 0)
                            .accessibilityHidden(true)
                    }
                    .foregroundStyle(Color.primary).frame(maxWidth: .infinity, alignment: .leading)
                    .padding(.horizontal, 12).padding(.vertical, 12)
                    .background(selection == option.0 ? AppleAccessTheme.action.opacity(0.12) : .clear,
                                in: RoundedRectangle(cornerRadius: 10))
                    .contentShape(RoundedRectangle(cornerRadius: 10))
                }
                .buttonStyle(.plain)
                .accessibilityAddTraits(selection == option.0 ? .isSelected : [])
                .accessibilityIdentifier("sources.sort.option.\(option.0)")
            }
        }
        .padding(8).frame(width: 280)
        .accessibilityIdentifier("sources.sort.options")
    }
}

private struct SourceFilterControl: View {
    let title: String
    let icon: String
    let active: Bool
    private let accent = AppleAccessTheme.action
    @Environment(\.dynamicTypeSize) private var dynamicTypeSize
    var body: some View {
        VStack(spacing: 5) {
            Image(systemName: icon).font(.system(size: 16, weight: .medium))
            if !dynamicTypeSize.isAccessibilitySize {
                AppleUIText(title).font(.caption.weight(.medium)).lineLimit(1).minimumScaleFactor(0.8)
            }
        }
        .frame(maxWidth: .infinity, minHeight: 52)
        .foregroundStyle(active ? accent : Color.primary)
        .background(active ? accent.opacity(0.12) : Color.secondary.opacity(0.09), in: RoundedRectangle(cornerRadius: 12))
        .overlay { RoundedRectangle(cornerRadius: 12).strokeBorder(active ? accent.opacity(0.3) : Color.secondary.opacity(0.12), lineWidth: 0.5) }
        .contentShape(RoundedRectangle(cornerRadius: 12))
    }
}

/// Observe shared resolution state inside the sheet so loading, preparation and
/// errors update while it is presented. Movies and episodes use the same sheet.
struct DetailStreamPickerView: View {
    @ObservedObject var wrapper: DetailViewModelWrapper
    let onDismiss: () -> Void
    var onDownload: ((ParsedStream) -> Void)? = nil
    var onSelectPlayback: () -> Void = {}
    var onCancelOpening: () -> Void = {}
    var devicePlayback: PairedDevicePlayback? = nil
    var playbackSeason: Int32? = nil
    var playbackEpisode: Int32? = nil
    var onPlayPlex: (() -> Void)? = nil
    var openingPlex = false
    var plexError: String? = nil
    @State private var pendingDevicePlayback: PairedDevicePlayback?

    var body: some View {
        StreamPickerView(
            streams: wrapper.state.streams as? [ParsedStream] ?? [],
            isResolving: wrapper.state.isResolving || wrapper.waitingForProviderRecovery,
            onStreamSelected: { stream in
                onSelectPlayback()
                if stream.accelerationProvenanceKind == .usenetNzbdav { wrapper.selectUsenetSource(stream) }
                else { wrapper.resolveStream(stream) }
            },
            onDismiss: onDismiss,
            onDownload: onDownload,
            onPlayOnDevice: devicePlayback.map { playback in { pendingDevicePlayback = playback } },
            onPlaySourceOnDevice: canSendEpisode ? { stream in
                pendingDevicePlayback = devicePlayback?.selecting(stream, season: playbackSeason, episode: playbackEpisode)
            } : nil,
            isLoading: wrapper.state.isLoadingStreams || wrapper.state.isLoadingMoreSources,
            searchError: wrapper.state.streamsError,
            onRetry: {
                onCancelOpening()
                wrapper.retrySources()
            },
            preparing: wrapper.state.preparing,
            openingStream: wrapper.selectedSource ?? wrapper.state.autoPlayStream,
            resolveError: wrapper.waitingForProviderRecovery ? nil : wrapper.sourceOpeningError,
            onCancelResolution: {
                onCancelOpening()
                wrapper.cancelSourceLookup()
            },
            onRetryResolution: { wrapper.retrySelectedSource() },
            sourceStatistics: wrapper.state.sourceStatistics,
            onPlayPlex: onPlayPlex,
            openingPlex: openingPlex,
            plexError: plexError,
            hiddenBySettings: wrapper.state.streamFilterHiddenCount,
            playbackContext: "\(wrapper.state.mediaItem?.id ?? "")|\(playbackSeason ?? -1)|\(playbackEpisode ?? -1)"
        ).sheet(item: $pendingDevicePlayback) { playback in SyncDevicePickerSheet(playback: playback) }
    }

    private var canSendEpisode: Bool {
        guard let devicePlayback else { return false }
        return devicePlayback.mediaType == "movie" || (playbackSeason != nil && playbackEpisode != nil)
    }
}
private struct StreamRow: View {
    let stream: ParsedStream
    let recommended: Bool
    let onTap: () -> Void
    var body: some View {
        Button(action: onTap) {
            VStack(alignment: .leading, spacing: 10) {
                HStack(spacing: 8) {
                    if recommended {
                        Text("Top match").font(.caption.bold()).foregroundStyle(AppleAccessTheme.action)
                    }
                    Text(SourceFilters.shared.providerLabel(stream: stream))
                        .font(.caption.weight(.semibold)).foregroundStyle(.secondary).lineLimit(1)
                    Spacer(minLength: 4)
                    if let size = stream.size { Text(size).font(.caption).monospacedDigit().foregroundStyle(.secondary).fixedSize() }
                    if stream.isCached { Image(systemName: "checkmark.icloud.fill").foregroundStyle(SVColor.emerald).accessibilityLabel("Cached") }
                }
                Text(stream.title.split(separator: "\n").first.map(String.init) ?? stream.title)
                    .font(.subheadline.weight(.medium)).foregroundStyle(.primary).lineLimit(2)
                HStack(alignment: .firstTextBaseline, spacing: 6) {
                    Image(systemName: "waveform").accessibilityHidden(true)
                    AppleAudioLanguageText(SourceLanguages.shared.label(stream: stream)).lineLimit(2).accessibilityIdentifier("source.languages")
                    Spacer(minLength: 0)
                    if stream.trackLanguagesVerified { Image(systemName: "checkmark.seal").accessibilityLabel("Audio tracks checked") }
                }.font(.caption).foregroundStyle(AppleAccessTheme.action)
                AppleSourceFormatBadges(stream: stream)
                if !stream.trackLanguagesVerified {
                    Text("Audio reported by provider").font(.caption2).foregroundStyle(.secondary)
                }
            }.padding(14).frame(maxWidth: .infinity, alignment: .leading)
                .background(recommended ? AppleAccessTheme.accent.opacity(0.09) : Color.primary.opacity(0.045),
                            in: RoundedRectangle(cornerRadius: 16))
                .contentShape(RoundedRectangle(cornerRadius: 16))
        }.buttonStyle(.plain)
    }

}

private struct MetaChipView: View {
    let text: String

    var body: some View {
        Text(text)
            .font(.system(size: 10))
            .foregroundColor(.secondary)
    }
}
