import SwiftUI
import shared

struct DevicesScreen: View {
    @ObservedObject private var syncCoordinator = iOSSyncCoordinator.shared

    @State private var showRemoveAllConfirmation = false

    var body: some View {
        List {
            Section {
                if syncCoordinator.state.devices.isEmpty {
                    VStack(spacing: 8) {
                        Image(systemName: "laptopcomputer.and.iphone")
                            .font(.title2)
                            .foregroundColor(.secondary)
                        Text("No devices paired")
                            .foregroundColor(.secondary)
                    }
                    .frame(maxWidth: .infinity)
                    .padding(.vertical, 16)
                } else {
                    ForEach(syncCoordinator.state.devices) { device in
                        deviceRow(device)
                    }
                }
            } header: {
                Text("Paired Devices")
            } footer: {
                Text("Devices paired with this device for remote search and playback. Both devices must be on the same Wi-Fi network.")
            }

            Section {
                Button {
                    syncCoordinator.refreshDevices()
                } label: {
                    HStack {
                        Label("Refresh Devices", systemImage: "arrow.clockwise")
                        Spacer()
                        if syncCoordinator.state.isLoading {
                            ProgressView()
                        }
                    }
                }
                .disabled(syncCoordinator.state.isLoading)
            }

            if syncCoordinator.state.devices.count > 1 {
                Section {
                    Button("Unpair All Other Devices", role: .destructive) {
                        showRemoveAllConfirmation = true
                    }
                } footer: {
                    Text("Remove companion pairings. Account sign-in and synced settings stay available on those devices.")
                }
            }

            if let error = syncCoordinator.state.error {
                Section {
                    AppleUILabel(error, systemImage: "exclamationmark.triangle.fill")
                        .foregroundColor(SVColor.error)
                        .font(.caption)
                }
            }
        }
        .localizedNavigationTitle("Devices")
        .onAppear {
            syncCoordinator.refreshDevices()
        }
        .confirmationDialog("Unpair All Other Devices?", isPresented: $showRemoveAllConfirmation) {
            Button("Unpair", role: .destructive) {
                removeOtherDevices()
            }
        } message: {
            Text("Removed devices will need to be paired again to use remote control.")
        }
    }

    private func deviceRow(_ device: SyncDeviceDto) -> some View {
        let isCurrent = device.installationId == syncCoordinator.installationId()

        return HStack(spacing: 12) {
            Image(systemName: iconForPlatform(device.platform, deviceType: device.deviceType))
                .font(.title2)
                .foregroundColor(isCurrent ? SVColor.amber : .secondary)
                .frame(width: 36)

            VStack(alignment: .leading, spacing: 4) {
                HStack {
                    Text(device.deviceName)
                        .fontWeight(.medium)
                    if isCurrent {
                        Text("This Device")
                            .font(.caption2)
                            .padding(.horizontal, 6)
                            .padding(.vertical, 2)
                            .background(SVColor.amber.opacity(0.2))
                            .foregroundColor(SVColor.amber)
                            .clipShape(Capsule())
                    }
                    if device.revokedAt != nil {
                        Text("Revoked")
                            .font(.caption2)
                            .padding(.horizontal, 6)
                            .padding(.vertical, 2)
                            .background(SVColor.error.opacity(0.2))
                            .foregroundColor(SVColor.error)
                            .clipShape(Capsule())
                    }
                }
                HStack(spacing: 8) {
                    Text(device.platform)
                        .font(.caption)
                        .foregroundColor(.secondary)
                    Text(device.deviceType)
                        .font(.caption)
                        .foregroundColor(.secondary)
                }
                AppleUIText("Last seen: \(formatLastSeen(device.lastSeenAt))")
                    .font(.caption2)
                    .foregroundColor(.secondary)
            }
        }
        .padding(.vertical, 4)
    }

    private func iconForPlatform(_ platform: String, deviceType: String) -> String {
        let p = platform.lowercased()
        let d = deviceType.lowercased()
        if p.contains("ios") || d.contains("iphone") { return "iphone" }
        if d.contains("ipad") { return "ipad" }
        if p.contains("android") && d.contains("tv") { return "tv" }
        if p.contains("android") { return "apps.iphone" }
        if p.contains("mac") { return "laptopcomputer" }
        if d.contains("tv") { return "appletv" }
        return "laptopcomputer.and.iphone"
    }

    private func formatLastSeen(_ isoString: String) -> String {
        let formatter = ISO8601DateFormatter()
        formatter.formatOptions = [.withInternetDateTime, .withFractionalSeconds]
        if let date = formatter.date(from: isoString) {
            let relative = RelativeDateTimeFormatter()
            relative.unitsStyle = .abbreviated
            return relative.localizedString(for: date, relativeTo: Date())
        }
        // Try without fractional seconds
        formatter.formatOptions = [.withInternetDateTime]
        if let date = formatter.date(from: isoString) {
            let relative = RelativeDateTimeFormatter()
            relative.unitsStyle = .abbreviated
            return relative.localizedString(for: date, relativeTo: Date())
        }
        return isoString
    }

    private func removeOtherDevices() {
        // Keep only the current device
        let selfId = syncCoordinator.installationId()
        let otherDevices = syncCoordinator.state.devices.filter { $0.installationId != selfId }
        for device in otherDevices { syncCoordinator.revokeDevice(device.id) }
        syncCoordinator.refreshDevices()
    }
}
