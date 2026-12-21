import SwiftUI
import shared

/// The live player reads the same selected group, favorites and playlist-scoped EPG as Channels.
struct ApplePlayerLivePanel: View {
    @ObservedObject var engine: ApplePlaybackEngine
    var close: () -> Void
    @StateObject private var wrapper = ChannelsViewModelWrapper()
    @State private var tab = 0
    @State private var query = ""
    private var channel: Channel? { wrapper.state.selectedChannel ?? engine.liveChannel }
    private var programmes: [EpgProgramme] {
        guard let channel else { return [] }
        let cached = wrapper.viewModel.guideProgrammesForChannel(channel: channel)
        return (cached.isEmpty ? wrapper.state.programmes : cached).sorted { $0.startTime < $1.startTime }
    }
    private var channels: [EnrichedChannel] {
        wrapper.viewModel.getDisplayChannels().filter {
            AppleChannelBrowsePolicy.shared.isDisplayable(channel: $0.channel) &&
                (query.isEmpty || $0.channel.name.localizedCaseInsensitiveContains(query))
        }
    }
    var body: some View {
        VStack(alignment: .leading, spacing: 20) {
            if let channel {
                HStack {
                    Text(channel.name).font(.headline).lineLimit(2)
                    Spacer()
                    Button { wrapper.toggleFavorite(channel) } label: {
                        Image(systemName: channel.isFavorite ? "star.fill" : "star").frame(minWidth: 44, minHeight: 44)
                    }.accessibilityLabel(channel.isFavorite ? "Remove favorite" : "Favorite channel")
                        .accessibilityIdentifier("player.live.favorite")
                }
                HStack {
                    Button("Previous", systemImage: "backward.end") { iOSPlaybackSession.shared.changeChannel(direction: -1) }
                    Spacer()
                    Button("Next", systemImage: "forward.end") { iOSPlaybackSession.shared.changeChannel(direction: 1) }
                }.frame(minHeight: 44).font(.callout.weight(.semibold))
                if let request = iOSPlaybackSession.shared.request,
                   request.url != URL(string: channel.url)?.absoluteString {
                    Button("Return to live", systemImage: "dot.radiowaves.left.and.right") {
                        iOSPlaybackSession.shared.playChannel(channel); close()
                    }.frame(minHeight: 44).accessibilityIdentifier("player.live.return")
                }
            }
            Picker("Live TV", selection: $tab) { Text("Guide").tag(0); Text("Channels").tag(1) }
                .pickerStyle(.segmented).accessibilityIdentifier("player.live.tabs")
            if tab == 0 {
                let programmes = self.programmes
                if programmes.isEmpty {
                    AppleUIText(wrapper.state.guideError ?? "Programme information is unavailable for this channel.")
                        .font(.callout).foregroundStyle(.secondary)
                    Button("Refresh guide") { wrapper.retryGuideLoad() }.frame(minHeight: 44)
                } else {
                    ForEach(programmes, id: \.startTime) { programme in
                        programmeRow(programme)
                    }
                }
            } else {
                TextField("Search this group", text: $query).textInputAutocapitalization(.never).autocorrectionDisabled()
                    .padding(12).background(.white.opacity(0.06), in: RoundedRectangle(cornerRadius: 14))
                let channels = self.channels
                if channels.isEmpty { Text("No visible channels in this group.").font(.callout).foregroundStyle(.secondary) }
                LazyVStack(alignment: .leading, spacing: 20) {
                    ForEach(channels, id: \.appleBrowseID) { value in
                        Button {
                            iOSPlaybackSession.shared.playChannel(value.channel); close()
                        } label: {
                            HStack {
                                VStack(alignment: .leading, spacing: 4) {
                                    Text(value.channel.name).font(.callout.weight(.medium))
                                    if let title = value.currentProgramme?.title { Text(title).font(.caption).foregroundStyle(.secondary) }
                                }
                                Spacer()
                                if value.channel.url == channel?.url { Image(systemName: "speaker.wave.2.fill") }
                                if value.channel.isFavorite { Image(systemName: "star.fill") }
                            }.frame(minHeight: 44).contentShape(Rectangle())
                        }.buttonStyle(.plain)
                    }
                }
            }
            Divider()
            Picker("Audio output", selection: Binding(get: { wrapper.state.liveAudioOutputMode }, set: { mode in
                wrapper.viewModel.setLiveAudioOutputMode(mode: mode); engine.refreshLiveAudio()
            })) {
                Text("Automatic").tag(LiveAudioOutputMode.auto_)
                Text("Compatible").tag(LiveAudioOutputMode.preferCompatible)
                Text("Stereo").tag(LiveAudioOutputMode.forceStereoPcm)
            }.accessibilityIdentifier("player.live.audio")
        }.tint(AppleAccessTheme.accent)
    }
    @ViewBuilder private func programmeRow(_ programme: EpgProgramme) -> some View {
        let now = Int64(Date().timeIntervalSince1970 * 1000)
        let current = programme.startTime <= now && programme.endTime > now
        VStack(alignment: .leading, spacing: 8) {
            HStack {
                Text(Date(timeIntervalSince1970: Double(programme.startTime) / 1000), format: .dateTime.hour().minute())
                    .font(.caption.monospacedDigit()).foregroundStyle(.secondary)
                if current { Text("Now").font(.caption.weight(.semibold)).foregroundStyle(AppleAccessTheme.accent) }
            }
            Text(programme.title).font(.callout.weight(.semibold))
            if let description = programme.description_, !description.isEmpty { Text(description).font(.caption).foregroundStyle(.secondary) }
            if let channel, programme.endTime <= now, wrapper.viewModel.canCatchup(channel: channel),
               let replay = wrapper.viewModel.resolveCatchupUrl(channel: channel, programme: programme) {
                Button("Replay", systemImage: "arrow.counterclockwise") {
                    iOSPlaybackSession.shared.playChannel(channel, replayURL: replay, programmeTitle: programme.title); close()
                }.frame(minHeight: 44).accessibilityIdentifier("player.live.replay.\(programme.startTime)")
            }
        }.frame(maxWidth: .infinity, alignment: .leading).padding(14)
            .background(current ? AppleAccessTheme.accent.opacity(0.1) : .white.opacity(0.04), in: RoundedRectangle(cornerRadius: 16))
    }
}
