#if os(iOS)
import XCTest

final class CarouselStabilityTests: XCTestCase {
    private func launch(_ flags: [String] = []) -> XCUIApplication {
        continueAfterFailure = false
        let app = XCUIApplication()
        app.launchArguments = ["--torve-functional-review", "--torve-provider-language-review", "--torve-language-account",
            "--torve-carousel-stability-review", "-AppleLanguages", "(en)", "-AppleLocale", "en_US"] + flags
        app.launch(); return app
    }
    private func wait(_ text: XCUIElement, contains value: String) {
        XCTAssertTrue(text.waitForExistence(timeout: 30))
        expectation(for: NSPredicate(format: "label CONTAINS %@", value), evaluatedWith: text)
        waitForExpectations(timeout: 15)
    }
    private func capture(_ name: String, app: XCUIApplication) {
        let shot = XCTAttachment(screenshot: app.screenshot()); shot.name = name; shot.lifetime = .keepAlways; add(shot)
    }
    private func displayedTitleMatchesPage(_ index: Int, app: XCUIApplication) {
        let label = app.buttons["home.carousel.page.\(index)"].label
        let expected = String(label.split(separator: ":", maxSplits: 1)[1]).trimmingCharacters(in: .whitespaces)
        expectation(for: NSPredicate(format: "label == %@", expected), evaluatedWith: app.buttons["home.hero"])
        waitForExpectations(timeout: 5)
    }
    func testAllSevenSlidesKeepTheirTitleArtworkAndImdbRatingOnRevisit() {
        let app = launch()
        wait(app.staticTexts["carouselReview.resolved"], contains: "7")
        let state = app.staticTexts["carouselReview.state"]
        for index in [0, 1, 2, 3, 4, 5, 6, 0, 3, 1, 6, 0] {
            app.buttons["home.carousel.page.\(index)"].tap()
            let rating = index % 2 == 0 ? "8.0" : "9.0"
            wait(state, contains: "hero-review-\(index)|backdrop|logo|IMDB:\(rating)")
            displayedTitleMatchesPage(index, app: app)
        }
        capture("carousel-returned-with-logo-and-imdb", app: app)
    }
    func testSlowMetadataFillsTheVisibleCardWithoutNeedingAnotherSwipe() {
        let app = launch(["--torve-carousel-slow"])
        let state = app.staticTexts["carouselReview.state"]
        wait(state, contains: "hero-review-0|backdrop|text|TMDB:6.0")
        capture("carousel-seed-visible-before-metadata", app: app)
        app.buttons["carouselReview.release"].tap()
        wait(app.staticTexts["carouselReview.resolved"], contains: "7")
        wait(state, contains: "hero-review-0|backdrop|logo|IMDB:8.0")
        let ready = state.label
        for _ in 0..<8 { XCTAssertEqual(state.label, ready); Thread.sleep(forTimeInterval: 0.15) }
        app.buttons["home.carousel.page.1"].tap(); wait(state, contains: "hero-review-1|backdrop|logo|IMDB:9.0")
        app.buttons["home.carousel.page.0"].tap(); wait(state, contains: "hero-review-0|backdrop|logo|IMDB:8.0")
        capture("carousel-late-result-fills-current-card", app: app)
    }
    func testMissingLogosUseStableTextWithoutLosingImdbRatings() {
        let app = launch(["--torve-carousel-missing-logo"])
        wait(app.staticTexts["carouselReview.resolved"], contains: "7")
        let state = app.staticTexts["carouselReview.state"]
        for index in [0, 1, 6, 0] {
            app.buttons["home.carousel.page.\(index)"].tap()
            wait(state, contains: "hero-review-\(index)|backdrop|text|IMDB:")
        }
        capture("carousel-missing-logo-readable-fallback", app: app)
    }
    func testLateBackdropShowsAReadyCardWithoutExposingAnEmptyTitleCard() {
        let app = launch(["--torve-carousel-slow-artwork"])
        let state = app.staticTexts["carouselReview.state"]
        wait(state, contains: "hero-review-0|no backdrop|logo|IMDB:8.0")
        XCTAssertFalse(app.buttons["home.hero"].exists)
        capture("carousel-delayed-backdrop-placeholder", app: app)
        app.buttons["carouselReview.release"].tap()
        wait(state, contains: "|backdrop|logo|IMDB:")
        let ready = state.label
        let index = Int(ready.components(separatedBy: "|")[0].split(separator: "-").last!)!
        let names = ["AURORA", "FALCON", "ORBIT", "NORTH STAR", "VELVET", "ECHO", "MARINER"]
        XCTAssertEqual(app.buttons["home.hero"].label, names[index])
        wait(app.staticTexts["carouselReview.resolved"], contains: "7")
        XCTAssertEqual(state.label, ready)
        capture("carousel-late-backdrop-recovered", app: app)
    }

    func testLateSeedBackdropsAppearWhileAllMetadataIsStillBlocked() {
        let app = launch(["--torve-carousel-slow", "--torve-carousel-slow-artwork"])
        let state = app.staticTexts["carouselReview.state"]
        wait(state, contains: "hero-review-0|no backdrop|text|TMDB:6.0")
        Thread.sleep(forTimeInterval: 2.5)
        app.buttons["carouselReview.releaseImages"].tap()
        for index in [0, 2, 4, 6] {
            app.buttons["home.carousel.page.\(index)"].tap()
            wait(state, contains: "hero-review-\(index)|backdrop|text|TMDB:6.0")
        }
        XCTAssertEqual(app.staticTexts["carouselReview.resolved"].label, "0")
        capture("carousel-late-seed-with-metadata-still-blocked", app: app)
    }

    func testSlowLogoCannotHoldTheBackdropOrImdbRatingAndFillsWithoutSwiping() {
        let app = launch(["--torve-carousel-slow-logos"])
        let state = app.staticTexts["carouselReview.state"]
        wait(state, contains: "hero-review-0|backdrop|text|IMDB:8.0")
        capture("carousel-rating-ready-before-logo", app: app)
        app.buttons["carouselReview.releaseLogos"].tap()
        wait(state, contains: "hero-review-0|backdrop|logo|IMDB:8.0")
        capture("carousel-logo-fills-without-navigation", app: app)
    }

    func testAutomaticRotationDoesNotShowCardsWithMissingBackdrops() {
        let app = launch(["--torve-carousel-auto", "--torve-carousel-only-first-backdrop"])
        let state = app.staticTexts["carouselReview.state"]
        wait(state, contains: "hero-review-0|backdrop|logo|IMDB:8.0")
        Thread.sleep(forTimeInterval: 9)
        XCTAssertTrue(state.label.contains("hero-review-0|backdrop|logo|IMDB:8.0"))
    }

    func testReplacingFeaturedTitlesUpdatesTheActualVisibleCardAndItsMetadata() {
        let app = launch()
        wait(app.staticTexts["carouselReview.resolved"], contains: "7")
        wait(app.staticTexts["carouselReview.state"], contains: "hero-review-0|backdrop|logo|IMDB:8.0")
        app.buttons["carouselReview.replaceItems"].tap()
        for index in [0, 1, 4, 0] {
            app.buttons["home.carousel.page.\(index)"].tap()
            wait(app.staticTexts["carouselReview.state"], contains: "hero-review-\(index + 2)|backdrop|logo|IMDB:")
            displayedTitleMatchesPage(index, app: app)
        }
        capture("carousel-replaced-cohort-visible-card-matches", app: app)
    }

    func testCapturedProviderRecordsLoadThroughTheRealResolverAndColdImageCache() {
        continueAfterFailure = false
        let app = XCUIApplication()
        app.launchArguments = ["--torve-functional-review", "--torve-provider-language-review", "--torve-language-account",
            "--torve-carousel-provider-review", "--torve-metadata-live-review", "-AppleLanguages", "(en)", "-AppleLocale", "en_US"]
        app.launch()
        let state = app.staticTexts["carouselProvider.state"]
        XCTAssertTrue(state.waitForExistence(timeout: 30), app.staticTexts["carouselProvider.failure"].label)
        let identities = app.staticTexts["carouselProvider.ids"].label.components(separatedBy: ",")
        XCTAssertEqual(identities.count, 7)
        XCTAssertTrue(app.buttons["home.carousel.page.6"].waitForExistence(timeout: 60))
        for index in 0..<7 {
            app.buttons["home.carousel.page.\(index)"].tap()
            wait(state, contains: identities[index] + "|backdrop|")
            // Avengers has no published IMDb score in the captured response.
            if index != 4 { wait(state, contains: "IMDB:") }
            // The captured provider fixture includes the exact tightly cropped
            // logos rejected by build 403, plus one genuinely absent logo.
            if index != 1 { wait(state, contains: "|logo|") }
            else { wait(state, contains: "|text|") }
            displayedTitleMatchesPage(index, app: app)
            capture("carousel-provider-title-\(index)", app: app)
        }
        for index in [6, 2, 3, 5, 0] {
            app.buttons["home.carousel.page.\(index)"].tap()
            wait(state, contains: identities[index] + "|backdrop|")
            wait(state, contains: "IMDB:")
        }
    }
}
#endif
