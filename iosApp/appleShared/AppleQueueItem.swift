import Foundation

/// Status supplied by a user-configured SABnzbd-compatible queue.
struct AppleQueueItem: Sendable {
    let name: String?
    let size: Int64?
    let progress: Double?
    let downloadState: String?
    let downloadFinished: Bool
    private var fileProcessingActive: Bool {
        let state = (downloadState ?? "").lowercased()
        return !state.contains("completed") &&
            ["unpack", "extract", "repair", "check", "verif", "processing", "finaliz"].contains { state.contains($0) }
    }
    enum Stage: String { case queued, grabbing, downloading, checking, repairing, unpacking, finalizing, paused, processing, ready, failed, expired }
    var fraction: Double? { progress.flatMap { $0.isFinite ? min(1, max(0, $0)) : nil } }
    var stage: Stage {
        let state = (downloadState ?? "").lowercased()
        if state.contains("fail") || state.contains("invalid") || state.contains("error") { return .failed }
        if state.contains("expired") { return .expired }
        if downloadFinished && !fileProcessingActive { return .ready }
        if state.contains("pause") { return .paused }
        if state.contains("repair") { return .repairing }
        if state.contains("check") || state.contains("verif") { return .checking }
        if state.contains("unpack") || state.contains("extract") {
            return state.contains("completed") ? .finalizing : .unpacking
        }
        if state.contains("process") && state.contains("queue") { return .queued }
        if state.contains("grabbing") || state.contains("fetching nzb") { return .grabbing }
        if downloadFinished || fraction == 1 { return .processing }
        if let fraction, fraction > 0 { return .downloading }
        return .queued
    }
    var downloadedBytes: Int64? {
        guard let size, size > 0, let fraction else { return nil }
        if fraction >= 1 || Double(size) * fraction >= Double(Int64.max) { return size }
        return Int64((Double(size) * fraction).rounded(.down))
    }
    static func normalizedRelease(_ value: String) -> String {
        var name = (value as NSString).lastPathComponent
        while ["nzb", "mkv", "mp4", "avi", "m4v", "ts"].contains((name as NSString).pathExtension.lowercased()) {
            name = (name as NSString).deletingPathExtension
        }
        return name.folding(options: [.caseInsensitive, .diacriticInsensitive], locale: Locale(identifier: "en_US_POSIX"))
            .filter { $0.isLetter || $0.isNumber }
    }
}

enum AppleDownloadStatusError: Error { case accessDenied, rateLimited(Int), unavailable, invalidResponse }
