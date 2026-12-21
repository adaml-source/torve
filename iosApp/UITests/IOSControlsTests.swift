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
