import SwiftUI
import UniformTypeIdentifiers
import shared

/// This view only manages the current profile's catalogue. The system Files
/// browser handles other files in a folder the user picked.
struct DownloadFolderButton: View {
    var compact = false
    @State private var show = false

    var body: some View {
        Button { show = true } label: {
            if compact {
                Image(systemName: "folder").frame(width: 44, height: 44).contentShape(Rectangle())
            } else {
                Label("Download folder", systemImage: "folder")
            }
        }
        .accessibilityLabel("Download folder")
        .accessibilityIdentifier("downloads.manageFolder")
        .sheet(isPresented: $show) { DownloadFolderView() }
    }
}

private struct DownloadFolderView: View {
    @Environment(\.dismiss) private var dismiss
    @Environment(\.scenePhase) private var phase
    @StateObject private var wrapper = DownloadViewModelWrapper()
    @State private var owner = AppleViewModels.shared.nativeFeatures().owner()
    @State private var folder: DownloadFolder?
    @State private var picking = false
    @State private var browser: FolderBrowser?
    @State private var deleting: Download?
    @State private var exporting: String?
    @State private var problem = false

    private func folderLabel(_ name: String) -> String {
        guard name == "File Provider Storage" else { return name }
        return UIDevice.current.userInterfaceIdiom == .pad ? String(localized: "On My iPad") : String(localized: "On My iPhone")
    }

    var body: some View {
        NavigationStack {
            List {
                Section {
                    Label(folder.map { folderLabel($0.name) } ?? String(localized: "Torve storage"), systemImage: folder == nil ? "iphone" : "folder.fill")
                        .font(.headline)
                    Button { picking = true } label: { Label("Choose folder", systemImage: "folder.badge.plus") }
                        .accessibilityIdentifier("downloads.chooseFolder")
                    if let folder {
                        Button {
                            do { browser = try FolderBrowser(grant: folder.access()) }
                            catch { problem = true }
                        } label: { Label("Open download folder", systemImage: "folder") }
                        .accessibilityIdentifier("downloads.openFolder")
                        Button("Use Torve storage") { select(nil) }
                    }
                } header: {
                    Text("Save new downloads to")
                } footer: {
                    Text("Existing downloads stay where they are. HLS videos stay in Torve. Files in a shared or cloud folder may be visible to others.")
                }
                Section("Manage downloads") {
                    if wrapper.state.isLoading && wrapper.state.downloads.isEmpty { ProgressView() }
                    else if wrapper.state.downloads.isEmpty { Text("No Downloads").foregroundStyle(.secondary) }
                    ForEach(wrapper.state.downloads, id: \.id) { item in
                        HStack(spacing: 12) {
                            VStack(alignment: .leading, spacing: 4) {
                                Text(item.offlineName).font(.body).lineLimit(2)
                                HStack {
                                    if item.status == .completed && item.offlineFile == nil {
                                        Text("File unavailable").foregroundStyle(SVColor.error)
                                    } else if let name = IOSDownloadService.shared.folderName(id: item.id, owner: owner) {
                                        Text(folderLabel(name))
                                    } else { Text("Torve storage") }
                                    if let size = item.fileSizeBytes?.int64Value {
                                        Text(ByteCountFormatter.string(fromByteCount: size, countStyle: .file))
                                    }
                                }.font(.caption).foregroundStyle(.secondary)
                            }
                            Spacer()
                            Menu {
                                if item.canSaveToFiles {
                                    Button { exporting = item.id } label: { Label("Save to Files", systemImage: "square.and.arrow.up") }
                                }
                                if item.status == .completed && item.offlineFile == nil {
                                    Button("Download again") { wrapper.resumeDownload(item.id) }
                                }
                                Button("Delete download", role: .destructive) { deleting = item }
                            } label: {
                                Image(systemName: "ellipsis.circle").frame(width: 44, height: 44)
                            }.accessibilityLabel("Manage download")
                        }
                    }
                }
            }
            .navigationTitle("Download folder")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar { ToolbarItem(placement: .confirmationAction) { Button("Done") { dismiss() } } }
            .onAppear { reload() }
            .onChange(of: phase) { _, value in if value == .active { reload() } }
            .onReceive(NotificationCenter.default.publisher(for: .torveDownloadsChanged)) { _ in reload() }
            .fileImporter(isPresented: $picking, allowedContentTypes: [.folder]) { result in
                do { select(try DownloadFolder(picked: result.get())) } catch { problem = true }
            }
            .sheet(item: $browser, onDismiss: reload) { FolderPicker(grant: $0.grant) }
            .offlineDownloadExporter($exporting)
            .alert("Folder unavailable", isPresented: $problem) {
                Button("OK", role: .cancel) {}
            } message: { Text("Reconnect the drive or choose a writable folder in Files.") }
            .confirmationDialog("Delete downloaded content?", isPresented: Binding(get: { deleting != nil }, set: { if !$0 { deleting = nil } }), presenting: deleting) { item in
                Button("Delete download", role: .destructive) { wrapper.deleteDownload(item.id) }
            } message: { item in Text(item.offlineName) }
        }
    }

    private func select(_ value: DownloadFolder?) {
        guard owner == AppleViewModels.shared.nativeFeatures().owner() else { dismiss(); return }
        do {
            try DownloadFolder.select(value, owner: owner)
            folder = value
            NotificationCenter.default.post(name: .torveDownloadsChanged, object: nil)
        } catch { problem = true }
    }
    private func reload() {
        guard owner == AppleViewModels.shared.nativeFeatures().owner() else { dismiss(); return }
        folder = DownloadFolder.selected(owner: owner)
        wrapper.loadDownloads()
        AppleOfflineDownloads.shared.refresh()
    }
}

private struct FolderBrowser: Identifiable {
    let id = UUID()
    let grant: FolderAccess
}

private struct FolderPicker: UIViewControllerRepresentable {
    let grant: FolderAccess
    func makeUIViewController(context: Context) -> UIDocumentPickerViewController {
        let picker = UIDocumentPickerViewController(forOpeningContentTypes: [.item], asCopy: false)
        picker.directoryURL = grant.url
        return picker
    }
    func updateUIViewController(_ controller: UIDocumentPickerViewController, context: Context) {}
}
