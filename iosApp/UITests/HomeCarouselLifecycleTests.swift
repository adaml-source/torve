#if os(iOS)
import XCTest

final class HomeCarouselLifecycleTests: XCTestCase {
    private func wait(_ element: XCUIElement, contains text: String, timeout: TimeInterval = 60) {
        expectation(for: NSPredicate(format: "label CONTAINS %@", text), evaluatedWith: element)
        waitForExpectations(timeout: timeout)
    }
    private func capture(_ name: String, _ app: XCUIApplication) {
        let shot = XCTAttachment(screenshot: app.screenshot()); shot.name = name; shot.lifetime = .keepAlways; add(shot)
    }
    func testLiveProviderInFullHomeFromColdLaunch() {
        continueAfterFailure = false
        let app = XCUIApplication()
        app.launchArguments = ["--torve-functional-review", "--torve-provider-language-review", "--torve-language-account",
            "--torve-metadata-live-review", "--torve-home-carousel-lifecycle-review", "--torve-home-carousel-live",
            "-AppleLanguages", "(en)", "-AppleLocale", "en_US"]
        app.launch()
        let state = app.staticTexts["home.carousel.reviewState"]
        XCTAssertTrue(state.waitForExistence(timeout: 90), app.staticTexts["homeLifecycle.failure"].label)
        capture("full-home-first-visible-carousel", app)
        XCTAssertTrue(app.buttons["home.carousel.page.6"].waitForExistence(timeout: 90))
        for index in [0, 1, 2, 3, 4, 5, 6, 0] {
            app.buttons["home.carousel.page.\(index)"].tap()
            wait(state, contains: "|backdrop|")
            let label = app.buttons["home.carousel.page.\(index)"].label
            let title = String(label.split(separator: ":", maxSplits: 1)[1]).trimmingCharacters(in: .whitespaces)
            if ["Madden", "Vienna Game", "A Talent for Murder"].contains(title) {
                wait(state, contains: "|logo|")
            }
            expectation(for: NSPredicate(format: "label == %@", title), evaluatedWith: app.buttons["home.hero"])
            waitForExpectations(timeout: 5)
            capture("full-home-live-title-\(index)", app)
        }
        app.buttons.matching(NSPredicate(format: "label == %@", "Settings")).firstMatch.tap()
        app.buttons.matching(NSPredicate(format: "label == %@", "Home")).firstMatch.tap()
        wait(state, contains: "|backdrop|")
        capture("full-home-returned-from-settings", app)
        let before = state.label.components(separatedBy: "|").first!
        let scroll = app.scrollViews.firstMatch
        scroll.swipeDown()
        for _ in 0..<6 {
            app.buttons["home.carousel.page.0"].tap()
            XCTAssertTrue(state.label.contains("|backdrop|"), "A loaded Home card became blank during refresh")
            XCTAssertEqual(state.label.components(separatedBy: "|").first, before, "Home replaced the current title during refresh")
            Thread.sleep(forTimeInterval: 0.3)
        }
        capture("full-home-after-refresh", app)
    }
}
#endif
