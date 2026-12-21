#if DEBUG && os(iOS)
import SwiftUI
import UIKit
import shared

private struct PosterLatencyStageKey: EnvironmentKey { static let defaultValue = "source" }
extension EnvironmentValues {
    var posterLatencyStage: String {
        get { self[PosterLatencyStageKey.self] }
        set { self[PosterLatencyStageKey.self] = newValue }
    }
}

/// Observe each rendered frame rather than timing an accessibility-tree request.
struct ApplePosterLatencyProbe: UIViewRepresentable {
    let url: String
    let ready: Bool
    var stage = "source"
    func makeUIView(context: Context) -> PosterFrameView { PosterFrameView() }
    func updateUIView(_ view: PosterFrameView, context: Context) { view.url = url; view.ready = ready; view.stage = stage }
    final class PosterFrameView: UIView {
        var url = ""
        var ready = false
        var stage = "source"
        private var link: CADisplayLink?
        private var entered: CFTimeInterval?
        private var recorded = false
        override func didMoveToWindow() {
            super.didMoveToWindow()
            if window == nil, let entered, !recorded {
                ApplePosterLatencyReview.record(url: url, milliseconds: (ProcessInfo.processInfo.systemUptime - entered) * 1000, status: "leftBlank", stage: stage)
            }
            link?.invalidate(); link = nil
            guard window != nil, ApplePosterLatencyReview.metricsEnabled else { return }
            let link = CADisplayLink(target: self, selector: #selector(tick(_:)))
            link.add(to: .main, forMode: .common); self.link = link
        }
        @objc private func tick(_ link: CADisplayLink) {
            guard let window else { return }
            // Retained tabs occupy the same layout rectangle while hidden.
            // Their background work is not an on-screen loading observation.
            var ancestor: UIView? = self
            while let view = ancestor {
                if view.isHidden || view.alpha <= 0.01 || view.layer.opacity <= 0.01 {
                    entered = nil; recorded = false; return
                }
                ancestor = view.superview
            }
            let frame = convert(bounds, to: window)
            // Exclude navigation bars, zero-area layout and offscreen lazy cells.
            let viewport = CGRect(x: 0, y: 125, width: window.bounds.width, height: window.bounds.height - 240)
            let intersection = frame.intersection(viewport)
            let visible = frame.width > 40 && frame.height > 60 && !intersection.isNull && intersection.height > 30 && intersection.width > 30
            if !visible {
                if let entered, !recorded { ApplePosterLatencyReview.record(url: url, milliseconds: (link.timestamp - entered) * 1000, status: "leftBlank", stage: stage) }
                entered = nil; recorded = false; return
            }
            if entered == nil { entered = link.timestamp }
            if ready && !recorded {
                recorded = true
                ApplePosterLatencyReview.record(url: url, milliseconds: (link.timestamp - (entered ?? link.timestamp)) * 1000, stage: stage)
            }
            if !ready, let entered, link.timestamp - entered > 2, !recorded {
                recorded = true
                ApplePosterLatencyReview.record(url: url, milliseconds: (link.timestamp - entered) * 1000, status: "timeout", stage: stage)
            }
        }
        deinit { link?.invalidate() }
    }
}

struct ApplePosterLatencyReview: View {
    private static var preparationSamples: [[String:Any]] = []
    static func preparation(_ stage: String, started: Double, ids: [String], previews: Int) {
        guard ProcessInfo.processInfo.arguments.contains("--latency-trace-preparation") else { return }
        preparationSamples.append(["stage":stage,"started":started,"time":ProcessInfo.processInfo.systemUptime,"ids":ids,"previews":previews])
        if let data=try? JSONSerialization.data(withJSONObject:preparationSamples) {
            try? data.write(to:FileManager.default.urls(for:.documentDirectory,in:.userDomainMask)[0].appendingPathComponent("poster-preparation.json"),options:.atomic)
        }
    }
    static func navigation(_ title: String) {
        guard metricsEnabled else { return }
        let value: [String: Any] = ["title":title,"time":ProcessInfo.processInfo.systemUptime]
        if let data = try? JSONSerialization.data(withJSONObject: value) {
            try? data.write(to: FileManager.default.urls(for: .documentDirectory,in:.userDomainMask)[0].appendingPathComponent("poster-navigation.json"),options:.atomic)
        }
    }
    static var metricsEnabled: Bool {
        let args = ProcessInfo.processInfo.arguments
        return args.contains("--torve-poster-latency-review") || args.contains("--torve-poster-frame-metrics")
    }
    @State private var prepared = false
    @State private var sourceItems: [MediaItem] = []
    private static var samples: [[String: Any]] = []
    private static var titleCount = 0
    private static var networkSamples: [[String: Any]] = []
    static func network(url: String, status: Int, seconds: Double) {
        guard ApplePosterLatencyReview.metricsEnabled else { return }
        networkSamples.append(["url": url,"status":status,"seconds":seconds,"time":ProcessInfo.processInfo.systemUptime])
        if let data = try? JSONSerialization.data(withJSONObject: networkSamples) {
            try? data.write(to: FileManager.default.urls(for: .documentDirectory, in: .userDomainMask)[0].appendingPathComponent("poster-network.json"), options: .atomic)
        }
    }
    static func grid(_ items: [MediaItem]) {
        guard ApplePosterLatencyReview.metricsEnabled else { return }
        titleCount = max(titleCount, items.count)
    }
    static func scroll() async {
        guard ProcessInfo.processInfo.arguments.contains("--latency-auto-scroll") else { return }
        for _ in 0..<100 {
            if titleCount > 0 { break }
            try? await Task.sleep(for: .milliseconds(100))
        }
        try? await Task.sleep(for: .seconds(1))
        let probe = GGridFrameProbe(); probe.start()
        try? await Task.sleep(for: .seconds(40)); probe.stop()
        let result: [String: Any] = ["complete": true, "titles": titleCount, "scrollDistance": probe.distance,
            "samples": samples.count, "uniqueImages": Set(samples.map { $0["url"] as? String ?? "" }).count,
            "framesOver100ms": probe.samples.filter { $0 > 100 }.count]
        if let data = try? JSONSerialization.data(withJSONObject: result) {
            try? data.write(to: FileManager.default.urls(for: .documentDirectory, in: .userDomainMask)[0].appendingPathComponent("poster-scroll.json"), options: .atomic)
        }
    }
    static func record(url: String, milliseconds: Double, status: String = "ready", stage: String = "source") {
        guard ApplePosterLatencyReview.metricsEnabled else { return }
        samples.append(["url": url, "milliseconds": milliseconds, "status": status, "stage":stage, "time": ProcessInfo.processInfo.systemUptime])
        if let data = try? JSONSerialization.data(withJSONObject: samples) {
            try? data.write(to: FileManager.default.urls(for: .documentDirectory, in: .userDomainMask)[0].appendingPathComponent("poster-frames.json"), options: .atomic)
        }
    }
    var body: some View {
        Group {
            if prepared {
                VStack {
                    NavigationLink("Screenshot titles") {
                        AppleSeeAllScreen(title: "Language · TV shows", category: "shelf:poster-latency", mediaType: "tv")
                    }.accessibilityIdentifier("latency.screenshot")
                    NavigationLink("TV catalogue") {
                        AppleSeeAllScreen(title: "TV shows", category: "POPULAR_TV", mediaType: "tv")
                    }.accessibilityIdentifier("latency.catalogue")
                    NavigationLink("Movie catalogue") {
                        AppleSeeAllScreen(title: "Movies", category: "POPULAR_MOVIES", mediaType: "movie")
                    }.accessibilityIdentifier("latency.movies")
                    if ProcessInfo.processInfo.arguments.contains("--latency-source-row") {
                        HorizontalShelf(items: sourceItems, onItemTap: { _ in })
                    }
                }
            } else { ProgressView() }
        }.task {
            let args = ProcessInfo.processInfo.arguments
            if let language = [AppLanguage.english,.german,.spanish,.french,.italian,.portuguese,.turkish]
                .first(where: { args.contains("--latency-language=" + $0.code) }) {
                ApplePreferencesStore.shared.vm.setAppLanguage(language: language)
            }
            if args.contains("--latency-de") { ApplePreferencesStore.shared.vm.setAppLanguage(language: .german) }
            if args.contains("--latency-tr") { ApplePreferencesStore.shared.vm.setAppLanguage(language: .turkish) }
            let examples: [(Int, String)] = [(194766,"The Summer I Turned Pretty"),(2734,"Law & Order: Special Victims Unit"),(456,"The Simpsons"),(83631,"What We Do in the Shadows"),(1426,"Luther"),(79593,"Magnum P.I."),(36,"Medium"),(1434,"Family Guy"),(2398,"Girlfriends"),(3497,"Moesha"),(2072,"The Bill"),(4386,"Baywatch")]
            let items = examples.map { id, title in
                AppleCatalogueDetail.shared.decode(value: "{\"id\":\"\(id)\",\"tmdbId\":\(id),\"type\":\"SERIES\",\"title\":\"\(title)\"}")
            }
            AppleViewModels.shared.nativeFeatures().retainHomeShelf(key: "poster-latency", title: "Language · TV shows", items: items)
            sourceItems = items
            prepared = true
        }
    }
}

/// Fresh simulator, isolated signed-in profile, production loaders and live TMDB.
/// No real household account or backend data is modified by this check.
struct AppleGDiscoveryReview: View {
    @StateObject private var profile = ProfileViewModelWrapper()
    @State private var ready = false
    @State private var failure = ""
    var body: some View {
        Group {
            if ready || ProcessInfo.processInfo.arguments.contains("--g-cold") {
                if ProcessInfo.processInfo.arguments.contains("--g-root") {
                    let mode = ProcessInfo.processInfo.arguments.first { $0.hasPrefix("--g-page=") } ?? ""
                    ContentView(initialTab: mode.hasSuffix("movies") ? .movies : mode.hasSuffix("shows") ? .tvShows : .home)
                } else { GDiscoveryPages() }
            }
            else if !failure.isEmpty { Text(failure) }
            else { ProgressView("Preparing G profile") }
        }.preferredColorScheme(.dark).task {
            if ProcessInfo.processInfo.arguments.contains("--g-cold") { return }
            let controls = AppleViewModels.shared.familyControls()
            do {
                let auth = AppleViewModels.shared.auth()
                if (try await auth.getCurrentUser()) == nil {
                    let result = try await auth.signInViaPairing(accessToken: "native-g-test-only-access", refreshToken: "native-g-test-only-refresh", expiresInSeconds: 3600,
                        userId: "native-g-depth-review", email: "g-review@example.invalid", displayName: "G catalogue review", isVerified: true, deviceId: nil)
                    guard result.success else { failure = "Isolated sign-in failed"; return }
                }
                controls.updateSession()
                try await controls.initialize()
                profile.loadProfiles()
                try? await Task.sleep(for: .milliseconds(150))
            } catch { failure = "Family initialization failed"; return }
            for _ in 0..<100 {
                if !profile.state.isLoading, let active = profile.state.activeProfile {
                    profile.setContentRating(id: active.id, rating: .g)
                    break
                }
                try? await Task.sleep(for: .milliseconds(100))
            }
            for _ in 0..<100 {
                if (controls.state.value as! FamilyAccessState).profileContentRating == .g {
                    ApplePreferencesStore.shared.vm.setTmdbCatalogueEnabled(enabled: true)
                    ready = true; return
                }
                try? await Task.sleep(for: .milliseconds(100))
            }
            failure = "G profile setup failed"
        }
    }
}

private struct GDiscoveryPages: View {
    @StateObject private var home = HomeViewModelWrapper()
    @StateObject private var movies = CatalogViewModelWrapper(mediaType: "movie")
    @StateObject private var shows = CatalogViewModelWrapper(mediaType: "tv")
    @StateObject private var collection = CatalogViewModelWrapper(mediaType: "movie", initialCategory: .trending)
    private var mode: String { ProcessInfo.processInfo.arguments.first { $0.hasPrefix("--g-page=") }?.replacingOccurrences(of: "--g-page=", with: "") ?? "home" }
    var body: some View {
        NavigationStack {
            if mode == "home" { HomeScreen() }
            else if mode == "collection" { CatalogScreen(mediaType: "movie", initialCategory: .trending, retainedWrapper: collection) }
            else { CatalogScreen(mediaType: mode == "movies" ? "movie" : "tv", retainedWrapper: mode == "movies" ? movies : shows) }
        }.environment(AppRouter()).task {
            for _ in 0..<360 {
                try? await Task.sleep(for: .seconds(1))
                let hm = home.state.shelves.flatMap { $0.items }
                let mv = (movies.state.items as? [MediaItem] ?? [])
                let tv = (shows.state.items as? [MediaItem] ?? [])
                let grid = collection.state.items as? [MediaItem] ?? []
                let all = hm + mv + tv + grid
                let controls = AppleViewModels.shared.familyControls()
                let baseComplete = !hm.isEmpty && !mv.isEmpty && !tv.isEmpty && !home.state.isLoading && !movies.state.isLoading && !shows.state.isLoading && movies.state.shelvesLoaded && shows.state.shelvesLoaded
                let complete = baseComplete && (mode != "collection" || grid.count >= 300)
                if mode == "collection" && !complete && !collection.state.isLoading && !collection.state.isLoadingMore && collection.state.hasMore {
                    collection.loadMore()
                }
                let report: [String: Any] = ["mode": mode, "complete": complete,
                    "homeTitles": hm.count, "movieTitles": mv.count, "showTitles": tv.count,
                    "collectionTitles": grid.count, "collectionUniqueTitles": Set(grid.map { $0.id }).count,
                    "collectionPage": collection.state.currentPage, "collectionHasMore": collection.state.hasMore,
                    "collectionLoading": collection.state.isLoading || collection.state.isLoadingMore,
                    "profileRating": (controls.state.value as! FamilyAccessState).profileContentRating?.name ?? "",
                    "homeLoading": home.state.isLoading, "moviesLoading": movies.state.isLoading, "showsLoading": shows.state.isLoading,
                    "allAllowed": !all.isEmpty && all.allSatisfy { controls.allows(item: $0, source: $0.familySourceKey) },
                    "movieNames": mv.map { $0.title }, "showNames": tv.map { $0.title },
                    "certifications": all.flatMap { $0.ageCertifications }.map { $0.country + ":" + $0.rating }]
                if let data = try? JSONSerialization.data(withJSONObject: report, options: [.sortedKeys]) {
                    try? data.write(to: FileManager.default.urls(for: .documentDirectory, in: .userDomainMask)[0].appendingPathComponent("g-discovery.json"))
                }
                if complete { return }
            }
        }
    }
}
@MainActor enum AppleGRootMetrics {
    private static let started = ProcessInfo.processInfo.systemUptime
    private static var report: [String: Any] = [:]
    static var headerFrame = CGRect.zero
    private static var navigationStarted = false
    static func exerciseNavigation(_ router: AppRouter, requestFilter: () -> Void) async {
        if ProcessInfo.processInfo.arguments.contains("--g-filter-review"), !navigationStarted {
            navigationStarted = true
            await AppleFilterReview.navigate(router, requestFilter: requestFilter)
            return
        }
        if ProcessInfo.processInfo.arguments.contains("--g-pagination"), !navigationStarted {
            navigationStarted = true
            await exercisePagination(router)
            return
        }
        guard ProcessInfo.processInfo.arguments.contains("--g-cycle"), !navigationStarted else { return }
        navigationStarted = true
        func phase(_ name: String) {
            let data = try! JSONSerialization.data(withJSONObject: ["phase": name, "selectedTab": String(describing: router.selectedTab)])
            try? data.write(to: FileManager.default.urls(for: .documentDirectory, in: .userDomainMask)[0].appendingPathComponent("g-navigation.json"))
        }
        for (tab, name) in [(AppTab.home, "home"), (.movies, "movies"), (.tvShows, "shows"), (.home, "returned-home")] {
            router.selectedTab = tab; phase(name)
            try? await Task.sleep(for: .seconds(6))
            if name == "home", ProcessInfo.processInfo.arguments.contains("--g-scroll-review") {
                reviewScroll(offset: 180); phase("scrolled-home")
                try? await Task.sleep(for: .seconds(6))
                reviewScroll(offset: nil); phase("top-home")
                try? await Task.sleep(for: .seconds(6))
            }
        }
        router.navigate(to: .catalogCollection(mediaType: "movie", category: .trending)); phase("collection")
        try? await Task.sleep(for: .seconds(6))
        router.back(); phase("back-home")
        try? await Task.sleep(for: .seconds(6))
        router.selectedTab = .movies; phase("filters-ready")
        try? await Task.sleep(for: .seconds(6))
        requestFilter(); phase("movie-filters")
        try? await Task.sleep(for: .seconds(6))
        requestFilter(); phase("filters-dismissed")
        try? await Task.sleep(for: .seconds(6))
        router.selectedTab = .home
        phase("complete")
    }
    private static func reviewScroll(offset: CGFloat?) {
        let window = UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }
            .flatMap(\.windows).first { $0.isKeyWindow }
        func find(_ view: UIView) -> UIScrollView? {
            if let scroll = view as? UIScrollView, scroll.contentSize.height > scroll.bounds.height + 150,
               scroll.bounds.width > (window?.bounds.width ?? 1000) * 0.9 { return scroll }
            return view.subviews.lazy.compactMap { find($0) }.first
        }
        guard let window, let scroll = find(window) else { report["scrollViewportFound"] = false; save(); return }
        let frame = scroll.convert(scroll.bounds, to: window)
        report["scrollViewportFound"] = true
        report["headerBottom"] = headerFrame.maxY
        report["viewportTop"] = frame.minY
        report["contentClearsHeader"] = frame.minY >= headerFrame.maxY - 1
        scroll.setContentOffset(CGPoint(x: 0, y: offset ?? -scroll.adjustedContentInset.top), animated: false)
        save()
    }
    private static var homeRailCounts: [String: Int] = [:]
    private static var gridIDs: [String: [String]] = [:]
    private static var gridStable: [String: Bool] = [:]
    private static var gridAllowed: [String: Bool] = [:]
    static func grid(_ items: [MediaItem], kind: String, loading: Bool) {
        guard ProcessInfo.processInfo.arguments.contains("--g-pagination") else { return }
        let ids = items.map { $0.appleGridID }
        if let previous = gridIDs[kind], !previous.isEmpty, ids.count >= previous.count {
            gridStable[kind] = (gridStable[kind] ?? true) && Array(ids.prefix(previous.count)) == previous
        }
        gridIDs[kind] = ids
        let family = AppleViewModels.shared.familyControls()
        gridAllowed[kind] = items.allSatisfy { family.allows(item: $0, source: $0.familySourceKey) }
    }
    private static func exercisePagination(_ router: AppRouter) async {
        let folder = FileManager.default.urls(for: .documentDirectory, in: .userDomainMask)[0]
        var result: [String: Any] = ["complete": false]
        func save(_ phase: String) {
            result["phase"] = phase
            result["rails"] = homeRailCounts
            if let data = try? JSONSerialization.data(withJSONObject: result, options: [.sortedKeys]) {
                try? data.write(to: folder.appendingPathComponent("g-pagination.json"))
            }
        }
        for _ in 0..<240 {
            if ["trending-movies","trending-tv","popular-movies","popular-tv","top-rated"].allSatisfy({ (homeRailCounts[$0] ?? 0) >= 20 }) { break }
            save("rails-loading"); try? await Task.sleep(for: .seconds(1))
        }
        save("rails-ready"); try? await Task.sleep(for: .seconds(4))
        for kind in ["catalog", "seeAll"] {
            if kind == "catalog" { router.navigate(to: .catalogCollection(mediaType: "movie", category: .trending)) }
            else { router.navigate(to: .seeAll(title: "Trending Movies", category: "TRENDING_MOVIES", mediaType: "movie")) }
            for _ in 0..<120 {
                if (gridIDs[kind]?.count ?? 0) > 0 { break }
                try? await Task.sleep(for: .seconds(1))
            }
            let probe = GGridFrameProbe()
            probe.start()
            for _ in 0..<120 {
                save(kind + "-scrolling")
                if (gridIDs[kind]?.count ?? 0) >= 100 { break }
                try? await Task.sleep(for: .seconds(1))
            }
            probe.stop()
            result[kind] = ["count": gridIDs[kind]?.count ?? 0, "stablePrefix": gridStable[kind] ?? false,
                            "allAllowed": gridAllowed[kind] ?? false, "frames": probe.samples.count,
                            "maxFrameMilliseconds": probe.samples.max() ?? 0,
                            "framesOver100ms": probe.samples.filter { $0 > 100 }.count,
                            "scrollDistance": probe.distance]
            save(kind + "-ready"); try? await Task.sleep(for: .seconds(4))
            router.back(); try? await Task.sleep(for: .seconds(2))
        }
        result["complete"] = true; save("complete")
    }
    private static var firstTitles: Double?
    static func header() {
        guard ProcessInfo.processInfo.arguments.contains("--g-root") else { return }
        report["headerMounted"] = true; save()
    }
    static func home(_ value: HomeUiState) {
        homeRailCounts = Dictionary(value.shelves.map { ($0.id, $0.items.count) }, uniquingKeysWith: { a, _ in a })
        record(items: value.shelves.flatMap { $0.items }, loading: value.isLoading,
               rows: value.shelves.count)
    }
    static func catalog(_ value: CatalogUiState) {
        grid(value.items as? [MediaItem] ?? [], kind: "catalog", loading: value.isLoadingMore)
        record(items: (value.trendingItems as? [MediaItem] ?? []) + (value.popularItems as? [MediaItem] ?? []) + (value.topRatedItems as? [MediaItem] ?? []),
               loading: !value.shelvesLoaded, rows: 3)
    }
    private static func record(items: [MediaItem], loading: Bool, rows: Int) {
        guard ProcessInfo.processInfo.arguments.contains("--g-root") else { return }
        let elapsed = ProcessInfo.processInfo.systemUptime - started
        if !items.isEmpty && firstTitles == nil { firstTitles = elapsed }
        let controls = AppleViewModels.shared.familyControls()
        report.merge(["titles": items.count, "rows": rows, "loading": loading,
            "firstTitlesSeconds": firstTitles ?? -1, "elapsedSeconds": elapsed,
            "allAllowed": items.allSatisfy { controls.allows(item: $0, source: $0.familySourceKey) },
            "profileRating": (controls.state.value as! FamilyAccessState).profileContentRating?.name ?? "",
            "names": items.prefix(20).map { $0.title }]) { _, new in new }
        save()
    }
    private static func save() {
        guard let data = try? JSONSerialization.data(withJSONObject: report, options: [.sortedKeys]) else { return }
        try? data.write(to: FileManager.default.urls(for: .documentDirectory, in: .userDomainMask)[0].appendingPathComponent("g-root.json"))
    }
}
@MainActor enum AppleFilterReview {
    private static var started = Set<String>()
    private static var completed = Set<String>()
    private static var results: [String: Any] = [:]
    private static func phase(_ name: String) {
        let report: [String: Any] = ["phase": name, "results": results, "complete": name == "complete"]
        if let data = try? JSONSerialization.data(withJSONObject: report, options: [.sortedKeys]) {
            try? data.write(to: FileManager.default.urls(for: .documentDirectory, in: .userDomainMask)[0].appendingPathComponent("g-filter-review.json"))
        }
    }
    private static func pause() async { try? await Task.sleep(for: .seconds(4)) }
    static func navigate(_ router: AppRouter, requestFilter: () -> Void) async {
        for type in ["movie", "tv"] {
            router.navigate(to: .seeAll(title: type == "tv" ? "Trending TV Shows" : "Trending Movies",
                category: type == "tv" ? "TRENDING_TV" : "TRENDING_MOVIES", mediaType: type))
            for _ in 0..<200 {
                if completed.contains(type) { break }
                try? await Task.sleep(for: .seconds(1))
            }
            router.back(); try? await Task.sleep(for: .seconds(1))
        }
        for type in ["movie", "tv"] {
            router.selectedTab = type == "tv" ? .tvShows : .movies
            try? await Task.sleep(for: .seconds(2))
            requestFilter(); try? await Task.sleep(for: .seconds(1))
            phase(type + "-catalog-sheet-top"); await pause()
            scrollSheetToBottom(); phase(type + "-catalog-sheet-bottom"); await pause()
            requestFilter(); try? await Task.sleep(for: .seconds(1))
        }
        phase("complete")
    }
    static func exercise(_ vm: SeeAllViewModel, type: String, open: () -> Void, close: () -> Void) async {
        guard ProcessInfo.processInfo.arguments.contains("--g-filter-review"), started.insert(type).inserted else { return }
        func state() -> SeeAllUiState { vm.state.value as! SeeAllUiState }
        func ready() async {
            for _ in 0..<90 {
                if !state().isLoading && !state().items.isEmpty { return }
                try? await Task.sleep(for: .seconds(1))
            }
        }
        await ready()
        open(); try? await Task.sleep(for: .seconds(1))
        phase(type + "-home-sheet-top"); await pause()
        scrollSheetToBottom(); phase(type + "-home-sheet-bottom"); await pause()
        close(); try? await Task.sleep(for: .seconds(1))
        let firstYear: Int32 = type == "tv" ? 2000 : 1990
        let genre: Int32 = type == "tv" ? 10762 : 16
        let filter = CatalogFilter(minRating: nil, ratingSource: .imdb, year: KotlinInt(value: firstYear),
            yearTo: KotlinInt(value: 2025), runtimeFilter: type == "tv" ? nil : .short_, sortBy: .popularityDesc)
        vm.applyCatalogFilters(filter: filter, genreId: KotlinInt(value: genre))
        await ready()
        let selected = state()
        let items = selected.displayedItems as? [MediaItem] ?? []
        let family = AppleViewModels.shared.familyControls()
        results[type] = ["filteredTitles": items.count, "activeFilters": selected.activeFilterCount,
            "selectedGenre": genre, "genreOptions": vm.catalogGenres(type: type).count,
            "yearsMatch": items.allSatisfy { ($0.year?.intValue ?? 0) >= Int(firstYear) && ($0.year?.intValue ?? 9999) <= 2025 },
            "genreMatches": items.allSatisfy { $0.genreIds.contains(KotlinInt(value: genre)) || $0.genres.contains { $0.id == genre } },
            "allAllowed": items.allSatisfy { family.allows(item: $0, source: $0.familySourceKey) },
            "runtimeFilteredAtSource": selected.runtimeFilteredBySource]
        phase(type + "-home-applied"); await pause()
        open(); try? await Task.sleep(for: .seconds(1))
        phase(type + "-home-selection"); await pause()
        close(); try? await Task.sleep(for: .seconds(1))
        vm.clearFilters(); await ready()
        var result = results[type] as! [String: Any]
        result["clearRestoresDefaults"] = state().activeFilterCount == 0 && state().filterRuntime == nil && !state().items.isEmpty
        results[type] = result
        phase(type + "-home-cleared"); await pause()
        completed.insert(type)
    }
    private static func scrollSheetToBottom() {
        let window = UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.flatMap(\.windows).first { $0.isKeyWindow }
        func find(_ view: UIView) -> UIScrollView? {
            guard !view.isHidden, view.alpha > 0.01 else { return nil }
            for child in view.subviews.reversed() { if let result = find(child) { return result } }
            if let scroll = view as? UIScrollView, scroll.contentSize.height > scroll.bounds.height + 100 { return scroll }
            return nil
        }
        if let window, let scroll = find(window) {
            scroll.setContentOffset(CGPoint(x: 0, y: max(0, scroll.contentSize.height - scroll.bounds.height + scroll.adjustedContentInset.bottom)), animated: false)
        }
    }
}

@MainActor private final class GGridFrameProbe: NSObject {
    private var link: CADisplayLink?
    private var last: CFTimeInterval?
    private weak var scrollView: UIScrollView?
    var samples: [Double] = []
    var distance: CGFloat = 0
    func start() {
        let link = CADisplayLink(target: self, selector: #selector(tick(_:)))
        link.add(to: .main, forMode: .common); self.link = link
    }
    func stop() { link?.invalidate(); link = nil }
    @objc private func tick(_ link: CADisplayLink) {
        defer { last = link.timestamp }
        guard let last else { return }
        let elapsed = link.timestamp - last
        samples.append(elapsed * 1000)
        let window = UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.flatMap(\.windows).first { $0.isKeyWindow }
        func find(_ view: UIView) -> UIScrollView? {
            guard !view.isHidden, view.alpha > 0.01 else { return nil }
            if let scroll = view as? UIScrollView, scroll.contentSize.height > scroll.bounds.height + 150,
               scroll.bounds.width > (window?.bounds.width ?? 1000) * 0.9 { return scroll }
            return view.subviews.lazy.compactMap { find($0) }.first
        }
        if scrollView == nil, let window { scrollView = find(window) }
        guard let scroll = scrollView else { return }
        let maximum = max(0, scroll.contentSize.height - scroll.bounds.height + scroll.adjustedContentInset.bottom)
        let next = min(maximum, scroll.contentOffset.y + min(elapsed, 0.05) * 600)
        distance += max(0, next - scroll.contentOffset.y)
        scroll.setContentOffset(CGPoint(x: 0, y: next), animated: false)
    }
}
#endif
