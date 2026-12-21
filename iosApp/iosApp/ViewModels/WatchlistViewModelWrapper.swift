import Foundation
import shared

final class WatchlistViewModelWrapper: ObservableObject {
    let viewModel: WatchlistViewModel
    @Published var state: WatchlistUiState
    @Published var selectedSegment = 0
    @Published var query = ""
    @Published var mediaFilter = "all"
    @Published var minimumImdb = 0.0
    @Published var order = "DEFAULT"
    @Published private(set) var ratingCards: [String: MediaItem] = [:]
    private var pendingRatings: [String: MediaItem] = [:]
    private var completedRatingsKey: String?
    private(set) var ratingEnrichmentCompletions = 0

    @Published var inProgressItems: [WatchProgress] = []
    @Published var historyItems: [WatchHistoryEntry] = []
    @Published var isLoadingProgress: Bool = false
    @Published var isLoadingHistory: Bool = false

    private var collector: Closeable?
    private var progressCollector: Closeable?
    private var progressBoundaryCollector: Closeable?
    private var historyGeneration = UUID()
    private var progressGeneration = UUID()
    private var loadedOwner = AppleViewModels.shared.nativeFeatures().owner()
    var progressOwner: String { loadedOwner }

    func refreshOwner() {
        let owner = AppleViewModels.shared.nativeFeatures().owner()
        guard owner != loadedOwner else { return }
        loadedOwner = owner
        historyGeneration = UUID(); progressGeneration = UUID()
        inProgressItems = []; historyItems = []
        isLoadingProgress = false; isLoadingHistory = false
        ratingCards = [:]; pendingRatings = [:]; completedRatingsKey = nil
        query = ""; mediaFilter = "all"; minimumImdb = 0; order = "DEFAULT"; selectedSegment = 0
    }

    private lazy var progressRepo: WatchProgressRepository = {
        KoinViewModelFactory.resolve(WatchProgressRepository.self, name: "WatchProgressRepository")
    }()

    private lazy var historyRepo: WatchHistoryRepository = {
        KoinViewModelFactory.resolve(WatchHistoryRepository.self, name: "WatchHistoryRepository")
    }()

    init() {
        self.viewModel = KoinViewModelFactory.watchlistViewModel()
        self.state = viewModel.state.value as! WatchlistUiState
        self.collector = nil

        collector = FlowCollectorHelper.shared.collect(flow: viewModel.state) { [weak self] _ in
            DispatchQueue.main.async {
                guard let self, let current = self.viewModel.state.value as? WatchlistUiState,
                      self.state !== current else { return }
                self.state = current
            }
        }
        progressCollector = FlowCollectorHelper.shared.collectEvents(flow: progressRepo.progressChanges) { [weak self] _ in
            DispatchQueue.main.async { self?.loadInProgress() }
        }
        progressBoundaryCollector = FlowCollectorHelper.shared.collectEvents(flow: AppleViewModels.shared.nativeFeatures().continueWatchingBoundaries()) { [weak self] _ in
            DispatchQueue.main.async { self?.inProgressItems = []; self?.loadInProgress() }
        }
    }

    deinit { collector?.close(); progressCollector?.close(); progressBoundaryCollector?.close() }

    @MainActor func enrichRatings() async {
        refreshOwner()
        let owner = AppleViewModels.shared.nativeFeatures().owner()
        let items = state.items
        let key = owner + "|" + items.map { "\($0.mediaType.name):\($0.mediaId)" }.sorted().joined(separator: "|")
        guard completedRatingsKey != key else { return }
        let missing = items.filter { pendingRatings["\($0.mediaType.name):\($0.mediaId)"] == nil }
        for start in stride(from: 0, to: missing.count, by: 12) {
            let batch = Array(missing[start..<min(start + 12, missing.count)])
            guard let enriched = try? await AppleViewModels.shared.nativeFeatures().watchlistRatings(items: batch),
                  !Task.isCancelled, owner == AppleViewModels.shared.nativeFeatures().owner() else { return }
            for item in enriched { pendingRatings["\(item.type.name):\(item.id)"] = item }
        }
        guard !Task.isCancelled, owner == AppleViewModels.shared.nativeFeatures().owner() else { return }
        let identities = Set(items.map { "\($0.mediaType.name):\($0.mediaId)" })
        // Publish one coherent rating snapshot. Incremental batches must not reshuffle the grid.
        ratingCards = pendingRatings.filter { identities.contains($0.key) }
        completedRatingsKey = key
        ratingEnrichmentCompletions += 1
    }

    func orderedItems(_ items: [WatchlistItem]) -> [WatchlistItem] {
        let filtered = items.filter { minimumImdb == 0 || Double(ratingCards["\($0.mediaType.name):\($0.mediaId)"]?.ratings?.imdbScore?.floatValue ?? -1) >= minimumImdb }
        let sort: AppleLibrarySort = order == "NAME" ? .title : order == "IMDB" ? .imdb : .automatic
        return AppleLibraryPresentation.select(filtered, sort: sort) {
            AppleLibraryItemFacts(title: $0.title, imdb: ratingCards["\($0.mediaType.name):\($0.mediaId)"]?.ratings?.imdbScore.map { Double($0.floatValue) })
        }
    }

    // MARK: - Actions

    func loadWatchlist() { viewModel.refreshIfIdle() }

    func isInWatchlist(_ mediaId: String) -> Bool {
        return viewModel.isInWatchlist(mediaId: mediaId)
    }

    func toggleWatchlist(_ mediaItem: MediaItem) {
        viewModel.toggleWatchlist(mediaItem: mediaItem)
    }

    func addToWatchlist(_ mediaItem: MediaItem, syncTrakt: Bool, syncSimkl: Bool) {
        viewModel.addToWatchlist(mediaItem: mediaItem, syncTrakt: syncTrakt, syncSimkl: syncSimkl)
    }

    func clearSnackbar() { viewModel.clearSnackbar() }

    // MARK: - In Progress

    func loadInProgress() {
        refreshOwner()
        isLoadingProgress = inProgressItems.isEmpty
        let owner = AppleViewModels.shared.nativeFeatures().owner(), generation = UUID()
        progressGeneration = generation
        Task {
            do {
                let items = try await AppleViewModels.shared.nativeFeatures().continueWatchingProgress(expectedOwner: owner)
                await MainActor.run {
                    guard self.progressGeneration == generation, owner == AppleViewModels.shared.nativeFeatures().owner() else { return }
                    self.inProgressItems = items
                    self.isLoadingProgress = false
                }
            } catch {
                await MainActor.run {
                    guard self.progressGeneration == generation else { return }
                    self.isLoadingProgress = false
                }
            }
        }
    }

    // MARK: - History

    func loadHistory() {
        refreshOwner()
        isLoadingHistory = historyItems.isEmpty
        let owner = AppleViewModels.shared.nativeFeatures().owner(), generation = UUID()
        historyGeneration = generation
        Task {
            do {
                let events = try await historyRepo.getAll()
                let items = Array(AppleLibraryCollectionLayout.shared.history(entries: events).prefix(50))
                await MainActor.run {
                    guard self.historyGeneration == generation, owner == AppleViewModels.shared.nativeFeatures().owner() else { return }
                    self.historyItems = items
                    self.isLoadingHistory = false
                }
            } catch {
                await MainActor.run {
                    guard self.historyGeneration == generation else { return }
                    self.isLoadingHistory = false
                }
            }
        }
    }
}
