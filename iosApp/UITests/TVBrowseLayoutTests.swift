#if os(tvOS)
import XCTest

final class TVBrowseLayoutTests: XCTestCase {
    private let remote = XCUIRemote.shared
    override func tearDown() {
        if testRun?.hasSucceeded == false {
            let tree = XCTAttachment(string: XCUIApplication().debugDescription)
            tree.name = "browse-focus-hierarchy"; tree.lifetime = .keepAlways; add(tree)
        }
        let shot = XCTAttachment(screenshot: XCUIApplication().screenshot())
        shot.name = name; shot.lifetime = .keepAlways; add(shot)
        super.tearDown()
    }
    private func launch(_ route: String, extras: [String] = [], preview: Bool = false) -> XCUIApplication {
        continueAfterFailure = false
        let app = XCUIApplication()
        app.launchArguments = ["--torve-functional-review", "--torve-connected-audit=" + route,
            preview ? "--torve-preview-browse-review" : "--torve-standard-browse-review"] + extras
        app.launch(); return app
    }
    private func capture(_ app: XCUIApplication, _ name: String) {
        let shot = XCTAttachment(screenshot: app.screenshot()); shot.name = name
        shot.lifetime = .keepAlways; add(shot)
    }
    private func checkRenderedPoster(_ app: XCUIApplication, _ poster: XCUIElement) {
        // Accessibility frames alone can survive SwiftUI's lazy drawing bug.
        // Check that the actual visible artwork contains image detail as well.
        guard let image = app.screenshot().image.cgImage else {
            XCTFail("Could not inspect the rendered poster"); return
        }
        let scaleX = CGFloat(image.width) / app.frame.width, scaleY = CGFloat(image.height) / app.frame.height
        let bounds = poster.frame.insetBy(dx: 12, dy: 24)
        let region = CGRect(x: bounds.minX * scaleX, y: bounds.minY * scaleY,
                            width: bounds.width * scaleX, height: bounds.height * scaleY)
        guard let crop = image.cropping(to: region) else { XCTFail("Poster is outside the screen"); return }
        var pixels = [UInt8](repeating: 0, count: 64 * 64 * 4)
        let rendered = pixels.withUnsafeMutableBytes { storage -> Bool in
            guard let context = CGContext(data: storage.baseAddress, width: 64, height: 64,
                bitsPerComponent: 8, bytesPerRow: 256, space: CGColorSpaceCreateDeviceRGB(),
                bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue | CGBitmapInfo.byteOrder32Big.rawValue) else { return false }
            context.draw(crop, in: CGRect(x: 0, y: 0, width: 64, height: 64)); return true
        }
        XCTAssertTrue(rendered)
        var light = 0
        for row in stride(from: 4, to: 64, by: 8) { for column in stride(from: 4, to: 64, by: 8) {
            let offset = (row * 64 + column) * 4
            if max(pixels[offset], pixels[offset + 1], pixels[offset + 2]) > 55 { light += 1 }
        } }
        XCTAssertGreaterThan(light, 4, "A focused poster must be drawn, not only present in accessibility")
    }
    private func checkPane(_ app: XCUIApplication, grid: XCUIElement, id: String) -> CGRect {
        let panel = app.descendants(matching: .any).matching(identifier: id).firstMatch
        XCTAssertTrue(panel.waitForExistence(timeout: 20))
        XCTAssertTrue(grid.exists)
        Thread.sleep(forTimeInterval: 0.4)
        XCTAssertGreaterThanOrEqual(panel.frame.minX, grid.frame.maxX + 24)
        XCTAssertEqual(panel.frame.minY, grid.frame.minY, accuracy: 16)
        XCTAssertGreaterThan(panel.frame.height, 500)
        return panel.frame
    }
    func testLibraryWholeRowsAndFixedSideDetails() {
        let app = launch("library")
        let cards = app.buttons.matching(NSPredicate(format: "identifier BEGINSWITH 'library.result.'"))
        XCTAssertTrue(cards.firstMatch.waitForExistence(timeout: 40))
        let grid = app.scrollViews["library.posterGrid"]
        let panelFrame = checkPane(app, grid: grid, id: "library.sideHero")
        for _ in 0..<4 {
            if cards.allElementsBoundByIndex.contains(where: { $0.hasFocus }) { break }
            remote.press(.down)
        }
        var previous: String?
        for step in 0..<7 {
            if step > 0 { remote.press(step < 5 ? .down : .up) }
            Thread.sleep(forTimeInterval: 0.45)
            guard let focused = cards.allElementsBoundByIndex.first(where: { $0.hasFocus }) else {
                XCTFail("Library posters must retain focus"); return
            }
            XCTAssertGreaterThanOrEqual(focused.frame.minY, grid.frame.minY - 2)
            XCTAssertLessThanOrEqual(focused.frame.maxY, grid.frame.maxY - 30)
            // Enrichment can change a title between snapshots; follow the
            // stable card identifier rather than comparing two label reads.
            let caption = app.staticTexts.matching(identifier: focused.identifier)
                .allElementsBoundByIndex.first { $0.frame.minY >= grid.frame.minY && $0.frame.maxX <= grid.frame.maxX }
            XCTAssertNotNil(caption)
            if let caption { XCTAssertLessThanOrEqual(caption.frame.maxY, grid.frame.maxY - 2) }
            if let previous, previous != focused.identifier {
                XCTAssertFalse(app.staticTexts.matching(identifier: previous).allElementsBoundByIndex.contains {
                    $0.frame.maxX <= grid.frame.maxX && $0.frame.intersection(grid.frame).height > 2 && $0.frame.minY < focused.frame.minY
                }, "Previous-row captions must clear the grid")
            }
            previous = focused.identifier
            XCTAssertEqual(checkPane(app, grid: grid, id: "library.sideHero"), panelFrame)
            if step == 0 || step == 4 || step == 6 { capture(app, "library-side-details-row-\(step)") }
        }
    }
    func testContinueWatchingKeepsEpisodeAndProgressCards() {
        let app = launch("library", extras: ["--torve-library-layout-review=continue"])
        let cards = app.buttons.matching(NSPredicate(format: "identifier BEGINSWITH 'library.result.'"))
        XCTAssertTrue(cards.firstMatch.waitForExistence(timeout: 40))
        let grid = app.scrollViews["library.posterGrid"]
        _ = checkPane(app, grid: grid, id: "library.sideHero")
        for _ in 0..<4 {
            if cards.allElementsBoundByIndex.contains(where: { $0.hasFocus }) { break }
            remote.press(.down)
        }
        XCTAssertTrue(cards.allElementsBoundByIndex.contains(where: { $0.hasFocus }))
        capture(app, "continue-watching-side-details")
        remote.press(.down); Thread.sleep(forTimeInterval: 0.45)
        if let focused = cards.allElementsBoundByIndex.first(where: { $0.hasFocus }) {
            XCTAssertGreaterThanOrEqual(focused.frame.minY, grid.frame.minY - 2)
            XCTAssertLessThanOrEqual(focused.frame.maxY, grid.frame.maxY)
        } else { XCTFail("Continue Watching must retain focus") }
    }
    func testMovieAndShowShelvesUseFixedSideDetails() {
        for route in ["movies", "shows"] {
            let app = launch(route)
            let grid = app.scrollViews["catalog.posterArea"]
            let panelFrame = checkPane(app, grid: grid, id: "catalog.sideHero")
            let featured = app.buttons.matching(NSPredicate(format: "identifier BEGINSWITH 'spotlight.catalogue.featured_'"))
            XCTAssertTrue(featured.firstMatch.waitForExistence(timeout: 40))
            let featuredFocus = XCTNSPredicateExpectation(predicate: NSPredicate { _, _ in
                featured.allElementsBoundByIndex.contains { $0.hasFocus }
            }, object: nil)
            XCTAssertEqual(XCTWaiter.wait(for: [featuredFocus], timeout: 15), .completed)
            XCTAssertGreaterThan(featured.firstMatch.frame.width, 500)
            capture(app, route + "-featured-at-top")
            remote.press(.down)
            let cards = app.buttons.matching(NSPredicate(format: "identifier BEGINSWITH 'media.card.'"))
            XCTAssertTrue(cards.firstMatch.waitForExistence(timeout: 40))
            let initialFocus = XCTNSPredicateExpectation(predicate: NSPredicate { _, _ in
                cards.allElementsBoundByIndex.contains { $0.hasFocus }
            }, object: nil)
            XCTAssertEqual(XCTWaiter.wait(for: [initialFocus], timeout: 15), .completed)
            Thread.sleep(forTimeInterval: 0.6)
            capture(app, route + "-side-details-before-navigation")
            for step in 0..<5 {
                remote.press(step < 3 ? .down : .up); Thread.sleep(forTimeInterval: 0.8)
                guard let focused = cards.allElementsBoundByIndex.first(where: { $0.hasFocus }) else {
                    XCTFail("A catalogue poster must remain focused"); return
                }
                XCTAssertGreaterThanOrEqual(focused.frame.minY, grid.frame.minY - 2)
                XCTAssertLessThan(focused.frame.maxY, grid.frame.maxY)
                checkRenderedPoster(app, focused)
                let label = focused.label.replacingOccurrences(of: ", [0-9]{4}$", with: "", options: .regularExpression)
                let caption = app.staticTexts.matching(NSPredicate(format: "label == %@", label)).allElementsBoundByIndex.first {
                    $0.frame.minY >= focused.frame.maxY && $0.frame.maxX <= grid.frame.maxX
                }
                XCTAssertNotNil(caption, "The complete caption must remain below the focused poster")
                if let caption { XCTAssertLessThanOrEqual(caption.frame.maxY, grid.frame.maxY - 2) }
                capture(app, route + "-side-details-after-down")
            }
            XCTAssertEqual(checkPane(app, grid: grid, id: "catalog.sideHero"), panelFrame)
            capture(app, route + "-side-details")
        }
    }
    func testFocusPreviewStillHasContentWithoutSeparateHero() {
        for route in ["library", "movies"] {
            let app = launch(route, preview: true)
            if route == "movies" {
                let featured = app.buttons.matching(NSPredicate(format: "identifier BEGINSWITH 'spotlight.catalogue.featured_'"))
                XCTAssertTrue(featured.firstMatch.waitForExistence(timeout: 40))
            }
            let cards = app.buttons.matching(NSPredicate(format: "identifier BEGINSWITH 'spotlight.' AND NOT (identifier BEGINSWITH 'spotlight.catalogue.featured_')"))
            XCTAssertTrue(cards.firstMatch.waitForExistence(timeout: 40))
            XCTAssertFalse(app.descendants(matching: .any).matching(identifier: route == "library" ? "library.sideHero" : "catalog.sideHero").firstMatch.exists)
            for _ in 0..<3 { remote.press(.down); Thread.sleep(forTimeInterval: 0.3) }
            capture(app, route + "-focus-preview-preserved")
        }
    }
}
#endif
