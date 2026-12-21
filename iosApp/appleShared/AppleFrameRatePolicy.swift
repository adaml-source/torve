import Foundation

/// Keep broadcast fractional rates distinct from their integer counterparts.
enum AppleFrameRatePolicy {
    static func rate(numerator: UInt32, denominator: UInt32) -> Double? {
        guard denominator > 0 else { return nil }
        return rate(Double(numerator) / Double(denominator))
    }
    static func rate(_ value: Double) -> Double? {
        guard value.isFinite, (1...240).contains(value) else { return nil }
        let standards = [23.976023976, 24, 25, 29.97002997, 30, 47.952047952, 48, 50, 59.94005994, 60, 100, 119.88011988, 120]
        return standards.first { abs($0 - value) < 0.002 } ?? value
    }

    /// VLC's public track API lacks colour metadata. Only synthesize an SDR
    /// description for known 8-bit formats; never label Main 10 / VP9 / AV1 SDR.
    static func canDescribeSDR(codec: String, profile: Int) -> Bool {
        switch codec.lowercased() {
        case "h264", "avc1": return [66, 77, 88, 100].contains(profile)
        case "hevc", "hvc1", "hev1": return profile == 1
        case "mp4v", "mpgv", "mpeg", "mp2v", "vp80": return true
        default: return false
        }
    }
}

/// Require two matching observations before changing the HDMI mode. Unknown
/// metadata and pauses retain the last request instead of oscillating modes.
struct AppleStableFrameRate {
    private var candidate: Double?
    private var count = 0
    private(set) var applied: Double?
    mutating func observe(_ rate: Double?) -> Double? {
        guard let rate = rate.flatMap(AppleFrameRatePolicy.rate) else { return nil }
        if let candidate, abs(candidate - rate) < 0.002 { count += 1 }
        else { candidate = rate; count = 1 }
        guard count >= 2, applied == nil || abs(applied! - rate) >= 0.002 else { return nil }
        applied = rate
        return rate
    }
    mutating func reset() { self = Self() }
}
