import SwiftUI

/// These preferences control in-app warnings, never update alerts or episode reminders.
struct AppleConnectionWarningPreferences: View {
    @ObservedObject private var health = AppleHealthStore.shared
    @Environment(\.dismiss) private var dismiss
    private let categories: [(String, String)] = [
        ("DEBRID", "Stream providers"), ("IPTV", "Channels"), ("EPG", "Programme guide"),
        ("PLEX_JELLYFIN", "Plex & Jellyfin"), ("ADDON", "Content sources"),
        ("TRAKT", "Trakt"), ("SIMKL", "SIMKL"),
        ("USENET_INDEXER", "Usenet indexers"), ("USENET_PROVIDER", "Usenet providers"),
        ("DOWNLOAD_CLIENT", "Download clients"), ("REQUEST_MANAGER", "ARR & library requests"),
        ("PLAYBACK", "Playback connections")
    ]
    var body: some View {
        NavigationStack {
            Form {
                Section {
                    Toggle("Connection warnings", isOn: Binding(get: { health.alertsEnabled }, set: { value in
                        Task { await health.setAlertsEnabled(value) }
                    })).accessibilityIdentifier("connections.alertsEnabled")
                } footer: {
                    Text("Only configured connections with a problem can show a Home message or Settings dot. Unused, unconfigured services stay quiet. These warnings do not send phone notifications.")
                }
                Section("Warn me about") {
                    ForEach(categories, id: \.0) { category, title in
                        Toggle(title, isOn: Binding(get: { !health.mutedCategories.contains(category) }, set: { value in
                            Task { await health.setAlert(category: category, enabled: value) }
                        })).accessibilityIdentifier("connections.alert.\(category)")
                    }
                }.disabled(!health.alertsEnabled)
                Section {
                    Text("Turn off categories you do not use. Their status and repair options remain in Connection Center. Your choices sync with your Torve account.")
                        .font(.callout).foregroundStyle(.secondary)
                    Text("App updates and episode reminders are controlled separately.")
                        .font(.callout).foregroundStyle(.secondary)
                    if let error = health.alertSaveError { AppleUIText(error).foregroundStyle(.red) }
                }
            }.localizedNavigationTitle("Connection warnings").navigationBarTitleDisplayMode(.inline)
                .toolbar { ToolbarItem(placement: .confirmationAction) { Button("Done") { dismiss() } } }
        }
    }
}
