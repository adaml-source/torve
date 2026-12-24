#if os(iOS)
import XCTest

final class PhoneNavigationTests: XCTestCase {
    /// Uses the loopback provider from the captured carousel integration checks.
    @MainActor func testPosterOpensWithPreparedArtwork() throws {
        guard let url = URL(string: "http://127.0.0.1:18402/carousel.json"),
              let data = try? Data(contentsOf: url), !data.isEmpty else { throw XCTSkip("Requires the captured provider") }
        continueAfterFailure = false
        let app = XCUIApplication()
        app.launchArguments = ["--torve-functional-review", "--torve-provider-language-review", "--torve-language-account",
            "--torve-carousel-provider-review", "--torve-poster-to-detail", "--torve-metadata-live-review"]
        app.launch()
        let status = app.staticTexts["detailReview.status"]
        XCTAssertTrue(status.waitForExistence(timeout: 25))
        let ready = XCTNSPredicateExpectation(predicate: NSPredicate(format: "label == 'Artwork ready'"), object: status)
        XCTAssertEqual(XCTWaiter.wait(for: [ready], timeout: 22), .completed, status.label)
        app.buttons["detailReview.poster"].tap()
        XCTAssertTrue(app.descendants(matching: .any)["media.title.artwork"].waitForExistence(timeout: 2))
    }

    @MainActor func testDetailPreparationBeforeOpening() {
        let app = XCUIApplication()
        app.launchArguments = ["--torve-functional-review", "--torve-provider-language-review", "--torve-detail-preparation-review"]
        app.launch()
        XCTAssertTrue(app.staticTexts["Prepared before opening"].waitForExistence(timeout: 12))
        XCTAssertTrue(app.descendants(matching: .any)["media.title.artwork"].exists)
        XCTAssertTrue(app.staticTexts["Prepared cast"].exists)
        XCTAssertTrue(app.staticTexts["Prepared episode"].exists)
    }

    @MainActor func testReplayMenuReturnsOneLevel() {
        continueAfterFailure = false
        let app = XCUIApplication()
        app.launchArguments = ["--torve-functional-review", "--torve-provider-language-review", "--torve-replay-detail-review"]
        app.launch()
        func tap(_ id: String) {
            let item = app.buttons[id]
            XCTAssertTrue(item.waitForExistence(timeout: 10), id)
            item.tap()
        }
        func capture(_ name: String) {
            let picture = XCTAttachment(screenshot: XCUIScreen.main.screenshot())
            picture.name = name
            picture.lifetime = .keepAlways
            add(picture)
        }
        tap("replays.more")
        XCTAssertTrue(app.buttons["replays.menu.sources"].waitForExistence(timeout: 5))
        capture("More")
        tap("replays.menu.sources")
        XCTAssertTrue(app.buttons["replays.source.0"].waitForExistence(timeout: 5))
        capture("Sources")
        app.navigationBars.buttons.firstMatch.tap()
        XCTAssertTrue(app.buttons["replays.menu.sources"].waitForExistence(timeout: 5))
        tap("replays.menu.close")
        tap("replays.source")
        tap("replays.menu.close")
        tap("replays.source")
        tap("replays.source.1")
        XCTAssertTrue(app.buttons["replays.play"].waitForExistence(timeout: 5))
        tap("replays.more")
        tap("replays.menu.close")
        XCTAssertTrue(app.buttons["replays.play"].waitForExistence(timeout: 5))
    }

    @MainActor func testTapSlideAndHoldToReorder() {
        continueAfterFailure = false
        let app = XCUIApplication()
        app.launchArguments = ["--torve-functional-review"]
        XCUIDevice.shared.orientation = .portrait
        app.launch()
        let home = app.buttons["tab.home"]
        let search = app.buttons["tab.search"]
        let settings = app.buttons["tab.settings"]
        XCTAssertTrue(settings.waitForExistence(timeout: 15))

        settings.tap()
        XCTAssertTrue(settings.isSelected)
        settings.press(forDuration: 0.05, thenDragTo: search)
        XCTAssertTrue(search.isSelected)
        settings.tap()

        let original = search.frame.midX
        let destination = home.frame.midX
        search.press(forDuration: 0.65, thenDragTo: home)
        XCTAssertTrue(settings.isSelected)
        XCTAssertEqual(search.frame.midX, destination, accuracy: 2)
        app.terminate()
        app.launch()
        XCTAssertTrue(search.waitForExistence(timeout: 15))
        XCTAssertEqual(search.frame.midX, destination, accuracy: 2)

        // Restore the starting order regardless of the initial tab positions.
        let target = search.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.5))
            .withOffset(CGVector(dx: original - destination, dy: 0))
        search.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.5))
            .press(forDuration: 0.65, thenDragTo: target)
        XCTAssertEqual(search.frame.midX, original, accuracy: 2)
        search.tap()
        XCTAssertTrue(search.isSelected)
    }
}
#endif
