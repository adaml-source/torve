import SwiftUI
import shared

struct AppleCloudBackup: Codable, Identifiable {
    let id: UUID
    let created_at: String
    let platform: String
    let reason: String
    let byte_count: Int
    let counts: [String: Int]
    var date: Date? { ISO8601DateFormatter().date(from: created_at) ?? Self.fractional.date(from: created_at) }
    var summary: String {
        let profiles = counts["profile", default: 0]
        let saved = counts["watchlist", default: 0]
        return "\(profiles) \(profiles == 1 ? "profile" : "profiles") · \(saved) saved \(saved == 1 ? "title" : "titles") · \(counts["history", default: 0]) watched · \(counts["progress", default: 0]) in progress"
    }
    private static let fractional: ISO8601DateFormatter = {
        let value = ISO8601DateFormatter(); value.formatOptions = [.withInternetDateTime, .withFractionalSeconds]; return value
    }()
}

private struct AppleCloudBackupError: LocalizedError {
    let text: String
    var errorDescription: String? { text }
}

@MainActor final class AppleCloudBackupStore: ObservableObject {
    static let shared = AppleCloudBackupStore()
    @Published private(set) var backups: [AppleCloudBackup] = []
    @Published private(set) var working = false
    @Published private(set) var message: String?
    @Published private(set) var automatic = false
    private var owner: UUID?
    private var generation = 0
    private let session: URLSession
    private init() {
        let config = URLSessionConfiguration.ephemeral
        config.urlCache = nil; config.requestCachePolicy = .reloadIgnoringLocalCacheData
        config.timeoutIntervalForRequest = 30; config.timeoutIntervalForResource = 45
        session = URLSession(configuration: config, delegate: AppleSubscriptionRedirectPolicy(), delegateQueue: nil)
    }
    private func key(_ suffix: String, _ owner: UUID) -> String { "cloud-backup.\(owner.uuidString).\(suffix)" }
    func sessionChanged(owner: UUID?) {
        guard self.owner != owner else { return }
        generation += 1; self.owner = owner; backups = []; working = false; message = nil
        automatic = owner.map { UserDefaults.standard.bool(forKey: key("automatic", $0)) } ?? false
    }
    func setAutomatic(_ enabled: Bool) {
        guard let owner else { return }
        guard !enabled || StoreKitManager.shared.hasAccess else {
            message = "Torve Premium is required to enable automatic backup."; return
        }
        automatic = enabled
        UserDefaults.standard.set(enabled, forKey: key("automatic", owner))
        if enabled { Task { await automaticIfNeeded() } }
    }
    func automaticIfNeeded() async {
        guard let owner, automatic, !working, StoreKitManager.shared.hasAccess else { return }
        let last = UserDefaults.standard.double(forKey: key("last-success", owner))
        guard Date().timeIntervalSince1970 - last >= 86_400 else { return }
        await backUp(reason: "automatic")
    }
    func refresh() async {
        guard let owner, !working else { return }
        let scope = generation; working = true
        defer { if scope == generation { working = false } }
        do {
            let data = try await request(owner: owner)
            let value = try JSONDecoder().decode(BackupList.self, from: data)
            guard scope == generation else { return }
            backups = value.backups; message = nil
        } catch { if scope == generation { message = safeMessage(error) } }
    }
    func backUp(reason: String = "manual") async {
        guard let owner, !working else { return }
        guard StoreKitManager.shared.hasAccess else { message = "Torve Premium is required to save backups."; return }
        let scope = generation; working = true; message = nil
        defer { if scope == generation { working = false } }
        do {
            let created = try await create(owner: owner, reason: reason, scope: scope)
            guard scope == generation else { return }
            backups = ([created] + backups.filter { $0.id != created.id }).prefix(10).map { $0 }
            message = "Backup saved."
        } catch { if scope == generation { message = safeMessage(error) } }
    }
    func restore(_ backup: AppleCloudBackup) async {
        guard let owner, !working else { return }
        guard StoreKitManager.shared.hasAccess else { message = "Torve Premium is required to restore backups."; return }
        let scope = generation; working = true; message = nil
        defer { if scope == generation { working = false } }
        do {
            // Fetch the selected version first. A failed safety snapshot prevents any restore.
            let data = try await request(owner: owner, path: "/\(backup.id.uuidString)")
            guard let envelope = try JSONSerialization.jsonObject(with: data) as? [String: Any],
                  let payload = envelope["payload"] as? [String: Any] else { throw AppleCloudBackupError(text: "This backup could not be opened.") }
            let raw = try JSONSerialization.data(withJSONObject: payload, options: [.sortedKeys])
            let safety = try await create(owner: owner, reason: "pre_restore", scope: scope)
            guard scope == generation else { return }
            try await AppleViewModels.shared.restoreLibraryBackup(payload: String(decoding: raw, as: UTF8.self), expectedAccount: owner.uuidString.lowercased())
            guard scope == generation else { return }
            backups = ([safety] + backups.filter { $0.id != safety.id }).prefix(10).map { $0 }
            message = "Library and preferences restored. Your connections were kept."
        } catch { if scope == generation { message = safeMessage(error) } }
    }
    private func create(owner: UUID, reason: String, scope: Int) async throws -> AppleCloudBackup {
        let raw = try await AppleViewModels.shared.exportLibraryBackup(expectedAccount: owner.uuidString.lowercased())
        guard scope == generation else { throw CancellationError() }
        let payload = try JSONSerialization.jsonObject(with: Data(raw.utf8))
        #if os(tvOS)
        let platform = "tvos"
        #else
        let platform = "ios"
        #endif
        let body = try JSONSerialization.data(withJSONObject: ["request_id": UUID().uuidString,
            "platform": platform, "reason": reason, "payload": payload])
        let data = try await request(owner: owner, method: "POST", body: body)
        let result = try JSONDecoder().decode(AppleCloudBackup.self, from: data)
        guard scope == generation else { throw CancellationError() }
        UserDefaults.standard.set(Date().timeIntervalSince1970, forKey: key("last-success", owner))
        return result
    }
    private struct BackupList: Decodable { let backups: [AppleCloudBackup] }
    private func request(owner: UUID, path: String = "", method: String = "GET", body: Data? = nil) async throws -> Data {
        let auth = AppleViewModels.shared.auth()
        guard self.owner == owner, StoreKitManager.shared.accountID == owner,
              let token = try await auth.getValidAccessTokenForUser(expectedUserId: owner.uuidString.lowercased()),
              self.owner == owner else { throw AppleCloudBackupError(text: "Sign in again to use cloud backup.") }
        var request = URLRequest(url: URL(string: "https://api.torve.app/me/backups\(path)")!)
        request.httpMethod = method; request.httpBody = body
        request.setValue("Bearer \(token)", forHTTPHeaderField: "Authorization")
        request.setValue("application/json", forHTTPHeaderField: "Content-Type")
        let (data, response) = try await session.data(for: request)
        guard self.owner == owner else { throw CancellationError() }
        let status = (response as? HTTPURLResponse)?.statusCode ?? 0
        guard (200..<300).contains(status) else {
            let text: String
            switch status {
            case 401: text = "Sign in again to use cloud backup."
            case 403: text = "A verified account and Premium are required to save cloud backups. Existing backups remain available after your plan ends."
            case 413: text = "Your backup exceeds the current size limit."
            case 422: text = "This backup contains unsupported data. Update Torve and try again."
            default: text = "Cloud backup is temporarily unavailable. Please try again."
            }
            throw AppleCloudBackupError(text: text)
        }
        return data
    }
    private func safeMessage(_ error: Error) -> String {
        if error.localizedDescription.contains("BACKUP_PROFILE_PIN_UNAVAILABLE") {
            return "A protected profile’s PIN is no longer available on your account. No library data was restored. Restore a version containing your current profiles instead."
        }
        return (error as? AppleCloudBackupError)?.text ?? "Could not finish the backup operation. Your existing data has been kept. Please try again."
    }
}

struct AppleCloudBackupPanel: View {
    @ObservedObject private var store = AppleCloudBackupStore.shared
    @ObservedObject private var access = StoreKitManager.shared
    @State private var selected: AppleCloudBackup?
    @State private var showSignIn = false
    var body: some View {
        VStack(alignment: .leading, spacing: 16) {
            HStack {
                Label("Cloud backup", systemImage: "cloud").font(AppleTypography.headline)
                Spacer()
                Text("Premium").font(AppleTypography.caption.weight(.semibold)).foregroundStyle(AppleAccessTheme.accent)
            }
            Text("Save your profiles, watchlist, history, progress and supported preferences. Your 10 most recent versions are kept.")
                .font(AppleAccessTheme.noteFont).foregroundStyle(.secondary)
            Toggle("Automatic backup", isOn: Binding(get: { store.automatic }, set: { store.setAutomatic($0) }))
                .disabled(!access.hasAccess || store.working)
            Text("Once a day while you use Torve. Connection URLs, extensions, passwords, API keys, profile PINs and downloaded media are excluded.")
                .font(AppleAccessTheme.noteFont).foregroundStyle(.secondary)
            Text("Encrypted on Torve’s servers. Saving and restoring versions requires Premium.")
                .font(AppleAccessTheme.noteFont).foregroundStyle(.secondary)
            if access.accountID == nil {
                Text("Sign in to your Torve account to view or save backups.").font(AppleAccessTheme.noteFont)
                Button("Sign in") { showSignIn = true }
            } else if !access.hasAccess {
                Button("View Premium") { showSignIn = true }
            }
            HStack {
                Button("Back up now") { Task { await store.backUp() } }.disabled(!access.hasAccess || store.working)
                    .accessibilityIdentifier("backup.create")
                Button("Refresh") { Task { await store.refresh() } }.disabled(store.working || access.accountID == nil)
                if store.working { ProgressView() }
            }
            if let message = store.message { AppleUIText(message).font(AppleAccessTheme.noteFont).accessibilityIdentifier("backup.status") }
            if access.accountID != nil && store.backups.isEmpty && !store.working {
                Text("No cloud backups yet.").font(AppleAccessTheme.noteFont).foregroundStyle(.secondary)
            }
            ForEach(store.backups) { backup in
                VStack(alignment: .leading, spacing: 8) {
                    if let date = backup.date { Text(date, format: .dateTime.year().month().day().hour().minute()).font(AppleTypography.headline) }
                    AppleUIText(backup.reason == "pre_restore" ? "Before restore" : backup.platform == "tvos" ? "Apple TV" : "iPhone / iPad")
                        .font(AppleAccessTheme.noteFont).foregroundStyle(.secondary)
                    Text(backup.summary).font(AppleAccessTheme.noteFont)
                    Button("Restore this version") { selected = backup }.disabled(store.working || !access.hasAccess)
                        .accessibilityIdentifier("backup.restore.\(backup.id)")
                }.padding(.vertical, 8)
            }
        }
        .buttonStyle(AppleAccessButtonStyle())
        .appleSubscriptionPresentation(isPresented: $showSignIn)
        .task { await store.refresh() }
        .appleConfirmationDialog("Restore this backup?", isPresented: Binding(get: { selected != nil }, set: { if !$0 { selected = nil } }), titleVisibility: .visible) {
            if let backup = selected {
                Button("Restore library and preferences") { selected = nil; Task { await store.restore(backup) } }
            }
            Button("Cancel", role: .cancel) { selected = nil }
        } message: {
            AppleUIText("\(selected?.summary ?? "")\nA recovery backup is saved first. Library data for the backed-up profiles is replaced. Connections, extensions, PINs and other profiles stay unchanged.")
        }
    }
}
