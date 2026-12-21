import SwiftUI
import shared

struct DownloadScreen: View {
    var showsPageTitle = true
    @StateObject private var wrapper: DownloadViewModelWrapper
    @StateObject private var options: AppleLibraryViewOptions
    @Environment(AppRouter.self) private var router
    @Environment(\.scenePhase) private var phase
    @State private var playbackError: String?
    @State private var exportDownloadID: String?
    private let refreshTimer = Timer.publish(every: 2, on: .main, in: .common).autoconnect()
    init(showsPageTitle: Bool = true, wrapper: DownloadViewModelWrapper? = nil, options: AppleLibraryViewOptions? = nil) {
        self.showsPageTitle = showsPageTitle
        _wrapper = StateObject(wrappedValue: wrapper ?? DownloadViewModelWrapper())
        _options = StateObject(wrappedValue: options ?? AppleLibraryViewOptions())
    }
    private var displayed: [Download] {
        let items: [Download]
        switch wrapper.state.selectedTab {
        case .active: items = wrapper.state.activeDownloads
        case .completed: items = wrapper.state.completedDownloads
        default: items = wrapper.state.downloads
        }
        return items.filter { options.downloadKind == .all || $0.downloadCategory == options.downloadKind }
    }
    private func groups(_ category: AppleDownloadKind) -> [OfflineDownloadGroup] {
        let items = displayed.filter { $0.downloadCategory == category }
        let groups = Dictionary(grouping: items, by: \.mediaId).map { OfflineDownloadGroup(id: $0.key, items: $0.value) }
        return AppleLibraryPresentation.select(groups, kind: .all, sort: options.sort == .automatic ? .newest : options.sort) {
            AppleLibraryItemFacts(title: $0.title, movie: category == .movies, createdAt: $0.items.map(\.createdAt).max() ?? 0,
                size: $0.items.reduce(Int64(0)) { $0 + ($1.fileSizeBytes?.int64Value ?? 0) }, progress: $0.progress)
        }
    }
    var body: some View {
        VStack(spacing: 0) {
            HStack(spacing: 4) {
                Picker("Tab", selection: Binding(get: { wrapper.state.selectedTab }, set: { wrapper.selectTab($0) })) {
                    Text("All").tag(DownloadTab.all); Text("Active").tag(DownloadTab.active); Text("Completed").tag(DownloadTab.completed)
                }.pickerStyle(.segmented)
                DownloadFolderButton(compact: true)
            }.padding(.leading, 16).padding(.trailing, 8).padding(.vertical, 2)
            if wrapper.state.isLoading && wrapper.state.downloads.isEmpty {
                Spacer(); ProgressView().tint(SVColor.amber); Spacer()
            } else if let error = wrapper.state.error, wrapper.state.downloads.isEmpty {
                VStack(spacing: 12) { AppleUIText(error).foregroundStyle(SVColor.error); Button("Retry") { wrapper.loadDownloads() } }.padding()
                Spacer()
            } else if wrapper.state.downloads.isEmpty {
                ContentUnavailableView("No Downloads", systemImage: "arrow.down.circle", description: Text("Download movies, episodes and sports replays to watch offline."))
            } else if displayed.isEmpty {
                ContentUnavailableView("No matching downloads", systemImage: "arrow.down.circle", description: Text("Try another download tab."))
            } else {
                ScrollView {
                    LazyVStack(alignment: .leading, spacing: 24) {
                        if let error = wrapper.state.error { AppleUIText(error).foregroundStyle(SVColor.error); Button("Retry") { wrapper.loadDownloads() } }
                        section("Movies", groups: groups(.movies), movie: true)
                        section("TV Shows", groups: groups(.shows), movie: false)
                        section("Sports", groups: groups(.sports), movie: true)
                    }.padding(16)
                }.refreshable { wrapper.loadDownloads() }
            }
        }.applePersonalBackground().localizedNavigationTitle(showsPageTitle ? "Downloads" : "")
        .onAppear { wrapper.loadDownloads() }
        .onChange(of: phase) { _, value in if value == .active { wrapper.loadDownloads() } }
        .onReceive(NotificationCenter.default.publisher(for: .torveDownloadsChanged)) { _ in wrapper.loadDownloads() }
        .onReceive(refreshTimer) { _ in if !wrapper.state.activeDownloads.isEmpty { wrapper.loadDownloads() } }
        .alert("Could not open download", isPresented: Binding(get: { playbackError != nil }, set: { if !$0 { playbackError = nil } })) {
            Button("OK") { playbackError = nil }
        } message: { Text(playbackError ?? "") }
        .offlineDownloadExporter($exportDownloadID)
        .toolbar {
            AppleBrowseToolbar(refresh: { wrapper.loadDownloads() }, filters: {
                Menu { Picker("Content type", selection: $options.downloadKind) {
                    Text("All").tag(AppleDownloadKind.all)
                    Text("Movies").tag(AppleDownloadKind.movies)
                    Text("TV Shows").tag(AppleDownloadKind.shows)
                    Text("Sports").tag(AppleDownloadKind.sports)
                } } label: { AppleBrowseControlLabel(.filter, active: options.downloadKind != .all) }
            }, sort: {
                Menu { Picker("Sort", selection: $options.sort) {
                    Text("Newest first").tag(AppleLibrarySort.automatic); Text("Title A–Z").tag(AppleLibrarySort.title)
                    Text("Largest files first").tag(AppleLibrarySort.largest); Text("Most downloaded").tag(AppleLibrarySort.progress)
                } } label: { AppleBrowseControlLabel(.sort) }
            }, extras: {})
        }
    }
    @ViewBuilder private func section(_ title: String, groups: [OfflineDownloadGroup], movie: Bool) -> some View {
        if !groups.isEmpty {
            VStack(alignment: .leading, spacing: 12) {
                AppleUIText(title).font(SVFont.sectionTitle).accessibilityAddTraits(.isHeader)
                LazyVGrid(columns: [GridItem(.adaptive(minimum: 105, maximum: 180), spacing: 12, alignment: .top)], alignment: .leading, spacing: 20) {
                    ForEach(groups) { group in
                        Button {
                            if movie, let download = group.items.first(where: { $0.offlineFile != nil }) { play(download) }
                            else { router.navigate(to: .downloadedShowDetail(showTitle: group.title, mediaId: group.id, isMovie: movie)) }
                        } label: {
                            VStack(alignment: .leading, spacing: 6) {
                                OfflineDownloadPoster(poster: group.poster, mediaID: group.id, movie: movie)
                                    .aspectRatio(group.sports ? 16 / 9 : 2 / 3, contentMode: .fit).clipShape(RoundedRectangle(cornerRadius: 10))
                                    .overlay(alignment: .topLeading) {
                                        Label(group.badge, systemImage: group.missing ? "exclamationmark.triangle" : group.completed > 0 ? "checkmark.circle.fill" : "arrow.down.circle")
                                            .font(.caption2.weight(.semibold)).padding(5).foregroundStyle(.white)
                                            .background(.black.opacity(0.8), in: Capsule()).padding(5)
                                    }
                                Text(group.title).font(SVFont.cardTitle).foregroundStyle(SVColor.onSurface).lineLimit(2, reservesSpace: true)
                                if !movie { Text(group.episodeSummary).font(.caption2).foregroundStyle(.secondary) }
                                Text(group.status).font(.caption2).foregroundStyle(group.failed || group.missing ? SVColor.error : SVColor.onSurfaceVariant)
                                if group.active { ProgressView(value: group.progress).tint(SVColor.amber) }
                            }.frame(maxWidth: .infinity, alignment: .leading).contentShape(Rectangle())
                        }.buttonStyle(.plain).accessibilityIdentifier("downloads.group.\(group.id)")
                        .contextMenu {
                            if movie, group.items.filter(\.canSaveToFiles).count == 1,
                               let download = group.items.first(where: \.canSaveToFiles) {
                                Button { exportDownloadID = download.id } label: {
                                    Label("Save to Files", systemImage: "folder")
                                }.disabled(exportDownloadID != nil)
                            }
                            Button("Delete downloads", role: .destructive) { group.items.forEach { wrapper.deleteDownload($0.id) } }
                            if movie { Button("Manage download") { router.navigate(to: .downloadedShowDetail(showTitle: group.title, mediaId: group.id, isMovie: true)) } }
                        }
                    }
                }
            }
        }
    }
    private func play(_ download: Download) {
        Task { @MainActor in
            do {
                let offline = try await DownloadCatalogueViewModelWrapper().playback(downloadID: download.id)
                router.playOffline(offline)
            } catch { playbackError = error.localizedDescription }
        }
    }
}

private extension Download {
    var downloadCategory: AppleDownloadKind {
        .category(movie: mediaType == .movie, replay: ReplayDownloads.shared.isReplay(download: self))
    }
}

struct OfflineDownloadGroup: Identifiable {
    let id: String
    let items: [Download]
    var title: String { items.first?.title ?? "" }
    var sports: Bool { items.first?.downloadCategory == .sports }
    var poster: String? { items.compactMap(\.posterUrl).first }
    let completed: Int
    init(id: String, items: [Download]) {
        self.id = id
        self.items = items
        self.completed = items.filter { $0.offlineFile != nil }.count
    }
    var missing: Bool { completed < items.filter { $0.status == .completed }.count }
    var badge: String {
        if missing && completed == 0 { return String(localized: "File unavailable") }
        return completed == items.count ? String(localized: "Downloaded") : "\(completed) offline"
    }
    var episodeSummary: String {
        let seasons = Set(items.compactMap { $0.seasonNumber?.intValue }).count
        return "\(seasons) \(seasons == 1 ? "season" : "seasons") · \(items.count) \(items.count == 1 ? "episode" : "episodes")"
    }
    var active: Bool { items.contains { $0.status == .pending || $0.status == .downloading } }
    var failed: Bool { items.contains { $0.status == .failed } }
    var progress: Double { items.isEmpty ? 0 : items.reduce(0) { $0 + ($1.status == .completed ? 1 : min(1, max(0, Double($1.progressPercent)))) } / Double(items.count) }
    var status: String {
        if missing { return String(localized: "Check download folder") }
        if failed { return "Download failed · Open to retry" }
        if active { return progress > 0 ? "Downloading · \(Int(progress * 100))%" : "Downloading…" }
        if items.contains(where: { $0.status == .paused }) { return "Paused" }
        return "Available offline"
    }
}

struct OfflineDownloadPoster: View {
    let poster: String?
    let mediaID: String
    var movie = false
    var body: some View {
        if mediaID.hasPrefix("web-replay:") {
            AsyncImage(url: poster.flatMap(URL.init(string:))) { phase in
                if let image = phase.image { image.resizable().scaledToFill() }
                else { ZStack { Color.secondary.opacity(0.15); Image(systemName: "sportscourt").font(.title) } }
            }
        } else if let poster, let url = URL(string: poster), url.isFileURL, let bitmap = UIImage(contentsOfFile: url.path) {
            Image(uiImage: bitmap).resizable().aspectRatio(contentMode: .fill)
        } else {
            AppleMediaArtwork(candidates: [poster].compactMap { $0 }, mediaID: mediaID,
                mediaType: movie ? "movie" : "tv", landscape: false, preferSuppliedArtwork: true)
        }
    }
}

struct OfflineDownloadRow: View {
    let download: Download
    let wrapper: DownloadViewModelWrapper
    let play: () -> Void
    var body: some View {
        HStack(spacing: 12) {
            VStack(alignment: .leading, spacing: 6) {
                if let episode = download.episodeNumber?.intValue { Text("Episode \(episode)").font(.subheadline.weight(.medium)) }
                else { Text(download.title).font(.subheadline.weight(.medium)) }
                if download.status == .completed && download.offlineFile == nil { Label("File unavailable", systemImage: "exclamationmark.triangle").font(.caption).foregroundStyle(SVColor.error) }
                else if download.status == .completed { Label("Downloaded · Available offline", systemImage: "checkmark.circle.fill").font(.caption).foregroundStyle(SVColor.emerald) }
                else {
                    Text(download.status == .failed ? "Download failed" : download.status == .paused ? "Paused" : download.status == .pending ? "Queued" : "Downloading").font(.caption).foregroundStyle(.secondary)
                    ProgressView(value: min(1, max(0, Double(download.progressPercent)))).tint(SVColor.amber)
                }
                if let size = download.fileSizeBytes?.int64Value { Text(ByteCountFormatter.string(fromByteCount: size, countStyle: .file)).font(.caption2).foregroundStyle(.secondary) }
            }.frame(maxWidth: .infinity, alignment: .leading)
            if download.status == .completed && download.offlineFile == nil {
                Button("Download again") { wrapper.resumeDownload(download.id) }
            } else if download.status == .completed { Button(action: play) { Image(systemName: "play.circle.fill").font(.title2) }.accessibilityLabel("Play downloaded video") }
            else if download.status == .downloading || download.status == .pending {
                Button { wrapper.pauseDownload(download.id) } label: { Image(systemName: "pause.circle").font(.title2) }.accessibilityLabel("Pause download")
            } else {
                Button { wrapper.resumeDownload(download.id) } label: { Image(systemName: "arrow.clockwise.circle").font(.title2) }.accessibilityLabel("Resume download")
            }
        }.padding(.vertical, 12).buttonStyle(.plain)
    }
}
