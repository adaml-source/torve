#if DEBUG && os(iOS)
import SwiftUI
import shared

/// Uses production view models with an isolated simulator account. Never included in Release.
struct AppleFamilySearchReview: View {
    @State private var ready = false
    @State private var failure: String?
    @StateObject private var search = SearchViewModelWrapper()
    @ObservedObject private var family = AppleFamilyStore.shared
    private var mode: String { ProcessInfo.processInfo.arguments.first(where: { $0.hasPrefix("--torve-review-mode=") })?.replacingOccurrences(of: "--torve-review-mode=", with: "") ?? "search" }
    var body: some View {
        Group {
            if let failure { Text(failure) }
            else if ready {
                if mode == "filters" { SearchFilterSheet(wrapper: search) }
                else if ["family-off", "family-editor", "family-copy"].contains(mode) { NavigationStack { AppleFamilyControlsScreen() } }
                else { NavigationStack { AppleFamilyGate { SearchScreen() } }.environment(AppRouter()) }
            } else { ProgressView("Preparing isolated Family & Search check") }
        }.preferredColorScheme(.dark).task {
            guard !ready else { return }
            do {
                let auth = AppleViewModels.shared.auth()
                let args = ProcessInfo.processInfo.arguments
                func value(_ key: String, fallback: String) -> String { args.first(where: { $0.hasPrefix(key + "=") })?.replacingOccurrences(of: key + "=", with: "") ?? fallback }
                let account = value("--torve-review-account", fallback: "native-local-library-review")
                let access = value("--torve-review-token", fallback: "native-library-test-only-access")
                let refresh = value("--torve-review-refresh", fallback: "native-library-test-only-refresh")
                if (try await auth.getCurrentUser()) == nil {
                    let result = try await auth.signInViaPairing(accessToken: access, refreshToken: refresh, expiresInSeconds: 3600, userId: account, email: "native-library@example.invalid", displayName: "Local Family & Search check", isVerified: true, deviceId: nil)
                    guard result.success else { failure = "Isolated account setup failed."; return }
                }
                guard (try await auth.getAuthenticatedUser())?.id == account else { failure = "This check requires an isolated simulator."; return }
                ApplePreferencesStore.shared.vm.setTmdbCatalogueEnabled(enabled: true)
                family.vm.refresh()
                await waitForFamily()
                recordFamilyStep("refresh")
                if family.state.access.configuration.enabled {
                    family.vm.authorize(pin: "2468"); await waitForFamily(); recordFamilyStep("authorize")
                    family.vm.disable(); await waitForFamily(); recordFamilyStep("disable")
                }
                if mode.hasPrefix("family-") && mode != "family-off" {
                    family.vm.enable(pin: "2468", confirmation: "2468"); await waitForFamily(); recordFamilyStep("enable")
                    if !family.state.profiles.contains(where: { $0.name == "Jamie" }) { family.vm.createProfile(name: "Jamie"); await waitForFamily() }
                    guard let child = family.state.profiles.first(where: { $0.name == "Jamie" }) else { failure = "Child setup failed. " + (family.state.error ?? family.state.access.syncError ?? "No profiles returned"); return }
                    family.vm.beginEdit(id: child.id)
                    family.vm.setKids(value: true)
                    family.vm.setCountry(country: "US"); family.vm.setMaximumAge(age: 12)
                    if !family.state.draftRules.allowedSources.contains("catalogue") { family.vm.toggleSource(key: "catalogue") }
                    if mode == "family-copy" { family.vm.cancelEdit(); family.vm.beginCopyConnections(); await waitForFamily(); family.vm.setCopySource(id: "default"); await waitForFamily(); family.vm.setCopyTarget(id: child.id) }
                    else if mode == "family-editor" { family.vm.preview(); await waitForFamily() }
                    else {
                        family.vm.saveEditor(); await waitForFamily()
                        if mode == "family-kids" { family.vm.selectProfile(id: child.id); await waitForFamily() }
                        else { family.vm.selectProfile(id: "default"); await waitForFamily(); family.vm.lock() }
                    }
                }
                search.viewModel.clearFilters(); search.viewModel.setAiSearchEnabled(enabled: false)
                search.viewModel.clearSearch()
                if mode == "movies" {
                    search.viewModel.selectCategory(category: "movie")
                    AppleViewModels.shared.nativeFeatures().searchFilterAdvanced(vm: search.viewModel, type: "movie", imdb: 0, tmdb: 8, from: 2000, to: 2026, sort: "IMDB_SCORE_DESC", genres: "80", runtime: "", certification: "", country: "US")
                } else if mode == "people" { search.viewModel.selectCategory(category: "people"); search.viewModel.updateQuery(query: "Tom Holland") }
                else if mode == "lists" || mode == "list-detail" { search.viewModel.selectCategory(category: "lists") }
                else if mode == "sources" { search.viewModel.selectCategory(category: "sources") }
                else { search.viewModel.selectCategory(category: "all"); search.viewModel.ensureDiscovery() }
                ready = true
                Task { @MainActor in
                    try? await Task.sleep(for: .seconds(25))
                    let access = family.state.access
                    let items = search.state.displayItems
                    let report: [String: Any] = ["mode": mode, "isKids": access.isKids, "needsUnlock": access.needsUnlock,
                        "titles": items.count, "allTitlesAllowed": items.allSatisfy { family.vm.controls.allows(item: $0, source: $0.familySourceKey) },
                        "profile": access.activeProfileId]
                    if let data = try? JSONSerialization.data(withJSONObject: report, options: [.sortedKeys]) {
                        try? data.write(to: FileManager.default.urls(for: .documentDirectory, in: .userDomainMask)[0].appendingPathComponent("family-search-review-" + mode + ".json"))
                    }
                }
            } catch { failure = "Could not prepare the isolated native check." }
        }
    }
    private func recordFamilyStep(_ step: String) {
        let access = family.state.access
        let record: [String: Any] = ["step": step, "loaded": access.loaded, "enabled": access.configuration.enabled,
            "owner": access.configuration.accountId, "parentAuthorized": access.parentAuthorized,
            "profiles": family.state.profiles.map { $0.name }, "error": family.state.error ?? "", "syncError": access.syncError ?? ""]
        if let data = try? JSONSerialization.data(withJSONObject: record, options: [.sortedKeys]) {
            try? data.write(to: FileManager.default.urls(for: .documentDirectory, in: .userDomainMask)[0].appendingPathComponent("family-sync-step-" + step + ".json"))
        }
    }
    private func waitForFamily() async {
        try? await Task.sleep(for: .milliseconds(150))
        for _ in 0..<150 {
            if family.state.access.loaded && !family.state.busy { return }
            try? await Task.sleep(for: .milliseconds(100))
        }
    }
}
#endif
