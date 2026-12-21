import Foundation
import shared

/// The same profile-scoped preference key and wire format used by Android.
@MainActor final class ApplePlaybackPreferenceSession {
    let owner: String
    let key: String
    var audioTag: String?
    var subtitleTag: String?
    var subtitlesEnabled = true
    private var saveTask: Task<Void, Never>?
    init?(token: String?) {
        guard let token, let key = AppleViewModels.shared.playback().preferenceKey(token: token) else { return nil }
        self.key = key
        owner = AppleViewModels.shared.nativeFeatures().owner()
    }
    func restore() async -> AppleContentPlaybackPreferences? {
        let value = try? await AppleViewModels.shared.nativeFeatures().playbackPreferences(key: key, expectedOwner: owner)
        guard owner == AppleViewModels.shared.nativeFeatures().owner() else { return nil }
        audioTag = value?.audioTag; subtitleTag = value?.subtitleTag
        subtitlesEnabled = value?.subtitlesEnabled ?? true
        return value
    }
    func save(delay: Int, speed: Double, picture: String) {
        saveTask?.cancel()
        let audio = audioTag, subtitle = subtitleTag, enabled = subtitlesEnabled
        saveTask = Task { [key, owner] in
            do { try await Task.sleep(for: .milliseconds(250)) } catch { return }
            guard !Task.isCancelled else { return }
            try? await AppleViewModels.shared.nativeFeatures().savePlaybackPreferences(
                key: key, expectedOwner: owner, delay: Int32(delay), speed: speed, picture: picture,
                audio: audio, subtitle: subtitle, subtitlesEnabled: enabled)
        }
    }
}
