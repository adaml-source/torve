import SwiftUI
import shared

struct AccountScreen: View {
    @Environment(AppRouter.self) private var router
    @StateObject private var wrapper = SettingsViewModelWrapper()
    @ObservedObject private var accountSync = AppleAccountSyncStore.shared
    @ObservedObject private var api = TorveAPIClient.shared

    @State private var email: String = ""
    @State private var signOutInFlight = false
    @State private var signOutError: String?
    @State private var showDeleteConfirmation = false
    @State private var deletionError: String?
    @State private var deletionInFlight = false
    @State private var exportInFlight = false
    @State private var exportFileURL: URL?
    @State private var showExportShare = false
    @State private var exportError: String?
    @State private var accountRefreshInFlight = false
    @State private var accountRefreshMessage: String?
    @State private var accountRefreshError: String?

    var body: some View {
        List {
            profileSection
            syncStatusSection
            connectedServicesSection
            dataRightsSection
            dangerZoneSection
        }
        .localizedNavigationTitle("Account & Sync")
        .alert("Could not sign out", isPresented: .constant(signOutError != nil)) {
            Button("OK") { signOutError = nil }
        } message: {
            Text(signOutError ?? "")
        }
        .confirmationDialog(
            "Delete Account",
            isPresented: $showDeleteConfirmation,
            titleVisibility: .visible
        ) {
            Button("Delete Everything", role: .destructive) {
                Task { await performDeleteAccount() }
            }
            Button("Cancel", role: .cancel) {}
        } message: {
            Text("This will permanently delete all your data, disconnect all services, and remove your account. This action cannot be undone.")
        }
        .alert("Could not delete account", isPresented: .constant(deletionError != nil)) {
            Button("OK") { deletionError = nil }
        } message: {
            Text(deletionError ?? "")
        }
        .alert("Could not export data", isPresented: .constant(exportError != nil)) {
            Button("OK") { exportError = nil }
        } message: {
            Text(exportError ?? "")
        }
        .sheet(isPresented: $showExportShare) {
            if let url = exportFileURL {
                ShareSheet(activityItems: [url])
            }
        }
    }

    @MainActor private func performSignOut() async {
        guard !signOutInFlight else { return }
        signOutInFlight = true
        defer { signOutInFlight = false }
        do {
            try await api.logout()
            router.resetForSignOut()
        } catch {
            signOutError = "Could not finish signing out. Please try again."
        }
    }

    private func performDeleteAccount() async {
        deletionInFlight = true
        defer { deletionInFlight = false }
        do {
            try await api.deleteAccount()
            // On success, AuthClient state is already cleared. Navigation
            // back to login is the responsibility of the parent observing
            // TorveAPIClient.shared.isLoggedIn.
        } catch APIError.unauthorized {
            // Token already expired — treat as success since the user
            // can no longer authenticate anyway.
        } catch {
            deletionError = error.localizedDescription
        }
    }

    private func performExport() async {
        exportInFlight = true
        defer { exportInFlight = false }
        do {
            let data = try await api.exportData()
            // Write to a temp file so iOS can hand it to the share sheet.
            let fname = "torve-export-\(Int(Date().timeIntervalSince1970)).json"
            let url = FileManager.default.temporaryDirectory.appendingPathComponent(fname)
            try data.write(to: url)
            exportFileURL = url
            showExportShare = true
        } catch {
            exportError = error.localizedDescription
        }
    }

    @MainActor private func refreshAccountData() async {
        guard !accountRefreshInFlight else { return }
        accountRefreshInFlight = true
        accountRefreshError = nil
        accountRefreshMessage = nil
        defer { accountRefreshInFlight = false }
        do {
            let result = try await AppleViewModels.shared.accountSession()
                .refreshAccountDataAfterCredentialTransfer(initialMessage: "Refreshing account data…")
            wrapper.viewModel.refreshSettings()
            if result.isReady && result.issues.isEmpty {
                accountRefreshMessage = "Account data refreshed."
            } else {
                accountRefreshError = result.error ?? result.issues.joined(separator: "\n")
                if accountRefreshError?.isEmpty != false { accountRefreshError = "Could not refresh account data. Try again." }
            }
        } catch {
            accountRefreshError = "Could not refresh account data. Check your connection and try again."
        }
    }

    // MARK: - Profile

    private var profileSection: some View {
        Section("Profile") {
            HStack(spacing: 16) {
                Image(systemName: "person.crop.circle.fill")
                    .font(.system(size: 48))
                    .foregroundColor(SVColor.amber)

                VStack(alignment: .leading, spacing: 4) {
                    if let account = api.userEmail {
                        Text(account)
                            .fontWeight(.semibold)
                    } else {
                        Text("Not signed in")
                            .fontWeight(.semibold)
                    }
                    Text("Torve Account")
                        .font(.caption)
                        .foregroundColor(.secondary)
                }
            }
            .padding(.vertical, 4)
            if api.isLoggedIn {
                Button {
                    Task { await performSignOut() }
                } label: {
                    HStack {
                        AppleUILabel(signOutInFlight ? "Signing out…" : "Sign out", systemImage: "rectangle.portrait.and.arrow.right")
                        if signOutInFlight { Spacer(); ProgressView() }
                    }
                }
                .disabled(signOutInFlight || deletionInFlight || exportInFlight || accountRefreshInFlight)
                .accessibilityIdentifier("account.signOut")
                Text("Signs out on this device. Your Torve account and synced data are kept.")
                    .font(.footnote).foregroundStyle(.secondary)
            } else {
                Button {
                    router.navigate(to: .login)
                } label: {
                    Label("Sign in to Torve", systemImage: "person.crop.circle.badge.checkmark")
                }
                .accessibilityIdentifier("account.signIn")
            }
        }
    }

    // MARK: - Sync Status

    private var syncStatusSection: some View {
        Section("Sync") {
            if accountSync.isRunning || accountSync.needsAttention {
                VStack(alignment: .leading, spacing: 10) {
                    HStack(spacing: 10) {
                        if accountSync.isRunning { ProgressView() }
                        else { Image(systemName: "exclamationmark.circle").foregroundStyle(.orange) }
                        AppleUIText(accountSync.progress.message).font(.headline)
                    }
                    ForEach(accountSync.progress.issues, id: \.self) { issue in
                        Text(issue).font(.callout).foregroundStyle(.secondary)
                    }
                    if accountSync.needsAttention {
                        Button("Retry account restore") { accountSync.retry() }
                    }
                }.padding(.vertical, 6).accessibilityIdentifier("account.restoreStatus")
            }
            if wrapper.state.isSyncing || accountRefreshInFlight {
                HStack {
                    ProgressView()
                    Text("Syncing...")
                        .foregroundColor(.secondary)
                        .padding(.leading, 8)
                }
            }

            Button {
                Task { await refreshAccountData() }
            } label: {
                Label("Sync Now", systemImage: "arrow.triangle.2.circlepath")
            }
            .disabled(!api.isLoggedIn || wrapper.state.isSyncing || accountRefreshInFlight || accountSync.isRunning)

            if let lastSync = wrapper.state.lastSyncTime {
                HStack {
                    Text("Last Sync")
                    Spacer()
                    Text(formatTimestamp(lastSync.int64Value))
                        .foregroundColor(.secondary)
                }
            }

            if let error = wrapper.state.syncError {
                AppleUILabel(error, systemImage: "exclamationmark.triangle.fill")
                    .foregroundColor(SVColor.error)
            }

            if let success = wrapper.state.syncSuccess {
                Label(success, systemImage: "checkmark.circle.fill")
                    .foregroundColor(SVColor.emerald)
            }
            if let accountRefreshError {
                Label(accountRefreshError, systemImage: "exclamationmark.circle").foregroundStyle(SVColor.error)
            }
            if let accountRefreshMessage {
                Label(accountRefreshMessage, systemImage: "checkmark.circle").foregroundStyle(SVColor.emerald)
            }
        }
    }

    // MARK: - Connected Services

    private var connectedServicesSection: some View {
        Section("Connected Services") {
            serviceRow("Debrid", connected: wrapper.state.debridConnected, detail: wrapper.state.debridUser?.username)
            serviceRow("Trakt", connected: wrapper.state.traktConnected, detail: wrapper.state.traktUser?.username)
            serviceRow("SIMKL", connected: wrapper.state.simklConnected, detail: wrapper.state.simklUser?.username)
            serviceRow("Plex", connected: wrapper.state.plexConnected, detail: nil)
        }
    }

    private func serviceRow(_ name: String, connected: Bool, detail: String?) -> some View {
        HStack {
            Text(name)
            Spacer()
            if connected {
                if let detail = detail {
                    Text(detail)
                        .font(.caption)
                        .foregroundColor(.secondary)
                }
                Image(systemName: "checkmark.circle.fill")
                    .foregroundColor(SVColor.emerald)
            } else {
                Text("Not connected")
                    .font(.caption)
                    .foregroundColor(.secondary)
            }
        }
    }

    // MARK: - Data Rights (Prompt 12 hardening)

    private var dataRightsSection: some View {
        Section("Your data") {
            Button {
                Task { await performExport() }
            } label: {
                if exportInFlight {
                    HStack {
                        ProgressView()
                        Text("Exporting…")
                            .padding(.leading, 8)
                    }
                } else {
                    Label("Export my data", systemImage: "square.and.arrow.down")
                }
            }
            .disabled(exportInFlight || !api.isLoggedIn)

            Link(
                destination: URL(string: "https://torve.app/privacy.html")!
            ) {
                Label("Privacy Policy", systemImage: "lock.shield")
            }
            Link(
                destination: URL(string: "https://torve.app/terms.html")!
            ) {
                Label("Terms of Service", systemImage: "doc.text")
            }
            Link(
                destination: URL(string: "mailto:support@torve.app")!
            ) {
                Label("Contact support", systemImage: "envelope")
            }
        }
    }

    // MARK: - Danger Zone

    private var dangerZoneSection: some View {
        Section {
            Button(role: .destructive) {
                showDeleteConfirmation = true
            } label: {
                if deletionInFlight {
                    HStack {
                        ProgressView()
                        Text("Deleting account…")
                            .padding(.leading, 8)
                    }
                } else {
                    Text("Delete account")
                }
            }
            .disabled(deletionInFlight || signOutInFlight || !api.isLoggedIn)
        } header: {
            Text("Account deletion")
        } footer: {
            Text("Permanently removes your Torve account and all associated data on our servers. This action cannot be undone.")
        }
    }

    // MARK: - Helpers

    private func formatTimestamp(_ millis: Int64) -> String {
        let date = Date(timeIntervalSince1970: TimeInterval(millis) / 1000.0)
        let formatter = RelativeDateTimeFormatter()
        formatter.unitsStyle = .abbreviated
        return formatter.localizedString(for: date, relativeTo: Date())
    }
}
