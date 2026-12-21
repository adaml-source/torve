#if DEBUG
import Foundation

/// Receives states from the actual visible root's wrappers, without creating
/// duplicate discovery view models or touching a production account.
@MainActor enum AppleScrollPerformanceMetrics {
    private static var events: [[String: Any]] = []
    static func event(_ name: String, id: String) {
        guard ProcessInfo.processInfo.arguments.contains("--torve-scroll-performance-review") else { return }
        events.append(["event": name, "id": id, "time": ProcessInfo.processInfo.systemUptime])
        if let data = try? JSONSerialization.data(withJSONObject: events) {
            try? data.write(to: FileManager.default.urls(for: .documentDirectory, in: .userDomainMask)[0].appendingPathComponent("scroll-performance.json"), options: .atomic)
        }
    }
}

#endif
