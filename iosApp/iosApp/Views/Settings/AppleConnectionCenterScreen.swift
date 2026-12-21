import SwiftUI
import shared
final class AppleHealthStore: ObservableObject {
    static let shared = AppleHealthStore()
    let coordinator = AppleViewModels.shared.resolve(name: "ProviderHealthCoordinator") as! ProviderHealthCoordinator
    @Published var entries: [ProviderHealthEntry] = []
    @Published private(set) var checking = Set<String>()
    private var checkingWarnings = Set<String>()
    @Published private(set) var alertsEnabled = true
    @Published private(set) var mutedCategories = Set<String>()
    @Published private(set) var alertPreferencesLoaded = false
    @Published private(set) var alertSaveError: String?
    private var collector: Closeable?
    private var checkingCollector: Closeable?
    private var settingsCollector: Closeable?
    private var authCollector: Closeable?
    init() {
        #if DEBUG
        if ProcessInfo.processInfo.arguments.contains("--torve-health-review") {
            // A deterministic UI regression fixture; excluded from TestFlight/Release.
            alertPreferencesLoaded = true
            entries = [
                ProviderHealthEntry(category: .trakt, providerKey: "trakt:account", label: "Trakt.tv", status: .red,
                    lastCheckedAt: KotlinLong(value: 1_791_561_600_000), message: "Authorization expired. Reconnect Trakt to restore watch-history sync.",
                    nextAction: "Reconnect Trakt", failure: .authRejected),
                ProviderHealthEntry(category: .requestManager, providerKey: "seerr", label: "Seerr", status: .unconfigured,
                    lastCheckedAt: nil, message: "Optional connection is not configured.", nextAction: "Set up Seerr", failure: nil)
            ]
            return
        }
        #endif
        settingsCollector = FlowCollectorHelper.shared.collectShared(flow: AppleViewModels.shared.nativeFeatures().settingsChanges) { [weak self] _ in
            Task { @MainActor in await self?.reloadAlertPreferences() }
        }
        authCollector = FlowCollectorHelper.shared.collect(flow: AppleViewModels.shared.auth().authUserFlow) { [weak self] _ in
            Task { @MainActor in await self?.reloadAlertPreferences() }
        }
        collector = FlowCollectorHelper.shared.collect(flow: coordinator.entries) { [weak self] value in
            DispatchQueue.main.async { self?.update(value as? [ProviderHealthEntry] ?? []) }
        }
        checkingCollector = FlowCollectorHelper.shared.collect(flow: coordinator.checking) { [weak self] value in
            DispatchQueue.main.async { self?.checking = (value as? Set<String>) ?? [] }
        }
    }
    deinit { collector?.close(); checkingCollector?.close(); settingsCollector?.close(); authCollector?.close() }
    @MainActor func checkDebridConnections() async {
        try? await AppleViewModels.shared.startHealth()
        for entry in (coordinator.entries.value as? [ProviderHealthEntry] ?? []) where entry.category == .debrid {
            coordinator.runCheck(providerKey: entry.providerKey)
        }
    }
    @MainActor private func reloadAlertPreferences() async {
        let features = AppleViewModels.shared.nativeFeatures()
        let owner = features.owner()
        guard let prefs = try? await features.connectionAlerts(), owner == features.owner() else { return }
        alertsEnabled = prefs.enabled
        mutedCategories = Set(prefs.mutedCategories)
        alertPreferencesLoaded = true
    }
    func alertsAllowed(_ entry: ProviderHealthEntry) -> Bool {
        alertPreferencesLoaded && alertsEnabled && !mutedCategories.contains(entry.category.name)
    }
    @MainActor func setAlertsEnabled(_ enabled: Bool) async {
        alertSaveError = nil
        do {
            try await AppleViewModels.shared.nativeFeatures().setConnectionAlertsEnabled(enabled: enabled)
            alertsEnabled = enabled
        } catch { alertSaveError = "Could not save warning preferences. Try again." }
    }
    @MainActor func setAlert(category: String, enabled: Bool) async {
        alertSaveError = nil
        do {
            try await AppleViewModels.shared.nativeFeatures().setConnectionAlert(category: category, enabled: enabled)
            if enabled { mutedCategories.remove(category) } else { mutedCategories.insert(category) }
        } catch { alertSaveError = "Could not save warning preferences. Try again." }
    }
    private func update(_ value: [ProviderHealthEntry]) {
        let previous = Set(attentionEntries.map(\.providerKey))
        checkingWarnings = Set(value.filter { $0.status == .unknown && (previous.contains($0.providerKey) || $0.failure != nil) }.map(\.providerKey))
        entries = value
    }
    func hasIssue(_ entry: ProviderHealthEntry) -> Bool {
        entry.status == .red || entry.status == .yellow || checkingWarnings.contains(entry.providerKey)
    }
    func needsAttention(_ entry: ProviderHealthEntry) -> Bool { alertsAllowed(entry) && hasIssue(entry) }
    var attentionEntries: [ProviderHealthEntry] {
        entries.filter(needsAttention).sorted {
            if ($0.status == .red) != ($1.status == .red) { return $0.status == .red }
            return $0.label.localizedStandardCompare($1.label) == .orderedAscending
        }
    }
    // Row order is independent of health, check completion and warning preferences.
    var orderedEntries: [ProviderHealthEntry] {
        entries.sorted {
            if $0.category.ordinal != $1.category.ordinal { return $0.category.ordinal < $1.category.ordinal }
            return $0.providerKey < $1.providerKey
        }
    }
    var needsAttention: Bool { !attentionEntries.isEmpty }
    func attention(for route: Route) -> [ProviderHealthEntry] { attentionEntries.filter { repair($0) == route } }
    func repair(_ entry: ProviderHealthEntry) -> Route {
        if entry.category == .requestManager || entry.providerKey.hasPrefix("automation:") {
            return .automationConnections
        }
        switch entry.category.name {
        case "TRAKT": return .traktSettings
        case "SIMKL": return .simklSettings
        case "DEBRID", "USENET_INDEXER", "USENET_PROVIDER", "DOWNLOAD_CLIENT": return .addonManager
        case "IPTV", "EPG": return .channels
        case "ADDON": return .addonManager
        default: return .integrations
        }
    }
}

struct AppleConnectionWarningBadge: View {
    var body: some View {
        HStack(spacing: 6) {
            Circle().fill(.red).frame(width: 7, height: 7)
            Text("Needs attention").font(.caption).foregroundStyle(.secondary)
        }.accessibilityElement(children: .combine)
    }
}
