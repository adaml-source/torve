import SwiftUI
import shared

@main
struct TorveApp: App {
    @UIApplicationDelegateAdaptor(TorveNativeAppDelegate.self) private var delegate
    @Environment(\.scenePhase) private var scenePhase
    @StateObject private var preferences = ApplePreferencesStore.shared
    @State private var guideTask: Task<Void, Never>?
    @State private var seerrAvailabilityTask: Task<Void, Never>?

    init() {
        AppleViewModels.shared.enableLiveLineupMaintenance()
        ExtensionRuntimePolicy.shared.userManagedOnly = true
        ExtensionRuntimePolicy.shared.userMetadataOnly = true
        AppleArtworkProviderPolicy.userManagedOnly = true
        ExtensionRuntimePolicy.shared.optionalMetadataExtensions = true
        #if DEBUG
        if ProcessInfo.processInfo.arguments.contains("--torve-continue-watching-review") { AppleLibraryBackendIsolation.install() }
        if ProcessInfo.processInfo.arguments.contains(AppleKidsPlaybackReview.flag) { AppleLibraryBackendIsolation.install() }
        if ProcessInfo.processInfo.arguments.contains("--torve-g-discovery-review") { AppleLibraryBackendIsolation.install() }
        if ProcessInfo.processInfo.arguments.contains("--torve-family-search-review") && !ProcessInfo.processInfo.arguments.contains("--torve-review-live-backend") { AppleLibraryBackendIsolation.install() }
        if ProcessInfo.processInfo.arguments.contains("--torve-community-review") { AppleCommunityBackendIsolation.install() }
        if ProcessInfo.processInfo.arguments.contains("--torve-onboarding-review") {
            AppleLibraryBackendIsolation.install()
        }
        if ProcessInfo.processInfo.arguments.contains("--torve-functional-review") &&
            (ProcessInfo.processInfo.arguments.contains("--torve-library-account-review") || ProcessInfo.processInfo.arguments.contains("--torve-language-account")) {
            AppleLibraryAccountReview.installBackendIsolation()
        }
        #endif
        IosPlatformModuleKt.initializeIosApp(storage: IOSKeychainSecretStore(), deviceInfo: IOSDeviceIdProvider(), transferEngine: IOSTransferCryptoEngine())
        AppleNewsPlayback.shared.player = AppleNewsServerPlayer.shared
        AppleAISharingPermission.install()
        _ = AppleNetworkMonitor.shared
        _ = iOSPlaybackDiagnostics.shared
    }

    var body: some Scene {
        WindowGroup {
            #if DEBUG
            if ProcessInfo.processInfo.arguments.contains("--torve-auth-entry-review") {
                NavigationStack { LoginScreen() }.environment(AppRouter())
            } else if ProcessInfo.processInfo.arguments.contains("--torve-continue-watching-review") {
                AppleContinueWatchingReview()
            } else if ProcessInfo.processInfo.arguments.contains(AppleKidsPlaybackReview.flag) {
                AppleKidsPlaybackReview()
            } else if ProcessInfo.processInfo.arguments.contains("--torve-g-discovery-review") {
                AppleGDiscoveryReview()
            } else if ProcessInfo.processInfo.arguments.contains("--torve-authorization-review") {
                AppleAuthorizationReview()
            } else if ProcessInfo.processInfo.arguments.contains("--torve-family-search-review") {
                AppleFamilySearchReview()
            } else if ProcessInfo.processInfo.arguments.contains("--torve-community-review") {
                AppleCommunityReview()
            } else if ProcessInfo.processInfo.arguments.contains("--torve-onboarding-review") {
                AppleOnboardingReview()
            } else if ProcessInfo.processInfo.arguments.contains("--torve-apple-device-review") {
                AppleSubscriptionContractReview()
            } else if let mode = ProcessInfo.processInfo.arguments.first(where: { $0.hasPrefix("--torve-visual-review=") }) {
                AppleVisualReview(detail: mode.hasSuffix("detail"), carousel: mode.hasSuffix("carousel"),
                    episodes: mode.hasSuffix("episodes")).preferredColorScheme(.dark)
            } else if ProcessInfo.processInfo.arguments.contains("--torve-functional-review") &&
                (ProcessInfo.processInfo.arguments.contains("--torve-watch-history-review") || ProcessInfo.processInfo.arguments.contains("--torve-watch-progress-review")) {
                NavigationStack { WatchlistScreen() }.environment(AppRouter()).preferredColorScheme(.dark)
            } else if ProcessInfo.processInfo.arguments.contains("--torve-functional-review") && ProcessInfo.processInfo.arguments.contains("--torve-audio-scanning-review") {
                NavigationStack { AppleTrackInspectionReview() }
            } else if ProcessInfo.processInfo.arguments.contains("--torve-functional-review") && ProcessInfo.processInfo.arguments.contains("--torve-metadata-settings-review") {
                NavigationStack { AddonManagerScreen() }
            } else if ProcessInfo.processInfo.arguments.contains("--torve-functional-review") && ProcessInfo.processInfo.arguments.contains("--torve-metadata-catalogue-review") {
                NavigationStack { CatalogScreen(mediaType: "movie") }.environment(AppRouter())
            } else if ProcessInfo.processInfo.arguments.contains("--torve-functional-review") && ProcessInfo.processInfo.arguments.contains("--torve-audio-scanning-settings-review") {
                NavigationStack { PlaybackSettingsScreen() }
            } else if ProcessInfo.processInfo.arguments.contains("--torve-functional-review") && ProcessInfo.processInfo.arguments.contains("--torve-source-discovery-review") {
                AppleSourceDiscoveryReview()
            } else if ProcessInfo.processInfo.arguments.contains("--torve-functional-review") && ProcessInfo.processInfo.arguments.contains("--torve-playback-review") {
                ApplePlaybackReview()
            } else if ProcessInfo.processInfo.arguments.contains("--torve-functional-review") && ProcessInfo.processInfo.arguments.contains("--torve-library-account-review") {
                AppleLibraryAccountReview()
            } else if ProcessInfo.processInfo.arguments.contains("--torve-functional-review") && ProcessInfo.processInfo.arguments.contains("--torve-schedule-navigation-review") {
                AppleScheduleNavigationReview()
            } else if ProcessInfo.processInfo.arguments.contains("--torve-functional-review") && ProcessInfo.processInfo.arguments.contains("--torve-provider-language-review") {
                AppleProviderLanguageReview()
                    .environment(\.locale, Locale(identifier: preferences.state.appLanguage.code))
            } else if ProcessInfo.processInfo.arguments.contains("--torve-functional-review") {
                ContentView().preferredColorScheme(preferences.colorScheme).environment(\.locale, Locale(identifier: preferences.state.appLanguage.code))
            } else {
                AppleSubscriptionGate { AppleFamilyGate { ContentView() } }.preferredColorScheme(preferences.colorScheme).environment(\.locale, Locale(identifier: preferences.state.appLanguage.code))
            }
            #else
            AppleSubscriptionGate { AppleFamilyGate { ContentView() } }.preferredColorScheme(preferences.colorScheme).environment(\.locale, Locale(identifier: preferences.state.appLanguage.code))
            #endif
        }
        .onChange(of: scenePhase) { _, phase in
            seerrAvailabilityTask?.cancel()
            seerrAvailabilityTask = nil
            guideTask?.cancel()
            guideTask = nil
            if phase == .background {
                BackgroundTaskService.scheduleTraktSync()
                BackgroundTaskService.scheduleEpisodeCheck()
                BackgroundTaskService.scheduleGuide()
            }
            if phase == .active {
                guideTask = Task { @MainActor in
                    do {
                        try await Task.sleep(for: .seconds(5))
                        while !Task.isCancelled {
                            BackgroundTaskService.checkGuideWhileActive()
                            try await Task.sleep(for: .seconds(3600))
                        }
                    } catch { return }
                }
                AppleArtworkCache.retryFailed()
                Task { @MainActor in
                    AppleDownloadController.shared.restore()
                    AppleOfflineDownloads.shared.refresh()
                }
                seerrAvailabilityTask = Task { @MainActor in
                    while !Task.isCancelled {
                        await SeerrGuestNotifications.shared.check()
                        do { try await Task.sleep(for: .seconds(120)) }
                        catch { return }
                    }
                }
            }
        }
    }
}
