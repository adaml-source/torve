#if os(iOS)
import XCTest

/// Production Home, Up Next page and Home layout with the isolated local viewing queue.
final class ContinueWatchingPageTests: XCTestCase {
    private var app: XCUIApplication!

    override func setUpWithError() throws {
        continueAfterFailure = false
        app = XCUIApplication()
        app.launchArguments = ["--torve-functional-review", "--torve-continue-watching-review", "--torve-queue-review",
            "-AppleLanguages", "(en)", "-AppleLocale", "en_US"]
        app.launch()
    }

    private func capture(_ name: String) {
        let image = XCTAttachment(screenshot: app.screenshot())
        image.name = name; image.lifetime = .keepAlways; add(image)
    }

    private func scroll(to element: XCUIElement, swipes: Int = 12) {
        for _ in 0..<swipes where !(element.exists && element.isHittable) { app.swipeUp(velocity: .slow) }
    }

    func testUpNextSeeAllShowsPictureCards() {
        let seeAll = app.buttons["shelf.seeAll.Up Next"]
        XCTAssertTrue(app.descendants(matching: .any)["tab.settings"].firstMatch.waitForExistence(timeout: 60))
        scroll(to: seeAll)
        XCTAssertTrue(seeAll.waitForExistence(timeout: 20))
        capture("home-up-next")
        seeAll.tap()
        XCTAssertTrue(app.navigationBars["Up Next"].waitForExistence(timeout: 10))
        let first = app.buttons["resume.local-review-Talent"], second = app.buttons["resume.local-review-Vienna"]
        XCTAssertTrue(first.waitForExistence(timeout: 20))
        XCTAssertTrue(second.exists)
        // Two columns of cards, not one title per line.
        XCTAssertEqual(first.frame.minY, second.frame.minY, accuracy: 2)
        XCTAssertLessThan(first.frame.maxX, second.frame.minX + 1)
        XCTAssertTrue(second.label.contains("S1 E3"))
        capture("up-next-page")
        let last = app.buttons["resume.local-review-Charge"]
        scroll(to: last, swipes: 4)
        XCTAssertTrue(last.exists)
        capture("up-next-page-end")
        app.navigationBars.buttons.firstMatch.tap()
        XCTAssertTrue(seeAll.waitForExistence(timeout: 10))
    }

    func testHomeLayoutExplainsTheSharedRowOnlyWhileBothAreOn() {
        let menu = app.descendants(matching: .any)["tab.settings"].firstMatch
        XCTAssertTrue(menu.waitForExistence(timeout: 60)); menu.tap()
        let customize = app.buttons["Customize Home"]
        XCTAssertTrue(customize.waitForExistence(timeout: 10)); customize.tap()
        let note = app.staticTexts["home.layout.sharedRow.CONTINUE_WATCHING"]
        scroll(to: note)
        XCTAssertTrue(note.waitForExistence(timeout: 10))
        capture("home-layout-shared-row")
        let toggle = app.switches["home.layout.section.CONTINUE_WATCHING"].firstMatch
        XCTAssertTrue(toggle.exists)
        let control = toggle.switches.firstMatch.exists ? toggle.switches.firstMatch : toggle
        control.tap()
        expectation(for: NSPredicate(format: "exists == false"), evaluatedWith: note)
        waitForExpectations(timeout: 10)
        capture("home-layout-one-row")
        // The choice is saved, and the other test needs both rows.
        control.tap()
        XCTAssertTrue(note.waitForExistence(timeout: 10))
    }
}
#endif
