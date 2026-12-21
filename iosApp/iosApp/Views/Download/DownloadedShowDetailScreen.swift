import SwiftUI
import shared

struct DownloadedShowDetailScreen: View {
    let showTitle: String
    var mediaId: String? = nil
    var isMovie = false
    @StateObject private var wrapper = DownloadViewModelWrapper()
    @Environment(AppRouter.self) private var router
    @State private var playbackError: String?
    @State private var exportDownloadID: String?
    @State private var deleting: [Download] = []
    private let timer = Timer.publish(every: 2, on: .main, in: .common).autoconnect()
    private var matching: [Download] { wrapper.state.downloads.filter { download in
        (download.mediaType == .movie) == isMovie && (mediaId.map { download.mediaId == $0 } ?? (download.title == showTitle))
    } }
    private var seasons: [Int] { Set(matching.compactMap { $0.seasonNumber?.intValue }).sorted() }
    var body: some View {
        List {
            if let poster = matching.compactMap(\.posterUrl).first {
                OfflineDownloadPoster(poster: poster, mediaID: mediaId ?? "", movie: matching.first?.mediaType == .movie)
                    .frame(width: 110, height: 165).clipped().clipShape(RoundedRectangle(cornerRadius: 10))
                    .frame(maxWidth: .infinity).listRowBackground(Color.clear)
            }
            if let error = wrapper.state.error { AppleUIText(error).foregroundStyle(SVColor.error); Button("Retry") { wrapper.loadDownloads() } }
            if matching.isEmpty && !wrapper.state.isLoading { Text("No downloads for this title.").foregroundStyle(.secondary) }
            if seasons.isEmpty { rows(matching) }
            ForEach(seasons, id: \.self) { season in
                Section {
                    rows(matching.filter { $0.seasonNumber?.intValue == season })
                } header: {
                    HStack {
                        Text("Season \(season)"); Spacer()
                        Button("Delete season", role: .destructive) { deleting = matching.filter { $0.seasonNumber?.intValue == season } }
                    }
                }
            }
        }.listStyle(.insetGrouped).localizedNavigationTitle(showTitle)
        .onAppear { wrapper.loadDownloads() }
        .onReceive(timer) { _ in if matching.contains(where: { $0.status == .pending || $0.status == .downloading }) { wrapper.loadDownloads() } }
        .toolbar { ToolbarItem(placement: .primaryAction) { Button("Delete", role: .destructive) { deleting = matching }.disabled(matching.isEmpty) } }
        .confirmationDialog("Delete downloaded content?", isPresented: Binding(get: { !deleting.isEmpty }, set: { if !$0 { deleting = [] } })) {
            Button("Delete \(deleting.count) downloads", role: .destructive) { deleting.forEach { wrapper.deleteDownload($0.id) }; deleting = [] }
        } message: { Text("This removes the saved files from this device.") }
        .alert("Could not open download", isPresented: Binding(get: { playbackError != nil }, set: { if !$0 { playbackError = nil } })) {
            Button("OK") { playbackError = nil }
        } message: { Text(playbackError ?? "") }
        .offlineDownloadExporter($exportDownloadID)
    }
    private func rows(_ items: [Download]) -> some View {
        ForEach(items.sorted { ($0.episodeNumber?.intValue ?? 0) < ($1.episodeNumber?.intValue ?? 0) }, id: \.id) { download in
            OfflineDownloadRow(download: download, wrapper: wrapper) { play(download) }
                .swipeActions { Button("Delete", role: .destructive) { deleting = [download] } }
                .contextMenu {
                    if download.canSaveToFiles {
                        Button { exportDownloadID = download.id } label: {
                            Label("Save to Files", systemImage: "folder")
                        }.disabled(exportDownloadID != nil)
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
