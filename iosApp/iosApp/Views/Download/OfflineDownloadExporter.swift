import SwiftUI
import UIKit
import shared

extension Download {
    var offlineFile: OfflineFile? {
        guard status == .completed, let path = filePath,
              let file = IOSDownloadService.shared.file(path, id: id), file.readable else { return nil }
        return file
    }
    var offlineName: String {
        let forbidden = CharacterSet(charactersIn: "/\\:").union(.controlCharacters)
        let clean = title.components(separatedBy: forbidden).joined(separator: "-")
            .trimmingCharacters(in: .whitespacesAndNewlines.union(CharacterSet(charactersIn: ".")))
        var name = clean.isEmpty ? "Video" : String(decoding: clean.utf8.prefix(160), as: UTF8.self)
        if let season = seasonNumber?.int32Value, let episode = episodeNumber?.int32Value {
            name += String(format: " S%02dE%02d", season, episode)
        } else if let episode = episodeNumber?.int32Value {
            name += String(format: " E%02d", episode)
        }
        return name
    }
    fileprivate var exportableFile: OfflineFile? {
        guard let file = offlineFile, OfflineFile.mediaExtensions.contains(file.url.pathExtension.lowercased()) else { return nil }
        return file
    }
    var canSaveToFiles: Bool { exportableFile != nil }
}

extension View {
    func offlineDownloadExporter(_ downloadID: Binding<String?>) -> some View {
        modifier(OfflineDownloadExporter(downloadID: downloadID))
    }
}

/// Share a staged export of a completed download. Other players cannot read
/// Torve's private file URLs, and playback URLs may include credentials.
struct OpenOfflineVideo: View {
    let url: URL
    let pause: () -> Void
    @State private var availableID: String?
    @State private var exportID: String?

    var body: some View {
        VStack(spacing: 0) {
            if let availableID {
                Button {
                    pause()
                    exportID = availableID
                } label: {
                    AppleUILabel("Open in another app", systemImage: "square.and.arrow.up")
                }.accessibilityIdentifier("player.openExternal")
            }
        }
        .task(id: url) {
            availableID = nil
            let owner = AppleViewModels.shared.nativeFeatures().owner()
            let downloads = try? await AppleViewModels.shared.completedOfflineDownloads()
            guard !Task.isCancelled, owner == AppleViewModels.shared.nativeFeatures().owner() else { return }
            availableID = downloads?.first { $0.exportableFile?.url.standardizedFileURL == url.standardizedFileURL }?.id
        }
        .modifier(OfflineDownloadExporter(downloadID: $exportID, openExternally: true))
    }
}

private struct OfflineDownloadExporter: ViewModifier {
    @Binding var downloadID: String?
    var openExternally = false
    @State private var stagedFile: StagedOfflineVideo?
    @State private var exportFailed = false

    func body(content: Content) -> some View {
        content
            .task(id: downloadID) {
                guard let id = downloadID else { return }
                do {
                    let file = try await prepareExport(id)
                    try Task.checkCancellation()
                    stagedFile = file
                } catch is CancellationError {
                    return
                } catch {
                    guard !Task.isCancelled else { return }
                    downloadID = nil
                    exportFailed = true
                }
            }
            .sheet(item: $stagedFile, onDismiss: { downloadID = nil }) { file in
                if openExternally {
                    OfflineVideoActivity(url: file.url) { stagedFile = nil }
                } else {
                    OfflineVideoDestinationPicker(url: file.url) { stagedFile = nil }
                }
            }
            .alert("Could not save download", isPresented: $exportFailed) {
                Button("OK", role: .cancel) {}
            } message: {
                Text("Check that the download is still available and that your iPhone has enough space.")
            }
    }

    @MainActor private func prepareExport(_ id: String) async throws -> StagedOfflineVideo {
        let features = AppleViewModels.shared.nativeFeatures()
        let owner = features.owner()
        let catalogue = KoinViewModelFactory.downloadCatalogueViewModel()
        defer { catalogue.clear() }
        let download = try await catalogue.downloadForPlayback(id: id)
        guard owner == features.owner(), let source = download.exportableFile else {
            throw CocoaError(.fileReadNoSuchFile)
        }
        try Task.checkCancellation()

        let filename = download.offlineName
        let file = try await Task.detached(priority: .userInitiated) {
            try StagedOfflineVideo(source: source, name: filename)
        }.value
        guard owner == features.owner() else { throw CocoaError(.fileReadNoSuchFile) }
        return file
    }
}

private struct OfflineVideoActivity: UIViewControllerRepresentable {
    let url: URL
    let close: () -> Void
    func makeUIViewController(context: Context) -> UIActivityViewController {
        let controller = UIActivityViewController(activityItems: [url], applicationActivities: nil)
        controller.completionWithItemsHandler = { _, _, _, _ in close() }
        return controller
    }
    func updateUIViewController(_ controller: UIActivityViewController, context: Context) {}
}

private final class StagedOfflineVideo: Identifiable, Sendable {
    let url: URL
    private let directory: URL

    init(source file: OfflineFile, name: String) throws {
        defer { withExtendedLifetime(file) {} }
        let files = FileManager.default
        let source = file.url
        let original = source.resolvingSymlinksInPath()
        guard file.readable, OfflineFile.mediaExtensions.contains(source.pathExtension.lowercased()) else {
            throw CocoaError(.fileReadNoSuchFile)
        }

        directory = files.temporaryDirectory.appendingPathComponent("TorveExport-\(UUID())", isDirectory: true)
        let destination = directory.appendingPathComponent(name)
        url = source.pathExtension.isEmpty ? destination : destination.appendingPathExtension(source.pathExtension)
        try files.createDirectory(at: directory, withIntermediateDirectories: false)
        do {
            do { try files.linkItem(at: original, to: url) }
            catch { try files.copyItem(at: original, to: url) }
        } catch {
            try? files.removeItem(at: directory)
            throw error
        }
    }

    deinit { try? FileManager.default.removeItem(at: directory) }
}

private struct OfflineVideoDestinationPicker: UIViewControllerRepresentable {
    let url: URL
    let onClose: () -> Void

    func makeCoordinator() -> Coordinator { Coordinator(onClose: onClose) }

    func makeUIViewController(context: Context) -> UIDocumentPickerViewController {
        let picker = UIDocumentPickerViewController(forExporting: [url], asCopy: true)
        picker.delegate = context.coordinator
        return picker
    }

    func updateUIViewController(_ controller: UIDocumentPickerViewController, context: Context) {}

    final class Coordinator: NSObject, UIDocumentPickerDelegate {
        let onClose: () -> Void
        init(onClose: @escaping () -> Void) { self.onClose = onClose }
        func documentPicker(_ controller: UIDocumentPickerViewController, didPickDocumentsAt urls: [URL]) { onClose() }
        func documentPickerWasCancelled(_ controller: UIDocumentPickerViewController) { onClose() }
    }
}
