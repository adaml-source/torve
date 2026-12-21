import SwiftUI
import shared

/// Progress carries its owner so a retained tab cannot display the previous profile's rows.
final class ContinueWatchingProgressStore: ObservableObject {
    @Published private(set) var progress: [WatchProgress] = []
    @Published private(set) var owner: String?
    private var generation = UUID()
    private var collector: Closeable?
    private var boundaryCollector: Closeable?
    private let repository = KoinViewModelFactory.resolve(WatchProgressRepository.self, name: "WatchProgressRepository")

    init() {
        collector = FlowCollectorHelper.shared.collectEvents(flow: repository.progressChanges) { [weak self] _ in
            DispatchQueue.main.async { self?.refresh() }
        }
        boundaryCollector = FlowCollectorHelper.shared.collectEvents(flow: AppleViewModels.shared.nativeFeatures().continueWatchingBoundaries()) { [weak self] _ in
            DispatchQueue.main.async {
                self?.progress = []; self?.owner = nil; self?.refresh()
            }
        }
    }
    deinit { collector?.close(); boundaryCollector?.close() }

    func refresh() {
        let expectedOwner = AppleViewModels.shared.nativeFeatures().owner(), request = UUID()
        generation = request
        if owner != expectedOwner { progress = []; owner = nil }
        Task { @MainActor [weak self] in
            do {
                let items = try await AppleViewModels.shared.nativeFeatures().continueWatchingProgress(expectedOwner: expectedOwner)
                guard let self, !Task.isCancelled, generation == request,
                      expectedOwner == AppleViewModels.shared.nativeFeatures().owner() else { return }
                progress = items; owner = expectedOwner
            } catch { /* Keep the last valid snapshot for this owner on transient errors. */ }
        }
    }
}

struct ContinueWatchingManagement: View {
    let item: MediaItem
    @Environment(\.dismiss) private var dismiss
    @ObservedObject private var preferences = ApplePreferencesStore.shared
    @State private var hidden = false
    @State private var busy = true
    @State private var failed = false
    private var owner: String { AppleViewModels.shared.nativeFeatures().owner() }

    var body: some View {
        VStack(alignment: .leading, spacing: 20) {
            Text(item.title).font(.title2.bold())
            Text("Your watch history and resume points are kept.").foregroundStyle(.secondary)
            if failed { Text("Could not update Continue Watching.").foregroundStyle(.red) }
            Button {
                let expectedOwner = owner
                busy = true; failed = false
                Task { @MainActor in
                    do {
                        let features = AppleViewModels.shared.nativeFeatures()
                        let current = try await features.continueWatchingHidden(item: item, expectedOwner: expectedOwner)
                        try await features.setContinueWatchingHidden(item: item, hidden: !current.boolValue, expectedOwner: expectedOwner)
                        guard !Task.isCancelled, owner == expectedOwner else { return }
                        dismiss()
                    } catch { if !Task.isCancelled { failed = true } }
                    busy = false
                }
            } label: {
                Text(LocalizedStringKey(hidden ? "Show in Continue Watching" : "Remove from Continue Watching"))
                    .frame(maxWidth: .infinity)
            }
            .buttonStyle(.borderedProminent).disabled(busy)
            .accessibilityIdentifier("continueWatching.visibility")
        }
        .padding(24).presentationDetents([.medium])
        .onChange(of: owner) { _, _ in dismiss() }
        .task(id: owner + ":" + item.id) {
            let expectedOwner = owner
            busy = true; failed = false
            do {
                let value = try await AppleViewModels.shared.nativeFeatures().continueWatchingHidden(item: item, expectedOwner: expectedOwner)
                guard !Task.isCancelled, owner == expectedOwner else { return }
                hidden = value.boolValue
            } catch { if !Task.isCancelled { failed = true } }
            busy = false
        }
    }
}

struct ContinueWatchingManagementButton: View {
    let item: MediaItem
    @ObservedObject private var preferences = ApplePreferencesStore.shared
    @State private var open = false
    var body: some View {
        if AppleViewModels.shared.nativeFeatures().canManageContinueWatching() {
            Button("Manage Continue Watching") { open = true }
                .font(.subheadline).accessibilityIdentifier("continueWatching.manageDetail")
                .sheet(isPresented: $open) { ContinueWatchingManagement(item: item) }
                .onChange(of: AppleViewModels.shared.nativeFeatures().owner()) { _, _ in open = false }
                .id(AppleViewModels.shared.nativeFeatures().owner() + ":" + item.id)
        }
    }
}

struct ContinueWatchingMenu: View {
    let item: MediaItem
    @State private var open = false
    var body: some View {
        Button { open = true } label: {
            Image(systemName: "ellipsis.circle.fill").font(.title2)
                .foregroundStyle(.white, .black.opacity(0.85)).frame(width: 44, height: 44)
        }
        .buttonStyle(.plain).accessibilityLabel("Manage Continue Watching")
        .accessibilityIdentifier("continueWatching.manage.\(item.id)")
        .sheet(isPresented: $open) { ContinueWatchingManagement(item: item) }
        .contextMenu { Button("Manage Continue Watching") { open = true } }
    }
}
