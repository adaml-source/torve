import Foundation
import Combine
import shared

/// Checks ready files and cached addon sources; never scans uncached addon jobs.
/// Each sheet processes a small batch sequentially; closing it cancels its current read.
@MainActor final class AppleSourceTrackInspection: ObservableObject {
    @Published private(set) var checking = false
    @Published private(set) var completed = 0
    @Published private(set) var unavailable = 0
    @Published private(set) var remaining = 0
    @Published private(set) var rateLimited = false
    private var attempted = Set<String>()
    private var task: Task<Void, Never>?
    private var generation = UUID()
    private let cache: AppleSourceTrackCache
    init(cache: AppleSourceTrackCache = .shared) { self.cache = cache }

    static func readableURL(_ stream: ParsedStream) -> URL? {
        guard stream.configuredNzb == nil, AddonTrackInspectionPolicy.shared.canInspect(stream: stream),
              let address = stream.directUrl, let url = URL(string: address),
              ["http", "https"].contains(url.scheme?.lowercased() ?? ""),
              AppleSourceInspectionRequest.isVideoTarget(url) else { return nil }
        return url
    }

    func start(_ streams: [ParsedStream], owner: String, retry: Bool = false, automatic: Bool = false) {
        cancel()
        guard ApplePreferencesStore.shared.sourceAudioScanningEnabled(owner: owner) else { return }
        if retry { attempted.removeAll(); unavailable = 0; completed = 0 }
        rateLimited = false
        let generation = self.generation
        var seen = Set<String>()
        let candidates = streams.compactMap { stream -> (String, URL, Bool)? in
            guard let key = AppleSourceTrackCache.key(stream, owner: owner), seen.insert(key).inserted,
                  cache.entry(key: key) == nil, !attempted.contains(key),
                  let url = Self.readableURL(stream) else { return nil }
            return (key, url, stream.isCached)
        }
        // A long source list must not silently initiate hundreds of network reads.
        let scan = automatic ? Set(streams.filter { AddonTrackInspectionPolicy.shared.canInspectAutomatically(stream: $0) }
            .compactMap { AppleSourceTrackCache.key($0, owner: owner) }) : nil
        let batch = Array(candidates.lazy.filter { scan?.contains($0.0) ?? true }.prefix(12))
        remaining = candidates.count - batch.count
        guard !batch.isEmpty else { checking = false; return }
        checking = true
        task = Task { [weak self] in
            guard let self else { return }
            for (index, candidate) in batch.enumerated() {
                let (key, sourceURL, cached) = candidate
                guard !Task.isCancelled, self.generation == generation,
                      ApplePreferencesStore.shared.sourceAudioScanningEnabled(owner: owner),
                      owner == AppleViewModels.shared.nativeFeatures().owner() else { break }
                let headers = AppleViewModels.shared.nativeFeatures().peekPlaybackHeaders(url: sourceURL.absoluteString)
                var result: (audio: [String], subtitles: [String])?
                var fileURL = sourceURL
                do {
                    if cached { fileURL = try await AppleSourceInspectionRequest().resolve(url: sourceURL, headers: headers) }
                    try Task.checkCancellation()
                    let fileHeaders = fileURL == sourceURL ? headers :
                        AppleViewModels.shared.nativeFeatures().peekPlaybackHeaders(url: fileURL.absoluteString)
                    result = await Self.inspect(url: fileURL, headers: fileHeaders)
                } catch is CancellationError { break }
                catch AppleSourceInspectionRequest.Failure.rateLimited {
                    guard self.generation == generation, !Task.isCancelled,
                          owner == AppleViewModels.shared.nativeFeatures().owner() else { break }
                    self.rateLimited = true
                    self.remaining += batch.count - index
                    break
                } catch { result = nil }
                guard !Task.isCancelled, self.generation == generation,
                      ApplePreferencesStore.shared.sourceAudioScanningEnabled(owner: owner),
                      owner == AppleViewModels.shared.nativeFeatures().owner() else { break }
                self.attempted.insert(key); self.completed += 1
                if let result {
                    self.cache.save(audio: result.audio, subtitles: result.subtitles,
                        keys: [key, AppleSourceTrackCache.urlKey(fileURL, owner: owner)])
                } else { self.unavailable += 1 }
            }
            if self.generation == generation { self.checking = false; self.task = nil }
        }
    }
    func cancel() { generation = UUID(); task?.cancel(); task = nil; checking = false }

    /// The loopback reader preserves headers/ranges while bounding the metadata read.
    /// VLC's parser examines MP4/MKV/HLS metadata without any playback side effects.
    static func inspect(url: URL, headers: [String: String] = [:]) async -> (audio: [String], subtitles: [String])? {
        let relay = ApplePlaybackHTTPRelay()
        var probe: AppleMediaProbe?
        let deadline = Task { @MainActor in
            do { try await Task.sleep(for: .seconds(10)) } catch { return }
            relay.stop()
        }
        defer { deadline.cancel(); probe?.cancel(); relay.stop() }
        return await withTaskCancellationHandler(operation: {
            do {
                let address = try await relay.start(url: url, headers: headers, inspectionByteLimit: 8 * 1024 * 1024)
                try Task.checkCancellation()
                let parser = AppleMediaProbe(url: address, timeout: 8000); probe = parser
                guard parser.start() else { return nil }
                let started = Date()
                while parser.result == 0 && Date().timeIntervalSince(started) < 9 {
                    try await Task.sleep(for: .milliseconds(100))
                }
                try Task.checkCancellation()
                guard parser.result == 1 else { return nil }
                return (parser.audioLanguages, parser.subtitleLanguages)
            } catch { return nil }
        }, onCancel: { Task { @MainActor in relay.stop() } })
    }
}
