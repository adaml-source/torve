import SwiftUI
import shared
import Vision

struct AppleMediaHero: View {
    @StateObject private var localization = AppleMediaLocalization()
    @ObservedObject private var preferences = ApplePreferencesStore.shared
    @Environment(\.colorScheme) private var scheme
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @ScaledMetric(relativeTo: .largeTitle) private var heroHeight: CGFloat = 320
    @ScaledMetric(relativeTo: .largeTitle) private var compactHeight: CGFloat = 240
    @ScaledMetric(relativeTo: .largeTitle) private var cinematicHeight: CGFloat = 366
    let title: String
    var artwork: String? = nil
    var fallbackArtwork: [String] = []
    let logo: String?
    let overview: String?
    var ratings: [AppleRatingValue] = []
    var year: Int? = nil
    var genres: [String] = []
    var mediaID: String? = nil
    var mediaType = "movie"
    var compact = false
    var cinematicDetail = false
    var artworkScrollSpace: String? = nil
    var onArtworkPalette: ((AppleDetailArtworkPalette?) -> Void)? = nil
    var carouselItem: MediaItem? = nil
    private var localized: MediaItem? { localization.value(id: mediaID, type: mediaType, language: preferences.state.appLanguage.code) }
    private var shownRatings: [AppleRatingValue] {
        ratings.isEmpty ? localized.map { preferences.ratings($0) } ?? [] : ratings
    }
    @State private var inspectedArtwork: String?
    @State private var containsTitle = true
    @State private var failedArtwork = Set<String>()
    @State private var resolvedArtwork: [String] = []
    @State private var artworkLookupFinished = false
    @State private var artworkRetryRevision = 0
    private var artworkURL: String? {
        if let carouselItem {
            let poster = carouselItem.posterUrl?.trimmingCharacters(in: .whitespacesAndNewlines)
            return ([carouselItem.titlelessBackdropUrl, artwork].compactMap { $0 } + resolvedArtwork)
                .compactMap { $0.trimmingCharacters(in: .whitespacesAndNewlines).nonEmpty }
                .first { address in
                    address != poster && !failedArtwork.contains(address) && URL(string: address).map(AppleArtworkCache.permits) == true
                }
        }
        // Keep the selected artwork stable; failed images can advance to metadata alternatives.
        let candidates = ([localized?.titlelessBackdropUrl, localized?.backdropUrl, artwork].compactMap { $0 }
            + fallbackArtwork + resolvedArtwork + [localized?.posterUrl].compactMap { $0 })
            .map { $0.trimmingCharacters(in: .whitespacesAndNewlines) }
        return AppleStableArtwork.choose(key: "hero:\(preferences.state.personalDataUserId):\(mediaType):\(mediaID ?? artwork ?? title):\(preferences.state.appLanguage.code)",
            candidates: candidates, rejected: failedArtwork, preferred: localized?.titlelessBackdropUrl ?? localized?.backdropUrl)
    }
    private var artworkTitles: [String] { [title, localized?.title].compactMap { $0?.nonEmpty } }
    private var inspectionKey: String {
        let fullQuality = artworkURL.flatMap(URL.init(string:)).map {
            AppleArtworkCache.memory.image(for: $0, maxPixelSize: 1600) != nil
        } ?? false
        // Reinspect the full bitmap after a progressive preview is promoted.
        return ([artworkURL ?? ""] + artworkTitles + [String(fullQuality)]).joined(separator: "\n")
    }

    var body: some View {
        ZStack(alignment: .bottomLeading) {
            heroArtwork.id(artworkURL)
            if carouselItem != nil {
                heroCaption(showTitle: true)
            }
        }
        .frame(height: compact ? compactHeight : (cinematicDetail ? cinematicHeight : heroHeight))
        .environment(\.colorScheme, cinematicDetail ? scheme : .dark)
        .task(id: artworkURL) {
            guard let onArtworkPalette else { return }
            onArtworkPalette(nil)
            guard let address = artworkURL, let url = URL(string: address) else { return }
            let palette = await AppleDetailArtworkPalette.load(from: url)
            guard !Task.isCancelled, artworkURL == address else { return }
            onArtworkPalette(palette)
        }
        .task(id: "\(mediaType):\(mediaID ?? ""):\(preferences.state.appLanguage.code):\(artworkURL ?? "missing"):\(artworkRetryRevision)") {
            guard artworkURL == nil, !artworkLookupFinished, let mediaID else { return }
            let language = preferences.state.appLanguage.code
            let result: [String]
            if let carouselItem {
                let codec = AppleCatalogueDetail.shared
                let detail = try? await AppleViewModels.shared.nativeFeatures()
                    .catalogueDetail(seedJSON: codec.encode(item: carouselItem), language: language)
                result = detail.map { json in
                    let resolved = codec.decode(value: json)
                    return [resolved.titlelessBackdropUrl, resolved.backdropUrl].compactMap { $0 }
                        .filter { $0 != resolved.posterUrl }
                } ?? []
            } else {
                result = (try? await AppleViewModels.shared.nativeFeatures()
                    .mediaArtwork(mediaId: mediaID, type: mediaType, landscape: true, language: language)) ?? []
            }
            guard !Task.isCancelled else { return }
            artworkLookupFinished = true
            resolvedArtwork = result
        }
        .task(id: AppleMediaLocalization.key(mediaID, mediaType, preferences.state.appLanguage.code) + ":\(artworkRetryRevision)") {
            await localization.load(id: mediaID, type: mediaType, language: preferences.state.appLanguage.code)
        }
        .onReceive(NotificationCenter.default.publisher(for: AppleArtworkCache.retryNotification)) { _ in
            failedArtwork.removeAll()
            if resolvedArtwork.isEmpty { artworkLookupFinished = false; artworkRetryRevision += 1 }
        }
    }

    private var heroArtwork: some View {
        AppleCachedImage(url: artworkURL.flatMap(URL.init(string:)),
                         fallbackURL: carouselItem == nil ? localized?.posterUrl.flatMap(URL.init(string:)) : nil) { phase in
            ZStack(alignment: .bottomLeading) {
                GeometryReader { geometry in
                    if case .success(let image) = phase {
                        image.resizable().scaledToFill()
                            .accessibilityIdentifier("media.hero.artwork")
                            #if DEBUG
                            .accessibilityHidden(false).accessibilityLabel("Hero artwork").accessibilityValue(artworkURL ?? "")
                            #endif
                            .frame(width: geometry.size.width, height: geometry.size.height).clipped()
                            .task(id: "\(inspectionKey):\(geometry.size.width):\(geometry.size.height)") {
                                guard !cinematicDetail, carouselItem == nil else { return }
                                let key = inspectionKey
                                inspectedArtwork = nil
                                // A scene can contain a book, sign or costume bearing the
                                // title. That incidental text is not a title treatment.
                                if artworkURL == localized?.titlelessBackdropUrl {
                                    containsTitle = false; inspectedArtwork = key; return
                                }
                                let detected = await AppleHeroTitleDetector.containsTitle(in: image, titles: artworkTitles,
                                    size: geometry.size, key: "\(key):\(geometry.size.width):\(geometry.size.height)")
                                guard !Task.isCancelled, inspectionKey == key else { return }
                                // On recognition failure, only a verified textless image gets an overlay.
                                containsTitle = detected ?? (artworkURL != localized?.titlelessBackdropUrl)
                                inspectedArtwork = key
                            }
                    } else {
                        Rectangle().fill(AppleAccessTheme.surface)
                            .task(id: "\(artworkURL ?? "missing"):\(phase.error != nil)") {
                                guard phase.error != nil, let url = artworkURL else { return }
                                guard !Task.isCancelled, artworkURL == url else { return }
                                failedArtwork.insert(url)
                            }
                    }
                }
                .mask {
                    if cinematicDetail { AppleDetailArtworkFade(gradual: artworkScrollSpace != nil) }
                    else { Rectangle() }
                }
                #if os(iOS)
                .modifier(AppleHeroParallax(scrollSpace: artworkScrollSpace, motionEnabled: !reduceMotion))
                #endif
                if !cinematicDetail {
                    LinearGradient(colors: [.clear, .black.opacity(0.92)], startPoint: .center, endPoint: .bottom)
                }
                if carouselItem == nil {
                    heroCaption(showTitle: cinematicDetail || phase.image == nil || artworkURL == localized?.titlelessBackdropUrl || inspectedArtwork != inspectionKey || !containsTitle)
                        .frame(maxWidth: cinematicDetail ? .infinity : nil, alignment: cinematicDetail ? .center : .leading)
                }
            }
        }
    }

    private func heroCaption(showTitle: Bool) -> some View {
        VStack(alignment: cinematicDetail ? .center : .leading, spacing: compact ? 8 : 12) {
                if !genres.isEmpty {
                    Text(genres.map { appleLocalizedString($0, language: preferences.state.appLanguage.code) }.joined(separator: " · "))
                        .font(AppleTypography.caption).foregroundStyle(AppleAccessTheme.accent).lineLimit(1)
                }
                if showTitle {
                    AppleMediaTitle(title: title, logoURL: logo, maximumWidth: compact ? 180 : 260,
                        mediaID: mediaID, mediaType: mediaType, compact: compact,
                        catalogueItem: carouselItem)
                        .multilineTextAlignment(cinematicDetail ? .center : .leading)
                }
                HStack(spacing: 10) {
                    if let year { Text(String(year)).font(AppleTypography.subheadline).foregroundStyle(AppleAccessTheme.muted) }
                    if !shownRatings.isEmpty { AppleRatingRow(values: shownRatings, compact: true) }
                }
                // A nil overview explicitly opts out, including on detail artwork.
                if !compact, overview != nil, let overview = localized?.overview?.nonEmpty ?? overview, !overview.isEmpty {
                    Text(overview).font(AppleTypography.caption).foregroundStyle(AppleAccessTheme.muted).lineLimit(2)
                        .accessibilityIdentifier("media.hero.overview")
                }
        }.padding(20)
    }
}

#if os(iOS)
private struct AppleHeroParallax: ViewModifier {
    let scrollSpace: String?
    let motionEnabled: Bool

    @ViewBuilder
    func body(content: Content) -> some View {
        if let scrollSpace {
            content.visualEffect { effect, geometry in
                let position: CGFloat = geometry.frame(in: .named(scrollSpace)).minY
                let distance: CGFloat = max(0, -position)
                let height: CGFloat = max(geometry.size.height, 1)
                let relativeOffset: CGFloat = distance / height
                let fadeProgress: Double = min(max((Double(relativeOffset) - 0.15) / 0.85, 0), 1)
                let fade: Double = fadeProgress * fadeProgress * (3 - 2 * fadeProgress)
                let artOffset: CGFloat = motionEnabled ? min(distance, height) * 0.60 : 0
                return effect.offset(y: artOffset).opacity(1 - fade)
            }
        } else {
            content
        }
    }
}
#endif

/// Inspect the actual image rather than assuming every poster contains a title.
/// Vision runs on-device, off the main actor; results are shared across visible heroes.
@MainActor private enum AppleHeroTitleDetector {
    private static let cache = NSCache<NSString, NSNumber>()

    static func containsTitle(in image: Image, titles: [String], size: CGSize, key: String) async -> Bool? {
        if let cached = cache.object(forKey: key as NSString) { return cached.boolValue }
        guard size.width > 0, size.height > 0 else { return nil }
        // A phone crop can cut a word in half (for example "SPIDER-M…").
        // Inspect the complete source artwork so its existing title still counts.
        let renderer = ImageRenderer(content: image.resizable().scaledToFit()
            .frame(width: 1280, height: 1280))
        guard let bitmap = renderer.cgImage else { return nil }
        let result: Bool? = await Task.detached(priority: .utility) {
            let request = VNRecognizeTextRequest()
            request.recognitionLevel = .accurate
            request.usesLanguageCorrection = false
            request.automaticallyDetectsLanguage = true
            request.minimumTextHeight = 0.015
            do {
                try VNImageRequestHandler(cgImage: bitmap).perform([request])
                let lines = (request.results ?? []).compactMap { $0.topCandidates(1).first?.string }
                return AppleArtworkTitleMatcher.containsTitle(titles, in: lines)
            } catch { return nil }
        }.value
        if let result {
            cache.countLimit = 100
            cache.setObject(NSNumber(value: result), forKey: key as NSString)
        }
        return result
    }
}

enum AppleArtworkTitleMatcher {
    private static func normalized(_ value: String) -> String {
        let lookalikes: [Character: Character] = ["а": "a", "в": "b", "с": "c", "е": "e", "н": "h", "к": "k", "м": "m", "о": "o", "р": "p", "т": "t", "х": "x", "у": "y"]
        return String(value.folding(options: [.diacriticInsensitive, .widthInsensitive], locale: Locale(identifier: "en_US_POSIX"))
            .lowercased().filter { $0.isLetter || $0.isNumber }.map { lookalikes[$0] ?? $0 })
    }

    /// Stylized logos can lose one letter (CARRIE → CARRE). Short names stay exact.
    private static func differsByAtMostOneLetter(_ first: String, _ second: String) -> Bool {
        guard first.count >= 5, second.count >= 4, abs(first.count - second.count) <= 1 else { return false }
        let a = Array(first), b = Array(second)
        var i = 0, j = 0, differences = 0
        while i < a.count && j < b.count {
            if a[i] == b[j] { i += 1; j += 1; continue }
            differences += 1
            if differences > 1 { return false }
            if a.count >= b.count { i += 1 }
            if b.count >= a.count { j += 1 }
        }
        return differences + (a.count - i) + (b.count - j) <= 1
    }

    static func containsTitle(_ titles: [String], in lines: [String]) -> Bool {
        let text = normalized(lines.joined(separator: " "))
        let tokens = Set(lines.flatMap { $0.split { !$0.isLetter && !$0.isNumber }.map { normalized(String($0)) } })
        return titles.contains { title in
            let primary = String(title.split(separator: ":", maxSplits: 1).first ?? Substring(title))
                .replacingOccurrences(of: "(?i)\\s+the\\s+(movie|series)\\s*$", with: "", options: .regularExpression)
            let name = normalized(primary)
            guard !name.isEmpty else { return false }
            if name.count < 4 { return tokens.contains(name) }
            if text.contains(name) { return true }
            let words = primary.split { !$0.isLetter && !$0.isNumber }.map { normalized(String($0)) }
                .filter { $0.count >= 3 && !["the", "and"].contains($0) }
            return !words.isEmpty && words.allSatisfy { word in
                text.contains(word) || tokens.contains { differsByAtMostOneLetter(word, $0) }
            }
        }
    }

    /// Unknown-language logos must match the complete title, including subtitles.
    /// Recognition failure is a text fallback, never permission to guess a language.
    static func matchesLogo(_ titles: [String], in lines: [String]) -> Bool {
        let text = normalized(lines.joined(separator: " "))
        guard !text.isEmpty else { return false }
        return titles.contains { title in
            let name = normalized(title)
            return !name.isEmpty && (text == name || differsByAtMostOneLetter(name, text))
        }
    }
}

@MainActor enum AppleLogoCandidateVerifier {
    private static let results = NSCache<NSString, NSNumber>()
    static func accepts(_ bitmap: AppleArtworkBitmap, titles: [String], key: String) async -> Bool {
        if let known = results.object(forKey: key as NSString) { return known.boolValue }
        guard AppleClearLogo.accepts(bitmap.image), !titles.isEmpty else { return false }
        let accepted = await Task.detached(priority: .utility) {
            let image = bitmap.image
            // White lettering needs a black background; dark lettering needs white.
            for background in [CGFloat(0), CGFloat(1)] {
                guard let context = CGContext(data: nil, width: image.width, height: image.height,
                    bitsPerComponent: 8, bytesPerRow: 0, space: CGColorSpaceCreateDeviceRGB(),
                    bitmapInfo: CGImageAlphaInfo.noneSkipLast.rawValue) else { continue }
                context.setFillColor(CGColor(gray: background, alpha: 1))
                context.fill(CGRect(x: 0, y: 0, width: image.width, height: image.height))
                context.draw(image, in: CGRect(x: 0, y: 0, width: image.width, height: image.height))
                guard let readable = context.makeImage() else { continue }
                let request = VNRecognizeTextRequest()
                request.recognitionLevel = .accurate; request.usesLanguageCorrection = false
                request.automaticallyDetectsLanguage = true; request.minimumTextHeight = 0.015
                do {
                    try VNImageRequestHandler(cgImage: readable).perform([request])
                    let observations = request.results ?? []
                    let lines = observations.compactMap { $0.topCandidates(1).first?.string }
                    if AppleArtworkTitleMatcher.matchesLogo(titles, in: lines) { return true }
                    // Some logos include tiny release dates below the title.
                    // They are not part of the title we are verifying.
                    let titleHeight = observations.map { $0.boundingBox.height }.max() ?? 0
                    let dominant = observations.filter { $0.boundingBox.height >= titleHeight * 0.45 }
                        .compactMap { $0.topCandidates(1).first?.string }
                    if AppleArtworkTitleMatcher.matchesLogo(titles, in: dominant) { return true }
                } catch { continue }
            }
            return false
        }.value
        guard !Task.isCancelled else { return false }
        results.countLimit = 128; results.setObject(NSNumber(value: accepted), forKey: key as NSString)
        return accepted
    }
}

struct AppleMediaTitle: View {
    let title: String
    let logoURL: String?
    var maximumWidth: CGFloat = 340
    var mediaID: String? = nil
    var mediaType = "movie"
    var compact = false
    var artworkHeight: CGFloat? = nil
    var catalogueItem: MediaItem? = nil
    @StateObject private var localization = AppleMediaLocalization()
    @ObservedObject private var preferences = ApplePreferencesStore.shared
    private var lookupKey: String { "\(mediaType):\(mediaID ?? ""):\(preferences.state.appLanguage.code)" }
    private var providedLogo: String? { logoURL?.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty == false ? logoURL : nil }
    private var localized: MediaItem? { localization.value(id: mediaID, type: mediaType, language: preferences.state.appLanguage.code) }
    private var shownTitle: String { localized?.title.nonEmpty ?? title }
    private var selectedLogo: String? { localized?.logoUrl?.nonEmpty ?? providedLogo }
    private enum CompactTitleArtwork {
        case logo(AppleArtworkBitmap)
        case text
    }
    @State private var compactArtwork: (key: String, artwork: CompactTitleArtwork)?
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @ScaledMetric(relativeTo: .title2) private var compactTitleHeight: CGFloat = 64
    private var compactArtworkKey: String {
        [AppleViewModels.shared.nativeFeatures().owner(), candidateKey, catalogueItem?.id ?? "",
         catalogueItem?.metadataSourceKey ?? "", selectedLogo ?? ""].joined(separator: "\n")
    }
    @State private var candidateBitmap: AppleArtworkBitmap?
    @State private var candidateOwner: String?
    private var candidates: [TitleLogoCandidate] {
        Array((localized?.logoCandidates ?? catalogueItem?.logoCandidates ?? []).prefix(2))
    }
    private var candidateKey: String { lookupKey + candidates.map { $0.url + $0.titles.joined(separator: "\n") }.joined(separator: "\n") }

    private func graphic(_ image: Image) -> some View {
        image.resizable().scaledToFit()
            .frame(maxWidth: maximumWidth, alignment: .leading)
            #if os(tvOS)
            .frame(height: artworkHeight ?? (compact ? 56 : 105), alignment: .leading)
            #else
            .frame(height: compact ? 54 : 78, alignment: .leading)
            #endif
            .accessibilityLabel(shownTitle)
            .accessibilityIdentifier("media.title.artwork")
    }
    @ViewBuilder private var candidateOrText: some View {
        if candidateOwner == candidateKey, let candidateBitmap {
            graphic(Image(decorative: candidateBitmap.image, scale: 1))
        } else { text.accessibilityIdentifier("media.title.text") }
    }

    private var compactTitle: some View {
        let artwork = compactArtwork.flatMap { $0.key == compactArtworkKey ? $0.artwork : nil }
        return Group {
            switch artwork {
            case .logo(let bitmap):
                graphic(Image(decorative: bitmap.image, scale: 1)).transition(.opacity)
            case .text:
                text.accessibilityIdentifier("media.title.text").transition(.opacity)
            case nil:
                Color.clear.frame(width: 1).accessibilityHidden(true)
            }
        }
        .frame(height: max(max(64, compactTitleHeight), artworkHeight ?? 0), alignment: .bottomLeading)
        .animation(reduceMotion ? nil : .easeOut(duration: 0.18), value: artwork != nil)
    }

    private var text: some View {
        Text(shownTitle)
            #if os(tvOS)
            .font(.system(size: 48, weight: .semibold))
            #else
            .font((compact ? Font.title2 : .largeTitle).weight(.semibold))
            #endif
            .foregroundStyle(AppleAccessTheme.text).lineLimit(compact ? 2 : 3)
            .fixedSize(horizontal: false, vertical: true)
    }

    var body: some View {
        Group {
            if compact {
                compactTitle
            } else if let selectedLogo, let url = URL(string: selectedLogo) {
                AppleCachedImage(url: AppleClearLogo.url(url), requiresClearLogo: true) { phase in
                    if let image = phase.image { graphic(image) }
                    else { candidateOrText }
                }
            } else { candidateOrText }
        }.task(id: lookupKey) {
            await localization.load(id: mediaID, type: mediaType, language: preferences.state.appLanguage.code)
        }.task(id: compact ? nil : candidateKey) {
            guard !compact else { return }
            let key = candidateKey
            candidateBitmap = nil; candidateOwner = nil
            guard selectedLogo == nil, let bitmap = await verifiedCandidate(),
                  !Task.isCancelled, key == candidateKey else { return }
            candidateBitmap = bitmap
            candidateOwner = key
        }.task(id: compact ? compactArtworkKey : nil) {
            guard compact else { return }
            let key = compactArtworkKey
            guard compactArtwork?.key != key else { return }
            let artwork = await resolveCompactArtwork()
            guard !Task.isCancelled, key == compactArtworkKey else { return }
            compactArtwork = (key, artwork)
        }
    }

    private func verifiedCandidate() async -> AppleArtworkBitmap? {
        for candidate in candidates {
            if Task.isCancelled { return nil }
            guard let source = URL(string: candidate.url), source.host == "api.torve.app",
                  source.path.hasPrefix("/apple-metadata/v1/images/") else { continue }
            let url = AppleClearLogo.url(source)
            guard let bitmap = try? await AppleArtworkCache.shared.image(for: url), !Task.isCancelled else { continue }
            if await AppleLogoCandidateVerifier.accepts(bitmap, titles: candidate.titles,
                key: url.absoluteString + candidate.titles.joined(separator: "\n")) { return bitmap }
        }
        return nil
    }

    private func resolveCompactArtwork() async -> CompactTitleArtwork {
        let supplied = selectedLogo
        if let supplied, let bitmap = await clearBitmap(supplied) { return .logo(bitmap) }
        if !Task.isCancelled, let catalogueItem, catalogueItem.catalogueNotice == nil,
           ExtensionRuntimePolicy.shared.userMetadataOnly {
            let codec = AppleCatalogueDetail.shared
            let language = preferences.state.appLanguage.code
            if let resolved = try? await AppleViewModels.shared.nativeFeatures()
                .catalogueDetail(seedJSON: codec.encode(item: catalogueItem), language: language),
               !Task.isCancelled, let logo = codec.decode(value: resolved).logoUrl?.nonEmpty,
               logo != supplied, let bitmap = await clearBitmap(logo) { return .logo(bitmap) }
        }
        if let bitmap = await verifiedCandidate() { return .logo(bitmap) }
        return .text
    }

    private func clearBitmap(_ address: String) async -> AppleArtworkBitmap? {
        guard let source = URL(string: address),
              let bitmap = try? await AppleArtworkCache.shared.image(for: AppleClearLogo.url(source)),
              AppleClearLogo.accepts(bitmap.image) else { return nil }
        return bitmap
    }
}

/// A release year belongs to the artwork, separate from descriptive subtitles.
struct ApplePosterMetadata {
    let year: Int?
    let subtitle: String
    init(year: Int? = nil, subtitle: String = "") {
        let parts = subtitle.components(separatedBy: " · ")
        let first = parts.first ?? ""
        let embeddedYear = first.count == 4 ? Int(first).flatMap { (1800...2999).contains($0) ? $0 : nil } : nil
        self.year = year ?? embeddedYear
        self.subtitle = embeddedYear == nil ? subtitle : parts.dropFirst().joined(separator: " · ")
    }
}

struct ApplePosterYearBadge: View {
    let year: Int?
    #if os(tvOS)
    private let fontSize: CGFloat = 18
    private let inset: CGFloat = 10
    #else
    private let fontSize: CGFloat = 12
    private let inset: CGFloat = 6
    #endif
    var body: some View {
        if let year {
            Text(String(year)).font(.system(size: fontSize, weight: .semibold)).monospacedDigit()
                .foregroundStyle(.white).padding(.horizontal, inset - 1).padding(.vertical, inset / 2)
                .background(.black.opacity(0.78), in: RoundedRectangle(cornerRadius: 7))
                .overlay(RoundedRectangle(cornerRadius: 7).strokeBorder(.white.opacity(0.15), lineWidth: 1))
                .padding(inset).accessibilityLabel("Released \(year)").allowsHitTesting(false)
        }
    }
}

/// The artwork is the focus target; titles remain on the page, outside the focus surface.
struct AppleMediaCard: View {
    @StateObject private var localization = AppleMediaLocalization()
    let title: String
    var subtitle = ""
    let artwork: String?
    var releaseYear: Int? = nil
    var progress: Double = 0
    var width: CGFloat = 220
    var gridWidth: CGFloat? = nil
    var captionSpacing: CGFloat = 12
    var landscape = false
    var ratings: [AppleRatingValue] = []
    var watched = false
    var fallbackArtwork: [String] = []
    var mediaID: String? = nil
    var mediaType = "movie"
    var presetID: String? = nil
    @ObservedObject private var preferences = ApplePreferencesStore.shared
    @ScaledMetric(relativeTo: .subheadline) private var titleHeight: CGFloat = 42
    #if os(tvOS)
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    var focusBinding: FocusState<String?>.Binding? = nil
    var focusID: String? = nil
    var focusScaleLimit: CGFloat = 1.12
    var move: ((MoveCommandDirection) -> Void)? = nil
    // Keep the enlarged focus surface clear of the title without moving the row on focus.
    private var focusOverflow: CGFloat {
        guard style.hover.enabled && !reduceMotion else { return 0 }
        let scale = min(focusScaleLimit, max(1, CGFloat(style.hover.scalePercent) / 100))
        return ceil(imageHeight * (scale - 1) / 2) + 2
    }
    #endif
    let action: () -> Void

    private var posterMetadata: ApplePosterMetadata { ApplePosterMetadata(year: releaseYear, subtitle: subtitle) }
    private var shownSubtitle: String {
        return posterMetadata.subtitle
    }
    private var style: CardStyle { preferences.style(presetID: presetID) }
    private var isLandscape: Bool { landscape || style.size.orientation == .landscape }
    private var resolvedWidth: CGFloat { gridWidth ?? (landscape ? width : max(120, width * preferences.width(presetID: presetID) / 140)) }
    private var imageHeight: CGFloat { resolvedWidth / (landscape ? 16 / 9 : preferences.aspect(presetID: presetID)) }
    private var shownRatings: [AppleRatingValue] {
        let resolved = localized.map { preferences.ratings($0, style: style) } ?? []
        let values = resolved + ratings.filter { supplied in !resolved.contains { $0.provider == supplied.provider } }
        return preferences.visibleRatings(values, landscape: isLandscape, style: style)
    }
    private func alignment(_ position: CardOverlayPosition) -> Alignment {
        switch position { case .topRight: return .topTrailing; case .bottomLeft: return .bottomLeading; case .bottomRight: return .bottomTrailing; default: return .topLeading }
    }
    private var metadataPositions: [CardOverlayPosition] { [.topLeft, .topRight, .bottomLeft, .bottomRight] }
    private var overlayTitleInset: CGFloat {
        let bottomYear = style.appearance.showYear && [.bottomLeft, .bottomRight].contains(style.appearance.yearPosition)
        let bottomRating = style.ratingPrefs.pillPosition == .inside && !shownRatings.isEmpty && [.bottomLeft, .bottomRight].contains(style.appearance.ratingPosition)
        return bottomYear && bottomRating && style.appearance.yearPosition == style.appearance.ratingPosition ? 92 : bottomYear || bottomRating ? 52 : 12
    }
    private var ratingRow: some View {
        ViewThatFits(in: .horizontal) {
            AppleRatingRow(values: shownRatings, compact: true)
            AppleRatingRow(values: Array(shownRatings.prefix(1)), compact: true)
            Color.clear.frame(width: 0, height: 0)
        }
    }
    private var localized: MediaItem? { localization.value(id: mediaID, type: mediaType, language: preferences.state.appLanguage.code) }
    private var shownTitle: String { localized?.title.nonEmpty ?? title }
    private var titleText: some View {
        Text(shownTitle)
            #if os(tvOS)
            .font(AppleTypography.caption.weight(.semibold))
            #else
            .font(AppleTypography.subheadline.weight(.semibold))
            #endif
            .lineLimit(isLandscape ? 1 : 2).fixedSize(horizontal: false, vertical: true)
            .frame(maxWidth: .infinity, alignment: .leading)
    }

    private var image: some View {
        ZStack(alignment: .bottom) {
            AppleMediaArtwork(candidates: [artwork].compactMap { $0 } + fallbackArtwork,
                mediaID: mediaID, mediaType: mediaType, landscape: isLandscape)
            .frame(width: resolvedWidth, height: imageHeight).clipped()
            if style.appearance.showBottomGradient {
                LinearGradient(colors: [.clear, .black.opacity(0.6)], startPoint: .center, endPoint: .bottom)
            }
            if style.appearance.titlePosition == .overlayBottom {
                titleText.foregroundStyle(.white).padding(.horizontal, 12).padding(.bottom, overlayTitleInset)
                    .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .bottomLeading)
            }
            ForEach(metadataPositions, id: \.name) { position in
                VStack(alignment: position == .topRight || position == .bottomRight ? .trailing : .leading, spacing: 0) {
                    if style.appearance.showYear && style.appearance.yearPosition == position { ApplePosterYearBadge(year: posterMetadata.year) }
                    if style.ratingPrefs.pillPosition == .inside && style.appearance.ratingPosition == position && !shownRatings.isEmpty { ratingRow.padding(10) }
                }.frame(maxWidth: .infinity, maxHeight: .infinity, alignment: alignment(position))
            }
            WatchedOverlay(watchState: WatchState(isStarted: watched || progress > 0, isCompleted: watched,
                progressPercent: Float(min(1, max(0, progress))), rewatchCount: 0), prefs: style.watched,
                cornerRadius: CGFloat(style.appearance.cornerRadiusDp))
            if style.appearance.showBorder {
                RoundedRectangle(cornerRadius: CGFloat(style.appearance.cornerRadiusDp)).strokeBorder(AppleAccessTheme.border, lineWidth: 1)
            }
        }.frame(width: resolvedWidth, height: imageHeight)
            .clipShape(RoundedRectangle(cornerRadius: CGFloat(style.appearance.cornerRadiusDp)))
            #if os(iOS)
            .overlay(alignment: .bottomTrailing) {
                if mediaType == "movie" || mediaType == "tv" || mediaType == "series" {
                    AppleOfflinePosterBadge(mediaID: mediaID, type: mediaType == "movie" ? .movie : .series)
                }
            }
            #endif
            .shadow(color: .black.opacity(0.18), radius: CGFloat(style.appearance.cardElevationDp))
    }

    @ViewBuilder private var artworkButton: some View {
        #if os(tvOS)
        if let focusBinding, let focusID {
            Button(action: action) { image }.buttonStyle(TVMediaFocusStyle(style: style, maximumScale: focusScaleLimit))
                .focused(focusBinding, equals: focusID).accessibilityIdentifier("media.card.\(focusID)")
                .accessibilityLabel(subtitle.isEmpty ? shownTitle : "\(shownTitle), \(subtitle)")
                .modifier(AppleTVCardMove(action: move))
        } else {
            Button(action: action) { image }.buttonStyle(TVMediaFocusStyle(style: style, maximumScale: focusScaleLimit))
                .accessibilityLabel(subtitle.isEmpty ? shownTitle : "\(shownTitle), \(subtitle)")
        }
        #else
        Button(action: action) { image }.buttonStyle(.plain)
            .accessibilityLabel(subtitle.isEmpty ? shownTitle : "\(shownTitle), \(subtitle)")
        #endif
    }

    var body: some View {
        VStack(alignment: .leading, spacing: captionSpacing) {
            artworkButton
                #if os(tvOS)
                .padding(.vertical, focusOverflow)
                #endif
            if style.appearance.titlePosition == .below {
                HStack(alignment: .top, spacing: 12) {
                    titleText.foregroundStyle(AppleAccessTheme.text)
                    if isLandscape && style.ratingPrefs.pillPosition == .outside && !shownRatings.isEmpty { ratingRow }
                }
                #if os(tvOS)
                .frame(minHeight: isLandscape ? 32 : 60, alignment: .topLeading)
                #else
                .frame(minHeight: isLandscape ? titleHeight / 2 : titleHeight, alignment: .topLeading)
                #endif
            }
            if style.ratingPrefs.pillPosition == .outside && !shownRatings.isEmpty && (!isLandscape || style.appearance.titlePosition != .below) { ratingRow }
            if style.appearance.showYear && style.appearance.yearPosition == .below, let year = posterMetadata.year {
                Text(String(year)).font(AppleAccessTheme.noteFont).foregroundStyle(AppleAccessTheme.muted)
            }
            if !shownSubtitle.isEmpty {
                Text(shownSubtitle).font(AppleAccessTheme.noteFont)
                    .foregroundStyle(AppleAccessTheme.muted).lineLimit(1)
            }
        }.frame(width: resolvedWidth, alignment: .leading)
            .task(id: AppleMediaLocalization.key(mediaID, mediaType, preferences.state.appLanguage.code)) {
                await localization.load(id: mediaID, type: mediaType, language: preferences.state.appLanguage.code)
            }
            .onReceive(NotificationCenter.default.publisher(for: AppleArtworkCache.retryNotification)) { _ in
                Task { await localization.load(id: mediaID, type: mediaType, language: preferences.state.appLanguage.code) }
            }
    }
}

/// Try episode/show artwork in order and resolve missing public metadata once.
struct AppleMediaArtwork: View {
    @StateObject private var localization = AppleMediaLocalization()
    @ObservedObject private var preferences = ApplePreferencesStore.shared
    let candidates: [String]
    let mediaID: String?
    let mediaType: String
    let landscape: Bool
    var preferSuppliedArtwork = false
    @State private var failed = Set<String>()
    @State private var retried = Set<String>()
    @State private var loadAttempt = 0
    @State private var resolved: [String] = []
    @State private var resolvedKey: String?
    @State private var galleryKey: String?
    @State private var preparedPreferred: String?
    private var lookupKey: String {
        AppleMediaLocalization.key(mediaID, mediaType, preferences.state.appLanguage.code) +
            ":\(preferences.state.tmdbCatalogueEnabled)"
    }
    private var localized: MediaItem? { localization.value(id: mediaID, type: mediaType, language: preferences.state.appLanguage.code) }
    private var preferredArtwork: String? {
        // Episode stills contain no title typography; keep their episode identity.
        if landscape && (preferSuppliedArtwork || candidates.first?.contains("/w300/") == true) { return candidates.first }
        return landscape ? localized?.backdropUrl : localized?.posterUrl
    }
    private var urls: [String] {
        let localized = [preferredArtwork].compactMap { $0 }
        let keepSupplied = preferSuppliedArtwork && (landscape || preferences.state.appLanguage.code == "en")
        let ordered = keepSupplied ? candidates + localized : localized + candidates
        return (ordered + (resolvedKey == lookupKey ? resolved : [])).map { $0.trimmingCharacters(in: .whitespacesAndNewlines) }
            .filter { !$0.isEmpty && !failed.contains($0) && URL(string: $0).map(AppleArtworkCache.permits) == true }
    }
    private var next: String? {
        let episodeArtwork = preferSuppliedArtwork || (landscape && candidates.first?.contains("/w300/") == true)
        let identity = mediaType == "person" ? candidates.first ?? mediaID ?? "" : episodeArtwork ? candidates.first ?? mediaID ?? "" : mediaID ?? candidates.first ?? ""
        // Read the completed preparation state so a background download can
        // repaint this card without waiting for another catalogue update.
        let preferredReady = preparedPreferred == preferredArtwork && preferredArtwork.flatMap(URL.init(string:)).map {
            AppleArtworkCache.memory.image(for: $0, maxPixelSize: landscape ? 1600 : AppleArtworkRequest.posterPixels) != nil ||
                (!landscape && AppleArtworkCache.memory.image(for: $0, maxPixelSize: 128) != nil)
        } ?? false
        // A new lazy card may have a decoded catalogue fallback while its
        // newly resolved language poster is still downloading. Use that real
        // cached image for its first frame, then promote the localized one.
        let readyFallback = preferredReady ? nil : urls.first { address in
            guard let url = URL(string: address) else { return false }
            return AppleArtworkCache.memory.image(for: url, maxPixelSize: landscape ? 1600 : AppleArtworkRequest.posterPixels) != nil ||
                AppleArtworkCache.memory.image(for: url, maxPixelSize: 128) != nil
        }
        return AppleStableArtwork.choose(key: "card:\(preferences.state.personalDataUserId):\(mediaType):\(identity):\(landscape):\(preferences.state.appLanguage.code)",
            candidates: urls, rejected: failed,
            preferred: preferSuppliedArtwork && landscape ? nil : (preferredReady ? preferredArtwork : readyFallback), retainPrevious: mediaType != "person")
    }
    var body: some View {
        AppleCachedImage(url: next.flatMap(URL.init(string:)), maxPixelSize: landscape ? 1600 : AppleArtworkRequest.posterPixels) { phase in
            if case .success(let image) = phase {
                image.resizable().scaledToFill().accessibilityIdentifier("media.card.artwork")
                    #if DEBUG
                    .accessibilityIdentifier("media.artwork.\(mediaID ?? "unknown")")
                    .accessibilityValue(next ?? "")
                    #endif
            }
            else {
                Rectangle().fill(AppleAccessTheme.surface)
                    .overlay(Image(systemName: landscape ? "play.rectangle" : "film").font(AppleTypography.largeTitle).foregroundStyle(AppleAccessTheme.muted))
                    .task(id: "\(next ?? "missing"):\(phase.error != nil)") {
                        guard case .failure = phase, let next else { return }
                        // Shared retries are exhausted. Try another real image;
                        // foreground/refresh clears these failures and retries the original.
                        if let error = phase.error as? AppleArtworkHTTPError, error.transient {
                            failed.insert(next); return
                        }
                        // A cancelled shelf request or a transient image response gets one
                        // retry before advancing to the next real artwork candidate.
                        if retried.insert(next).inserted {
                            do { try await Task.sleep(for: .milliseconds(400)) } catch { return }
                            loadAttempt += 1
                            return
                        }
                        failed.insert(next)
                    }
            }
        }.id(loadAttempt)
        .task(id: preferredArtwork) {
            guard let value = preferredArtwork, let url = URL(string: value), value != next else { return }
            // Keep the current real image visible until its localized replacement
            // has downloaded and decoded. Never flash an empty card during promotion.
            if (try? await AppleArtworkCache.shared.image(for: url, maxPixelSize: landscape ? 1600 : AppleArtworkRequest.posterPixels)) != nil,
               !Task.isCancelled { preparedPreferred = value }
        }
        .task(id: AppleMediaLocalization.key(mediaID, mediaType, preferences.state.appLanguage.code) + ":\(loadAttempt)") {
            guard !preferSuppliedArtwork || preferences.state.appLanguage.code != "en" || candidates.isEmpty || loadAttempt > 0 || !failed.isEmpty else { return }
            await localization.load(id: mediaID, type: mediaType, language: preferences.state.appLanguage.code)
        }
        .task(id: "\(lookupKey):\(next == nil)") {
            guard next == nil, galleryKey != lookupKey, let mediaID else { return }
            let key = lookupKey
            if resolvedKey != key {
                let item = await AppleMediaLocalization.presentation(id: mediaID, type: mediaType, language: preferences.state.appLanguage.code)
                guard !Task.isCancelled, key == lookupKey else { return }
                let selected = (landscape ? [item?.backdropUrl,item?.posterUrl] : [item?.posterUrl,item?.backdropUrl])
                    .compactMap { $0 }.filter { URL(string: $0).map(AppleArtworkCache.permits) == true }
                if !selected.isEmpty { resolved = selected; resolvedKey = key; return }
            }
            for attempt in 0..<2 {
                do {
                    let result = try await AppleViewModels.shared.nativeFeatures().mediaArtwork(mediaId: mediaID, type: mediaType, landscape: landscape, language: preferences.state.appLanguage.code)
                    guard !Task.isCancelled, key == lookupKey else { return }
                    resolved = result; resolvedKey = key; galleryKey = key; return
                } catch {
                    guard !Task.isCancelled, attempt == 0 else { return }
                    do { try await Task.sleep(for: .seconds(2)) } catch { return }
                }
            }
        }
        .onReceive(NotificationCenter.default.publisher(for: AppleArtworkCache.retryNotification)) { _ in
            retried.removeAll()
            galleryKey = nil
            if !failed.isEmpty || resolved.isEmpty {
                failed.removeAll()
                if resolved.isEmpty { resolvedKey = nil }
                loadAttempt += 1
            }
        }
        .onChange(of: localization.revision) { _, _ in
            // A newly completed detail may repair an earlier empty gallery or
            // failed poster. Keep unaffected cards and in-flight images intact.
            if !failed.isEmpty || (resolved.isEmpty && galleryKey == lookupKey) {
                failed.removeAll(); retried.removeAll(); galleryKey = nil
                resolvedKey = nil; loadAttempt += 1
            }
        }
    }
}

#if os(tvOS)
private struct TVMediaFocusStyle: ButtonStyle {
    let style: CardStyle
    var maximumScale: CGFloat = 1.12
    @Environment(\.isFocused) private var focused
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    func makeBody(configuration: Configuration) -> some View {
        configuration.label
            .overlay(RoundedRectangle(cornerRadius: CGFloat(style.appearance.cornerRadiusDp)).strokeBorder(focused ? AppleAccessTheme.accent : .clear, lineWidth: 3))
            .shadow(color: .black.opacity(focused && style.hover.elevationOnHover ? 0.4 : 0), radius: 20, y: 8)
            .scaleEffect(focused && style.hover.enabled && !reduceMotion ? min(maximumScale, max(1, CGFloat(style.hover.scalePercent) / 100)) : 1)
            .animation(reduceMotion ? nil : .easeOut(duration: Double(max(0, style.hover.animationDurationMs)) / 1000), value: focused)
            .focusEffectDisabled()
    }
}
#endif

#if os(tvOS)
private struct AppleTVCardMove: ViewModifier {
    var action: ((MoveCommandDirection) -> Void)?
    @ViewBuilder func body(content: Content) -> some View {
        if let action { content.onMoveCommand(perform: action) } else { content }
    }
}
#endif

/// Merge only ratings actually supplied for this title. Keep previously resolved providers.
@MainActor enum AppleHeroBadges {
    static func merge(_ item: MediaItem, _ seed: MediaItem, retaining: [AppleRatingValue] = []) -> [AppleRatingValue] {
        let prefs = ApplePreferencesStore.shared
        let providers = ["IMDB", "ROTTEN_TOMATOES"]
        let enabled = prefs.state.ratingPrefs.enabledProviders.map { $0.name }
        let values = prefs.ratings(item, detail: true) + retaining + prefs.ratings(seed, detail: true)
        let badges = providers.compactMap { key in
            values.first { $0.provider == key && (enabled.contains(key) || key == "ROTTEN_TOMATOES") }
        }
        return badges.isEmpty ? Array(prefs.ratings(item).prefix(2)) : badges
    }
}

/// A measured, non-interactive reading window. No timer for short summaries.
struct AppleScrollingSynopsis: View {
    let text: String
    var lines: Int = 4
    var font: Font = AppleTypography.body
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Environment(\.accessibilityVoiceOverEnabled) private var voiceOver
    @Environment(\.scenePhase) private var phase
    @State private var offset: CGFloat = 0

    var body: some View {
        let label = Text(verbatim: text).font(font).multilineTextAlignment(.leading)
        label.lineLimit(lines).fixedSize(horizontal: false, vertical: true).hidden()
            .frame(maxWidth: .infinity, alignment: .leading)
            .overlay {
                GeometryReader { window in
                    label.lineLimit(nil).fixedSize(horizontal: false, vertical: true)
                        .frame(width: window.size.width, alignment: .leading)
                        .background {
                            GeometryReader { full in
                                let distance = max(0, full.size.height - window.size.height)
                                let animate = distance > 1 && !reduceMotion && !voiceOver && phase == .active
                                Color.clear.task(id: animate ? distance : 0) {
                                    var reset = Transaction()
                                    reset.disablesAnimations = true
                                    withTransaction(reset) { offset = 0 }
                                    guard animate else { return }
                                    do {
                                        while !Task.isCancelled {
                                            try await Task.sleep(for: .seconds(2))
                                            let duration = max(2.4, Double(distance) / 18)
                                            withAnimation(.linear(duration: duration)) { offset = -distance }
                                            try await Task.sleep(for: .seconds(duration + 2.5))
                                            withAnimation(.easeInOut(duration: 0.6)) { offset = 0 }
                                        }
                                    } catch { return }
                                }
                            }
                        }
                        .offset(y: offset)
                }.clipped()
            }.foregroundStyle(.white.opacity(0.91)).allowsHitTesting(false)
            .accessibilityElement(children: .ignore).accessibilityLabel(Text(verbatim: text)).id(text)
    }
}
