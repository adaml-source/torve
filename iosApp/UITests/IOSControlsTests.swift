#if os(iOS)
import XCTest

final class IOSControlsTests: XCTestCase {
    override func setUpWithError() throws { continueAfterFailure = false }

    private func expect(_ value: String, on element: XCUIElement) {
        expectation(for: NSPredicate(format: "value == %@ AND enabled == true", value), evaluatedWith: element)
        waitForExpectations(timeout: 15)
    }

    private func capture(_ name: String, app: XCUIApplication) {
        let image = XCTAttachment(screenshot: app.screenshot())
        image.name = name; image.lifetime = .keepAlways; add(image)
    }

    func testEpisodeAndSeasonMarksCanBeUndoneAndPersistWithoutPlaybackSources() {
        let app = XCUIApplication()
        app.launchArguments = ["--torve-functional-review", "--torve-provider-language-review",
            "--torve-language-account", "--torve-episode-watch-review", "-AppleLanguages", "(en)", "-AppleLocale", "en_US"]
        app.launch()
        let first = app.buttons["detail.episode.watched.22.1"]
        let fourth = app.buttons["detail.episode.watched.22.4"]
        let seventh = app.buttons["detail.episode.watched.22.7"]
        let actions = app.buttons["detail.season.actions"]
        XCTAssertTrue(first.waitForExistence(timeout: 45))
        actions.tap(); app.buttons["Mark Season Unwatched"].tap()
        expect("Unwatched", on: fourth)
        XCTAssertFalse(app.buttons["detail.episode.22.4"].isEnabled)
        fourth.tap(); expect("Watched", on: fourth)
        expect("Unwatched", on: first)
        capture("individual-episode-watched", app: app)
        app.terminate(); app.launch()
        XCTAssertTrue(fourth.waitForExistence(timeout: 30)); expect("Watched", on: fourth)
        fourth.tap(); expect("Unwatched", on: fourth)
        actions.tap(); app.buttons["Mark Season Watched"].tap()
        for episode in [first, fourth, seventh] { expect("Watched", on: episode) }
        capture("season-watched", app: app)
        actions.tap(); app.buttons["Mark Season Unwatched"].tap()
        for episode in [first, fourth, seventh] { expect("Unwatched", on: episode) }
        capture("season-unwatched", app: app)
    }

    func testOrientationLockKeepsPlayerControlsAvailable() {
        XCUIDevice.shared.orientation = .portrait
        defer { XCUIDevice.shared.orientation = .portrait }
        let app = XCUIApplication()
        app.launchArguments = ["--torve-functional-review", "--torve-playback-review", "-AppleLanguages", "(en)", "-AppleLocale", "en_US"]
        app.launch()
        let open = app.buttons["playbackReview.open"]
        XCTAssertTrue(open.waitForExistence(timeout: 30))
        open.tap()
        let play = app.buttons["player.playPause"]
        XCTAssertTrue(play.waitForExistence(timeout: 30))
        play.tap()
        let lock = app.buttons["player.lock"]
        XCTAssertTrue(lock.waitForExistence(timeout: 5))
        XCTAssertGreaterThanOrEqual(lock.frame.width, 44)
        XCTAssertGreaterThanOrEqual(lock.frame.height, 44)
        capture("orientation-portrait-off", app: app)
        XCTAssertEqual(lock.label, "Lock orientation")
        expect("Off", on: lock)
        lock.tap()
        expect("On", on: lock)
        XCTAssertTrue(play.isHittable)
        XCTAssertFalse(app.buttons["player.unlock"].exists)
        XCTAssertTrue(app.buttons["player.orientation"].isHittable)
        XCUIDevice.shared.orientation = .landscapeLeft
        XCTAssertGreaterThan(app.frame.height, app.frame.width)
        capture("orientation-portrait-locked", app: app)
        play.tap()
        expect("On", on: lock)
        play.tap()
        app.buttons["player.settings"].tap()
        let done = app.buttons["player.panel.done"]
        XCTAssertTrue(done.waitForExistence(timeout: 8))
        XCTAssertFalse(app.switches["player.orientationLock"].exists)
        capture("orientation-more", app: app)
        done.tap()
        expect("On", on: lock)
        XCUIDevice.shared.orientation = .portrait
        lock.tap()
        expect("Off", on: lock)
        XCUIDevice.shared.orientation = .landscapeLeft
        let rotated = XCTNSPredicateExpectation(predicate: NSPredicate { _, _ in
            app.frame.width > app.frame.height && lock.isHittable && app.frame.contains(lock.frame)
        }, object: app)
        XCTAssertEqual(XCTWaiter.wait(for: [rotated], timeout: 8), .completed)
        lock.tap()
        expect("On", on: lock)
        XCUIDevice.shared.orientation = .portrait
        XCTAssertGreaterThan(app.frame.width, app.frame.height)
        XCTAssertTrue(play.isHittable)
        XCUIDevice.shared.orientation = .landscapeLeft
        expect("On", on: lock)
        XCTAssertTrue(app.frame.contains(lock.frame))
        let landscape = XCTAttachment(screenshot: XCUIScreen.main.screenshot())
        landscape.name = "orientation-landscape-locked"
        landscape.lifetime = .keepAlways
        add(landscape)
        lock.tap()
        expect("Off", on: lock)
        XCUIDevice.shared.orientation = .portrait
        let restored = XCTNSPredicateExpectation(predicate: NSPredicate { _, _ in
            app.frame.height > app.frame.width && app.buttons["player.close"].isHittable
        }, object: app)
        XCTAssertEqual(XCTWaiter.wait(for: [restored], timeout: 8), .completed)
        app.buttons["player.close"].tap()
        XCTAssertTrue(open.waitForExistence(timeout: 8))
    }

    func testPlayerReopensAfterMinimizingWithOrientationLocked() {
        XCUIDevice.shared.orientation = .portrait
        let app = XCUIApplication()
        app.launchArguments = ["--torve-functional-review", "--torve-playback-review", "-AppleLanguages", "(en)", "-AppleLocale", "en_US"]
        app.launch()
        let open = app.buttons["playbackReview.open"]
        XCTAssertTrue(open.waitForExistence(timeout: 30))
        open.tap()
        let play = app.buttons["player.playPause"]
        let lock = app.buttons["player.lock"]
        let close = app.buttons["player.close"]
        let restore = app.buttons["nowPlaying.return"]
        XCTAssertTrue(play.waitForExistence(timeout: 20))
        play.tap()
        lock.tap()
        expect("On", on: lock)
        close.tap()
        XCTAssertTrue(restore.waitForExistence(timeout: 10))
        XCTAssertEqual(app.buttons.matching(identifier: "nowPlaying.return").count, 1)
        XCTAssertFalse(close.exists)
        restore.tap()
        expect("Off", on: lock)
        XCTAssertTrue(play.isHittable)
        XCTAssertEqual(app.buttons.matching(identifier: "player.playPause").count, 1)
        XCTAssertFalse(restore.exists)
        close.tap()
        let stop = app.buttons["nowPlaying.stop"]
        XCTAssertTrue(stop.waitForExistence(timeout: 10))
        stop.tap()
        expectation(for: NSPredicate(format: "exists == false"), evaluatedWith: restore)
        waitForExpectations(timeout: 8)
        XCTAssertFalse(close.exists)
        XCTAssertTrue(open.isHittable)
    }

    func testPlainPlayerControlsRetainTapTargetsAndOperate() {
        let app = XCUIApplication()
        app.launchArguments = ["--torve-functional-review", "--torve-playback-review", "-AppleLanguages", "(en)", "-AppleLocale", "en_US"]
        app.launch()
        let open = app.buttons["playbackReview.open"]
        XCTAssertTrue(open.waitForExistence(timeout: 30)); open.tap()
        let play = app.buttons["player.playPause"]
        XCTAssertTrue(play.waitForExistence(timeout: 30)); play.tap()
        for identifier in ["player.playPause", "player.rewind", "player.forward", "player.audio", "player.subtitles", "player.lock"] {
            let button = app.buttons[identifier]
            XCTAssertTrue(button.exists, identifier)
            XCTAssertGreaterThanOrEqual(button.frame.width, 44)
            XCTAssertGreaterThanOrEqual(button.frame.height, 44)
        }
        capture("plain-player-controls-portrait", app: app)
        let audio = app.buttons["player.audio"]; audio.tap()
        XCTAssertTrue(app.buttons["player.panel.done"].waitForExistence(timeout: 10))
        app.buttons["player.panel.done"].tap()
    }
}
#endif
