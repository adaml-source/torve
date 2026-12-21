#if os(tvOS)
import XCTest

final class TVPlaybackRetentionTests: XCTestCase {
    private var app: XCUIApplication!
    private let remote = XCUIRemote.shared
    private func state(_ id: String = "retention.state") -> [String: String] {
        let raw = app.staticTexts[id].value as? String ?? ""
        return Dictionary(raw.split(separator: ";").compactMap {
            let pair = $0.split(separator: "=", maxSplits: 1).map(String.init)
            return pair.count == 2 ? (pair[0], pair[1]) : nil
        }, uniquingKeysWith: { _, last in last })
    }
    private func wait(_ description: String, timeout: TimeInterval = 25, _ check: @escaping () -> Bool) {
        let condition = XCTNSPredicateExpectation(predicate: NSPredicate { _, _ in check() }, object: nil)
        XCTAssertEqual(XCTWaiter.wait(for: [condition], timeout: timeout), .completed, description)
    }
    private func focus(_ id: String, direction: XCUIRemote.Button = .down) {
        let button = app.buttons[id]
        XCTAssertTrue(button.waitForExistence(timeout: 12), id)
        for _ in 0..<12 {
            if button.hasFocus { break }
            remote.press(direction)
        }
        XCTAssertTrue(button.hasFocus, id)
    }
    private func select(_ id: String, direction: XCUIRemote.Button = .down) {
        focus(id, direction: direction)
        remote.press(.select)
    }
    private func capture(_ name: String) {
        let shot = XCTAttachment(screenshot: app.screenshot()); shot.name = name
        shot.lifetime = .keepAlways; add(shot)
    }
    private func exercise(_ mode: String) {
        continueAfterFailure = false
        app = XCUIApplication()
        app.launchArguments = ["--torve-functional-review", "--torve-tv-retained-player-review", "--torve-player-diagnostics", "--review-engine=" + mode]
        app.launch()
        select("retention.start")
        wait("Original film is playing through " + mode) {
            let s = self.state("player.review.state")
            return (Double(s["position"] ?? "0") ?? 0) > 2 && s["buffering"] == "false" && s["failed"] == "false"
        }
        XCTAssertEqual(state("player.review.state")["mode"], mode == "native" ? "native" : "vlc")
        remote.press(.playPause) // Pausing also reveals and keeps the controls visible.
        let controls = ["player.audio", "player.subtitles", "player.video", "player.picture", "player.synopsis", "player.settings", "player.stop", "player.lock"]
        let sizes = controls.map { app.buttons[$0].frame.size }
        XCTAssertGreaterThan(sizes[0].width, 80)
        XCTAssertTrue(sizes.allSatisfy { abs($0.width - sizes[0].width) < 2 && abs($0.height - sizes[0].height) < 2 })
        let transport = ["player.rewind", "player.playPause", "player.forward"].map { app.buttons[$0].frame.size }
        XCTAssertTrue(transport.allSatisfy { abs($0.width - transport[0].width) < 2 && abs($0.height - transport[0].height) < 2 })
        capture(mode + "-matching-player-controls")
        let before = state("player.review.state")
        print("RETENTION before \(mode): \(before)")
        remote.press(.menu)
        XCTAssertTrue(app.buttons["nowPlaying.return"].waitForExistence(timeout: 15))
        let minimized = state()
        print("RETENTION minimized \(mode): \(minimized)")
        XCTAssertEqual(minimized["minimized"], "true")
        XCTAssertEqual(minimized["playing"], "false")
        XCTAssertEqual(minimized["loads"], before["loads"])
        let identity = minimized["session"]
        select("nowPlaying.return")
        XCTAssertTrue(app.buttons["player.playPause"].waitForExistence(timeout: 15))
        XCTAssertEqual(state("player.review.state")["loads"], before["loads"])
        print("RETENTION restored \(mode): \(state("player.review.state"))")
        wait("Paused position survives presentation changes", timeout: 5) {
            abs((Double(self.state("player.review.state")["position"] ?? "-100") ?? -100) - (Double(before["position"] ?? "0") ?? 0)) < 1.5
        }
        remote.press(.playPause)
        remote.press(.menu)
        XCTAssertTrue(app.buttons["nowPlaying.return"].waitForExistence(timeout: 15))
        let position = Double(state()["position"] ?? "0") ?? 0
        wait("Playback advances while browsing") { (Double(self.state()["position"] ?? "0") ?? 0) > position + 2 }
        XCTAssertEqual(state()["session"], identity)
        XCTAssertEqual(state()["loads"], before["loads"])
        capture(mode + "-playing-while-browsing")
        focus("nowPlaying.return")
        select("nowPlaying.stop", direction: .right)
        wait("Stop removes retained playback") { self.state()["active"] == "false" && self.state()["playing"] == "false" }
        XCTAssertFalse(app.buttons["nowPlaying.return"].exists)
    }
    func testCompatibilityBackReturnPauseAndStop() { exercise("compatibility") }
    func testNativeBackReturnPauseAndStop() { exercise("native") }
}
#endif
