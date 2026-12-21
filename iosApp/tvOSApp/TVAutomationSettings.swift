import SwiftUI
import shared

@MainActor private final class TVAutomationStore: ObservableObject {
    let vm = AppleViewModels.shared.resolve(name: "AutomationSettingsViewModel") as! AutomationSettingsViewModel
    @Published var state: AutomationSettingsUiState
    private var collector: Closeable?
    init() {
        state = vm.state.value as! AutomationSettingsUiState
        collector = FlowCollectorHelper.shared.collect(flow: vm.state) { [weak self] value in
            Task { @MainActor in if let state = value as? AutomationSettingsUiState { self?.state = state } }
        }
    }
    deinit { collector?.close() }
}

/// Uses the existing validated, encrypted account/device integration contract.
struct TVAutomationSettings: View {
    @StateObject private var store = TVAutomationStore()
    @ObservedObject private var preferences = ApplePreferencesStore.shared
    @State private var service: AutomationServiceType = .sonarr
    @State private var role: AutomationInstanceRole = .standard
    @State private var name = ""
    @State private var server = ""
    @State private var key = ""
    @State private var isDefault = false
    @State private var storage: IntegrationStorageMode = .deviceOnly
    @State private var removing: AutomationInstance?
    private let services: [AutomationServiceType] = [.sonarr, .radarr, .prowlarr, .bazarr, .tdarr]
    private var state: AutomationSettingsUiState { store.state }
    private var enabled: Bool { preferences.state.optionalAppFeatures.arrStack }

    var body: some View {
        TVSettingsGroup("Library downloads & *Arr") {
            Toggle("Library downloads & *Arr", isOn: Binding(get: { enabled }, set: {
                preferences.vm.setOptionalAppFeature(feature: .arrStack, enabled: $0)
            })).accessibilityIdentifier("automation.enabled")
            Text("Connect Seerr for title requests, then manage the services that acquire them")
                .font(AppleTypography.caption).foregroundStyle(AppleAccessTheme.muted)
        }
        if let message = state.message { AppleUIText(message).foregroundStyle(AppleAccessTheme.muted) }
        if let error = state.error { AppleUIText(error).foregroundStyle(.red).accessibilityIdentifier("automation.error") }
        if !state.instances.isEmpty {
            TVSettingsGroup("Saved connections") {
                ForEach(state.instances, id: \.id) { instance in
                    VStack(alignment: .leading, spacing: 12) {
                        Text(instance.name).font(AppleTypography.title3)
                        Text(serviceName(instance.serviceType)).foregroundStyle(AppleAccessTheme.muted)
                        HStack(spacing: 20) {
                            Button("Edit") { store.vm.edit(instance: instance) }.accessibilityIdentifier("automation.edit." + instance.id)
                            Button("Remove", role: .destructive) { removing = instance }.accessibilityIdentifier("automation.remove." + instance.id)
                        }
                    }
                }
                if preferences.state.personalDataUserId != nil {
                    Button("Sync connections with your account") { store.vm.syncAllWithAccount() }.accessibilityIdentifier("automation.sync")
                }
            }.disabled(state.isBusy || !enabled)
        }
        TVSettingsGroup(state.editingId == nil ? "Add connection" : "Edit connection") {
            TVChoicePicker(title: "Service", identifier: "automation.service",
                selection: Binding(get: { service.name }, set: { value in if let next = services.first(where: { $0.name == value }) { service = next } }),
                options: services.map { TVChoiceOption(id: $0.name, label: serviceName($0)) }, settingsRow: true)
            TVSettingsField("Instance name", text: $name).accessibilityIdentifier("automation.name")
            TVSettingsField("Server URL", text: $server).accessibilityIdentifier("automation.server")
            if service == .tdarr {
                Text("Tdarr uses its documented read-only server status endpoint. No API key is required.")
                    .font(AppleTypography.caption).foregroundStyle(AppleAccessTheme.muted)
            } else {
                TVSettingsField("API Key", text: $key, secure: true).accessibilityIdentifier("automation.key")
                if state.editingId != nil { Text("Leave API key empty to keep the encrypted key").font(AppleTypography.caption).foregroundStyle(AppleAccessTheme.muted) }
            }
            if service == .sonarr || service == .radarr {
                TVChoicePicker(title: "Library role", identifier: "automation.role",
                    selection: Binding(get: { role.name }, set: { role = $0 == "UHD" ? .uhd : .standard }),
                    options: [TVChoiceOption(id: "STANDARD", label: "Standard"), TVChoiceOption(id: "UHD", label: "4K")], settingsRow: true)
                Toggle("Use as default for this service and quality", isOn: $isDefault)
            }
            if preferences.state.personalDataUserId != nil {
                Toggle("Torve account sync", isOn: Binding(get: { storage == .account }, set: { storage = $0 ? .account : .deviceOnly }))
                    .accessibilityIdentifier("automation.accountSync")
            }
            Text(LocalizedStringKey(storage == .account
                ? "Securely saves this integration to your Torve account and restores it on other devices."
                : "Keeps this integration only on this device. It will not be restored on other devices."))
                .font(AppleTypography.caption).foregroundStyle(AppleAccessTheme.muted)
            Button("Save and test", action: save).accessibilityIdentifier("automation.save")
            if state.isBusy { ProgressView("Connecting...") }
            if state.editingId != nil { Button("Cancel") { store.vm.cancelEdit(); restoreDraft() } }
        }.disabled(state.isBusy || !enabled)
        .task(id: preferences.state.personalDataUserId) { store.vm.cancelEdit(); store.vm.reload(); restoreDraft() }
        .onChange(of: state.editingId) { _, _ in restoreDraft() }
        .onChange(of: state.isBusy) { wasBusy, busy in if wasBusy && !busy && state.error == nil { restoreDraft() } }
        .appleConfirmationDialog("Remove integration?", isPresented: Binding(get: { removing != nil }, set: { if !$0 { removing = nil } }), titleVisibility: .visible) {
            if let removing { Button("Remove", role: .destructive) { store.vm.remove(instance: removing); self.removing = nil } }
            Button("Cancel", role: .cancel) { removing = nil }
        }
    }
    private func restoreDraft() {
        service = state.serviceType; role = state.role; name = state.name; server = state.serverUrl
        key = state.apiKey; isDefault = state.isDefault; storage = state.storageMode
    }
    private func save() {
        // Commit the local form together; asynchronous StateFlow updates never replace typing.
        store.vm.selectService(type: service); store.vm.selectRole(role: role); store.vm.updateName(value: name)
        store.vm.updateServerUrl(value: server); store.vm.updateApiKey(value: key)
        store.vm.setDefault(value: isDefault); store.vm.selectStorageMode(value: storage); store.vm.saveAndTest()
    }
    private func serviceName(_ service: AutomationServiceType) -> String {
        switch service { case .sonarr: "Sonarr"; case .radarr: "Radarr"; case .prowlarr: "Prowlarr"; case .bazarr: "Bazarr"; default: "Tdarr" }
    }
}
