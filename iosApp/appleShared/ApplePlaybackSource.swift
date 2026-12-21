import AVFoundation
import Foundation

/// Capabilities belong to one input. A failed native attempt only changes the
/// choices for that file until it is opened again.
enum ApplePlaybackSource {
    case stream, plexUHD, nativeOnly, inspecting, localBoth, localVLC

    enum VLCOutput: String {
        case standard, original, software
    }
    var allowsSoftwareDecoding: Bool { isLocalVideo || self == .plexUHD }

    static func initial(url: URL, nativeOnly: Bool, live: Bool) -> Self {
        if nativeOnly { return .nativeOnly }
        return url.isFileURL && !live ? .inspecting : .stream
    }

    var allowsNative: Bool { self != .localVLC && self != .inspecting }
    var allowsVLC: Bool { self != .nativeOnly && self != .inspecting }
    var isLocalVideo: Bool { self == .localBoth || self == .localVLC }

    // A playable asset can have only usable audio. Check the actual tracks,
    // including downloads whose original container extension was lost.
    static func inspect(_ asset: AVURLAsset) async -> Self {
        do {
            guard try await asset.load(.isPlayable),
                  let video = try await asset.loadTracks(withMediaType: .video).first,
                  try await video.load(.isPlayable) else { return .localVLC }
            let audio = try await asset.loadTracks(withMediaType: .audio)
            for track in audio {
                guard try await track.load(.isPlayable) else { return .localVLC }
            }
            return .localBoth
        } catch { return .localVLC }
    }

    func decoderOptions(software: Bool) -> [String] {
        decoderOptions(output: software ? .software : .standard)
    }

    func decoderOptions(output: VLCOutput) -> [String] {
        guard allowsSoftwareDecoding else { return [] }
        let software = output == .software
        #if os(iOS)
        let quality = ["--no-avcodec-fast", "--no-avcodec-corrupted"]
        if software { return quality + ["--codec=avcodec,any", "--avcodec-hw=none"] }
        // On UHD Plex originals, ask VideoToolbox for packed pixels before
        // VLC displays the frame. Avoid the high-bit-depth planar path while
        // retaining hardware decoding, the selected part and the normal vout.
        // BGRA costs memory and can tone-map HDR. Keep native precision
        // available on request and leave other inputs on automatic formats.
        if self == .plexUHD && output == .standard {
            return quality + ["--videotoolbox-cvpx-chroma=BGRA"]
        }
        return quality
        #else
        return software
            ? ["--codec=avcodec,any", "--avcodec-hw=none", "--avcodec-threads=2"]
            : ["--codec=videotoolbox,any"]
        #endif
    }
}
