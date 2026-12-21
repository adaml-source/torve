import Combine
import Foundation
import SwiftUI
import shared

extension Notification.Name {
    static let torveDownloadsChanged = Notification.Name("TorveDownloadsChanged")
}

@MainActor final class AppleOfflineDownloads: ObservableObject {
    static let shared = AppleOfflineDownloads()
    @Published private var byMediaID: [String: [Download]] = [:]
    private(set) var titleSearchRevision = 0
    private var scope: String?
    private var observer: AnyCancellable?
    private var profileObserver: AnyCancellable?
    private var policyObserver: AnyCancellable?
    private var refreshTask: Task<Void, Never>?

    private var currentScope: String {
        AppleViewModels.shared.familyControls().sessionKey()
    }

    private init() {
        observer = NotificationCenter.default.publisher(for: .torveDownloadsChanged).sink { [weak self] _ in
            Task { @MainActor in self?.refresh() }
        }
        profileObserver = ApplePreferencesStore.shared.$state.map(\.personalDataUserId).removeDuplicates().sink { [weak self] _ in
            Task { @MainActor in self?.refresh() }
        }
        policyObserver = AppleFamilyStore.shared.$state.map(\.access).removeDuplicates().sink { [weak self] _ in
            Task { @MainActor in self?.refresh() }
        }
    }

    func refresh() {
        let expectedScope = currentScope
        if scope != expectedScope {
            scope = expectedScope
            titleSearchRevision += 1
            byMediaID = [:]
        }
        refreshTask?.cancel()
        refreshTask = Task {
            let rows = (try? await AppleViewModels.shared.completedOfflineDownloads()) ?? []
            guard !Task.isCancelled, currentScope == expectedScope else { return }
            let local = rows.filter { $0.offlineFile != nil }
            let next = Dictionary(grouping: local, by: \.mediaId)
            if next != byMediaID {
                titleSearchRevision += 1
                byMediaID = next
            }
        }
    }

    var titleSearchDownloads: [Download] {
        guard scope == currentScope else { return [] }
        return byMediaID.values.compactMap { $0.first }
    }

    func record(mediaID: String?, type: MediaType, season: Int32? = nil, episode: Int32? = nil) -> Download? {
        guard scope == currentScope, let mediaID else { return nil }
        return byMediaID[mediaID]?.first {
            $0.mediaType == type && (season == nil || $0.seasonNumber?.int32Value == season) &&
                (episode == nil || $0.episodeNumber?.int32Value == episode)
        }
    }

    func record(entry: ServerLibraryEntry, provider: String, server: String) -> Download? {
        guard ["movie", "show", "season", "episode"].contains(entry.type) else { return nil }
        let season = entry.type == "season" ? entry.index?.int32Value : entry.seasonNumber?.int32Value
        let episode = entry.type == "episode" ? entry.index?.int32Value : nil
        guard entry.type != "episode" || (season != nil && episode != nil) else { return nil }
        guard entry.type != "season" || season != nil else { return nil }
        return record(mediaID: ServerDownloads.shared.mediaId(provider: provider, server: server, entry: entry),
            type: entry.type == "movie" ? .movie : .series, season: season, episode: episode)
    }

}

struct AppleOfflineMark: View {
    var containsEpisodes = false
    var compact = false

    var body: some View {
        if compact {
            Image(systemName: "arrow.down.circle.fill").font(.subheadline.weight(.semibold))
                .foregroundStyle(.white).padding(5).background(.black.opacity(0.8), in: Circle())
                .accessibilityLabel(containsEpisodes ? Text("Downloaded episodes") : Text("Downloaded"))
        } else {
            Label(LocalizedStringKey(containsEpisodes ? "Downloaded episodes" : "Downloaded · Available offline"),
                systemImage: "arrow.down.circle.fill")
                .font(.subheadline.weight(.semibold)).foregroundStyle(SVColor.emerald)
        }
    }
}

struct AppleOfflinePosterBadge: View {
    let mediaID: String?
    let type: MediaType
    @ObservedObject private var offline = AppleOfflineDownloads.shared

    var body: some View {
        if offline.record(mediaID: mediaID, type: type) != nil {
            AppleOfflineMark(containsEpisodes: type == .series, compact: true).padding(6)
        }
    }
}

final class DownloadViewModelWrapper: ObservableObject {
    let viewModel: DownloadViewModel
    @Published var state: DownloadUiState

    private var collector: Closeable?

    init() {
        self.viewModel = KoinViewModelFactory.downloadViewModel()
        self.state = viewModel.state.value as! DownloadUiState
        self.collector = nil

        // Wire platform callbacks for iOS background downloads
        Task { @MainActor in AppleDownloadController.shared.attach(viewModel) }
        viewModel.onFileDelete = { filePath in
            IOSDownloadService.shared.removeFile(filePath)
        }

        collector = FlowCollectorHelper.shared.collect(flow: viewModel.state) { [weak self] newState in
            DispatchQueue.main.async {
                if let s = newState as? DownloadUiState {
                    self?.state = s
                }
            }
        }
    }

    deinit { collector?.close() }

    // MARK: - Actions

    func loadDownloads() { viewModel.loadDownloads() }

    func pauseDownload(_ id: String) { viewModel.pauseDownload(id: id) }

    func resumeDownload(_ id: String) { viewModel.resumeDownload(id: id) }

    func deleteDownload(_ id: String) { viewModel.deleteDownload(id: id) }

    func selectTab(_ tab: DownloadTab) { viewModel.selectTab(tab: tab) }

    func getDisplayDownloads() -> [Download] {
        return viewModel.getDisplayDownloads()
    }
}

final class DownloadCatalogueViewModelWrapper: ObservableObject {
    let viewModel: DownloadCatalogueViewModel
    @Published var state: DownloadCatalogueUiState

    private var collector: Closeable?

    init() {
        self.viewModel = KoinViewModelFactory.downloadCatalogueViewModel()
        self.state = viewModel.state.value as! DownloadCatalogueUiState
        self.collector = nil

        // Wire platform callbacks
        viewModel.onFileDelete = { filePath in
            IOSDownloadService.shared.removeFile(filePath)
        }
        viewModel.onDownloadCancelled = { IOSDownloadService.shared.cancelDownload(downloadId: $0) }

        collector = FlowCollectorHelper.shared.collect(flow: viewModel.state) { [weak self] newState in
            DispatchQueue.main.async {
                if let s = newState as? DownloadCatalogueUiState {
                    self?.state = s
                }
            }
        }
    }

    deinit { collector?.close(); viewModel.clear() }

    // MARK: - Actions

    func loadCatalogue() { viewModel.loadCatalogue() }

    func deleteGroup(_ group: DownloadGroup) { viewModel.deleteGroup(group: group) }

    func deleteSeason(_ mediaId: String, seasonNumber: Int) {
        viewModel.deleteSeason(mediaId: mediaId, seasonNumber: Int32(seasonNumber))
    }

    func deleteEpisode(_ downloadId: String) { viewModel.deleteEpisode(downloadId: downloadId) }

    func deleteWatched() { viewModel.deleteWatched() }
}


extension DownloadCatalogueViewModelWrapper {
    struct OfflinePlayback {
        let file: OfflineFile
        let title: String
        let token: String
    }
    enum OfflinePlaybackError: LocalizedError {
        case missingFile, unavailable
        var errorDescription: String? {
            switch self {
            case .missingFile: return "Torve can’t read this file. Check the download folder or reconnect the drive. If the file was removed, download it again."
            case .unavailable: return "Could not open this download. It may have been removed or be unavailable in this profile."
            }
        }
    }
    @MainActor func playback(downloadID: String) async throws -> OfflinePlayback {
        let owner = AppleViewModels.shared.nativeFeatures().owner()
        let download: Download
        do { download = try await viewModel.downloadForPlayback(id: downloadID) }
        catch { throw OfflinePlaybackError.unavailable }
        guard owner == AppleViewModels.shared.nativeFeatures().owner() else { throw OfflinePlaybackError.unavailable }
        guard let file = download.offlineFile else { throw OfflinePlaybackError.missingFile }
        guard let token = try await AppleViewModels.shared.playback().beginOffline(download: download),
              owner == AppleViewModels.shared.nativeFeatures().owner() else { throw OfflinePlaybackError.unavailable }
        return OfflinePlayback(file: file, title: download.title, token: token)
    }
}
