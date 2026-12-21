#if os(tvOS)
import XCTest

final class TVSeeAllCaptionTests: XCTestCase {
    func testCompleteRowsStayBelowHeroWhileMovingBothDirections() {
        continueAfterFailure = false
        let app = XCUIApplication()
        // The existing owner's catalogue is read-only; no account or layout changes.
        app.launchArguments = ["--torve-functional-review", "--torve-connected-audit=shows", "--torve-grid-caption-review", "--torve-standard-browse-review"]
        app.launch()
        let cards = app.buttons.matching(NSPredicate(format: "identifier BEGINSWITH 'seeAll.result.'"))
        XCTAssertTrue(cards.firstMatch.waitForExistence(timeout: 45))
        let viewport = app.scrollViews["grid.seeAll.results"]
        XCTAssertTrue(viewport.exists)
        let panel = app.descendants(matching: .any).matching(identifier: "seeAll.sideHero").firstMatch
        XCTAssertTrue(panel.exists)
        let panelFrame = panel.frame
        XCTAssertGreaterThanOrEqual(panelFrame.minX, viewport.frame.maxX + 24)
        XCTAssertEqual(panelFrame.minY, viewport.frame.minY, accuracy: 2)
        var previous: String?
        for step in 0..<7 {
            if step > 0 { XCUIRemote.shared.press(step < 5 ? .down : .up) }
            // Wait for the short row alignment to finish before measuring captions.
            Thread.sleep(forTimeInterval: 0.45)
            guard let focused = cards.allElementsBoundByIndex.first(where: { $0.hasFocus }) else {
                XCTFail("A poster must retain focus"); return
            }
            let visible = viewport.frame
            let title = app.staticTexts.matching(NSPredicate(format: "label == %@", focused.label))
                .allElementsBoundByIndex.first { $0.frame.minY >= visible.minY && $0.frame.width > 0 }
            XCTAssertNotNil(title, "The focused poster's caption must be visible")
            if let title {
                XCTAssertLessThanOrEqual(title.frame.maxY, visible.maxY - 2, "The caption must fit completely below its poster")
            }
            XCTAssertGreaterThanOrEqual(focused.frame.minY, visible.minY - 2, "Posters must stay below the fixed hero")
            if let previous, previous != focused.label {
                let oldCaptions = app.staticTexts.matching(NSPredicate(format: "label == %@", previous)).allElementsBoundByIndex
                XCTAssertFalse(oldCaptions.contains { $0.frame.intersection(visible).height > 2 && $0.frame.minY < focused.frame.minY }, "Previous-row captions must clear the visible grid")
            }
            previous = focused.label
            XCTAssertEqual(panel.frame, panelFrame, "Details must stay fixed while poster rows scroll")
            let shot = XCTAttachment(screenshot: app.screenshot()); shot.name = "see-all-complete-row-\(step)"
            shot.lifetime = .keepAlways; add(shot)
        }
    }
}
#endif
