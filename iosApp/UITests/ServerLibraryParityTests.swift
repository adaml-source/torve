#if os(tvOS)
import XCTest

/// Real remote focus and production views/adapters; every account and server is an isolated fixture.
final class ServerLibraryParityTests: XCTestCase {
    private var app: XCUIApplication!
    override func setUpWithError() throws { continueAfterFailure = false; app = XCUIApplication() }
    private func launch(_ provider: String, german: Bool = false) {
        app.terminate()
        app.launchArguments = ["--torve-functional-review", "--torve-tvos-catchup-review", "--torve-connected-fixture", "--torve-tv-server-fixture",
            "--torve-tv-server-review=" + provider, "--torve-player-diagnostics", "-AppleLanguages", "(en)", "-AppleLocale", "en_US"]
        if german { app.launchArguments += ["--torve-tv-server-german"] }
        app.launch()
        XCTAssertTrue(app.buttons["server.item.10"].waitForExistence(timeout: 45), app.debugDescription)
    }
    private func select(_ element: XCUIElement, direction: XCUIRemote.Button = .right, limit: Int = 18, activate: Bool = true) {
        XCTAssertTrue(element.waitForExistence(timeout: 15))
        for _ in 0..<limit {
            if element.hasFocus { break }
            XCUIRemote.shared.press(direction)
        }
        XCTAssertTrue(element.hasFocus, "Remote focus must reach \(element.identifier)")
        if activate { XCUIRemote.shared.press(.select) }
    }
    private func capture(_ name: String) {
        let image = XCTAttachment(screenshot: app.screenshot()); image.name = name; image.lifetime = .keepAlways; add(image)
    }
    func testAllProvidersOpenRichDetailsSaveActionsAndRestorePosterFocus() {
        for provider in ["plex", "jellyfin", "emby"] {
            launch(provider)
            let movie = app.buttons["server.item.10"]
            XCTAssertGreaterThan(movie.frame.height, 240)
            if provider == "plex" {
                expectation(for: NSPredicate(format: "value CONTAINS %@", "8.8"), evaluatedWith: movie)
                waitForExpectations(timeout: 15)
                capture("plex-cached-enriched-poster-rating")
            }
            select(movie, direction: .down)
            XCTAssertTrue(app.staticTexts["server.detail.title"].waitForExistence(timeout: 20))
            XCTAssertEqual(app.staticTexts["server.detail.title"].label, "Northbound")
            XCTAssertTrue(app.staticTexts["server.detail.synopsis"].exists)
            let favorite = app.buttons["library.server.favorite"]
            expectation(for: NSPredicate(format: "enabled == true"), evaluatedWith: favorite)
            waitForExpectations(timeout: 15)
            capture(provider + "-server-rich-detail")
            select(favorite)
            expectation(for: NSPredicate(format: "label CONTAINS %@", "Favorited"), evaluatedWith: favorite)
            waitForExpectations(timeout: 10)
            XCUIRemote.shared.press(.select)
            let watched = app.buttons["library.server.watched"]
            let expectedWatched = watched.label == "Watched" ? "Mark watched" : "Watched"
            select(watched)
            expectation(for: NSPredicate(format: "label == %@", expectedWatched), evaluatedWith: watched)
            waitForExpectations(timeout: 10)
            XCUIRemote.shared.press(.menu)
            XCTAssertTrue(movie.waitForExistence(timeout: 15))
            expectation(for: NSPredicate(format: "hasFocus == true"), evaluatedWith: movie)
            waitForExpectations(timeout: 15)
            capture(provider + "-poster-focus-restored")
        }
    }
    func testGlobalSearchFindsOtherLibrariesAndGroupsMovieAndShowResults() {
        launch("plex")
        XCUIRemote.shared.press(.up)
        select(app.buttons["server.search.open"])
        select(app.buttons["library.server.search"], direction: .down)
        let field = app.textFields.firstMatch
        XCTAssertTrue(field.waitForExistence(timeout: 10)); field.typeText("North\n")
        XCTAssertTrue(app.staticTexts["server.search.scope"].waitForExistence(timeout: 10))
        XCTAssertTrue(app.buttons["server.item.30"].waitForExistence(timeout: 15), "Movies 4K must be searched while the Movies library is selected")
        XCTAssertTrue(app.buttons["server.item.20"].exists)
        XCTAssertTrue(app.staticTexts["Movies"].exists); XCTAssertTrue(app.staticTexts["TV Shows"].exists)
        capture("plex-all-library-search-groups")
    }
    func testServerTrackChoiceReachesRetainedPlayerAndEnablesSubtitleSearch() {
        launch("plex"); select(app.buttons["server.item.10"], direction: .down)
        let audio = app.buttons["server.detail.audio"]
        XCTAssertTrue(audio.waitForExistence(timeout: 15))
        select(audio, direction: .down)
        select(app.buttons["server.track.12"], direction: .down)
        select(app.buttons["server.detail.subtitles"], direction: .right)
        select(app.buttons["server.track.21"], direction: .down)
        expectation(for: NSPredicate(format: "hasFocus == true"), evaluatedWith: app.buttons["server.detail.subtitles"])
        waitForExpectations(timeout: 10)
        select(audio, direction: .left, activate: false)
        select(app.buttons["library.server.watch"], direction: .up)
        let state = app.descendants(matching: .any)["player.review.state"]
        XCTAssertTrue(state.waitForExistence(timeout: 20))
        expectation(for: NSPredicate { object, _ in
            guard let element = object as? XCUIElement, let value = element.value as? String else { return false }
            let parts = value.split(separator: ";").map(String.init)
            let position = parts.first { $0.hasPrefix("position=") }.flatMap { Double($0.dropFirst("position=".count)) } ?? 0
            let germanAudio = value.range(of: #";audioLanguage=(de|deu|ger)(;|$)"#, options: .regularExpression) != nil
            let germanSubtitles = value.range(of: #";subtitleLanguage=(de|deu|ger)(;|$)"#, options: .regularExpression) != nil
            return position > 6 && value.contains("failed=false") && value.contains("subtitleContext=true") && value.contains("subtitlesOff=false") && germanAudio && germanSubtitles
        }, evaluatedWith: state)
        waitForExpectations(timeout: 35)
        capture("server-selected-tracks-in-native-player")
    }
    func testPlexShowSeasonEpisodeBrowsingAndPlayback() {
        launch("plex")
        XCUIRemote.shared.press(.up)
        select(app.buttons["server.library"])
        select(app.buttons["server.library.option.3"], direction: .down)
        select(app.buttons["server.item.20"], direction: .down)
        XCTAssertTrue(app.staticTexts["server.detail.title"].waitForExistence(timeout: 15))
        select(app.buttons["server.child.21"], direction: .down)
        select(app.buttons["server.child.22"], direction: .down)
        XCTAssertTrue(app.staticTexts["server.detail.title"].waitForExistence(timeout: 15))
        XCTAssertEqual(app.staticTexts["server.detail.title"].label, "The crossing")
        capture("plex-episode-detail-after-season-navigation")
        select(app.buttons["library.server.watch"], direction: .up)
        let state = app.descendants(matching: .any)["player.review.state"]
        XCTAssertTrue(state.waitForExistence(timeout: 20))
        expectation(for: NSPredicate { object, _ in
            guard let value = (object as? XCUIElement)?.value as? String else { return false }
            let position = value.split(separator: ";").first { $0.hasPrefix("position=") }.flatMap { Double($0.dropFirst(9)) } ?? 0
            return position > 1 && value.contains("failed=false") && value.contains("subtitleContext=true")
        }, evaluatedWith: state)
        waitForExpectations(timeout: 35)
    }
    func testPlexTrailerActuallyPlays() {
        launch("plex"); select(app.buttons["server.item.10"], direction: .down)
        select(app.buttons["library.server.trailer"])
        let state = app.descendants(matching: .any)["player.review.state"]
        XCTAssertTrue(state.waitForExistence(timeout: 20))
        expectation(for: NSPredicate { object, _ in
            guard let value = (object as? XCUIElement)?.value as? String else { return false }
            let position = value.split(separator: ";").first { $0.hasPrefix("position=") }.flatMap { Double($0.dropFirst(9)) } ?? 0
            return position > 1 && value.contains("failed=false")
        }, evaluatedWith: state)
        waitForExpectations(timeout: 35)
        capture("plex-server-trailer-actual-playback")
    }
    func testPlexActorNavigationAndParallax() {
        launch("plex"); select(app.buttons["server.item.10"], direction: .down)
        let title = app.staticTexts["server.detail.title"]
        XCTAssertTrue(title.waitForExistence(timeout: 10))
        let backdrop = app.descendants(matching: .any)["server.detail.backdrop"]
        XCTAssertTrue(backdrop.exists)
        func number(_ key: String) -> Double {
            let value = backdrop.value as? String ?? ""
            return value.split(separator: ";").first { $0.hasPrefix(key + "=") }.flatMap { Double($0.dropFirst(key.count + 1)) } ?? 0
        }
        let contentY = number("content"), offset = number("offset")
        let actor = app.buttons["server.actor.1"]
        select(app.buttons["server.trailer.100"], direction: .down, activate: false)
        let contentTravel = abs(number("content") - contentY), parallaxTravel = abs(number("offset") - offset)
        XCTAssertGreaterThan(contentTravel, 30)
        XCTAssertGreaterThan(parallaxTravel, contentTravel * 0.2)
        XCTAssertLessThan(parallaxTravel, contentTravel * 0.4)
        capture("plex-scrolling-parallax-and-cast-focus")
        select(actor, direction: .up)
        XCTAssertTrue(app.buttons["server.item.10"].waitForExistence(timeout: 15))
        XCTAssertTrue(app.staticTexts["Alex Shore"].exists)
        capture("plex-actor-server-credits")
        XCUIRemote.shared.press(.menu)
        expectation(for: NSPredicate(format: "hasFocus == true"), evaluatedWith: actor)
        waitForExpectations(timeout: 15)
    }
    func testTranslationsAndSearchFiltersUseTheChosenLanguage() {
        launch("plex", german: true)
        XCUIRemote.shared.press(.up)
        select(app.buttons["library.server.filter"])
        XCTAssertTrue(app.descendants(matching: .any)["library.server.filters.dialog"].waitForExistence(timeout: 10))
        XCTAssertTrue(app.buttons["library.server.filters.Release year from"].label.contains("Erscheinungsjahr"))
        capture("plex-server-search-filters-german")
        XCUIRemote.shared.press(.menu)
        select(app.buttons["server.item.10"], direction: .down)
        XCTAssertTrue(app.buttons["library.server.favorite"].waitForExistence(timeout: 15))
        XCTAssertEqual(app.buttons["library.server.favorite"].label, "Favorit")
        XCTAssertTrue(app.buttons["server.detail.subtitles"].waitForExistence(timeout: 15))
        XCTAssertEqual(app.buttons["server.detail.subtitles"].label, "Untertitel")
        capture("plex-server-actions-german")
    }
}
#endif
