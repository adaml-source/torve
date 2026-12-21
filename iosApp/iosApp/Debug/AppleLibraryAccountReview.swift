#if DEBUG && os(iOS)
import SwiftUI
import Foundation
import shared

/// An isolated local account for native library checks. Absent from Release.
/// Real account-scoped repositories and the production pairing persistence path are used.
/// Every Torve backend request is intercepted; no test token or server key leaves this process.
struct AppleLibraryAccountReview: View {
    private static let accountID = "native-local-library-review"
    @State private var ready = false
    @State private var finished = false
    @State private var failure: String?
    @ObservedObject private var preferences = ApplePreferencesStore.shared

    static func installBackendIsolation() {
        AppleLibraryBackendIsolation.install()
    }

    var body: some View {
        Group {
            if ready {
                ContentView().preferredColorScheme(preferences.colorScheme)
                    .environment(\.locale, Locale(identifier: preferences.state.appLanguage.code))
                    .overlay(alignment: .bottomTrailing) {
                        Button("End local check") { Task { await finish() } }
                            .font(.caption2).padding(4).background(.black)
                            .accessibilityIdentifier("libraryReview.end")
                    }
            } else if finished {
                Text("Local account cleared").accessibilityIdentifier("libraryReview.finished")
            } else if let failure {
                Text(failure).accessibilityIdentifier("libraryReview.failure")
            } else {
                ProgressView("Preparing local library check")
            }
        }.task {
            guard !ready, !finished, failure == nil else { return }
            do {
                let auth = AppleViewModels.shared.auth()
                guard (try await auth.getCurrentUser()) == nil else {
                    failure = "The local library check requires an empty simulator account."
                    return
                }
                let result = try await auth.signInViaPairing(
                    accessToken: "native-library-test-only-access", refreshToken: "native-library-test-only-refresh",
                    expiresInSeconds: 3600, userId: Self.accountID, email: "native-library@example.invalid",
                    displayName: "Local library check", isVerified: true, deviceId: nil)
                guard result.success, (try await auth.getAuthenticatedUser())?.id == Self.accountID else {
                    failure = "Could not establish the isolated local library account."
                    return
                }
                let intercepted = AppleLibraryBackendIsolation.pairingRequests
                _ = try? await AppleViewModels.shared.nativeFeatures().pairings()
                guard AppleLibraryBackendIsolation.pairingRequests > intercepted,
                      (try await auth.getAuthenticatedUser())?.id == Self.accountID else {
                    try? await auth.logout()
                    failure = "The local library check could not isolate its native backend client."
                    return
                }
                ready = true
            } catch { failure = "Could not prepare the local library check." }
        }
    }

    @MainActor private func finish() async {
        let auth = AppleViewModels.shared.auth()
        guard (try? await auth.getCurrentUser())?.id == Self.accountID else {
            failure = "The local library account changed unexpectedly."
            return
        }
        try? await auth.logout()
        guard (try? await auth.getCurrentUser()) == nil else { return }
        ready = false; finished = true
    }
}

#endif
