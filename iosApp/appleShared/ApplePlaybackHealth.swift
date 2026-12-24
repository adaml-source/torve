import Foundation

/// Rendered output owns VLC health. Its clock can stop, jump or restart while
/// a live broadcast continues displaying frames. Native playback uses its clock.
struct ApplePlaybackHealth {
    struct Observation {
        let progressed: Bool
        let needsRecovery: Bool
        let stableFor: TimeInterval
    }
    private(set) var hasOutput = false
    private var beganAt: TimeInterval = 0
    private var progressAt: TimeInterval = 0
    private var renderedAt: TimeInterval?
    private var stableSince: TimeInterval?
    private var clockAnchor: Double = 0
    private var outputCounter: Double?
    private var audioCounter: Double?
    private var pictureAt: TimeInterval?
    private var audioAt: TimeInterval?
    private static let stallTimeout: TimeInterval = 25

    mutating func reset(now: TimeInterval, position: Double) {
        self = ApplePlaybackHealth()
        beganAt = now; progressAt = now; clockAnchor = position
    }
    mutating func deferTimeout(now: TimeInterval, position: Double) {
        progressAt = now; clockAnchor = position; stableSince = nil
        pictureAt = nil; audioAt = nil
        if !hasOutput { beganAt = now }
    }
    func needsQualityReduction(now: TimeInterval) -> Bool {
        // Ignore short dips. A new play or seek gets more time for the first frame.
        hasOutput ? now - progressAt >= 10 : now - beganAt >= 18
    }
    func recentlyRendered(now: TimeInterval) -> Bool {
        guard let renderedAt else { return false }
        return now - renderedAt <= 1.5
    }

    mutating func observe(now: TimeInterval, position: Double, renderedCount: Double?,
                          outputReady: Bool, suspended: Bool, companionAudio: Double? = nil) -> Observation {
        let counterProgress: Bool
        if let count = renderedCount, count.isFinite, count >= 0 {
            counterProgress = count > (outputCounter ?? 0)
            outputCounter = count
        } else { counterProgress = false; outputCounter = nil }
        let audioProgress = companionAudio.map { $0 > (audioCounter ?? 0) } ?? false
        audioCounter = companionAudio
        let clockProgress = position.isFinite && position > clockAnchor + 0.2
        if clockProgress || position.isFinite && position < clockAnchor - 0.2 { clockAnchor = position }
        guard !suspended else {
            deferTimeout(now: now, position: position)
            return Observation(progressed: false, needsRecovery: false, stableFor: 0)
        }
        var observedAt: TimeInterval?
        if outputReady, companionAudio != nil {
            // The counters can advance on different polls. The older timestamp
            // owns the deadline, even when the other track has just resumed.
            if counterProgress { pictureAt = now }
            if audioProgress { audioAt = now }
            if let pictureAt, let audioAt { observedAt = min(pictureAt, audioAt) }
        } else {
            pictureAt = nil; audioAt = nil
            if outputReady && (renderedCount == nil ? clockProgress : counterProgress) { observedAt = now }
        }
        var progressed = false
        if let observedAt, now - observedAt < Self.stallTimeout, !hasOutput || observedAt > progressAt {
            // Sparse updates can establish output without making an old
            // sample recent enough to dismiss buffering or reset retries.
            hasOutput = true
            renderedAt = observedAt
            progressed = recentlyRendered(now: now)
            if !progressed { stableSince = nil }
            else if stableSince == nil || now - progressAt > 3 { stableSince = now }
            progressAt = observedAt
        }
        return Observation(progressed: progressed,
            needsRecovery: hasOutput ? now - progressAt >= Self.stallTimeout : now - beganAt >= 30,
            stableFor: progressed ? now - (stableSince ?? now) : 0)
    }
}

/// Automatic moves down only, once per tier. A deliberate quality choice
/// remains fixed for the session, independent of the profile's starting target.
struct ApplePlexQualityPolicy {
    var current: Int32
    var manual = false
    var unavailable: Set<Int32> = []

    func lowerTier(_ choices: [Int32], enabled: Bool) -> Int32? {
        guard enabled, !manual else { return nil }
        return choices.filter { $0 < current && !unavailable.contains($0) }.max()
    }
}

struct AppleLiveReconnectBudget {
    struct Attempt {
        let delay: TimeInterval
        let switchToVLC: Bool
    }
    private(set) var attempts = 0
    private var keepExternalPlayback = false

    mutating func nextAttempt(canSwitchToVLC: Bool, hadOutput: Bool, externalPlayback: Bool) -> Attempt? {
        guard attempts < 2 else { return nil }
        // The player loses its external route when the failed item is removed.
        // Don't unexpectedly start local video on the following retry.
        keepExternalPlayback = keepExternalPlayback || externalPlayback
        attempts += 1
        // Give a working native stream a chance to reconnect. If the format
        // never opened, use the original input in VLC on the first retry.
        return Attempt(delay: TimeInterval(attempts),
                       switchToVLC: canSwitchToVLC && !keepExternalPlayback && (!hadOutput || attempts == 2))
    }
    mutating func observedStableOutput(_ observation: ApplePlaybackHealth.Observation) {
        if observation.progressed && observation.stableFor >= 10 { reset() }
    }
    mutating func reset() { self = Self() }
}

enum ApplePlaybackRestartPolicy {
    // Only switch the first decoder for an original, direct HTTPS HLS
    // channel. Preserve the relay, archive, and VLC-specific settings paths.
    static func prefersNativeLive(_ url: URL, originalChannel: Bool,
                                  hasHeaders: Bool, requiresVLC: Bool) -> Bool {
        originalChannel && !hasHeaders && !requiresVLC &&
            url.scheme?.lowercased() == "https" && url.host?.isEmpty == false &&
            url.user == nil && url.password == nil && url.pathExtension.lowercased() == "m3u8"
    }

    // XtreamClient stores /live/user/password/id.ts for VLC. Only change
    // that final extension, without decoding provider paths or query values.
    static func nativeLiveURL(_ original: URL, xtream: Bool) -> URL {
        guard xtream, var parts = URLComponents(url: original, resolvingAgainstBaseURL: false),
              ["http", "https"].contains(parts.scheme?.lowercased() ?? ""), parts.host != nil,
              parts.percentEncodedPath.range(of: #"/live/[^/]+/[^/]+/[0-9]+\.ts$"#, options: [.regularExpression, .caseInsensitive]) != nil
        else { return original }
        parts.percentEncodedPath = String(parts.percentEncodedPath.dropLast(3)) + ".m3u8"
        return parts.url ?? original
    }

    static func position(saved: Double, liveEdge: Bool) -> Double {
        liveEdge || !saved.isFinite ? 0 : max(0, saved)
    }
}
