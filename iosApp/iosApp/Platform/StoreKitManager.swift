import Foundation
import Combine
import StoreKit
import UIKit
import shared

struct AppleSubscriptionDevice: Codable, Identifiable {
    let device_id: UUID
    let platform: String
    let display_name: String
    let current: Bool
    var id: UUID { device_id }
}

struct AppleSubscriptionAccess: Codable {
    let account_id: UUID
    let product_id: String
    let subscription_active: Bool
    let device_activated: Bool
    let access_allowed: Bool
    let device_limit: Int
    let device_limit_unlimited: Bool?
    let expires_at_ms: Int64?
    let verified_at_ms: Int64
    let lease_expires_at_ms: Int64?
    let devices: [AppleSubscriptionDevice]

    func validate(owner: UUID, currentDeviceID: UUID, expectedProductID: String) throws {
        guard account_id == owner, product_id == expectedProductID,
              !access_allowed || (device_activated && subscription_active && devices.contains(where: { $0.device_id == currentDeviceID && $0.current })) else {
            throw AppleSubscriptionError("The subscription service returned an inconsistent account status.")
        }
        if access_allowed {
            guard let lease = lease_expires_at_ms, let expiry = expires_at_ms,
                  lease > verified_at_ms, lease <= expiry, lease - verified_at_ms <= 86_400_000 else {
                throw AppleSubscriptionError("The subscription service returned an invalid offline allowance.")
            }
        }
    }

    func allowsAccess(owner: UUID, currentDeviceID: UUID, expectedProductID: String, at time: Int64) -> Bool {
        guard (try? validate(owner: owner, currentDeviceID: currentDeviceID, expectedProductID: expectedProductID)) != nil,
              access_allowed, let expiry = lease_expires_at_ms else { return false }
        return time >= verified_at_ms && time < expiry
    }
}

private struct AppleAccessLease: Codable {
    let deviceID: UUID
    let access: AppleSubscriptionAccess
    var clock: AppleSubscriptionClock? = nil
}

/// Apple purchases grant only Apple access. Android/Fire TV keep their own free access.
@MainActor final class StoreKitManager: ObservableObject {
    static let shared = StoreKitManager()
    static let productID = "com.torve.app.apple.monthly.5devices"
    @Published private(set) var accountID: UUID?
    @Published private(set) var isRestoringSession = true
    @Published private(set) var product: Product?
    @Published private(set) var productMessage: String?
    @Published private(set) var isLoadingProducts = false
    @Published private(set) var access: AppleSubscriptionAccess?
    @Published private(set) var checkoutReady = false
    @Published private(set) var isPurchasing = false
    @Published private(set) var isRefreshing = false
    @Published private(set) var message: String?
    @Published private(set) var accountEmail: String?
    @Published private(set) var accountVerified = false
    @Published private(set) var currentTime = Date()

    static let showDonationLinks = false
    static let donationURL = ""
    private let keychain = IOSKeychainSecretStore()
    private let auth = AppleViewModels.shared.auth()
    private var authCollector: Closeable?
    private var transactionsTask: Task<Void, Never>?
    private var startupTask: Task<Void, Never>?
    private let refreshGate = AppleSubscriptionRefreshGate()
    private var restoreExplanation: String?
    private var scope = 0
    private var accessClock: (serverTimeMs: Int64, uptime: TimeInterval)?
    private var responseClock: (owner: UUID, verifiedAt: Int64, clock: AppleSubscriptionClock, uptime: TimeInterval)?
    // This service is fixed: user-supplied media-server URLs must never receive auth or purchases.
    private let serviceURL = URL(string: "https://api.torve.app/me/apple-subscription")!
    private let session = URLSession(configuration: .ephemeral, delegate: AppleSubscriptionRedirectPolicy(), delegateQueue: nil)
    let deviceID: UUID

    private init() {
        let storage = IOSKeychainSecretStore()
        if let saved = storage.getString(key: "apple_subscription_device_id"), let value = UUID(uuidString: saved) {
            deviceID = value
        } else {
            let value = UIDevice.current.identifierForVendor ?? UUID()
            deviceID = value
            storage.putString(key: "apple_subscription_device_id", value: value.uuidString)
        }
        authCollector = FlowCollectorHelper.shared.collect(flow: auth.authUserFlow) { [weak self] value in
            let user = value as? AuthUser
            Task { @MainActor [weak self] in
                guard let self else { return }
                self.setAccount(user, startBootstrap: !self.isRestoringSession)
            }
        }
        startupTask = Task { [weak self] in
            guard let self else { return }
            // Local account/profile data can render before refresh, device registration
            // and provider health checks. Playback still requires a valid signed lease.
            let cached = try? await AppleViewModels.shared.nativeFeatures().prepareLocalSession()
            guard !Task.isCancelled else { return }
            setAccount(cached, startBootstrap: false)
            isRestoringSession = false
            // Purchase reconciliation must not wait for account settings,
            // playlists, integrations or provider health to finish restoring.
            let purchaseRefresh = Task { await self.refresh() }
            Task { try? await AppleViewModels.shared.startHealth() }
            _ = try? await AppleViewModels.shared.nativeFeatures().restore()
            guard !Task.isCancelled else { return }
            setAccount(auth.authUserFlow.value as? AuthUser)
            await purchaseRefresh.value
        }
        transactionsTask = Task { [weak self] in
            for await result in Transaction.updates {
                guard !Task.isCancelled else { return }
                do { try await self?.accept(result, activate: false) }
                catch { self?.message = error.localizedDescription }
            }
        }
    }

    deinit { authCollector?.close(); transactionsTask?.cancel(); startupTask?.cancel() }

    var hasAccess: Bool {
        guard accountVerified, let accountID, let access else { return false }
        let now = accessClock.map { $0.serverTimeMs + Int64(max(0, ProcessInfo.processInfo.systemUptime - $0.uptime) * 1000) }
            ?? Int64(currentTime.timeIntervalSince1970 * 1000)
        return access.allowsAccess(owner: accountID, currentDeviceID: deviceID, expectedProductID: Self.productID, at: now)
    }

    func tick() { currentTime = Date() }

    var needsEmailVerification: Bool { accountEmail != nil && !accountVerified }

    func checkEmailVerification() async -> Bool {
        guard needsEmailVerification else { return accountVerified }
        let generation = scope
        let verified = (try? await auth.checkVerificationStatus()) == true
        guard scope == generation else { return accountVerified }
        setAccount(try? await auth.getCurrentUser())
        return verified && accountVerified
    }

    func resendVerificationEmail() async -> String? {
        guard needsEmailVerification, let email = accountEmail else { return nil }
        do {
            let result = try await auth.resendVerification(email: email)
            return result.success ? nil : result.error ?? "Could not send the email. Try again."
        } catch { return "Could not send the email. Check your connection and try again." }
    }

    private func setAccount(_ user: AuthUser?, startBootstrap: Bool = true) {
        let owner = user.flatMap { UUID(uuidString: $0.id) }
        let wasVerified = accountVerified
        accountEmail = user?.email
        accountVerified = user?.isVerified == true
        // Verification can change while the account ID stays the same.
        guard owner != accountID || wasVerified != accountVerified else { return }
        scope += 1
        refreshGate.cancel()
        restoreExplanation = nil
        accountID = owner
        AppleCloudBackupStore.shared.sessionChanged(owner: owner)
        AppleAccountSyncStore.shared.sessionChanged(signedIn: owner != nil)
        #if os(iOS)
        EpisodeNotificationService.shared.cancelAllEpisodeNotifications()
        AppleDownloadController.shared.restore()
        #endif
        access = nil
        accessClock = nil; responseClock = nil
        checkoutReady = false
        isPurchasing = false
        isRefreshing = false
        message = nil
        tick()
        if accountVerified, let owner, let saved = keychain.getString(key: leaseKey(owner)),
           let data = Data(base64Encoded: saved), let lease = try? JSONDecoder().decode(AppleAccessLease.self, from: data),
           lease.deviceID == deviceID, lease.access.account_id == owner {
            access = lease.access
            if let clock = lease.clock {
                if let serverTime = clock.restoredServerTime(localTimeMs: Int64(Date().timeIntervalSince1970 * 1000)) {
                    accessClock = (serverTime, ProcessInfo.processInfo.systemUptime)
                } else { access = nil }
            }
        }
        if startBootstrap, owner != nil && accountVerified {
            Task { await refresh() }
            Task { _ = try? await AppleViewModels.shared.nativeFeatures().bootstrap() }
        }
    }

    func loadProducts() async {
        guard !isLoadingProducts else { return }
        isLoadingProducts = true
        defer { isLoadingProducts = false }
        do {
            let available = try await Product.products(for: [Self.productID])
            guard let candidate = available.first(where: { $0.id == Self.productID }),
                  candidate.type == .autoRenewable, let period = candidate.subscription?.subscriptionPeriod,
                  period.unit == .month, period.value == 1 else {
                product = nil
                productMessage = "Subscription pricing is not available yet. Please try again later."
                return
            }
            product = candidate
            productMessage = nil
        } catch {
            product = nil
            productMessage = "Could not load App Store pricing. Please try again."
        }
    }

    func refresh(afterCurrent: Bool = false) async {
        guard accountVerified, let owner = accountID else { return }
        let generation = scope
        await refreshGate.run(generation: generation, afterCurrent: afterCurrent) { [weak self] in
            await self?.reconcile(owner: owner, generation: generation)
        }
    }

    private func reconcile(owner: UUID, generation: Int) async {
        guard accountVerified, accountID == owner, scope == generation, !Task.isCancelled else { return }
        isRefreshing = true
        checkoutReady = false
        defer { if scope == generation { isRefreshing = false } }
        do {
            var foundCurrentPurchase = false
            var foundForeignPurchase = false
            restoreExplanation = nil
            // Reconcile a pending or renewed purchase without reactivating a revoked device automatically.
            for await result in Transaction.currentEntitlements {
                if case .verified(let transaction) = result, transaction.productID == Self.productID {
                    if transaction.appAccountToken == owner {
                        foundCurrentPurchase = true
                        try await accept(result, activate: false)
                    } else { foundForeignPurchase = true }
                }
            }
            if !foundCurrentPurchase {
                if foundForeignPurchase {
                    restoreExplanation = "This Apple purchase belongs to another Torve account. Sign in to the Torve account used to subscribe."
                } else if let latest = await Transaction.latest(for: Self.productID),
                          case .verified(let transaction) = latest, transaction.appAccountToken == owner,
                          transaction.environment == .sandbox, let expiry = transaction.expirationDate, expiry <= Date() {
                    restoreExplanation = "Your Apple test subscription has expired. Restore Purchases cannot renew an expired subscription. Start a new test subscription in TestFlight."
                }
            }
            let state = try await request(method: "GET", query: "device_id=\(deviceID.uuidString)", owner: owner)
            guard scope == generation else { return }
            apply(state)
            checkoutReady = true
            message = nil
        } catch is CancellationError { }
          catch {
            guard scope == generation else { return }
            message = error.localizedDescription
            // A server denial clears the lease in apply(). A connection failure keeps its bounded offline lease.
        }
        tick()
    }

    func subscribe() async {
        guard accountVerified, !isPurchasing, checkoutReady, let product, let owner = accountID else { return }
        let generation = scope
        isPurchasing = true
        message = nil
        defer { if scope == generation { isPurchasing = false } }
        do {
            // Check service readiness and an existing subscription before presenting a charge.
            let state = try await request(method: "GET", query: "device_id=\(deviceID.uuidString)", owner: owner)
            guard scope == generation else { return }
            apply(state)
            if state.subscription_active { try await activateCurrentDevice(owner: owner); return }
            let result = try await product.purchase(options: [.appAccountToken(owner)])
            guard scope == generation else { return }
            switch result {
            case .success(let verification): try await accept(verification, activate: true)
            case .pending: message = "Purchase awaiting Apple's approval. Access updates when it is approved."
            case .userCancelled: break
            @unknown default: message = "The purchase is not complete. Restore purchases to check its status."
            }
        } catch { if scope == generation { message = error.localizedDescription } }
    }

    func restorePurchases() async {
        guard accountVerified, accountID != nil else {
            message = "Sign in to your verified Torve account before restoring purchases."
            return
        }
        guard !isPurchasing else { return }
        let generation = scope
        isPurchasing = true
        defer { if scope == generation { isPurchasing = false } }
        do {
            try await AppStore.sync()
            // A refresh that started before sync may have read the old StoreKit list.
            await refresh(afterCurrent: true)
            guard scope == generation, let owner = accountID else { return }
            if access?.subscription_active == true {
                try await activateCurrentDevice(owner: owner)
                if hasAccess { message = "Purchases restored. Premium is active on this device." }
                else { message = "Your purchase was found, but Torve could not confirm access. Tap Refresh access to check again." }
            }
            else if checkoutReady { message = restoreExplanation ?? "No active subscription found. Use the Apple Account and Torve account used to subscribe." }
            else if message == nil { message = "Apple synced purchases, but Torve could not finish checking access. Check your connection and try again." }
        } catch { if scope == generation { message = error.localizedDescription } }
    }

    private func accept(_ result: VerificationResult<Transaction>, activate: Bool) async throws {
        guard case .verified(let transaction) = result else { throw AppleSubscriptionError("Apple could not verify this purchase.") }
        guard accountVerified, let owner = accountID, transaction.productID == Self.productID, transaction.appAccountToken == owner else { return }
        let generation = scope
        if (transaction.revocationDate != nil || transaction.isUpgraded) &&
            AppleSubscriptionLeasePolicy.affectedByRevocation(
                transactionExpiry: transaction.expirationDate.map { Int64($0.timeIntervalSince1970 * 1000) }, leaseExpiry: access?.expires_at_ms) {
            access = nil
            keychain.removeKey(key: leaseKey(owner))
        }
        let state = try await request(method: "POST", suffix: "/verify",
            body: ["signed_transaction": result.jwsRepresentation, "device_id": deviceID.uuidString], owner: owner)
        guard scope == generation else { return }
        apply(state)
        // Durable verification precedes finish(), including on additional Apple devices.
        await transaction.finish()
        if activate && state.subscription_active { try await activateCurrentDevice(owner: owner) }
    }

    func useOnThisDevice() async {
        guard accountVerified, let owner = accountID, !isPurchasing else { return }
        let generation = scope
        isPurchasing = true
        defer { if scope == generation { isPurchasing = false } }
        do { try await activateCurrentDevice(owner: owner); message = nil }
        catch { if scope == generation { message = error.localizedDescription } }
    }

    private func activateCurrentDevice(owner: UUID) async throws {
        let generation = scope
        #if os(tvOS)
        let platform = "tvos"
        #else
        let platform = UIDevice.current.userInterfaceIdiom == .pad ? "ipados" : "ios"
        #endif
        let state = try await request(method: "POST", suffix: "/devices/activate",
            body: ["device_id": deviceID.uuidString, "platform": platform,
                   "display_name": String(UIDevice.current.name.prefix(100))], owner: owner)
        guard scope == generation else { return }
        apply(state)
    }

    func removeDevice(_ device: AppleSubscriptionDevice) async {
        guard let owner = accountID, !isPurchasing else { return }
        let generation = scope
        isPurchasing = true
        defer { if scope == generation { isPurchasing = false } }
        do {
            let state = try await request(method: "DELETE", suffix: "/devices/\(device.device_id.uuidString)",
                query: "current_device_id=\(deviceID.uuidString)", owner: owner)
            guard scope == generation else { return }
            apply(state)
            message = nil
        } catch { if scope == generation { message = error.localizedDescription } }
    }

    func authenticate(email: String, password: String, register: Bool) async {
        guard !isPurchasing else { return }
        isPurchasing = true
        defer { isPurchasing = false }
        do {
            let result: AuthResult
            if register { result = try await auth.register(email: email.trimmingCharacters(in: .whitespacesAndNewlines), password: password, displayName: nil) }
            else { result = try await auth.login(email: email.trimmingCharacters(in: .whitespacesAndNewlines), password: password) }
            guard result.success else { throw AppleSubscriptionError(result.error ?? "Could not sign in.") }
            setAccount(result.user)
        } catch { message = error.localizedDescription }
    }

    func signOut() async {
        do {
            try await AppleViewModels.shared.accountSession().signOut()
            try await auth.logout()
            setAccount(nil)
        } catch { message = "Could not finish signing out. Please try again." }
    }

    func deleteAccount() async {
        guard !isPurchasing else { return }
        isPurchasing = true
        defer { isPurchasing = false }
        do {
            let result = try await auth.deleteAccount()
            guard result.success else { throw AppleSubscriptionError(result.error ?? "Could not delete the account.") }
            if let owner = accountID { keychain.removeKey(key: leaseKey(owner)) }
            setAccount(nil)
        } catch { message = error.localizedDescription }
    }

    private func apply(_ state: AppleSubscriptionAccess) {
        let observation = responseClock.flatMap { $0.owner == accountID && $0.verifiedAt == state.verified_at_ms ? $0 : nil }
        let clock = observation?.clock
        if let observation { accessClock = (observation.clock.serverAtReceiptMs, observation.uptime) }
        access = state
        tick()
        guard let owner = accountID else { return }
        if state.access_allowed, let encoded = try? JSONEncoder().encode(AppleAccessLease(deviceID: deviceID, access: state, clock: clock)) {
            keychain.putString(key: leaseKey(owner), value: encoded.base64EncodedString())
        } else { keychain.removeKey(key: leaseKey(owner)) }
    }

    private func leaseKey(_ owner: UUID) -> String { "apple_subscription_lease:\(owner.uuidString)" }

    private func request(method: String, suffix: String = "", query: String = "", body: [String: String]? = nil, owner: UUID, retryAuthentication: Bool = true) async throws -> AppleSubscriptionAccess {
        guard accountVerified, accountID == owner, let token = try await auth.getValidAccessToken(),
              accountVerified, accountID == owner else {
            throw AppleSubscriptionError("Sign in to your Torve account to continue.")
        }
        let url = URL(string: serviceURL.absoluteString + suffix + (query.isEmpty ? "" : "?" + query))!
        var request = URLRequest(url: url)
        request.httpMethod = method
        request.timeoutInterval = 20
        request.setValue("Bearer \(token)", forHTTPHeaderField: "Authorization")
        if let body {
            request.httpBody = try JSONSerialization.data(withJSONObject: body)
            request.setValue("application/json", forHTTPHeaderField: "Content-Type")
        }
        let sentAt = ProcessInfo.processInfo.systemUptime
        let (data, response) = try await session.data(for: request)
        guard accountID == owner else { throw AppleSubscriptionError("The signed-in account changed. Please try again.") }
        guard let http = response as? HTTPURLResponse else { throw AppleSubscriptionError("Could not reach the subscription service.") }
        guard (200..<300).contains(http.statusCode) else {
            let fields = try? JSONSerialization.jsonObject(with: data) as? [String: Any]
            let detail = fields?["detail"]
            if http.statusCode == 401, retryAuthentication {
                let refreshed = try await auth.refreshTokens()
                try Task.checkCancellation()
                guard accountID == owner else { throw AppleSubscriptionError("The signed-in account changed. Please try again.") }
                if refreshed.success {
                    return try await self.request(method: method, suffix: suffix, query: query, body: body, owner: owner, retryAuthentication: false)
                }
            }
            // Authentication/network failures are not a purchase revocation.
            // A validated access_allowed=false response still clears the bounded lease in apply().
            throw AppleSubscriptionError((detail as? String) ?? (detail as? [String: Any])?["message"] as? String ?? "Could not verify subscription access. Please try again later.")
        }
        let state = try JSONDecoder().decode(AppleSubscriptionAccess.self, from: data)
        try state.validate(owner: owner, currentDeviceID: deviceID, expectedProductID: Self.productID)
        responseClock = (owner, state.verified_at_ms, AppleSubscriptionClock.received(verifiedAtMs: state.verified_at_ms,
            localTimeMs: Int64(Date().timeIntervalSince1970 * 1000), roundTripSeconds: ProcessInfo.processInfo.systemUptime - sentAt), ProcessInfo.processInfo.systemUptime)
        return state
    }
}

private struct AppleSubscriptionError: LocalizedError {
    let text: String
    init(_ text: String) { self.text = text }
    var errorDescription: String? { text }
}

final class AppleSubscriptionRedirectPolicy: NSObject, URLSessionTaskDelegate {
    func urlSession(_ session: URLSession, task: URLSessionTask, willPerformHTTPRedirection response: HTTPURLResponse,
                    newRequest request: URLRequest, completionHandler: @escaping (URLRequest?) -> Void) {
        completionHandler(nil)
    }
}
