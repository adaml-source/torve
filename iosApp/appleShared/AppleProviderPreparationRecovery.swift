import Foundation

/// A playback resolver can give up before its existing cloud job finishes.
/// Observe that exact job, then hand off its verified existing video or retry the
/// extension once. Never submit a job or select an arbitrary recent download.
@MainActor final class AppleProviderPreparationRecovery {
    private var generation = UUID()
    private var attempted = false
    static func accepts(_ error: String?) -> Bool {
        // A resolver/gateway can fail or time out while its cloud download keeps
        // running. These codes are only candidates: recover still requires an
        // unambiguous existing job from the selected source's connected service.
        // Access, rate-limit, expired-link and sample errors remain terminal.
        switch error {
        case "error_addon_download_failed", "error_addon_download_pending",
             "error_stream_resolve_failed", "error_stream_resolve_timeout", "error_stream_preparing_timeout": return true
        default: return false
        }
    }
    func reset() { generation = UUID(); attempted = false }

    func recover(error: String?, release: String, connection: AppleDownloadProgressConnection,
                 isCurrent: () -> Bool, waiting: (Bool) -> Void, retry: () -> Void,
                 maximumChecks: Int = 60,
                 downloads: ((AppleDownloadProgressConnection) async throws -> [AppleProviderDownload])? = nil,
                 sleep: (Duration) async throws -> Void = { try await Task.sleep(for: $0) }) async {
        guard Self.accepts(error), !attempted, isCurrent(), !Task.isCancelled else { return }
        attempted = true
        let ticket = generation, clock = ContinuousClock()
        let deadline = clock.now.advanced(by: .seconds(600))
        let client = AppleDownloadProgressClient()
        let read = downloads ?? { try await client.downloads($0) }
        var jobID: String?
        var showingWait = false
        func current() -> Bool { generation == ticket && isCurrent() && !Task.isCancelled }
        defer { if showingWait && generation == ticket { waiting(false) } }
        for check in 0..<min(60, max(1, maximumChecks)) {
            guard current(), clock.now < deadline else { return }
            let jobs: [AppleProviderDownload]
            do { jobs = try await read(connection) } catch { return }
            guard current(), clock.now < deadline else { return }
            let job: AppleProviderDownload?
            if let jobID { job = jobs.first { $0.id == jobID } }
            else { job = AppleProviderDownload.match(release: release, jobs: jobs) }
            guard let job else { return }
            jobID = job.id
            switch job.stage {
            case .ready:
                guard current() else { return }
                retry()
                return
            case .failed: return
            case .expired, .paused: return
            default: break
            }
            // Do not replace a useful error with a progress card until a real,
            // matching pending download has been found.
            if !showingWait { showingWait = true; waiting(true) }
            guard check + 1 < min(60, max(1, maximumChecks)) else { return }
            let remaining = clock.now.duration(to: deadline)
            guard remaining > .zero else { return }
            do { try await sleep(min(.seconds(10), remaining)) } catch { return }
        }
    }
}
