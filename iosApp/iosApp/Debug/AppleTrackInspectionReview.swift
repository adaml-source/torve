#if DEBUG && os(iOS)
import SwiftUI
import shared

/// Uses the production picker/parser/cache with original HTTP MKV and MP4 files.
struct AppleTrackInspectionReview: View {
    @State private var sources = false
    @State private var reads = ""
    @State private var transport = "Not checked"
    @State private var automaticCheck = ""
    @ObservedObject private var cache = AppleSourceTrackCache.shared
    private var owner: String { AppleViewModels.shared.nativeFeatures().owner() }
    private static let streams = [
        ("Original multi audio", "audio.mp4"),
        // Deliberately wrong filename hint: the file itself has English audio only.
        ("Original subtitle source.2026.1080p.German", "subtitle.mkv")
    ].map { title, file in
        StreamParser.shared.parse(stream: StremioStream(name: "Original track fixture", title: title,
            infoHash: nil, infoHashSnake: nil, hash: nil, fileIdx: nil,
            url: "http://127.0.0.1:18181/" + file, externalUrl: nil, magnet: nil, ytId: nil, behaviorHints: nil, description: nil),
            fallbackAddonName: "Original track fixture", addonBaseUrl: nil)
    }
    var body: some View {
        List {
            if !automaticCheck.isEmpty { Text(automaticCheck).accessibilityIdentifier("inspection.automatic") }
            Button("Reset track cache") { cache.clearForReview() }
            Button("Inspect sources") { sources = true }
            Button("Include German subtitles") { ApplePreferencesStore.shared.vm.setAllowSubtitleLanguageFallback(enabled: true) }
            Text("Cached files: \(Self.streams.filter { cache.entry(key: AppleSourceTrackCache.key($0, owner: owner)) != nil }.count)")
                .accessibilityIdentifier("inspection.cached")
            Text(reads).accessibilityIdentifier("inspection.reads")
            Button("Check authenticated reads and cancellation") { Task { await checkTransport() } }
            Text(transport).accessibilityIdentifier("inspection.transport")
        }.navigationTitle("Pre-play inspection check")
            .sheet(isPresented: $sources) {
                StreamPickerView(streams: Self.streams, isResolving: false,
                    onStreamSelected: { _ in }, onDismiss: { sources = false })
            }
            .task {
                await refreshReads()
                if ProcessInfo.processInfo.arguments.contains("--torve-audio-scanning-review") { await checkCachedScanning() }
            }
            .onChange(of: sources) { _, shown in if !shown { Task { await refreshReads() } } }
    }
    private func checkCachedScanning() async {
        let preferences = ApplePreferencesStore.shared
        let previous = preferences.sourceAudioScanningEnabled(owner: owner)
        let file = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString + ".json")
        defer { preferences.setSourceAudioScanningEnabled(previous, owner: owner); try? FileManager.default.removeItem(at: file) }
        let cache = AppleSourceTrackCache(file: file)
        let check = AppleSourceTrackInspection(cache: cache)
        func stream(_ path: String, cached: Bool = true) -> ParsedStream {
            StreamParser.shared.parse(stream: StremioStream(name: cached ? "[TB+] Torrentio" : "Newznab",
                title: "Original track fixture", infoHash: nil, infoHashSnake: nil, hash: nil, fileIdx: nil,
                url: "http://127.0.0.1:18182" + path, externalUrl: nil, magnet: nil, ytId: nil,
                behaviorHints: nil, description: nil), fallbackAddonName: "AIOStreams", addonBaseUrl: "http://127.0.0.1:18182")
        }
        func counts() async -> [String: Int] {
            guard let (data, _) = try? await URLSession.shared.data(from: URL(string: "http://127.0.0.1:18182/counts")!),
                  let value = try? JSONSerialization.jsonObject(with: data) as? [String: Any] else { return [:] }
            return value["counts"] as? [String: Int] ?? [:]
        }
        func wait() async {
            for _ in 0..<300 {
                if !check.checking { return }
                try? await Task.sleep(for: .milliseconds(100))
            }
        }
        var checks: [String: Bool] = [:]
        let sources = [stream("/resolver/audio"), stream("/resolver/subtitle"), stream("/resolver/uncached", cached: false)]
        let before = await counts()
        preferences.setSourceAudioScanningEnabled(false, owner: owner)
        check.start(sources, owner: owner)
        try? await Task.sleep(for: .milliseconds(250))
        let afterDisabled = await counts()
        checks["disabledMakesNoRequests"] = before == afterDisabled && !check.checking && check.completed == 0
        preferences.setSourceAudioScanningEnabled(true, owner: owner)
        check.start(sources, owner: owner); await wait()
        let audio = cache.applying(to: sources[0], owner: owner), subtitle = cache.applying(to: sources[1], owner: owner)
        checks["cachedAddonTracksRead"] = audio.trackLanguagesVerified && subtitle.trackLanguagesVerified && check.completed == 2
        checks["germanAudioFound"] = SourceLanguages.shared.codes(stream: audio).contains("DE")
        checks["subtitlesDoNotBecomeAudio"] = !SourceLanguages.shared.codes(stream: subtitle).contains("DE") &&
            SourceLanguages.shared.subtitleCodes(stream: subtitle).contains("DE")
        let afterEnabled = await counts()
        checks["uncachedResolverSkipped"] = (afterEnabled["/resolver/uncached"] ?? 0) == (before["/resolver/uncached"] ?? 0)
        checks["eachResolverCalledOnce"] = ["/resolver/audio", "/resolver/subtitle"].allSatisfy {
            (afterEnabled[$0] ?? 0) - (before[$0] ?? 0) == 1
        }
        let reopened = AppleSourceTrackInspection(cache: AppleSourceTrackCache(file: file))
        reopened.start(sources, owner: owner)
        let afterReopen = await counts()
        checks["reopenReusesPersistedTracks"] = !reopened.checking && afterEnabled == afterReopen
        check.start([stream("/rate-limit"), stream("/resolver/uncached")], owner: owner); await wait()
        let afterLimit = await counts()
        checks["rateLimitStopsBatch"] = check.rateLimited &&
            (afterLimit["/resolver/uncached"] ?? 0) == (before["/resolver/uncached"] ?? 0)
        let passed = checks.values.allSatisfy { $0 }
        automaticCheck = passed ? "PASS: cached audio scanning and disable control" : "FAIL: " + checks.filter { !$0.value }.keys.sorted().joined(separator: ", ")
        let report: [String: Any] = ["passed": passed, "checks": checks, "physicalDeviceTest": false]
        if let data = try? JSONSerialization.data(withJSONObject: report, options: [.prettyPrinted, .sortedKeys]) {
            try? data.write(to: FileManager.default.urls(for: .documentDirectory, in: .userDomainMask)[0].appendingPathComponent("audio-scanning-check.json"))
        }
    }
    private func refreshReads() async {
        guard let url = URL(string: "http://127.0.0.1:18181/counts"),
              let (data, _) = try? await URLSession.shared.data(from: url),
              let values = try? JSONDecoder().decode([String: Int].self, from: data) else { reads = "Read count unavailable"; return }
        reads = "File reads: \((values["/audio.mp4"] ?? 0) + (values["/subtitle.mkv"] ?? 0))"
    }
    private func checkTransport() async {
        transport = "Checking"
        let auth = await AppleSourceTrackInspection.inspect(url: URL(string: "http://127.0.0.1:18181/auth.mkv")!,
            headers: ["X-Probe-Test": "original-fixture-only"])
        guard auth?.audio.contains(where: { SourceLanguages.shared.normalize(value: $0) == "EN" }) == true,
              auth?.subtitles.contains(where: { SourceLanguages.shared.normalize(value: $0) == "DE" }) == true else {
            transport = "Authenticated inspection failed"; return
        }
        let missing = await AppleSourceTrackInspection.inspect(url: URL(string: "http://127.0.0.1:18181/missing")!)
        guard missing == nil else { transport = "Missing file incorrectly verified"; return }
        let start = Date()
        let slow = Task { await AppleSourceTrackInspection.inspect(url: URL(string: "http://127.0.0.1:18181/slow")!) }
        try? await Task.sleep(for: .milliseconds(250))
        slow.cancel()
        let cancelled = await slow.value
        guard cancelled == nil, Date().timeIntervalSince(start) < 3 else { transport = "Cancellation failed"; return }
        // Reading another profile's entry or a different file must never reuse these tracks.
        guard Self.streams.allSatisfy({ cache.entry(key: AppleSourceTrackCache.key($0, owner: owner + ":other")) == nil }),
              AppleSourceTrackCache.key(Self.streams[0], owner: owner) != AppleSourceTrackCache.key(Self.streams[1], owner: owner) else {
            transport = "Cache isolation failed"; return
        }
        transport = "Authenticated read, missing file, cancellation and cache isolation passed"
    }
}
#endif
