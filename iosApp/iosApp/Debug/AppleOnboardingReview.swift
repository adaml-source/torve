#if DEBUG && os(iOS)
import SwiftUI
import shared

/// Uses a fresh simulator and the real auth/gate UI. API requests are intercepted
/// by the existing URLProtocol before Ktor is initialized; no account is created remotely.
enum AppleOnboardingBackend {
    static let owner = "742a2c86-1903-4db2-8c72-42b093708ad4"
    private static let lock = NSLock()
    private static var verified = false
    private static var checks = 0
    private static var sends = 0
    private static var registrations = 0
    static func confirm() { lock.lock(); verified = true; lock.unlock() }
    static func response(path: String) -> (status: Int, data: Data) {
        lock.lock(); defer { lock.unlock() }
        let value: [String: Any]
        let status: Int
        if path == "/auth/register" || path == "/auth/refresh" {
            if path == "/auth/register" { registrations += 1 }
            status = 200
            value = ["user": ["id": owner, "email": "new-reader@example.invalid", "is_verified": verified],
                     "tokens": ["access_token": "onboarding-local-only-access", "refresh_token": "onboarding-local-only-refresh", "expires_in": 3600]]
        } else if path == "/me" {
            checks += 1; status = 200
            value = ["id": owner, "email": "new-reader@example.invalid", "display_name": "New reader", "is_verified": verified]
        } else if path == "/auth/resend-verification" {
            sends += 1; status = 200; value = ["success": true]
        } else if path == "/auth/logout" {
            status = 200; value = ["success": true]
        } else {
            status = 503; value = ["detail": "Isolated onboarding check has no remote service"]
        }
        return (status, try! JSONSerialization.data(withJSONObject: value))
    }
    static func evidence() -> [String: Any] {
        lock.lock(); defer { lock.unlock() }
        return ["serverVerified": verified, "verificationRequests": checks, "resendRequests": sends, "registrationRequests": registrations]
    }
}

struct AppleOnboardingReview: View {
    @State private var ready = false
    @State private var failure: String?
    @ObservedObject private var store = StoreKitManager.shared
    @ObservedObject private var preferences = ApplePreferencesStore.shared
    var body: some View {
        Group {
            if ready {
                AppleSubscriptionGate { ContentView() }
                    .overlay(alignment: .topTrailing) {
                        if store.needsEmailVerification {
                            Button("Confirm test email") { AppleOnboardingBackend.confirm() }
                                .font(.caption2).padding(12).background(.regularMaterial)
                                .padding(.trailing, 16).padding(.top, 8)
                                .accessibilityIdentifier("onboardingReview.confirm")
                        }
                    }
            } else if let failure { Text(failure) }
            else { ProgressView("Preparing isolated onboarding check") }
        }.preferredColorScheme(.dark)
            .task {
                do {
                    let auth = AppleViewModels.shared.auth()
                    let user = try await auth.getCurrentUser()
                    guard user == nil || user?.id == AppleOnboardingBackend.owner else {
                        failure = "This check requires an empty simulator."
                        return
                    }
                    if user == nil {
                        let result = try await auth.register(email: "new-reader@example.invalid",
                            password: "Local-fixture-only", displayName: "New reader")
                        guard result.success else { failure = "Could not prepare the local account."; return }
                    }
                    ready = true
                } catch { failure = "Could not prepare the local account." }
            }
            .task {
                while !Task.isCancelled {
                    var result = AppleOnboardingBackend.evidence()
                    result["needsVerification"] = store.needsEmailVerification
                    result["accountVerified"] = store.accountVerified
                    result["premiumAccess"] = store.hasAccess
                    result["ready"] = ready
                    result["catalogueEnabled"] = preferences.state.tmdbCatalogueEnabled
                    result["enrichmentEnabled"] = preferences.state.tmdbEnrichmentEnabled
                    result["catalogueChoicesLoaded"] = preferences.state.tmdbExtensionsLoaded
                    if ready && store.accountVerified {
                        let home = KoinViewModelFactory.homeViewModel()
                        let rawLogos = home.providerLogos.value
                        let logos = rawLogos as? NSDictionary
                        result["providerLogoCount"] = logos?.count ?? 0
                        result["providerLogoSwiftCount"] = (rawLogos as? [KotlinInt: String])?.count ?? 0
                        result["providerLogoKeyClass"] = logos?.allKeys.first.map { String(describing: type(of: $0)) } ?? "none"
                        result["homeLoading"] = (home.state.value as? HomeUiState)?.isLoading ?? true
                    }
                    if let directory = FileManager.default.urls(for: .documentDirectory, in: .userDomainMask).first,
                       let data = try? JSONSerialization.data(withJSONObject: result, options: .prettyPrinted) {
                        try? data.write(to: directory.appendingPathComponent("onboarding-review.json"), options: .atomic)
                    }
                    do { try await Task.sleep(for: .seconds(1)) } catch { return }
                }
            }
    }
}
#endif
