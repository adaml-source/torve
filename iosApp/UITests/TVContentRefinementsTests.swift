#if os(tvOS)
import XCTest

final class TVContentRefinementsTests: XCTestCase {
    private let remote = XCUIRemote.shared
    private func focus(_ button: XCUIElement, direction: XCUIRemote.Button) {
        XCTAssertTrue(button.waitForExistence(timeout: 15))
        for _ in 0..<10 {
            if button.hasFocus { break }; remote.press(direction)
        }
        XCTAssertTrue(button.hasFocus)
    }
    private func capture(_ app: XCUIApplication, _ name: String) {
        let shot = XCTAttachment(screenshot: app.screenshot()); shot.name = name
        shot.lifetime = .keepAlways; add(shot)
    }
    func testShortSynopsisHidesReadMoreAndDenseProviderLogoRenders() {
        continueAfterFailure = false
        let app = XCUIApplication()
        app.launchArguments = ["--torve-functional-review", "--torve-content-refinements-review"]
        app.launch()
        XCTAssertTrue(app.staticTexts["detail.overview.preview"].waitForExistence(timeout: 15))
        XCTAssertFalse(app.buttons["detail.overview.more"].exists, "A complete short synopsis must not offer identical text")
        XCTAssertEqual(app.staticTexts["synopsisReview.truncated"].value as? String, "false")
        let logo = app.descendants(matching: .any).matching(identifier: "media.title.artwork").firstMatch
        XCTAssertTrue(logo.waitForExistence(timeout: 15), "The actual Godzilla provider logo must render")
        capture(app, "godzilla-logo-and-complete-short-synopsis")
        focus(app.buttons["synopsisReview.long"], direction: .right); remote.press(.select)
        XCTAssertTrue(app.buttons["detail.overview.more"].waitForExistence(timeout: 5))
        XCTAssertEqual(app.staticTexts["synopsisReview.truncated"].value as? String, "true")
        capture(app, "truncated-long-synopsis-offers-read-more")
        focus(app.buttons["synopsisReview.short"], direction: .left); remote.press(.select)
        let hidden = XCTNSPredicateExpectation(predicate: NSPredicate(format: "exists == false"), object: app.buttons["detail.overview.more"])
        XCTAssertEqual(XCTWaiter.wait(for: [hidden], timeout: 5), .completed)
        XCTAssertEqual(app.staticTexts["synopsisReview.truncated"].value as? String, "false")
    }
    func testThreeStripeShortcutJumpsDirectlyToPlaybackControls() {
        continueAfterFailure = false
        let app = XCUIApplication()
        app.launchArguments = ["--torve-functional-review", "--torve-tv-retained-player-review"]
        app.launch()
        focus(app.buttons["retention.start"], direction: .down); remote.press(.select)
        XCTAssertTrue(app.buttons["player.playPause"].waitForExistence(timeout: 15))
        remote.press(.menu)
        let shortcut = app.buttons["nowPlaying.shortcut"]
        XCTAssertTrue(shortcut.waitForExistence(timeout: 10))
        remote.press(.playPause)
        XCTAssertTrue(app.buttons["nowPlaying.return"].hasFocus, "The remote button must jump to controls without traversing the page")
        remote.press(.up)
        XCTAssertTrue(shortcut.hasFocus)
        focus(shortcut, direction: .up); remote.press(.select)
        XCTAssertTrue(app.buttons["nowPlaying.return"].hasFocus, "One activation must jump directly to the bar")
        remote.press(.right)
        XCTAssertTrue(app.buttons["nowPlaying.playPause"].hasFocus)
        remote.press(.right)
        XCTAssertTrue(app.buttons["nowPlaying.stop"].hasFocus)
        remote.press(.up)
        XCTAssertTrue(shortcut.hasFocus)
        capture(app, "three-stripe-playback-shortcut")
        remote.press(.select)
        XCTAssertTrue(app.buttons["nowPlaying.return"].hasFocus)
        remote.press(.select)
        XCTAssertTrue(app.buttons["player.playPause"].waitForExistence(timeout: 10))
    }
}
#endif
