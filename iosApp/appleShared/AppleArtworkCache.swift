import Foundation
/// Set before any artwork request; kept independent of the Kotlin framework.
enum AppleArtworkProviderPolicy { static var userManagedOnly = false }
import CryptoKit
import ImageIO

/// Provider-declared logos need real transparency, not a wide empty border.
/// Tightly cropped lettering can fill almost the entire image. Alternate
/// artwork candidates additionally pass the title-content verifier.
enum AppleClearLogo {
    static func url(_ source: URL) -> URL {
        guard source.host == "api.torve.app", source.path.contains("/apple-metadata/v1/images/"),
              var parts = URLComponents(url: source, resolvingAgainstBaseURL: false) else { return source }
        parts.queryItems = (parts.queryItems ?? []).filter { $0.name != "alpha" } + [URLQueryItem(name: "alpha", value: "true")]
        return parts.url ?? source
    }
    static func accepts(_ image: CGImage) -> Bool {
        guard [.premultipliedFirst, .premultipliedLast, .first, .last, .alphaOnly].contains(image.alphaInfo) else { return false }
        let scale = min(1, 256 / CGFloat(max(image.width, image.height)))
        let width = max(1, Int(CGFloat(image.width) * scale))
        let height = max(1, Int(CGFloat(image.height) * scale))
        var pixels = [UInt8](repeating: 0, count: width * height * 4)
        return pixels.withUnsafeMutableBytes { bytes in
            guard let context = CGContext(data: bytes.baseAddress, width: width, height: height,
                bitsPerComponent: 8, bytesPerRow: width * 4, space: CGColorSpaceCreateDeviceRGB(),
                bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue) else { return false }
            context.draw(image, in: CGRect(x: 0, y: 0, width: width, height: height))
            let rgba = bytes.bindMemory(to: UInt8.self)
            let transparent = (0..<(width * height)).filter { rgba[$0 * 4 + 3] < 32 }.count
            let visible = (0..<(width * height)).filter { rgba[$0 * 4 + 3] >= 128 }.count
            // Sample at the original aspect ratio so narrow gaps between
            // letters survive. A perimeter quota incorrectly discarded Madden,
            // Vienna Game and A Talent for Murder despite their clear alpha.
            let minimum = max(1, width * height / 100)
            return transparent >= minimum && visible >= minimum
        }
    }
}

/// Retain displayed artwork across lazy views while retiring old provider URLs.
@MainActor enum AppleStableArtwork {
    private static var values: [String: String] = [:]
    private static var order: [String] = []
    static func choose(key: String, candidates: [String], rejected: Set<String>, preferred: String? = nil, retainPrevious: Bool = false) -> String? {
        let eligible = candidates.filter { value in
            !rejected.contains(value) && URL(string: value).map(AppleArtworkCache.permits) == true
        }
        let promoted = preferred.flatMap { eligible.contains($0) ? $0 : nil }
        let saved = values[key].flatMap { value in
            eligible.contains(value) || (retainPrevious && !rejected.contains(value) && URL(string: value).map(AppleArtworkCache.permits) == true) ? value : nil
        }
        guard let next = promoted ?? saved ?? eligible.first else { return nil }
        if values[key] == nil { order.append(key) }
        values[key] = next
        while order.count > 2048 { values.removeValue(forKey: order.removeFirst()) }
        return next
    }
    static func clear() { values = [:]; order = [] }
}

/// Decoded images are cheap to redisplay; encoded originals survive process restarts.
final class AppleArtworkBitmap: @unchecked Sendable {
    let image: CGImage
    let expiresAt: Date
    init(_ image: CGImage, expiresAt: Date) { self.image = image; self.expiresAt = expiresAt }
    var cost: Int { image.bytesPerRow * image.height }
}

final class AppleArtworkMemory: @unchecked Sendable {
    private let values = NSCache<NSString, AppleArtworkBitmap>()
    // Fast disk warmups can otherwise evict the tiny visible-image previews
    // before their full-size counterparts are ready. Reserve part of the same
    // 64 MiB budget so speculative full-quality work cannot displace them.
    private let previews = NSCache<NSString, AppleArtworkBitmap>()
    init() {
        values.totalCostLimit = 48 * 1024 * 1024; values.countLimit = 150
        previews.totalCostLimit = 16 * 1024 * 1024; previews.countLimit = 512
    }
    private func cache(for maxPixelSize: Int) -> NSCache<NSString, AppleArtworkBitmap> {
        maxPixelSize <= 128 ? previews : values
    }
    func image(for url: URL, maxPixelSize: Int = 1600) -> AppleArtworkBitmap? {
        let values = cache(for: maxPixelSize)
        let key = AppleArtworkRequest(url: url, maxPixelSize: maxPixelSize).memoryKey as NSString
        guard let value = values.object(forKey: key) else { return nil }
        guard value.expiresAt > Date() else { values.removeObject(forKey: key); return nil }
        return value
    }
    func insert(_ value: AppleArtworkBitmap, for url: URL, maxPixelSize: Int = 1600) {
        let values = cache(for: maxPixelSize)
        values.setObject(value, forKey: AppleArtworkRequest(url: url, maxPixelSize: maxPixelSize).memoryKey as NSString, cost: value.cost)
    }
    func clear() { values.removeAllObjects(); previews.removeAllObjects() }
}

struct AppleArtworkRequest: Hashable, Sendable {
    static let posterPixels = 640
    let url: URL
    let maxPixelSize: Int
    init(url: URL, maxPixelSize: Int = 1600) {
        self.maxPixelSize = min(2160, max(64, maxPixelSize))
        if maxPixelSize <= 1600, url.host == "api.torve.app",
           url.path.range(of: "^/apple-metadata/v1/images/[a-f0-9]{64}$", options: .regularExpression) != nil,
           var components = URLComponents(url: url, resolvingAgainstBaseURL: false) {
            components.queryItems = (components.queryItems ?? []).filter { $0.name == "alpha" } + [URLQueryItem(name: "size", value: String(maxPixelSize <= Self.posterPixels ? Self.posterPixels : 1600))]
            self.url = components.url ?? url
        } else { self.url = url }
    }
    var memoryKey: String { AppleArtworkCache.key(url) + ":\(maxPixelSize)" }
}

struct AppleArtworkHTTPError: Error {
    let status: Int
    let retryAfter: TimeInterval
    var transient: Bool { [408, 429, 500, 502, 503, 504].contains(status) }
}

/// Disk hits and ImageIO decoding can run concurrently without blocking cache
/// bookkeeping or the main actor. Bound work even when many rows become visible.
private enum AppleArtworkWorker {
    static let queue: OperationQueue = {
        let queue = OperationQueue()
        queue.name = "app.torve.artwork"; queue.maxConcurrentOperationCount = 4
        queue.qualityOfService = .userInitiated
        return queue
    }()
    static func run<T: Sendable>(_ work: @escaping @Sendable () throws -> T) async throws -> T {
        try await withCheckedThrowingContinuation { continuation in
            queue.addOperation {
                do { continuation.resume(returning: try work()) }
                catch { continuation.resume(throwing: error) }
            }
        }
    }
}

/// Serialize only disk mutations. Generation fencing prevents a late download
/// from recreating files after Clear Cache. Directory scans are batched.
private actor AppleArtworkDisk {
    let directory: URL
    let maximumBytes: Int
    private var generation = 0
    private var diskBytes: Int?
    private var lastPrune = Date.distantPast
    init(directory: URL, maximumBytes: Int) { self.directory = directory; self.maximumBytes = maximumBytes }
    func store(_ bytes: Data, file: URL, generation version: Int) {
        guard version == generation else { return }
        do {
            try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
            let oldBytes = (try? file.resourceValues(forKeys: [.fileSizeKey]).fileSize) ?? 0
            try bytes.write(to: file, options: .atomic)
            if let count = diskBytes { diskBytes = count + bytes.count - oldBytes }
            if diskBytes == nil || diskBytes! > maximumBytes || Date().timeIntervalSince(lastPrune) > 300 { prune() }
        } catch { } // A full disk must not prevent display.
    }
    func clear(generation version: Int) {
        generation = version
        try? FileManager.default.removeItem(at: directory)
        diskBytes = 0; lastPrune = .distantPast
    }
    private func prune() {
        let keys: Set<URLResourceKey> = [.fileSizeKey, .contentModificationDateKey, .isRegularFileKey]
        let entries = (try? FileManager.default.contentsOfDirectory(at: directory,
            includingPropertiesForKeys: Array(keys), options: .skipsHiddenFiles)) ?? []
        var files: [(url: URL, bytes: Int, date: Date)] = []
        for url in entries {
            guard let value = try? url.resourceValues(forKeys: keys), value.isRegularFile == true else { continue }
            let date = value.contentModificationDate ?? .distantPast
            if Date().timeIntervalSince(date) >= AppleArtworkCache.lifetime { try? FileManager.default.removeItem(at: url) }
            else { files.append((url, value.fileSize ?? 0, date)) }
        }
        var total = files.reduce(0) { $0 + $1.bytes }
        for file in files.sorted(by: { $0.date < $1.date }) where total > maximumBytes {
            do { try FileManager.default.removeItem(at: file.url); total -= file.bytes } catch { }
        }
        diskBytes = total; lastPrune = Date()
    }
}

/// Private, bounded artwork storage. No account headers, cookies or URL strings
/// are persisted. Image files live in Caches, outside cloud backups.
actor AppleArtworkCache {
    nonisolated static func publicImage(_ value: String?) -> URL? {
        guard let value, let url = URL(string: value), url.scheme == "https",
              url.user == nil, url.password == nil, AppleArtworkCache.permits(url),
              let parts = URLComponents(url: url, resolvingAgainstBaseURL: false),
              (parts.queryItems ?? []).allSatisfy({ ["size", "width", "height", "alpha", "w", "h"].contains($0.name) }) else { return nil }
        return url
    }

    typealias Fetch = @Sendable (URL) async throws -> (Data, HTTPURLResponse)
    static let memory = AppleArtworkMemory()
    static let shared = AppleArtworkCache()
    fileprivate static let lifetime: TimeInterval = 7 * 24 * 60 * 60
    private static let maximumImageBytes = 20 * 1024 * 1024
    private static let session: URLSession = {
        let configuration = URLSessionConfiguration.ephemeral
        configuration.urlCache = nil
        configuration.httpCookieStorage = nil
        configuration.urlCredentialStorage = nil
        configuration.httpMaximumConnectionsPerHost = 6
        configuration.timeoutIntervalForRequest = 25
        configuration.timeoutIntervalForResource = 60
        #if DEBUG && os(iOS)
        if ProcessInfo.processInfo.arguments.contains("--torve-metadata-live-review") {
            _ = AppleLibraryBackendIsolation.configured(configuration)
        }
        #endif
        return URLSession(configuration: configuration)
    }()
    private let directory: URL
    private let disk: AppleArtworkDisk
    private let memory: AppleArtworkMemory
    private let fetch: Fetch
    private let sleep: @Sendable (TimeInterval) async throws -> Void
    private var cooldowns: [String: Date] = [:]
    nonisolated static let retryNotification = Notification.Name("TorveArtworkRetryFailed")
    nonisolated static func retryFailed() {
        Task { @MainActor in NotificationCenter.default.post(name: retryNotification, object: nil) }
    }
    private var generation = 0
    private var requests: [AppleArtworkRequest: (id: UUID, task: Task<AppleArtworkBitmap, Error>)] = [:]
    private var downloads: [URL: (id: UUID, task: Task<(Data, HTTPURLResponse), Error>)] = [:]
    private var warming: [AppleArtworkRequest: UUID] = [:]
    private var warmQueue: [AppleArtworkRequest] = []

    init(directory: URL? = nil, maximumDiskBytes: Int = 256 * 1024 * 1024,
         memory: AppleArtworkMemory = AppleArtworkCache.memory,
         fetch: @escaping Fetch = { try await AppleArtworkCache.download($0) },
         sleep: @escaping @Sendable (TimeInterval) async throws -> Void = { seconds in
             try await Task.sleep(nanoseconds: UInt64(max(0, seconds) * 1_000_000_000))
         }) {
        let directory = directory ?? FileManager.default.urls(for: .cachesDirectory, in: .userDomainMask)[0]
            .appendingPathComponent("TorveArtwork-provider-v2", isDirectory: true)
        self.directory = directory
        self.disk = AppleArtworkDisk(directory: directory, maximumBytes: maximumDiskBytes)
        self.memory = memory
        self.fetch = fetch
        self.sleep = sleep
    }

    nonisolated static func key(_ url: URL) -> String {
        SHA256.hash(data: Data(url.absoluteString.utf8)).map { String(format: "%02x", $0) }.joined()
    }

    func image(for url: URL, maxPixelSize: Int = 1600) async throws -> AppleArtworkBitmap {
        let request = AppleArtworkRequest(url: url, maxPixelSize: maxPixelSize)
        let url = request.url
        if let cached = memory.image(for: url, maxPixelSize: request.maxPixelSize) { return cached }
        if let pending = requests[request] { return try await pending.task.value }
        let id = UUID(), version = generation
        // A disappearing shelf must not cancel a download another visible card
        // needs. The shared task completes and warms the cache for the next view.
        let task = Task { try await self.readOrFetch(request, generation: version) }
        requests[request] = (id, task)
        defer {
            if requests[request]?.id == id { requests[request] = nil }
            if !requests.keys.contains(where: { $0.url == url }) { downloads[url] = nil }
        }
        return try await task.value
    }

    /// Warm only the next visible content, never a complete catalogue. Visible
    /// cards join the same tasks; cancellation stops scheduling further images.
    func prefetch(_ values: [AppleArtworkRequest]) async {
        let version = generation
        var seen = Set<AppleArtworkRequest>()
        let values = Array(values.filter { seen.insert($0).inserted }.prefix(24))
        enqueue(values)
        // Callers that need a completed warmup can await it; scheduling a second
        // viewport never silently drops its work when all download lanes are busy.
        while version == generation, !Task.isCancelled,
              values.contains(where: { warming[$0] != nil || warmQueue.contains($0) }) {
            try? await Task.sleep(nanoseconds: 10_000_000)
        }
    }

    func enqueue(_ values: [AppleArtworkRequest]) {
        var seen = Set<AppleArtworkRequest>()
        let next = values.filter { seen.insert($0).inserted && Self.permits($0.url) &&
            warming[$0] == nil && memory.image(for: $0.url, maxPixelSize: $0.maxPixelSize) == nil }
        let selected = Set(next)
        warmQueue = Array((next + warmQueue.filter { !selected.contains($0) }).prefix(48))
        drainWarmQueue()
    }

    private func drainWarmQueue() {
        while warming.count < 6, !warmQueue.isEmpty {
            let value = warmQueue.removeFirst()
            guard memory.image(for: value.url, maxPixelSize: value.maxPixelSize) == nil else { continue }
            let id = UUID(); warming[value] = id
            Task { await self.warm(value, id: id) }
        }
    }

    private func warm(_ value: AppleArtworkRequest, id: UUID) async {
        defer {
            if warming[value] == id { warming[value] = nil; drainWarmQueue() }
        }
        _ = try? await image(for: value.url, maxPixelSize: value.maxPixelSize)
    }

    /// A real thumbnail of this exact selected poster arrives with metadata.
    /// Keep it separate from the full bitmap so quality can improve in place.
    func preparePreview(_ encoded: String, for url: URL) async {
        guard Self.permits(url), encoded.count <= 48_000,
              memory.image(for: url, maxPixelSize: 128) == nil,
              let bytes = Data(base64Encoded: encoded), bytes.count <= 32_000 else { return }
        let version = generation, expiry = Date().addingTimeInterval(Self.lifetime)
        let image = try? await AppleArtworkWorker.run { Self.decode(bytes, expiresAt: expiry, maxPixelSize: 128) }
        guard version == generation, let image else { return }
        memory.insert(image, for: url, maxPixelSize: 128)
    }

    /// Prepare the saved first screen before publishing its rows. This path never
    /// waits for the network; missing artwork is left to the visible image loader.
    func prefetchCached(_ values: [AppleArtworkRequest]) async {
        let version = generation
        var seen = Set<AppleArtworkRequest>()
        let requests = Array(values.filter { seen.insert($0).inserted }.prefix(12))
        await withTaskGroup(of: Void.self) { group in
            for request in requests where memory.image(for: request.url, maxPixelSize: request.maxPixelSize) == nil {
                group.addTask { await self.warmCached(request, generation: version) }
            }
        }
    }

    private func warmCached(_ request: AppleArtworkRequest, generation version: Int) async {
        guard !Task.isCancelled, let image = try? await storedImage(request),
              !Task.isCancelled, version == generation else { return }
        memory.insert(image, for: request.url, maxPixelSize: request.maxPixelSize)
    }

    func clear() async {
        generation += 1
        #if os(iOS)
        await HomeHeroCache.shared.clear()
        #endif
        await MainActor.run { AppleStableArtwork.clear() }
        requests.values.forEach { $0.task.cancel() }
        warming.removeAll(); warmQueue.removeAll()
        requests.removeAll()
        downloads.values.forEach { $0.task.cancel() }; downloads.removeAll()
        memory.clear(); cooldowns.removeAll()
        await disk.clear(generation: generation)
    }

    /// A process relaunch restores local artwork before starting refresh work.
    /// This path never downloads and never joins a pending network request.
    func cachedImage(for url: URL, maxPixelSize: Int = 1600) async -> AppleArtworkBitmap? {
        guard Self.permits(url) else { return nil }
        let request = AppleArtworkRequest(url: url, maxPixelSize: maxPixelSize), version = generation
        if let image = memory.image(for: request.url, maxPixelSize: request.maxPixelSize) { return image }
        guard let image = try? await storedImage(request), version == generation else { return nil }
        memory.insert(image, for: request.url, maxPixelSize: request.maxPixelSize)
        return image
    }

    private func storedImage(_ request: AppleArtworkRequest) async throws -> AppleArtworkBitmap? {
        let url = request.url
        guard ["https", "http"].contains(url.scheme?.lowercased() ?? "") else { throw URLError(.unsupportedURL) }
        let file = directory.appendingPathComponent(Self.key(url))
        let now = Date()
        return try await AppleArtworkWorker.run { () -> AppleArtworkBitmap? in
          if let attributes = try? file.resourceValues(forKeys: [.contentModificationDateKey, .fileSizeKey]),
           let date = attributes.contentModificationDate, now.timeIntervalSince(date) < Self.lifetime,
           let size = attributes.fileSize, size <= Self.maximumImageBytes,
           let bytes = try? Data(contentsOf: file, options: .mappedIfSafe),
           let image = Self.decode(bytes, expiresAt: date.addingTimeInterval(Self.lifetime), maxPixelSize: request.maxPixelSize) {
              return image
          }
          return nil
        }
    }

    private func readOrFetch(_ request: AppleArtworkRequest, generation version: Int) async throws -> AppleArtworkBitmap {
        let url = request.url
        let file = directory.appendingPathComponent(Self.key(url))
        let now = Date()
        let cached = try await storedImage(request)
        try Task.checkCancellation()
        guard version == generation else { throw CancellationError() }
        if let cached { memory.insert(cached, for: url, maxPixelSize: request.maxPixelSize); return cached }
        let (bytes, response) = try await downloaded(url)
        try Task.checkCancellation()
        guard version == generation else { throw CancellationError() }
        guard (200...299).contains(response.statusCode), bytes.count <= Self.maximumImageBytes else {
            throw URLError(.cannotDecodeContentData)
        }
        guard let image = try await AppleArtworkWorker.run({ Self.decode(bytes,
            expiresAt: now.addingTimeInterval(Self.lifetime), maxPixelSize: request.maxPixelSize) }) else { throw URLError(.cannotDecodeContentData) }
        try Task.checkCancellation()
        guard version == generation else { throw CancellationError() }
        let controls = (response.value(forHTTPHeaderField: "Cache-Control") ?? "").lowercased()
        if !controls.components(separatedBy: ",").contains(where: { $0.trimmingCharacters(in: .whitespaces) == "no-store" }) {
            memory.insert(image, for: url, maxPixelSize: request.maxPixelSize)
            await disk.store(bytes, file: file, generation: version)
        }
        return image
    }

    private func downloaded(_ url: URL) async throws -> (Data, HTTPURLResponse) {
        if let pending = downloads[url] { return try await pending.task.value }
        let id = UUID()
        let task = Task { try await self.fetchWithRecovery(url) }
        downloads[url] = (id, task)
        return try await task.value
    }

    private func fetchWithRecovery(_ url: URL) async throws -> (Data, HTTPURLResponse) {
        let host = url.host ?? "", deadline = Date().addingTimeInterval(35)
        for attempt in 0..<3 {
            try Task.checkCancellation()
            if let until = cooldowns[host], until > Date() {
                let delay = until.timeIntervalSinceNow
                guard until < deadline else { throw AppleArtworkHTTPError(status: 429, retryAfter: delay) }
                try await sleep(delay)
            }
            let value: (Data, HTTPURLResponse)
            do {
                #if DEBUG && os(iOS)
                let networkStarted = ProcessInfo.processInfo.systemUptime
                #endif
                value = try await fetch(url)
                #if DEBUG && os(iOS)
                await MainActor.run {
                    ApplePosterLatencyReview.network(url: url.absoluteString, status: value.1.statusCode,
                        seconds: ProcessInfo.processInfo.systemUptime - networkStarted)
                }
                #endif
            }
            catch {
                if let error = error as? URLError, attempt < 1,
                   [.networkConnectionLost, .cannotConnectToHost, .notConnectedToInternet].contains(error.code) {
                    try await sleep(1); continue
                }
                throw error
            }
            guard !(200...299).contains(value.1.statusCode) else { return value }
            let delay = TimeInterval(value.1.value(forHTTPHeaderField: "Retry-After") ?? "") ?? Double(attempt + 1)
            let error = AppleArtworkHTTPError(status: value.1.statusCode, retryAfter: max(1, delay))
            guard error.transient, attempt < 2 else { throw error }
            let until = Date().addingTimeInterval(error.retryAfter)
            guard until < deadline else { throw error }
            cooldowns[host] = max(cooldowns[host] ?? .distantPast, until)
        }
        throw URLError(.cannotLoadFromNetwork)
    }

    nonisolated private static func decode(_ bytes: Data, expiresAt: Date, maxPixelSize: Int) -> AppleArtworkBitmap? {
        guard let source = CGImageSourceCreateWithData(bytes as CFData, nil),
              let image = CGImageSourceCreateThumbnailAtIndex(source, 0, [
                kCGImageSourceCreateThumbnailFromImageAlways: true,
                kCGImageSourceCreateThumbnailWithTransform: true,
                kCGImageSourceShouldCacheImmediately: true,
                kCGImageSourceThumbnailMaxPixelSize: maxPixelSize,
              ] as CFDictionary) else { return nil }
        return AppleArtworkBitmap(image, expiresAt: expiresAt)
    }

    nonisolated static func permits(_ url: URL) -> Bool {
        let host = url.host?.lowercased() ?? ""
        if AppleArtworkProviderPolicy.userManagedOnly {
            return ["http", "https"].contains(url.scheme?.lowercased() ?? "") && !host.isEmpty &&
                !(host == "api.torve.app" && url.path.hasPrefix("/apple-metadata"))
        }
        return ["http", "https"].contains(url.scheme?.lowercased() ?? "") && !host.isEmpty &&
            host != "tmdb.org" && !host.hasSuffix(".tmdb.org") &&
            host != "themoviedb.org" && !host.hasSuffix(".themoviedb.org")
    }

    private static func download(_ url: URL) async throws -> (Data, HTTPURLResponse) {
        guard permits(url) else { throw URLError(.unsupportedURL) }
        let (file, response) = try await session.download(from: url)
        defer { try? FileManager.default.removeItem(at: file) }
        guard let response = response as? HTTPURLResponse,
              let size = try file.resourceValues(forKeys: [.fileSizeKey]).fileSize,
              size <= maximumImageBytes else { throw URLError(.dataLengthExceedsMaximum) }
        return (try Data(contentsOf: file), response)
    }

}

#if canImport(SwiftUI)
import SwiftUI

/// Same rendering contract as AsyncImage, with app-owned persistence on iOS 17+.
struct AppleCachedImage<Content: View>: View {
    #if DEBUG && os(iOS)
    @Environment(\.posterLatencyStage) private var posterLatencyStage
    #endif
    let url: URL?
    let maxPixelSize: Int
    let fallbackURL: URL?
    let requiresClearLogo: Bool
    private let content: (AsyncImagePhase) -> Content
    @State private var phase: AsyncImagePhase = .empty
    @State private var loadedRequest: AppleArtworkRequest?
    @State private var retryRevision = 0
    private var request: AppleArtworkRequest? { url.map { AppleArtworkRequest(url: $0, maxPixelSize: maxPixelSize) } }

    init(url: URL?, maxPixelSize: Int = 1600, fallbackURL: URL? = nil, requiresClearLogo: Bool = false, @ViewBuilder content: @escaping (AsyncImagePhase) -> Content) {
        self.url = url; self.maxPixelSize = maxPixelSize; self.fallbackURL = fallbackURL; self.requiresClearLogo = requiresClearLogo; self.content = content
    }

    init<I: View, P: View>(url: URL?, maxPixelSize: Int = 1600, @ViewBuilder content: @escaping (Image) -> I,
                           @ViewBuilder placeholder: @escaping () -> P) where Content == _ConditionalContent<I, P> {
        self.init(url: url, maxPixelSize: maxPixelSize) { phase in
            if let image = phase.image { content(image) } else { placeholder() }
        }
    }

    private var fullPhase: AsyncImagePhase {
        if loadedRequest == request, phase.image != nil || phase.error != nil { return phase }
        if let request, let cached = AppleArtworkCache.memory.image(for: request.url, maxPixelSize: request.maxPixelSize) {
            if requiresClearLogo && !AppleClearLogo.accepts(cached.image) { return .empty }
            return .success(Image(decorative: cached.image, scale: 1))
        }
        return .empty
    }

    private var visiblePhase: AsyncImagePhase {
        if fullPhase.image != nil { return fullPhase }
        if requiresClearLogo { return fullPhase }
        if let fallbackURL, let poster = AppleArtworkCache.memory.image(for: fallbackURL, maxPixelSize: AppleArtworkRequest.posterPixels) {
            return .success(Image(decorative: poster.image, scale: 1))
        }
        if let request,
           let preview = AppleArtworkCache.memory.image(for: request.url, maxPixelSize: 128) {
            return .success(Image(decorative: preview.image, scale: 1))
        }
        // A newly opened detail already has this title's selected poster. Use
        // that decoded image while its larger background is being fetched.
        if let fallbackURL, let image = AppleArtworkCache.memory.image(for: fallbackURL, maxPixelSize: 128) {
            return .success(Image(decorative: image.image, scale: 1))
        }
        return fullPhase
    }

    private var displayedURL: URL? {
        if fullPhase.image != nil { return url }
        if let fallbackURL, AppleArtworkCache.memory.image(for: fallbackURL, maxPixelSize: AppleArtworkRequest.posterPixels) != nil { return fallbackURL }
        if let request, AppleArtworkCache.memory.image(for: request.url, maxPixelSize: 128) != nil { return url }
        return fallbackURL ?? url
    }

    var body: some View {
        content(visiblePhase)
        #if DEBUG && os(iOS)
            .background(ApplePosterLatencyProbe(url: displayedURL?.absoluteString ?? "missing", ready: visiblePhase.image != nil, stage: posterLatencyStage))
            .background(ApplePosterLatencyProbe(url: url?.absoluteString ?? "missing", ready: fullPhase.image != nil, stage: posterLatencyStage + "-full"))
        #endif
        .task(id: "\(request?.memoryKey ?? "missing"):\(retryRevision)") {
            loadedRequest = request
            guard let request else { phase = .empty; return }
            if let image = AppleArtworkCache.memory.image(for: request.url, maxPixelSize: request.maxPixelSize) {
                guard !requiresClearLogo || AppleClearLogo.accepts(image.image) else { phase = .empty; return }
                phase = .success(Image(decorative: image.image, scale: 1)); return
            }
            phase = .empty
            do {
                let image = try await AppleArtworkCache.shared.image(for: request.url, maxPixelSize: request.maxPixelSize)
                guard !Task.isCancelled else { return }
                guard !requiresClearLogo || AppleClearLogo.accepts(image.image) else { phase = .empty; return }
                phase = .success(Image(decorative: image.image, scale: 1))
            } catch {
                guard !Task.isCancelled else { return }
                phase = .failure(error)
            }
        }
        .onReceive(NotificationCenter.default.publisher(for: AppleArtworkCache.retryNotification)) { _ in
            if phase.error != nil { retryRevision += 1 }
        }
    }
}
#endif
