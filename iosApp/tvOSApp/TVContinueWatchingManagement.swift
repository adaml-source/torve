import SwiftUI
import shared

struct TVContinueWatchingManagement: View {
    let item: MediaItem
    let onChanged: (Bool) -> Void
    @Environment(\.dismiss) private var dismiss
    @State private var hidden = false
    @State private var busy = true
    @State private var failed = false
    @ObservedObject private var preferences = ApplePreferencesStore.shared
    private var owner: String { AppleViewModels.shared.nativeFeatures().owner() }

    var body: some View {
        VStack(alignment: .leading, spacing: 32) {
            Text(item.title).font(AppleTypography.title.bold())
            Text("Your watch history and resume points are kept.").foregroundStyle(.secondary)
            if failed { Text("Could not update Continue Watching.").foregroundStyle(.red) }
            Button(LocalizedStringKey(hidden ? "Show in Continue Watching" : "Remove from Continue Watching")) {
                let expectedOwner = owner
                busy = true; failed = false
                Task { @MainActor in
                    do {
                        let features = AppleViewModels.shared.nativeFeatures()
                        let current = try await features.continueWatchingHidden(item: item, expectedOwner: expectedOwner)
                        let value = !current.boolValue
                        try await features.setContinueWatchingHidden(item: item, hidden: value, expectedOwner: expectedOwner)
                        guard owner == expectedOwner, !Task.isCancelled else { return }
                        onChanged(value); dismiss()
                    } catch { failed = true }
                    busy = false
                }
            }.disabled(busy).accessibilityIdentifier("continueWatching.visibility")
            Button("Cancel") { dismiss() }
        }.frame(maxWidth: 900, alignment: .leading).padding(TVLayout.panelInset)
            .onChange(of: owner) { _, _ in dismiss() }
            .task(id: owner + ":" + item.id) {
                let expectedOwner = owner
                do {
                    let value = try await AppleViewModels.shared.nativeFeatures().continueWatchingHidden(item: item, expectedOwner: expectedOwner)
                    guard owner == expectedOwner, !Task.isCancelled else { return }
                    hidden = value.boolValue
                } catch { failed = true }
                busy = false
            }
    }
}
