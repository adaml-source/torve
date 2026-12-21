/// Presentation changes never own or reload the media engine.
/// A return tapped during dismissal waits for that dismissal to finish.
struct iOSPlaybackVisibility {
    enum Location: Equatable { case stopped, fullScreen, minimized }
    private(set) var location: Location = .stopped
    private(set) var isDismissing = false
    private var returnPending = false

    mutating func show() {
        if isDismissing {
            location = .minimized
            returnPending = true
        } else {
            location = .fullScreen
            returnPending = false
        }
    }

    mutating func minimize() {
        guard location != .stopped else { return }
        if location == .fullScreen { isDismissing = true }
        location = .minimized
        returnPending = false
    }

    mutating func stop() {
        if location == .fullScreen { isDismissing = true }
        location = .stopped
        returnPending = false
    }

    mutating func didDismiss() {
        guard isDismissing else { return }
        isDismissing = false
        if returnPending && location == .minimized { location = .fullScreen }
        returnPending = false
    }
}
