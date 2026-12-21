import SwiftUI
import shared

struct TraktSettingsScreen: View {
    @StateObject private var wrapper = SettingsViewModelWrapper()

    var body: some View {
        List {
            if wrapper.state.traktConnected {
                connectedSection
                syncSection
                scrobbleSection
                disconnectSection
            } else {
                connectSection
            }
        }
        .localizedNavigationTitle("Trakt.tv")
    }

    // MARK: - Connected

    @ViewBuilder
    private var connectedSection: some View {
        Section("Account") {
            Label("Connected", systemImage: "checkmark.circle.fill")
                .foregroundColor(SVColor.emerald)

            if let user = wrapper.state.traktUser {
                HStack {
                    Text("Username")
                    Spacer()
                    Text(user.username)
                        .foregroundColor(.secondary)
                }
            }

            if let stats = wrapper.state.traktStats {
                HStack {
                    Text("Movies Watched")
                    Spacer()
                    Text("\(stats.moviesWatched)")
                        .foregroundColor(.secondary)
                }
                HStack {
                    Text("Shows Watched")
                    Spacer()
                    Text("\(stats.showsWatched)")
                        .foregroundColor(.secondary)
                }
            }
        }
    }

    private var syncSection: some View {
        Section("Sync") {
            Button {
                wrapper.viewModel.syncTraktNow()
            } label: {
                HStack {
                    Label("Sync Now", systemImage: "arrow.triangle.2.circlepath")
                    Spacer()
                    if wrapper.state.traktSyncing {
                        ProgressView()
                    }
                }
            }
            .disabled(wrapper.state.traktSyncing)

            if let lastSync = wrapper.state.traktLastSyncTime {
                HStack {
                    Text("Last Synced")
                    Spacer()
                    Text(formatTimestamp(lastSync.int64Value))
                        .foregroundColor(.secondary)
                }
            }

            if wrapper.state.traktSyncSuccess {
                Label("Sync completed", systemImage: "checkmark")
                    .foregroundColor(SVColor.emerald)
            }
        }
    }

    private var scrobbleSection: some View {
        Section {
            Toggle("Scrobble to Trakt", isOn: Binding(
                get: { wrapper.state.traktScrobbleEnabled },
                set: { wrapper.viewModel.setTraktScrobbleEnabled(enabled: $0) }
            ))
        } footer: {
            Text("Automatically mark movies and episodes as watched on Trakt when you finish watching.")
        }
    }

    private var disconnectSection: some View {
        Section {
            Button("Disconnect Trakt", role: .destructive) {
                wrapper.viewModel.disconnectTrakt()
            }
        }
    }

    // MARK: - Not Connected

    @ViewBuilder
    private var connectSection: some View {
        Section {
            if let deviceCode = wrapper.state.traktDeviceCode {
                DeviceAuthorizationView(serviceName: "Trakt", userCode: deviceCode.userCode,
                    verificationURL: deviceCode.verificationUrl, isPolling: wrapper.state.isPollingTrakt)
            } else {
                Button {
                    wrapper.viewModel.startTraktDeviceAuth()
                } label: {
                    Label("Connect with Trakt", systemImage: "link")
                }
            }
        } footer: {
            Text("Connect your Trakt account to sync watchlists, watch history, and ratings across devices.")
        }

        if let error = wrapper.state.traktError {
            Section {
                AppleUILabel(error, systemImage: "exclamationmark.triangle.fill")
                    .foregroundColor(SVColor.error)
            }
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
