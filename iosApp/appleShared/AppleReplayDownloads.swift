import SwiftUI
import shared

/// One transfer per game in the active profile, even when several hosts offer it.
@MainActor final class AppleReplayDownloads: ObservableObject {
    static let shared = AppleReplayDownloads()
    private let models = AppleViewModels.shared
    private var owner: String { models.nativeFeatures().owner() }
    private var scope: String { models.familyControls().sessionKey() }
    private var loadedScope = ""
    @Published private var records: [Download] = []
    var rows: [Download] { scope == loadedScope ? records : [] }

    nonisolated static func isVideo(_ response: HTTPURLResponse, file: URL) -> Bool {
        let mime = response.mimeType?.lowercased() ?? ""
        guard (200..<300).contains(response.statusCode), mime.hasPrefix("video/") ||
                ["application/octet-stream", "application/mp4", "application/x-matroska", "binary/octet-stream", ""].contains(mime),
              let handle = try? FileHandle(forReadingFrom: file) else { return false }
        defer { try? handle.close() }
        guard let prefix = try? handle.read(upToCount: 128), !prefix.isEmpty else { return false }
        let start = String(decoding: prefix, as: UTF8.self).trimmingCharacters(in: .whitespacesAndNewlines)
        return !start.hasPrefix("<") && !start.hasPrefix("#EXTM3U") && !start.hasPrefix("{")
    }

    func refresh() async {
        let expected = scope
        let latest = (try? await models.replayDownloads()) ?? []
        guard scope == expected, !Task.isCancelled else { return }
        loadedScope = expected
        records = latest
    }

    func start(_ download: Download, stream: ResolvedReplay, expectedOwner: String) async throws {
        guard owner == expectedOwner, AppleFeatureAccess.allowed, !Task.isCancelled else { throw CancellationError() }
        let saved = try await models.enqueueOfflineDownload(download: download)
        guard owner == expectedOwner, saved.status == .pending, saved.streamUrl == download.streamUrl else {
            await refresh()
            return
        }
        #if os(iOS)
        AppleDownloadController.shared.start(saved.id, replay: stream)
        NotificationCenter.default.post(name: .torveDownloadsChanged, object: nil)
        #else
        if transfers[saved.id] == nil {
            transfers[saved.id] = Task { await self.cache(saved, stream: stream, expectedOwner: expectedOwner) }
        }
        #endif
        await refresh()
    }

    #if os(tvOS)
    private var transfers: [String: Task<Void, Never>] = [:]
    private var directory: URL { URL.cachesDirectory.appendingPathComponent("Sports", isDirectory: true) }
    func active(_ row: Download) -> Bool { transfers[row.id] != nil }
    func localFile(_ row: Download) -> URL? {
        guard row.status == .completed, let path = row.filePath else { return nil }
        let url = URL(fileURLWithPath: path).standardizedFileURL
        guard url.deletingLastPathComponent().path == directory.standardizedFileURL.path,
              FileManager.default.fileExists(atPath: url.path) else { return nil }
        return url
    }

    func remove(_ row: Download) async throws {
        guard rows.contains(where: { $0.id == row.id }) else { return }
        transfers.removeValue(forKey: row.id)?.cancel()
        try await models.downloads().deleteDownload(id: row.id)
        if let file = localFile(row) { try? FileManager.default.removeItem(at: file) }
        await refresh()
    }

    private func cache(_ row: Download, stream: ResolvedReplay, expectedOwner: String) async {
        let repo = models.downloads()
        var savedFile: URL?
        defer { if let savedFile { try? FileManager.default.removeItem(at: savedFile) } }
        do {
            guard let url = URL(string: stream.url) else { throw URLError(.badURL) }
            var request = URLRequest(url: url)
            request.allHTTPHeaderFields = stream.headers
            let (temporary, response) = try await URLSession.shared.download(for: request)
            defer { try? FileManager.default.removeItem(at: temporary) }
            guard let http = response as? HTTPURLResponse, Self.isVideo(http, file: temporary),
                  owner == expectedOwner, AppleFeatureAccess.allowed else { throw URLError(.badServerResponse) }
            try Task.checkCancellation()
            try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
            let ext = url.pathExtension.isEmpty ? "mp4" : url.pathExtension
            let file = directory.appendingPathComponent(UUID().uuidString).appendingPathExtension(ext)
            try FileManager.default.moveItem(at: temporary, to: file)
            savedFile = file
            try await repo.markCompleted(id: row.id, filePath: file.path)
            if !Task.isCancelled && owner == expectedOwner { savedFile = nil }
        } catch {
            if owner == expectedOwner && !Task.isCancelled {
                try? await repo.updateProgress(id: row.id, downloadedBytes: 0, status: .failed)
            }
        }
        guard !Task.isCancelled else { return }
        transfers[row.id] = nil
        await refresh()
    }
    #endif
}

#if os(tvOS)
struct TVSportsDownloads: View {
    @ObservedObject private var downloads = AppleReplayDownloads.shared
    @ObservedObject private var family = AppleFamilyStore.shared
    @Environment(\.dismiss) private var dismiss
    @State private var playback: WebReplayPlayback?
    @State private var failure: String?
    @State private var removing: Download?
    @State private var showAccess = false

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 26) {
                HStack { Text("Downloads").font(AppleTypography.largeTitle); Spacer(); Button("Done") { dismiss() } }
                Text("Sports").font(AppleTypography.title2)
                Text("Apple TV can clear downloaded replays when it needs space. Keep Torve open while downloading.")
                    .font(AppleTypography.callout).foregroundStyle(.secondary)
                if downloads.rows.isEmpty { Text("Choose Download on a sports replay to watch it here.") }
                ForEach(downloads.rows, id: \.id) { row in
                    HStack(spacing: 28) {
                        Text(row.title).font(AppleTypography.headline)
                        Spacer()
                        if downloads.localFile(row) != nil {
                            Button { play(row) } label: { Label("Play offline", systemImage: "play.fill") }
                        } else if downloads.active(row) {
                            ProgressView("Downloading…")
                        } else {
                            Text("Unavailable. Remove and download again.").font(AppleTypography.callout)
                        }
                        Button(downloads.active(row) ? "Cancel" : "Remove") { removing = row }
                    }.padding(24).background(AppleAccessTheme.surface, in: RoundedRectangle(cornerRadius: 22))
                }
                if let failure { AppleUIText(failure).foregroundStyle(.secondary) }
            }.padding(TVLayout.pageInset)
        }.applePersonalBackground()
            .task(id: family.state.access) { removing = nil; playback = nil; await downloads.refresh() }
            .onExitCommand { dismiss() }
            .confirmationDialog("Remove this download?", isPresented: Binding(get: { removing != nil }, set: { if !$0 { removing = nil } }), presenting: removing) { row in
                Button("Remove", role: .destructive) {
                    Task { do { try await downloads.remove(row) } catch { failure = "Could not remove the download." } }
                }
            }
            .fullScreenCover(item: $playback, onDismiss: { TVPlaybackSession.shared.presentationDidDismiss() }) { value in
                ApplePlayerView(url: value.url, title: value.title, token: value.token)
            }
            .sheet(isPresented: $showAccess) { ApplePremiumFeature(.playback) { Color.clear.onAppear { showAccess = false } } }
            .tvRetainedPlayback()
    }

    private func play(_ row: Download) {
        guard AppleFeatureAccess.allowed else { showAccess = true; return }
        let owner = AppleViewModels.shared.nativeFeatures().owner()
        Task {
            failure = nil
            await downloads.refresh()
            guard let current = downloads.rows.first(where: { $0.id == row.id }), let file = downloads.localFile(current),
                  let token = try? await AppleViewModels.shared.playback().beginOffline(download: current),
                  owner == AppleViewModels.shared.nativeFeatures().owner() else { failure = "This download is unavailable."; return }
            playback = WebReplayPlayback(url: file.absoluteString, title: current.title, token: token)
        }
    }
}
#endif
