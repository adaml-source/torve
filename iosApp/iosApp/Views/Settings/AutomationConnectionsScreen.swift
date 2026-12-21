import SwiftUI
import shared

private final class AutomationSettingsWrapper: ObservableViewModel<AutomationSettingsUiState> {
    let viewModel: AutomationSettingsViewModel

    init() {
        let model = KoinViewModelFactory.resolve(AutomationSettingsViewModel.self, name: "AutomationSettingsViewModel")
        viewModel = model
        super.init(initialState: model.state.value as! AutomationSettingsUiState, stateFlow: model.state)
    }
}

private struct AutomationConnectionDraft {
    var service: AutomationServiceType = .sonarr
    var role: AutomationInstanceRole = .standard
    var name = ""
    var server = ""
    var key = ""
    var isDefault = false
    var storage: IntegrationStorageMode = .deviceOnly

    init() { }
    init(_ state: AutomationSettingsUiState) {
        service = state.serviceType; role = state.role
        name = state.name; server = state.serverUrl; key = state.apiKey
        isDefault = state.isDefault; storage = state.storageMode
    }
}

/// Connection management shares Android's validation, encrypted storage and account sync.
struct AutomationConnectionsScreen: View {
    @StateObject private var settings = SettingsViewModelWrapper()
    @StateObject private var automation = AutomationSettingsWrapper()
    @State private var removing: AutomationInstance?
    @State private var draft = AutomationConnectionDraft()

    private let services: [AutomationServiceType] = [.sonarr, .radarr, .prowlarr, .bazarr, .tdarr]
    private var state: AutomationSettingsUiState { automation.state }
    private var supportsQualityRole: Bool { draft.service == .sonarr || draft.service == .radarr }
    private var enabled: Bool { settings.state.optionalAppFeatures.arrStack }

    var body: some View {
        List {
            SeerrRequestSiteSection(wrapper: settings)
            SeerrConnectionSection(wrapper: settings)

            Section {
                Toggle("Library downloads & *Arr", isOn: Binding(
                    get: { enabled },
                    set: { settings.viewModel.setOptionalAppFeature(feature: .arrStack, enabled: $0) }
                )).accessibilityIdentifier("automation.enabled")
            }

            if !state.instances.isEmpty {
                Section("Saved connections") {
                    ForEach(state.instances, id: \.id) { instance in
                        connection(instance)
                    }
                    if settings.state.personalDataUserId != nil {
                        Button("Sync connections with your account") { automation.viewModel.syncAllWithAccount() }
                            .disabled(state.isBusy || !enabled)
                            .accessibilityIdentifier("automation.sync")
                    }
                }
            }

            editor.disabled(state.isBusy || !enabled)

            if let message = state.message {
                Section { AppleUIText(message).foregroundStyle(SVColor.emerald).accessibilityIdentifier("automation.message") }
            }
            if let error = state.error {
                Section { AppleUIText(error).foregroundStyle(SVColor.error).accessibilityIdentifier("automation.error") }
            }
        }
        .localizedNavigationTitle("Media automation")
        .onAppear { settings.viewModel.refreshSettings() }
        .task(id: settings.state.personalDataUserId) {
            draft = AutomationConnectionDraft()
            draft.storage = state.storageMode
            automation.viewModel.cancelEdit()
            automation.viewModel.reload()
        }
        .onChange(of: state.editingId) { _, _ in draft = AutomationConnectionDraft(state) }
        .onChange(of: state.isBusy) { wasBusy, busy in
            if wasBusy && !busy && state.error == nil { draft = AutomationConnectionDraft(state) }
        }
        .onChange(of: state.storageMode) { old, value in
            if draft.storage == old { draft.storage = value }
        }
        .confirmationDialog("Remove integration?", isPresented: Binding(
            get: { removing != nil }, set: { if !$0 { removing = nil } }
        ), titleVisibility: .visible) {
            if let instance = removing {
                Button("Remove", role: .destructive) { automation.viewModel.remove(instance: instance); removing = nil }
            }
            Button("Cancel", role: .cancel) { removing = nil }
        }
    }

    private var editor: some View {
        Section {
            Picker("Service", selection: $draft.service) {
                ForEach(services, id: \.name) { type in Text(serviceName(type)).tag(type) }
            }.accessibilityIdentifier("automation.service")
            TextField("Instance name", text: $draft.name)
                .accessibilityIdentifier("automation.name")
            TextField("Server URL", text: $draft.server)
                .textInputAutocapitalization(.never).autocorrectionDisabled().keyboardType(.URL)
                .accessibilityIdentifier("automation.server")
            if draft.service == .tdarr {
                Text("Tdarr uses its documented read-only server status endpoint. No API key is required.").font(.caption).foregroundStyle(.secondary)
            } else {
                SecureField("API Key", text: $draft.key)
                    .textInputAutocapitalization(.never).autocorrectionDisabled()
                    .accessibilityIdentifier("automation.key")
            }
            if supportsQualityRole {
                Picker("Library role", selection: $draft.role) {
                    Text("Standard").tag(AutomationInstanceRole.standard)
                    Text("4K").tag(AutomationInstanceRole.uhd)
                }.accessibilityIdentifier("automation.role")
                Toggle("Use as default for this service and quality", isOn: $draft.isDefault).accessibilityIdentifier("automation.default")
            }
            if settings.state.personalDataUserId != nil {
                Toggle("Torve account sync", isOn: Binding(
                    get: { draft.storage == .account },
                    set: { draft.storage = $0 ? .account : .deviceOnly }
                )).accessibilityIdentifier("automation.accountSync")
            }
            Text(LocalizedStringKey(draft.storage == .account
                 ? "Securely saves this integration to your Torve account and restores it on other devices."
                 : "Keeps this integration only on this device. It will not be restored on other devices."))
                .font(.caption).foregroundStyle(.secondary)
            Button("Save and test") { saveDraft() }
                .accessibilityIdentifier("automation.save")
            if state.isBusy { ProgressView("Connecting...") }
            if state.editingId != nil {
                Button("Cancel") { automation.viewModel.cancelEdit() }
                    .accessibilityIdentifier("automation.cancelEdit")
            }
        } header: {
            Text(LocalizedStringKey(state.editingId == nil ? "Add connection" : "Edit connection"))
        } footer: {
            if state.editingId != nil { Text("Leave API key empty to keep the encrypted key") }
        }
    }

    private func connection(_ instance: AutomationInstance) -> some View {
        VStack(alignment: .leading, spacing: 8) {
            Text(instance.name).font(.headline)
            HStack {
                Text(serviceName(instance.serviceType))
                if instance.serviceType == .sonarr || instance.serviceType == .radarr {
                    AppleUIText(instance.role == .uhd ? "4K" : "Standard")
                    if instance.isDefault { Text("Default") }
                }
            }.font(.caption).foregroundStyle(.secondary)
            Text(instance.serverUrl).font(.caption).foregroundStyle(.secondary)
            HStack {
                Button("Edit") { automation.viewModel.edit(instance: instance) }
                    .accessibilityIdentifier("automation.edit.\(instance.id)")
                Spacer()
                Button("Remove", role: .destructive) { removing = instance }
                    .accessibilityIdentifier("automation.remove.\(instance.id)")
            }.buttonStyle(.borderless).disabled(state.isBusy || !enabled)
        }.padding(.vertical, 4)
    }

    private func saveDraft() {
        // Keep typing and switches local until submission: StateFlow delivery is asynchronous.
        let model = automation.viewModel
        model.selectService(type: draft.service)
        model.selectRole(role: draft.role)
        model.updateName(value: draft.name)
        model.updateServerUrl(value: draft.server)
        model.updateApiKey(value: draft.key)
        model.setDefault(value: draft.isDefault)
        model.selectStorageMode(value: draft.storage)
        model.saveAndTest()
    }

    private func serviceName(_ type: AutomationServiceType) -> String {
        switch type {
        case .sonarr: return "Sonarr"
        case .radarr: return "Radarr"
        case .prowlarr: return "Prowlarr"
        case .bazarr: return "Bazarr"
        default: return "Tdarr"
        }
    }
}
