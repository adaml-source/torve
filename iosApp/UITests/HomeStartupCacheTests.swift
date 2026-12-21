#if os(iOS)
import XCTest

final class HomeStartupCacheTests: XCTestCase {
    private let base = URL(string: "http://127.0.0.1:18403")!
    private func control(_ action: String) -> [String: Any] {
        let done = expectation(description: action)
        var result: [String: Any] = [:]
        URLSession.shared.dataTask(with: base.appendingPathComponent("control/" + action)) { data, _, _ in
            if let data { result = (try? JSONSerialization.jsonObject(with: data)) as? [String: Any] ?? [:] }
            done.fulfill()
        }.resume()
        wait(for: [done], timeout: 5); return result
    }
    private func wait(_ element: XCUIElement, contains text: String, timeout: TimeInterval = 30) {
        expectation(for: NSPredicate(format: "label CONTAINS %@", text), evaluatedWith: element)
        waitForExpectations(timeout: timeout)
    }
    private func capture(_ name: String, app: XCUIApplication) {
        let shot = XCTAttachment(screenshot: app.screenshot()); shot.name = name; shot.lifetime = .keepAlways; add(shot)
    }
    func testForceClosedHomeRestoresAllCachedCardsBeforeAnyNetworkResponse() {
        continueAfterFailure = false; _ = control("reset")
        let app = XCUIApplication()
        let flags = ["--torve-functional-review", "--torve-provider-language-review", "--torve-language-account",
            "--torve-metadata-live-review", "--torve-home-carousel-lifecycle-review", "--torve-home-startup-cache-review",
            "-AppleLanguages", "(en)", "-AppleLocale", "en_US"]
        app.launchArguments = flags; app.launch()
        let state = app.staticTexts["home.carousel.reviewState"]
        XCTAssertTrue(app.buttons["home.carousel.page.6"].waitForExistence(timeout: 60))
        var titles: [String] = []
        for index in 0..<7 {
            app.buttons["home.carousel.page.\(index)"].tap()
            let title = app.buttons["home.carousel.page.\(index)"].label
            wait(state, contains: "|backdrop|")
            if !title.contains("The Law of Beasts") { wait(state, contains: "|logo|") }
            if !title.contains("Avengers: Doomsday") { wait(state, contains: "IMDB:") }
            titles.append(title)
        }
        capture("startup-first-session-loaded", app: app)
        // This is a process termination; no in-memory view model or decoded
        // image survives. The server then withholds metadata AND image replies.
        app.terminate(); _ = control("block")
        app.launchArguments = flags + ["--torve-home-startup-warm"]
        let started = Date(); app.launch()
        let warm = app.staticTexts["home.carousel.reviewState"]
        XCTAssertTrue(app.buttons["home.carousel.page.6"].waitForExistence(timeout: 8))
        for index in 0..<7 {
            app.buttons["home.carousel.page.\(index)"].tap()
            wait(warm, contains: "|backdrop|", timeout: 5)
            if !titles[index].contains("The Law of Beasts") { wait(warm, contains: "|logo|", timeout: 5) }
            if !titles[index].contains("Avengers: Doomsday") { wait(warm, contains: "IMDB:", timeout: 5) }
            XCTAssertEqual(app.buttons["home.carousel.page.\(index)"].label, titles[index])
            capture("startup-warm-network-held-title-\(index)", app: app)
        }
        let stats = control("stats")
        XCTAssertEqual(stats["dataResponsesWhileBlocked"] as? Int, 0)
        let receipt: [String: Any] = ["warmJourneySeconds": Date().timeIntervalSince(started), "stats": stats]
        let attachment = XCTAttachment(data: try! JSONSerialization.data(withJSONObject: receipt, options: .prettyPrinted), uniformTypeIdentifier: "public.json")
        attachment.name = "startup-cache-network-proof"; attachment.lifetime = .keepAlways; add(attachment)
        _ = control("unblock")
    }
}
#endif
