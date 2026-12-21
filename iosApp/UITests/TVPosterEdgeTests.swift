#if os(tvOS)
import XCTest
final class TVPosterEdgeTests: XCTestCase {
    let remote = XCUIRemote.shared
    func testFirstPoster() {
        continueAfterFailure = false
        let app = XCUIApplication(bundleIdentifier: "com.torve.app")
        app.launchArguments = ["--torve-tvos-catchup-review","--torve-tv-home-opt-in","--torve-queue-review","--queue-page=home","-AppleLanguages","(en)","-AppleLocale","en_US"]
        app.launch()
        let posters = app.buttons.matching(NSPredicate(format: "identifier BEGINSWITH 'media.card.' OR identifier BEGINSWITH 'spotlight.'"))
        XCTAssertTrue(posters.firstMatch.waitForExistence(timeout: 35))
        let first = posters.firstMatch
        for _ in 0..<4 {
            if first.hasFocus { break }
            remote.press(.down)
        }
        XCTAssertTrue(first.hasFocus)
        let id = first.identifier
        remote.press(.left)
        remote.press(.left)
        XCTAssertTrue(app.buttons[id].hasFocus, "Left must keep the first poster focused")
        remote.press(.right)
        XCTAssertFalse(app.buttons[id].hasFocus)
        remote.press(.left)
        XCTAssertTrue(app.buttons[id].hasFocus)
        remote.press(.menu)
        let menu = app.buttons["menu.home"]
        XCTAssertTrue(menu.wait(for: \.hasFocus, toEqual: true, timeout: 4))
    }
}
#endif
