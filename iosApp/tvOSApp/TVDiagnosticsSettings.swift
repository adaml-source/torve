import SwiftUI
import UIKit
import shared

/// Configuration status and redacted player state; credentials never appear here.
struct TVDiagnosticsSettings: View {
    @ObservedObject private var preferences = ApplePreferencesStore.shared
    private var state: SettingsUiState { preferences.state }
    var body: some View {
        TVSettingsGroup("Device & App Info") {
            row("App", value: Bundle.main.infoDictionary?["CFBundleShortVersionString"] as? String ?? "?")
            row("Build", value: Bundle.main.infoDictionary?["CFBundleVersion"] as? String ?? "?")
            row("System", value: UIDevice.current.systemName + " " + UIDevice.current.systemVersion)
            row("Device", value: AppleHardware.name(AppleHardware.identifier, fallback: UIDevice.current.model))
            row("Device region", value: AppleHardware.regionName(AppleHardware.region))
            row("Catalogue region", value: AppleHardware.regionName(state.regionCode))
            row("Language", value: state.appLanguage.displayName)
        }
        TVSettingsGroup("Service Health") {
            if state.debridConnected { status("Playback accounts", connected: true) }
            status("Trakt", connected: state.traktConnected)
            status("SIMKL", connected: state.simklConnected)
            status("Jellyfin", connected: state.jellyfinSaved)
            status("Emby", connected: !state.embyServers.isEmpty)
            status("Plex", connected: state.plexAccountConnected || !state.plexServers.isEmpty)
            status("MDBList", connected: !state.mdblistApiKey.isEmpty)
        }
        TVSettingsGroup("Sync Status") {
            row("Trakt last sync", value: timestamp(state.traktLastSyncTime))
            row("Availability last sync", value: timestamp(state.availabilityLastSyncTime))
            row("Library overlay last sync", value: timestamp(state.libraryOverlayLastSyncTime))
        }
        TVSettingsGroup("Recent playback") {
            Text("Records recent player state, playback position and memory warnings locally. An unfinished session does not by itself confirm a crash.")
                .font(AppleTypography.caption).foregroundStyle(AppleAccessTheme.muted)
            Text(iOSPlaybackDiagnostics.shared.journal.summary).font(.system(size: 20, design: .monospaced))
                .fixedSize(horizontal: false, vertical: true).accessibilityIdentifier("diagnostics.playback")
        }
    }
    private func row(_ title: String, value: String) -> some View {
        HStack(spacing: 24) { Text(LocalizedStringKey(title)); Spacer(); Text(value).foregroundStyle(AppleAccessTheme.muted) }
            .accessibilityElement(children: .combine)
    }
    private func status(_ title: String, connected: Bool) -> some View {
        HStack {
            Text(LocalizedStringKey(title)); Spacer()
            Text(LocalizedStringKey(connected ? "Connected" : "Not connected")).foregroundStyle(AppleAccessTheme.muted)
            Circle().fill(connected ? Color.green : AppleAccessTheme.muted).frame(width: 12, height: 12).accessibilityHidden(true)
        }.accessibilityElement(children: .combine)
    }
    private func timestamp(_ value: KotlinLong?) -> String {
        guard let value, value.int64Value > 0 else { return appleLocalizedString("Never", language: state.appLanguage.code) }
        let formatter = DateFormatter()
        formatter.locale = Locale(identifier: state.appLanguage.code)
        formatter.dateStyle = .medium; formatter.timeStyle = .short
        return formatter.string(from: Date(timeIntervalSince1970: Double(value.int64Value)/1000))
    }
}
