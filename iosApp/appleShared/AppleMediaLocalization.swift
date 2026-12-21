import SwiftUI
import shared

/// Share prepared presentations with newly constructed lazy cards synchronously.
/// The Kotlin repository still owns provider requests, policy and persistence.
@MainActor private enum ApplePreparedPresentation {
    struct Entry { let item: MediaItem; let expires: Date }
    static var values: [String: Entry] = [:]
    static var pending: [String: Task<MediaItem?, Never>] = [:]
    struct Request {
        let id: String; let type: String; let language: String
        let continuation: CheckedContinuation<MediaItem?, Never>
        var numericID: Int? { Int(id.hasPrefix("tmdb:") ? String(id.dropFirst(5)) : id) }
    }
    static var queued: [Request] = []
    static var batchCount = 0
    static var scheduled = false
    static var cachePriming: [String: (id: UUID, task: Task<Void, Never>)] = [:]
    static var repairTasks: [String: Task<Void, Never>] = [:]
    static var detailTasks: [String: Task<Void, Never>] = [:]
    static var detailRefreshes: [String: Date] = [:]
    struct Refresh { let id: String; let type: String; let language: String; let key: String }
    static var refreshQueue: [Refresh] = []
    static var refreshing = Set<String>()
    static var refreshCount = 0
    static var refreshAttempts: [String: Date] = [:]
    static func store(_ item: MediaItem, key: String) {
        // A late provisional batch must never replace a completed translation.
        if item.presentationPending, let ready = value(key), !ready.presentationPending,
           ready.posterUrl != nil || item.posterUrl == nil { return }
        let hasArtwork = item.posterUrl != nil || item.backdropUrl != nil
        values[key] = Entry(item: item, expires: Date().addingTimeInterval(!hasArtwork ? 15 : item.presentationPending ? 30 : 1800))
        while values.count > 400, let oldest = values.min(by: { $0.value.expires < $1.value.expires })?.key { values.removeValue(forKey: oldest) }
        NotificationCenter.default.post(name: AppleMediaLocalization.changed, object: key, userInfo: ["item": item])
    }
    static func refreshPartial(id: String, type: String, language: String) {
        let key = AppleMediaLocalization.key(id,type,language)
        guard !refreshing.contains(key), (refreshAttempts[key] ?? .distantPast).addingTimeInterval(30) < Date() else { return }
        refreshing.insert(key)
        refreshQueue.append(Refresh(id:id,type:type,language:language,key:key))
        // Rapid scrolling must not create hundreds of background lookups.
        while refreshQueue.count > 48 { refreshing.remove(refreshQueue.removeFirst().key) }
        drainRefreshes()
    }
    static func drainRefreshes() {
        while refreshCount < 2, !refreshQueue.isEmpty {
            let request = refreshQueue.removeFirst(); refreshCount += 1
            refreshAttempts[request.key] = Date()
            while refreshAttempts.count > 400, let oldest = refreshAttempts.min(by: { $0.value < $1.value })?.key { refreshAttempts[oldest] = nil }
            Task { @MainActor in
                if let item = try? await AppleViewModels.shared.nativeFeatures().localizedMedia(mediaId:request.id,type:request.type,language:request.language), !item.presentationPending {
                    await preparePreviews(item); store(item,key:request.key)
                }
                refreshing.remove(request.key); refreshCount -= 1; drainRefreshes()
            }
        }
    }
    static func prime(ids: [String], type: String, language: String) async {
        let ids = Array(Set(ids)).sorted()
        // Presentation records can outlive decoded images. Restore their tiny
        // previews before publishing, even when no HTTP lookup is necessary.
        for id in ids {
            if let item = value(AppleMediaLocalization.key(id, type, language)) {
                await preparePreviews(item)
            }
        }
        let missing = ids.filter {
            let key = AppleMediaLocalization.key($0, type, language)
            let cached = value(key)
            // A normal title lookup may have filled the record without inline
            // previews. It still benefits from a cache-only preview lookup.
            let needsPreviews = cached == nil || (cached?.posterPreviewBase64 == nil && cached?.artworkPreviews.isEmpty == true)
            return needsPreviews && cachePriming[key] == nil
        }
        for start in stride(from: 0, to: missing.count, by: 12) {
            let batch = Array(missing[start..<min(missing.count, start + 12)])
            let keys = batch.map { AppleMediaLocalization.key($0, type, language) }
            let token = UUID()
            // Publication tasks are replaced as shelves and ratings arrive.
            // Their cancellation must not cancel or duplicate shared priming.
            let task = Task { @MainActor in
                let ready = (try? await AppleViewModels.shared.nativeFeatures()
                    .cachedPresentations(mediaIds: batch, type: type, language: language)) ?? []
                for item in ready { await retain(item, type: type, language: language) }
                for key in keys where cachePriming[key]?.id == token { cachePriming[key] = nil }
            }
            for key in keys { cachePriming[key] = (token, task) }
        }
        var awaited = Set<UUID>()
        for id in ids {
            if let pending = cachePriming[AppleMediaLocalization.key(id, type, language)], awaited.insert(pending.id).inserted {
                await pending.task.value
            }
        }
    }
    static func preparePreviews(_ item: MediaItem) async {
        if let preview = item.posterPreviewBase64, let url = item.posterUrl.flatMap(URL.init(string:)) {
            await AppleArtworkCache.shared.preparePreview(preview, for: url)
        }
        for (address, preview) in item.artworkPreviews where address != item.posterUrl {
            if let url = URL(string: address) { await AppleArtworkCache.shared.preparePreview(preview, for: url) }
        }
    }
    static func retain(_ item: MediaItem, type: String, language: String) async {
        let id = item.tmdbId.map { String($0.int32Value) } ?? item.id
        await preparePreviews(item)
        store(item,key:AppleMediaLocalization.key(id,type,language))
        if item.presentationPending { refreshPartial(id:id,type:type,language:language) }
    }
    static func schedule() {
        guard !scheduled, batchCount < 2, !queued.isEmpty else { return }
        scheduled = true
        Task {
            try? await Task.sleep(for: .milliseconds(12))
            scheduled = false
            guard batchCount < 2, let first = queued.first else { return }
            var batch: [Request] = []
            queued = queued.filter { request in
                if batch.count < 12, request.type == first.type, request.language == first.language {
                    batch.append(request); return false
                }
                return true
            }
            batchCount += 1; schedule()
            let numeric = batch.filter { ($0.numericID ?? 0) > 0 }
            #if DEBUG && os(iOS)
            let batchStarted = ProcessInfo.processInfo.systemUptime
            #endif
            let ready = numeric.isEmpty ? [] : (try? await AppleViewModels.shared.nativeFeatures()
                .cachedPresentations(mediaIds: numeric.map(\.id), type: first.type, language: first.language)) ?? []
            #if DEBUG && os(iOS)
            ApplePosterLatencyReview.preparation("batch", started: batchStarted, ids: numeric.map(\.id), previews: ready.filter { $0.posterPreviewBase64 != nil }.count)
            #endif
            let byID = Dictionary(ready.compactMap { item -> (Int, MediaItem)? in
                guard let id = item.tmdbId?.intValue ?? Int(item.id) else { return nil }
                return (id, item)
            }, uniquingKeysWith: { a, _ in a })
            // A genuinely uncached title must not hold up the cached titles in
            // this batch or the next batch. Its normal lookup remains coalesced.
            for request in batch {
                if let id = request.numericID, let item = byID[id] {
                    request.continuation.resume(returning: item)
                } else {
                    Task {
                        let item = try? await AppleViewModels.shared.nativeFeatures()
                            .localizedMedia(mediaId: request.id, type: request.type, language: request.language)
                        request.continuation.resume(returning: item)
                    }
                }
            }
            batchCount -= 1; schedule()
        }
    }
    static func value(_ key: String) -> MediaItem? {
        guard let entry = values[key], entry.expires > Date() else { return nil }
        return entry.item
    }
    static func load(id: String, type: String, language: String) async -> MediaItem? {
        let key = AppleMediaLocalization.key(id, type, language)
        if let item = value(key) {
            await preparePreviews(item)
            if item.presentationPending { refreshPartial(id:id,type:type,language:language) }
            return item
        }
        if let priming = cachePriming[key] {
            await priming.task.value
            if let item = value(key) { await preparePreviews(item); return item }
        }
        if let task = pending[key] { return await task.value }
        let task = Task { () -> MediaItem? in
            let result = await withCheckedContinuation { continuation in
                queued.append(Request(id: id, type: type, language: language, continuation: continuation))
                schedule()
            }
            if let result {
                await preparePreviews(result)
                if let preview = result.posterPreviewBase64, let url = result.posterUrl.flatMap(URL.init(string:)) {
                    #if DEBUG && os(iOS)
                    let previewStarted=ProcessInfo.processInfo.systemUptime
                    #endif
                    await AppleArtworkCache.shared.preparePreview(preview, for: url)
                    #if DEBUG && os(iOS)
                    ApplePosterLatencyReview.preparation("decode", started: previewStarted, ids: [id], previews: AppleArtworkCache.memory.image(for:url,maxPixelSize:128) == nil ? 0 : 1)
                    #endif
                }
                store(result,key:key)
                if result.presentationPending { refreshPartial(id:id,type:type,language:language) }
            }
            pending[key] = nil
            return result
        }
        pending[key] = task
        return await task.value
    }
}

@MainActor private final class ApplePreparationDeadline {
    private var continuation: CheckedContinuation<Void, Never>?
    init(_ continuation: CheckedContinuation<Void, Never>) { self.continuation = continuation }
    func finish() { let current=continuation; continuation=nil; current?.resume() }
}

/// Prepare the exact URLs used by cards, including legacy rows without artwork.
@MainActor enum ApplePosterPreparation {
    /// Decode available first-screen previews before publishing new catalogue
    /// cards. This endpoint reads shared cached data only, with a 500ms budget;
    /// misses remain available to the ordinary independent card loader.
    static func prepareCached(_ items: [MediaItem], language: String, deadlineMilliseconds: Int = 500) async {
        var seen = Set<String>()
        let selected = items.filter { seen.insert("\($0.type.name):\($0.id)").inserted }.prefix(24)
        let work = Task { @MainActor in await withTaskGroup(of: Void.self) { group in
            for type in ["movie", "tv"] {
                let ids = selected.filter { ($0.type == .series ? "tv" : "movie") == type }.compactMap { item in
                    item.tmdbId.map { String($0.int32Value) } ?? Int(item.id).map(String.init)
                }
                group.addTask { @MainActor in
                    await ApplePreparedPresentation.prime(ids: ids, type: type, language: language)
                }
            }
        } }
        // The UI can publish after 500 ms while the coalesced lookup continues.
        // A response arriving at 600 ms must still repair the displayed cards.
        await withCheckedContinuation { continuation in
            let deadline=ApplePreparationDeadline(continuation)
            Task { @MainActor in await work.value; deadline.finish() }
            Task { @MainActor in try? await Task.sleep(for:.milliseconds(deadlineMilliseconds)); deadline.finish() }
        }
    }
    static func prepare(_ items: [MediaItem], language: String, landscape: Bool = false) async {
        // Start supplied artwork immediately while preferred language data resolves.
        await AppleArtworkCache.shared.enqueue(items.compactMap { item in
            (landscape ? item.backdropUrl ?? item.posterUrl : item.posterUrl).flatMap(URL.init(string:)).map {
                AppleArtworkRequest(url: $0, maxPixelSize: landscape ? 1600 : AppleArtworkRequest.posterPixels)
            }
        })
        // User extensions already supplied these URLs. Rating enrichment has its
        // own bounded visible-card lane; artwork lookahead must not fetch full metadata.
        if ExtensionRuntimePolicy.shared.userMetadataOnly { return }
        await withTaskGroup(of: Void.self) { group in
            var index = 0
            func addNext() {
                guard !Task.isCancelled, index < items.count else { return }
                let item = items[index]; index += 1
                group.addTask { @MainActor in
                    let id = item.tmdbId.map { String($0.int32Value) } ?? item.id
                    let type = item.type == .series ? "tv" : "movie"
                    let presentation = await ApplePreparedPresentation.load(id: id, type: type, language: language)
                    guard !Task.isCancelled else { return }
                    let value = landscape ? presentation?.backdropUrl ?? presentation?.posterUrl : presentation?.posterUrl
                    if let url = value.flatMap(URL.init(string:)) {
                        await AppleArtworkCache.shared.enqueue([AppleArtworkRequest(url: url, maxPixelSize: landscape ? 1600 : AppleArtworkRequest.posterPixels)])
                    }
                }
            }
            for _ in 0..<12 { addNext() }
            while await group.next() != nil { addNext() }
        }
    }
}

/// Each visible card owns its render state; the shared repository coalesces public
/// lookups across cards, heroes, imported watchlists and history, per language.
@MainActor final class AppleMediaLocalization: ObservableObject {
    static let changed = Notification.Name("TorveLocalizedPresentationChanged")
    @Published private var item: MediaItem?
    @Published private var loadedKey: String?
    @Published private(set) var revision = 0
    private var requestedKey: String?
    private var observer: NSObjectProtocol?
    init() {
        observer = NotificationCenter.default.addObserver(forName: Self.changed, object: nil, queue: .main) { [weak self] note in
            guard let key = note.object as? String, let value = note.userInfo?["item"] as? MediaItem else { return }
            MainActor.assumeIsolated {
                guard let self, self.requestedKey == key || self.loadedKey == key else { return }
                self.item = value; self.loadedKey = key; self.revision += 1
            }
        }
    }
    deinit { if let observer { NotificationCenter.default.removeObserver(observer) } }

    /// A full detail can fill previously missing artwork. Refresh the same
    /// explicit-language projection and notify retained Home/Search cards.
    static func refreshCached(id: String, type: String, language: String) async {
        let key = key(id,type,language)
        if let task = ApplePreparedPresentation.repairTasks[key] { await task.value; return }
        let task = Task { @MainActor in
            let rows = (try? await AppleViewModels.shared.nativeFeatures().cachedPresentations(mediaIds:[id],type:type,language:language)) ?? []
            for item in rows { await ApplePreparedPresentation.retain(item,type:type,language:language) }
            ApplePreparedPresentation.repairTasks[key] = nil
        }
        ApplePreparedPresentation.repairTasks[key] = task
        await task.value
    }

    /// A selected page gets a foreground lane and replaces stale local fallbacks.
    /// Coalesce the hero, synopsis and navigation consumers without queueing
    /// behind the background repair of an entire Home page.
    static func refreshDetail(id: String, type: String, language: String) async {
        if ExtensionRuntimePolicy.shared.userMetadataOnly { return }
        let owner = AppleViewModels.shared.nativeFeatures().owner()
        let cacheKey = key(id,type,language), taskKey = owner + ":" + cacheKey
        if let task = ApplePreparedPresentation.detailTasks[taskKey] { await task.value; return }
        if (ApplePreparedPresentation.detailRefreshes[taskKey] ?? .distantPast).addingTimeInterval(30) > Date() { return }
        let task = Task { @MainActor in
            defer { ApplePreparedPresentation.detailTasks[taskKey] = nil }
            guard let item = try? await AppleViewModels.shared.nativeFeatures().selectedPresentation(mediaId:id,type:type,language:language),
                  owner == AppleViewModels.shared.nativeFeatures().owner() else { return }
            await ApplePreparedPresentation.retain(item,type:type,language:language)
            if !item.presentationPending { ApplePreparedPresentation.detailRefreshes[taskKey] = Date() }
            while ApplePreparedPresentation.detailRefreshes.count > 64,
                let oldest = ApplePreparedPresentation.detailRefreshes.min(by: { $0.value < $1.value })?.key {
                ApplePreparedPresentation.detailRefreshes[oldest] = nil
            }
        }
        ApplePreparedPresentation.detailTasks[taskKey] = task
        await task.value
    }
    #if DEBUG && os(iOS)
    static func checkRetainedRepair(id: String, type: String, language: String, partialRefresh: Bool = false) async throws -> Bool {
        let rows = try await AppleViewModels.shared.nativeFeatures().cachedPresentations(mediaIds:[id],type:type,language:language)
        guard let actual = rows.first, let expected = actual.posterUrl else { return false }
        var data = try JSONSerialization.jsonObject(with:Data(AppleCatalogueDetail.shared.encode(item:actual).utf8)) as! [String:Any]
        data.removeValue(forKey:"posterUrl"); data.removeValue(forKey:"posterPreviewBase64")
        data["presentationPending"] = false
        let stale = AppleCatalogueDetail.shared.decode(value:String(data:try JSONSerialization.data(withJSONObject:data),encoding:.utf8)!)
        await ApplePreparedPresentation.retain(stale,type:type,language:language)
        let home = AppleMediaLocalization(), search = AppleMediaLocalization()
        await home.load(id:id,type:type,language:language); await search.load(id:id,type:type,language:language)
        let wasMissing = home.value(id:id,type:type,language:language)?.posterUrl == nil && search.value(id:id,type:type,language:language)?.posterUrl == nil
        if partialRefresh {
            var repair = try JSONSerialization.jsonObject(with:Data(AppleCatalogueDetail.shared.encode(item:actual).utf8)) as! [String:Any]
            repair["presentationPending"] = true
            let provisional = AppleCatalogueDetail.shared.decode(value:String(data:try JSONSerialization.data(withJSONObject:repair),encoding:.utf8)!)
            await ApplePreparedPresentation.retain(provisional,type:type,language:language)
        } else { await refreshCached(id:id,type:type,language:language) }
        for _ in 0..<20 { if home.revision > 0 && search.revision > 0 { break }; await Task.yield() }
        let repaired = wasMissing && home.revision > 0 && search.revision > 0 &&
            home.value(id:id,type:type,language:language)?.posterUrl == expected && search.value(id:id,type:type,language:language)?.posterUrl == expected
        let result:[String:Any] = ["id":id,"language":language,"partialRefresh":partialRefresh,"twoRetainedModelsInitiallyMissing":wasMissing,"bothNotifiedAndRepaired":repaired,"poster":expected]
        try JSONSerialization.data(withJSONObject:result).write(to:FileManager.default.urls(for:.documentDirectory,in:.userDomainMask)[0].appendingPathComponent("retained-card-repair.json"),options:.atomic)
        return repaired
    }
    #endif

    static func cachedPresentation(id: String, type: String, language: String) -> MediaItem? {
        ApplePreparedPresentation.value(key(id, type, language))
    }

    static func presentation(id: String, type: String, language: String) async -> MediaItem? {
        await ApplePreparedPresentation.load(id: id, type: type, language: language)
    }

    static func key(_ id: String?, _ type: String, _ language: String) -> String {
        let selected = !ExtensionRuntimePolicy.shared.optionalMetadataExtensions || ApplePreferencesStore.shared.state.tmdbEnrichmentEnabled
        let raw = id?.hasPrefix("tmdb:") == true ? String(id!.dropFirst(5)) : id ?? ""
        let identity = Int(raw).flatMap { $0 > 0 ? String($0) : nil } ?? id ?? ""
        return "\(type):\(identity):\(language):\(selected)"
    }

    func value(id: String?, type: String, language: String) -> MediaItem? {
        guard !ExtensionRuntimePolicy.shared.optionalMetadataExtensions || ApplePreferencesStore.shared.state.tmdbEnrichmentEnabled else { return nil }
        let key = Self.key(id, type, language)
        return ApplePreparedPresentation.value(key) ?? (loadedKey == key ? item : nil)
    }

    func load(id: String?, type: String, language: String) async {
        if ExtensionRuntimePolicy.shared.userMetadataOnly { return }
        let key = Self.key(id, type, language)
        guard loadedKey != key || item?.presentationPending == true else { return }
        requestedKey = key
        item = nil
        loadedKey = nil
        // A saved backend URL does not identify its language. Resolve through
        // the shared per-title/language cache even when that URL still works.
        guard let id, !id.isEmpty else { loadedKey = key; return }
        let result = await ApplePreparedPresentation.load(id: id, type: type, language: language)
        guard !Task.isCancelled, requestedKey == key else { return }
        item = result
        if result != nil { loadedKey = key }
    }
}

func appleLocalizedString(_ key: String, language: String) -> String {
    let bundle = Bundle.main.path(forResource: language, ofType: "lproj")
        .flatMap(Bundle.init(path:)) ?? Bundle.main
    let localized = bundle.localizedString(forKey: key, value: key, table: nil)
    if localized != key { return localized }
    // Shared view models expose some status messages as complete English sentences.
    // Match only known UI sentences and preserve every inserted name/address verbatim.
    for pattern in appleUiSentencePatterns {
        if let arguments = pattern.arguments(key) {
            let format = bundle.localizedString(forKey: pattern.key, value: pattern.english, table: nil)
            return String(format: format, locale: Locale(identifier: language), arguments: arguments)
        }
    }
    return localized
}

/// App-owned UI text carried in String properties. Media and user-entered text uses Text directly.
struct AppleUIText: View {
    @Environment(\.locale) private var locale
    let key: String
    init(_ key: String) { self.key = key }
    var body: some View {
        Text(verbatim: appleLocalizedString(key, language: locale.language.languageCode?.identifier ?? "en"))
    }
}

struct AppleUILabel: View {
    let key: String
    let systemImage: String
    init(_ key: String, systemImage: String) { self.key = key; self.systemImage = systemImage }
    var body: some View {
        Label { AppleUIText(key) } icon: { Image(systemName: systemImage) }
    }
}

/// A complete UI sentence with verbatim provider/user values as typed arguments.
struct AppleUIFormatText: View {
    @Environment(\.locale) private var locale
    private let key: String
    private let arguments: [CVarArg]
    init(_ key: String, _ arguments: CVarArg...) {
        self.key = key
        self.arguments = arguments
    }
    var body: some View {
        let language = locale.language.languageCode?.identifier ?? "en"
        Text(verbatim: String(format: appleLocalizedString(key, language: language),
                              locale: locale, arguments: arguments))
    }
}

struct AppleAudioLanguageText: View {
    @Environment(\.locale) private var locale
    let value: String
    init(_ value: String) { self.value = value }
    var body: some View {
        let language = locale.language.languageCode?.identifier ?? "en"
        Text(verbatim: value.components(separatedBy: " · ").map { appleLocalizedString($0, language: language) }.joined(separator: " · "))
    }
}

private struct AppleUISentencePattern {
    let key: String
    let english: String
    let anchor: String
    let regex: NSRegularExpression
    let positions: [Int]
    init(_ key: String, _ english: String, _ anchor: String, _ regex: String, _ positions: [Int]) {
        self.key = key; self.english = english; self.anchor = anchor; self.positions = positions
        self.regex = try! NSRegularExpression(pattern: regex, options: [.dotMatchesLineSeparators])
    }
    func arguments(_ value: String) -> [CVarArg]? {
        guard value.contains(anchor),
              let match = regex.firstMatch(in: value, range: NSRange(value.startIndex..., in: value)) else { return nil }
        var values = Array<String?>(repeating: nil, count: (positions.max() ?? -1) + 1)
        for (index, position) in positions.enumerated() {
            guard let range = Range(match.range(at: index + 1), in: value) else { return nil }
            let captured = String(value[range])
            if let previous = values[position], previous != captured { return nil }
            values[position] = captured
        }
        guard values.allSatisfy({ $0 != nil }) else { return nil }
        return values.map { $0! as CVarArg }
    }
}

extension String {
    var nonEmpty: String? { isEmpty ? nil : self }
}

// BEGIN GENERATED UI SENTENCE PATTERNS
// Full app-owned sentences only; inserted names and addresses remain untouched.
private let appleUiSentencePatterns: [AppleUISentencePattern] = [
    AppleUISentencePattern("Torve.UI.Sentence.1d5f2e1f5b5a", "%1$@\nA recovery backup is saved first. Library data for the backed-up profiles is replaced. Connections, extensions, PINs and other profiles stay unchanged.", "\nA recovery backup is saved first. Library data for the backed-up profiles is replaced. Connections, extensions, PINs and other profiles stay unchanged.", "^(.*?)\\\nA\\ recovery\\ backup\\ is\\ saved\\ first\\.\\ Library\\ data\\ for\\ the\\ backed\\-up\\ profiles\\ is\\ replaced\\.\\ Connections,\\ extensions,\\ PINs\\ and\\ other\\ profiles\\ stay\\ unchanged\\.$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.5d07833d60a2", "Reads status only from %1$@. Credentials stay in this device’s Keychain and are excluded from cloud backups and sync. Playback remains with your extension.", ". Credentials stay in this device’s Keychain and are excluded from cloud backups and sync. Playback remains with your extension.", "^Reads\\ status\\ only\\ from\\ (.*?)\\.\\ Credentials\\ stay\\ in\\ this\\ device’s\\ Keychain\\ and\\ are\\ excluded\\ from\\ cloud\\ backups\\ and\\ sync\\.\\ Playback\\ remains\\ with\\ your\\ extension\\.$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.03f17aa64378", "%1$@ sources were found but are hidden by these filters. Try All sources or All languages, another quality, or turn off cached-only filtering.", " sources were found but are hidden by these filters. Try All sources or All languages, another quality, or turn off cached-only filtering.", "^(.*?)\\ sources\\ were\\ found\\ but\\ are\\ hidden\\ by\\ these\\ filters\\.\\ Try\\ All\\ sources\\ or\\ All\\ languages,\\ another\\ quality,\\ or\\ turn\\ off\\ cached\\-only\\ filtering\\.$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.2bfdd496abc1", "Tokens for %1$@ are included, but their server URL is not set on this device. The receiver will need to fill it in manually.", " are included, but their server URL is not set on this device. The receiver will need to fill it in manually.", "^Tokens\\ for\\ (.*?)\\ are\\ included,\\ but\\ their\\ server\\ URL\\ is\\ not\\ set\\ on\\ this\\ device\\.\\ The\\ receiver\\ will\\ need\\ to\\ fill\\ it\\ in\\ manually\\.$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.09132a4dd487", "Imported credentials but missing companion config for: %1$@. Fill in the matching server URL in Settings to finish setup.", ". Fill in the matching server URL in Settings to finish setup.", "^Imported\\ credentials\\ but\\ missing\\ companion\\ config\\ for:\\ (.*?)\\.\\ Fill\\ in\\ the\\ matching\\ server\\ URL\\ in\\ Settings\\ to\\ finish\\ setup\\.$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.48639eafaa41", "No titles are available from these services in %1$@. Try another service or change your region using the cog.", ". Try another service or change your region using the cog.", "^No\\ titles\\ are\\ available\\ from\\ these\\ services\\ in\\ (.*?)\\.\\ Try\\ another\\ service\\ or\\ change\\ your\\ region\\ using\\ the\\ cog\\.$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.e80755ef565f", "\"Settings payload: %1$@ addons, %2$@ prefs, %3$@ playlists, %4$@ favorites, %5$@ progress, %6$@ integration rows\"", "\"Settings payload: ", "^\"Settings\\ payload:\\ (.*?)\\ addons,\\ (.*?)\\ prefs,\\ (.*?)\\ playlists,\\ (.*?)\\ favorites,\\ (.*?)\\ progress,\\ (.*?)\\ integration\\ rows\"$", [0, 1, 2, 3, 4, 5]),
    AppleUISentencePattern("Torve.UI.Sentence.8d0bb1d56a47", "More than one %1$@ account was found. Connect the account used for playback with its API key.", " account was found. Connect the account used for playback with its API key.", "^More\\ than\\ one\\ (.*?)\\ account\\ was\\ found\\.\\ Connect\\ the\\ account\\ used\\ for\\ playback\\ with\\ its\\ API\\ key\\.$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.565c0542365c", "Settings payload: %1$@ addons, %2$@ prefs, %3$@ playlists, %4$@ favorites, %5$@ progress, %6$@ integration rows", "Settings payload: ", "^Settings\\ payload:\\ (.*?)\\ addons,\\ (.*?)\\ prefs,\\ (.*?)\\ playlists,\\ (.*?)\\ favorites,\\ (.*?)\\ progress,\\ (.*?)\\ integration\\ rows$", [0, 1, 2, 3, 4, 5]),
    AppleUISentencePattern("Torve.UI.Sentence.b3795f1f09a9", "Your account can be active on up to %1$@ devices at a time for security and sync integrity.", " devices at a time for security and sync integrity.", "^Your\\ account\\ can\\ be\\ active\\ on\\ up\\ to\\ (.*?)\\ devices\\ at\\ a\\ time\\ for\\ security\\ and\\ sync\\ integrity\\.$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.2b26312fa999", "Your account is already active on %1$@ devices. Remove one device to register this device.", " devices. Remove one device to register this device.", "^Your\\ account\\ is\\ already\\ active\\ on\\ (.*?)\\ devices\\.\\ Remove\\ one\\ device\\ to\\ register\\ this\\ device\\.$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.5dd53f031d69", "Some indexers could not finish loading. Results from available indexers are shown.\n%1$@", "Some indexers could not finish loading. Results from available indexers are shown.\n", "^Some\\ indexers\\ could\\ not\\ finish\\ loading\\.\\ Results\\ from\\ available\\ indexers\\ are\\ shown\\.\\\n(.*?)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.ae7a064120b9", "No purchase record was found for this Torve account on %1$@. Access is not affected.", "No purchase record was found for this Torve account on ", "^No\\ purchase\\ record\\ was\\ found\\ for\\ this\\ Torve\\ account\\ on\\ (.*?)\\.\\ Access\\ is\\ not\\ affected\\.$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.b134bf1e1b73", "%1$@ could not be verified. Open Panda setup to check or reconnect this provider.", " could not be verified. Open Panda setup to check or reconnect this provider.", "^(.*?)\\ could\\ not\\ be\\ verified\\.\\ Open\\ Panda\\ setup\\ to\\ check\\ or\\ reconnect\\ this\\ provider\\.$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.60a08ec66d02", "Imported %1$@ regex pattern(s). %2$@ disabled because the regex was blank or invalid.", " disabled because the regex was blank or invalid.", "^Imported\\ (.*?)\\ regex\\ pattern\\(s\\)\\.\\ (.*?)\\ disabled\\ because\\ the\\ regex\\ was\\ blank\\ or\\ invalid\\.$", [0, 1]),
    AppleUISentencePattern("Torve.UI.Sentence.4adbd3e4a1b4", "Uses only your enabled %1$@ connection. Your configuration password is not saved.", " connection. Your configuration password is not saved.", "^Uses\\ only\\ your\\ enabled\\ (.*?)\\ connection\\.\\ Your\\ configuration\\ password\\ is\\ not\\ saved\\.$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.b5037b900e57", "Imported %1$@ stream group(s). %2$@ disabled because the regex was blank or invalid.", " disabled because the regex was blank or invalid.", "^Imported\\ (.*?)\\ stream\\ group\\(s\\)\\.\\ (.*?)\\ disabled\\ because\\ the\\ regex\\ was\\ blank\\ or\\ invalid\\.$", [0, 1]),
    AppleUISentencePattern("Torve.UI.Sentence.0fd0f6e05534", "\"%1$@: %2$@. Left or right changes 50 milliseconds. OK saves. Down opens actions.\"", ". Left or right changes 50 milliseconds. OK saves. Down opens actions.\"", "^\"(.*?):\\ (.*?)\\.\\ Left\\ or\\ right\\ changes\\ 50\\ milliseconds\\.\\ OK\\ saves\\.\\ Down\\ opens\\ actions\\.\"$", [0, 1]),
    AppleUISentencePattern("Torve.UI.Sentence.22d1d154d13d", "%1$@ is fetching this release from Usenet. This usually takes a minute or two.", " is fetching this release from Usenet. This usually takes a minute or two.", "^(.*?)\\ is\\ fetching\\ this\\ release\\ from\\ Usenet\\.\\ This\\ usually\\ takes\\ a\\ minute\\ or\\ two\\.$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.949aaa6d302b", "%1$@ is temporarily unavailable. Check your network or server, then try again.", " is temporarily unavailable. Check your network or server, then try again.", "^(.*?)\\ is\\ temporarily\\ unavailable\\.\\ Check\\ your\\ network\\ or\\ server,\\ then\\ try\\ again\\.$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.02aff5844d41", "%1$@: %2$@. Left or right changes 50 milliseconds. OK saves. Down opens actions.", ". Left or right changes 50 milliseconds. OK saves. Down opens actions.", "^(.*?):\\ (.*?)\\.\\ Left\\ or\\ right\\ changes\\ 50\\ milliseconds\\.\\ OK\\ saves\\.\\ Down\\ opens\\ actions\\.$", [0, 1]),
    AppleUISentencePattern("Torve.UI.Sentence.89a8b9a5acec", "EPG works for %1$@ of %2$@ channels (%3$@%%). Optional mapping can improve coverage.", "%). Optional mapping can improve coverage.", "^EPG\\ works\\ for\\ (.*?)\\ of\\ (.*?)\\ channels\\ \\((.*?)%\\)\\.\\ Optional\\ mapping\\ can\\ improve\\ coverage\\.$", [0, 1, 2]),
    AppleUISentencePattern("Torve.UI.Sentence.44603554c2cb", "\"Starting pending MPV playback after surface attach token=%1$@ channel=%2$@\"", "\"Starting pending MPV playback after surface attach token=", "^\"Starting\\ pending\\ MPV\\ playback\\ after\\ surface\\ attach\\ token=(.*?)\\ channel=(.*?)\"$", [0, 1]),
    AppleUISentencePattern("Torve.UI.Sentence.27c316205c12", "Remove \"%1$@\"? This frees a device registration for your current device.", "\"? This frees a device registration for your current device.", "^Remove\\ \"(.*?)\"\\?\\ This\\ frees\\ a\\ device\\ registration\\ for\\ your\\ current\\ device\\.$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.35a4ba1a69d4", "We sent a confirmation link to %1$@. Confirm it, then continue to setup.", ". Confirm it, then continue to setup.", "^We\\ sent\\ a\\ confirmation\\ link\\ to\\ (.*?)\\.\\ Confirm\\ it,\\ then\\ continue\\ to\\ setup\\.$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.45018d5c3c31", "%1$@ access refresh could not be completed. Try again after signing in.", " access refresh could not be completed. Try again after signing in.", "^(.*?)\\ access\\ refresh\\ could\\ not\\ be\\ completed\\.\\ Try\\ again\\ after\\ signing\\ in\\.$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.8f0f2e382611", "%1$@ rejected the credentials. Update them in its connection settings.", " rejected the credentials. Update them in its connection settings.", "^(.*?)\\ rejected\\ the\\ credentials\\.\\ Update\\ them\\ in\\ its\\ connection\\ settings\\.$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.5daa371b7df0", "Remove \"%1$@\" from your account? Other Apple devices remain available.", "\" from your account? Other Apple devices remain available.", "^Remove\\ \"(.*?)\"\\ from\\ your\\ account\\?\\ Other\\ Apple\\ devices\\ remain\\ available\\.$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.8f659c5340c7", "Remove \"%1$@\" from your account? This will free a device registration.", "\" from your account? This will free a device registration.", "^Remove\\ \"(.*?)\"\\ from\\ your\\ account\\?\\ This\\ will\\ free\\ a\\ device\\ registration\\.$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.04e3da8e054a", "Starting pending MPV playback after surface attach token=%1$@ channel=%2$@", "Starting pending MPV playback after surface attach token=", "^Starting\\ pending\\ MPV\\ playback\\ after\\ surface\\ attach\\ token=(.*?)\\ channel=(.*?)$", [0, 1]),
    AppleUISentencePattern("Torve.UI.Sentence.640aeabaf1b8", "This will remove \"%1$@\". Sections using it will fall back to Default.", "\". Sections using it will fall back to Default.", "^This\\ will\\ remove\\ \"(.*?)\"\\.\\ Sections\\ using\\ it\\ will\\ fall\\ back\\ to\\ Default\\.$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.2c755e4a1dae", "Configuration opens at %1$@. Provider credentials are entered there.", ". Provider credentials are entered there.", "^Configuration\\ opens\\ at\\ (.*?)\\.\\ Provider\\ credentials\\ are\\ entered\\ there\\.$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.d95aaad934e6", "Sign in to Torve before refreshing access from %1$@ on this device.", "Sign in to Torve before refreshing access from ", "^Sign\\ in\\ to\\ Torve\\ before\\ refreshing\\ access\\ from\\ (.*?)\\ on\\ this\\ device\\.$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.da1707c2cd0a", "\"Restored persisted TV channel selection channel=%1$@ group=%2$@ row=%3$@\"", "\"Restored persisted TV channel selection channel=", "^\"Restored\\ persisted\\ TV\\ channel\\ selection\\ channel=(.*?)\\ group=(.*?)\\ row=(.*?)\"$", [0, 1, 2]),
    AppleUISentencePattern("Torve.UI.Sentence.8da983f581fd", "%1$@ does not support browser sign-in. Enter your API key instead.", " does not support browser sign-in. Enter your API key instead.", "^(.*?)\\ does\\ not\\ support\\ browser\\ sign\\-in\\.\\ Enter\\ your\\ API\\ key\\ instead\\.$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.e8b909f99f1d", "Remove \"%1$@\" from your account? This frees a device registration.", "\" from your account? This frees a device registration.", "^Remove\\ \"(.*?)\"\\ from\\ your\\ account\\?\\ This\\ frees\\ a\\ device\\ registration\\.$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.76072eea7880", "\"Keeping TV live playback on mobile-reference MPV path for %1$@ \"", "\"Keeping TV live playback on mobile-reference MPV path for ", "^\"Keeping\\ TV\\ live\\ playback\\ on\\ mobile\\-reference\\ MPV\\ path\\ for\\ (.*?)\\ \"$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.901202d76937", "%1$@ sources could not be checked. Use All languages to see them.", " sources could not be checked. Use All languages to see them.", "^(.*?)\\ sources\\ could\\ not\\ be\\ checked\\.\\ Use\\ All\\ languages\\ to\\ see\\ them\\.$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.dce0e3f113cb", "Imported %1$@ credential record(s) + %2$@ companion config record(s).", " companion config record(s).", "^Imported\\ (.*?)\\ credential\\ record\\(s\\)\\ \\+\\ (.*?)\\ companion\\ config\\ record\\(s\\)\\.$", [0, 1]),
    AppleUISentencePattern("Torve.UI.Sentence.1acaf8c176e3", "\"No matches for %1$@%2$@. Try a wider date range or another search.\"", ". Try a wider date range or another search.\"", "^\"No\\ matches\\ for\\ (.*?)(.*?)\\.\\ Try\\ a\\ wider\\ date\\ range\\ or\\ another\\ search\\.\"$", [0, 1]),
    AppleUISentencePattern("Torve.UI.Sentence.d20c9ed439e0", "%1$@ sources could not be checked. All languages will show them.", " sources could not be checked. All languages will show them.", "^(.*?)\\ sources\\ could\\ not\\ be\\ checked\\.\\ All\\ languages\\ will\\ show\\ them\\.$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.2fe0c23b5087", "Restored persisted TV channel selection channel=%1$@ group=%2$@ row=%3$@", "Restored persisted TV channel selection channel=", "^Restored\\ persisted\\ TV\\ channel\\ selection\\ channel=(.*?)\\ group=(.*?)\\ row=(.*?)$", [0, 1, 2]),
    AppleUISentencePattern("Torve.UI.Sentence.3ff3c6e86e0d", "\"Couldn’t install: %1$@. Check the configured links and retry.\"", ". Check the configured links and retry.\"", "^\"Couldn’t\\ install:\\ (.*?)\\.\\ Check\\ the\\ configured\\ links\\ and\\ retry\\.\"$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.cd137728750a", "%1$@ fast-start options ready. Checking more in the background.", " fast-start options ready. Checking more in the background.", "^(.*?)\\ fast\\-start\\ options\\ ready\\.\\ Checking\\ more\\ in\\ the\\ background\\.$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.ffbc6ca48d4b", "Keeping TV live playback on mobile-reference MPV path for %1$@ ", "Keeping TV live playback on mobile-reference MPV path for ", "^Keeping\\ TV\\ live\\ playback\\ on\\ mobile\\-reference\\ MPV\\ path\\ for\\ (.*?)\\ $", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.75db0257e936", "\"Ignoring non-fatal playback recovery notice for URL: %1$@ - %2$@\"", "\"Ignoring non-fatal playback recovery notice for URL: ", "^\"Ignoring\\ non\\-fatal\\ playback\\ recovery\\ notice\\ for\\ URL:\\ (.*?)\\ \\-\\ (.*?)\"$", [0, 1]),
    AppleUISentencePattern("Torve.UI.Sentence.9ed6411c3c40", "\"pendingEpisodeDownload resolved: hasItem=%1$@ urlConfigured=%2$@\"", "\"pendingEpisodeDownload resolved: hasItem=", "^\"pendingEpisodeDownload\\ resolved:\\ hasItem=(.*?)\\ urlConfigured=(.*?)\"$", [0, 1]),
    AppleUISentencePattern("Torve.UI.Sentence.e3927a5fe232", "Encrypted %1$@ credential record(s) + %2$@ config record(s) for: %3$@.", " credential record(s) + ", "^Encrypted\\ (.*?)\\ credential\\ record\\(s\\)\\ \\+\\ (.*?)\\ config\\ record\\(s\\)\\ for:\\ (.*?)\\.$", [0, 1, 2]),
    AppleUISentencePattern("Torve.UI.Sentence.62dba3b6f684", "No matches for %1$@%2$@. Try a wider date range or another search.", ". Try a wider date range or another search.", "^No\\ matches\\ for\\ (.*?)(.*?)\\.\\ Try\\ a\\ wider\\ date\\ range\\ or\\ another\\ search\\.$", [0, 1]),
    AppleUISentencePattern("Torve.UI.Sentence.57e20236261c", "Sign in once. Reuse the %1$@ connection already in AIOStreams.", " connection already in AIOStreams.", "^Sign\\ in\\ once\\.\\ Reuse\\ the\\ (.*?)\\ connection\\ already\\ in\\ AIOStreams\\.$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.73e183723671", "\"source scoped page failed rail=%1$@ mediaType=%2$@ page=%3$@ error=%4$@\"", "\"source scoped page failed rail=", "^\"source\\ scoped\\ page\\ failed\\ rail=(.*?)\\ mediaType=(.*?)\\ page=(.*?)\\ error=(.*?)\"$", [0, 1, 2, 3]),
    AppleUISentencePattern("Torve.UI.Sentence.c3f6eaa90c4c", "Changing the language to %1$@ will restart the app. Continue?", " will restart the app. Continue?", "^Changing\\ the\\ language\\ to\\ (.*?)\\ will\\ restart\\ the\\ app\\.\\ Continue\\?$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.beab206e0709", "Couldn’t install: %1$@. Check the configured links and retry.", ". Check the configured links and retry.", "^Couldn’t\\ install:\\ (.*?)\\.\\ Check\\ the\\ configured\\ links\\ and\\ retry\\.$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.13576e15dd92", "Ignoring non-fatal playback recovery notice for URL: %1$@ - %2$@", "Ignoring non-fatal playback recovery notice for URL: ", "^Ignoring\\ non\\-fatal\\ playback\\ recovery\\ notice\\ for\\ URL:\\ (.*?)\\ \\-\\ (.*?)$", [0, 1]),
    AppleUISentencePattern("Torve.UI.Sentence.7a0a2157aa9d", "pendingEpisodeDownload resolved: hasItem=%1$@ urlConfigured=%2$@", "pendingEpisodeDownload resolved: hasItem=", "^pendingEpisodeDownload\\ resolved:\\ hasItem=(.*?)\\ urlConfigured=(.*?)$", [0, 1]),
    AppleUISentencePattern("Torve.UI.Sentence.3b7e346d8a09", "\"exitPlayback: stopping engine before nav pop session=%1$@\"", "\"exitPlayback: stopping engine before nav pop session=", "^\"exitPlayback:\\ stopping\\ engine\\ before\\ nav\\ pop\\ session=(.*?)\"$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.021fea721a80", "\"top rated verification finished mediaType=%1$@ verified=%2$@ \"", "\"top rated verification finished mediaType=", "^\"top\\ rated\\ verification\\ finished\\ mediaType=(.*?)\\ verified=(.*?)\\ \"$", [0, 1]),
    AppleUISentencePattern("Torve.UI.Sentence.347961964e85", "No enabled %1$@ connection was found in this configuration.", " connection was found in this configuration.", "^No\\ enabled\\ (.*?)\\ connection\\ was\\ found\\ in\\ this\\ configuration\\.$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.39ae30186b88", "source scoped page failed rail=%1$@ mediaType=%2$@ page=%3$@ error=%4$@", "source scoped page failed rail=", "^source\\ scoped\\ page\\ failed\\ rail=(.*?)\\ mediaType=(.*?)\\ page=(.*?)\\ error=(.*?)$", [0, 1, 2, 3]),
    AppleUISentencePattern("Torve.UI.Sentence.cbe9e1c3041a", "\"Hard live recovery after audio sink errors channel=%1$@ \"", "\"Hard live recovery after audio sink errors channel=", "^\"Hard\\ live\\ recovery\\ after\\ audio\\ sink\\ errors\\ channel=(.*?)\\ \"$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.84a0e9423a0d", "Check the %1$@ server URL and finish its connection setup.", " server URL and finish its connection setup.", "^Check\\ the\\ (.*?)\\ server\\ URL\\ and\\ finish\\ its\\ connection\\ setup\\.$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.1173df97dfe7", "\"Restored persisted TV group selection group=%1$@ index=%2$@\"", "\"Restored persisted TV group selection group=", "^\"Restored\\ persisted\\ TV\\ group\\ selection\\ group=(.*?)\\ index=(.*?)\"$", [0, 1]),
    AppleUISentencePattern("Torve.UI.Sentence.a51cbc85132e", "\"instead of bouncing back to ExoPlayer. diagnostics=%1$@\"", "\"instead of bouncing back to ExoPlayer. diagnostics=", "^\"instead\\ of\\ bouncing\\ back\\ to\\ ExoPlayer\\.\\ diagnostics=(.*?)\"$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.918e5270faa6", "exitPlayback: stopping engine before nav pop session=%1$@", "exitPlayback: stopping engine before nav pop session=", "^exitPlayback:\\ stopping\\ engine\\ before\\ nav\\ pop\\ session=(.*?)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.4406cac524dd", "top rated verification finished mediaType=%1$@ verified=%2$@ ", "top rated verification finished mediaType=", "^top\\ rated\\ verification\\ finished\\ mediaType=(.*?)\\ verified=(.*?)\\ $", [0, 1]),
    AppleUISentencePattern("Torve.UI.Sentence.b03e095bb30d", "\"Playback session stopped: restoring focus to zone=%1$@\"", "\"Playback session stopped: restoring focus to zone=", "^\"Playback\\ session\\ stopped:\\ restoring\\ focus\\ to\\ zone=(.*?)\"$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.bd2e9ca492a7", "Hard live recovery after audio sink errors channel=%1$@ ", "Hard live recovery after audio sink errors channel=", "^Hard\\ live\\ recovery\\ after\\ audio\\ sink\\ errors\\ channel=(.*?)\\ $", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.c13649f8a0f1", "Skipped config keys not on the receiver allowlist: %1$@.", "Skipped config keys not on the receiver allowlist: ", "^Skipped\\ config\\ keys\\ not\\ on\\ the\\ receiver\\ allowlist:\\ (.*?)\\.$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.d0f2342ae8ba", "\"loadPage failed rail=%1$@ mediaType=%2$@ page=%3$@ replace=%4$@: %5$@\"", "\"loadPage failed rail=", "^\"loadPage\\ failed\\ rail=(.*?)\\ mediaType=(.*?)\\ page=(.*?)\\ replace=(.*?):\\ (.*?)\"$", [0, 1, 2, 3, 4]),
    AppleUISentencePattern("Torve.UI.Sentence.cc1b2bccdaba", "Restored persisted TV group selection group=%1$@ index=%2$@", "Restored persisted TV group selection group=", "^Restored\\ persisted\\ TV\\ group\\ selection\\ group=(.*?)\\ index=(.*?)$", [0, 1]),
    AppleUISentencePattern("Torve.UI.Sentence.ad48a89a4fab", "Show %1$@’s preparation status while your source opens.", "’s preparation status while your source opens.", "^Show\\ (.*?)’s\\ preparation\\ status\\ while\\ your\\ source\\ opens\\.$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.bd503a60039f", "instead of bouncing back to ExoPlayer. diagnostics=%1$@", "instead of bouncing back to ExoPlayer. diagnostics=", "^instead\\ of\\ bouncing\\ back\\ to\\ ExoPlayer\\.\\ diagnostics=(.*?)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.9cc4691d44e2", "\"Buffer set to %1$@ — applies on next tune or reload.\"", " — applies on next tune or reload.\"", "^\"Buffer\\ set\\ to\\ (.*?)\\ —\\ applies\\ on\\ next\\ tune\\ or\\ reload\\.\"$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.f54e4c022ed5", "\"Live audio silent-session probe triggered for %1$@: %2$@\"", "\"Live audio silent-session probe triggered for ", "^\"Live\\ audio\\ silent\\-session\\ probe\\ triggered\\ for\\ (.*?):\\ (.*?)\"$", [0, 1]),
    AppleUISentencePattern("Torve.UI.Sentence.563bed3cabd8", "Playback session stopped: restoring focus to zone=%1$@", "Playback session stopped: restoring focus to zone=", "^Playback\\ session\\ stopped:\\ restoring\\ focus\\ to\\ zone=(.*?)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.55423d580ed9", "\"Powered by %1$@ — each suggestion uses one API call\"", " — each suggestion uses one API call\"", "^\"Powered\\ by\\ (.*?)\\ —\\ each\\ suggestion\\ uses\\ one\\ API\\ call\"$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.46841d0f4492", "\"Skipping duplicate channel shell reload reason=%1$@\"", "\"Skipping duplicate channel shell reload reason=", "^\"Skipping\\ duplicate\\ channel\\ shell\\ reload\\ reason=(.*?)\"$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.32f33936459a", "loadPage failed rail=%1$@ mediaType=%2$@ page=%3$@ replace=%4$@: %5$@", "loadPage failed rail=", "^loadPage\\ failed\\ rail=(.*?)\\ mediaType=(.*?)\\ page=(.*?)\\ replace=(.*?):\\ (.*?)$", [0, 1, 2, 3, 4]),
    AppleUISentencePattern("Torve.UI.Sentence.04814cad7c9f", "\"Loaded player EPG programmes group=%1$@ channels=%2$@ \"", "\"Loaded player EPG programmes group=", "^\"Loaded\\ player\\ EPG\\ programmes\\ group=(.*?)\\ channels=(.*?)\\ \"$", [0, 1]),
    AppleUISentencePattern("Torve.UI.Sentence.3e3cfa5d8917", "\"onDownloadEnqueued callback fired, downloadId=%1$@\"", "\"onDownloadEnqueued callback fired, downloadId=", "^\"onDownloadEnqueued\\ callback\\ fired,\\ downloadId=(.*?)\"$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.6a8ab50f021a", "Buffer set to %1$@ — applies on next tune or reload.", " — applies on next tune or reload.", "^Buffer\\ set\\ to\\ (.*?)\\ —\\ applies\\ on\\ next\\ tune\\ or\\ reload\\.$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.7f1540a8e0fd", "Live audio silent-session probe triggered for %1$@: %2$@", "Live audio silent-session probe triggered for ", "^Live\\ audio\\ silent\\-session\\ probe\\ triggered\\ for\\ (.*?):\\ (.*?)$", [0, 1]),
    AppleUISentencePattern("Torve.UI.Sentence.231da95ae7af", "Torve Score blends %1$@ using your selected weights.", " using your selected weights.", "^Torve\\ Score\\ blends\\ (.*?)\\ using\\ your\\ selected\\ weights\\.$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.7c4c1f6a4718", "\"requestListFocus not accepted reason=%1$@ target=%2$@\"", "\"requestListFocus not accepted reason=", "^\"requestListFocus\\ not\\ accepted\\ reason=(.*?)\\ target=(.*?)\"$", [0, 1]),
    AppleUISentencePattern("Torve.UI.Sentence.ed26608c969c", "%1$@ provider categories missing local credentials.", " provider categories missing local credentials.", "^(.*?)\\ provider\\ categories\\ missing\\ local\\ credentials\\.$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.faeb39767d37", "%1$@ provider categories missing local credentials.", " provider categories missing local credentials.", "^(.*?)\\ provider\\ categories\\ missing\\ local\\ credentials\\.$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.312164f6db39", "Powered by %1$@ — each suggestion uses one API call", " — each suggestion uses one API call", "^Powered\\ by\\ (.*?)\\ —\\ each\\ suggestion\\ uses\\ one\\ API\\ call$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.d686bf408989", "Skipping duplicate channel shell reload reason=%1$@", "Skipping duplicate channel shell reload reason=", "^Skipping\\ duplicate\\ channel\\ shell\\ reload\\ reason=(.*?)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.482a49fe952d", "Torve %1$@ is available — select to open Downloader", " is available — select to open Downloader", "^Torve\\ (.*?)\\ is\\ available\\ —\\ select\\ to\\ open\\ Downloader$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.def0ade75e3b", "\"%1$@ profiles · %2$@ saved · %3$@ watched · %4$@ in progress\"", " in progress\"", "^\"(.*?)\\ profiles\\ ·\\ (.*?)\\ saved\\ ·\\ (.*?)\\ watched\\ ·\\ (.*?)\\ in\\ progress\"$", [0, 1, 2, 3]),
    AppleUISentencePattern("Torve.UI.Sentence.e47380d12638", "\"Rendered local-first IPTV catalog playlist=%1$@ \"", "\"Rendered local-first IPTV catalog playlist=", "^\"Rendered\\ local\\-first\\ IPTV\\ catalog\\ playlist=(.*?)\\ \"$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.fb1db5e778a8", "\"requestListFocus reason=%1$@ index=%2$@ success=true\"", "\"requestListFocus reason=", "^\"requestListFocus\\ reason=(.*?)\\ index=(.*?)\\ success=true\"$", [0, 1]),
    AppleUISentencePattern("Torve.UI.Sentence.9df5cfc57bbf", "Loaded player EPG programmes group=%1$@ channels=%2$@ ", "Loaded player EPG programmes group=", "^Loaded\\ player\\ EPG\\ programmes\\ group=(.*?)\\ channels=(.*?)\\ $", [0, 1]),
    AppleUISentencePattern("Torve.UI.Sentence.a3fb37edbc2d", "Not connected. Add your %1$@ server URL and token.", "Not connected. Add your ", "^Not\\ connected\\.\\ Add\\ your\\ (.*?)\\ server\\ URL\\ and\\ token\\.$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.c2fa8c070b0c", "onDownloadEnqueued callback fired, downloadId=%1$@", "onDownloadEnqueued callback fired, downloadId=", "^onDownloadEnqueued\\ callback\\ fired,\\ downloadId=(.*?)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.7d4ca964b526", "\"All counted activity currently comes from %1$@.\"", "\"All counted activity currently comes from ", "^\"All\\ counted\\ activity\\ currently\\ comes\\ from\\ (.*?)\\.\"$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.cf3abb3d2f18", "\"Mobile-reference first pass succeeded for %1$@ \"", "\"Mobile-reference first pass succeeded for ", "^\"Mobile\\-reference\\ first\\ pass\\ succeeded\\ for\\ (.*?)\\ \"$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.1f477b0952af", "requestListFocus not accepted reason=%1$@ target=%2$@", "requestListFocus not accepted reason=", "^requestListFocus\\ not\\ accepted\\ reason=(.*?)\\ target=(.*?)$", [0, 1]),
    AppleUISentencePattern("Torve.UI.Sentence.effc81364383", "\"All counted activity currently comes from %1$@\"", "\"All counted activity currently comes from ", "^\"All\\ counted\\ activity\\ currently\\ comes\\ from\\ (.*?)\"$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.a520872c2285", "%1$@ profiles · %2$@ saved · %3$@ watched · %4$@ in progress", " profiles · ", "^(.*?)\\ profiles\\ ·\\ (.*?)\\ saved\\ ·\\ (.*?)\\ watched\\ ·\\ (.*?)\\ in\\ progress$", [0, 1, 2, 3]),
    AppleUISentencePattern("Torve.UI.Sentence.aec95bf9e9c8", "Extension needs attention\n\n%1$@\n\nReview settings", "Extension needs attention\n\n", "^Extension\\ needs\\ attention\\\n\\\n(.*?)\\\n\\\nReview\\ settings$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.d10e17fb9f78", "Rendered local-first IPTV catalog playlist=%1$@ ", "Rendered local-first IPTV catalog playlist=", "^Rendered\\ local\\-first\\ IPTV\\ catalog\\ playlist=(.*?)\\ $", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.71c23096e139", "requestListFocus reason=%1$@ index=%2$@ success=true", "requestListFocus reason=", "^requestListFocus\\ reason=(.*?)\\ index=(.*?)\\ success=true$", [0, 1]),
    AppleUISentencePattern("Torve.UI.Sentence.6ad571f164c8", "\"Ready to watch — %1$@ ready, %2$@ need attention.\"", "\"Ready to watch — ", "^\"Ready\\ to\\ watch\\ —\\ (.*?)\\ ready,\\ (.*?)\\ need\\ attention\\.\"$", [0, 1]),
    AppleUISentencePattern("Torve.UI.Sentence.74593ff1dc41", "All counted activity currently comes from %1$@.", "All counted activity currently comes from ", "^All\\ counted\\ activity\\ currently\\ comes\\ from\\ (.*?)\\.$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.c1bc945265b2", "Mobile-reference first pass succeeded for %1$@ ", "Mobile-reference first pass succeeded for ", "^Mobile\\-reference\\ first\\ pass\\ succeeded\\ for\\ (.*?)\\ $", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.f75498fc7fe0", "\"Source-aware subtitle discovery failed: %1$@\"", "\"Source-aware subtitle discovery failed: ", "^\"Source\\-aware\\ subtitle\\ discovery\\ failed:\\ (.*?)\"$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.e6203d1d9eac", "\"Sub-route exit: restoring focus to zone=%1$@\"", "\"Sub-route exit: restoring focus to zone=", "^\"Sub\\-route\\ exit:\\ restoring\\ focus\\ to\\ zone=(.*?)\"$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.8629168763bf", "All counted activity currently comes from %1$@", "All counted activity currently comes from ", "^All\\ counted\\ activity\\ currently\\ comes\\ from\\ (.*?)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.bc8ca414decf", "Not required — %1$@ resolves NZBs server-side.", " resolves NZBs server-side.", "^Not\\ required\\ —\\ (.*?)\\ resolves\\ NZBs\\ server\\-side\\.$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.3e059e33bff8", "Torve %1$@ is available and ready to download.", " is available and ready to download.", "^Torve\\ (.*?)\\ is\\ available\\ and\\ ready\\ to\\ download\\.$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.b32affba18ed", "\"live rail failed mediaType=%1$@ key=%2$@ error=%3$@\"", "\"live rail failed mediaType=", "^\"live\\ rail\\ failed\\ mediaType=(.*?)\\ key=(.*?)\\ error=(.*?)\"$", [0, 1, 2]),
    AppleUISentencePattern("Torve.UI.Sentence.eb5fe98a8cb1", "Ready to watch — %1$@ ready, %2$@ need attention.", "Ready to watch — ", "^Ready\\ to\\ watch\\ —\\ (.*?)\\ ready,\\ (.*?)\\ need\\ attention\\.$", [0, 1]),
    AppleUISentencePattern("Torve.UI.Sentence.b9fb77b29f3e", "\"Focus target was not attached target=%1$@ \"", "\"Focus target was not attached target=", "^\"Focus\\ target\\ was\\ not\\ attached\\ target=(.*?)\\ \"$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.5afb6f9a981b", "\"Hard live recovery after EOS channel=%1$@ \"", "\"Hard live recovery after EOS channel=", "^\"Hard\\ live\\ recovery\\ after\\ EOS\\ channel=(.*?)\\ \"$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.7d18c02724c0", "\"Setup incomplete — %1$@ paths need fixing.\"", "\"Setup incomplete — ", "^\"Setup\\ incomplete\\ —\\ (.*?)\\ paths\\ need\\ fixing\\.\"$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.9e1a80634134", "%1$@ fast start • %2$@ ready now • %3$@ more options", " fast start • ", "^(.*?)\\ fast\\ start\\ •\\ (.*?)\\ ready\\ now\\ •\\ (.*?)\\ more\\ options$", [0, 1, 2]),
    AppleUISentencePattern("Torve.UI.Sentence.2b68a3e3bab8", "%1$@ active pairings linked to this account.", " active pairings linked to this account.", "^(.*?)\\ active\\ pairings\\ linked\\ to\\ this\\ account\\.$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.ce055e26cc25", "Full access is enabled on your account. %1$@", "Full access is enabled on your account. ", "^Full\\ access\\ is\\ enabled\\ on\\ your\\ account\\.\\ (.*?)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.651df6752440", "Source-aware subtitle discovery failed: %1$@", "Source-aware subtitle discovery failed: ", "^Source\\-aware\\ subtitle\\ discovery\\ failed:\\ (.*?)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.27b1d6c435af", "Sub-route exit: restoring focus to zone=%1$@", "Sub-route exit: restoring focus to zone=", "^Sub\\-route\\ exit:\\ restoring\\ focus\\ to\\ zone=(.*?)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.8005960de9a0", "\"Refusing blank live playback URL for %1$@\"", "\"Refusing blank live playback URL for ", "^\"Refusing\\ blank\\ live\\ playback\\ URL\\ for\\ (.*?)\"$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.0636f43c5c66", "\"Setup incomplete — %1$@ path need fixing.\"", "\"Setup incomplete — ", "^\"Setup\\ incomplete\\ —\\ (.*?)\\ path\\ need\\ fixing\\.\"$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.62c626df3a8c", "%1$@ of %2$@ indexers ready; some keys missing.", " indexers ready; some keys missing.", "^(.*?)\\ of\\ (.*?)\\ indexers\\ ready;\\ some\\ keys\\ missing\\.$", [0, 1]),
    AppleUISentencePattern("Torve.UI.Sentence.2b268d324e9e", "%1$@ active pairing linked to this account.", " active pairing linked to this account.", "^(.*?)\\ active\\ pairing\\ linked\\ to\\ this\\ account\\.$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.9c7d3b06eb3a", "Not connected. Connect %1$@ in Panda setup.", "Not connected. Connect ", "^Not\\ connected\\.\\ Connect\\ (.*?)\\ in\\ Panda\\ setup\\.$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.5cf276cc26f1", "Only %1$@ of %2$@ channels matched the EPG (%3$@%%).", " channels matched the EPG (", "^Only\\ (.*?)\\ of\\ (.*?)\\ channels\\ matched\\ the\\ EPG\\ \\((.*?)%\\)\\.$", [0, 1, 2]),
    AppleUISentencePattern("Torve.UI.Sentence.2889d51870c8", "This app cannot read transfer version %1$@.", "This app cannot read transfer version ", "^This\\ app\\ cannot\\ read\\ transfer\\ version\\ (.*?)\\.$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.414b7e358d0c", "live rail failed mediaType=%1$@ key=%2$@ error=%3$@", "live rail failed mediaType=", "^live\\ rail\\ failed\\ mediaType=(.*?)\\ key=(.*?)\\ error=(.*?)$", [0, 1, 2]),
    AppleUISentencePattern("Torve.UI.Sentence.bb900eb21832", "\"initial batch mediaType=%1$@ requested=%2$@ \"", "\"initial batch mediaType=", "^\"initial\\ batch\\ mediaType=(.*?)\\ requested=(.*?)\\ \"$", [0, 1]),
    AppleUISentencePattern("Torve.UI.Sentence.c77b46c73760", "\"minimizePlayback: retaining channel=%1$@\"", "\"minimizePlayback: retaining channel=", "^\"minimizePlayback:\\ retaining\\ channel=(.*?)\"$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.73995c5f44b2", "\"requestOptionsFocus reason=%1$@ success=%2$@\"", "\"requestOptionsFocus reason=", "^\"requestOptionsFocus\\ reason=(.*?)\\ success=(.*?)\"$", [0, 1]),
    AppleUISentencePattern("Torve.UI.Sentence.7ebeb91997b8", "Account refresh completed with %1$@ issues", "Account refresh completed with ", "^Account\\ refresh\\ completed\\ with\\ (.*?)\\ issues$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.e7e0006c2986", "Connected as %1$@ through streaming setup.", " through streaming setup.", "^Connected\\ as\\ (.*?)\\ through\\ streaming\\ setup\\.$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.166e6abc7fa8", "Encrypted %1$@ credential record(s) for: %2$@.", " credential record(s) for: ", "^Encrypted\\ (.*?)\\ credential\\ record\\(s\\)\\ for:\\ (.*?)\\.$", [0, 1]),
    AppleUISentencePattern("Torve.UI.Sentence.ec15efe89c23", "Focus target was not attached target=%1$@ ", "Focus target was not attached target=", "^Focus\\ target\\ was\\ not\\ attached\\ target=(.*?)\\ $", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.519dd6d94561", "Hard live recovery after EOS channel=%1$@ ", "Hard live recovery after EOS channel=", "^Hard\\ live\\ recovery\\ after\\ EOS\\ channel=(.*?)\\ $", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.8236770764ff", "Setup incomplete — %1$@ paths need fixing.", "Setup incomplete — ", "^Setup\\ incomplete\\ —\\ (.*?)\\ paths\\ need\\ fixing\\.$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.561bf7945ede", "\"%1$@ titles still need a catalog match.\"", " titles still need a catalog match.\"", "^\"(.*?)\\ titles\\ still\\ need\\ a\\ catalog\\ match\\.\"$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.db4107e332fd", "\"Auto stability fallback requested: %1$@\"", "\"Auto stability fallback requested: ", "^\"Auto\\ stability\\ fallback\\ requested:\\ (.*?)\"$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.034555447249", "\"Catalogue preview · %1$@ titles allowed\"", "\"Catalogue preview · ", "^\"Catalogue\\ preview\\ ·\\ (.*?)\\ titles\\ allowed\"$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.bdd60989f219", "\"Focus lost — re-arming destination=%1$@\"", "\"Focus lost — re-arming destination=", "^\"Focus\\ lost\\ —\\ re\\-arming\\ destination=(.*?)\"$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.316bee991a3d", "\"Multiview preview could not start: %1$@\"", "\"Multiview preview could not start: ", "^\"Multiview\\ preview\\ could\\ not\\ start:\\ (.*?)\"$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.72b445dc135d", "\"No %1$@ titles are available right now.\"", " titles are available right now.\"", "^\"No\\ (.*?)\\ titles\\ are\\ available\\ right\\ now\\.\"$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.de90f342d403", "\"No movies match these filters for %1$@.\"", "\"No movies match these filters for ", "^\"No\\ movies\\ match\\ these\\ filters\\ for\\ (.*?)\\.\"$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.c1704969e05a", "\"No series match these filters for %1$@.\"", "\"No series match these filters for ", "^\"No\\ series\\ match\\ these\\ filters\\ for\\ (.*?)\\.\"$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.4c481a0eaf26", "\"live rails loaded mediaType=%1$@ rails=%2$@\"", "\"live rails loaded mediaType=", "^\"live\\ rails\\ loaded\\ mediaType=(.*?)\\ rails=(.*?)\"$", [0, 1]),
    AppleUISentencePattern("Torve.UI.Sentence.eade17d89a82", "\"requestManageFocus failed reason=%1$@: %2$@\"", "\"requestManageFocus failed reason=", "^\"requestManageFocus\\ failed\\ reason=(.*?):\\ (.*?)\"$", [0, 1]),
    AppleUISentencePattern("Torve.UI.Sentence.4c70d3eb8a44", "\"requestSearchFocus failed reason=%1$@: %2$@\"", "\"requestSearchFocus failed reason=", "^\"requestSearchFocus\\ failed\\ reason=(.*?):\\ (.*?)\"$", [0, 1]),
    AppleUISentencePattern("Torve.UI.Sentence.618f5f91d255", "Account refresh completed with %1$@ issue", "Account refresh completed with ", "^Account\\ refresh\\ completed\\ with\\ (.*?)\\ issue$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.8f318d2776d0", "Downloading the signed Torve %1$@ update…", "Downloading the signed Torve ", "^Downloading\\ the\\ signed\\ Torve\\ (.*?)\\ update…$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.15a1361a1a95", "Refusing blank live playback URL for %1$@", "Refusing blank live playback URL for ", "^Refusing\\ blank\\ live\\ playback\\ URL\\ for\\ (.*?)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.6c92b0a6c060", "Reused search · Previous response %1$@ ms", "Reused search · Previous response ", "^Reused\\ search\\ ·\\ Previous\\ response\\ (.*?)\\ ms$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.dc0a54ee2815", "Setup incomplete — %1$@ path need fixing.", "Setup incomplete — ", "^Setup\\ incomplete\\ —\\ (.*?)\\ path\\ need\\ fixing\\.$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.fad5721d26f1", "%1$@ No purchase is required for access.", " No purchase is required for access.", "^(.*?)\\ No\\ purchase\\ is\\ required\\ for\\ access\\.$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.223ff8a0c7d3", "You have reached your %1$@-device limit.", "You have reached your ", "^You\\ have\\ reached\\ your\\ (.*?)\\-device\\ limit\\.$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.d7b5dc83e9f4", "initial batch mediaType=%1$@ requested=%2$@ ", "initial batch mediaType=", "^initial\\ batch\\ mediaType=(.*?)\\ requested=(.*?)\\ $", [0, 1]),
    AppleUISentencePattern("Torve.UI.Sentence.405ee505c9dc", "minimizePlayback: retaining channel=%1$@", "minimizePlayback: retaining channel=", "^minimizePlayback:\\ retaining\\ channel=(.*?)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.2155af550e30", "requestOptionsFocus reason=%1$@ success=%2$@", "requestOptionsFocus reason=", "^requestOptionsFocus\\ reason=(.*?)\\ success=(.*?)$", [0, 1]),
    AppleUISentencePattern("Torve.UI.Sentence.4e5c56858735", "%1$@ titles still need a catalog match.", " titles still need a catalog match.", "^(.*?)\\ titles\\ still\\ need\\ a\\ catalog\\ match\\.$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.32ca17bcd2ed", "Account sync completed with %1$@ issues", "Account sync completed with ", "^Account\\ sync\\ completed\\ with\\ (.*?)\\ issues$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.5a0362d16f2b", "Auto stability fallback requested: %1$@", "Auto stability fallback requested: ", "^Auto\\ stability\\ fallback\\ requested:\\ (.*?)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.e06c01881130", "Browser sign-in not available for %1$@.", "Browser sign-in not available for ", "^Browser\\ sign\\-in\\ not\\ available\\ for\\ (.*?)\\.$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.9c4d7cac38c2", "Catalogue preview · %1$@ titles allowed", "Catalogue preview · ", "^Catalogue\\ preview\\ ·\\ (.*?)\\ titles\\ allowed$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.d1c03a95ef2a", "Connect %1$@ to see preparation status.", " to see preparation status.", "^Connect\\ (.*?)\\ to\\ see\\ preparation\\ status\\.$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.960533d050a5", "Focus lost — re-arming destination=%1$@", "Focus lost — re-arming destination=", "^Focus\\ lost\\ —\\ re\\-arming\\ destination=(.*?)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.c071d45ac617", "Multiview preview could not start: %1$@", "Multiview preview could not start: ", "^Multiview\\ preview\\ could\\ not\\ start:\\ (.*?)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.38a7452385a6", "No %1$@ titles are available right now.", " titles are available right now.", "^No\\ (.*?)\\ titles\\ are\\ available\\ right\\ now\\.$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.8a785fe2a1ba", "No movies match these filters for %1$@.", "No movies match these filters for ", "^No\\ movies\\ match\\ these\\ filters\\ for\\ (.*?)\\.$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.f5ab7cc972c5", "No series match these filters for %1$@.", "No series match these filters for ", "^No\\ series\\ match\\ these\\ filters\\ for\\ (.*?)\\.$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.4d6aec1b3b4e", "Resolving the signed Torve %1$@ update…", "Resolving the signed Torve ", "^Resolving\\ the\\ signed\\ Torve\\ (.*?)\\ update…$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.204f51583d0b", "live rails loaded mediaType=%1$@ rails=%2$@", "live rails loaded mediaType=", "^live\\ rails\\ loaded\\ mediaType=(.*?)\\ rails=(.*?)$", [0, 1]),
    AppleUISentencePattern("Torve.UI.Sentence.58fc392f9dd4", "requestManageFocus failed reason=%1$@: %2$@", "requestManageFocus failed reason=", "^requestManageFocus\\ failed\\ reason=(.*?):\\ (.*?)$", [0, 1]),
    AppleUISentencePattern("Torve.UI.Sentence.f4e4a1b493db", "requestSearchFocus failed reason=%1$@: %2$@", "requestSearchFocus failed reason=", "^requestSearchFocus\\ failed\\ reason=(.*?):\\ (.*?)$", [0, 1]),
    AppleUISentencePattern("Torve.UI.Sentence.ecd6033ce8cf", "Account sync completed with %1$@ issue", "Account sync completed with ", "^Account\\ sync\\ completed\\ with\\ (.*?)\\ issue$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.10901ee48da1", "Could not read local credentials: %1$@", "Could not read local credentials: ", "^Could\\ not\\ read\\ local\\ credentials:\\ (.*?)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.394d4c9d6b1f", "This will delete all %1$@ episodes (%2$@).", "This will delete all ", "^This\\ will\\ delete\\ all\\ (.*?)\\ episodes\\ \\((.*?)\\)\\.$", [0, 1]),
    AppleUISentencePattern("Torve.UI.Sentence.4ca43e0cb3f2", "\"Refresh completed with issues: %1$@\"", "\"Refresh completed with issues: ", "^\"Refresh\\ completed\\ with\\ issues:\\ (.*?)\"$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.0033aa01fe09", "Channels load OK but EPG failed: %1$@", "Channels load OK but EPG failed: ", "^Channels\\ load\\ OK\\ but\\ EPG\\ failed:\\ (.*?)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.2f5b313a9dac", "Could not read companion config: %1$@", "Could not read companion config: ", "^Could\\ not\\ read\\ companion\\ config:\\ (.*?)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.85990089e795", "Date range: %1$@. Press OK to change.", ". Press OK to change.", "^Date\\ range:\\ (.*?)\\.\\ Press\\ OK\\ to\\ change\\.$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.1893174632c7", "Downloading \"%1$@\" for offline access", "\" for offline access", "^Downloading\\ \"(.*?)\"\\ for\\ offline\\ access$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.4083a7259b90", "No local credentials found for: %1$@.", "No local credentials found for: ", "^No\\ local\\ credentials\\ found\\ for:\\ (.*?)\\.$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.1b89df84b769", "\"Ready to watch — %1$@ paths green.\"", "\"Ready to watch — ", "^\"Ready\\ to\\ watch\\ —\\ (.*?)\\ paths\\ green\\.\"$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.2def74a99c97", "Checking source tracks… %1$@ checked", "Checking source tracks… ", "^Checking\\ source\\ tracks…\\ (.*?)\\ checked$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.8bff65c8052d", "Could not read local playlists: %1$@", "Could not read local playlists: ", "^Could\\ not\\ read\\ local\\ playlists:\\ (.*?)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.868a27adea99", "Couldn't download \"%1$@\". Try again.", "Couldn't download \"", "^Couldn't\\ download\\ \"(.*?)\"\\.\\ Try\\ again\\.$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.93482892d05e", "Kids · up to %1$@ · %2$@ sources allowed", " sources allowed", "^Kids\\ ·\\ up\\ to\\ (.*?)\\ ·\\ (.*?)\\ sources\\ allowed$", [0, 1]),
    AppleUISentencePattern("Torve.UI.Sentence.ff53ad66204f", "Not connected. Add your %1$@ server.", "Not connected. Add your ", "^Not\\ connected\\.\\ Add\\ your\\ (.*?)\\ server\\.$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.279542768de5", "Secure channel established with %1$@", "Secure channel established with ", "^Secure\\ channel\\ established\\ with\\ (.*?)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.01bab9196e07", "\"%1$@ titles · AI extension search\"", " titles · AI extension search\"", "^\"(.*?)\\ titles\\ ·\\ AI\\ extension\\ search\"$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.b3e17509c2e5", "\"Could not refresh %1$@ right now.\"", "\"Could not refresh ", "^\"Could\\ not\\ refresh\\ (.*?)\\ right\\ now\\.\"$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.9b7b8a34ac58", "\"Ready to watch — %1$@ path green.\"", "\"Ready to watch — ", "^\"Ready\\ to\\ watch\\ —\\ (.*?)\\ path\\ green\\.\"$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.0dd8929bf498", "\"Sleep timer set for %1$@ minutes.\"", "\"Sleep timer set for ", "^\"Sleep\\ timer\\ set\\ for\\ (.*?)\\ minutes\\.\"$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.4aa77e4d6cef", "\"Unknown source setup action: %1$@\"", "\"Unknown source setup action: ", "^\"Unknown\\ source\\ setup\\ action:\\ (.*?)\"$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.7b649580977a", "%1$@ movies · %2$@ episodes · %3$@h watched", " episodes · ", "^(.*?)\\ movies\\ ·\\ (.*?)\\ episodes\\ ·\\ (.*?)h\\ watched$", [0, 1, 2]),
    AppleUISentencePattern("Torve.UI.Sentence.2454cbeb5d7e", "%1$@ paired devices on this account", " paired devices on this account", "^(.*?)\\ paired\\ devices\\ on\\ this\\ account$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.bf2e84defd1f", "0 of %1$@ channels matched the EPG.", " channels matched the EPG.", "^0\\ of\\ (.*?)\\ channels\\ matched\\ the\\ EPG\\.$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.5024c381f9c5", "All %1$@ addon manifests reachable.", " addon manifests reachable.", "^All\\ (.*?)\\ addon\\ manifests\\ reachable\\.$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.aa1f698e2296", "Check more sources (%1$@ remaining)", "Check more sources (", "^Check\\ more\\ sources\\ \\((.*?)\\ remaining\\)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.6cf5a1e3e0d7", "Guide ready: %1$@ programmes cached", " programmes cached", "^Guide\\ ready:\\ (.*?)\\ programmes\\ cached$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.0d834a6f42bd", "Imported %1$@ credential record(s).", " credential record(s).", "^Imported\\ (.*?)\\ credential\\ record\\(s\\)\\.$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.d3bc8af72043", "Refresh completed with issues: %1$@", "Refresh completed with issues: ", "^Refresh\\ completed\\ with\\ issues:\\ (.*?)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.a59e05ba1709", "Waiting for a matching job in %1$@.", "Waiting for a matching job in ", "^Waiting\\ for\\ a\\ matching\\ job\\ in\\ (.*?)\\.$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.abadfaa9bd3d", "\"%1$@\" — %2$@ channels, %3$@/%4$@ EPG matched.", " EPG matched.", "^\"(.*?)\"\\ —\\ (.*?)\\ channels,\\ (.*?)/(.*?)\\ EPG\\ matched\\.$", [0, 1, 2, 3]),
    AppleUISentencePattern("Torve.UI.Sentence.6a6f92b2a752", "\"Could not open details for %1$@.\"", "\"Could not open details for ", "^\"Could\\ not\\ open\\ details\\ for\\ (.*?)\\.\"$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.5e1e68c898c4", "\"Decrease %1$@ by 50 milliseconds\"", " by 50 milliseconds\"", "^\"Decrease\\ (.*?)\\ by\\ 50\\ milliseconds\"$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.12271810c52f", "\"Failed to import settings: %1$@ %2$@\"", "\"Failed to import settings: ", "^\"Failed\\ to\\ import\\ settings:\\ (.*?)\\ (.*?)\"$", [0, 1]),
    AppleUISentencePattern("Torve.UI.Sentence.af748c89fa63", "\"Hard live recovery channel=%1$@ \"", "\"Hard live recovery channel=", "^\"Hard\\ live\\ recovery\\ channel=(.*?)\\ \"$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.182528e5ad70", "\"Increase %1$@ by 50 milliseconds\"", " by 50 milliseconds\"", "^\"Increase\\ (.*?)\\ by\\ 50\\ milliseconds\"$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.eabcb6c574ee", "\"Soft live recovery channel=%1$@ \"", "\"Soft live recovery channel=", "^\"Soft\\ live\\ recovery\\ channel=(.*?)\\ \"$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.3b6aac8ccf7b", "\"enter mediaType=%1$@ cachedRows=%2$@\"", "\"enter mediaType=", "^\"enter\\ mediaType=(.*?)\\ cachedRows=(.*?)\"$", [0, 1]),
    AppleUISentencePattern("Torve.UI.Sentence.591d2bd20f28", "%1$@ automation services connected", " automation services connected", "^(.*?)\\ automation\\ services\\ connected$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.959eafdab420", "%1$@ paired device on this account", " paired device on this account", "^(.*?)\\ paired\\ device\\ on\\ this\\ account$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.d8c6b03d6141", "Ready to watch — %1$@ paths green.", "Ready to watch — ", "^Ready\\ to\\ watch\\ —\\ (.*?)\\ paths\\ green\\.$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.55f2c6409481", "This will delete the movie (%1$@).", "This will delete the movie (", "^This\\ will\\ delete\\ the\\ movie\\ \\((.*?)\\)\\.$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.ca9f67a2335f", "You can create up to %1$@ profiles", "You can create up to ", "^You\\ can\\ create\\ up\\ to\\ (.*?)\\ profiles$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.6624e7b2f5c3", "\" · Kids · up to %1$@ · %2$@ sources\"", "\" · Kids · up to ", "^\"\\ ·\\ Kids\\ ·\\ up\\ to\\ (.*?)\\ ·\\ (.*?)\\ sources\"$", [0, 1]),
    AppleUISentencePattern("Torve.UI.Sentence.d3e4fa15ad18", "\"%1$@\" — %2$@ channels (loading EPG).", " channels (loading EPG).", "^\"(.*?)\"\\ —\\ (.*?)\\ channels\\ \\(loading\\ EPG\\)\\.$", [0, 1]),
    AppleUISentencePattern("Torve.UI.Sentence.635a6b14c064", "\"Browse official %1$@ highlights\"", "\"Browse official ", "^\"Browse\\ official\\ (.*?)\\ highlights\"$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.950be9b8d5ae", "\"Enabled debrid providers: %1$@.\"", "\"Enabled debrid providers: ", "^\"Enabled\\ debrid\\ providers:\\ (.*?)\\.\"$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.d564e613cdd1", "\"Library overlay last sync: %1$@\"", "\"Library overlay last sync: ", "^\"Library\\ overlay\\ last\\ sync:\\ (.*?)\"$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.6503002d0d36", "\"Playback error for URL: %1$@ - %2$@\"", "\"Playback error for URL: ", "^\"Playback\\ error\\ for\\ URL:\\ (.*?)\\ \\-\\ (.*?)\"$", [0, 1]),
    AppleUISentencePattern("Torve.UI.Sentence.27bb34ecfdeb", "\"Subtitle was not attached: %1$@\"", "\"Subtitle was not attached: ", "^\"Subtitle\\ was\\ not\\ attached:\\ (.*?)\"$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.0d260a6df69d", "\"live rails empty mediaType=%1$@\"", "\"live rails empty mediaType=", "^\"live\\ rails\\ empty\\ mediaType=(.*?)\"$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.a5f1d5524724", "%1$@ aired episodes left to watch", " aired episodes left to watch", "^(.*?)\\ aired\\ episodes\\ left\\ to\\ watch$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.1b3a85e87aa0", "%1$@ automation service connected", " automation service connected", "^(.*?)\\ automation\\ service\\ connected$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.4bf635644855", "%1$@ of %2$@ ARR services connected. %3$@", " ARR services connected. ", "^(.*?)\\ of\\ (.*?)\\ ARR\\ services\\ connected\\.\\ (.*?)$", [0, 1, 2]),
    AppleUISentencePattern("Torve.UI.Sentence.7b033bf482ca", "%1$@ titles · AI extension search", " titles · AI extension search", "^(.*?)\\ titles\\ ·\\ AI\\ extension\\ search$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.74501718efb0", "A recovery code was sent to %1$@.", "A recovery code was sent to ", "^A\\ recovery\\ code\\ was\\ sent\\ to\\ (.*?)\\.$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.ac59dd467c8e", "Continue from %1$@ or start over?", " or start over?", "^Continue\\ from\\ (.*?)\\ or\\ start\\ over\\?$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.59c5612c91b7", "Could not refresh %1$@ right now.", "Could not refresh ", "^Could\\ not\\ refresh\\ (.*?)\\ right\\ now\\.$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.e6cd2779db1a", "Local sync transport failed: %1$@", "Local sync transport failed: ", "^Local\\ sync\\ transport\\ failed:\\ (.*?)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.178fd0c7684a", "No validator registered for %1$@.", "No validator registered for ", "^No\\ validator\\ registered\\ for\\ (.*?)\\.$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.8c7474326de2", "Ready to watch — %1$@ path green.", "Ready to watch — ", "^Ready\\ to\\ watch\\ —\\ (.*?)\\ path\\ green\\.$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.f41c1957a162", "Sleep timer set for %1$@ minutes.", "Sleep timer set for ", "^Sleep\\ timer\\ set\\ for\\ (.*?)\\ minutes\\.$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.41fbb7a5881b", "Unknown source setup action: %1$@", "Unknown source setup action: ", "^Unknown\\ source\\ setup\\ action:\\ (.*?)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.80348b4c2c37", "You can have up to %1$@ profiles.", "You can have up to ", "^You\\ can\\ have\\ up\\ to\\ (.*?)\\ profiles\\.$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.a966c625661a", "\"%1$@ changes waiting to upload\"", " changes waiting to upload\"", "^\"(.*?)\\ changes\\ waiting\\ to\\ upload\"$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.7ba04921b008", "\"%1$@ · %2$@ · %3$@ results · %4$@ indexers\"", " results · ", "^\"(.*?)\\ ·\\ (.*?)\\ ·\\ (.*?)\\ results\\ ·\\ (.*?)\\ indexers\"$", [0, 1, 2, 3]),
    AppleUISentencePattern("Torve.UI.Sentence.b2c963aa9dfa", "\"Failed to load category %1$@: %2$@\"", "\"Failed to load category ", "^\"Failed\\ to\\ load\\ category\\ (.*?):\\ (.*?)\"$", [0, 1]),
    AppleUISentencePattern("Torve.UI.Sentence.ca4c18e52997", "%1$@ installed · Browse & manage", " installed · Browse & manage", "^(.*?)\\ installed\\ ·\\ Browse\\ \\&\\ manage$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.a541e003c703", "Could not check %1$@. Try again.", "Could not check ", "^Could\\ not\\ check\\ (.*?)\\.\\ Try\\ again\\.$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.ef5834f68b2b", "Could not open details for %1$@.", "Could not open details for ", "^Could\\ not\\ open\\ details\\ for\\ (.*?)\\.$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.842d703f44a9", "Could not seal credentials: %1$@", "Could not seal credentials: ", "^Could\\ not\\ seal\\ credentials:\\ (.*?)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.a6980a68ead1", "Decrease %1$@ by 50 milliseconds", " by 50 milliseconds", "^Decrease\\ (.*?)\\ by\\ 50\\ milliseconds$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.dffac5290828", "Failed to import settings: %1$@ %2$@", "Failed to import settings: ", "^Failed\\ to\\ import\\ settings:\\ (.*?)\\ (.*?)$", [0, 1]),
    AppleUISentencePattern("Torve.UI.Sentence.e0feb7315b20", "Hard live recovery channel=%1$@ ", "Hard live recovery channel=", "^Hard\\ live\\ recovery\\ channel=(.*?)\\ $", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.0b3d04acc7d8", "Increase %1$@ by 50 milliseconds", " by 50 milliseconds", "^Increase\\ (.*?)\\ by\\ 50\\ milliseconds$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.eef2251d6590", "Reconnect %1$@ to read progress.", " to read progress.", "^Reconnect\\ (.*?)\\ to\\ read\\ progress\\.$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.4147bbd282ec", "Shared settings sync error: %1$@", "Shared settings sync error: ", "^Shared\\ settings\\ sync\\ error:\\ (.*?)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.8252a3b21232", "Soft live recovery channel=%1$@ ", "Soft live recovery channel=", "^Soft\\ live\\ recovery\\ channel=(.*?)\\ $", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.780998e8e791", "enter mediaType=%1$@ cachedRows=%2$@", "enter mediaType=", "^enter\\ mediaType=(.*?)\\ cachedRows=(.*?)$", [0, 1]),
    AppleUISentencePattern("Torve.UI.Sentence.48e4be68a944", " · Kids · up to %1$@ · %2$@ sources", " · Kids · up to ", "^\\ ·\\ Kids\\ ·\\ up\\ to\\ (.*?)\\ ·\\ (.*?)\\ sources$", [0, 1]),
    AppleUISentencePattern("Torve.UI.Sentence.fb52f4e60089", "\"%1$@ change waiting to upload\"", " change waiting to upload\"", "^\"(.*?)\\ change\\ waiting\\ to\\ upload\"$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.f937da07de84", "\"%1$@\" — %2$@ channels (EPG ready).", " channels (EPG ready).", "^\"(.*?)\"\\ —\\ (.*?)\\ channels\\ \\(EPG\\ ready\\)\\.$", [0, 1]),
    AppleUISentencePattern("Torve.UI.Sentence.3f94b6c9c9c2", "%1$@ Use the paste field below.", " Use the paste field below.", "^(.*?)\\ Use\\ the\\ paste\\ field\\ below\\.$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.7476737d5a71", "%1$@ movies, %2$@ shows (%3$@ episodes)", " episodes)", "^(.*?)\\ movies,\\ (.*?)\\ shows\\ \\((.*?)\\ episodes\\)$", [0, 1, 2]),
    AppleUISentencePattern("Torve.UI.Sentence.e599e5a58e7b", "Browse official %1$@ highlights", "Browse official ", "^Browse\\ official\\ (.*?)\\ highlights$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.ad7cd507b738", "Couldn't reach the server: %1$@", "Couldn't reach the server: ", "^Couldn't\\ reach\\ the\\ server:\\ (.*?)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.0108c8209695", "Enabled debrid providers: %1$@.", "Enabled debrid providers: ", "^Enabled\\ debrid\\ providers:\\ (.*?)\\.$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.4453e28437a8", "Imported %1$@ regex pattern(s).", " regex pattern(s).", "^Imported\\ (.*?)\\ regex\\ pattern\\(s\\)\\.$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.4ed0afffff6f", "Library overlay last sync: %1$@", "Library overlay last sync: ", "^Library\\ overlay\\ last\\ sync:\\ (.*?)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.1c8cc874e6c9", "Playback error for URL: %1$@ - %2$@", "Playback error for URL: ", "^Playback\\ error\\ for\\ URL:\\ (.*?)\\ \\-\\ (.*?)$", [0, 1]),
    AppleUISentencePattern("Torve.UI.Sentence.be74c7ad088a", "Subtitle was not attached: %1$@", "Subtitle was not attached: ", "^Subtitle\\ was\\ not\\ attached:\\ (.*?)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.cfe0d26027b3", "live rails empty mediaType=%1$@", "live rails empty mediaType=", "^live\\ rails\\ empty\\ mediaType=(.*?)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.a5864a4571f2", "\"%1$@ changes waiting to sync\"", " changes waiting to sync\"", "^\"(.*?)\\ changes\\ waiting\\ to\\ sync\"$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.eca8d8ad5c75", "\"%1$@\" loaded with 0 channels.", "\" loaded with 0 channels.", "^\"(.*?)\"\\ loaded\\ with\\ 0\\ channels\\.$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.522eccd46caf", "\"Availability last sync: %1$@\"", "\"Availability last sync: ", "^\"Availability\\ last\\ sync:\\ (.*?)\"$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.1f4cca809a39", "\"focused item mediaType=%1$@ \"", "\"focused item mediaType=", "^\"focused\\ item\\ mediaType=(.*?)\\ \"$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.211db205095f", "%1$@ changes waiting to upload", " changes waiting to upload", "^(.*?)\\ changes\\ waiting\\ to\\ upload$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.536fa1be1d82", "%1$@ is available to everyone.", " is available to everyone.", "^(.*?)\\ is\\ available\\ to\\ everyone\\.$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.c3b3d801a4ed", "%1$@ of %2$@ channels matched (%3$@%%).", " channels matched (", "^(.*?)\\ of\\ (.*?)\\ channels\\ matched\\ \\((.*?)%\\)\\.$", [0, 1, 2]),
    AppleUISentencePattern("Torve.UI.Sentence.b67c64b43002", "%1$@ · %2$@ · %3$@ results · %4$@ indexers", " results · ", "^(.*?)\\ ·\\ (.*?)\\ ·\\ (.*?)\\ results\\ ·\\ (.*?)\\ indexers$", [0, 1, 2, 3]),
    AppleUISentencePattern("Torve.UI.Sentence.cbdc56d52962", "Couldn't reach any addon. %1$@", "Couldn't reach any addon. ", "^Couldn't\\ reach\\ any\\ addon\\.\\ (.*?)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.4f39ef3a4133", "Failed to load category %1$@: %2$@", "Failed to load category ", "^Failed\\ to\\ load\\ category\\ (.*?):\\ (.*?)$", [0, 1]),
    AppleUISentencePattern("Torve.UI.Sentence.b590135ea195", "Imported %1$@ stream group(s).", " stream group(s).", "^Imported\\ (.*?)\\ stream\\ group\\(s\\)\\.$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.27b9e30cc1ad", "Unwatched aired episodes: %1$@", "Unwatched aired episodes: ", "^Unwatched\\ aired\\ episodes:\\ (.*?)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.a139438a5f57", "Usenet partially set up: %1$@.", "Usenet partially set up: ", "^Usenet\\ partially\\ set\\ up:\\ (.*?)\\.$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.784873a56901", "%1$@ change waiting to upload", " change waiting to upload", "^(.*?)\\ change\\ waiting\\ to\\ upload$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.666e8cb52881", "%1$@ groups — press to expand", " groups — press to expand", "^(.*?)\\ groups\\ —\\ press\\ to\\ expand$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.345cf8d508ce", "AIOStreams configuration %1$@", "AIOStreams configuration ", "^AIOStreams\\ configuration\\ (.*?)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.6389b1f6f635", "Credentials missing for %1$@.", "Credentials missing for ", "^Credentials\\ missing\\ for\\ (.*?)\\.$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.013b656d9419", "Current paid period ends %1$@", "Current paid period ends ", "^Current\\ paid\\ period\\ ends\\ (.*?)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.7e2dcbd1f1fb", "\"%1$@ titles · Title search\"", " titles · Title search\"", "^\"(.*?)\\ titles\\ ·\\ Title\\ search\"$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.d215a5a2324e", "\"%1$@\" — %2$@ channels (no EPG).", " channels (no EPG).", "^\"(.*?)\"\\ —\\ (.*?)\\ channels\\ \\(no\\ EPG\\)\\.$", [0, 1]),
    AppleUISentencePattern("Torve.UI.Sentence.8a8040094e06", "\"Last successful sync: %1$@\"", "\"Last successful sync: ", "^\"Last\\ successful\\ sync:\\ (.*?)\"$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.fa15e2e7685f", "\"Release year through: %1$@\"", "\"Release year through: ", "^\"Release\\ year\\ through:\\ (.*?)\"$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.1ee9d736e641", "\"Remove recent search: %1$@\"", "\"Remove recent search: ", "^\"Remove\\ recent\\ search:\\ (.*?)\"$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.6471746de79a", "%1$@ changes waiting to sync", " changes waiting to sync", "^(.*?)\\ changes\\ waiting\\ to\\ sync$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.097d3a277c59", "%1$@ free • %2$@%% used by Torve", "% used by Torve", "^(.*?)\\ free\\ •\\ (.*?)%\\ used\\ by\\ Torve$", [0, 1]),
    AppleUISentencePattern("Torve.UI.Sentence.c48faa49b18b", "%1$@ titles currently loaded", " titles currently loaded", "^(.*?)\\ titles\\ currently\\ loaded$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.f25c7d73b97d", "Availability last sync: %1$@", "Availability last sync: ", "^Availability\\ last\\ sync:\\ (.*?)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.9559ee54c178", "Available connections (%1$@)", "Available connections (", "^Available\\ connections\\ \\((.*?)\\)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.96179ffaf9c2", "Importing playlist %1$@ of %2$@…", "Importing playlist ", "^Importing\\ playlist\\ (.*?)\\ of\\ (.*?)…$", [0, 1]),
    AppleUISentencePattern("Torve.UI.Sentence.a2ac44d4d366", "No API key on file for %1$@.", "No API key on file for ", "^No\\ API\\ key\\ on\\ file\\ for\\ (.*?)\\.$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.8d7eaf62bdf6", "No channels matching “%1$@”.", "No channels matching “", "^No\\ channels\\ matching\\ “(.*?)”\\.$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.b2e516a9d2ad", "Report sent. Reference: %1$@", "Report sent. Reference: ", "^Report\\ sent\\.\\ Reference:\\ (.*?)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.a4acaeb08ef9", "Subscribe for %1$@ per month", "Subscribe for ", "^Subscribe\\ for\\ (.*?)\\ per\\ month$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.6c4d321f7860", "Usenet not usable yet: %1$@.", "Usenet not usable yet: ", "^Usenet\\ not\\ usable\\ yet:\\ (.*?)\\.$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.a7a912ba4e44", "focused item mediaType=%1$@ ", "focused item mediaType=", "^focused\\ item\\ mediaType=(.*?)\\ $", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.721409091f3c", "\"Featured title %1$@ of %2$@: %3$@\"", "\"Featured title ", "^\"Featured\\ title\\ (.*?)\\ of\\ (.*?):\\ (.*?)\"$", [0, 1, 2]),
    AppleUISentencePattern("Torve.UI.Sentence.7559d5d14ed7", "\"Last refresh issues: %1$@\"", "\"Last refresh issues: ", "^\"Last\\ refresh\\ issues:\\ (.*?)\"$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.5c9b15ac3773", "\"Minimum IMDb rating: %1$@\"", "\"Minimum IMDb rating: ", "^\"Minimum\\ IMDb\\ rating:\\ (.*?)\"$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.2cce498e1cb5", "\"Show featured hero · %1$@\"", "\"Show featured hero · ", "^\"Show\\ featured\\ hero\\ ·\\ (.*?)\"$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.331c7aee5781", "\"Why this matches  ·  %1$@\"", "\"Why this matches  ·  ", "^\"Why\\ this\\ matches\\ \\ ·\\ \\ (.*?)\"$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.954195cbf29a", "%1$@ connected · %2$@ to review", " connected · ", "^(.*?)\\ connected\\ ·\\ (.*?)\\ to\\ review$", [0, 1]),
    AppleUISentencePattern("Torve.UI.Sentence.ffc1520174a9", "%1$@ of %2$@ addons reachable. %3$@", " addons reachable. ", "^(.*?)\\ of\\ (.*?)\\ addons\\ reachable\\.\\ (.*?)$", [0, 1, 2]),
    AppleUISentencePattern("Torve.UI.Sentence.f1e8110032a0", "%1$@ of %2$@ categories enabled", " categories enabled", "^(.*?)\\ of\\ (.*?)\\ categories\\ enabled$", [0, 1]),
    AppleUISentencePattern("Torve.UI.Sentence.9a0678aca4a7", "%1$@ removed from Favorites", " removed from Favorites", "^(.*?)\\ removed\\ from\\ Favorites$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.56b94ce9eeee", "%1$@ removed from Watchlist", " removed from Watchlist", "^(.*?)\\ removed\\ from\\ Watchlist$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.099c2bb3c30b", "Invalid settings data: %1$@", "Invalid settings data: ", "^Invalid\\ settings\\ data:\\ (.*?)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.da4f3bc6eef4", "Skipped unknown keys: %1$@.", "Skipped unknown keys: ", "^Skipped\\ unknown\\ keys:\\ (.*?)\\.$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.e81516613623", "Unsupported event type %1$@", "Unsupported event type ", "^Unsupported\\ event\\ type\\ (.*?)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.ea79a907c6fc", "\"Because You Watched %1$@\"", "\"Because You Watched ", "^\"Because\\ You\\ Watched\\ (.*?)\"$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.fa81626cafb6", "\"Guide: %1$@ of %2$@ channels\"", " channels\"", "^\"Guide:\\ (.*?)\\ of\\ (.*?)\\ channels\"$", [0, 1]),
    AppleUISentencePattern("Torve.UI.Sentence.8e1bbd4812b2", "\"Websites copied to %1$@.\"", "\"Websites copied to ", "^\"Websites\\ copied\\ to\\ (.*?)\\.\"$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.85e027ede519", "%1$@ movies • %2$@ shows (%3$@ ep)", " movies • ", "^(.*?)\\ movies\\ •\\ (.*?)\\ shows\\ \\((.*?)\\ ep\\)$", [0, 1, 2]),
    AppleUISentencePattern("Torve.UI.Sentence.d6a59c58e52f", "%1$@ rejected the API key.", " rejected the API key.", "^(.*?)\\ rejected\\ the\\ API\\ key\\.$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.7bc8eabf7f44", "%1$@ titles · Title search", " titles · Title search", "^(.*?)\\ titles\\ ·\\ Title\\ search$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.fec33b5fab1b", "Add season %1$@ to library", "Add season ", "^Add\\ season\\ (.*?)\\ to\\ library$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.cae419c52782", "Connection settings · %1$@", "Connection settings · ", "^Connection\\ settings\\ ·\\ (.*?)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.28e35aedb3cd", "Last completed check: %1$@", "Last completed check: ", "^Last\\ completed\\ check:\\ (.*?)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.5ecbcf03e3eb", "Last successful sync: %1$@", "Last successful sync: ", "^Last\\ successful\\ sync:\\ (.*?)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.6312571ba0a2", "Password missing for %1$@.", "Password missing for ", "^Password\\ missing\\ for\\ (.*?)\\.$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.f078a80878b9", "Release year through: %1$@", "Release year through: ", "^Release\\ year\\ through:\\ (.*?)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.23115a8bb9f4", "Remove %1$@ from Favorites", " from Favorites", "^Remove\\ (.*?)\\ from\\ Favorites$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.b62ed14de001", "Remove recent search: %1$@", "Remove recent search: ", "^Remove\\ recent\\ search:\\ (.*?)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.525f56c4b690", "\"%1$@ · S%2$@ · %3$@ of %4$@ watched\"", " watched\"", "^\"(.*?)\\ ·\\ S(.*?)\\ ·\\ (.*?)\\ of\\ (.*?)\\ watched\"$", [0, 1, 2, 3]),
    AppleUISentencePattern("Torve.UI.Sentence.e070311d2431", "\"%1$@\": %2$@ channels loaded.", " channels loaded.", "^\"(.*?)\":\\ (.*?)\\ channels\\ loaded\\.$", [0, 1]),
    AppleUISentencePattern("Torve.UI.Sentence.672be068a19a", "\"Release year from: %1$@\"", "\"Release year from: ", "^\"Release\\ year\\ from:\\ (.*?)\"$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.98900c8f045c", "Featured title %1$@ of %2$@: %3$@", "Featured title ", "^Featured\\ title\\ (.*?)\\ of\\ (.*?):\\ (.*?)$", [0, 1, 2]),
    AppleUISentencePattern("Torve.UI.Sentence.465033644065", "Filmography · %1$@ titles", "Filmography · ", "^Filmography\\ ·\\ (.*?)\\ titles$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.14d820e13cef", "Last refresh issues: %1$@", "Last refresh issues: ", "^Last\\ refresh\\ issues:\\ (.*?)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.6c98d2fddab0", "Max Ratings on Card: %1$@", "Max Ratings on Card: ", "^Max\\ Ratings\\ on\\ Card:\\ (.*?)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.f31e5a740ad8", "Minimum IMDb rating: %1$@", "Minimum IMDb rating: ", "^Minimum\\ IMDb\\ rating:\\ (.*?)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.fea8cd4288e3", "Play next episode (%1$@s)", "Play next episode (", "^Play\\ next\\ episode\\ \\((.*?)s\\)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.302aadd87bb9", "Show featured hero · %1$@", "Show featured hero · ", "^Show\\ featured\\ hero\\ ·\\ (.*?)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.01310b9e6739", "Why this matches  ·  %1$@", "Why this matches  ·  ", "^Why\\ this\\ matches\\ \\ ·\\ \\ (.*?)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.314955ba017b", "\"%1$@ movies and series\"", " movies and series\"", "^\"(.*?)\\ movies\\ and\\ series\"$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.7cc364211913", "\"Managed library (%1$@)\"", "\"Managed library (", "^\"Managed\\ library\\ \\((.*?)\\)\"$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.f4992f77910e", "\"No %1$@ releases found\"", " releases found\"", "^\"No\\ (.*?)\\ releases\\ found\"$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.19d95aafcf50", "\"Playback preset · %1$@\"", "\"Playback preset · ", "^\"Playback\\ preset\\ ·\\ (.*?)\"$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.1f745c6f1924", "%1$@ downloads completed", " downloads completed", "^(.*?)\\ downloads\\ completed$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.92ac11fbb3b2", "%1$@ marked as unwatched", " marked as unwatched", "^(.*?)\\ marked\\ as\\ unwatched$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.7af4930a8bb1", "Because You Watched %1$@", "Because You Watched ", "^Because\\ You\\ Watched\\ (.*?)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.ceff75906438", "Because you watched %1$@", "Because you watched ", "^Because\\ you\\ watched\\ (.*?)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.e2f75d1b16ef", "Catalogs · %1$@ selected", "Catalogs · ", "^Catalogs\\ ·\\ (.*?)\\ selected$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.ce50b8beddfa", "Countries: %1$@ selected", "Countries: ", "^Countries:\\ (.*?)\\ selected$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.cfb4494d6370", "Guide: %1$@ of %2$@ channels", " channels", "^Guide:\\ (.*?)\\ of\\ (.*?)\\ channels$", [0, 1]),
    AppleUISentencePattern("Torve.UI.Sentence.5d4fca9b7ca2", "Mark Season %1$@ Watched", "Mark Season ", "^Mark\\ Season\\ (.*?)\\ Watched$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.a6fd8cb6c79c", "Mark season %1$@ watched", "Mark season ", "^Mark\\ season\\ (.*?)\\ watched$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.22518d8e0909", "Ratings shown from %1$@.", "Ratings shown from ", "^Ratings\\ shown\\ from\\ (.*?)\\.$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.cceacd238d98", "Reconnect required: %1$@", "Reconnect required: ", "^Reconnect\\ required:\\ (.*?)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.ec0ad1d39625", "Sync import failed: %1$@", "Sync import failed: ", "^Sync\\ import\\ failed:\\ (.*?)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.9a81cf83ec38", "Websites copied to %1$@.", "Websites copied to ", "^Websites\\ copied\\ to\\ (.*?)\\.$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.6640c385b585", "\"%1$@\" is ready offline", "\" is ready offline", "^\"(.*?)\"\\ is\\ ready\\ offline$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.e7368e3df1d7", "\"Filters · %1$@ active\"", "\"Filters · ", "^\"Filters\\ ·\\ (.*?)\\ active\"$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.85aa96c440db", "\"No results for “%1$@”\"", "\"No results for “", "^\"No\\ results\\ for\\ “(.*?)”\"$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.eea35144f666", "\"Poster columns · %1$@\"", "\"Poster columns · ", "^\"Poster\\ columns\\ ·\\ (.*?)\"$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.6fbca03ffa81", "\"Primary channel: %1$@\"", "\"Primary channel: ", "^\"Primary\\ channel:\\ (.*?)\"$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.a163a3178c8e", "\"Trakt last sync: %1$@\"", "\"Trakt last sync: ", "^\"Trakt\\ last\\ sync:\\ (.*?)\"$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.fd9df1b45a68", "%1$@ of %2$@ devices active", " devices active", "^(.*?)\\ of\\ (.*?)\\ devices\\ active$", [0, 1]),
    AppleUISentencePattern("Torve.UI.Sentence.2a1876b74770", "%1$@ added to Favorites", " added to Favorites", "^(.*?)\\ added\\ to\\ Favorites$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.1e2a2b97730c", "%1$@ added to Watchlist", " added to Watchlist", "^(.*?)\\ added\\ to\\ Watchlist$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.483388a6e6c7", "%1$@ · S%2$@ · %3$@ of %4$@ watched", " watched", "^(.*?)\\ ·\\ S(.*?)\\ ·\\ (.*?)\\ of\\ (.*?)\\ watched$", [0, 1, 2, 3]),
    AppleUISentencePattern("Torve.UI.Sentence.3dd0c01a4b94", "Active Downloads (%1$@)", "Active Downloads (", "^Active\\ Downloads\\ \\((.*?)\\)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.4eb315b548c1", "Delete after: %1$@ days", "Delete after: ", "^Delete\\ after:\\ (.*?)\\ days$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.ce2b893b4baf", "Playback setting · %1$@", "Playback setting · ", "^Playback\\ setting\\ ·\\ (.*?)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.b1bcd104fb21", "Release year from: %1$@", "Release year from: ", "^Release\\ year\\ from:\\ (.*?)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.0aeedd9d05a9", "Seek step: %1$@ seconds", "Seek step: ", "^Seek\\ step:\\ (.*?)\\ seconds$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.cba9d342480f", "Torve %1$@ is available", " is available", "^Torve\\ (.*?)\\ is\\ available$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.690e5627393f", "Validation failed: %1$@", "Validation failed: ", "^Validation\\ failed:\\ (.*?)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.d7b5bd6506c7", "\" · Kids · up to %1$@\"", "\" · Kids · up to ", "^\"\\ ·\\ Kids\\ ·\\ up\\ to\\ (.*?)\"$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.b4cf9a66ee6c", "\"Android: %1$@ (SDK %2$@)\"", "\"Android: ", "^\"Android:\\ (.*?)\\ \\(SDK\\ (.*?)\\)\"$", [0, 1]),
    AppleUISentencePattern("Torve.UI.Sentence.d87667650bb7", "\"Found %1$@ · Cached %2$@\"", " · Cached ", "^\"Found\\ (.*?)\\ ·\\ Cached\\ (.*?)\"$", [0, 1]),
    AppleUISentencePattern("Torve.UI.Sentence.0cb27deebf2c", "\"Managed through %1$@\"", "\"Managed through ", "^\"Managed\\ through\\ (.*?)\"$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.592df34604a9", "\"New & Recent on %1$@\"", "\"New & Recent on ", "^\"New\\ \\&\\ Recent\\ on\\ (.*?)\"$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.83919e3299ae", "\"Search & filter %1$@\"", "\"Search & filter ", "^\"Search\\ \\&\\ filter\\ (.*?)\"$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.471ac3ba0320", "%1$@ upcoming episodes", " upcoming episodes", "^(.*?)\\ upcoming\\ episodes$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.7749a36933d9", "%1$@ marked as watched", " marked as watched", "^(.*?)\\ marked\\ as\\ watched$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.ffacdb2ecbb2", "%1$@ movies and series", " movies and series", "^(.*?)\\ movies\\ and\\ series$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.edcb0f41bba6", "%1$@/%2$@ categories · %3$@ ch", " categories · ", "^(.*?)/(.*?)\\ categories\\ ·\\ (.*?)\\ ch$", [0, 1, 2]),
    AppleUISentencePattern("Torve.UI.Sentence.3d905a066793", "Because you saved %1$@", "Because you saved ", "^Because\\ you\\ saved\\ (.*?)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.24851946bffc", "Managed library (%1$@)", "Managed library (", "^Managed\\ library\\ \\((.*?)\\)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.eddab6fa1b51", "No %1$@ releases found", " releases found", "^No\\ (.*?)\\ releases\\ found$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.6c10155e7e54", "Playback preset · %1$@", "Playback preset · ", "^Playback\\ preset\\ ·\\ (.*?)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.c08a3c812391", "download client: %1$@.", "download client: ", "^download\\ client:\\ (.*?)\\.$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.bd74c4a76e40", "\"%1$@ active filters\"", " active filters\"", "^\"(.*?)\\ active\\ filters\"$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.4edae74f736b", "\"%1$@ checks running\"", " checks running\"", "^\"(.*?)\\ checks\\ running\"$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.b6d5aeca61ec", "\"AI results for %1$@\"", "\"AI results for ", "^\"AI\\ results\\ for\\ (.*?)\"$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.26fc27008565", "\"Add or remove %1$@.\"", "\"Add or remove ", "^\"Add\\ or\\ remove\\ (.*?)\\.\"$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.1c3489de5791", "\"Audio output • %1$@\"", "\"Audio output • ", "^\"Audio\\ output\\ •\\ (.*?)\"$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.bbc31cc17948", "\"Candidates for %1$@\"", "\"Candidates for ", "^\"Candidates\\ for\\ (.*?)\"$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.c8bc6cfb0a7d", "\"Import result: %1$@\"", "\"Import result: ", "^\"Import\\ result:\\ (.*?)\"$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.5f2d6f55a39c", "\"Minimum IMDb · %1$@\"", "\"Minimum IMDb · ", "^\"Minimum\\ IMDb\\ ·\\ (.*?)\"$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.b62e63ba8ae3", "\"Rail spacing · %1$@\"", "\"Rail spacing · ", "^\"Rail\\ spacing\\ ·\\ (.*?)\"$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.7fa432d11bb3", "%1$@ progress entries", " progress entries", "^(.*?)\\ progress\\ entries$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.bb67746551ec", "%1$@ matching sources", " matching sources", "^(.*?)\\ matching\\ sources$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.5636acf38a1e", "Add %1$@ to Favorites", " to Favorites", "^Add\\ (.*?)\\ to\\ Favorites$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.38bd48799798", "Because you like %1$@", "Because you like ", "^Because\\ you\\ like\\ (.*?)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.de4efc029a3e", "Connecting to %1$@...", "Connecting to ", "^Connecting\\ to\\ (.*?)\\.\\.\\.$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.16854e3a852b", "EPG load failed: %1$@", "EPG load failed: ", "^EPG\\ load\\ failed:\\ (.*?)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.ea4c00268178", "Filters · %1$@ active", "Filters · ", "^Filters\\ ·\\ (.*?)\\ active$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.562e0f007c1a", "No results for “%1$@”", "No results for “", "^No\\ results\\ for\\ “(.*?)”$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.3f015a784bd3", "Playback sent to %1$@", "Playback sent to ", "^Playback\\ sent\\ to\\ (.*?)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.fa3e00a4468b", "Poster columns · %1$@", "Poster columns · ", "^Poster\\ columns\\ ·\\ (.*?)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.a82a849aef91", "Primary channel: %1$@", "Primary channel: ", "^Primary\\ channel:\\ (.*?)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.044463ed982e", "Remove %1$@ from Home", " from Home", "^Remove\\ (.*?)\\ from\\ Home$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.2d891d097ae5", "Settings synced: %1$@", "Settings synced: ", "^Settings\\ synced:\\ (.*?)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.8548936717dd", "Trakt last sync: %1$@", "Trakt last sync: ", "^Trakt\\ last\\ sync:\\ (.*?)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.20149d15c522", "Trakt · %1$@ · %2$@ likes", "Trakt · ", "^Trakt\\ ·\\ (.*?)\\ ·\\ (.*?)\\ likes$", [0, 1]),
    AppleUISentencePattern("Torve.UI.Sentence.3539121db563", "Your rating · %1$@/10", "Your rating · ", "^Your\\ rating\\ ·\\ (.*?)/10$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.5dcfe4d5ae8a", " · Kids · up to %1$@", " · Kids · up to ", "^\\ ·\\ Kids\\ ·\\ up\\ to\\ (.*?)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.40cffd7586b1", "\"%1$@\" — %2$@%% complete", "% complete", "^\"(.*?)\"\\ —\\ (.*?)%\\ complete$", [0, 1]),
    AppleUISentencePattern("Torve.UI.Sentence.b96a617e7bc7", "\"Maximum age · %1$@\"", "\"Maximum age · ", "^\"Maximum\\ age\\ ·\\ (.*?)\"$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.07a32198abcd", "\"Premium until %1$@\"", "\"Premium until ", "^\"Premium\\ until\\ (.*?)\"$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.2f5af3690fd9", "%1$@ posters per row", " posters per row", "^(.*?)\\ posters\\ per\\ row$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.2ca42c3426a5", "%1$@ items · %2$@ active", " items · ", "^(.*?)\\ items\\ ·\\ (.*?)\\ active$", [0, 1]),
    AppleUISentencePattern("Torve.UI.Sentence.43102f8251cc", "%1$@ needs attention", " needs attention", "^(.*?)\\ needs\\ attention$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.31934c2775be", "Android: %1$@ (SDK %2$@)", "Android: ", "^Android:\\ (.*?)\\ \\(SDK\\ (.*?)\\)$", [0, 1]),
    AppleUISentencePattern("Torve.UI.Sentence.0cff134bc38b", "Apple devices · %1$@", "Apple devices · ", "^Apple\\ devices\\ ·\\ (.*?)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.f65880464e74", "Choose country, %1$@", "Choose country, ", "^Choose\\ country,\\ (.*?)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.89f9dc68c22b", "Content Rating: %1$@", "Content Rating: ", "^Content\\ Rating:\\ (.*?)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.c1c10cb484df", "Content rating: %1$@", "Content rating: ", "^Content\\ rating:\\ (.*?)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.f1997f0ebc26", "Downloading %1$@ (%2$@/%3$@)", "Downloading ", "^Downloading\\ (.*?)\\ \\((.*?)/(.*?)\\)$", [0, 1, 2]),
    AppleUISentencePattern("Torve.UI.Sentence.99ac312bccf1", "Found %1$@ · Cached %2$@", " · Cached ", "^Found\\ (.*?)\\ ·\\ Cached\\ (.*?)$", [0, 1]),
    AppleUISentencePattern("Torve.UI.Sentence.0f4c5d6ceb02", "Jellyfin error: %1$@", "Jellyfin error: ", "^Jellyfin\\ error:\\ (.*?)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.eea568153921", "Managed through %1$@", "Managed through ", "^Managed\\ through\\ (.*?)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.7dc32ef28e3a", "New & Recent on %1$@", "New & Recent on ", "^New\\ \\&\\ Recent\\ on\\ (.*?)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.c6f577e7079e", "Next episode · %1$@s", "Next episode · ", "^Next\\ episode\\ ·\\ (.*?)s$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.6028d235addc", "Play downloaded %1$@", "Play downloaded ", "^Play\\ downloaded\\ (.*?)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.c54813fbf8ed", "Request season %1$@?", "Request season ", "^Request\\ season\\ (.*?)\\?$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.671e4a385066", "Search & filter %1$@", "Search & filter ", "^Search\\ \\&\\ filter\\ (.*?)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.1427c79d43e1", "Switch profile, %1$@", "Switch profile, ", "^Switch\\ profile,\\ (.*?)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.4f77a10f9f2c", "\"Code sent to %1$@\"", "\"Code sent to ", "^\"Code\\ sent\\ to\\ (.*?)\"$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.581a7263d1ed", "\"Key works! (%1$@)\"", "\"Key works! (", "^\"Key\\ works!\\ \\((.*?)\\)\"$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.dfe305abad40", "\"Signed in as %1$@\"", "\"Signed in as ", "^\"Signed\\ in\\ as\\ (.*?)\"$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.909062cee681", "\"Top Rated on %1$@\"", "\"Top Rated on ", "^\"Top\\ Rated\\ on\\ (.*?)\"$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.7cac69dd9226", "%1$@ active filters", " active filters", "^(.*?)\\ active\\ filters$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.4197a4ecb308", "%1$@ checks running", " checks running", "^(.*?)\\ checks\\ running$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.caaef6b20ee7", "%1$@ paired devices", " paired devices", "^(.*?)\\ paired\\ devices$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.eb2672b91ad1", "%1$@ active filters", " active filters", "^(.*?)\\ active\\ filters$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.683d6cfc2aed", "%1$@ checks running", " checks running", "^(.*?)\\ checks\\ running$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.9907a3d43883", "%1$@ devices active", " devices active", "^(.*?)\\ devices\\ active$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.561e14d0f4d6", "AI results for %1$@", "AI results for ", "^AI\\ results\\ for\\ (.*?)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.cdfd4eac5430", "Add or remove %1$@.", "Add or remove ", "^Add\\ or\\ remove\\ (.*?)\\.$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.76887ecb4f0d", "Audio output • %1$@", "Audio output • ", "^Audio\\ output\\ •\\ (.*?)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.5b0162e49544", "Candidates for %1$@", "Candidates for ", "^Candidates\\ for\\ (.*?)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.9ba12567c1f0", "Corner Radius: %1$@", "Corner Radius: ", "^Corner\\ Radius:\\ (.*?)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.791014785c12", "Import result: %1$@", "Import result: ", "^Import\\ result:\\ (.*?)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.ed5b54872d16", "Minimum IMDb · %1$@", "Minimum IMDb · ", "^Minimum\\ IMDb\\ ·\\ (.*?)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.a6332150693e", "Rail spacing · %1$@", "Rail spacing · ", "^Rail\\ spacing\\ ·\\ (.*?)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.e2831fa61c7f", "Search sent to %1$@", "Search sent to ", "^Search\\ sent\\ to\\ (.*?)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.64906b62f343", "View all %1$@ shows", "View all ", "^View\\ all\\ (.*?)\\ shows$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.142c3452b89b", "\"Last synced %1$@\"", "\"Last synced ", "^\"Last\\ synced\\ (.*?)\"$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.7de0a4ea712b", "\"Watch now · %1$@\"", "\"Watch now · ", "^\"Watch\\ now\\ ·\\ (.*?)\"$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.6fdd16a83f83", "%1$@ paired device", " paired device", "^(.*?)\\ paired\\ device$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.0505491232cc", "%1$@ streams found", " streams found", "^(.*?)\\ streams\\ found$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.8e32f9aca7be", "%1$@ is connected.", " is connected.", "^(.*?)\\ is\\ connected\\.$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.0055020d0ac6", "%1$@ is reachable.", " is reachable.", "^(.*?)\\ is\\ reachable\\.$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.7ad8d39d8d2b", "%1$@ min remaining", " min remaining", "^(.*?)\\ min\\ remaining$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.18028e8f41d4", "Card Width: %1$@dp", "Card Width: ", "^Card\\ Width:\\ (.*?)dp$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.459478b1e413", "Delete Season %1$@", "Delete Season ", "^Delete\\ Season\\ (.*?)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.21579f0c34a3", "Mark S%1$@ watched", " watched", "^Mark\\ S(.*?)\\ watched$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.b35e250c459d", "Maximum age · %1$@", "Maximum age · ", "^Maximum\\ age\\ ·\\ (.*?)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.f58c29fb44b8", "Premium until %1$@", "Premium until ", "^Premium\\ until\\ (.*?)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.9e3682efb7b6", "Setup sent to %1$@", "Setup sent to ", "^Setup\\ sent\\ to\\ (.*?)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.0c86f2069e2d", "Watch now · S%1$@E%2$@", "Watch now · S", "^Watch\\ now\\ ·\\ S(.*?)E(.*?)$", [0, 1]),
    AppleUISentencePattern("Torve.UI.Sentence.b15780e4a56e", "\"%1$@ IMDb votes\"", " IMDb votes\"", "^\"(.*?)\\ IMDb\\ votes\"$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.8c2f6c10439a", "\"%1$@ TMDB votes\"", " TMDB votes\"", "^\"(.*?)\\ TMDB\\ votes\"$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.e02fb5850122", "\"%1$@ · %2$@ per row\"", " per row\"", "^\"(.*?)\\ ·\\ (.*?)\\ per\\ row\"$", [0, 1]),
    AppleUISentencePattern("Torve.UI.Sentence.bbd41655c28b", "\"Advanced · %1$@\"", "\"Advanced · ", "^\"Advanced\\ ·\\ (.*?)\"$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.d087b6a89fd2", "\"Disabled · %1$@\"", "\"Disabled · ", "^\"Disabled\\ ·\\ (.*?)\"$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.b8b6a3f1d001", "%1$@ integrations", " integrations", "^(.*?)\\ integrations$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.c3f5965496d2", "%1$@ (unverified)", " (unverified)", "^(.*?)\\ \\(unverified\\)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.0874b05bf631", "%1$@ milliseconds", " milliseconds", "^(.*?)\\ milliseconds$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.97c97fbe3a13", "%1$@, %2$@, %3$@ channels", " channels", "^(.*?),\\ (.*?),\\ (.*?)\\ channels$", [0, 1, 2]),
    AppleUISentencePattern("Torve.UI.Sentence.044a028532a5", "%1$@min remaining", "min remaining", "^(.*?)min\\ remaining$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.4e860e7cf90d", "All genres (%1$@)", "All genres (", "^All\\ genres\\ \\((.*?)\\)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.10e8c607853e", "Available in %1$@", "Available in ", "^Available\\ in\\ (.*?)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.66adc4aa6e5f", "Code sent to %1$@", "Code sent to ", "^Code\\ sent\\ to\\ (.*?)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.8ff91021a4cf", "Connect your %1$@", "Connect your ", "^Connect\\ your\\ (.*?)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.1d4b01dfcc32", "Key works! (%1$@)", "Key works! (", "^Key\\ works!\\ \\((.*?)\\)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.4641d2a32b6b", "Kids · up to %1$@", "Kids · up to ", "^Kids\\ ·\\ up\\ to\\ (.*?)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.25b5dcce5d9a", "Last active: %1$@", "Last active: ", "^Last\\ active:\\ (.*?)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.7a0b372dd6d0", "Last backup: %1$@", "Last backup: ", "^Last\\ backup:\\ (.*?)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.0f9d8be30a49", "Last watched %1$@", "Last watched ", "^Last\\ watched\\ (.*?)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.4b00f4a81e50", "Logged in as %1$@", "Logged in as ", "^Logged\\ in\\ as\\ (.*?)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.cff17acdb3c8", "NZB indexer #%1$@", "NZB indexer #", "^NZB\\ indexer\\ \\#(.*?)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.4b0758e0e671", "Removed from %1$@", "Removed from ", "^Removed\\ from\\ (.*?)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.8b2dd7929986", "Show %1$@ on Home", " on Home", "^Show\\ (.*?)\\ on\\ Home$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.3f8347f05352", "Sign-in code %1$@", "Sign-in code ", "^Sign\\-in\\ code\\ (.*?)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.f8e475bec2c5", "Signed in as %1$@", "Signed in as ", "^Signed\\ in\\ as\\ (.*?)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.386a33a22e08", "This device: %1$@", "This device: ", "^This\\ device:\\ (.*?)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.c0c69fc31f11", "Top Rated on %1$@", "Top Rated on ", "^Top\\ Rated\\ on\\ (.*?)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.afe8fa761928", "\" · %1$@ movies\"", " movies\"", "^\"\\ ·\\ (.*?)\\ movies\"$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.662094de1596", "\"%1$@ columns ✓\"", " columns ✓\"", "^\"(.*?)\\ columns\\ ✓\"$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.7ef6b9e6732a", "\"%1$@ remaining\"", " remaining\"", "^\"(.*?)\\ remaining\"$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.b96bfbae1a65", "\"%1$@ titles · %2$@\"", " titles · ", "^\"(.*?)\\ titles\\ ·\\ (.*?)\"$", [0, 1]),
    AppleUISentencePattern("Torve.UI.Sentence.fe21e4e87304", "\"%1$@ · offline\"", " · offline\"", "^\"(.*?)\\ ·\\ offline\"$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.54db3c51f7e1", "\"Enabled · %1$@\"", "\"Enabled · ", "^\"Enabled\\ ·\\ (.*?)\"$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.8bdcfc458366", "\"Estimated %1$@\"", "\"Estimated ", "^\"Estimated\\ (.*?)\"$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.9c57abcd8a6a", "\"Filters (%1$@)\"", "\"Filters (", "^\"Filters\\ \\((.*?)\\)\"$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.0e36b9e33d5e", "%1$@ of %2$@ sources", " sources", "^(.*?)\\ of\\ (.*?)\\ sources$", [0, 1]),
    AppleUISentencePattern("Torve.UI.Sentence.decbee7caea7", "%1$@ preferences", " preferences", "^(.*?)\\ preferences$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.dd5f52ae7ce6", "%1$@ MB per hour", " MB per hour", "^(.*?)\\ MB\\ per\\ hour$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.d3047986d1bb", "%1$@ unavailable", " unavailable", "^(.*?)\\ unavailable$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.bbebf7590df9", "Enter code: %1$@", "Enter code: ", "^Enter\\ code:\\ (.*?)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.a79f7a96bca8", "Expires in %1$@:%2$@", "Expires in ", "^Expires\\ in\\ (.*?):(.*?)$", [0, 1]),
    AppleUISentencePattern("Torve.UI.Sentence.2a5b5b03df2b", "Installing %1$@…", "Installing ", "^Installing\\ (.*?)…$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.7c35beb72c7e", "Last synced %1$@", "Last synced ", "^Last\\ synced\\ (.*?)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.b536bdabb291", "Play Now (%1$@s)", "Play Now (", "^Play\\ Now\\ \\((.*?)s\\)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.16a2e573cf95", "Response %1$@ ms", "Response ", "^Response\\ (.*?)\\ ms$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.1e384dc947d8", "Resume from %1$@", "Resume from ", "^Resume\\ from\\ (.*?)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.2ca715ecba2d", "Step %1$@ of %2$@ · %3$@", "Step ", "^Step\\ (.*?)\\ of\\ (.*?)\\ ·\\ (.*?)$", [0, 1, 2]),
    AppleUISentencePattern("Torve.UI.Sentence.50968241a375", "Sync error: %1$@", "Sync error: ", "^Sync\\ error:\\ (.*?)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.0c3dd93559cc", "Trending on %1$@", "Trending on ", "^Trending\\ on\\ (.*?)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.9f7c0707d912", "Waiting for %1$@", "Waiting for ", "^Waiting\\ for\\ (.*?)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.8ebc0027554a", "Watch now · %1$@", "Watch now · ", "^Watch\\ now\\ ·\\ (.*?)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.ffb1d30c6d72", "\"%1$@ channels\"", " channels\"", "^\"(.*?)\\ channels\"$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.8ced0186596d", "\"%1$@ selected\"", " selected\"", "^\"(.*?)\\ selected\"$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.f28b1b5cff39", "\"%1$@ · %2$@ likes\"", " likes\"", "^\"(.*?)\\ ·\\ (.*?)\\ likes\"$", [0, 1]),
    AppleUISentencePattern("Torve.UI.Sentence.e9362639f614", "\"%1$@ · Series\"", " · Series\"", "^\"(.*?)\\ ·\\ Series\"$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.5dd0ffd6d2fe", "\"%1$@ · online\"", " · online\"", "^\"(.*?)\\ ·\\ online\"$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.bbf4ba8e3220", "\"Dates: %1$@ ›\"", "\"Dates: ", "^\"Dates:\\ (.*?)\\ ›\"$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.ec9dcdf00a62", "\"Device: %1$@ %2$@\"", "\"Device: ", "^\"Device:\\ (.*?)\\ (.*?)\"$", [0, 1]),
    AppleUISentencePattern("Torve.UI.Sentence.ad2b394f58a1", "\"Hide all %1$@\"", "\"Hide all ", "^\"Hide\\ all\\ (.*?)\"$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.2fbe20cc8fe2", "\"LIVE  •  %1$@\"", "\"LIVE  •  ", "^\"LIVE\\ \\ •\\ \\ (.*?)\"$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.17b8e553b236", "\"Library: %1$@\"", "\"Library: ", "^\"Library:\\ (.*?)\"$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.c390a89645d1", "\"Loading %1$@…\"", "\"Loading ", "^\"Loading\\ (.*?)…\"$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.4a0c86dbb4e5", "\"Measured %1$@\"", "\"Measured ", "^\"Measured\\ (.*?)\"$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.2dd3cd16a418", "\"Missing: %1$@\"", "\"Missing: ", "^\"Missing:\\ (.*?)\"$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.8ad70ddb6626", "\"Posters: %1$@\"", "\"Posters: ", "^\"Posters:\\ (.*?)\"$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.8e5f650edca3", "\"Quality: %1$@\"", "\"Quality: ", "^\"Quality:\\ (.*?)\"$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.e52d14319d07", "\"Runtime: %1$@\"", "\"Runtime: ", "^\"Runtime:\\ (.*?)\"$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.98c791806ffb", "\"Segment: %1$@\"", "\"Segment: ", "^\"Segment:\\ (.*?)\"$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.91262895f5ef", "\"Show all %1$@\"", "\"Show all ", "^\"Show\\ all\\ (.*?)\"$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.5ed53ff1cc2e", "%1$@ / %2$@ visible", " visible", "^(.*?)\\ /\\ (.*?)\\ visible$", [0, 1]),
    AppleUISentencePattern("Torve.UI.Sentence.b5575f6f3e38", "%1$@ of %2$@ active", " active", "^(.*?)\\ of\\ (.*?)\\ active$", [0, 1]),
    AppleUISentencePattern("Torve.UI.Sentence.d2a313007c70", "%1$@/%2$@ playlists", " playlists", "^(.*?)/(.*?)\\ playlists$", [0, 1]),
    AppleUISentencePattern("Torve.UI.Sentence.0553a066a7a7", "%1$@ / %2$@ visible", " visible", "^(.*?)\\ /\\ (.*?)\\ visible$", [0, 1]),
    AppleUISentencePattern("Torve.UI.Sentence.030c166d2281", "%1$@ IMDb votes", " IMDb votes", "^(.*?)\\ IMDb\\ votes$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.d50157bc9444", "%1$@ TMDB votes", " TMDB votes", "^(.*?)\\ TMDB\\ votes$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.d1e88f481527", "%1$@ · %2$@ per row", " per row", "^(.*?)\\ ·\\ (.*?)\\ per\\ row$", [0, 1]),
    AppleUISentencePattern("Torve.UI.Sentence.4962283679c7", "%1$@/%2$@ playlists", " playlists", "^(.*?)/(.*?)\\ playlists$", [0, 1]),
    AppleUISentencePattern("Torve.UI.Sentence.1b1bf7e6982b", "AI filled: %1$@", "AI filled: ", "^AI\\ filled:\\ (.*?)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.0dc9c2862a36", "Advanced · %1$@", "Advanced · ", "^Advanced\\ ·\\ (.*?)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.e62b0a21daf1", "Customize: %1$@", "Customize: ", "^Customize:\\ (.*?)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.eee9352a0725", "Direction: %1$@", "Direction: ", "^Direction:\\ (.*?)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.c8823954552a", "Disabled · %1$@", "Disabled · ", "^Disabled\\ ·\\ (.*?)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.ab06641ee4c2", "Last seen: %1$@", "Last seen: ", "^Last\\ seen:\\ (.*?)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.d0fd17e65854", "Last seen: %1$@", "Last seen: ", "^Last\\ seen:\\ (.*?)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.e10b2c73a391", "Last sync: %1$@", "Last sync: ", "^Last\\ sync:\\ (.*?)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.48f7782f2858", "Popular in %1$@", "Popular in ", "^Popular\\ in\\ (.*?)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.a5d71703c24a", "Resume · S%1$@E%2$@", "Resume · S", "^Resume\\ ·\\ S(.*?)E(.*?)$", [0, 1]),
    AppleUISentencePattern("Torve.UI.Sentence.d6e667ef098a", "Subtitles: %1$@", "Subtitles: ", "^Subtitles:\\ (.*?)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.6c8c908ffc52", "Transport: %1$@", "Transport: ", "^Transport:\\ (.*?)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.eb4e50411631", "Watch %1$@ live", "Watch ", "^Watch\\ (.*?)\\ live$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.19caf087ea1f", "Watched %1$@min", "Watched ", "^Watched\\ (.*?)min$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.c43496834254", " · %1$@ movies", " movies", "^\\ ·\\ (.*?)\\ movies$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.5b34b6d8bb93", " · %1$@ titles", " titles", "^\\ ·\\ (.*?)\\ titles$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.ddb110af0cf7", "\"%1$@ columns\"", " columns\"", "^\"(.*?)\\ columns\"$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.b5f790e307ed", "\"%1$@ credits\"", " credits\"", "^\"(.*?)\\ credits\"$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.f9ecc5d516ba", "\"%1$@ results\"", " results\"", "^\"(.*?)\\ results\"$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.59e79ffbd5bf", "\"%1$@ · Movie\"", " · Movie\"", "^\"(.*?)\\ ·\\ Movie\"$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.b58e343a692d", "\"Episode %1$@\"", "\"Episode ", "^\"Episode\\ (.*?)\"$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.27b09ec5ef08", "\"Limit %1$@ ›\"", "\"Limit ", "^\"Limit\\ (.*?)\\ ›\"$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.9dd6b37c0e88", "\"Lists · %1$@\"", "\"Lists · ", "^\"Lists\\ ·\\ (.*?)\"$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.b4bbc606ed00", "\"Region: %1$@\"", "\"Region: ", "^\"Region:\\ (.*?)\"$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.61dcd01afce9", "\"Remove %1$@?\"", "\"Remove ", "^\"Remove\\ (.*?)\\?\"$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.3f43a51b34e4", "\"Source: %1$@\"", "\"Source: ", "^\"Source:\\ (.*?)\"$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.7d075b26ae5e", "\"Unblock %1$@\"", "\"Unblock ", "^\"Unblock\\ (.*?)\"$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.73461e2b1c22", "%1$@ favorites", " favorites", "^(.*?)\\ favorites$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.c375b1e499dd", "%1$@ installed", " installed", "^(.*?)\\ installed$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.9234ecc3b132", "%1$@ playlists", " playlists", "^(.*?)\\ playlists$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.8e5c991776ff", "%1$@ (Default)", " (Default)", "^(.*?)\\ \\(Default\\)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.caa73d9d7449", "%1$@ and %2$@ more", " and ", "^(.*?)\\ and\\ (.*?)\\ more$", [0, 1]),
    AppleUISentencePattern("Torve.UI.Sentence.4eaac4ec5417", "%1$@ columns ✓", " columns ✓", "^(.*?)\\ columns\\ ✓$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.d8761533ba93", "%1$@ downloads", " downloads", "^(.*?)\\ downloads$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.7b204418ca71", "%1$@ not found", " not found", "^(.*?)\\ not\\ found$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.4de15ac9c4da", "%1$@ remaining", " remaining", "^(.*?)\\ remaining$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.b30b308b66ff", "%1$@ titles · %2$@", " titles · ", "^(.*?)\\ titles\\ ·\\ (.*?)$", [0, 1]),
    AppleUISentencePattern("Torve.UI.Sentence.1cfb7bcc685a", "%1$@ · offline", " · offline", "^(.*?)\\ ·\\ offline$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.da42f6f9e818", "Catalogs: %1$@", "Catalogs: ", "^Catalogs:\\ (.*?)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.fa595248e14e", "Delay: %1$@ ms", "Delay: ", "^Delay:\\ (.*?)\\ ms$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.ca33eaa22e22", "Download S%1$@", "Download S", "^Download\\ S(.*?)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.e943f3d67929", "Enabled · %1$@", "Enabled · ", "^Enabled\\ ·\\ (.*?)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.58bb309ed971", "Estimated %1$@", "Estimated ", "^Estimated\\ (.*?)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.0583d8f2cfaa", "Filters (%1$@)", "Filters (", "^Filters\\ \\((.*?)\\)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.aecbad9d012a", "Match %1$@/100", "Match ", "^Match\\ (.*?)/100$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.a3ba1b321d6b", "Priority: %1$@", "Priority: ", "^Priority:\\ (.*?)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.ecd2e69fa698", "Remove \"%1$@\"?", "Remove \"", "^Remove\\ \"(.*?)\"\\?$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.23feb4baa3d7", "Resume at %1$@", "Resume at ", "^Resume\\ at\\ (.*?)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.bc68dded22e8", "Return to %1$@", "Return to ", "^Return\\ to\\ (.*?)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.ac70cac2c331", "Setting · %1$@", "Setting · ", "^Setting\\ ·\\ (.*?)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.f720a971477a", "Torve TV v%1$@", "Torve TV v", "^Torve\\ TV\\ v(.*?)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.b6ea6d67a239", "Trailer · %1$@", "Trailer · ", "^Trailer\\ ·\\ (.*?)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.ad852321f94c", "Unpaired: %1$@", "Unpaired: ", "^Unpaired:\\ (.*?)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.53c6cf23e60f", "Up to age %1$@", "Up to age ", "^Up\\ to\\ age\\ (.*?)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.55c0ff1357b7", " (%1$@ votes)", " votes)", "^\\ \\((.*?)\\ votes\\)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.4fa006e3f7c7", "\" (%1$@ eps)\"", " eps)\"", "^\"\\ \\((.*?)\\ eps\\)\"$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.5b2f9660a9da", "\" and \"%1$@\"\"", "\" and \"", "^\"\\ and\\ \"(.*?)\"\"$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.d80f89d2f92b", "\"Genre: %1$@\"", "\"Genre: ", "^\"Genre:\\ (.*?)\"$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.f10ff8406ad0", "\"Jobs (%1$@)\"", "\"Jobs (", "^\"Jobs\\ \\((.*?)\\)\"$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.83c21e38134f", "\"LIVE · %1$@\"", "\"LIVE · ", "^\"LIVE\\ ·\\ (.*?)\"$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.a478600549c3", "\"MDBList%1$@\"", "\"MDBList", "^\"MDBList(.*?)\"$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.7b72d24e7ead", "\"Play · %1$@\"", "\"Play · ", "^\"Play\\ ·\\ (.*?)\"$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.b305646b0a51", "\"Sort · %1$@\"", "\"Sort · ", "^\"Sort\\ ·\\ (.*?)\"$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.7352c2f622f5", "%1$@ best fit", " best fit", "^(.*?)\\ best\\ fit$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.42e26188d8da", "%1$@ channels", " channels", "^(.*?)\\ channels$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.11420b6d06cd", "%1$@ episodes", " episodes", "^(.*?)\\ episodes$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.a3be5b4a10e5", "%1$@/%2$@ watched", " watched", "^(.*?)/(.*?)\\ watched$", [0, 1]),
    AppleUISentencePattern("Torve.UI.Sentence.6e6f3b18f216", "%1$@ (Locked)", " (Locked)", "^(.*?)\\ \\(Locked\\)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.894c35c6b312", "%1$@ catalogs", " catalogs", "^(.*?)\\ catalogs$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.440ae74a6439", "%1$@ channels", " channels", "^(.*?)\\ channels$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.d36946be5ba6", "%1$@ episodes", " episodes", "^(.*?)\\ episodes$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.ac899ca08be7", "%1$@ items · %2$@", " items · ", "^(.*?)\\ items\\ ·\\ (.*?)$", [0, 1]),
    AppleUISentencePattern("Torve.UI.Sentence.89d57d3aa4a6", "%1$@ profiles", " profiles", "^(.*?)\\ profiles$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.f257359776fe", "%1$@ progress", " progress", "^(.*?)\\ progress$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.5f9d5da81f8e", "%1$@ selected", " selected", "^(.*?)\\ selected$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.894d996027e2", "%1$@ sessions", " sessions", "^(.*?)\\ sessions$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.3401c2f530b2", "%1$@ · %2$@ likes", " likes", "^(.*?)\\ ·\\ (.*?)\\ likes$", [0, 1]),
    AppleUISentencePattern("Torve.UI.Sentence.aed9042c4fbe", "%1$@ · %2$@ shown", " shown", "^(.*?)\\ ·\\ (.*?)\\ shown$", [0, 1]),
    AppleUISentencePattern("Torve.UI.Sentence.3a458e11fef0", "%1$@ · +%2$@ more", " more", "^(.*?)\\ ·\\ \\+(.*?)\\ more$", [0, 1]),
    AppleUISentencePattern("Torve.UI.Sentence.230647186ac2", "%1$@ · Series", " · Series", "^(.*?)\\ ·\\ Series$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.625fd25817be", "%1$@ · Usenet", " · Usenet", "^(.*?)\\ ·\\ Usenet$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.4811f65eb227", "%1$@ · online", " · online", "^(.*?)\\ ·\\ online$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.092b5b52a2a4", "%1$@/%2$@ watched", " watched", "^(.*?)/(.*?)\\ watched$", [0, 1]),
    AppleUISentencePattern("Torve.UI.Sentence.4c8d3f5d5505", "%1$@ channels", " channels", "^(.*?)\\ channels$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.427ba1100992", "%1$@ patterns", " patterns", "^(.*?)\\ patterns$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.c21cb717aa7f", "Added to %1$@", "Added to ", "^Added\\ to\\ (.*?)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.b04940902b5a", "Best fit %1$@", "Best fit ", "^Best\\ fit\\ (.*?)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.0ff845b209ec", "Dates: %1$@ ›", "Dates: ", "^Dates:\\ (.*?)\\ ›$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.83505c06bfd8", "Device: %1$@ %2$@", "Device: ", "^Device:\\ (.*?)\\ (.*?)$", [0, 1]),
    AppleUISentencePattern("Torve.UI.Sentence.1dd95fe357db", "Hide all %1$@", "Hide all ", "^Hide\\ all\\ (.*?)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.8ca4efeae8ab", "LIVE  •  %1$@", "LIVE  •  ", "^LIVE\\ \\ •\\ \\ (.*?)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.253ef8e553a2", "Library: %1$@", "Library: ", "^Library:\\ (.*?)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.afd0c790cfce", "Loading %1$@…", "Loading ", "^Loading\\ (.*?)…$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.427f3605f261", "Measured %1$@", "Measured ", "^Measured\\ (.*?)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.038422ef1c68", "Missing: %1$@", "Missing: ", "^Missing:\\ (.*?)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.ac6caadcd52c", "Posters: %1$@", "Posters: ", "^Posters:\\ (.*?)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.0bf7b8adb593", "Priority %1$@", "Priority ", "^Priority\\ (.*?)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.16ac2baa644a", "Quality: %1$@", "Quality: ", "^Quality:\\ (.*?)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.1f85d3c6eb72", "Rated %1$@/10", "Rated ", "^Rated\\ (.*?)/10$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.47972493d0c3", "Released %1$@", "Released ", "^Released\\ (.*?)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.918e62a11a2d", "Revoked: %1$@", "Revoked: ", "^Revoked:\\ (.*?)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.52e9177c0c7f", "Runtime: %1$@", "Runtime: ", "^Runtime:\\ (.*?)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.747205c3d72f", "S%1$@ watched", " watched", "^S(.*?)\\ watched$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.bf919198f48a", "Segment: %1$@", "Segment: ", "^Segment:\\ (.*?)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.3c1f4ac9c973", "Show all %1$@", "Show all ", "^Show\\ all\\ (.*?)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.792185495bc1", "Step %1$@ of %2$@", "Step ", "^Step\\ (.*?)\\ of\\ (.*?)$", [0, 1]),
    AppleUISentencePattern("Torve.UI.Sentence.40b966a20679", "\"%1$@ files\"", " files\"", "^\"(.*?)\\ files\"$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.826337310099", "\"%1$@ grabs\"", " grabs\"", "^\"(.*?)\\ grabs\"$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.1403ac33f196", "\"All · %1$@\"", "\"All · ", "^\"All\\ ·\\ (.*?)\"$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.ccaae3fc2f4c", "\"Close %1$@\"", "\"Close ", "^\"Close\\ (.*?)\"$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.4aeab242fbf0", "\"Next: %1$@\"", "\"Next: ", "^\"Next:\\ (.*?)\"$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.3899425741c7", "\"Score %1$@\"", "\"Score ", "^\"Score\\ (.*?)\"$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.8637d821f3bb", "\"Torve %1$@\"", "\"Torve ", "^\"Torve\\ (.*?)\"$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.5f6b484bb809", "%1$@ add-ons", " add-ons", "^(.*?)\\ add\\-ons$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.eefcb8c203c0", "%1$@ results", " results", "^(.*?)\\ results$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.543f1028b643", "%1$@ seconds", " seconds", "^(.*?)\\ seconds$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.bd9d128e281a", "%1$@ / month", " / month", "^(.*?)\\ /\\ month$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.d139867caa1c", "%1$@ API Key", " API Key", "^(.*?)\\ API\\ Key$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.c502b41c4885", "%1$@ artwork", " artwork", "^(.*?)\\ artwork$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.cc29716b405d", "%1$@ columns", " columns", "^(.*?)\\ columns$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.49d43cb6e4a6", "%1$@ credits", " credits", "^(.*?)\\ credits$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.7e68d13c61e2", "%1$@ episode", " episode", "^(.*?)\\ episode$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.d88671644c64", "%1$@ results", " results", "^(.*?)\\ results$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.aee4f504d38b", "%1$@ seeders", " seeders", "^(.*?)\\ seeders$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.94f9c537c254", "%1$@ · Movie", " · Movie", "^(.*?)\\ ·\\ Movie$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.14025bb2414a", "%1$@ · Saved", " · Saved", "^(.*?)\\ ·\\ Saved$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.1532ccd61d85", "%1$@ watched", " watched", "^(.*?)\\ watched$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.655e438b0732", "Audio %1$@%2$@ms", "Audio ", "^Audio\\ (.*?)(.*?)ms$", [0, 1]),
    AppleUISentencePattern("Torve.UI.Sentence.5fd5e393704f", "Connect %1$@", "Connect ", "^Connect\\ (.*?)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.9d659901df44", "Copy to %1$@", "Copy to ", "^Copy\\ to\\ (.*?)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.6474596f1237", "Delete %1$@?", "Delete ", "^Delete\\ (.*?)\\?$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.4c75a6d9ed5d", "Episode %1$@", "Episode ", "^Episode\\ (.*?)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.eb985db79327", "Episode %1$@", "Episode ", "^Episode\\ (.*?)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.0def526fba0c", "Filter: %1$@", "Filter: ", "^Filter:\\ (.*?)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.6742bee90a18", "Folder: %1$@", "Folder: ", "^Folder:\\ (.*?)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.2a468332f95a", "Limit %1$@ ›", "Limit ", "^Limit\\ (.*?)\\ ›$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.5a8a37d36b32", "Lists · %1$@", "Lists · ", "^Lists\\ ·\\ (.*?)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.e3ad15c1b406", "Play in %1$@", "Play in ", "^Play\\ in\\ (.*?)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.e08be9f4aed6", "Preview %1$@", "Preview ", "^Preview\\ (.*?)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.dd5d27315848", "Rate %1$@/10", "Rate ", "^Rate\\ (.*?)/10$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.c2867acd555b", "Rating %1$@+", "Rating ", "^Rating\\ (.*?)\\+$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.c97efb8fdc6c", "Rating: %1$@", "Rating: ", "^Rating:\\ (.*?)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.4a4671ae1381", "Reason: %1$@", "Reason: ", "^Reason:\\ (.*?)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.ba700767d940", "Region: %1$@", "Region: ", "^Region:\\ (.*?)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.e4dd7c24e78a", "Remove %1$@?", "Remove ", "^Remove\\ (.*?)\\?$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.9ab7e128f247", "Search: %1$@", "Search: ", "^Search:\\ (.*?)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.261c7d166522", "Search: %1$@", "Search: ", "^Search:\\ (.*?)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.800bc31a0de8", "Source: %1$@", "Source: ", "^Source:\\ (.*?)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.6b0d95386cb8", "Status: %1$@", "Status: ", "^Status:\\ (.*?)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.8cacb6aa9871", "Titles: %1$@", "Titles: ", "^Titles:\\ (.*?)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.f873b7dd2c4b", "Unblock %1$@", "Unblock ", "^Unblock\\ (.*?)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.b65bfa7f1eb0", "Version %1$@", "Version ", "^Version\\ (.*?)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.292b9b4e18b6", "Waiting %1$@", "Waiting ", "^Waiting\\ (.*?)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.4441d1367f87", "Welcome%1$@!", "Welcome", "^Welcome(.*?)!$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.8ac873ea84ac", "· %1$@ seeds", " seeds", "^·\\ (.*?)\\ seeds$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.7dc7b0b234f3", " (%1$@ eps)", " eps)", "^\\ \\((.*?)\\ eps\\)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.52c4132f74af", " and \"%1$@\"", " and \"", "^\\ and\\ \"(.*?)\"$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.97d2d5874210", "\"%1$@ days\"", " days\"", "^\"(.*?)\\ days\"$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.5c8fd837a579", "\"App: %1$@\"", "\"App: ", "^\"App:\\ (.*?)\"$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.c17d15b19131", "%1$@ cached", " cached", "^(.*?)\\ cached$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.5e1d60bbbbab", "%1$@ direct", " direct", "^(.*?)\\ direct$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.77f1d90b04cd", "%1$@ titles", " titles", "^(.*?)\\ titles$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.ecf82317aee1", "%1$@K votes", "K votes", "^(.*?)K\\ votes$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.f9711081747b", "%1$@ groups", " groups", "^(.*?)\\ groups$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.759eb87440bd", "Added: %1$@", "Added: ", "^Added:\\ (.*?)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.3076d8deab17", "Audio: %1$@", "Audio: ", "^Audio:\\ (.*?)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.c501b80d1f60", "Enable %1$@", "Enable ", "^Enable\\ (.*?)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.34de9bf167a8", "Filters%1$@", "Filters", "^Filters(.*?)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.8dc73743797b", "Genre: %1$@", "Genre: ", "^Genre:\\ (.*?)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.3a24cdb8fead", "Jobs (%1$@)", "Jobs (", "^Jobs\\ \\((.*?)\\)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.28f980903ac4", "LIVE · %1$@", "LIVE · ", "^LIVE\\ ·\\ (.*?)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.0448d3cf25a3", "MDBList%1$@", "MDBList", "^MDBList(.*?)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.8d56809cf1af", "Manage %1$@", "Manage ", "^Manage\\ (.*?)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.b59f8ffc1cd3", "Play · %1$@", "Play · ", "^Play\\ ·\\ (.*?)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.fddc3deceb8f", "Rating %1$@", "Rating ", "^Rating\\ (.*?)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.46a5cb51849c", "Remove %1$@", "Remove ", "^Remove\\ (.*?)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.957bef5ec63a", "Season %1$@", "Season ", "^Season\\ (.*?)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.ab5756a0f14f", "Season %1$@", "Season ", "^Season\\ (.*?)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.05dc2a6de0cd", "Sort · %1$@", "Sort · ", "^Sort\\ ·\\ (.*?)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.657368b3c478", "State: %1$@", "State: ", "^State:\\ (.*?)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.c954ef7fa6ce", "State: %1$@", "State: ", "^State:\\ (.*?)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.df48aefc831c", "Torve v%1$@", "Torve v", "^Torve\\ v(.*?)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.5e79bbb546cf", "Visit: %1$@", "Visit: ", "^Visit:\\ (.*?)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.2ce6ac6b753b", "\"TMDB%1$@\"", "\"TMDB", "^\"TMDB(.*?)\"$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.ebcbacbdc22d", "%1$@ items", " items", "^(.*?)\\ items$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.b3f30e5b3404", "%1$@ likes", " likes", "^(.*?)\\ likes$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.06e1788ec401", "%1$@ seeds", " seeds", "^(.*?)\\ seeds$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.275eee4775e3", "%1$@ total", " total", "^(.*?)\\ total$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.ddef923b5d64", "%1$@ files", " files", "^(.*?)\\ files$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.b2f2fe6dda74", "%1$@ grabs", " grabs", "^(.*?)\\ grabs$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.093156b506ad", "%1$@ shown", " shown", "^(.*?)\\ shown$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.dd205fec85fc", "%1$@ votes", " votes", "^(.*?)\\ votes$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.cb36e272f512", "%1$@ items", " items", "^(.*?)\\ items$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.b9461b1c1752", "All · %1$@", "All · ", "^All\\ ·\\ (.*?)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.9e5a10c5b847", "Close %1$@", "Close ", "^Close\\ (.*?)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.44cece6f6fb7", "Next: %1$@", "Next: ", "^Next:\\ (.*?)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.5046fd4c277b", "Next: %1$@", "Next: ", "^Next:\\ (.*?)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.9f8038e345be", "Ready %1$@", "Ready ", "^Ready\\ (.*?)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.ba946455e9cf", "Score %1$@", "Score ", "^Score\\ (.*?)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.33e822fd14bf", "Sort: %1$@", "Sort: ", "^Sort:\\ (.*?)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.b9406c3468e4", "Sort: %1$@", "Sort: ", "^Sort:\\ (.*?)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.29e5531b220e", "Torve %1$@", "Torve ", "^Torve\\ (.*?)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.0f43f1a831e2", "Using %1$@", "Using ", "^Using\\ (.*?)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.ff8102fdf7d0", "%1$@ Copy", " Copy", "^(.*?)\\ Copy$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.debd3794fc2c", "%1$@ days", " days", "^(.*?)\\ days$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.4431ac3c86ed", "API: %1$@", "API: ", "^API:\\ (.*?)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.b0afc57ef334", "App: %1$@", "App: ", "^App:\\ (.*?)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.261e9c17ca74", "Edit %1$@", "Edit ", "^Edit\\ (.*?)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.e9f3ed3e7cd5", "Fast %1$@", "Fast ", "^Fast\\ (.*?)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.2ff80e57fd0b", "Genre%1$@", "Genre", "^Genre(.*?)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.e19306c1997f", "Open %1$@", "Open ", "^Open\\ (.*?)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.5c99bd0b2bba", "Test %1$@", "Test ", "^Test\\ (.*?)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.f2c08ea3f043", "%1$@ FPS", " FPS", "^(.*?)\\ FPS$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.6268c1428a31", "%1$@ day", " day", "^(.*?)\\ day$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.3e16be5f4e1d", "%1$@ min", " min", "^(.*?)\\ min$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.df4fe91a7edb", "Add %1$@", "Add ", "^Add\\ (.*?)$", [0]),
    AppleUISentencePattern("Torve.UI.Sentence.14037a75bb37", "TMDB%1$@", "TMDB", "^TMDB(.*?)$", [0]),
]
// END GENERATED UI SENTENCE PATTERNS
