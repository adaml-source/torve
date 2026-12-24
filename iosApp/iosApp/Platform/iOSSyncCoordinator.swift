import Foundation
import Combine
import UIKit
import shared

// MARK: - Sync Account State

struct SyncAccountState: Equatable {
    var isLoading: Bool = false
    var isAuthenticated: Bool = false
    var userId: String? = nil
    var userEmail: String? = nil
    var profileName: String? = nil
    var hasPin: Bool = false
    var deviceId: String? = nil
    var devices: [SyncDeviceDto] = []
    var pairingCode: SyncPairingCodeResponse? = nil
    var pairingStatus: String? = nil
    var claimingTVCode = false
    var wsStatus: String = "local-only"
    var recentEvents: [String] = []
    var error: String? = nil

    static func == (lhs: SyncAccountState, rhs: SyncAccountState) -> Bool {
        lhs.isLoading == rhs.isLoading &&
        lhs.isAuthenticated == rhs.isAuthenticated &&
        lhs.userId == rhs.userId &&
        lhs.deviceId == rhs.deviceId &&
        lhs.devices == rhs.devices &&
        lhs.error == rhs.error &&
        lhs.pairingCode?.code == rhs.pairingCode?.code &&
        lhs.pairingStatus == rhs.pairingStatus &&
        lhs.claimingTVCode == rhs.claimingTVCode &&
        lhs.wsStatus == rhs.wsStatus &&
        lhs.profileName == rhs.profileName
    }
}

// MARK: - Inbound Events

enum SyncInboundEvent {
    case searchPush(query: String, filters: [String: String], issuedByDeviceId: String?)
    case playbackIntent(contentId: String, providerTarget: String, positionMs: Int64,
                        mediaType: String?, audio: String?, subtitles: String?, issuedByDeviceId: String?)
    case settingsPush(categories: [String], payloadJson: String, issuedByDeviceId: String?)
}

// MARK: - Sync Coordinator

final class iOSSyncCoordinator: ObservableObject {
    static let shared = iOSSyncCoordinator()
    @Published var state: SyncAccountState
    let inboundEvents = PassthroughSubject<SyncInboundEvent, Never>()

    private let defaults = UserDefaults.standard
    private let encoder = JSONEncoder()
    private let decoder = JSONDecoder()
    private let auth = AppleViewModels.shared.auth()
    private let features = AppleViewModels.shared.nativeFeatures()
    private var authCollector: Closeable?
    private var pairingIDs: [String: String] = [:]
    private var accountGeneration = UUID()
    private var seenEvents = Set<String>()

    private let lanServer = iOSLanSyncServer()
    private lazy var lanDiscovery = iOSLanSyncDiscovery(selfServiceNameHint: localServiceNameHint())
    private let lanHttpClient = iOSLanSyncHttpClient()
    private let webSocketManager = iOSWebSocketManager()

    private let peerQueue = DispatchQueue(label: "com.torve.sync.peers")
    private var endpointByDeviceId: [String: LanResolvedService] = [:]
    private var serviceNameByDeviceId: [String: String] = [:]
    private var serviceByName: [String: LanResolvedService] = [:]
    private var lanReady = false

    private var cancellables = Set<AnyCancellable>()

    // MARK: - Keys

    private static let prefsName = "torve_sync_local_state"
    private static let keyProfileName = "torve_local_profile_name"
    private static let keyProfilePinHash = "torve_local_profile_pin_hash"
    private static let keySelfDeviceId = "torve_self_device_id"
    private static let keyDevicesJson = "torve_paired_devices_json"
    private static let keyPendingPairCode = "torve_pending_pair_code"
    private static let keyPendingPairExpiresAt = "torve_pending_pair_expires_at"

    private static let eventSearchPush = "SEARCH_PUSH"
    private static let eventPlaybackIntent = "PLAYBACK_INTENT"
    private static let eventPlaybackSourceIntent = "PLAYBACK_SOURCE_INTENT"
    private static let eventSettingsPush = "SETTINGS_PUSH"

    // MARK: - Init

    init() {
        self.state = SyncAccountState()
        self.state.deviceId = installationId()
        setupLanServer()
        startLanTransport()
        setupLanDiscoveryListeners()

        authCollector = FlowCollectorHelper.shared.collect(flow: auth.authUserFlow) { [weak self] value in
            Task { @MainActor in
                guard let self else { return }
                let user = value as? AuthUser
                if self.state.userId != user?.id {
                    self.accountGeneration = UUID()
                    self.pairingIDs = [:]; self.seenEvents = []
                    self.peerQueue.sync { self.endpointByDeviceId = [:]; self.serviceNameByDeviceId = [:] }
                    self.state = SyncAccountState(deviceId: self.installationId())
                }
                self.state.isAuthenticated = user != nil; self.state.userId = user?.id; self.state.userEmail = user?.email
                await self.loadDevices()
            }
        }
    }

    // MARK: - Installation ID

    func installationId() -> String { auth.currentDeviceRegistration().installation_id }

    // MARK: - Local Profile

    func clearLocalProfile() { Task { try? await auth.logout() } }

    func login(email: String, password: String) { Task { let result = try? await auth.login(email: email, password: password); await MainActor.run { state.error = result?.success == true ? nil : result?.error ?? "Could not sign in." } } }

    func register(email: String, password: String) { Task { let result = try? await auth.register(email: email, password: password, displayName: nil); await MainActor.run { state.error = result?.success == true ? nil : result?.error ?? "Could not create an account." } } }

    func logout() {
        clearLocalProfile()
    }

    // MARK: - Devices

    @MainActor func loadDevices() async {
        let generation = accountGeneration
        state.isLoading = true
        guard let user = try? await auth.getAuthenticatedUser() else { state.isLoading = false; state.devices = []; return }
        do {
            let pairs = try await features.pairings()
            guard generation == accountGeneration else { return }
            let peers = pairs.filter { $0.resolvedPairingState() == "paired" && $0.revokedAt == nil }
            pairingIDs = Dictionary(peers.map { ($0.resolvedDeviceId(), $0.resolvedPairingId()) }, uniquingKeysWith: { _, new in new })
            state.devices = ensureSelfDevice(peers.map { pair in
                SyncDeviceDto(id: pair.resolvedDeviceId(), installationId: pair.resolvedInstallationId(), deviceName: pair.resolvedDeviceName(), deviceType: pair.resolvedDeviceType(), platform: pair.resolvedPlatform(), lastSeenAt: pair.resolvedLastSeenAt(), revokedAt: pair.revokedAt)
            }, selfDeviceId: installationId())
            state.userId = user.id; state.userEmail = user.email; state.isAuthenticated = true
            state.deviceId = installationId(); state.error = nil; state.wsStatus = onlineTransportStatus()
            await refreshKnownPeers()
        } catch { if generation == accountGeneration { state.error = "Could not load paired devices. Check the Torve connection and retry." } }
        if generation == accountGeneration { state.isLoading = false }
    }

    func refreshDevices() {
        Task {
            await loadDevices()
            await refreshKnownPeers()
        }
    }

    func revokeDevice(_ deviceId: String) {
        guard let pairingID = pairingIDs[deviceId] else { state.error = "This pairing is unavailable."; return }
        Task { do { try await features.revokePair(id: pairingID); await loadDevices() } catch { await MainActor.run { state.error = "Could not remove this pairing. Try again." } } }
    }

    func targetDevices(includeSelf: Bool = false) -> [SyncDeviceDto] {
        state.devices.filter { $0.revokedAt == nil && (includeSelf || $0.installationId != installationId()) }
    }

    // MARK: - Send Events

    func sendSearchPush(targetDeviceId: String, query: String, filters: [String: String] = [:]) async -> Result<String, Error> {
        let trimmed = query.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else {
            return .failure(SyncCoordinatorError.blankInput("Query is blank"))
        }
        guard state.isAuthenticated else {
            return .failure(SyncCoordinatorError.notAuthenticated)
        }
        guard let target = state.devices.first(where: { $0.id == targetDeviceId && $0.revokedAt == nil }) else {
            return .failure(SyncCoordinatorError.targetNotPaired)
        }
        let eventId = UUID().uuidString
        appendRecentEvent("search_push:\(eventId):\(target.deviceName):\(trimmed)")

        if target.id == state.deviceId {
            inboundEvents.send(.searchPush(query: trimmed, filters: filters, issuedByDeviceId: state.deviceId))
            return .success(eventId)
        }
        guard let endpoint: LanResolvedService = peerQueue.sync(execute: { endpointByDeviceId[target.installationId] ?? endpointByDeviceId[target.id] }) else {
            return .failure(SyncCoordinatorError.targetNotReachable)
        }
        let event = LanEventEnvelope(
            eventId: eventId,
            eventType: Self.eventSearchPush,
            sourceDeviceId: state.deviceId ?? "",
            targetDeviceId: target.installationId,
            payload: AnyCodable(encodeToDictionary(SyncSearchPushPayload(query: trimmed, filters: filters, issuedByDeviceId: state.deviceId)))
        )
        let result = await lanHttpClient.sendEvent(service: endpoint, event: event)
        switch result {
        case .success(let response) where response.status == "ok":
            return .success(eventId)
        case .success(let response):
            return .failure(SyncCoordinatorError.remoteError(response.message ?? "Failed to send search push"))
        case .failure(let error):
            return .failure(error)
        }
    }

    func sendPlaybackIntent(
        targetDeviceId: String, contentId: String, providerTarget: String,
        positionMs: Int64, mediaType: String? = nil, audio: String? = nil, subtitles: String? = nil,
        extendedRequest: Bool = false
    ) async -> Result<String, Error> {
        let trimmed = contentId.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else {
            return .failure(SyncCoordinatorError.blankInput("Content id is blank"))
        }
        guard state.isAuthenticated else {
            return .failure(SyncCoordinatorError.notAuthenticated)
        }
        guard let target = state.devices.first(where: { $0.id == targetDeviceId && $0.revokedAt == nil }) else {
            return .failure(SyncCoordinatorError.targetNotPaired)
        }
        let eventId = UUID().uuidString
        let safePos = max(positionMs, 0)
        appendRecentEvent("playback_intent:\(eventId):\(target.deviceName):\(trimmed)@\(safePos)")

        if target.id == state.deviceId {
            inboundEvents.send(.playbackIntent(
                contentId: trimmed, providerTarget: providerTarget, positionMs: safePos,
                mediaType: mediaType, audio: audio, subtitles: subtitles, issuedByDeviceId: state.deviceId
            ))
            return .success(eventId)
        }
        guard let endpoint: LanResolvedService = peerQueue.sync(execute: { endpointByDeviceId[target.installationId] ?? endpointByDeviceId[target.id] }) else {
            return .failure(SyncCoordinatorError.targetNotReachable)
        }
        let payload = SyncPlaybackIntentPayload(
            contentId: trimmed, providerTarget: providerTarget, positionMs: safePos,
            mediaType: mediaType, audio: audio, subtitles: subtitles, issuedByDeviceId: state.deviceId
        )
        let event = LanEventEnvelope(
            eventId: eventId,
            eventType: extendedRequest ? Self.eventPlaybackSourceIntent : Self.eventPlaybackIntent,
            sourceDeviceId: state.deviceId ?? "",
            targetDeviceId: target.installationId,
            payload: AnyCodable(encodeToDictionary(payload))
        )
        let result = await lanHttpClient.sendEvent(service: endpoint, event: event)
        switch result {
        case .success(let response) where response.status == "ok":
            return .success(eventId)
        case .success(let response):
            if extendedRequest && response.message?.contains(Self.eventPlaybackSourceIntent) == true {
                return .failure(SyncCoordinatorError.remoteError("Update Torve on this TV for this playback request."))
            }
            return .failure(SyncCoordinatorError.remoteError(response.message ?? "Failed to transfer playback"))
        case .failure(let error):
            return .failure(error)
        }
    }

    // MARK: - Pairing

    @MainActor func clearTVCodeFeedback() {
        state.pairingStatus = nil
        state.error = nil
    }
    @MainActor func claimPairingCode(_ code: String) { claimTVCode(code, signIn: false) }
    @MainActor func signInTV(_ code: String) { claimTVCode(code, signIn: true) }
    @MainActor private func claimTVCode(_ code: String, signIn: Bool) {
        guard !state.claimingTVCode else { return }
        clearTVCodeFeedback()
        let value = normalizePairingCode(code)
        guard state.isAuthenticated, value.count == 6 else { state.error = "Sign in and enter the TV's six-character code."; return }
        let generation = accountGeneration
        state.claimingTVCode = true
        Task {
            guard generation == accountGeneration else { return }
            defer { if generation == accountGeneration { state.claimingTVCode = false } }
            do {
                let status = try await features.claimPair(code: value, signIn: signIn)
                guard generation == accountGeneration else { return }
                if signIn && status != "claimed" {
                    state.error = "Could not sign in the TV. Check the code and your device limit."
                    return
                }
                state.pairingStatus = signIn ? "TV signed in." : "Pairing: \(status)"
                await loadDevices()
            } catch {
                guard generation == accountGeneration else { return }
                state.error = signIn ? "Could not sign in the TV. Check the code and your device limit."
                    : "Could not pair this device. Check that the code is current and your account supports pairing."
            }
        }
    }

    func clearError() {
        state.error = nil
    }

    // MARK: - LAN Transport

    private func setupLanServer() {
        lanServer.selfDeviceProvider = { [weak self] in
            guard let self = self else {
                return SyncDeviceDto(id: "unknown", installationId: "", deviceName: "iOS", deviceType: "mobile", platform: "ios", lastSeenAt: "", revokedAt: nil)
            }
            return self.buildSelfDevice(self.getOrCreateSelfDeviceId())
        }
        lanServer.onPairClaim = { [weak self] request in
            self?.handleInboundPairClaim(request) ?? LanPairClaimResponse(status: "error", message: "Not ready")
        }
        lanServer.onInboundEvent = { [weak self] event in
            self?.handleInboundLanEvent(event) ?? LanStatusResponse(status: "error", message: "Not ready")
        }
    }

    private func startLanTransport() {
        do {
            lanServer.onReady = { [weak self] port in
                guard let self else { return }
                self.lanDiscovery.start(port: port)
                self.lanReady = true
                self.state.wsStatus = self.onlineTransportStatus()
            }
            try lanServer.startIfNeeded()
        } catch {
            lanReady = false
            state.wsStatus = "local-lan-error"
            state.error = "Local sync transport failed: \(error.localizedDescription)"
        }
    }

    private func setupLanDiscoveryListeners() {
        lanDiscovery.onServiceResolved
            .sink { [weak self] service in
                self?.onServiceResolved(service)
            }
            .store(in: &cancellables)

        lanDiscovery.onServiceLost
            .sink { [weak self] serviceName in
                self?.onServiceLost(serviceName)
            }
            .store(in: &cancellables)

        lanDiscovery.onError
            .sink { [weak self] message in
                DispatchQueue.main.async {
                    self?.state.error = message
                    self?.state.wsStatus = self?.onlineTransportStatus() ?? "local-only"
                }
            }
            .store(in: &cancellables)
    }

    private func onServiceResolved(_ service: LanResolvedService) {
        peerQueue.sync {
            serviceByName[service.serviceName] = service
        }
        Task {
            let generation = await MainActor.run { accountGeneration }
            guard case .success(let hello) = await lanHttpClient.fetchHello(service: service) else { return }
            let remote = hello.device
            await MainActor.run {
                guard generation == accountGeneration, state.isAuthenticated,
                      remote.installationId != installationId(), !remote.installationId.isEmpty,
                      let paired = state.devices.first(where: { $0.revokedAt == nil && $0.installationId == remote.installationId }) else { return }
                peerQueue.sync {
                    for id in Set([paired.id, paired.installationId, remote.id]) {
                        endpointByDeviceId[id] = service; serviceNameByDeviceId[id] = service.serviceName
                    }
                }
                state.wsStatus = onlineTransportStatus()
            }
        }
    }

    private func onServiceLost(_ serviceName: String) {
        var lostIds: [String] = []
        peerQueue.sync {
            serviceByName.removeValue(forKey: serviceName)
            for (deviceId, sName) in serviceNameByDeviceId where sName == serviceName {
                endpointByDeviceId.removeValue(forKey: deviceId)
                lostIds.append(deviceId)
            }
            for id in lostIds {
                serviceNameByDeviceId.removeValue(forKey: id)
            }
        }
        if !lostIds.isEmpty {
            appendRecentEvent("peer_offline:\(lostIds.joined(separator: ","))")
        }
    }

    private func refreshKnownPeers() async {
        let discovered: [LanResolvedService] = peerQueue.sync { Array(serviceByName.values) }
        for service in discovered {
            if case .success(let hello) = await lanHttpClient.fetchHello(service: service) {
                let remote = hello.device
                guard remote.id != getOrCreateSelfDeviceId() else { continue }
                peerQueue.sync {
                    endpointByDeviceId[remote.id] = service
                    serviceNameByDeviceId[remote.id] = service.serviceName
                }
            }
        }
        await MainActor.run {
            state.wsStatus = onlineTransportStatus()
        }
    }

    // MARK: - Inbound Handlers

    private func handleInboundPairClaim(_ request: LanPairClaimRequest) -> LanPairClaimResponse {
        LanPairClaimResponse(status: "unsupported", message: "Pair devices through your Torve account.")
    }

    private func handleInboundLanEvent(_ event: LanEventEnvelope) -> LanStatusResponse {
        let selfId = installationId()
        guard event.targetDeviceId == selfId else {
            return LanStatusResponse(status: "ignored", message: "Not target device.")
        }

        guard state.isAuthenticated, state.devices.contains(where: { $0.revokedAt == nil && ($0.id == event.sourceDeviceId || $0.installationId == event.sourceDeviceId || "self-\($0.installationId)" == event.sourceDeviceId) }), !seenEvents.contains(event.eventId) else {
            return LanStatusResponse(status: "denied", message: "Unpaired sender or duplicate event.")
        }
        seenEvents.insert(event.eventId)
        if seenEvents.count > 256 { seenEvents = [event.eventId] }
        switch event.eventType {
        case Self.eventSearchPush:
            guard let payload = decodePayload(SyncSearchPushPayload.self, from: event.payload) else {
                return LanStatusResponse(status: "bad_request", message: "Invalid search push payload")
            }
            inboundEvents.send(.searchPush(
                query: payload.query,
                filters: payload.filters,
                issuedByDeviceId: payload.issuedByDeviceId ?? event.sourceDeviceId
            ))
            appendRecentEvent("search_received:\(event.eventId):\(payload.query)")
            return LanStatusResponse(status: "ok")

        case Self.eventPlaybackIntent:
            guard let payload = decodePayload(SyncPlaybackIntentPayload.self, from: event.payload) else {
                return LanStatusResponse(status: "bad_request", message: "Invalid playback intent payload")
            }
            inboundEvents.send(.playbackIntent(
                contentId: payload.contentId,
                providerTarget: payload.providerTarget,
                positionMs: payload.positionMs,
                mediaType: payload.mediaType,
                audio: payload.audio,
                subtitles: payload.subtitles,
                issuedByDeviceId: payload.issuedByDeviceId ?? event.sourceDeviceId
            ))
            appendRecentEvent("playback_received:\(event.eventId):\(payload.contentId)")
            return LanStatusResponse(status: "ok")

        case Self.eventSettingsPush:
            return LanStatusResponse(status: "denied", message: "Use encrypted credential transfer.")

        default:
            return LanStatusResponse(status: "bad_request", message: "Unsupported event type \(event.eventType)")
        }
    }

    // MARK: - State Builders

    private func getOrCreateSelfDeviceId() -> String { installationId() }

    private func ensureSelfDevice(_ devices: [SyncDeviceDto], selfDeviceId: String) -> [SyncDeviceDto] {
        let selfDevice = buildSelfDevice(selfDeviceId)
        if devices.contains(where: { $0.id == selfDeviceId }) {
            return devices.map { existing in
                if existing.id == selfDeviceId {
                    return SyncDeviceDto(
                        id: selfDevice.id, installationId: selfDevice.installationId,
                        deviceName: selfDevice.deviceName, deviceType: selfDevice.deviceType,
                        platform: selfDevice.platform, lastSeenAt: utcNow(), revokedAt: existing.revokedAt
                    )
                }
                return existing
            }
        } else {
            return [selfDevice] + devices
        }
    }

    private func upsertDevice(_ devices: [SyncDeviceDto], candidate: SyncDeviceDto) -> [SyncDeviceDto] {
        if devices.contains(where: { $0.id == candidate.id }) {
            return devices.map { $0.id == candidate.id ? candidate : $0 }
        } else {
            return devices + [candidate]
        }
    }

    private func buildSelfDevice(_ selfDeviceId: String) -> SyncDeviceDto {
        let model = UIDevice.current.model
        let isIPad = model.lowercased().contains("ipad")
        #if os(tvOS)
        let deviceType = "tv"
        let platform = "tvos"
        #else
        let deviceType = isIPad ? "tablet" : "phone"
        let platform = "ios"
        #endif
        return SyncDeviceDto(
            id: selfDeviceId,
            installationId: installationId(),
            deviceName: UIDevice.current.name,
            deviceType: deviceType,
            platform: platform,
            lastSeenAt: utcNow(),
            revokedAt: nil
        )
    }

    // MARK: - Helpers

    private func appendRecentEvent(_ entry: String) {
        let history = ["\(utcNow()):\(entry)"] + Array(state.recentEvents.prefix(19))
        DispatchQueue.main.async {
            self.state.recentEvents = history
            self.state.error = nil
            self.state.wsStatus = self.onlineTransportStatus()
        }
    }

    private func normalizePairingCode(_ raw: String) -> String {
        String(raw.uppercased().filter { $0.isLetter || $0.isNumber }.prefix(6))
    }

    private func generatePairingCode() -> String {
        let alphabet = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
        return String((0..<6).map { _ in alphabet.randomElement()! })
    }

    private func isPairingExpired(_ expiresAtIso: String) -> Bool {
        guard let date = parseUtc(expiresAtIso) else { return true }
        return date < Date()
    }

    private func hashPin(_ pin: String) -> String {
        guard let data = pin.data(using: .utf8) else { return "" }
        var hash = [UInt8](repeating: 0, count: 32)
        _ = data.withUnsafeBytes { bytes in
            CC_SHA256(bytes.baseAddress, CC_LONG(data.count), &hash)
        }
        return hash.map { String(format: "%02x", $0) }.joined()
    }

    private func localUserId() -> String { "local-\(installationId())" }

    private func localServiceNameHint() -> String {
        let suffix = String(installationId().replacingOccurrences(of: "-", with: "").suffix(8))
        return "Torve-\(suffix)"
    }

    private func onlineTransportStatus() -> String {
        lanReady ? "local-lan-online" : "local-only"
    }

    private func utcNow() -> String { utcAt(Date()) }

    private func utcAt(_ date: Date) -> String {
        let formatter = ISO8601DateFormatter()
        formatter.formatOptions = [.withInternetDateTime]
        formatter.timeZone = TimeZone(identifier: "UTC")
        return formatter.string(from: date)
    }

    private func parseUtc(_ iso: String) -> Date? {
        let formatter = ISO8601DateFormatter()
        formatter.formatOptions = [.withInternetDateTime, .withFractionalSeconds]
        formatter.timeZone = TimeZone(identifier: "UTC")
        return formatter.date(from: iso) ?? {
            let alt = ISO8601DateFormatter()
            alt.formatOptions = [.withInternetDateTime]
            alt.timeZone = TimeZone(identifier: "UTC")
            return alt.date(from: iso)
        }()
    }

    private func encodeToDictionary<T: Encodable>(_ value: T) -> [String: Any] {
        guard let data = try? encoder.encode(value),
              let dict = try? JSONSerialization.jsonObject(with: data) as? [String: Any] else {
            return [:]
        }
        return dict
    }

    private func decodePayload<T: Decodable>(_ type: T.Type, from payload: AnyCodable) -> T? {
        guard let data = try? JSONSerialization.data(withJSONObject: payload.value) else { return nil }
        return try? decoder.decode(type, from: data)
    }
}

// MARK: - Errors

enum SyncCoordinatorError: LocalizedError {
    case blankInput(String)
    case notAuthenticated
    case targetNotPaired
    case targetNotReachable
    case remoteError(String)

    var errorDescription: String? {
        switch self {
        case .blankInput(let msg): return msg
        case .notAuthenticated: return "Create a local profile first."
        case .targetNotPaired: return "Target device is not paired."
        case .targetNotReachable: return "Target TV is not reachable on local Wi-Fi."
        case .remoteError(let msg): return msg
        }
    }
}

// MARK: - CommonCrypto bridge

import CommonCrypto
