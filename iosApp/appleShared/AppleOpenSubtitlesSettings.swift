import SwiftUI
import shared

struct AppleOpenSubtitlesSettings: View {
    let state: SettingsUiState
    let model: SettingsViewModel
    @State private var draft = ""
    @State private var storageMessage: String?
    @State private var testMessage: String?
    @State private var operation: Task<Void, Never>?

    private var hasKey: Bool { !state.opensubtitlesApiKey.isEmpty }
    private var pendingKey: String { draft.trimmingCharacters(in: .whitespacesAndNewlines) }
    private var status: String {
        if let storageMessage { return storageMessage }
        if !hasKey { return "No API key saved" }
        if state.opensubtitlesAccountSynced { return "API key saved and synced to this profile." }
        return "API key saved on this device."
    }

    var body: some View {
        Group {
            AppleUIText(status).foregroundStyle(.secondary)
                .accessibilityIdentifier("settings.opensubtitles.status")
            #if os(tvOS)
            TVSettingsField("New API key", text: $draft, secure: true).disabled(operation != nil)
            #else
            SecureField("New API key", text: $draft)
                .textInputAutocapitalization(.never).autocorrectionDisabled()
                .disabled(operation != nil)
            #endif
            Button("Save and test API key") { begin(save: true) }
                .disabled(pendingKey.isEmpty || operation != nil)
                .accessibilityIdentifier("settings.opensubtitles.save")
            if hasKey {
                Button("Test saved key") { begin(save: false) }
                    .disabled(operation != nil)
                    .accessibilityIdentifier("settings.opensubtitles.test")
            }
            if operation != nil { ProgressView("Checking OpenSubtitles…") }
            if let testMessage { AppleUIText(testMessage).foregroundStyle(.secondary) }
        }
        .onChange(of: draft) { _, value in
            if !value.isEmpty { storageMessage = nil; testMessage = nil }
        }
        .onDisappear {
            operation?.cancel()
            operation = nil
            draft = ""
        }
    }

    private func begin(save: Bool) {
        let features = AppleViewModels.shared.nativeFeatures()
        let owner = features.owner()
        let key = pendingKey
        storageMessage = nil
        testMessage = nil
        operation = Task { @MainActor in
            defer { if !Task.isCancelled { operation = nil } }
            do {
                if save {
                    let result = try await features.saveAndTestOpenSubtitles(model: model, apiKey: key, expectedOwner: owner)
                    guard !Task.isCancelled, features.owner() == owner else { return }
                    draft = ""
                    storageMessage = result.storageMessage
                    testMessage = result.testMessage
                } else {
                    let result = try await features.testOpenSubtitles(expectedOwner: owner)
                    guard !Task.isCancelled, features.owner() == owner else { return }
                    testMessage = result
                }
            } catch {
                guard !Task.isCancelled, features.owner() == owner else { return }
                if save { storageMessage = "Couldn’t save the OpenSubtitles API key." }
                else { testMessage = "Couldn’t test OpenSubtitles. Try again." }
            }
        }
    }
}
