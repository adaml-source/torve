import Foundation
import SwiftUI
import shared

/// Playback preferences contain presentation values only; no media URLs or credentials.
struct ApplePlaybackSettings: Codable {
    enum Picture: String, Codable, CaseIterable {
        case source, fill, stretch, widescreen, classic, cinema
        // Keep decoding legacy Stretch preferences; expose Android's five choices.
        static var selectable: [Self] { [.source, .fill, .widescreen, .classic, .cinema] }
        var title: String {
            switch self {
            case .source: "Source"
            case .fill: "Fullscreen"
            case .stretch: "Stretch to screen"
            case .widescreen: "16:9"
            case .classic: "4:3"
            case .cinema: "21:9"
            }
        }
        var shortTitle: String { switch self { case .source: "Fit"; case .fill: "Fill"; case .stretch: "Stretch"; default: title } }
        var ratio: Double? { switch self { case .widescreen: 16 / 9; case .classic: 4 / 3; case .cinema: 21 / 9; default: nil } }
        var vlcRatio: String? { switch self { case .widescreen: "16:9"; case .classic: "4:3"; case .cinema: "21:9"; default: nil } }
        var preferenceName: String { switch self { case .fill: "FULLSCREEN"; case .widescreen: "RATIO_16_9"; case .classic: "RATIO_4_3"; case .cinema: "RATIO_21_9"; default: "SOURCE" } }
        static func preference(_ name: String) -> Self {
            switch name { case "FULLSCREEN": .fill; case "RATIO_16_9": .widescreen; case "RATIO_4_3": .classic; case "RATIO_21_9": .cinema; default: .source }
        }
    }
    enum SubtitleColor: String, Codable, CaseIterable {
        case white, yellow, cyan
        var rgb: Int { switch self { case .white: 0xffffff; case .yellow: 0xffe16a; case .cyan: 0x8ee8ff } }
        var color: Color { Color(red: Double((rgb >> 16) & 255) / 255, green: Double((rgb >> 8) & 255) / 255, blue: Double(rgb & 255) / 255) }
    }
    enum SubtitlePosition: String, Codable, CaseIterable {
        case bottom, raised, higher
        var margin: Int { switch self { case .bottom: 0; case .raised: 48; case .higher: 96 } }
        var linePosition: Double { switch self { case .bottom: 90; case .raised: 80; case .higher: 70 } }
    }
    var picture: Picture = .source
    var speed: Double = 1
    var volume: Double = 1
    var eqEnabled = false
    var eqPreset = "Flat"
    var eqPreamp: Double = 0
    var eqBands = [Double](repeating: 0, count: 10)
    // Optional so profiles saved before the full-screen editor still decode.
    var eqSnapBands: Bool?
    var savedEqualizer: AppleEqualizerCurve?
    var equalizerCurve: AppleEqualizerCurve { .init(bands: eqBands, preamp: eqPreamp) }
    var subtitleScale: Double = 1
    var subtitleColor: SubtitleColor = .white
    var subtitleBackground = false
    var subtitleBold = false
    var subtitlePosition: SubtitlePosition = .bottom
    var brightness: Double = 1
    var contrast: Double = 1
    var saturation: Double = 1
    var gamma: Double = 1
    var deinterlace = false
    var bufferMs = 1500

    static let key = "torve.playback.preferences.v1"
    private static var scopedKey: String { "\(key).\(AppleViewModels.shared.nativeFeatures().owner())" }
    static func load() -> Self {
        guard let data = UserDefaults.standard.data(forKey: scopedKey), var settings = try? JSONDecoder().decode(Self.self, from: data) else { return Self() }
        settings.speed = min(3, max(0.25, settings.speed))
        if settings.picture == .stretch { settings.picture = .source }
        settings.volume = min(1, max(0, settings.volume))
        if settings.eqBands.count != 10 { settings.eqBands = Array(repeating: 0, count: 10) }
        settings.eqBands = settings.eqBands.map { min(20, max(-20, $0)) }
        settings.eqPreamp = min(20, max(-20, settings.eqPreamp))
        if settings.savedEqualizer?.isValid != true { settings.savedEqualizer = nil }
        settings.subtitleScale = min(2, max(0.5, settings.subtitleScale))
        return settings
    }
    func save() { if let data = try? JSONEncoder().encode(self) { UserDefaults.standard.set(data, forKey: Self.scopedKey) } }
    var hasPictureAdjustments: Bool {
        brightness != 1 || contrast != 1 || saturation != 1 || gamma != 1
    }
    var subtitleOptions: [String] {
        ["--text-renderer=freetype", "--freetype-color=\(subtitleColor.rgb)",
         "--freetype-background-opacity=\(subtitleBackground ? 160 : 0)",
         subtitleBold ? "--freetype-bold" : "--no-freetype-bold", "--sub-margin=\(subtitlePosition.margin)"]
    }
}

#if os(iOS)
struct PlexQualityToggle: View {
    private static func key(_ owner: String) -> String { "torve.plex.autoReduce.\(owner)" }
    static func enabled(owner: String) -> Bool {
        (UserDefaults.standard.object(forKey: key(owner)) as? Bool) ?? true
    }
    @AppStorage private var enabled: Bool

    init(owner: String) {
        _enabled = AppStorage(wrappedValue: true, Self.key(owner))
    }
    var body: some View {
        Toggle("Automatically reduce quality when buffering", isOn: $enabled)
            .fixedSize(horizontal: false, vertical: true)
            .tint(AppleAccessTheme.accent)
            .accessibilityIdentifier("plex.quality.autoReduce")
    }
}
#endif
