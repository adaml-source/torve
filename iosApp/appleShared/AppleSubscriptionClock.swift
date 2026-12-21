import Foundation

/// A verified server response anchors the lease clock. The phone's wall clock
/// can be slightly behind the server without making a new lease look inactive.
struct AppleSubscriptionClock: Codable {
    let localAtReceiptMs: Int64
    let serverAtReceiptMs: Int64

    static func received(verifiedAtMs: Int64, localTimeMs: Int64, roundTripSeconds: TimeInterval) -> Self {
        // Counting the whole request duration is conservative: it never extends
        // the allowance to compensate for network latency.
        Self(localAtReceiptMs: localTimeMs,
             serverAtReceiptMs: verifiedAtMs + Int64(max(0, roundTripSeconds * 1000).rounded(.up)))
    }

    func restoredServerTime(localTimeMs: Int64) -> Int64? {
        guard localTimeMs >= localAtReceiptMs else { return nil }
        return serverAtReceiptMs + (localTimeMs - localAtReceiptMs)
    }
}
