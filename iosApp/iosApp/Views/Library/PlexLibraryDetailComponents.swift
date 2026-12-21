import SwiftUI
import UIKit
import Vision
import shared

struct ServerDetailHero: View {
    var entry: PlexLibraryEntry? = nil
    let media: MediaItem?
    let logo: PlexLibraryArtwork?
    let scope: String
    let height: CGFloat
    let scrollSpace: String
    var separatedTitle = false
    var onPalette: (AppleDetailArtworkPalette?) -> Void
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @State private var inspection: (key: String, result: ServerArtworkTitleInspection)?
    @State private var viewport: CGSize = .zero
    @State private var inspectionRevision = UUID()
    private var publicArtwork: String? { media?.titlelessBackdropUrl ?? media?.backdropUrl ?? media?.posterUrl }
    private var source: PlexLibraryArtwork? { entry?.backdrop ?? entry?.poster }
    private var identity: String { entry?.id ?? media?.id ?? "" }
    private var title: String { entry?.title ?? media?.title ?? "" }
    private var key: String { scope + "|" + identity + "|" + (source?.url ?? publicArtwork ?? "") }
    private var artworkHasTitle: Bool? {
        guard let inspection, inspection.key == key else { return nil }
        return inspection.result.containsTitle(title, visibleIn: viewport)
    }

    var body: some View {
        ZStack(alignment: .bottom) {
            ServerLibraryArtworkView(artwork: source, scope: scope, publicURL: publicArtwork,
                fallback: entry?.poster, identity: identity, onImage: inspect)
                .visualEffect { effect, geometry in
                    let position = geometry.frame(in: .named(scrollSpace)).minY
                    let distance = min(max(-position, 0), height)
                    let pull = reduceMotion ? 0 : max(0, position)
                    let phase = min(1, distance / max(1, height * 0.88))
                    let fade = phase * phase * (3 - 2 * phase)
                    return effect.scaleEffect(1 + pull / max(height, 1), anchor: .top)
                        .offset(y: reduceMotion ? 0 : distance * 0.38 - pull)
                        .opacity(reduceMotion ? 1 : 1 - Double(fade))
                }
                // Keep the mask anchored to the page as the image moves. Transparent
                // stops expose the same artwork palette or personal background as the facts.
                .mask {
                    LinearGradient(stops: [
                        .init(color: .black, location: separatedTitle ? 0.28 : 0.36),
                        .init(color: .black.opacity(0.97), location: separatedTitle ? 0.40 : 0.48),
                        .init(color: .black.opacity(0.87), location: separatedTitle ? 0.51 : 0.58),
                        .init(color: .black.opacity(0.67), location: separatedTitle ? 0.61 : 0.67),
                        .init(color: .black.opacity(0.42), location: separatedTitle ? 0.72 : 0.76),
                        .init(color: .black.opacity(0.19), location: 0.85),
                        .init(color: .black.opacity(0.045), location: 0.93),
                        .init(color: .black.opacity(0.008), location: 0.97),
                        .init(color: .clear, location: 1)
                    ], startPoint: .top, endPoint: .bottom)
                }
            if !separatedTitle { VStack(spacing: 10) {
                if artworkHasTitle != true {
                    if let logo {
                        ServerLibraryArtworkView(artwork: logo, scope: scope, fit: true)
                            .frame(maxWidth: 480).frame(height: 95)
                    } else {
                        AppleMediaTitle(title: title, logoURL: media?.logoUrl, maximumWidth: 480,
                            mediaID: media?.tmdbId?.stringValue ?? media?.imdbId, mediaType: media?.type == .series ? "tv" : "movie",
                            catalogueItem: media)
                    }
                }
                if let quality = entry?.quality {
                    Text(quality).font(.caption2.weight(.bold)).foregroundStyle(.white)
                        .padding(.horizontal, 7).padding(.vertical, 4)
                        .background(.black.opacity(0.55), in: RoundedRectangle(cornerRadius: 5))
                }
            }
            .padding(.horizontal, 24).padding(.bottom, 16)
            .visualEffect { caption, geometry in
                let bottom = geometry.frame(in: .named(scrollSpace)).maxY
                let visible = min(1, max(0, (bottom - 58) / 100))
                return caption.opacity(reduceMotion ? 1 : Double(visible * visible * (3 - 2 * visible)))
            }
            }
        }
        .frame(height: height).clipped()
        .onGeometryChange(for: CGSize.self) { $0.size } action: { viewport = $0 }
        .accessibilityElement(children: .ignore).accessibilityLabel(title).accessibilityAddTraits(.isHeader)
        .accessibilityIdentifier("library.server.artworkTitle").accessibilityHidden(separatedTitle)
    }

    private func inspect(_ image: UIImage?) {
        let revision = UUID(); inspectionRevision = revision
        let requestKey = key
        guard let image, let cgImage = image.cgImage else { inspection = nil; return }
        Task {
            let result = separatedTitle ? nil : await ServerArtworkTitleInspection.read(cgImage)
            let colors = await AppleDetailArtworkPalette.load(from: cgImage)
            guard requestKey == key, revision == inspectionRevision else { return }
            inspection = result.map { (requestKey, $0) }
            withAnimation(reduceMotion ? nil : .easeInOut(duration: 0.32)) { onPalette(colors) }
        }
    }
}

private struct ServerArtworkTitleInspection: Sendable {
    let imageSize: CGSize
    let lines: [(CGRect, String)]

    // A word in the side crop of a wide backdrop must not suppress the readable title.
    func containsTitle(_ title: String, visibleIn viewport: CGSize) -> Bool {
        guard viewport.width > 0, viewport.height > 0 else { return false }
        let scale = max(viewport.width / imageSize.width, viewport.height / imageSize.height)
        let w = viewport.width / (imageSize.width * scale)
        let h = viewport.height / (imageSize.height * scale)
        let visible = CGRect(x: (1 - w) / 2, y: (1 - h) / 2, width: w, height: h)
        let readable = lines.compactMap { bounds, text in visible.contains(bounds) ? text : nil }
        return AppleArtworkTitleMatcher.containsTitle([title], in: readable)
    }

    static func read(_ image: CGImage) async -> Self? {
        await Task.detached(priority: .utility) { () -> Self? in
            let request = VNRecognizeTextRequest()
            request.recognitionLevel = .accurate
            request.automaticallyDetectsLanguage = true
            request.usesLanguageCorrection = false
            do {
                try VNImageRequestHandler(cgImage: image).perform([request])
                let lines = (request.results ?? []).compactMap { observation in
                    observation.topCandidates(1).first.map { (observation.boundingBox, $0.string) }
                }
                return Self(imageSize: CGSize(width: image.width, height: image.height), lines: lines)
            } catch { return nil }
        }.value
    }
}

struct ServerDetailActionLabel: View {
    let title: String
    let symbol: String
    var selected = false
    var compact = false
    var iconOnly = false
    @Environment(\.locale) private var locale

    var body: some View {
        if iconOnly {
            let name = appleLocalizedString(title, language: locale.language.languageCode?.identifier ?? "en")
            Image(systemName: symbol)
                .font(.body.weight(.medium))
                .foregroundStyle(selected ? SVColor.amber : Color.primary)
                .frame(width: 44, height: 44)
                .background(.white.opacity(selected ? 0.16 : 0.09), in: Circle())
                .contentShape(Rectangle())
                .accessibilityLabel(Text(verbatim: name))
                .help(Text(verbatim: name))
        } else {
            VStack(spacing: 4) {
                Image(systemName: symbol).font(.body.weight(.medium))
                    .frame(width: 40, height: 40)
                    .background(.white.opacity(selected ? 0.16 : 0.09), in: Circle())
                AppleUIText(title).font(compact ? .caption2 : .caption).multilineTextAlignment(.center)
                    .lineLimit(compact ? 2 : nil)
                    .fixedSize(horizontal: false, vertical: true)
            }
            .foregroundStyle(selected ? SVColor.amber : Color.primary)
            .frame(maxWidth: .infinity, minHeight: 44, alignment: .top)
            .contentShape(Rectangle())
        }
    }
}

struct ServerDetailAction: View {
    let title: String
    let symbol: String
    var selected = false
    let identifier: String
    var iconOnly = false
    let action: () -> Void
    @Environment(\.isEnabled) private var enabled
    var body: some View {
        Button(action: action) {
            ServerDetailActionLabel(title: title, symbol: symbol, selected: selected,
                                    compact: identifier.hasPrefix("library.server."), iconOnly: iconOnly)
        }
        .opacity(enabled ? 1 : 0.4)
        .accessibilityAddTraits(selected ? .isSelected : [])
        .accessibilityIdentifier(identifier)
    }
}

/// The page already resolves the installed provider once; rendering badges starts no extra lookup.
struct ServerDetailRatingRow: View {
    let item: MediaItem
    @ObservedObject private var preferences = ApplePreferencesStore.shared
    var body: some View {
        ViewThatFits(in: .horizontal) {
            HStack(spacing: 8) { badges }
            LazyVGrid(columns: [GridItem(.adaptive(minimum: 88))], spacing: 8) { badges }
        }
    }
    private var badges: some View {
        ForEach(preferences.ratings(item, detail: true)) {
            AppleRatingBadge(provider: $0.provider, value: $0.value,
                useIcons: preferences.state.ratingPrefs.pillStyle == .icon)
        }
    }
}

struct ServerDetailInfoRow: View {
    let title: String
    let value: String
    var selectable = false
    var localizeValue = false
    @Environment(\.dynamicTypeSize) private var dynamicTypeSize
    @ScaledMetric(relativeTo: .subheadline) private var labelWidth: CGFloat = 82
    var body: some View {
        HStack(alignment: .center, spacing: 10) {
            if dynamicTypeSize.isAccessibilitySize {
                VStack(alignment: .leading, spacing: 4) { label; description }
            } else {
                label.frame(width: labelWidth, alignment: .leading)
                description
            }
            Spacer(minLength: 0)
            Image(systemName: "chevron.down").font(.caption.weight(.semibold)).foregroundStyle(SVColor.amber)
                .opacity(selectable ? 1 : 0).accessibilityHidden(true)
        }.font(.subheadline).padding(.vertical, 6).frame(minHeight: 44).contentShape(Rectangle())
    }
    private var label: some View { AppleUIText(title).foregroundStyle(.secondary) }
    private var description: some View {
        Group { if localizeValue { AppleUIText(value) } else { Text(value) } }.foregroundStyle(.primary)
    }
}

struct ServerDetailTrackSelection {
    var versionID: String?
    var audioID: String?
    var subtitleID: String?
}

struct ServerDetailTrackControls: View {
    let detail: ServerLibraryDetail
    @Binding var selection: ServerDetailTrackSelection
    @State private var picker: Picker?
    private enum Picker: String, Identifiable {
        case video, audio, subtitles
        var id: String { rawValue }
    }
    private var version: ServerLibraryVersion? { detail.versions.first { $0.id == selection.versionID } }
    private var audio: [ServerLibraryTrack] { version?.audio ?? detail.audioOptions }
    private var subtitles: [ServerLibraryTrack] { version?.subtitles ?? detail.subtitleOptions }
    private var audioTrack: ServerLibraryTrack? {
        audio.first { $0.id == selection.audioID } ?? audio.first { $0.selected } ?? audio.first
    }
    private var subtitleTrack: ServerLibraryTrack? {
        if selection.subtitleID == "off" { return nil }
        return subtitles.first { $0.id == selection.subtitleID } ?? subtitles.first { $0.selected }
    }
    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            if let video = version?.title ?? detail.video ?? detail.versions.first?.title {
                if detail.versions.count > 1 { row("Video", value: video, picker: .video) }
                else { ServerDetailInfoRow(title: "Video", value: video) }
            }
            if let audioTrack { row("Audio", value: audioTrack.title, picker: .audio) }
            if !subtitles.isEmpty { row("Subtitles", value: subtitleTrack?.title ?? "Off", picker: .subtitles,
                localizeValue: subtitleTrack == nil) }
        }.buttonStyle(.plain)
            .sheet(item: $picker) { active in
                switch active {
                case .video:
                    ServerTrackPicker(title: "Video", choices: detail.versions.map { ($0.id, $0.title) },
                        selection: version?.id ?? detail.versions.first?.id, allowsOff: false, identifier: "library.server.videoPicker") { id in
                        selection = ServerDetailTrackSelection(versionID: id); picker = nil
                    }
                case .audio:
                    ServerTrackPicker(title: "Audio", tracks: audio, selection: audioTrack?.id, allowsOff: false) {
                        selection.audioID = $0; picker = nil
                    }
                case .subtitles:
                    ServerTrackPicker(title: "Subtitles", tracks: subtitles, selection: subtitleTrack?.id ?? "off", allowsOff: true) {
                        selection.subtitleID = $0; picker = nil
                    }
                }
            }
    }
    private func row(_ title: String, value: String, picker choice: Picker, localizeValue: Bool = false) -> some View {
        Button { picker = choice } label: {
            ServerDetailInfoRow(title: title, value: value, selectable: true, localizeValue: localizeValue)
        }.accessibilityIdentifier("library.server.\(choice.rawValue)")
    }
}

struct ServerDetailActor: View {
    let person: PlexLibraryPerson
    var publicURL: String? = nil
    let scope: String
    var body: some View {
        VStack(spacing: 8) {
            if person.photo != nil || publicURL != nil {
                ServerLibraryArtworkView(artwork: person.photo, scope: scope, publicURL: publicURL)
                    .frame(width: 104, height: 104).clipShape(Circle())
            } else {
                Circle().fill(.white.opacity(0.08)).frame(width: 104, height: 104)
                    .overlay { Text(person.name.prefix(1)).font(.largeTitle).foregroundStyle(.secondary) }
            }
            Text(person.name).font(.subheadline.weight(.medium)).multilineTextAlignment(.center).lineLimit(2)
            Text(person.role).font(.caption).foregroundStyle(.secondary).multilineTextAlignment(.center).lineLimit(2)
        }.frame(width: 116, alignment: .top).foregroundStyle(.primary)
    }
}

struct ServerTrackPicker: View {
    let title: String
    let choices: [(id: String, title: String)]
    let selection: String?
    let allowsOff: Bool
    let identifier: String
    let select: (String) -> Void
    @Environment(\.locale) private var locale
    init(title: String, tracks: [ServerLibraryTrack], selection: String?, allowsOff: Bool, select: @escaping (String) -> Void) {
        self.init(title: title, choices: tracks.map { ($0.id, $0.title) }, selection: selection, allowsOff: allowsOff,
            identifier: allowsOff ? "library.server.subtitlePicker" : "library.server.audioPicker", select: select)
    }
    init(title: String, choices: [(id: String, title: String)], selection: String?, allowsOff: Bool,
         identifier: String, select: @escaping (String) -> Void) {
        self.title = title; self.choices = choices; self.selection = selection; self.allowsOff = allowsOff
        self.identifier = identifier; self.select = select
    }
    var body: some View {
        NavigationStack {
            List {
                if allowsOff { choice("Off", id: "off") }
                ForEach(choices.indices, id: \.self) { index in
                    choice(choices[index].title, id: choices[index].id)
                }
            }.listStyle(.insetGrouped).navigationTitle(appleLocalizedString(title, language: locale.language.languageCode?.identifier ?? "en"))
                .navigationBarTitleDisplayMode(.inline).accessibilityIdentifier(identifier)
        }
    }
    private func choice(_ label: String, id: String) -> some View {
        Button { select(id) } label: {
            HStack(spacing: 14) {
                Group { if id == "off" { AppleUIText(label) } else { Text(label) } }
                    .foregroundStyle(Color.primary).frame(maxWidth: .infinity, alignment: .leading)
                Image(systemName: selection == id ? "checkmark.circle.fill" : "circle")
                    .foregroundStyle(selection == id ? SVColor.amber : Color.secondary)
            }.padding(.vertical, 9)
        }.accessibilityAddTraits(selection == id ? .isSelected : [])
            .accessibilityIdentifier("library.server.track.\(id)")
    }
}

struct ServerRatingPicker: View {
    let rating: Int?
    let saving: Bool
    let select: (Int?) -> Void
    var body: some View {
        NavigationStack {
            VStack(spacing: 24) {
                Text(rating.map { "Your rating: \($0)/10" } ?? "Rate this title").font(.title3.weight(.semibold))
                LazyVGrid(columns: Array(repeating: GridItem(.flexible()), count: 5), spacing: 16) {
                    ForEach(1...10, id: \.self) { value in
                        Button { select(value) } label: {
                            VStack(spacing: 6) {
                                Image(systemName: value <= (rating ?? 0) ? "star.fill" : "star").font(.title2)
                                Text(String(value)).font(.caption)
                            }.foregroundStyle(SVColor.amber).frame(maxWidth: .infinity).padding(.vertical, 8)
                        }.accessibilityLabel("\(value) out of 10").accessibilityIdentifier("library.server.rating.\(value)")
                    }
                }
                if rating != nil { Button("Clear rating") { select(nil) } }
                if saving { ProgressView("Saving…") }
            }.padding(24).disabled(saving).navigationTitle("Your Rating").navigationBarTitleDisplayMode(.inline)
                .accessibilityIdentifier("library.server.ratingPicker")
        }
    }
}
