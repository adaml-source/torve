import SwiftUI
import UniformTypeIdentifiers

struct ShareSheet: UIViewControllerRepresentable {
    let activityItems: [Any]

    func makeUIViewController(context: Context) -> UIActivityViewController {
        UIActivityViewController(activityItems: activityItems, applicationActivities: nil)
    }

    func updateUIViewController(_ uiViewController: UIActivityViewController, context: Context) {}
}

struct BackupSyncScreen: View {
    @StateObject private var wrapper = SettingsViewModelWrapper()
    @ObservedObject private var access = StoreKitManager.shared
    @State private var showSubscription = false
    @State private var showExportSheet = false
    @State private var showImportPicker = false
    @State private var exportURL: URL? = nil

    var body: some View {
        List {
            Section { AppleCloudBackupPanel() }
            Section {
                NavigationLink(value: Route.account) {
                    Label("Torve account sync", systemImage: "person.crop.circle.badge.checkmark")
                }
            } footer: {
                Text("Manage your Torve account and sync status.")
            }

            Section {
                Button {
                    exportBackup()
                } label: {
                    HStack {
                        Label("Export Backup", systemImage: "square.and.arrow.up")
                        Spacer()
                        if wrapper.state.isSyncing {
                            ProgressView()
                        }
                    }
                }
                .disabled(wrapper.state.isSyncing)

                Button {
                    if access.hasAccess { showImportPicker = true }
                    else { showSubscription = true }
                } label: {
                    Label("Import Backup", systemImage: "square.and.arrow.down")
                }
                .disabled(wrapper.state.isSyncing)
            } header: {
                Text("Manual Backup")
            } footer: {
                Text("Exporting and importing backups requires Torve Premium. Export approved preferences and watch progress. Connections, extension URLs, channel playlists and favorites, credentials and artwork URLs are excluded. Cloud backup also includes profiles, watchlists and history.")
            }

            if let lastSync = wrapper.state.lastSyncTime?.int64Value {
                Section {
                    HStack {
                        Image(systemName: "clock")
                            .foregroundColor(.secondary)
                        AppleUIText("Last sync: \(formattedDate(from: lastSync))")
                            .font(.caption)
                            .foregroundColor(.secondary)
                    }
                }
            }

            if let error = wrapper.state.syncError {
                Section {
                    HStack {
                        Image(systemName: "exclamationmark.triangle.fill")
                            .foregroundColor(SVColor.error)
                        AppleUIText(error)
                            .font(.caption)
                            .foregroundColor(SVColor.error)
                    }
                }
            }

            if let success = wrapper.state.syncSuccess {
                Section {
                    HStack {
                        Image(systemName: "checkmark.circle.fill")
                            .foregroundColor(SVColor.emerald)
                        AppleUIText(success)
                            .font(.caption)
                            .foregroundColor(SVColor.emerald)
                    }
                }
            }
        }
        .localizedNavigationTitle("Backup & Sync")
        .appleSubscriptionPresentation(isPresented: $showSubscription)
        .onChange(of: access.hasAccess) { _, allowed in
            if !allowed { showExportSheet = false; showImportPicker = false }
        }
        .sheet(isPresented: $showExportSheet) {
            if let url = exportURL {
                ShareSheet(activityItems: [url])
            }
        }
        .fileImporter(
            isPresented: $showImportPicker,
            allowedContentTypes: [UTType.json, UTType.data],
            allowsMultipleSelection: false
        ) { result in
            switch result {
            case .success(let urls):
                guard let url = urls.first else { return }
                importBackup(from: url)
            case .failure:
                // fileImporter cancelled or errored; syncError will surface from VM if needed
                break
            }
        }
    }

    private func exportBackup() {
        guard access.hasAccess else { showSubscription = true; return }
        let owner = access.accountID
        wrapper.viewModel.exportBackup { jsonStr in
            DispatchQueue.main.async {
            guard access.hasAccess, access.accountID == owner else { return }
            let tempURL = FileManager.default.temporaryDirectory
                .appendingPathComponent("torve_backup.json")
            do {
                try jsonStr.write(to: tempURL, atomically: true, encoding: .utf8)
                exportURL = tempURL
                showExportSheet = true
            } catch {
                // Write failure is unlikely for temp dir; VM already cleared isSyncing
            }
            }
        }
    }

    private func importBackup(from url: URL) {
        guard access.hasAccess else { showSubscription = true; return }
        guard url.startAccessingSecurityScopedResource() else { return }
        defer { url.stopAccessingSecurityScopedResource() }

        do {
            let jsonStr = try String(contentsOf: url, encoding: .utf8)
            wrapper.viewModel.importBackup(jsonStr: jsonStr)
        } catch {
            // File read failed; the VM won't be notified so nothing else to do
        }
    }

    private func formattedDate(from epochMillis: Int64) -> String {
        let date = Date(timeIntervalSince1970: TimeInterval(epochMillis) / 1000.0)
        let formatter = DateFormatter()
        formatter.dateStyle = .medium
        formatter.timeStyle = .short
        return formatter.string(from: date)
    }
}
