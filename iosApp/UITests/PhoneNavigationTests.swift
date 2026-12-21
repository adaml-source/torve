#if os(iOS)
import XCTest

final class PhoneNavigationTests: XCTestCase {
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
