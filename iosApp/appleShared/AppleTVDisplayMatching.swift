#if os(tvOS)
import AVKit
import UIKit
import CoreMedia
import shared

/// Owns only this player's window request. Apple TV's Match Content settings
/// decide whether the display changes; no system settings or private APIs.
@MainActor final class AppleTVDisplayMatching {
    private weak var window: UIWindow?
    private var previous: AVDisplayCriteria?
    private var requested: AVDisplayCriteria?
    private var stableRate = AppleStableFrameRate()
    private var sourceFormat: CMFormatDescription?
    private var metadataTask: Task<Void, Never>?
    private var timeoutTask: Task<Void, Never>?
    private var asset: AVURLAsset?
    private var relay: ApplePlaybackHTTPRelay?
    private var generation = UUID()
    private var owner = ""
    private var sourceURL: URL?
    private var metadataAttempted = false
    private var switchBeganAt: TimeInterval?
    private(set) var status = "Waiting for video metadata"

    func prepare(url: URL, owner: String) {
        reset()
        self.owner = owner
        sourceURL = url
        guard ApplePreferencesStore.shared.frameRateMatchingEnabled(owner: owner) else { status = "Off"; return }
    }
    private func inspectIfNeeded() {
        guard !metadataAttempted, let url = sourceURL else { return }
        metadataAttempted = true
        let generation = generation
        let owner = owner
        metadataTask = Task { [weak self] in
            guard let self else { return }
            // Inspect a bounded amount through the existing authenticated URL.
            // A separate relay limits this optional metadata read, never playback.
            let inspection = ApplePlaybackHTTPRelay()
            self.relay = inspection
            self.timeoutTask = Task { [weak self] in
                do { try await Task.sleep(for: .seconds(6)) } catch { return }
                guard let self, self.generation == generation else { return }
                self.asset?.cancelLoading(); inspection.stop()
                self.metadataTask?.cancel()
            }
            defer {
                inspection.stop()
                if self.generation == generation {
                    self.timeoutTask?.cancel(); self.timeoutTask = nil
                    self.asset = nil; self.relay = nil; self.metadataTask = nil
                }
            }
            do {
                let address = url.isFileURL ? url : try await inspection.start(url: url, headers: [:], inspectionByteLimit: 2 * 1024 * 1024)
                let asset = AVURLAsset(url: address)
                self.asset = asset
                let tracks = try await asset.loadTracks(withMediaType: .video)
                // With multiple video tracks, VLC and AVFoundation IDs need not
                // coincide. Do not borrow another track's colour description.
                guard tracks.count == 1, let track = tracks.first else { return }
                let formats = try await track.load(.formatDescriptions)
                guard !Task.isCancelled, self.generation == generation,
                      owner == AppleViewModels.shared.nativeFeatures().owner() else { return }
                self.sourceFormat = formats.first
                // Re-evaluate once a real colour description becomes available.
                self.stableRate.reset()
            } catch { /* Optional metadata must never interrupt playback. */ }
        }
    }

    func update(window: UIWindow?, numerator: UInt32, denominator: UInt32,
                codec: String, profile: Int, width: UInt32, height: UInt32) {
        guard owner == AppleViewModels.shared.nativeFeatures().owner(),
              ApplePreferencesStore.shared.frameRateMatchingEnabled(owner: owner) else {
            restore(); status = "Off"; return
        }
        guard let window, UIApplication.shared.applicationState == .active else { restore(); return }
        if self.window !== window { restore(); self.window = window; previous = window.avDisplayManager.preferredDisplayCriteria }
        guard window.avDisplayManager.isDisplayCriteriaMatchingEnabled else { restore(); status = "Enable Match Content on Apple TV"; return }
        guard let rate = AppleFrameRatePolicy.rate(numerator: numerator, denominator: denominator) else { return }
        let format: CMFormatDescription?
        if let sourceFormat { format = sourceFormat }
        else if AppleFrameRatePolicy.canDescribeSDR(codec: codec, profile: profile),
                width > 0, height > 0, width <= 16384, height <= 16384 {
            var description: CMVideoFormatDescription?
            let result = CMVideoFormatDescriptionCreate(allocator: kCFAllocatorDefault,
                codecType: kCVPixelFormatType_420YpCbCr8BiPlanarVideoRange,
                width: Int32(width), height: Int32(height), extensions: nil, formatDescriptionOut: &description)
            format = result == noErr ? description : nil
        } else { format = nil }
        guard let format else {
            inspectIfNeeded()
            status = metadataTask == nil ? "Colour metadata unavailable · try Apple player" : "Reading video metadata"
            return
        }
        guard let stable = stableRate.observe(rate) else { return }
        let criteria = AVDisplayCriteria(refreshRate: Float(stable), formatDescription: format)
        window.avDisplayManager.preferredDisplayCriteria = criteria
        requested = criteria
        status = String(format: "%.3f fps requested", stable)
    }

    /// HDMI handshakes can briefly stop output. Bound the health deferral so a
    /// stuck OS flag cannot conceal a real stream failure indefinitely.
    func switching(now: TimeInterval) -> Bool {
        guard window?.avDisplayManager.isDisplayModeSwitchInProgress == true else { switchBeganAt = nil; return false }
        if switchBeganAt == nil { switchBeganAt = now }
        return now - (switchBeganAt ?? now) < 12
    }
    func detached() { restore() }
    func reset() {
        generation = UUID(); metadataTask?.cancel(); metadataTask = nil
        timeoutTask?.cancel(); timeoutTask = nil; asset?.cancelLoading(); asset = nil
        relay?.stop(); relay = nil; sourceFormat = nil
        sourceURL = nil; metadataAttempted = false
        restore(); status = "Waiting for video metadata"
    }
    private func restore() {
        if let window, let requested,
           window.avDisplayManager.preferredDisplayCriteria?.isEqual(requested) == true {
            window.avDisplayManager.preferredDisplayCriteria = previous
        }
        requested = nil; previous = nil; window = nil
        stableRate.reset(); switchBeganAt = nil
    }
}
#endif
