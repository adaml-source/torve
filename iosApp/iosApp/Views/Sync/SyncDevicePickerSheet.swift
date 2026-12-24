import SwiftUI
import shared

@MainActor struct PairedDevicePlayback: Identifiable {
    let id = UUID()
    let contentID: String
    let mediaType: String
    let owner: String
    private(set) var source: String?

    init?(item: MediaItem?) {
        guard let item, !item.isContentPlaceholder else { return nil }
        let canonical = (item.tmdbId ?? AppleDetailNavigation.shared.catalogId(mediaId: item.id))?.stringValue
        let identifier = canonical ?? item.imdbId ?? item.id
        guard PairedPlaybackSource.shared.acceptsContentId(value: identifier) else { return nil }
        contentID = identifier
        mediaType = item.type == .series ? "tv" : "movie"
        owner = AppleViewModels.shared.nativeFeatures().owner()
    }

    func selecting(_ stream: ParsedStream, season: Int32?, episode: Int32?) -> Self? {
        guard let source = PairedPlaybackSource.shared.encode(stream: stream, mediaType: mediaType,
            season: season.map { KotlinInt(value: $0) }, episode: episode.map { KotlinInt(value: $0) }) else { return nil }
        var copy = self
        copy.source = source
        return copy
    }
}

struct SyncDevicePickerSheet: View {
    let playback: PairedDevicePlayback
    @ObservedObject private var sync = iOSSyncCoordinator.shared
    @Environment(\.dismiss) private var dismiss
    @State private var sending = false
    @State private var error: String?
    @State private var sent = false

    private var devices: [SyncDeviceDto] {
        sync.targetDevices().filter { device in
            let platform = device.platform.lowercased()
            return device.deviceType.localizedCaseInsensitiveContains("tv") && !platform.contains("tvos")
        }
    }

    var body: some View {
        NavigationStack {
            List {
                if sent {
                    Label("Playback request sent", systemImage: "checkmark.circle")
                } else if sync.state.isLoading && devices.isEmpty {
                    ProgressView("Looking for paired TVs…")
                } else if devices.isEmpty {
                    Text("No paired TVs found. Open Torve on your TV and pair it using the code shown there.")
                } else {
                    Section {
                        ForEach(devices) { device in
                            Button { Task { await send(to: device) } } label: {
                                Label(device.deviceName, systemImage: "tv")
                            }.disabled(sending).accessibilityIdentifier("playOnDevice.target.\(device.id)")
                        }
                    } footer: {
                        Text(playback.source == nil ? "Your TV will choose a source from its enabled providers." :
                            "The TV needs access to this source through its own providers.")
                    }
                }
                if sending { ProgressView("Sending playback request…") }
                if let message = error ?? sync.state.error { AppleUIText(message).foregroundStyle(.red) }
                if !sent {
                    NavigationLink { AppleCompanionScreen(initialAction: .pair) } label: { Label("Pair a TV", systemImage: "qrcode") }
                }
            }
            .localizedNavigationTitle("Play on device")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar { ToolbarItem(placement: .cancellationAction) { Button(sent ? "Done" : "Cancel") { dismiss() } } }
            .task { await sync.loadDevices() }
        }
    }

    @MainActor private func send(to device: SyncDeviceDto) async {
        guard !sending, !sent, playback.owner == AppleViewModels.shared.nativeFeatures().owner() else { return }
        sending = true; error = nil
        defer { sending = false }
        let result = await sync.sendPlaybackIntent(targetDeviceId: device.id, contentId: playback.contentID,
            providerTarget: playback.source ?? "torve", positionMs: 0, mediaType: playback.mediaType,
            extendedRequest: playback.source != nil || playback.contentID.hasPrefix("tt"))
        guard playback.owner == AppleViewModels.shared.nativeFeatures().owner() else { return }
        switch result {
        case .success: sent = true
        case .failure(let failure): error = failure.localizedDescription
        }
    }
}
