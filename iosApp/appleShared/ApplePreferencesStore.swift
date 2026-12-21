import SwiftUI
import shared

@MainActor final class ApplePreferencesStore: ObservableObject {
    static let shared = ApplePreferencesStore()
    let vm = AppleViewModels.shared.resolve(name: "SettingsViewModel") as! SettingsViewModel
    @Published var state: SettingsUiState
    @Published private(set) var themeMode = ApplePreferencesStore.savedAppearance()
    @Published private(set) var audioScanningRevision = 0
    @Published private(set) var displayMatchingRevision = 0
    @Published private var appearanceInitialized = false
    private var collector: Closeable?
    private init() {
        state = vm.state.value as! SettingsUiState
        collector = FlowCollectorHelper.shared.collect(flow: vm.state) { [weak self] value in
            Task { @MainActor in
                guard let self, let value = value as? SettingsUiState else { return }
                let checkDefault = value.themeMode == .system && self.state.themeMode != .system
                self.state = value
                if checkDefault { self.prepareAppearance() }
                else if self.appearanceInitialized { self.applyAppearance(value.themeMode) }
            }
        }
        prepareAppearance()
    }
    private func prepareAppearance() {
        appearanceInitialized = false
        Task { [weak self] in
            guard let self else { return }
            if let mode = try? await AppleViewModels.shared.nativeFeatures().initializeAppearance(fallbackMode: Self.savedAppearance()) {
                self.applyAppearance(mode)
            }
            self.appearanceInitialized = true
        }
    }
    private static let appearanceKey = "Torve.AppearanceMode"
    private static func savedAppearance() -> ThemeMode {
        switch UserDefaults.standard.string(forKey: appearanceKey) {
        case "LIGHT": return .light
        case "SYSTEM": return .system
        default: return .dark
        }
    }
    private func applyAppearance(_ mode: ThemeMode) {
        themeMode = mode
        UserDefaults.standard.set(mode.name, forKey: Self.appearanceKey)
    }
    func setThemeMode(_ mode: ThemeMode) {
        applyAppearance(mode)
        vm.setThemeMode(mode: mode)
    }
    func sourceAudioScanningEnabled(owner: String) -> Bool {
        AppleSourceAudioScanningPreference.enabled(owner: owner)
    }
    func setSourceAudioScanningEnabled(_ enabled: Bool, owner: String) {
        AppleSourceAudioScanningPreference.setEnabled(enabled, owner: owner)
        audioScanningRevision += 1
    }
    private func displayMatchingKey(owner: String) -> String { "torve.playback.matchFrameRate.v1.\(owner)" }
    func frameRateMatchingEnabled(owner: String) -> Bool {
        (UserDefaults.standard.object(forKey: displayMatchingKey(owner: owner)) as? Bool) ?? true
    }
    func setFrameRateMatchingEnabled(_ enabled: Bool, owner: String) {
        UserDefaults.standard.set(enabled, forKey: displayMatchingKey(owner: owner))
        displayMatchingRevision += 1
    }
    var colorScheme: ColorScheme? {
        switch themeMode { case .dark: return .dark; case .light: return .light; default: return nil }
    }
    var themeLabel: String {
        switch themeMode { case .dark: return "Dark"; case .light: return "Light"; default: return "System" }
    }
    var cardStyle: CardStyle {
        AppleViewModels.shared.nativeFeatures().cardStyle(state: state)
    }
    var defaultRailSpacing: Int {
        #if os(tvOS)
        return 24
        #else
        return 16
        #endif
    }
    var railSpacing: CGFloat { CGFloat(state.railSpacingDp?.intValue ?? defaultRailSpacing) }
    var railSpacingLabel: String {
        let value = "\(Int(railSpacing)) pt"
        return state.railSpacingDp == nil ? "Default (\(value))" : value
    }
    var cardWidth: CGFloat { CGFloat(AppleViewModels.shared.nativeFeatures().cardWidth(state: state)) }
    var cardAspect: CGFloat { CGFloat(AppleViewModels.shared.nativeFeatures().cardAspect(state: state)) }
    func style(presetID: String?) -> CardStyle { AppleViewModels.shared.nativeFeatures().cardStyleForPreset(state: state, presetId: presetID) }
    func width(presetID: String?) -> CGFloat { CGFloat(AppleViewModels.shared.nativeFeatures().presetWidth(state: state, presetId: presetID)) }
    func aspect(presetID: String?) -> CGFloat { CGFloat(AppleViewModels.shared.nativeFeatures().presetAspect(state: state, presetId: presetID)) }
    func ratings(_ item: MediaItem, detail: Bool = false, style: CardStyle? = nil) -> [AppleRatingValue] {
        if let style, !detail { return AppleViewModels.shared.nativeFeatures().ratingsForStyle(item: item, style: style).map { AppleRatingValue(provider: $0.provider, value: $0.value) } }
        return AppleViewModels.shared.nativeFeatures().ratings(item: item, detail: detail).map { AppleRatingValue(provider: $0.provider, value: $0.value) }
    }
    func visibleRatings(_ values: [AppleRatingValue], landscape: Bool, style: CardStyle? = nil) -> [AppleRatingValue] {
        let prefs = (style ?? cardStyle).ratingPrefs
        guard !landscape || prefs.allowRatingsOnLandscapeCards else { return [] }
        let enabled = prefs.enabledProviders.isEmpty ? ["TMDB"] : prefs.enabledProviders.map { $0.name }
        let order = prefs.providerOrder.map { $0.name }
        let available = values.filter { enabled.contains($0.provider) || ($0.provider == "TORVE" && prefs.showTorveScoreOnCards) }
        let hasExternal = available.contains { $0.provider != "TMDB" && $0.provider != "TORVE" }
        func priority(_ provider: String) -> Int { provider == "IMDB" ? 0 : provider == "ROTTEN_TOMATOES" ? 1 : 2 }
        return available.filter { $0.provider != "TMDB" || !hasExternal }
            .sorted {
                let lhs = priority($0.provider), rhs = priority($1.provider)
                return lhs == rhs ? (order.firstIndex(of: $0.provider) ?? Int.max) < (order.firstIndex(of: $1.provider) ?? Int.max) : lhs < rhs
            }
            .prefix(max(0, Int(prefs.maxRatingsOnCard))).map { $0 }
    }
}
