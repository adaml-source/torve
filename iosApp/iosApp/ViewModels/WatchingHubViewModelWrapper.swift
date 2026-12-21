import Foundation
import shared

final class WatchingHubViewModelWrapper: ObservableObject {
    let viewModel = AppleViewModels.shared.resolve(name: "WatchingHubViewModel") as! WatchingHubViewModel
    @Published var state: WatchingHubState
    private var collector: Closeable?
    private var publicationTask: Task<Void, Never>?
    private var firstRowsPublished = false
    init() {
        state = viewModel.state.value as! WatchingHubState
        collector = FlowCollectorHelper.shared.collect(flow: viewModel.state) { [weak self] value in
            DispatchQueue.main.async { if let value = value as? WatchingHubState { self?.publish(value) } }
        }
    }
    // Koin owns this shared model. Closing Library must not stop Home's Up Next.
    deinit { publicationTask?.cancel(); collector?.close() }
    @MainActor private func publish(_ value: WatchingHubState) {
        if state.personalDataUserId != value.personalDataUserId { firstRowsPublished = false }
        publicationTask?.cancel()
        publicationTask = Task { [weak self] in
            guard let self else { return }
            if !self.firstRowsPublished {
                let requests = value.upNext.prefix(2).flatMap { row -> [AppleArtworkRequest] in
                    var requests = [value.hideSpoilers ? nil : row.episode.stillUrl, row.show.backdropUrl]
                        .compactMap { $0 }.compactMap(URL.init(string:)).map { AppleArtworkRequest(url: $0) }
                    if let address = row.show.posterUrl, let url = URL(string: address) {
                        requests.append(AppleArtworkRequest(url: url, maxPixelSize: AppleArtworkRequest.posterPixels))
                    }
                    return requests
                }
                await AppleArtworkCache.shared.prefetchCached(requests)
            }
            guard !Task.isCancelled else { return }
            self.state = value
            if !value.upNext.isEmpty { self.firstRowsPublished = true }
        }
    }
}
