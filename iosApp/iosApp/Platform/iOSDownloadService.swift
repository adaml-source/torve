import Foundation
import UIKit
import UserNotifications
import shared
import CryptoKit
import AVFoundation

/// Durable native transfer ownership. URLs remain in URLSession, never UI navigation or logs.
final class IOSDownloadService: NSObject, URLSessionDownloadDelegate, AVAssetDownloadDelegate {
    static let shared = IOSDownloadService()
    struct Job: Codable {
        let id: String
        let owner: String
        let filename: String
        var assetLocation: String?
        var folder: DownloadFolder?
        var reference: String {
            assetLocation ?? (folder == nil ? "Library/Application Support/Offline/" : "Selected/") + filename
        }
        var file: OfflineFile? {
            if let folder { return try? OfflineFile.destination(filename, folder: folder) }
            return OfflineFile.local(reference)
        }
    }
    private let lock = NSLock()
    private var jobs: [String: Job] = [:]
    private lazy var session: URLSession = {
        let config = URLSessionConfiguration.background(withIdentifier: "com.torve.downloads")
        config.isDiscretionary = false; config.sessionSendsLaunchEvents = true
        return URLSession(configuration: config, delegate: self, delegateQueue: nil)
    }()
    private lazy var assetSession: AVAssetDownloadURLSession = {
        let config = URLSessionConfiguration.background(withIdentifier: "com.torve.downloads.hls")
        config.isDiscretionary = false; config.sessionSendsLaunchEvents = true
        return AVAssetDownloadURLSession(configuration: config, assetDownloadDelegate: self, delegateQueue: nil)
    }()
    private var backgroundCompletions: [String: () -> Void] = [:]
    func handleBackgroundEvents(identifier: String, completion: @escaping () -> Void) {
        lock.lock(); backgroundCompletions[identifier] = completion; lock.unlock()
        _ = identifier.hasSuffix(".hls") ? assetSession : session
    }
    var onProgress: ((String, String, Int64, Int64) -> Void)?
    var onAssetProgress: ((String, String, Double) -> Void)?
    var onComplete: ((String, String, String) -> Void)?
    var onError: ((String, String, Error) -> Void)?
    private let directory = OfflineFile.directory
    func folderName(id: String, owner: String) -> String? {
        lock.lock(); defer { lock.unlock() }
        guard let job = jobs[id], job.owner == owner else { return nil }
        return job.folder?.name
    }
    func file(_ path: String, id: String) -> OfflineFile? {
        if !path.hasPrefix("Selected/") { return OfflineFile.local(path) }
        lock.lock(); let job = jobs[id]; lock.unlock()
        guard let job, job.folder != nil, job.reference == path else { return nil }
        return job.file
    }
    private override init() {
        super.init()
        try? FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
        if let data = try? Data(contentsOf: directory.appendingPathComponent("jobs.json")) { jobs = (try? JSONDecoder().decode([String: Job].self, from: data)) ?? [:] }
    }
    private func persist() {
        if let data = try? JSONEncoder().encode(jobs) { try? data.write(to: directory.appendingPathComponent("jobs.json"), options: [.atomic, .completeFileProtectionUntilFirstUserAuthentication]) }
    }
    func restore(owner: String) {
        session.getAllTasks { tasks in
            self.lock.lock(); let snapshot = self.jobs; self.lock.unlock()
            for task in tasks { if let id = task.taskDescription, snapshot[id]?.owner != owner { task.cancel() } }
        }
        assetSession.getAllTasks { tasks in
            self.lock.lock(); let snapshot = self.jobs; self.lock.unlock()
            for task in tasks { if let id = task.taskDescription, snapshot[id]?.owner != owner { task.cancel() } }
        }
    }
    @MainActor func startDownload(downloadId: String, owner: String, name: String, url: URL, headers: [String: String] = [:]) {
        guard AppleFeatureAccess.allowed else { return }
        guard ["http", "https"].contains(url.scheme?.lowercased() ?? "") else { return }
        if url.pathExtension.lowercased() == "m3u8" { startAsset(downloadId: downloadId, owner: owner, url: url, headers: headers); return }
        session.getAllTasks { tasks in
            if let existing = tasks.first(where: { $0.taskDescription == downloadId }) { existing.resume(); return }
            let key = SHA256.hash(data: Data((owner + ":" + downloadId).utf8)).map { String(format: "%02x", $0) }.joined()
            let ext = OfflineFile.mediaExtensions.contains(url.pathExtension.lowercased()) ? url.pathExtension.lowercased() : "mp4"
            let folder = DownloadFolder.selected(owner: owner)
            let basename = folder == nil ? key : name + " - " + String(UUID().uuidString.prefix(12))
            let job = Job(id: downloadId, owner: owner, filename: String(basename) + "." + ext, folder: folder)
            self.lock.lock(); self.jobs[downloadId] = job; self.persist(); self.lock.unlock()
            let resumeURL = self.resumeFile(job)
            let task: URLSessionDownloadTask
            if let data = try? Data(contentsOf: resumeURL) { task = self.session.downloadTask(withResumeData: data); try? FileManager.default.removeItem(at: resumeURL) }
            else {
                var request = URLRequest(url: url)
                headers.forEach { request.setValue($0.value, forHTTPHeaderField: $0.key) }
                task = self.session.downloadTask(with: request)
            }
            task.taskDescription = downloadId; task.resume()
        }
    }
    private func resumeFile(_ job: Job) -> URL {
        let key = SHA256.hash(data: Data((job.owner + ":" + job.id).utf8)).map { String(format: "%02x", $0) }.joined()
        return directory.appendingPathComponent(key + ".resume")
    }
    func cancelDownload(downloadId: String) {
        assetSession.getAllTasks { tasks in tasks.filter { $0.taskDescription == downloadId }.forEach { $0.suspend() } }
        session.getAllTasks { tasks in
            guard let task = tasks.first(where: { $0.taskDescription == downloadId }) as? URLSessionDownloadTask else { return }
            task.cancel { data in
                self.lock.lock(); let job = self.jobs[downloadId]; self.lock.unlock()
                if let data, let job { try? data.write(to: self.resumeFile(job), options: [.atomic, .completeFileProtectionUntilFirstUserAuthentication]) }
            }
        }
    }
    func cancelAllDownloads() { session.getAllTasks { $0.forEach { $0.cancel() } }; assetSession.getAllTasks { $0.forEach { $0.cancel() } } }
    func deleteDownload(downloadId: String) {
        lock.lock(); let job = jobs[downloadId]; lock.unlock()
        session.getAllTasks { tasks in tasks.filter { $0.taskDescription == downloadId }.forEach { $0.cancel() } }
        assetSession.getAllTasks { tasks in tasks.filter { $0.taskDescription == downloadId }.forEach { $0.cancel() } }
        if let job { removeFile(job.reference) }
        lock.lock(); jobs.removeValue(forKey: downloadId); persist(); lock.unlock()
    }
    func removeFile(_ path: String) {
        defer { DispatchQueue.main.async { NotificationCenter.default.post(name: .torveDownloadsChanged, object: nil) } }
        let local = OfflineFile.local(path)
        lock.lock(); let snapshot = Array(jobs.values); lock.unlock()
        let owned = snapshot.first { job in
            if job.reference == path { return true }
            guard let local, job.folder == nil else { return false }
            return job.filename == local.url.lastPathComponent || (job.assetLocation != nil && job.file?.url == local.url)
        }
        guard let owned else {
            // Legacy private files may predate jobs.json. Never delete unrelated files.
            if let local, local.url.pathExtension != "movpkg" { try? local.remove() }
            return
        }
        try? FileManager.default.removeItem(at: resumeFile(owned))
        try? owned.file?.remove()
        lock.lock()
        if jobs[owned.id]?.reference == owned.reference { jobs.removeValue(forKey: owned.id); persist() }
        lock.unlock()
    }
    private func job(_ task: URLSessionTask) -> Job? { guard let id = task.taskDescription else { return nil }; lock.lock(); defer { lock.unlock() }; return jobs[id] }
    func urlSession(_ session: URLSession, task: URLSessionTask, willPerformHTTPRedirection response: HTTPURLResponse,
                    newRequest request: URLRequest, completionHandler: @escaping (URLRequest?) -> Void) {
        let authenticated = task.originalRequest?.allHTTPHeaderFields?.keys.contains { ["x-plex-token", "x-emby-token", "authorization", "x-emby-authorization"].contains($0.lowercased()) } == true
        // Server downloads must never redirect credentials to a different origin.
        if authenticated {
            guard let original = task.originalRequest?.url, let target = request.url,
                  original.scheme == target.scheme, original.host == target.host, original.port == target.port else { completionHandler(nil); return }
        }
        completionHandler(request)
    }
    func urlSession(_ session: URLSession, downloadTask: URLSessionDownloadTask, didFinishDownloadingTo location: URL) {
        guard let job = job(downloadTask) else { return }
        guard let response = downloadTask.response as? HTTPURLResponse, (200..<300).contains(response.statusCode), !(response.mimeType?.contains("text/html") ?? false) else {
            DispatchQueue.main.async { self.onError?(job.id, job.owner, NSError(domain: "TorveDownload", code: 1)) }; return
        }
        if ["application/vnd.apple.mpegurl", "application/x-mpegurl", "audio/mpegurl"].contains(response.mimeType?.lowercased() ?? ""), let url = response.url {
            startAsset(downloadId: job.id, owner: job.owner, url: url, headers: downloadTask.originalRequest?.allHTTPHeaderFields ?? [:]); return
        }
        if job.id.hasPrefix("replay-download:") && !AppleReplayDownloads.isVideo(response, file: location) {
            DispatchQueue.main.async { self.onError?(job.id, job.owner, URLError(.cannotDecodeContentData)) }; return
        }
        do {
            guard let file = job.file else { throw CocoaError(.fileWriteNoPermission) }
            try file.store(location)
            guard file.readable else { throw CocoaError(.fileReadCorruptFile) }
            DispatchQueue.main.async { self.onComplete?(job.id, job.owner, job.reference) }
        } catch { DispatchQueue.main.async { self.onError?(job.id, job.owner, error) } }
    }
    func urlSession(_ session: URLSession, downloadTask: URLSessionDownloadTask, didWriteData bytesWritten: Int64, totalBytesWritten: Int64, totalBytesExpectedToWrite: Int64) {
        guard let job = job(downloadTask) else { return }
        DispatchQueue.main.async { self.onProgress?(job.id, job.owner, totalBytesWritten, totalBytesExpectedToWrite) }
    }
    func urlSession(_ session: URLSession, task: URLSessionTask, didCompleteWithError error: Error?) {
        guard let error, (error as NSError).code != NSURLErrorCancelled, let job = job(task) else { return }
        DispatchQueue.main.async { self.onError?(job.id, job.owner, error) }
    }
    func urlSessionDidFinishEvents(forBackgroundURLSession session: URLSession) {
        guard let identifier = session.configuration.identifier else { return }
        lock.lock(); let completion = backgroundCompletions.removeValue(forKey: identifier); lock.unlock()
        DispatchQueue.main.async { completion?() }
    }

    private func startAsset(downloadId: String, owner: String, url: URL, headers: [String: String] = [:]) {
        assetSession.getAllTasks { tasks in
            if let existing = tasks.first(where: { $0.taskDescription == downloadId }) { existing.resume(); return }
            let filename = SHA256.hash(data: Data((owner + ":" + downloadId).utf8)).map { String(format: "%02x", $0) }.joined() + ".movpkg"
            self.lock.lock(); self.jobs[downloadId] = Job(id: downloadId, owner: owner, filename: filename); self.persist(); self.lock.unlock()
            let options = headers["User-Agent"].map { [AVURLAssetHTTPUserAgentKey: $0] }
            let asset = AVURLAsset(url: url, options: options)
            guard let task = self.assetSession.makeAssetDownloadTask(asset: asset, assetTitle: "Torve offline video", assetArtworkData: nil, options: nil) else {
                DispatchQueue.main.async { self.onError?(downloadId, owner, NSError(domain: "TorveDownload", code: 2)) }; return
            }
            task.taskDescription = downloadId; task.resume()
        }
    }
    func urlSession(_ session: URLSession, assetDownloadTask: AVAssetDownloadTask, didFinishDownloadingTo location: URL) {
        guard var job = job(assetDownloadTask) else { return }
        guard let asset = OfflineFile.local(location.path) else {
            DispatchQueue.main.async { self.onError?(job.id, job.owner, CocoaError(.fileReadUnsupportedScheme)) }
            return
        }
        job.assetLocation = asset.url.path.replacingOccurrences(of: URL(fileURLWithPath: NSHomeDirectory()).resolvingSymlinksInPath().path + "/", with: "", options: .anchored)
        lock.lock(); jobs[job.id] = job; persist(); lock.unlock()
        let reference = job.reference
        DispatchQueue.main.async { self.onComplete?(job.id, job.owner, reference) }
    }
    func urlSession(_ session: URLSession, assetDownloadTask: AVAssetDownloadTask, didLoad timeRange: CMTimeRange, totalTimeRangesLoaded loadedTimeRanges: [NSValue], timeRangeExpectedToLoad: CMTimeRange) {
        guard let job = job(assetDownloadTask) else { return }
        let total = timeRangeExpectedToLoad.duration.seconds
        let loaded = loadedTimeRanges.reduce(0) { $0 + $1.timeRangeValue.duration.seconds }
        guard total.isFinite, total > 0, loaded.isFinite else { return }
        DispatchQueue.main.async { self.onAssetProgress?(job.id, job.owner, min(0.99, max(0, loaded / total))) }
    }
}

@MainActor final class AppleDownloadController {
    static let shared = AppleDownloadController()
    private let repo = AppleViewModels.shared.downloads()
    private let native = IOSDownloadService.shared
    private init() {
        native.onAssetProgress = { [weak self] id, owner, fraction in
            Task { @MainActor in guard let self, self.currentOwner == owner, let download = try? await self.repo.getDownload(id: id),
                self.currentOwner == owner, download.status == .pending || download.status == .downloading, let bytes = download.fileSizeBytes?.int64Value, bytes > 0 else { return }
                try? await self.repo.updateProgress(id: id, downloadedBytes: Int64(Double(bytes) * fraction), status: .downloading)
            }
        }
        native.onProgress = { [weak self] id, owner, written, total in
            Task { @MainActor in guard let self, self.currentOwner == owner else { return }
                guard let download = try? await self.repo.getDownload(id: id), self.currentOwner == owner,
                      download.status == .pending || download.status == .downloading else { return }
                if total > 0 { try? await self.repo.updateFileSize(id: id, fileSizeBytes: total) }
                try? await self.repo.updateProgress(id: id, downloadedBytes: written, status: .downloading)
            }
        }
        native.onComplete = { [weak self] id, owner, reference in
            Task { @MainActor in guard let self else { return }
                guard self.currentOwner == owner else { self.native.removeFile(reference); return }
                guard let download = try? await self.repo.getDownload(id: id), self.currentOwner == owner, download.status != .paused else { self.native.removeFile(reference); return }
                if (try? await self.repo.markCompleted(id: id, filePath: reference)) != nil {
                    NotificationCenter.default.post(name: .torveDownloadsChanged, object: nil)
                }
            }
        }
        native.onError = { [weak self] id, owner, _ in
            Task { @MainActor in guard let self, self.currentOwner == owner, let download = try? await self.repo.getDownload(id: id) else { return }
                if download.status != .paused && download.status != .completed {
                    try? await self.repo.updateProgress(id: id, downloadedBytes: download.downloadedBytes, status: .failed)
                    NotificationCenter.default.post(name: .torveDownloadsChanged, object: nil)
                }
            }
        }
    }
    private var currentOwner: String { AppleViewModels.shared.nativeFeatures().owner() }
    func restore() {
        guard AppleFeatureAccess.allowed else { native.cancelAllDownloads(); return }
        let owner = currentOwner; native.restore(owner: owner)
        Task { guard let pending = try? await repo.getPendingDownloads(), owner == currentOwner else { return }; pending.filter { $0.status == .pending || $0.status == .downloading }.forEach { start($0.id) } }
    }
    func start(_ id: String, replay: ResolvedReplay? = nil) {
        guard AppleFeatureAccess.allowed else { return }
        let owner = currentOwner
        Task {
            guard let download = try? await repo.getDownload(id: id), currentOwner == owner, AppleFeatureAccess.allowed,
                  download.status == .pending || download.status == .downloading else { return }
            do {
                if ReplayDownloads.shared.isReplay(download: download) {
                    let stream: ResolvedReplay?
                    if let replay { stream = replay }
                    else { stream = try await AppleViewModels.shared.webReplays().resolveDownload(download: download) }
                    guard let stream, ReplayDownloads.shared.supports(stream: stream, allowHls: true),
                          let url = URL(string: stream.url) else { throw CocoaError(.fileReadUnsupportedScheme) }
                    guard currentOwner == owner, let fresh = try await repo.getDownload(id: id), currentOwner == owner,
                          fresh.streamUrl == download.streamUrl, fresh.status == .pending || fresh.status == .downloading else { return }
                    native.startDownload(downloadId: id, owner: owner, name: download.offlineName, url: url, headers: stream.headers)
                } else if ServerDownloads.shared.isReference(value: download.streamUrl) {
                    let service = AppleViewModels.shared.resolve(name: "ServerLibrary") as! ServerLibrary
                    guard let route = try await service.download(reference: download.streamUrl) else { throw CocoaError(.fileReadNoSuchFile) }
                    guard currentOwner == owner, let url = URL(string: route.url), let fresh = try await repo.getDownload(id: id),
                          fresh.status == .pending || fresh.status == .downloading else { return }
                    native.startDownload(downloadId: id, owner: owner, name: download.offlineName, url: url, headers: route.requestHeadersForPlayer())
                } else if let url = URL(string: download.streamUrl) { native.startDownload(downloadId: id, owner: owner, name: download.offlineName, url: url) }
            } catch {
                if currentOwner == owner, let fresh = try? await repo.getDownload(id: id), fresh.status == .pending || fresh.status == .downloading {
                    try? await repo.updateProgress(id: id, downloadedBytes: fresh.downloadedBytes, status: .failed)
                }
            }
        }
    }
    func attach(_ vm: DownloadViewModel) {
        vm.onDownloadEnqueued = { [weak self] id in Task { @MainActor in self?.start(id) } }
        vm.onDownloadCancelled = { id in IOSDownloadService.shared.cancelDownload(downloadId: id) }
        vm.onDownloadDeleted = { id in IOSDownloadService.shared.deleteDownload(downloadId: id) }
        vm.onFileDelete = { path in IOSDownloadService.shared.removeFile(path) }
    }
}

final class TorveNativeAppDelegate: NSObject, UIApplicationDelegate, UNUserNotificationCenterDelegate {
    func application(_ application: UIApplication, supportedInterfaceOrientationsFor window: UIWindow?) -> UIInterfaceOrientationMask {
        ApplePlaybackPresentation.supportedOrientations
    }
    static var pendingEpisode: [AnyHashable: Any]?
    func application(_ application: UIApplication, didFinishLaunchingWithOptions launchOptions: [UIApplication.LaunchOptionsKey: Any]? = nil) -> Bool { BackgroundTaskService.registerTasks(); EpisodeNotificationService.shared.registerCategory(); UNUserNotificationCenter.current().delegate = self; return true }
    func userNotificationCenter(_ center: UNUserNotificationCenter, didReceive response: UNNotificationResponse, withCompletionHandler completionHandler: @escaping () -> Void) {
        if response.notification.request.identifier.hasPrefix(SeerrGuestNotifications.identifierPrefix) {
            completionHandler()
            return
        }
        let value = response.notification.request.content.userInfo
        DispatchQueue.main.async { Self.pendingEpisode = value; NotificationCenter.default.post(name: Notification.Name("TorveEpisodeReminder"), object: nil, userInfo: value); completionHandler() }
    }
    func userNotificationCenter(_ center: UNUserNotificationCenter, willPresent notification: UNNotification, withCompletionHandler completionHandler: @escaping (UNNotificationPresentationOptions) -> Void) {
        completionHandler(notification.request.identifier.hasPrefix(SeerrGuestNotifications.identifierPrefix) ? [.banner, .list, .sound] : [])
    }
    func application(_ application: UIApplication, handleEventsForBackgroundURLSession identifier: String, completionHandler: @escaping () -> Void) {
        guard ["com.torve.downloads", "com.torve.downloads.hls"].contains(identifier) else { completionHandler(); return }
        IOSDownloadService.shared.handleBackgroundEvents(identifier: identifier, completion: completionHandler)
        Task { @MainActor in AppleDownloadController.shared.restore() }
    }
}
