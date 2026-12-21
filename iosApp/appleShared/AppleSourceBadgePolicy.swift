import Foundation

struct AppleSourceFormatBadge: Identifiable, Equatable {
    enum Kind { case source, resolution, range, video, audio }
    let id: String
    let title: String
    let kind: Kind
}

/// Presentation of advertised release formats. These labels do not assert a track probe.
enum AppleSourceBadgePolicy {
    static func badges(quality: String, codec: String?, hdr: String?, audio: String?, title: String) -> [AppleSourceFormatBadge] {
        let release = title.uppercased()
        func text(_ declared: String?) -> String {
            guard let declared, !declared.isEmpty, !["UNKNOWN", "N/A"].contains(declared.uppercased()) else { return release }
            return declared.uppercased()
        }
        func has(_ value: String, _ pattern: String) -> Bool {
            value.range(of: "(?<![A-Z0-9])(?:" + pattern + ")(?![A-Z0-9])", options: .regularExpression) != nil
        }
        var result: [AppleSourceFormatBadge] = []
        func add(_ id: String, _ title: String, _ kind: AppleSourceFormatBadge.Kind) {
            if !result.contains(where: { $0.id == id }) { result.append(.init(id: id, title: title, kind: kind)) }
        }
        if has(release, "WEB[ ._-]?DL") { add("web-dl", "WEB-DL", .source) }
        else if has(release, "WEB[ ._-]?RIP") { add("webrip", "WEBRip", .source) }
        else if has(release, "BLU[ ._-]?RAY|BDRIP|BDREMUX") { add("bluray", "Blu-ray", .source) }
        else if has(release, "HDTV") { add("hdtv", "HDTV", .source) }
        else if has(release, "DVD(?:RIP)?") { add("dvd", "DVD", .source) }
        let resolutionPattern = "4320P?|8K|2160P?|4K|UHD|1080[PI]?|FHD|720P?|HD|480P?|576P?|SD"
        let resolution = has(text(quality), resolutionPattern) ? text(quality) : release
        if has(resolution, "4320P?|8K") { add("8k", "8K", .resolution) }
        else if has(resolution, "2160P?|4K|UHD") { add("4k", "4K UHD", .resolution) }
        else if has(resolution, "1080[PI]?|FHD") { add("1080p", "1080p", .resolution) }
        else if has(resolution, "720P?|HD") { add("720p", "720p", .resolution) }
        else if has(resolution, "480P?|576P?|SD") { add("sd", "SD", .resolution) }
        // A parser may retain only DV from a dual-format release. Keep explicit HDR
        // tags too, unless the structured metadata explicitly declares SDR.
        let range = text(hdr) == "SDR" ? "SDR" : [hdr, title].compactMap { $0 }.joined(separator: " ").uppercased()
        if has(range, "DOLBY[ ._-]?VISION|DOVI|DV") { add("dv", "Dolby Vision", .range) }
        if has(range, "HDR10\\+|HDR10PLUS") { add("hdr10plus", "HDR10+", .range) }
        else if has(range, "HDR10") { add("hdr10", "HDR10", .range) }
        else if has(range, "HDR") { add("hdr", "HDR", .range) }
        let video = text(codec)
        if has(video, "HEVC|H[ ._-]?265|X265") { add("hevc", "HEVC", .video) }
        else if has(video, "AV1") { add("av1", "AV1", .video) }
        else if has(video, "AVC|H[ ._-]?264|X264") { add("avc", "H.264", .video) }
        else if has(video, "VP9") { add("vp9", "VP9", .video) }
        let sound = [audio, title].compactMap { $0 }.joined(separator: " ").uppercased()
        if has(sound, "ATMOS") { add("atmos", "Dolby Atmos", .audio) }
        if has(sound, "TRUE[ ._-]?HD") { add("truehd", "TrueHD", .audio) }
        else if has(sound, "E[ ._-]?AC[ ._-]?3|DDP(?:[ ._-]?[0-9](?:\\.[0-9])?)?|DD\\+(?:[ ._-]?[0-9](?:\\.[0-9])?)?|DOLBY[ ._-]?DIGITAL[ ._-]?PLUS") { add("ddplus", "Dolby Digital Plus", .audio) }
        else if has(sound, "AC[ ._-]?3|DD(?:[ ._-]?[0-9](?:\\.[0-9])?)?|DOLBY[ ._-]?DIGITAL") { add("dd", "Dolby Digital", .audio) }
        else if has(sound, "DTS[ .:_-]?X") { add("dtsx", "DTS:X", .audio) }
        else if has(sound, "DTS[ ._-]?HD(?:[ ._-]?MA)?") { add("dtshd", "DTS-HD", .audio) }
        else if has(sound, "DTS") { add("dts", "DTS", .audio) }
        else if has(sound, "FLAC") { add("flac", "FLAC", .audio) }
        else if has(sound, "AAC(?:[ ._-]?[0-9](?:\\.[0-9])?)?") { add("aac", "AAC", .audio) }
        else if has(sound, "OPUS") { add("opus", "Opus", .audio) }
        return result
    }
}
