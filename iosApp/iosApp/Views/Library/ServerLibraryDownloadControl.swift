import SwiftUI
import Combine
import CryptoKit
import shared

/// One transfer observer and confirmation sheet per phone detail page, including its episode rows.
@MainActor final class ServerLibraryDownloadStore: ObservableObject {
    @Published private(set) var records: [Download] = []
    @Published var plan: ServerDownloadPlan?
    @Published private(set) var missing: [Download] = []
    @Published private(set) var preparingID: String?
    @Published private(set) var queuing = false
    @Published var failure: String?
    private let transfers = DownloadViewModelWrapper()
    private var collector: AnyCancellable?
    private var artworkScope = ""
    var busy: Bool { preparingID != nil || queuing }
    var hasActive: Bool { records.contains { $0.status == .pending || $0.status == .downloading } }
    var size: ServerDownloadSize { ServerDownloads.shared.size(downloads: missing) }
    var availableBytes: Int64? {
        try? FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask)[0]
            .resourceValues(forKeys: [.volumeAvailableCapacityForImportantUsageKey]).volumeAvailableCapacityForImportantUsage
    }
    var insufficientSpace: Bool {
        guard let total = size.totalBytes?.int64Value, let available = availableBytes else { return false }
        return total > available
    }
    init() { collector = transfers.$state.sink { [weak self] in self?.records = $0.downloads } }
    func refresh() { transfers.loadDownloads() }
    func matching(_ entry: ServerLibraryEntry, provider: String, server: String) -> [Download] {
        let id = ServerDownloads.shared.mediaId(provider: provider, server: server, entry: entry)
        return records.filter { $0.mediaId == id &&
            (entry.type != "season" && entry.type != "episode" || $0.seasonNumber?.intValue == (entry.type == "season" ? entry.index?.intValue : entry.seasonNumber?.intValue)) &&
            (entry.type != "episode" || $0.episodeNumber?.intValue == entry.index?.intValue) }
    }
    func prepare(_ selected: ServerLibraryEntry, provider: String, server: String, scope: String) {
        guard !busy else { return }
        preparingID = selected.id; failure = nil; artworkScope = scope
        Task { @MainActor in
            defer { preparingID = nil }
            let owner = AppleViewModels.shared.nativeFeatures().owner()
            do {
                let existing = try await AppleViewModels.shared.downloads().getAllDownloads()
                let service = AppleViewModels.shared.resolve(name: "ServerLibrary") as! ServerLibrary
                let result = try await service.downloadPlan(provider: provider, serverUrl: server, entry: selected, existingDownloads: existing)
                guard !Task.isCancelled, owner == AppleViewModels.shared.nativeFeatures().owner() else { return }
                guard !result.downloads.isEmpty else { failure = "No files are available to download from this server."; return }
                missing = result.missing(existing: existing); plan = result
            } catch { failure = "Could not prepare downloads. Check your media server connection and try again." }
        }
    }
    func enqueue() {
        guard let plan, !queuing, !insufficientSpace else { return }
        queuing = true; failure = nil
        Task { @MainActor in
            defer { queuing = false; refresh() }
            let owner = AppleViewModels.shared.nativeFeatures().owner(), repo = AppleViewModels.shared.downloads()
            do {
                let poster = await offlinePoster(plan, owner: owner)
                let existing = try await repo.getAllDownloads()
                for download in plan.missing(existing: existing) {
                    guard !Task.isCancelled, owner == AppleViewModels.shared.nativeFeatures().owner() else { return }
                    let saved = try await AppleViewModels.shared.enqueueOfflineDownload(
                        download: ServerDownloadCopies.shared.withPoster(download: download, poster: poster))
                    guard owner == AppleViewModels.shared.nativeFeatures().owner() else { return }
                    AppleDownloadController.shared.start(saved.id)
                }
                self.plan = nil
            } catch { failure = "Some downloads could not be added. Try again; saved and queued videos will be skipped." }
        }
    }
    private func offlinePoster(_ plan: ServerDownloadPlan, owner: String) async -> String? {
        guard let poster = plan.poster,
              let bitmap = try? await PlexLibraryImages.shared.image(poster, address: poster.url, key: artworkScope + "|" + poster.url),
              let data = bitmap.jpegData(compressionQuality: 0.88), owner == AppleViewModels.shared.nativeFeatures().owner() else { return nil }
        let directory = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask)[0].appendingPathComponent("OfflineArtwork", isDirectory: true)
        let name = SHA256.hash(data: Data((owner + (plan.downloads.first?.mediaId ?? plan.title)).utf8)).map { String(format: "%02x", $0) }.joined()
        let url = directory.appendingPathComponent(name + ".jpg")
        do {
            try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
            try data.write(to: url, options: [.atomic, .completeFileProtectionUntilFirstUserAuthentication])
            return url.absoluteString
        } catch { return nil }
    }
}

struct ServerLibraryDownloadControl: View {
    let entry: ServerLibraryEntry
    let provider: String
    let server: String
    let connectionID: String
    @ObservedObject var store: ServerLibraryDownloadStore
    var episodeRow = false
    private var matching: [Download] { store.matching(entry, provider: provider, server: server) }
    private var single: Bool { entry.type == "movie" || entry.type == "episode" }
    private var saved: Bool { single && matching.contains { $0.status != .failed } }
    private var completed: Bool { single && matching.contains { $0.status == .completed } }
    private var identifier: String { episodeRow ? "library.server.episode.download.\(entry.id)" : "library.server.download" }
    private var description: String { completed ? "Downloaded" : saved ? "In Downloads" : episodeRow ? "Download \(entry.title)" : "Download" }
    private var status: String {
        if completed { return "Available offline" }
        let count = matching.filter { $0.status == .completed }.count
        return count > 0 ? "\(count) episodes offline" : ""
    }
    var body: some View {
        Group {
            if single {
                Button { prepare(entry) } label: { icon }
                    .disabled(store.busy || saved)
            } else {
                Menu {
                    if let season = entry.seasonEntry() { Button("Download season", systemImage: "square.stack") { prepare(season) } }
                    if let show = entry.showEntry() { Button("Download entire show", systemImage: "tv") { prepare(show) } }
                } label: { icon }.disabled(store.busy)
            }
        }.buttonStyle(.plain).accessibilityIdentifier(identifier).accessibilityLabel(description)
            .accessibilityValue(status)
    }
    private var icon: some View {
        Group {
            if store.preparingID == entry.id || matching.contains(where: { $0.status == .downloading }) {
                ProgressView().tint(SVColor.amber)
            } else {
                Image(systemName: completed ? "checkmark.circle.fill" : matching.contains(where: { $0.status == .paused }) ? "pause.circle" : "arrow.down.to.line")
                    .font(.system(size: episodeRow ? 18 : 21, weight: .medium))
                    .foregroundStyle(completed ? SVColor.emerald : SVColor.amber)
            }
        }.frame(width: episodeRow ? 36 : 50, height: episodeRow ? 44 : 50)
            .background { if !episodeRow { RoundedRectangle(cornerRadius: 14).fill(.white.opacity(0.09)) } }
            .contentShape(Rectangle())
    }
    private func prepare(_ target: ServerLibraryEntry) { store.prepare(target, provider: provider, server: server, scope: connectionID) }
}

struct ServerLibraryDownloadPresentation: ViewModifier {
    @ObservedObject var store: ServerLibraryDownloadStore
    private let timer = Timer.publish(every: 2, on: .main, in: .common).autoconnect()
    func body(content: Content) -> some View {
        content.onAppear { store.refresh() }
            .onReceive(timer) { _ in if store.hasActive { store.refresh() } }
            .sheet(isPresented: Binding(get: { store.plan != nil }, set: { if !$0 && !store.queuing { store.plan = nil } })) {
                ServerLibraryDownloadSheet(store: store)
            }
            .alert("Could not prepare download", isPresented: Binding(get: { store.failure != nil && store.plan == nil }, set: { if !$0 { store.failure = nil } })) {
                Button("OK") { store.failure = nil }
            } message: { AppleUIText(store.failure ?? "") }
    }
}

private struct ServerLibraryDownloadSheet: View {
    @ObservedObject var store: ServerLibraryDownloadStore
    private var formattedSize: String {
        if let bytes = store.size.totalBytes?.int64Value { return format(bytes) }
        return store.size.knownBytes > 0 ? "At least \(format(store.size.knownBytes))" : "Size unavailable"
    }
    var body: some View {
        NavigationStack {
            VStack(alignment: .leading, spacing: 20) {
                ScrollView {
                    VStack(alignment: .leading, spacing: 16) {
                        Text(store.plan?.title ?? "").font(.title2.bold())
                        Text(store.missing.count == 1 ? "1 video to download" : "\(store.missing.count) videos to download").font(.headline)
                        HStack(alignment: .firstTextBaseline) {
                            Text("Download size").foregroundStyle(.secondary)
                            Spacer()
                            Text(formattedSize).font(.title3.weight(.semibold))
                        }.accessibilityElement(children: .combine).accessibilityIdentifier("library.server.download.size")
                        if store.size.unknownFiles > 0 { Text("The server did not report a size for \(store.size.unknownFiles) files.").font(.caption).foregroundStyle(.secondary) }
                        if let plan = store.plan, plan.downloads.count > store.missing.count {
                            Text("\(plan.downloads.count - store.missing.count) already downloaded or queued").foregroundStyle(.secondary).fixedSize(horizontal: false, vertical: true)
                        }
                        Text("Original quality. Only files currently available on your media server are included.").font(.callout).foregroundStyle(.secondary).fixedSize(horizontal: false, vertical: true)
                        if let available = store.availableBytes { Label("\(format(available)) available on this device", systemImage: "internaldrive").font(.callout) }
                        if store.missing.count > 1 {
                            DisclosureGroup("Files") {
                                ForEach(store.missing, id: \.id) { download in
                                    HStack {
                                        Text("S\(download.seasonNumber?.intValue ?? 0) · E\(download.episodeNumber?.intValue ?? 0)")
                                        Spacer()
                                        Text(download.fileSizeBytes.map { format($0.int64Value) } ?? "Size unavailable").foregroundStyle(.secondary)
                                    }.font(.caption).padding(.vertical, 3)
                                }
                            }
                        }
                        if store.insufficientSpace { Text("Not enough free space for this download.").foregroundStyle(SVColor.error) }
                        if let failure = store.failure { AppleUIText(failure).foregroundStyle(SVColor.error) }
                    }.frame(maxWidth: .infinity, alignment: .leading)
                }
                Button(action: store.enqueue) {
                    Label(store.queuing ? "Adding downloads…" : store.missing.isEmpty ? "Everything is in Downloads" : "Download", systemImage: "arrow.down.circle")
                        .frame(maxWidth: .infinity).padding(.vertical, 8)
                }.buttonStyle(.borderedProminent).tint(SVColor.amber).foregroundStyle(.black)
                    .disabled(store.queuing || store.missing.isEmpty || store.insufficientSpace).accessibilityIdentifier("library.server.download.confirm")
            }.padding(24).navigationTitle("Download for offline playback").navigationBarTitleDisplayMode(.inline)
                .toolbar { ToolbarItem(placement: .cancellationAction) { Button("Close") { store.plan = nil }.disabled(store.queuing) } }
        }.presentationDetents([.medium, .large]).interactiveDismissDisabled(store.queuing)
    }
    private func format(_ bytes: Int64) -> String { ByteCountFormatter.string(fromByteCount: bytes, countStyle: .file) }
}
