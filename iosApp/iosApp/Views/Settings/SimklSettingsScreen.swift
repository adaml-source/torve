import SwiftUI
import shared

struct SimklSettingsScreen: View {
    @StateObject private var wrapper = SettingsViewModelWrapper()

    var body: some View {
        List {
            if wrapper.state.simklConnected {
                connectedSection
                disconnectSection
            } else {
                connectSection
            }
        }
        .localizedNavigationTitle("SIMKL")
    }

    // MARK: - Connected

    @ViewBuilder
    private var connectedSection: some View {
        Section("Account") {
            Label("Connected", systemImage: "checkmark.circle.fill")
                .foregroundColor(SVColor.emerald)

            if let user = wrapper.state.simklUser {
                HStack {
                    Text("Username")
                    Spacer()
                    Text(user.username)
                        .foregroundColor(.secondary)
                }
            }
        }
    }

    private var disconnectSection: some View {
        Section {
            Button("Disconnect SIMKL", role: .destructive) {
                wrapper.viewModel.disconnectSimkl()
            }
        }
    }

    // MARK: - Not Connected

    @ViewBuilder
    private var connectSection: some View {
        Section {
            if let deviceCode = wrapper.state.simklDeviceCode {
                DeviceAuthorizationView(serviceName: "SIMKL", userCode: deviceCode.userCode,
                    verificationURL: deviceCode.verificationUrl, isPolling: wrapper.state.isPollingSimkl)
            } else {
                Button {
                    wrapper.viewModel.startSimklDeviceAuth()
                } label: {
                    Label("Connect with SIMKL", systemImage: "link")
                }
            }
        } footer: {
            Text("Connect your SIMKL account to track your anime, TV shows, and movies.")
        }

        if let error = wrapper.state.simklError {
            Section {
                AppleUILabel(error, systemImage: "exclamationmark.triangle.fill")
                    .foregroundColor(SVColor.error)
            }
        }
    }
}
