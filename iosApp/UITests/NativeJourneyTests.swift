import XCTest
import UIKit

/// These tests operate the actual production screens with public catalogue data.
/// Fixture-only checks are named explicitly; the public premium-boundary test runs without a bypass.
final class NativeJourneyTests: XCTestCase {
    private var app: XCUIApplication!
    override func setUpWithError() throws {
        continueAfterFailure = false
        app = XCUIApplication()
        app.launchArguments = ["--torve-functional-review"]
        #if os(iOS)
        if name.contains("testContinueWatching") {
            app.launchArguments += ["--torve-continue-watching-review", "-AppleLanguages", "(en)", "-AppleLocale", "en_US"]
        }
        if name.contains("testAppleHomeMinimumAndPosterGridOptions") {
            app.launchArguments += ["--torve-provider-language-review", "--torve-language-account", "--torve-grid-layout-review"]
        }
        if name.contains("testAppearanceLanguageUpdatesSettingsAndTabsAndPersists") {
            app.launchArguments += ["--torve-provider-language-review", "--torve-language-account", "--torve-appearance-review"]
        }
        if name.contains("testHomeLanguageLocalizesSavedTitlesAndPosters") {
            app.launchArguments += ["--torve-provider-language-review", "--torve-language-account", "--torve-home-language-review"]
        }
        #else
        if name.contains("testHomeLanguageLocalizesSavedTitlesAndPosters") {
            app.launchArguments += ["--torve-tvos-catchup-review", "--torve-home-language-review"]
        }
        #endif
        if name.contains("testPanda") { app.launchArguments.append("--torve-panda-indexer-review") }
        if name.contains("testSports") { app.launchArguments += ["--torve-panda-indexer-review", "--torve-sports-review"] }
        app.launch()
    }
    private func capture(_ name: String) {
        let image = XCTAttachment(screenshot: app.screenshot())
        image.name = name; image.lifetime = .keepAlways; add(image)
    }
    #if os(iOS)
    func testContinueWatchingNextEpisodeTargetsTheDisplayedEpisode() {
        let card = app.buttons["resume.tt5875444"]
        XCTAssertTrue(card.waitForExistence(timeout: 30))
        XCTAssertTrue(card.label.contains("S3 · E3"))
        card.tap()
        let opened = app.staticTexts["continueReview.opened"]
        XCTAssertTrue(opened.waitForExistence(timeout: 10))
        XCTAssertEqual(opened.label, "Opened 95480 S3E3")
        capture("continue-watching-next-episode")
    }
    func testContinueWatchingRemovalAndRestorationPreserveProgress() {
        let card = app.buttons["resume.tt5875444"]
        XCTAssertTrue(card.waitForExistence(timeout: 30))
        app.buttons["continueWatching.manage.tt5875444"].tap()
        let action = app.buttons["continueWatching.visibility"]
        XCTAssertTrue(action.waitForExistence(timeout: 10))
        expectation(for: NSPredicate(format: "enabled == true"), evaluatedWith: action)
        waitForExpectations(timeout: 10)
        XCTAssertTrue(action.label.contains("Remove from Continue Watching")); action.tap()
        expectation(for: NSPredicate(format: "exists == false"), evaluatedWith: card)
        waitForExpectations(timeout: 10)
        XCTAssertEqual(app.staticTexts["continueReview.saved"].value as? String, "S3E2 100/100")
        app.buttons["continueWatching.manageDetail"].tap()
        XCTAssertTrue(action.waitForExistence(timeout: 10))
        expectation(for: NSPredicate(format: "enabled == true"), evaluatedWith: action)
        waitForExpectations(timeout: 10)
        XCTAssertTrue(action.label.contains("Show in Continue Watching")); action.tap()
        XCTAssertTrue(card.waitForExistence(timeout: 10))
        XCTAssertEqual(app.staticTexts["continueReview.saved"].value as? String, "S3E2 100/100")
        capture("continue-watching-restored-progress-retained")
    }
    #endif
    func testHomeLanguageLocalizesSavedTitlesAndPosters() throws {
        func choose(_ identifier: String) {
            let button = app.buttons[identifier]
            #if os(iOS)
            XCTAssertTrue(button.waitForExistence(timeout: 20)); button.tap()
            #else
            selectTV(button, right: identifier != "homeReview.english", left: identifier == "homeReview.english")
            #endif
        }
        func germanCards() {
            XCTAssertTrue(app.staticTexts["Die Frau die singt - Incendies"].waitForExistence(timeout: 45))
            XCTAssertTrue(app.staticTexts["Der Pate - Teil II"].waitForExistence(timeout: 45))
            for (id, path) in [("46738", "/2oDvC2gNBhwoxhlasWBaS8byaZV.jpg"), ("240", "/cPCgXKNBn3bATMLes1uYRTCjTpY.jpg")] {
                let image = app.descendants(matching: .any).matching(identifier: "media.artwork.\(id)").firstMatch
                XCTAssertTrue(image.waitForExistence(timeout: 30))
                let german = NSPredicate(format: "value ENDSWITH %@", path)
                expectation(for: german, evaluatedWith: image)
                waitForExpectations(timeout: 30)
            }
            XCTAssertTrue(app.staticTexts["Meine Merkliste"].exists)
        }
        choose("homeReview.english")
        XCTAssertTrue(app.staticTexts["The Godfather Part II"].waitForExistence(timeout: 45))
        choose("homeReview.german"); germanCards()
        capture("production-home-german-imported-titles-and-posters")
        choose("homeReview.english")
        XCTAssertTrue(app.staticTexts["The Godfather Part II"].waitForExistence(timeout: 15))
        XCTAssertTrue(app.staticTexts["My Watchlist"].exists)
        choose("homeReview.german"); germanCards()
        choose("homeReview.rows")
        for heading in ["Demnächst", "Bestbewertet", "Als Nächstes", "Kommende Sendetermine", "Zuletzt angesehen", "Beliebte Schauspieler", "Geheimtipps", "Weil du diese Filme gesehen hast", "Weil du diese Serien gesehen hast"] {
            XCTAssertTrue(app.staticTexts[heading].waitForExistence(timeout: 5), "Missing localized Home heading: \(heading)")
        }
        #if os(iOS)
        XCTAssertTrue(app.staticTexts["Für diesen Bereich sind noch keine Titel verfügbar."].firstMatch.waitForExistence(timeout: 45))
        #endif
        capture("production-home-german-headings-and-empty-states")
    }
    func testAppleSubscriptionAllowsMoreThanFiveDevicesAndPreservesAccessChecks() throws {
        app.terminate()
        app.launchArguments = ["--torve-apple-device-review"]
        app.launch()
        let result = app.staticTexts["appleSubscription.contractResult"]
        XCTAssertTrue(result.waitForExistence(timeout: 15))
        XCTAssertEqual(result.label, "12 Apple devices accepted; expired, inactive, revoked and foreign access denied")
        capture("apple-unlimited-devices-contract")
    }
    #if os(iOS)
    func testDiscoveryShelvesOpenFocusedCollections() throws {
        XCTAssertTrue(app.tabBars.buttons["Movies"].waitForExistence(timeout: 20))
        app.tabBars.buttons["Movies"].tap()
        let trending = app.buttons["shelf.seeAll.Trending"]
        XCTAssertTrue(trending.waitForExistence(timeout: 45))
        XCTAssertFalse(app.buttons["grid.catalog_movie_all.columns"].exists, "Discovery should not mix a grid into its shelves")
        capture("upgrade-movies-discovery")
        trending.tap()
        let grid = app.buttons["grid.catalog_movie_all.columns"]
        XCTAssertTrue(grid.waitForExistence(timeout: 10))
        let popular = app.buttons["catalog.category.POPULAR"]
        popular.tap()
        XCTAssertTrue(app.navigationBars["Popular"].waitForExistence(timeout: 10))
        XCTAssertTrue(popular.isSelected)
        XCTAssertFalse(app.buttons["shelf.seeAll.Trending"].isHittable, "A category grid must not insert an unrelated Trending shelf")
        app.buttons["catalog.filters.open"].tap()
        XCTAssertTrue(app.buttons["catalog.genre"].waitForExistence(timeout: 5))
        app.buttons["Cancel"].tap()
        app.buttons["catalog.search.open"].tap()
        let field = app.searchFields.firstMatch
        XCTAssertTrue(field.waitForExistence(timeout: 5))
        field.typeText("Arrival\n")
        let result = app.buttons.matching(NSPredicate(format: "identifier BEGINSWITH %@ AND label CONTAINS[c] %@", "provider.title.", "Arrival")).firstMatch
        XCTAssertTrue(result.waitForExistence(timeout: 30))
        capture("upgrade-movie-collection-search")
        let closeSearch = app.buttons.matching(NSPredicate(format: "label IN %@", ["Close", "Cancel"])).firstMatch
        XCTAssertTrue(closeSearch.waitForExistence(timeout: 5))
        closeSearch.tap()
        app.navigationBars.buttons.firstMatch.tap()
        XCTAssertTrue(trending.waitForExistence(timeout: 10), "Back restores the discovery page")
        app.tabBars.buttons["TV Shows"].tap()
        XCTAssertTrue(trending.waitForExistence(timeout: 45))
        trending.tap()
        XCTAssertTrue(app.buttons["grid.catalog_tv_all.columns"].waitForExistence(timeout: 10))
        capture("upgrade-tv-collection")
    }

    func testSettingsDirectoryAndLibraryDefault() throws {
        XCTAssertTrue(app.tabBars.buttons["Library"].waitForExistence(timeout: 20))
        app.tabBars.buttons["Library"].tap()
        XCTAssertTrue(app.buttons["library.section.shows"].isSelected)
        XCTAssertTrue(app.buttons["tab.calendar"].waitForExistence(timeout: 10))
        app.tabBars.buttons["Home"].tap()
        app.buttons["home.settings"].tap()
        XCTAssertTrue(app.buttons["settings.profile"].waitForExistence(timeout: 10))
        capture("upgrade-settings-directory")
        for (group, destination) in [("account", "Account & profiles"), ("connections", "Connections"),
                                      ("appearance", "Appearance & discovery"), ("playback", "Playback"),
                                      ("downloads", "Downloads & storage"), ("advanced", "Advanced & support")] {
            openSettingsGroup(group)
            XCTAssertTrue(app.navigationBars[destination].waitForExistence(timeout: 10))
            if group == "playback" { XCTAssertTrue(app.switches["settings.autoplayNext"].exists) }
            if group == "appearance" {
                XCTAssertTrue(app.buttons["settings.theme"].exists)
                XCTAssertTrue(app.buttons["settings.homeLayout"].exists)
            }
            capture("upgrade-settings-\(group)")
            app.navigationBars.buttons.firstMatch.tap()
        }
    }

    private func openSettingsGroup(_ group: String) {
        let entry = app.buttons["settings.group.\(group)"]
        for _ in 0..<5 {
            if entry.exists && entry.isHittable { break }
            app.swipeUp()
        }
        XCTAssertTrue(entry.waitForExistence(timeout: 5) && entry.isHittable)
        entry.tap()
    }

    func testAppleHomeMinimumAndPosterGridOptions() throws {
        func open(_ id: String) {
            let button = app.buttons["gridReview.\(id)"]
            XCTAssertTrue(button.waitForExistence(timeout: 20)); button.tap()
        }
        func choose(_ page: String, _ count: Int) {
            let control = app.buttons["grid.\(page).columns"]
            XCTAssertTrue(control.waitForExistence(timeout: 10)); control.tap()
            let option = app.buttons[String(count)].firstMatch
            XCTAssertTrue(option.waitForExistence(timeout: 5)); option.tap()
            expectation(for: NSPredicate(format: "value == %@", String(count)), evaluatedWith: control)
            waitForExpectations(timeout: 5)
        }
        func returnToReview() {
            // Active iOS search hides the navigation bar. Relaunch also verifies
            // that the page-specific poster preference survives a cold start.
            app.terminate(); app.launch()
        }
        open("search")
        let search = app.textFields["search.query.field"]
        XCTAssertTrue(search.waitForExistence(timeout: 10)); search.tap(); search.typeText("Harry Potter")
        let results = app.buttons.matching(NSPredicate(format: "identifier BEGINSWITH 'search.result.'"))
        expectation(for: NSPredicate { _, _ in results.count >= 4 }, evaluatedWith: nil)
        waitForExpectations(timeout: 45)
        // Submit the query before checking the visible poster layout.
        search.typeText("\n")
        choose("search", 3)
        let first = (0..<3).map { results.element(boundBy: $0).frame }
        XCTAssertEqual(first[0].minY, first[1].minY, accuracy: 3)
        XCTAssertEqual(first[1].minY, first[2].minY, accuracy: 3)
        XCTAssertLessThan(first[0].midX, first[1].midX)
        XCTAssertLessThan(first[1].midX, first[2].midX)
        capture("production-search-three-posters-per-row")
        returnToReview()
        open("seeAll"); choose("seeAll", 2)
        let seeAllResults = app.buttons.matching(NSPredicate(format: "identifier BEGINSWITH 'seeAll.result.'"))
        expectation(for: NSPredicate { _, _ in seeAllResults.count >= 3 }, evaluatedWith: nil)
        waitForExpectations(timeout: 45)
        let pair = (0..<3).map { seeAllResults.element(boundBy: $0).frame }
        XCTAssertEqual(pair[0].minY, pair[1].minY, accuracy: 3)
        XCTAssertGreaterThan(pair[2].minY, pair[1].minY)
        capture("production-see-all-two-posters-per-row")
        returnToReview()
        open("search")
        XCTAssertEqual(app.buttons["grid.search.columns"].value as? String, "3")
        returnToReview()
        open("home")
        for id in ["popular-movies", "top-rated"] {
            let count = app.staticTexts["gridReview.home.count.\(id)"]
            expectation(for: NSPredicate { _, _ in (Int(count.label) ?? 0) >= 20 }, evaluatedWith: nil)
            waitForExpectations(timeout: 60)
        }
        capture("production-live-home-minimum-twenty")
        app.terminate(); app.launch()
        open("seeAll")
        XCTAssertEqual(app.buttons["grid.seeAll.columns"].value as? String, "2")
        returnToReview()
        open("search")
        XCTAssertEqual(app.buttons["grid.search.columns"].value as? String, "3")
    }
    func testAccountSyncOffersSignInAndBackReturnsToAccount() throws {
        let settings = app.buttons["home.settings"]
        XCTAssertTrue(settings.waitForExistence(timeout: 20)); settings.tap()
        openSettingsGroup("account")
        let account = app.buttons["settings.account"]
        XCTAssertTrue(account.waitForExistence(timeout: 10))
        if !account.isHittable { app.swipeUp() }
        account.tap()
        XCTAssertTrue(app.navigationBars["Account & Sync"].waitForExistence(timeout: 10))
        let signIn = app.buttons["account.signIn"]
        XCTAssertTrue(signIn.waitForExistence(timeout: 10))
        XCTAssertTrue(app.staticTexts["Not signed in"].exists)
        signIn.tap()
        XCTAssertTrue(app.navigationBars["Sign In"].waitForExistence(timeout: 10))
        XCTAssertTrue(app.textFields["Email"].exists)
        XCTAssertTrue(app.secureTextFields["Password"].exists)
        capture("account-direct-sign-in")
        app.navigationBars.buttons.firstMatch.tap()
        XCTAssertTrue(app.navigationBars["Account & Sync"].waitForExistence(timeout: 10))
        XCTAssertTrue(signIn.exists)
        capture("account-sign-in-back-retains-account-page")
    }
    func testSportsKeepsWorkingIndexerAndExcludesGamesAndShows() throws {
        let start = app.buttons["One indexer unavailable"]
        XCTAssertTrue(start.waitForExistence(timeout: 20)); start.tap()
        let warning = app.staticTexts["browse.notice"]
        XCTAssertTrue(warning.waitForExistence(timeout: 15))
        XCTAssertTrue(warning.label.contains("videothek.io:"))
        XCTAssertTrue(warning.label.contains("HTTP 429"))
        let rows = app.buttons.matching(NSPredicate(format: "identifier BEGINSWITH %@", "browse.row."))
        XCTAssertEqual(rows.count, 1)
        XCTAssertTrue(rows.firstMatch.label.contains("Lakers"))
        XCTAssertFalse(app.descendants(matching: .any)["browse.error"].firstMatch.exists)
        capture("sports-partial-indexer-failure-events-only")
    }

    func testSportsNamesFailedIndexersAndRefreshRecoversBoth() throws {
        let start = app.buttons["Both indexers unavailable"]
        XCTAssertTrue(start.waitForExistence(timeout: 20)); start.tap()
        // SwiftUI gives both the warning icon and its text the Label identifier.
        // Read the message itself; the icon's accessibility label is simply "Error".
        let error = app.staticTexts.matching(NSPredicate(format: "label CONTAINS %@ AND label CONTAINS %@", "Treasure Maps:", "videothek.io:")).firstMatch
        XCTAssertTrue(error.waitForExistence(timeout: 15))
        XCTAssertTrue(error.label.contains("Treasure Maps:"))
        XCTAssertTrue(error.label.contains("videothek.io:"))
        XCTAssertFalse(app.staticTexts["No items match these filters."].exists)
        capture("sports-provider-specific-error")
        app.buttons["Recover indexers"].tap()
        app.buttons["Try again"].tap()
        let rows = app.buttons.matching(NSPredicate(format: "identifier BEGINSWITH %@", "browse.row."))
        XCTAssertEqual(XCTWaiter.wait(for: [XCTNSPredicateExpectation(predicate: NSPredicate(format: "count == 2"), object: rows)], timeout: 15), .completed)
        XCTAssertFalse(error.exists)
        XCTAssertTrue(rows.allElementsBoundByIndex.contains { $0.label.contains("Lakers") })
        XCTAssertTrue(rows.allElementsBoundByIndex.contains { $0.label.contains("UFC") })
        capture("sports-refresh-recovered-both-indexers")
    }

    func testMainSearchAiToggleSubmissionAndOrdinarySearch() throws {
        let searchTab = app.tabBars.buttons["Search"]
        XCTAssertTrue(searchTab.waitForExistence(timeout: 20)); searchTab.tap()
        let toggle = app.switches["search.ai.toggle"]
        XCTAssertTrue(toggle.waitForExistence(timeout: 10))
        XCTAssertEqual(toggle.value as? String, "0"); toggle.tap()
        waitForValue(toggle, key: "value", value: "1")
        let submit = app.buttons["search.ai.submit"]
        XCTAssertTrue(submit.waitForExistence(timeout: 5)); XCTAssertFalse(submit.isEnabled)
        let field = app.textFields["search.query.field"]
        XCTAssertTrue(field.waitForExistence(timeout: 5)); field.tap(); field.typeText("Arrival")
        XCTAssertTrue(submit.isEnabled)
        XCTAssertFalse(app.staticTexts["Search unavailable"].exists)
        // The fresh simulator has no AI credentials. This exercises the real
        // configured resolver without charging a provider or inventing results.
        field.typeText("\n")
        let setup = app.staticTexts["Choose an AI provider and save its API key in Settings to use AI Search."]
        XCTAssertTrue(setup.waitForExistence(timeout: 10))
        capture("search-ai-setup-message")
        toggle.tap()
        waitForValue(toggle, key: "value", value: "0")
        XCTAssertFalse(submit.exists)
        XCTAssertEqual(field.value as? String, "Arrival")
        let result = app.buttons.matching(NSPredicate(format: "identifier BEGINSWITH %@ AND label CONTAINS[c] %@", "search.result.", "Arrival")).firstMatch
        XCTAssertTrue(result.waitForExistence(timeout: 30))
        capture("search-ai-toggle-off-normal-results")
        toggle.tap()
        waitForValue(toggle, key: "value", value: "1")
        XCTAssertFalse(result.exists)
        XCTAssertFalse(setup.exists)
        submit.tap()
        XCTAssertTrue(setup.waitForExistence(timeout: 10))
    }

    func testUsenetSourceFiltersLoadingAndRetry() throws {
        app.terminate()
        app.launchArguments = ["--torve-functional-review", "--torve-source-discovery-review"]
        app.launch()
        func row(_ title: String) -> XCUIElement {
            app.buttons.matching(NSPredicate(format: "label CONTAINS %@", title)).firstMatch
        }
        func completeResponse() {
            XCTAssertTrue(app.descendants(matching: .any)["sources.searching"].firstMatch.waitForExistence(timeout: 5))
            XCTAssertFalse(app.staticTexts["No sources returned"].exists)
            app.buttons["sourceDiscovery.completeResponse"].tap()
        }
        let search = app.buttons["Search episode samples"]
        XCTAssertTrue(search.waitForExistence(timeout: 15)); search.tap()
        XCTAssertTrue(app.descendants(matching: .any)["sources.searching"].firstMatch.waitForExistence(timeout: 5))
        XCTAssertFalse(app.staticTexts["No sources returned"].exists)
        capture("sources-searching")
        app.buttons["sources.language"].tap(); app.buttons["All languages"].tap()
        completeResponse()
        let count = app.staticTexts["sources.count"]
        waitForValue(count, key: "label", value: "4 of 4")
        let filter = app.buttons["sources.provider"]
        filter.tap(); app.buttons["Usenet / NZB"].tap()
        waitForValue(count, key: "label", value: "2 of 4")
        XCTAssertTrue(row("Office Treasure sample").exists)
        XCTAssertTrue(row("Office Videothek sample").exists)
        XCTAssertFalse(row("Office Real-Debrid sample").exists)
        capture("sources-usenet-filter")
        // A selected NZB must remain visible while the cloud service prepares it.
        row("Office Treasure sample").tap()
        XCTAssertTrue(app.descendants(matching: .any)["sources.opening"].firstMatch.waitForExistence(timeout: 5))
        waitForValue(count, key: "label", value: "2 of 4")
        XCTAssertTrue(row("Office Videothek sample").exists)
        XCTAssertFalse(row("Office Videothek sample").isEnabled)
        app.buttons["Provider still preparing"].tap()
        XCTAssertTrue(app.staticTexts["sources.preparing"].waitForExistence(timeout: 5))
        capture("sources-cloud-preparing")
        app.buttons["Cancel opening"].tap()
        XCTAssertTrue(row("Office Treasure sample").isEnabled)
        row("Office Treasure sample").tap()
        app.buttons["Provider still preparing"].tap()
        app.buttons["Sample preparation failed"].tap()
        XCTAssertTrue(app.staticTexts["sources.playbackError"].waitForExistence(timeout: 5))
        XCTAssertEqual(app.staticTexts["sources.playbackError"].label,
                       "The indexer refused this NZB download. Check its API key and download access, or choose another source.")
        waitForValue(count, key: "label", value: "2 of 4")
        XCTAssertTrue(row("Office Videothek sample").isEnabled)
        capture("sources-preparation-error")
        app.buttons["Try source again"].tap()
        XCTAssertTrue(app.buttons["Cancel opening"].waitForExistence(timeout: 5))
        app.buttons["Cancel opening"].tap()
        filter.tap(); app.buttons["Torrents / debrid"].tap()
        waitForValue(count, key: "label", value: "2 of 4")
        XCTAssertTrue(row("Office Real-Debrid sample").exists)
        XCTAssertFalse(row("Office Treasure sample").exists)
        filter.tap(); app.buttons["Real-Debrid"].tap()
        waitForValue(count, key: "label", value: "1 of 4")
        XCTAssertTrue(row("Office Real-Debrid sample").exists)
        filter.tap(); app.buttons["Torrentio"].tap()
        waitForValue(count, key: "label", value: "2 of 4")
        filter.tap(); app.buttons["All sources"].tap()
        waitForValue(count, key: "label", value: "4 of 4")
        filter.tap(); app.buttons["Usenet / NZB"].tap()
        waitForValue(count, key: "label", value: "2 of 4")
        row("Office Treasure sample").tap()
        app.buttons["Close"].tap()
        // Closing during preparation must allow a fresh episode search.
        XCTAssertTrue(search.waitForExistence(timeout: 5)); search.tap()
        completeResponse()
        waitForValue(count, key: "label", value: "4 of 4")
        app.buttons["Close"].tap()
        app.buttons["Search empty provider response"].tap()
        XCTAssertTrue(app.buttons["sources.language"].waitForExistence(timeout: 5))
        app.buttons["sources.language"].tap(); app.buttons["All languages"].tap()
        completeResponse()
        XCTAssertTrue(app.staticTexts["No sources returned"].waitForExistence(timeout: 10))
        app.buttons["Search again"].tap()
        completeResponse()
        waitForValue(count, key: "label", value: "4 of 4")
        capture("sources-retry-results")
    }

    func testPandaProvidersConnectIndependentlyAndRejectFalseHealth() throws {
        func reveal(_ element: XCUIElement, up: Bool = true) {
            for _ in 0..<14 {
                if element.exists && element.isHittable { return }
                let scroll = app.collectionViews.firstMatch.exists ? app.collectionViews.firstMatch : app.scrollViews.firstMatch
                if up { scroll.swipeUp() } else { scroll.swipeDown() }
            }
            XCTAssertTrue(element.exists && element.isHittable)
        }
        func waitLabel(_ element: XCUIElement, containing text: String) {
            XCTAssertEqual(XCTWaiter.wait(for: [XCTNSPredicateExpectation(predicate:
                NSPredicate(format: "label CONTAINS %@", text), object: element)], timeout: 15), .completed)
        }
        func connectKey(_ value: String) {
            let field = app.secureTextFields["panda.auth.key"]
            reveal(field); field.tap(); field.typeText(value)
            app.buttons["panda.keyboard.done"].tap()
            let validate = app.buttons["panda.auth.validate"]; reveal(validate); validate.tap()
            // iOS can offer to save an API key when its secure field leaves the form.
            let passwordSheet = app.sheets["Save Password?"]
            if passwordSheet.waitForExistence(timeout: 2) {
                let frame = passwordSheet.buttons["Not Now"].frame
                let point = CGPoint(x: frame.midX, y: frame.midY)
                XCTAssertTrue(app.frame.contains(point))
                app.coordinate(withNormalizedOffset: .zero).withOffset(CGVector(dx: point.x, dy: point.y)).tap()
                XCTAssertEqual(XCTWaiter.wait(for: [XCTNSPredicateExpectation(
                    predicate: NSPredicate { _, _ in !passwordSheet.exists }, object: app)], timeout: 5), .completed)
            }
        }
        func backHome() { app.navigationBars.buttons.element(boundBy: 0).tap() }

        app.terminate()
        app.launchArguments = ["--torve-functional-review", "--torve-panda-indexer-review"]
        app.launch()
        let open = app.buttons["Open Panda setup"]
        XCTAssertTrue(open.waitForExistence(timeout: 15))
        app.buttons["Open Connection center"].tap()
        let rdHealth = app.staticTexts["connections.status.debrid:real_debrid"]
        reveal(rdHealth); waitLabel(rdHealth, containing: "Not connected")
        backHome(); open.tap()

        let alldebrid = app.buttons["panda.provider.alldebrid"]
        reveal(alldebrid); alldebrid.tap()
        connectKey("native-provider-alldebrid")
        waitLabel(alldebrid, containing: "Connected")

        let rd = app.buttons["panda.provider.realdebrid"]
        reveal(rd, up: false); rd.tap()
        waitLabel(rd, containing: "Not connected")
        let browser = app.buttons["panda.auth.browser"]
        reveal(browser)
        XCTAssertTrue(browser.isHittable, "Another provider must not hide Real-Debrid sign-in")
        capture("panda-unconnected-provider-sign-in-visible")
        app.segmentedControls.buttons["API key"].tap()
        connectKey("native-provider-realdebrid")
        waitLabel(rd, containing: "Connected")
        for _ in 0..<4 { app.buttons["panda.next"].tap() }
        let save = app.buttons["panda.save"]; reveal(save); save.tap()
        let done = app.buttons["Done"]
        XCTAssertTrue(done.waitForExistence(timeout: 20)); reveal(done); done.tap()
        waitLabel(app.staticTexts["pandaReview.savedProviders"], containing: "2")

        app.terminate(); app.launch()
        XCTAssertTrue(open.waitForExistence(timeout: 15)); open.tap()
        waitLabel(rd, containing: "Saved credentials")
        reveal(alldebrid); waitLabel(alldebrid, containing: "Saved credentials")
        capture("panda-multiple-saved-providers")
        app.buttons["Close"].tap()
        app.buttons["Open Connection center"].tap()
        reveal(rdHealth); waitLabel(rdHealth, containing: "could not be verified")
        XCTAssertFalse(rdHealth.label.contains("is connected"))
        capture("panda-rejected-real-debrid-health")
    }

    func testPandaCustomIndexerEntrySaveAndReopen() throws {
        func reveal(_ element: XCUIElement) {
            for _ in 0..<8 {
                if element.exists && element.isHittable { return }
                let scroll = app.collectionViews.firstMatch.exists ? app.collectionViews.firstMatch : app.scrollViews.firstMatch
                scroll.swipeUp()
            }
            XCTAssertTrue(element.exists && element.isHittable)
        }
        func finishTyping() {
            let done = app.buttons["panda.keyboard.done"]
            if done.waitForExistence(timeout: 2) { done.tap() }
        }
        func dismissPasswordPrompt() {
            // Leaving the API-key form can asynchronously open iOS Passwords.
            // Handle that specific system sheet before touching the next step.
            let passwordSheet = app.sheets["Save Password?"]
            for _ in 0..<2 where passwordSheet.waitForExistence(timeout: 2) {
                let dismiss = passwordSheet.buttons["Not Now"].frame
                let point = CGPoint(x: dismiss.midX, y: dismiss.midY)
                XCTAssertTrue(app.frame.contains(point))
                app.coordinate(withNormalizedOffset: .zero).withOffset(CGVector(dx: point.x, dy: point.y)).tap()
                let dismissed = XCTNSPredicateExpectation(predicate: NSPredicate { _, _ in !passwordSheet.exists }, object: app)
                XCTAssertEqual(XCTWaiter.wait(for: [dismissed], timeout: 5), .completed)
            }
        }
        func saveAndReturn(expectedCount: Int) {
            app.buttons["panda.next"].tap()
            dismissPasswordPrompt()
            app.buttons["panda.next"].tap()
            dismissPasswordPrompt()
            let save = app.buttons["panda.save"]; reveal(save); save.tap()
            let done = app.buttons["Done"]
            XCTAssertTrue(done.waitForExistence(timeout: 20), "Saving must acknowledge the actual configuration update")
            reveal(done); done.tap()
            waitForValue(app.staticTexts["pandaReview.saved"], key: "label", value: "Saved indexers: \(expectedCount)")
        }
        app.terminate()
        app.launchArguments = ["--torve-functional-review", "--torve-panda-indexer-review"]
        app.launch()
        let open = app.buttons["Open Panda setup"]
        XCTAssertTrue(open.waitForExistence(timeout: 15)); open.tap()
        app.buttons["Usenet only"].tap()
        let firstType = app.buttons["panda.indexer.0.type"]; reveal(firstType); firstType.tap()
        app.buttons["Treasure Maps"].tap()
        let firstKey = app.secureTextFields["panda.indexer.0.key"]
        reveal(firstKey); firstKey.tap(); firstKey.typeText("first-indexer-key"); finishTyping()
        saveAndReturn(expectedCount: 1)

        open.tap()
        XCTAssertTrue(app.staticTexts["Connections"].waitForExistence(timeout: 5), "Reopening always starts on page one")
        app.buttons["Usenet only"].tap()
        let add = app.buttons["panda.indexer.add"]; reveal(add); add.tap()
        let customType = app.buttons["panda.indexer.1.type"]; reveal(customType); customType.tap()
        app.buttons["Custom URL"].tap()
        let url = app.textFields["panda.indexer.1.url"]
        reveal(url); url.tap(); url.typeText("https://custom-indexer.example/api")
        XCTAssertTrue(url.exists, "Tapping or typing in the URL must not remove the indexer")
        finishTyping()
        let key = app.secureTextFields["panda.indexer.1.key"]
        reveal(key); key.tap(); key.typeText("second-indexer-key"); finishTyping()
        XCTAssertTrue(customType.exists, "The API field must not activate Remove indexer")
        capture("panda-custom-indexer-entered")
        saveAndReturn(expectedCount: 2)

        app.terminate(); app.launch()
        XCTAssertTrue(open.waitForExistence(timeout: 15))
        waitForValue(app.staticTexts["pandaReview.restored"], key: "label", value: "Restored indexers: 2; keys: 2")
        open.tap()
        app.buttons["Usenet only"].tap()
        reveal(url)
        XCTAssertEqual(url.value as? String, "https://custom-indexer.example/api")
        XCTAssertTrue(app.buttons["panda.indexer.0.type"].exists)
        capture("panda-custom-indexer-restored-after-relaunch")
    }

    private func openProviderLanguageReview(reset: Bool = true, account: Bool = false) {
        app.terminate()
        app.launchArguments = ["--torve-functional-review", "--torve-provider-language-review", "--torve-player-diagnostics"]
        if account { app.launchArguments.append("--torve-language-account") }
        app.launch()
        let resetButton = app.buttons["Reset review preferences"]
        XCTAssertTrue(resetButton.waitForExistence(timeout: 15))
        if reset {
            resetButton.tap()
            waitForValue(app.staticTexts["languageReview.preferences"], key: "label", value: "Language: DE; subtitles: off")
        }
    }

    func testHomeContentChoicesAreVisibleWithoutOpeningAMenu() throws {
        app.terminate()
        app.launchArguments = ["--torve-functional-review", "--torve-provider-language-review", "--torve-appearance-review", "--torve-language-account"]
        app.launch()
        let home = app.buttons["home.content.home"]
        XCTAssertTrue(home.waitForExistence(timeout: 20))
        XCTAssertTrue(app.buttons["home.content.movies"].isHittable)
        XCTAssertTrue(app.buttons["home.content.shows"].isHittable)
        app.buttons["home.content.movies"].tap()
        XCTAssertTrue(app.buttons["home.content.movies"].isSelected)
        app.buttons["home.content.shows"].tap()
        XCTAssertTrue(app.buttons["home.content.shows"].isSelected)
        home.tap()
        XCTAssertTrue(home.isSelected)
        capture("home-visible-content-choices")
    }

    func testProviderCatalogueMoviesShowsAndFilters() throws {
        func scrollFilters(to element: XCUIElement) {
            // SwiftUI Form lazily creates offscreen rows. Scroll its collection
            // before requiring that the target exists; player panels are unrelated.
            let form = app.collectionViews.firstMatch
            XCTAssertTrue(form.waitForExistence(timeout: 5))
            for _ in 0..<6 {
                if element.exists && element.isHittable { return }
                form.swipeUp()
            }
            XCTAssertTrue(element.exists && element.isHittable)
        }
        openProviderLanguageReview(account: true)
        app.buttons["Netflix catalogue"].tap()
        let titles = app.buttons.matching(NSPredicate(format: "identifier BEGINSWITH %@", "provider.title."))
        XCTAssertTrue(titles.firstMatch.waitForExistence(timeout: 30), "Real provider discovery must display titles")
        XCTAssertTrue(app.staticTexts["provider.region"].label.contains("Germany"))
        XCTAssertFalse(app.staticTexts["Trending"].exists, "A provider page must not include an unscoped trending shelf")
        let movies = Set(titles.allElementsBoundByIndex.map(\.identifier))
        app.segmentedControls.buttons["TV Shows"].tap()
        XCTAssertTrue(titles.firstMatch.waitForExistence(timeout: 30))
        XCTAssertNotEqual(Set(titles.allElementsBoundByIndex.map(\.identifier)), movies)
        capture("provider-netflix-germany-tv-shows")
        app.segmentedControls.buttons["Movies"].tap()
        XCTAssertTrue(app.buttons[movies.sorted().first!].waitForExistence(timeout: 2), "The previously loaded movie page must be retained")
        app.segmentedControls.buttons["TV Shows"].tap()
        app.buttons["Filters"].tap()
        app.buttons["catalog.genre"].tap()
        app.buttons["Drama"].tap()
        let from = app.textFields["From year"]
        from.tap(); from.typeText("2010")
        let through = app.textFields["Through year"]
        through.tap(); through.typeText("2026")
        app.buttons["Apply"].tap()
        XCTAssertTrue(titles.firstMatch.waitForExistence(timeout: 30), "Filtered provider results must still load")
        app.buttons["Filters"].tap()
        XCTAssertEqual(app.textFields["From year"].value as? String, "2010")
        XCTAssertEqual(app.textFields["Through year"].value as? String, "2026")
        let rating = app.steppers["catalog.rating"]
        scrollFilters(to: rating)
        rating.buttons["catalog.rating-Increment"].tap()
        waitForValue(rating, key: "value", value: "1")
        capture("provider-genre-year-and-rating-filters")
        app.buttons["Apply"].tap()
        XCTAssertTrue(titles.firstMatch.waitForExistence(timeout: 30))
        app.buttons["Filters"].tap()
        let clear = app.buttons["Clear filters"]; scrollFilters(to: clear); clear.tap()
        app.segmentedControls.buttons["Movies"].tap()
        XCTAssertTrue(titles.firstMatch.waitForExistence(timeout: 30))
        capture("provider-netflix-germany-movies")
    }

    func testSourceLanguageSettingsAndSubtitleFiltering() throws {
        openProviderLanguageReview(account: true)
        app.buttons["Source language samples"].tap()
        // Rows contain quality/score first; locate by the unique sample title instead.
        func row(_ title: String) -> XCUIElement { app.buttons.matching(NSPredicate(format: "label CONTAINS %@", title)).firstMatch }
        XCTAssertTrue(row("German audio sample").waitForExistence(timeout: 10))
        XCTAssertFalse(row("German audio sample").label.contains("Subtitles:"))
        XCTAssertFalse(row("German audio sample").label.contains("French"), "Subtitle inventories must not occupy the source row")
        XCTAssertLessThan(row("German audio sample").frame.height, 200)
        XCTAssertFalse(row("Korean subtitle sample").exists)
        XCTAssertFalse(row("English audio sample").exists)
        XCTAssertFalse(row("Unknown MULTI sample").exists)
        capture("sources-german-audio-only")
        app.buttons["Close"].tap()
        app.buttons["Playback settings"].tap()
        let fallbackSwitch = app.switches["playback.subtitleFallback"]
        fallbackSwitch.coordinate(withNormalizedOffset: CGVector(dx: 0.95, dy: 0.5)).tap()
        waitForValue(fallbackSwitch, key: "value", value: "1")
        capture("playback-language-and-subtitle-fallback-settings")
        app.navigationBars.buttons.element(boundBy: 0).tap()
        waitForValue(app.staticTexts["languageReview.preferences"], key: "label", value: "Language: DE; subtitles: on")
        app.buttons["Source language samples"].tap()
        XCTAssertTrue(row("Korean subtitle sample").waitForExistence(timeout: 10))
        XCTAssertTrue(row("German audio sample").exists)
        XCTAssertFalse(row("English audio sample").exists)
        XCTAssertFalse(row("Unknown MULTI sample").exists)
        capture("sources-korean-audio-with-german-subtitles-included")
        app.buttons["sources.language"].tap()
        app.buttons["All languages"].tap()
        XCTAssertTrue(row("Unknown MULTI sample").waitForExistence(timeout: 5))
        app.buttons["Close"].tap()
        app.buttons["Playback settings"].tap()
        app.buttons["playback.preferredLanguage"].tap()
        app.buttons["🇬🇧 English"].tap()
        app.navigationBars.buttons.element(boundBy: 0).tap()
        waitForValue(app.staticTexts["languageReview.preferences"], key: "label", value: "Language: EN; subtitles: on")
        openProviderLanguageReview(reset: false, account: true)
        waitForValue(app.staticTexts["languageReview.preferences"], key: "label", value: "Language: EN; subtitles: on")
        app.buttons["Source language samples"].tap()
        XCTAssertTrue(row("English audio sample").waitForExistence(timeout: 10))
        XCTAssertFalse(row("Korean subtitle sample").exists)
    }

    func testPreplayTrackInspectionAndPersistentCache() throws {
        openProviderLanguageReview(account: true)
        app.buttons["Pre-play track inspection"].tap()
        app.buttons["Reset track cache"].tap()
        app.buttons["Inspect sources"].tap()
        func row(_ title: String) -> XCUIElement { app.buttons.matching(NSPredicate(format: "label CONTAINS %@", title)).firstMatch }
        XCTAssertTrue(row("Original multi audio").waitForExistence(timeout: 30))
        let checking = app.descendants(matching: .any).matching(identifier: "sources.checkingTracks").firstMatch
        let finished = XCTNSPredicateExpectation(predicate: NSPredicate(format: "exists == false"), object: checking)
        XCTAssertEqual(XCTWaiter.wait(for: [finished], timeout: 25), .completed)
        XCTAssertFalse(row("Original subtitle source").exists, "German subtitles and a wrong filename hint must not pass an audio-only filter")
        XCTAssertFalse(app.buttons["player.playPause"].exists, "Inspection must not start a player")
        capture("preplay-verified-multi-audio-only")
        app.buttons["Close"].tap()
        waitForValue(app.staticTexts["inspection.cached"], key: "label", value: "Cached files: 2")
        let readCount = app.staticTexts["inspection.reads"]
        let available = XCTNSPredicateExpectation(predicate: NSPredicate(format: "label BEGINSWITH 'File reads: ' AND label != 'File reads: 0'"), object: readCount)
        XCTAssertEqual(XCTWaiter.wait(for: [available], timeout: 10), .completed)
        let originalReads = readCount.label
        XCTAssertNotEqual(originalReads, "File reads: 0")
        app.buttons["Include German subtitles"].tap()
        app.buttons["Inspect sources"].tap()
        XCTAssertTrue(row("Original subtitle source").waitForExistence(timeout: 10))
        XCTAssertTrue(row("Original multi audio").exists)
        XCTAssertTrue(row("Original subtitle source").label.contains("English"))
        XCTAssertFalse(row("Original subtitle source").label.contains("Subtitles:"), "Subtitle fallback still matches without listing subtitle tracks")
        capture("preplay-verified-german-subtitle-fallback")
        app.buttons["Close"].tap()
        openProviderLanguageReview(reset: false, account: true)
        app.buttons["Pre-play track inspection"].tap()
        waitForValue(app.staticTexts["inspection.cached"], key: "label", value: "Cached files: 2")
        app.buttons["Inspect sources"].tap()
        XCTAssertTrue(row("Original subtitle source").waitForExistence(timeout: 10))
        app.buttons["Close"].tap()
        waitForValue(app.staticTexts["inspection.reads"], key: "label", value: originalReads)
        app.buttons["Check authenticated reads and cancellation"].tap()
        let transportPassed = XCTNSPredicateExpectation(predicate: NSPredicate(format: "label == %@",
            "Authenticated read, missing file, cancellation and cache isolation passed"), object: app.staticTexts["inspection.transport"])
        XCTAssertEqual(XCTWaiter.wait(for: [transportPassed], timeout: 35), .completed)
        capture("preplay-cache-survives-relaunch-without-reading-again")
    }

    func testPreferredLanguageTracksInBothPlayers() throws {
        for native in [false, true] {
            for fallback in [false, true] {
                openProviderLanguageReview(account: true)
                app.buttons["Enable subtitle fallback for playback"].tap()
                waitForValue(app.staticTexts["languageReview.preferences"], key: "label", value: "Language: DE; subtitles: on")
                app.buttons[fallback ? "Play German subtitle fixture" : "Play German audio fixture"].tap()
                let pause = app.buttons["player.playPause"]
                XCTAssertTrue(pause.waitForExistence(timeout: 15))
                waitForEngine("failed=false")
                waitForEngine("buffering=false")
                if !pause.exists { tapPicture() }
                if pause.label == "Pause" { pause.tap() }
                if native {
                    app.buttons["player.settings"].tap()
                    let mode = app.buttons["player.mode.native"]; scrollTo(mode); mode.tap()
                    app.buttons["player.panel.done"].tap()
                }
                waitForEngine("failed=false")
                waitForEngine("buffering=false")
                if !pause.exists { tapPicture() }
                if pause.label == "Pause" { pause.tap() }
                app.buttons[fallback ? "player.subtitles" : "player.audio"].tap()
                let track = app.buttons[fallback ? "player.subtitles.track.0" : "player.audio.track.1"]
                XCTAssertTrue(track.waitForExistence(timeout: 10), "The fixture must expose the real German track")
                waitForValue(track, key: "value", value: "Selected")
                capture("language-\(native ? "native" : "vlc")-\(fallback ? "german-subtitle-fallback" : "german-second-audio-track")")
                if fallback {
                    app.buttons["player.subtitles.off"].tap()
                    waitForValue(app.buttons["player.subtitles.off"], key: "value", value: "Selected")
                }
            }
        }
    }

    override func tearDownWithError() throws {
        XCUIDevice.shared.orientation = .portrait
        app.terminate()
    }
    func testLocalCompatibilityPlaybackControlsAndTrackMenus() throws {
        openLocalPlayback()
        waitForEngine("mode=vlc")
        waitForEngine("loads=1")
        let initialLoads = try XCTUnwrap(engineNumber("loads"))
        let pause = app.buttons["player.playPause"]
        waitForValue(pause, key: "label", value: "Pause")
        waitForControlsToHide(pause)
        tapPicture()
        XCTAssertTrue(app.buttons["player.close"].isHittable)
        XCTAssertTrue(app.buttons["player.audio"].isHittable)
        XCTAssertTrue(app.buttons["player.subtitles"].isHittable)
        XCTAssertTrue(app.sliders["player.seek"].waitForExistence(timeout: 10))
        capture("fixture-compatibility-playback-controls")

        waitForControlsToHide(pause)
        tapPicture()
        XCTAssertTrue(pause.waitForExistence(timeout: 5))
        XCTAssertEqual(pause.label, "Pause", "Tapping the picture reveals controls without pausing the real player")
        pause.tap()
        waitForValue(pause, key: "label", value: "Play")
        let hiddenWhilePaused = XCTNSPredicateExpectation(predicate: NSPredicate(format: "exists == false"), object: pause)
        hiddenWhilePaused.isInverted = true
        XCTAssertEqual(XCTWaiter.wait(for: [hiddenWhilePaused], timeout: 6), .completed, "Paused controls must remain accessible")

        let beforeSeek = app.staticTexts["player.elapsed"].label
        app.sliders["player.seek"].adjust(toNormalizedSliderPosition: 0.35)
        let seekMoved = XCTNSPredicateExpectation(predicate: NSPredicate(format: "label != %@", beforeSeek), object: app.staticTexts["player.elapsed"])
        XCTAssertEqual(XCTWaiter.wait(for: [seekMoved], timeout: 5), .completed, "The seek bar must move the real paused player")
        let pausedPosition = elapsedSeconds(app.staticTexts["player.elapsed"].label)

        app.buttons["player.audio"].tap()
        let secondAudio = app.buttons["player.audio.track.1"]
        XCTAssertTrue(secondAudio.waitForExistence(timeout: 10), "The local file has two real audio tracks")
        secondAudio.tap()
        waitForValue(secondAudio, key: "value", value: "Selected")
        // Exercise repeated changes after a paused seek. Selection alone can
        // succeed before VLC has finished restoring its decoder and playhead.
        for index in [1, 0, 1] {
            app.buttons["player.audio.track.\(index)"].tap()
            waitForEngine("trackChange=false"); waitForEngine("paused=true")
            waitForEngine("audio=\(index)"); waitForEngine("loads=\(Int(initialLoads))")
            app.buttons["player.panel.done"].tap()
            XCTAssertLessThanOrEqual(abs(elapsedSeconds(app.staticTexts["player.elapsed"].label) - pausedPosition), 1, "Track changes must retain the paused playhead without reopening the source")
            app.buttons["player.audio"].tap()
        }
        capture("fixture-playback-audio-tracks")
        app.buttons["player.audio.delay"].tap()
        XCTAssertTrue(app.buttons["player.delay.plus"].waitForExistence(timeout: 5))
        app.buttons["player.delay.plus"].tap()
        waitForValue(app.staticTexts["player.delay.value"], key: "value", value: "50 milliseconds")
        capture("fixture-playback-thin-audio-delay")
        app.buttons["player.delay.done"].tap()

        app.buttons["player.subtitles"].tap()
        let subtitle = app.buttons["player.subtitles.track.0"]
        XCTAssertTrue(subtitle.waitForExistence(timeout: 10), "The local file has an embedded subtitle track")
        subtitle.tap()
        waitForValue(subtitle, key: "value", value: "Selected")
        app.buttons["player.subtitles.off"].tap()
        waitForValue(app.buttons["player.subtitles.off"], key: "value", value: "Selected")
        capture("fixture-playback-subtitle-tracks")
        app.buttons["player.subtitles.delay"].tap()
        XCTAssertTrue(app.buttons["player.delay.minus"].waitForExistence(timeout: 5))
        app.buttons["player.delay.minus"].tap()
        waitForValue(app.staticTexts["player.delay.value"], key: "value", value: "-50 milliseconds")
        app.buttons["player.delay.done"].tap()

        pause.tap(); waitForValue(pause, key: "label", value: "Pause")
        let advanced = XCTNSPredicateExpectation(predicate: NSPredicate { _, _ in
            guard let position = self.engineNumber("position"), let clock = self.engineNumber("clock") else { return false }
            return position > Double(pausedPosition) + 1 && position < Double(pausedPosition) + 8 && abs(clock - position) < 1
        }, object: app)
        XCTAssertEqual(XCTWaiter.wait(for: [advanced], timeout: 6), .completed, "The decoder must resume after paused seek and track changes")
        if !pause.exists { tapPicture() }
        pause.tap(); waitForValue(pause, key: "label", value: "Play")

        XCUIDevice.shared.orientation = .landscapeLeft
        XCTAssertTrue(app.buttons["player.close"].waitForExistence(timeout: 5))
        XCTAssertTrue(app.buttons["player.close"].isHittable)
        XCTAssertTrue(app.buttons["player.subtitles"].isHittable)
        capture("fixture-playback-landscape-controls")
        app.buttons["player.close"].tap()
        XCTAssertTrue(app.buttons["playbackReview.open"].waitForExistence(timeout: 5), "Exit must leave playback and return to the previous screen")
        XCUIDevice.shared.orientation = .portrait
    }

    func testLocalNativePlaybackControlsCanReopenAndExit() throws {
        openLocalPlayback()
        waitForEngine("mode=vlc")
        chooseLocalPlayer("native")
        waitForEngine("mode=native")
        let pause = app.buttons["player.playPause"]
        // Switching engines preserves the previous session's play/pause state.
        if pause.label == "Play" { pause.tap() }
        waitForValue(pause, key: "label", value: "Pause")
        waitForControlsToHide(pause)
        tapPicture()
        XCTAssertTrue(pause.waitForExistence(timeout: 5))
        XCTAssertEqual(pause.label, "Pause", "Native video must not consume picture taps")
        pause.tap()
        waitForValue(pause, key: "label", value: "Play")
        capture("fixture-native-playback-controls")
        app.buttons["player.close"].tap()
        XCTAssertTrue(app.buttons["playbackReview.open"].waitForExistence(timeout: 5))
    }

    func testLocalPlaybackPictureSoundAndVideoSettingsApplyToEngine() throws {
        openLocalPlayback()
        waitForEngine("mode=vlc")
        waitForEngine("loads=1")
        let pause = app.buttons["player.playPause"]
        waitForValue(pause, key: "label", value: "Pause")
        // Start a fresh visibility window so XCTest does not tap a button
        // whose five-second idle timer expired during snapshot synthesis.
        waitForControlsToHide(pause); tapPicture(); pause.tap()
        waitForValue(pause, key: "label", value: "Play"); waitForEngine("paused=true")
        app.buttons["player.picture"].tap()
        app.buttons["player.picture.classic"].tap()
        waitForEngine("ratio=4:3")
        app.buttons["player.panel.done"].tap()
        XCTAssertEqual(pause.label, "Play", "Changing picture format must preserve pause")
        app.buttons["player.settings"].tap()
        let eq = app.buttons["player.settings.equalizer"]
        scrollTo(eq); eq.tap()
        app.buttons["player.equalizer.dialogue"].tap()
        waitForEngine("eq=true"); waitForEngine("preamp=-4.0")
        capture("fixture-playback-equalizer")
        app.buttons["player.panel.back"].tap()
        let speed = app.buttons["player.settings.speed"]
        scrollTo(speed); speed.tap()
        app.buttons["player.speed.125"].tap()
        waitForEngine("rate=1.25")
        app.buttons["player.panel.done"].tap()
        app.buttons["player.video"].tap()
        let brightness = app.sliders["player.video.brightness"]
        brightness.adjust(toNormalizedSliderPosition: 0.6)
        let requestedBrightness = percentageValue(brightness)
        XCTAssertGreaterThan(requestedBrightness, 1.05, "The gesture must change the actual picture setting")
        waitForEngineNumber("brightness", expected: requestedBrightness)
        capture("fixture-playback-video-settings")
        let reset = app.buttons["player.video.reset"]
        scrollTo(reset); reset.tap(); waitForEngine("brightness=1.0")
        app.buttons["player.panel.done"].tap()
        let rendererPosition = elapsedSeconds(app.staticTexts["player.elapsed"].label)
        app.buttons["player.subtitles"].tap()
        let appearance = app.buttons["player.subtitles.appearance"]
        scrollTo(appearance); appearance.tap()
        let subtitleSize = app.sliders["player.subtitles.size"]
        subtitleSize.adjust(toNormalizedSliderPosition: 0.5)
        let requestedSubtitleSize = percentageValue(subtitleSize)
        XCTAssertGreaterThan(requestedSubtitleSize, 1.05)
        app.segmentedControls["player.subtitles.color"].buttons["Yellow"].tap()
        app.switches["player.subtitles.background"].tap()
        capture("fixture-playback-subtitle-appearance")
        let apply = app.buttons["player.subtitles.apply"]
        scrollTo(apply); apply.tap()
        waitForEngineNumber("scale", expected: requestedSubtitleSize)
        app.buttons["player.panel.done"].tap()
        waitForValue(pause, key: "label", value: "Play")
        waitForEngine("trackChange=false"); waitForEngine("paused=true")
        waitForEngineNumber("duration", expected: 150)
        XCTAssertTrue(app.sliders["player.seek"].waitForExistence(timeout: 10), "Reopening the text renderer must retain a real playable source")
        XCTAssertLessThanOrEqual(abs(elapsedSeconds(app.staticTexts["player.elapsed"].label) - rendererPosition), 1, "Rebuilding subtitle styling must preserve the real paused position")
        pause.tap(); waitForValue(pause, key: "label", value: "Pause")
        let advancing = XCTNSPredicateExpectation(predicate: NSPredicate { [self] _, _ in
            guard let position = engineNumber("position"), let clock = engineNumber("clock") else { return false }
            return position > Double(rendererPosition) + 1 && position < Double(rendererPosition) + 10 && abs(clock - position) < 1
        }, object: app)
        XCTAssertEqual(XCTWaiter.wait(for: [advancing], timeout: 6), .completed, "Playback must really advance after changing subtitle styling")
        if !pause.exists { tapPicture() }
        pause.tap(); waitForValue(pause, key: "label", value: "Play")
        app.buttons["player.orientation"].tap()
        let rotated = XCTNSPredicateExpectation(predicate: NSPredicate { [self] _, _ in app.frame.width > app.frame.height }, object: app)
        XCTAssertEqual(XCTWaiter.wait(for: [rotated], timeout: 8), .completed, "The rotate button must rotate the actual playback interface")
        // The button has already proved programmatic rotation. Align the test
        // device with that interface before using XCTest's physical tap coordinates.
        XCUIDevice.shared.orientation = .landscapeLeft
        let layout = XCTNSPredicateExpectation(predicate: NSPredicate { [self] _, _ in
            let close = app.buttons["player.close"], lock = app.buttons["player.lock"]
            return close.isHittable && lock.isHittable && app.frame.contains(close.frame) && app.frame.contains(lock.frame)
        }, object: app)
        XCTAssertEqual(XCTWaiter.wait(for: [layout], timeout: 5), .completed, "Landscape controls must fit inside the actual viewport")
        capture("fixture-playback-new-landscape-controls")
        XCTAssertGreaterThanOrEqual(app.buttons["player.lock"].frame.width, 44, "Touch lock must expose its full tap target")
        XCTAssertGreaterThanOrEqual(app.buttons["player.lock"].frame.height, 44)
        app.buttons["player.lock"].tap()
        waitForEngine("touchLocked=true")
        XCTAssertTrue(app.buttons["player.unlock"].waitForExistence(timeout: 5))
        let hidden = XCTNSPredicateExpectation(predicate: NSPredicate(format: "exists == false"), object: pause)
        XCTAssertEqual(XCTWaiter.wait(for: [hidden], timeout: 5), .completed, "Touch lock must remove ordinary playback controls")
        XCTAssertFalse(app.buttons["player.playPause"].exists)
        app.buttons["player.unlock"].tap()
        XCTAssertTrue(pause.waitForExistence(timeout: 5))
        // Return persisted player preferences to defaults through the production UI.
        app.buttons["player.picture"].tap(); app.buttons["player.picture.source"].tap(); app.buttons["player.panel.done"].tap()
        app.buttons["player.close"].tap()
    }

    func testLocalXtreamPlaylistFailureRetryAndSuccessfulImport() throws {
        app.terminate(); app.launchArguments = ["--torve-functional-review", "--torve-player-diagnostics"]; app.launch()
        let channels = app.buttons["navigation.channels"]
        XCTAssertTrue(channels.waitForExistence(timeout: 15)); channels.tap()
        let add = app.buttons["channels.addPlaylist"]
        if add.waitForExistence(timeout: 3) { add.tap() }
        else { app.buttons["channels.manage"].tap(); app.buttons["Add playlist"].tap() }
        app.segmentedControls.buttons["Xtream Codes"].tap()
        enter("playlist.name", text: "Local test playlist")
        enter("playlist.server", text: "http://127.0.0.1:18172/xtream")
        enter("playlist.username", text: "fixture")
        let password = app.secureTextFields["playlist.password"]
        XCTAssertTrue(password.exists); password.tap(); password.typeText("wrong-test-password")
        app.buttons["playlist.submit"].tap()
        let error = app.descendants(matching: .any)["playlist.error"].firstMatch
        XCTAssertTrue(error.waitForExistence(timeout: 15), "An unsuccessful import must explain the cause inside the sheet")
        XCTAssertTrue(error.label.contains("Playlist sign-in failed"))
        XCTAssertTrue(app.textFields["playlist.name"].value as? String == "Local test playlist")
        capture("fixture-playlist-visible-login-error")
        password.tap()
        password.typeText(String(repeating: XCUIKeyboardKey.delete.rawValue, count: "wrong-test-password".count) + "test-only")
        app.buttons["playlist.submit"].tap()
        let group = app.buttons["channels.group.Germany News"]
        XCTAssertTrue(group.waitForExistence(timeout: 30))
        let passwordSheet = app.sheets["Save Password?"]
        for _ in 0..<2 where passwordSheet.waitForExistence(timeout: 2) {
            let dismiss = passwordSheet.buttons["Not Now"].frame
            let point = CGPoint(x: dismiss.midX, y: dismiss.midY)
            XCTAssertTrue(app.frame.contains(point))
            app.coordinate(withNormalizedOffset: .zero).withOffset(CGVector(dx: point.x, dy: point.y)).tap()
            let dismissed = XCTNSPredicateExpectation(predicate: NSPredicate { _, _ in !passwordSheet.exists }, object: app)
            if XCTWaiter.wait(for: [dismissed], timeout: 3) == .completed { break }
        }
        XCTAssertTrue(group.isHittable, "The saved channels must be usable after the password prompt is dismissed")
        XCTAssertFalse(app.buttons.matching(NSPredicate(format: "label CONTAINS %@", "Local News")).firstMatch.exists,
            "The groups page must not expand every group's channels before a group is selected")
        capture("fixture-portrait-vertical-groups")
        XCUIDevice.shared.orientation = .landscapeLeft
        let groupList = app.descendants(matching: .any)["channels.groupList"].firstMatch
        let landscape = XCTNSPredicateExpectation(predicate: NSPredicate { [self] _, _ in
            app.frame.width > app.frame.height && groupList.frame.height > app.frame.height * 0.55
        }, object: app)
        XCTAssertEqual(XCTWaiter.wait(for: [landscape], timeout: 5), .completed)
        XCTAssertGreaterThan(groupList.frame.height, app.frame.height * 0.55,
            "Landscape must reserve most of the screen for the vertical group list")
        XCTAssertFalse(app.tabBars.firstMatch.isHittable, "The global tab bar must not cover the landscape channel workspace")
        capture("fixture-landscape-vertical-groups")
        app.buttons["channels.browse.countries"].tap()
        app.buttons["channels.browse.country.AL"].tap()
        let albaniaGroup = app.buttons["channels.group.Albania News"]
        XCTAssertTrue(albaniaGroup.waitForExistence(timeout: 5))
        XCTAssertFalse(group.exists, "The country chooser must filter lightweight categories, not just loaded channels")
        albaniaGroup.tap()
        let albanianChannel = app.buttons.matching(NSPredicate(format: "label CONTAINS %@", "Albanian News")).firstMatch
        XCTAssertTrue(albanianChannel.waitForExistence(timeout: 10))
        XCTAssertFalse(app.buttons.matching(NSPredicate(format: "label CONTAINS %@", "Local News")).firstMatch.exists)
        app.buttons["channels.backToGroups"].tap()
        XCTAssertTrue(albaniaGroup.waitForExistence(timeout: 5), "Back must restore the selected country and the group list")
        app.buttons["channels.browse.countries"].tap()
        app.buttons["channels.browse.country.all"].tap()
        // Restoring all countries exposes the live group sections.
        // The landscape List creates those rows only after they enter view.
        for _ in 0..<4 { if group.exists && group.isHittable { break }; groupList.swipeUp() }
        XCTAssertTrue(group.waitForExistence(timeout: 5)); XCTAssertTrue(group.isHittable); group.tap()
        let imported = app.buttons.matching(NSPredicate(format: "label CONTAINS %@", "Local News")).firstMatch
        XCTAssertTrue(imported.waitForExistence(timeout: 15), "A valid local Xtream response must render channels from the selected category")
        XCTAssertFalse(albanianChannel.exists, "A group page must render only that group's channels")
        XCTAssertFalse(app.buttons["playlist.submit"].exists)
        capture("fixture-playlist-imported-channel")
        app.buttons["Manage"].tap(); app.buttons["channels.categories"].tap()
        let albania = app.switches["channels.country.AL"]
        XCTAssertTrue(albania.waitForExistence(timeout: 8))
        albania.coordinate(withNormalizedOffset: CGVector(dx: 0.92, dy: 0.5)).tap()
        app.buttons["channels.categories.done"].tap()
        XCTAssertFalse(app.buttons["channels.categories.done"].waitForExistence(timeout: 2), "Done must dismiss without reopening the manager")
        XCTAssertTrue(imported.exists, "Disabling Albania must retain German channels")
        XCTAssertFalse(app.buttons.matching(NSPredicate(format: "label CONTAINS %@", "Albania News")).firstMatch.exists)
        app.segmentedControls["channels.group.mode"].buttons["Guide"].tap()
        let programme = app.buttons.matching(NSPredicate(format: "label CONTAINS %@", "Local guide programme")).firstMatch
        XCTAssertTrue(programme.waitForExistence(timeout: 30), "The Apple gzip downloader and SQL import must yield actual programme data")
        XCTAssertTrue(app.staticTexts["guide.currentTime"].exists, "The current time belongs on the timeline")
        programme.tap()
        XCTAssertTrue(app.staticTexts["guide.programme.title"].waitForExistence(timeout: 5))
        XCTAssertTrue(app.staticTexts["Original programme details for the guide interaction check."].exists)
        XCTAssertTrue(app.buttons["guide.watchLive"].exists)
        XCTAssertFalse(app.buttons["guide.replay"].exists, "A provider without an archive must not offer a fake replay")
        app.buttons["guide.programme.done"].tap()
        app.buttons["guide.later"].tap()
        let later = app.buttons.matching(NSPredicate(format: "label CONTAINS %@", "Local later programme")).firstMatch
        XCTAssertTrue(later.waitForExistence(timeout: 5), "The guide must expose schedules beyond current and next")
        app.buttons["guide.now"].tap()
        XCTAssertTrue(programme.waitForExistence(timeout: 5))
        let visibleProgramme = XCTNSPredicateExpectation(predicate: NSPredicate(format: "hittable == true"), object: programme)
        XCTAssertEqual(XCTWaiter.wait(for: [visibleProgramme], timeout: 5), .completed,
            "Now must return the programme card to the visible timeline without XCTest scrolling it into view")
        let clock = app.staticTexts["guide.currentTime"]
        let channelCell = app.buttons["Watch Local News live"]
        XCTAssertGreaterThanOrEqual(clock.frame.minX, channelCell.frame.maxX,
            "The complete current-time badge must stay inside the visible timeline")
        XCTAssertLessThanOrEqual(clock.frame.maxX, app.frame.maxX)
        capture("fixture-country-selection-and-gzip-guide")
        channelCell.tap()
        let playback = app.buttons["player.playPause"]
        XCTAssertTrue(playback.waitForExistence(timeout: 15)); waitForEngine("buffering=false")
        let inPlayerGuide = app.buttons["player.guide"]
        XCTAssertTrue(inPlayerGuide.exists); inPlayerGuide.tap()
        XCTAssertTrue(app.staticTexts["Local guide programme"].waitForExistence(timeout: 10))
        XCTAssertFalse(app.buttons.matching(NSPredicate(format: "identifier BEGINSWITH %@", "player.live.replay.")).firstMatch.exists)
        app.buttons["player.live.favorite"].tap()
        app.segmentedControls["player.live.tabs"].buttons["Channels"].tap()
        XCTAssertTrue(app.buttons.matching(NSPredicate(format: "label CONTAINS %@", "Local News")).firstMatch.waitForExistence(timeout: 5))
        capture("fixture-live-player-group-guide-and-favorite")
        app.buttons["player.panel.done"].tap()
        app.buttons["player.settings"].tap()
        let stopLive = app.buttons["player.stop"]
        scrollTo(stopLive); stopLive.tap()
        XCTAssertTrue(programme.waitForExistence(timeout: 5))
        app.buttons["channels.backToGroups"].tap()
        for _ in 0..<4 { if group.exists && group.isHittable { break }; groupList.swipeUp() }
        XCTAssertTrue(group.waitForExistence(timeout: 5))
        XCTAssertFalse(albaniaGroup.exists, "Country visibility changes must also apply to the groups page")
        XCTAssertFalse(app.segmentedControls["channels.browse.mode"].exists, "The root must not repeat groups under a Guide tab")
        let favoritesToggle = app.buttons["channels.favorites.toggle"]
        favoritesToggle.tap()
        XCTAssertTrue(app.buttons.matching(NSPredicate(format: "label CONTAINS %@", "Local News")).firstMatch.waitForExistence(timeout: 5))
        XCTAssertFalse(groupList.exists, "Favorites must replace the group list")
        favoritesToggle.tap()
        XCTAssertTrue(group.waitForExistence(timeout: 5)); group.tap()
        XCTAssertTrue(app.segmentedControls["channels.group.mode"].buttons["Channels"].isSelected)
        app.segmentedControls["channels.group.mode"].buttons["Guide"].tap()
        XCTAssertTrue(programme.waitForExistence(timeout: 5), "Each group retains its programme guide")
        // Remove only the local test playlist so subsequent production navigation tests start cleanly.
        app.buttons["Manage"].tap(); app.buttons["Remove playlist"].tap()
    }

    func testXtreamVodMoviesSeriesAndGuideBeyondSnapshot() throws {
        try exerciseXtreamVodAndGuide(longSeekCheck: false)
    }

    func testXtreamLongSeeksAndOverlappingGuide() throws {
        try exerciseXtreamVodAndGuide(longSeekCheck: true)
    }

    private func exerciseXtreamVodAndGuide(longSeekCheck: Bool) throws {
        app.terminate(); app.launchArguments = ["--torve-functional-review", "--torve-player-diagnostics"]; app.launch()
        let channels = app.buttons["navigation.channels"]
        XCTAssertTrue(channels.waitForExistence(timeout: 15)); channels.tap()
        let add = app.buttons["channels.addPlaylist"]
        if add.waitForExistence(timeout: 3) { add.tap() }
        else { app.buttons["channels.manage"].tap(); app.buttons["Add playlist"].tap() }
        app.segmentedControls.buttons["Xtream Codes"].tap()
        enter("playlist.name", text: "Local on-demand library")
        enter("playlist.server", text: "http://127.0.0.1:18172/xtream")
        enter("playlist.username", text: "fixture")
        let password = app.secureTextFields["playlist.password"]
        password.tap(); password.typeText("test-only")
        app.buttons["playlist.submit"].tap()
        let onDemand = app.buttons["channels.onDemand"]
        let movies = app.buttons["channels.vod.movies"]
        XCTAssertTrue(onDemand.waitForExistence(timeout: 30))
        XCTAssertFalse(movies.exists, "On-demand rows must not take space above live channel groups")
        let passwordSheet = app.sheets["Save Password?"]
        for _ in 0..<2 where passwordSheet.waitForExistence(timeout: 2) {
            let dismiss = passwordSheet.buttons["Not Now"].frame
            let point = CGPoint(x: dismiss.midX, y: dismiss.midY)
            XCTAssertTrue(app.frame.contains(point))
            app.coordinate(withNormalizedOffset: .zero).withOffset(CGVector(dx: point.x, dy: point.y)).tap()
            let dismissed = XCTNSPredicateExpectation(predicate: NSPredicate { _, _ in !passwordSheet.exists }, object: app)
            if XCTWaiter.wait(for: [dismissed], timeout: 3) == .completed { break }
        }
        let catalogueReady = XCTNSPredicateExpectation(predicate: NSPredicate { _, _ in onDemand.isHittable }, object: app)
        XCTAssertEqual(XCTWaiter.wait(for: [catalogueReady], timeout: 5), .completed,
            "The saved on-demand catalogue must be usable after dismissing the password sheet")
        // Saved catalogues stay browsable; only the source playback needs Apple access.
        app.terminate(); app.launchArguments = []; app.launch()
        XCTAssertTrue(channels.waitForExistence(timeout: 30)); channels.tap()
        XCTAssertTrue(onDemand.waitForExistence(timeout: 10)); onDemand.tap()
        XCTAssertTrue(movies.waitForExistence(timeout: 10)); movies.tap()
        XCTAssertTrue(app.buttons["vod.groups.sort"].exists)
        app.buttons["vod.group.VOD: Local movies"].tap()
        XCTAssertTrue(app.buttons["vod.titles.sort"].exists)
        let movie = app.buttons.matching(NSPredicate(format: "label == %@", "Local test movie")).firstMatch
        XCTAssertTrue(movie.waitForExistence(timeout: 10)); movie.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.5)).tap()
        XCTAssertTrue(app.descendants(matching: .any)["premium.feature-gate"].waitForExistence(timeout: 10))
        XCTAssertFalse(app.buttons["player.close"].exists)
        capture("xtream-vod-public-browse-and-playback-premium-boundary")
        app.terminate(); app.launchArguments = ["--torve-functional-review", "--torve-player-diagnostics"]; app.launch()
        XCTAssertTrue(channels.waitForExistence(timeout: 15)); channels.tap()
        XCTAssertTrue(onDemand.waitForExistence(timeout: 10)); onDemand.tap()
        XCTAssertTrue(movies.waitForExistence(timeout: 10)); movies.tap()
        app.buttons["vod.group.VOD: Local movies"].tap()
        XCTAssertTrue(movie.waitForExistence(timeout: 10)); movie.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.5)).tap()
        let pause = app.buttons["player.playPause"]
        XCTAssertTrue(pause.waitForExistence(timeout: 15)); waitForEngine("buffering=false")
        waitForEngineNumber("duration", expected: 150); assertPlaybackChromeIsExclusive()
        app.buttons["player.close"].tap()
        app.buttons["nowPlaying.stop"].tap()
        app.navigationBars.buttons.firstMatch.tap()
        app.navigationBars.buttons.firstMatch.tap()
        let shows = app.buttons["channels.vod.shows"]
        XCTAssertTrue(shows.waitForExistence(timeout: 10)); shows.tap()
        app.buttons["vod.group.VOD: Local shows"].tap()
        let show = app.buttons["Local test show"]
        XCTAssertTrue(show.waitForExistence(timeout: 10)); show.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.5)).tap()
        let firstEpisode = app.buttons["vod.episode.501"]
        XCTAssertTrue(firstEpisode.waitForExistence(timeout: 15))
        app.buttons["vod.season"].tap(); app.buttons["Season 2"].tap()
        let secondEpisode = app.buttons["vod.episode.502"]
        XCTAssertTrue(secondEpisode.waitForExistence(timeout: 5)); secondEpisode.tap()
        XCTAssertTrue(pause.waitForExistence(timeout: 15)); waitForEngine("buffering=false")
        waitForEngineNumber("duration", expected: longSeekCheck ? 360 : 150); assertPlaybackChromeIsExclusive()
        if longSeekCheck { exerciseLongVodSeeks() }
        XCTAssertTrue(app.staticTexts.matching(NSPredicate(format: "label CONTAINS %@", "Second original episode")).firstMatch.exists,
            "A series must play the selected episode, never a fabricated stream using the series ID")
        capturePlaybackScreen("xtream-selected-season-and-real-episode-playback")
        app.buttons["player.close"].tap(); app.buttons["nowPlaying.stop"].tap()
        for _ in 0..<4 { app.navigationBars.buttons.firstMatch.tap() }
        let miami = app.buttons.matching(NSPredicate(format: "identifier BEGINSWITH %@ AND label CONTAINS %@", "channels.group.", "Miami")).firstMatch
        // This is the Channels list, not the player's settings scroll view.
        let groupList = app.collectionViews["channels.groupList"]
        for _ in 0..<4 { if miami.exists && miami.isHittable { break }; groupList.swipeUp() }
        XCTAssertTrue(miami.waitForExistence(timeout: 5)); XCTAssertTrue(miami.isHittable); miami.tap()
        app.segmentedControls["channels.group.mode"].buttons["Guide"].tap()
        let programme = app.buttons.matching(NSPredicate(format: "label CONTAINS %@", "Miami evening news")).firstMatch
        XCTAssertTrue(programme.waitForExistence(timeout: 30),
            "The selected group's saved guide must load after 160 other channel schedules")
        if longSeekCheck {
            let duplicate = app.buttons.matching(NSPredicate(format: "label CONTAINS %@", "Miami evening news"))
            XCTAssertEqual(duplicate.count, 1, "Shifted duplicate programmes must render as one card")
            let next = app.buttons.matching(NSPredicate(format: "label CONTAINS %@", "Miami next programme")).firstMatch
            XCTAssertTrue(next.waitForExistence(timeout: 5))
            XCTAssertLessThanOrEqual(programme.frame.maxX, next.frame.minX + 1,
                "Conflicting schedules must not paint text or cards over each other")
        }
        capture("xtream-miami-guide-outside-bounded-snapshot")
        app.buttons["Manage"].tap(); app.buttons["Remove playlist"].tap()
    }

    private func exerciseLongVodSeeks() {
        let forward = app.buttons["player.forward"]
        let before = engineNumber("position") ?? 0
        let loads = engineNumber("loads") ?? -1
        XCTAssertGreaterThan(loads, 0)
        for _ in 0..<5 { forward.tap() }
        waitForSettledSeek(near: before + 75, tolerance: 8)
        XCTAssertEqual(engineNumber("loads") ?? -1, loads, "Seeking must keep the same media input")
        app.sliders["player.seek"].adjust(toNormalizedSliderPosition: 0.84)
        waitForSettledSeek(near: 302, tolerance: 15)
        XCTAssertGreaterThan(engineNumber("position") ?? 0, 285)
        capturePlaybackScreen("long-vod-playing-seek-beyond-five-minutes")
        // Rewind while playing, then wait past the former stall timeout. The
        // pre-seek position must not remain the health timer's high-water mark.
        app.sliders["player.seek"].adjust(toNormalizedSliderPosition: 0.30)
        waitForSettledSeek(near: 108, tolerance: 15)
        let rewound = engineNumber("position") ?? 0
        let advancing = XCTNSPredicateExpectation(predicate: NSPredicate { [self] _, _ in
            (engineNumber("position") ?? 0) > rewound + 27 &&
                (app.staticTexts["player.review.state"].value as? String ?? "").contains("failed=false")
        }, object: app)
        XCTAssertEqual(XCTWaiter.wait(for: [advancing], timeout: 35), .completed)
        // Paused bursts retain pause and decode the requested frame too.
        app.tap(); let pause = app.buttons["player.playPause"]
        XCTAssertTrue(pause.waitForExistence(timeout: 3)); if pause.label == "Pause" { pause.tap() }
        let paused = engineNumber("position") ?? 0
        for _ in 0..<3 { app.buttons["player.forward"].tap() }
        waitForSettledSeek(near: paused + 45, tolerance: 3)
        waitForEngine("paused=true")
        XCTAssertEqual(engineNumber("loads") ?? -1, loads, "Paused seeks must keep the same media input")
        capturePlaybackScreen("long-vod-repeated-skips-and-paused-frame")
    }

    private func waitForSettledSeek(near target: Double, tolerance: Double) {
        var lastState = "", lastFrame: Int?
        let reached = XCTNSPredicateExpectation(predicate: NSPredicate { [self] _, _ in
            let state = app.staticTexts["player.review.state"].value as? String ?? ""
            lastState = state; lastFrame = renderedFixtureSeconds()
            print("[TorveSeekCheck] target=\(target) frame=\(lastFrame ?? -1) \(state)")
            guard state.contains("seeking=false"), state.contains("buffering=false"), state.contains("failed=false"),
                  let position = engineNumber("position"), let frame = lastFrame else { return false }
            let frameTime = position.truncatingRemainder(dividingBy: 256)
            return abs(position - target) <= tolerance && abs(Double(frame) - frameTime) < 3
        }, object: app)
        XCTAssertEqual(XCTWaiter.wait(for: [reached], timeout: 25), .completed,
            "A long or repeated seek must decode the requested frame and resume without a source failure; frame=\(lastFrame ?? -1); \(lastState)")
    }

    func testJellyfinServerPostersRatingsAndHighBitratePlayback() throws {
        app.terminate(); app.launchArguments = ["--torve-functional-review", "--torve-player-diagnostics", "--torve-library-account-review"]; app.launch()
        let library = app.buttons["tab.library"]
        XCTAssertTrue(library.waitForExistence(timeout: 15)); library.tap()
        app.buttons["library.section.jellyfin"].tap()
        let connect = app.buttons["Connect Jellyfin"]
        XCTAssertTrue(connect.waitForExistence(timeout: 10)); connect.tap()
        let server = app.textFields["jellyfin.server"]
        for _ in 0..<4 { if server.exists && server.isHittable { break }; app.swipeUp() }
        XCTAssertTrue(server.waitForExistence(timeout: 5)); server.tap(); server.typeText("http://127.0.0.1:18172/jellyfin")
        let key = app.secureTextFields["jellyfin.key"]
        key.tap(); key.typeText("test-only")
        let save = app.buttons["jellyfin.connect"]
        for _ in 0..<4 { if save.exists && save.isHittable { break }; app.swipeUp() }
        XCTAssertTrue(save.waitForExistence(timeout: 5)); save.tap()
        XCTAssertTrue(app.staticTexts.matching(NSPredicate(format: "label BEGINSWITH %@", "Connection successful")).firstMatch.waitForExistence(timeout: 15))
        app.navigationBars.buttons.firstMatch.tap()
        let movie = app.buttons.matching(NSPredicate(format: "label == %@", "Original movie, 2026")).firstMatch
        XCTAssertTrue(movie.waitForExistence(timeout: 15))
        // This expected system sheet is handled explicitly, without an
        // interruption monitor. Touch its visible action in screen coordinates.
        let passwordSheet = app.sheets["Save Password?"]
        for _ in 0..<2 where passwordSheet.waitForExistence(timeout: 2) {
            let dismiss = passwordSheet.buttons["Not Now"].frame
            let point = CGPoint(x: dismiss.midX, y: dismiss.midY)
            XCTAssertTrue(app.frame.contains(point))
            app.coordinate(withNormalizedOffset: .zero).withOffset(CGVector(dx: point.x, dy: point.y)).tap()
            let dismissed = XCTNSPredicateExpectation(predicate: NSPredicate { _, _ in !passwordSheet.exists }, object: app)
            if XCTWaiter.wait(for: [dismissed], timeout: 3) == .completed { break }
        }
        let rating = app.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS %@", "Jellyfin community rating, 7.7")).firstMatch
        XCTAssertTrue(rating.waitForExistence(timeout: 10), "A server-only rating must be shown with its real source")
        let posterLoaded = XCTNSPredicateExpectation(predicate: NSPredicate { [self] _, _ in
            let point = CGPoint(x: movie.frame.midX, y: movie.frame.midY)
            guard let image = app.screenshot().image.cgImage,
                  let brightness = pixelLuminance(image, at: point, frame: app.frame) else { return false }
            // The saved failure was blue but dimmed by an undismissed prompt.
            // Require the actual unobscured server image before touching it.
            // The original server image averages 54.7; the blocking prompt
            // reduced the saved screen sample to 28.3.
            return brightness > 52 && hasBluePixels(at: point)
        }, object: app)
        XCTAssertEqual(XCTWaiter.wait(for: [posterLoaded], timeout: 10), .completed,
            "The server poster must be loaded and unobscured by the password prompt")
        capture("jellyfin-standard-server-poster-and-labelled-rating")
        // SwiftUI exposes the scaled artwork's unclipped bounds to XCTest.
        // Its visible centre is inside this card; touch it as a user does, then
        // require the real player, decoded duration, moving video and seeking.
        XCTAssertTrue(app.frame.contains(CGPoint(x: movie.frame.midX, y: movie.frame.midY)))
        movie.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.5)).tap()
        let pause = app.buttons["player.playPause"]
        XCTAssertTrue(pause.waitForExistence(timeout: 15)); waitForEngineNumber("duration", expected: 60)
        waitForEngine("buffering=false")
        let originalPosition = engineNumber("position") ?? 0
        let advances = XCTNSPredicateExpectation(predicate: NSPredicate { [self] _, _ in
            let state = app.staticTexts["player.review.state"].value as? String ?? ""
            return (engineNumber("position") ?? 0) > originalPosition + 8 && state.contains("buffering=false")
        }, object: app)
        XCTAssertEqual(XCTWaiter.wait(for: [advances], timeout: 20), .completed,
            "An authenticated 8 Mbps server movie must sustain actual playback")
        if !pause.exists || !pause.isHittable { tapPicture() }
        if pause.label == "Pause" { pause.tap() }
        waitForValue(pause, key: "label", value: "Play")
        app.sliders["player.seek"].adjust(toNormalizedSliderPosition: 0.55)
        waitForEngine("seeking=false"); waitForEngine("buffering=false")
        let target = elapsedSeconds(app.staticTexts["player.elapsed"].label)
        assertRenderedFixtureTime(near: Double(target))
        app.buttons["player.close"].tap()
        app.buttons["nowPlaying.return"].tap()
        XCTAssertTrue(pause.waitForExistence(timeout: 5)); assertPlaybackChromeIsExclusive()
        assertRenderedFixtureTime(near: Double(target))
        capturePlaybackScreen("jellyfin-high-bitrate-range-seek-and-retained-return")
        app.buttons["player.close"].tap(); app.buttons["nowPlaying.stop"].tap()
        let sports = app.buttons.matching(NSPredicate(format: "label == %@", "Original sports video, 2026")).firstMatch
        XCTAssertTrue(sports.waitForExistence(timeout: 5))
        XCTAssertTrue(app.frame.contains(CGPoint(x: sports.frame.midX, y: sports.frame.midY)))
        sports.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.5)).tap()
        XCTAssertTrue(pause.waitForExistence(timeout: 15)); waitForEngineNumber("duration", expected: 60)
        waitForEngine("buffering=false"); waitForEngine("failed=false")
        if !app.buttons["player.close"].isHittable { tapPicture() }
        app.buttons["player.close"].tap(); app.buttons["nowPlaying.stop"].tap()
        app.buttons["libraryReview.end"].tap()
        XCTAssertTrue(app.staticTexts["libraryReview.finished"].waitForExistence(timeout: 10),
            "The isolated local account must be cleared before subsequent checks")
    }

    func testLocalChannelPlaybackPresentationAndRecents() throws {
        XCUIDevice.shared.orientation = .portrait
        app.terminate(); app.launchArguments = ["--torve-functional-review", "--torve-player-diagnostics"]; app.launch()
        let channels = app.buttons["navigation.channels"]
        XCTAssertTrue(channels.waitForExistence(timeout: 15)); channels.tap()
        let add = app.buttons["channels.addPlaylist"]
        if add.waitForExistence(timeout: 3) { add.tap() }
        else { app.buttons["channels.manage"].tap(); app.buttons["Add playlist"].tap() }
        app.segmentedControls.buttons["Xtream Codes"].tap()
        enter("playlist.name", text: "Local playback session")
        enter("playlist.server", text: "http://127.0.0.1:18172/xtream")
        enter("playlist.username", text: "fixture")
        let password = app.secureTextFields["playlist.password"]
        XCTAssertTrue(password.exists); password.tap(); password.typeText("test-only")
        app.buttons["playlist.submit"].tap()
        let group = app.buttons["channels.group.Germany News"]
        XCTAssertTrue(group.waitForExistence(timeout: 30))
        let passwordSheet = app.sheets["Save Password?"]
        for _ in 0..<2 where passwordSheet.waitForExistence(timeout: 2) {
            let dismiss = passwordSheet.buttons["Not Now"].frame
            let point = CGPoint(x: dismiss.midX, y: dismiss.midY)
            XCTAssertTrue(app.frame.contains(point))
            app.coordinate(withNormalizedOffset: .zero).withOffset(CGVector(dx: point.x, dy: point.y)).tap()
            let dismissed = XCTNSPredicateExpectation(predicate: NSPredicate { _, _ in !passwordSheet.exists }, object: app)
            if XCTWaiter.wait(for: [dismissed], timeout: 3) == .completed { break }
        }
        XCTAssertTrue(group.isHittable, "The saved channels must be usable after the password prompt is dismissed"); group.tap()
        let channel = app.buttons.matching(NSPredicate(format: "identifier BEGINSWITH %@ AND label == %@", "channels.channel.", "Local News")).firstMatch
        XCTAssertTrue(channel.waitForExistence(timeout: 15)); channel.tap()
        let pause = app.buttons["player.playPause"]
        XCTAssertTrue(pause.waitForExistence(timeout: 15)); waitForEngine("buffering=false")
        waitForValue(pause, key: "label", value: "Pause"); waitForEngine("loads=1")
        assertPlaybackChromeIsExclusive()
        capturePlaybackScreen("channel-fullscreen-portrait-without-tabs-or-return-bar")
        for landscape in [true, false] {
            XCUIDevice.shared.orientation = landscape ? .landscapeLeft : .portrait
            let rotated = XCTNSPredicateExpectation(predicate: NSPredicate { [self] _, _ in
                (app.frame.width > app.frame.height) == landscape
            }, object: app)
            XCTAssertEqual(XCTWaiter.wait(for: [rotated], timeout: 8), .completed)
            waitForControlsToHide(pause)
            assertBluePixels(at: CGPoint(x: app.frame.width * 0.25, y: app.frame.height * 0.5), message: "Live video must remain visible after rotation")
            tapPicture(); XCTAssertTrue(pause.waitForExistence(timeout: 5))
            assertPlaybackChromeIsExclusive()
            capturePlaybackScreen(landscape ? "channel-fullscreen-landscape-without-tabs" : "channel-fullscreen-returned-portrait")
            // Snapshot synthesis can outlast the controls' idle timer.
            // Reveal a fresh set before exercising Back.
            waitForControlsToHide(pause); tapPicture()
            app.buttons["player.close"].tap()
            let back = app.buttons["nowPlaying.return"]
            XCTAssertTrue(back.waitForExistence(timeout: 8), "Every Back must preserve a Return action")
            let elapsed = app.staticTexts["nowPlaying.elapsed"]
            let before = elapsed.label
            let advancing = XCTNSPredicateExpectation(predicate: NSPredicate(format: "label != %@", before), object: elapsed)
            XCTAssertEqual(XCTWaiter.wait(for: [advancing], timeout: 6), .completed, "The same channel must keep playing while minimized")
            XCTAssertTrue(app.buttons["nowPlaying.stop"].isHittable)
            back.tap()
            XCTAssertTrue(pause.waitForExistence(timeout: 8)); waitForEngine("loads=1")
            assertPlaybackChromeIsExclusive()
        }
        // Stop from the return bar must stop the actual decoder, not merely hide it.
        waitForControlsToHide(pause); tapPicture(); app.buttons["player.close"].tap()
        let stop = app.buttons["nowPlaying.stop"]
        XCTAssertTrue(stop.waitForExistence(timeout: 8)); stop.tap()
        waitForStoppedPlaybackSession()
        XCTAssertFalse(app.buttons["nowPlaying.return"].exists)
        XCTAssertTrue(channel.waitForExistence(timeout: 8))
        app.buttons["Manage"].tap(); app.buttons["channels.recent"].tap()
        XCTAssertTrue(channel.waitForExistence(timeout: 8), "Playing from a group must populate recent channels")
        channel.tap()
        XCTAssertTrue(pause.waitForExistence(timeout: 15)); waitForEngine("buffering=false")
        assertPlaybackChromeIsExclusive()
        // Stop inside the full-screen player also clears the retained session.
        waitForControlsToHide(pause); tapPicture()
        app.buttons["player.settings"].tap()
        let stopPlayer = app.buttons["player.stop"]
        scrollTo(stopPlayer); stopPlayer.tap(); waitForStoppedPlaybackSession()
        app.terminate(); app.launch()
        XCTAssertTrue(channels.waitForExistence(timeout: 15)); channels.tap()
        let manage = app.buttons["Manage"]
        XCTAssertTrue(manage.waitForExistence(timeout: 15)); manage.tap()
        app.buttons["channels.recent"].tap()
        XCTAssertTrue(channel.waitForExistence(timeout: 10), "Recent channels must survive an app restart")
        capturePlaybackScreen("channel-history-retained-after-restart")
        app.buttons["Done"].tap()
        manage.tap(); app.buttons["Remove playlist"].tap()
    }

    private func capturePlaybackScreen(_ name: String) {
        // Application screenshots crop the landscape simulator capture.
        let attachment = XCTAttachment(screenshot: XCUIScreen.main.screenshot())
        attachment.name = name; attachment.lifetime = .keepAlways; add(attachment)
    }

    private func assertPlaybackChromeIsExclusive(file: StaticString = #filePath, line: UInt = #line) {
        let hidden = XCTNSPredicateExpectation(predicate: NSPredicate { [self] _, _ in
            let tabBar = app.tabBars.firstMatch
            // Asking isHittable of an absent element triggers XCTest's retries.
            return (!tabBar.exists || !tabBar.isHittable)
                && app.buttons.matching(identifier: "nowPlaying.return").count == 0
                && app.buttons.matching(identifier: "nowPlaying.stop").count == 0
        }, object: app)
        XCTAssertEqual(XCTWaiter.wait(for: [hidden], timeout: 15), .completed,
            "Full-screen playback must hide both the tab bar and return bar", file: file, line: line)
    }

    private func waitForStoppedPlaybackSession(file: StaticString = #filePath, line: UInt = #line) {
        let state = app.staticTexts["nowPlaying.review.state"]
        XCTAssertTrue(state.waitForExistence(timeout: 8), file: file, line: line)
        let stopped = XCTNSPredicateExpectation(predicate: NSPredicate(format: "value CONTAINS %@ AND value CONTAINS %@ AND value CONTAINS %@", "active=false", "playing=false", "decoderStopped=true"), object: state)
        let result = XCTWaiter.wait(for: [stopped], timeout: 8)
        if result != .completed {
            let attachment = XCTAttachment(string: state.value as? String ?? state.debugDescription)
            attachment.name = "Actual decoder state after Stop"; attachment.lifetime = .keepAlways; add(attachment)
        }
        XCTAssertEqual(result, .completed,
            "Stop must release the actual decoder and active session", file: file, line: line)
    }

    func testLocalPlaybackCanMinimizeAndReturnWithoutReloading() throws {
        openLocalPlayback()
        for native in [false, true] {
            if native { chooseLocalPlayer("native") }
            let pause = app.buttons["player.playPause"]
            if pause.label == "Play" { pause.tap() }
            waitForValue(pause, key: "label", value: "Pause")
            waitForEngine(native ? "loads=2" : "loads=1")
            waitForControlsToHide(pause); tapPicture()
            app.buttons["player.close"].tap()
            let back = app.buttons["nowPlaying.return"]
            XCTAssertTrue(back.waitForExistence(timeout: 5), "Back must leave an accessible return control")
            let elapsed = app.staticTexts["nowPlaying.elapsed"]
            let before = elapsed.label
            let advancing = XCTNSPredicateExpectation(predicate: NSPredicate(format: "label != %@", before), object: elapsed)
            XCTAssertEqual(XCTWaiter.wait(for: [advancing], timeout: 6), .completed, "The real player must keep advancing while minimized")
            capture(native ? "fixture-native-minimized-playback" : "fixture-vlc-minimized-playback")
            let miniPause = app.buttons["nowPlaying.playPause"]
            miniPause.tap(); waitForValue(miniPause, key: "label", value: "Play")
            let retainedPosition = elapsed.label
            back.tap()
            XCTAssertTrue(pause.waitForExistence(timeout: 5))
            waitForValue(pause, key: "label", value: "Play")
            assertPlaybackChromeIsExclusive()
            waitForEngine(native ? "loads=2" : "loads=1")
            XCTAssertLessThanOrEqual(abs(elapsedSeconds(app.staticTexts["player.elapsed"].label) - elapsedSeconds(retainedPosition)), 1, "Returning must preserve the paused position")
            capture(native ? "fixture-native-returned-playback" : "fixture-vlc-returned-playback")
        }
        app.buttons["player.close"].tap()
        app.buttons["nowPlaying.stop"].tap()
        waitForStoppedPlaybackSession()
        XCTAssertFalse(app.buttons["nowPlaying.return"].exists, "Explicit Stop must end the retained session")
        XCTAssertTrue(app.buttons["playbackReview.open"].exists)
    }

    func testLocalNetworkVideoPictureAndCompletedSeeks() throws {
        XCUIDevice.shared.orientation = .portrait
        app.terminate(); app.launchArguments = ["--torve-functional-review", "--torve-playback-review"]; app.launch()
        let open = app.buttons["playbackReview.network"]
        XCTAssertTrue(open.waitForExistence(timeout: 10)); open.tap()
        let pause = app.buttons["player.playPause"]
        XCTAssertTrue(pause.waitForExistence(timeout: 15))
        waitForValue(pause, key: "label", value: "Pause")
        waitForEngineNumber("duration", expected: 150)
        waitForEngine("buffering=false")
        waitForControlsToHide(pause)
        assertBluePixels(at: CGPoint(x: app.frame.width * 0.25, y: app.frame.height * 0.5),
                         message: "The H.264/E-AC-3 network stream must render video, rather than only expose audio and tracks")
        capture("fixture-h264-eac3-visible-network-video")
        tapPicture(); XCTAssertTrue(pause.waitForExistence(timeout: 5)); pause.tap()
        waitForValue(pause, key: "label", value: "Play")
        app.sliders["player.seek"].adjust(toNormalizedSliderPosition: 0.5)
        waitForEngine("seeking=false"); waitForEngine("buffering=false")
        waitForEngine("loads=1"); waitForEngine("paused=true")
        captureEngineState("network-scrub-completed")
        waitForEngine("failed=false")
        let target = elapsedSeconds(app.staticTexts["player.elapsed"].label)
        XCTAssertGreaterThan(target, 40)
        XCTAssertLessThan(target, 110)
        assertRenderedFixtureTime(near: Double(target))
        let pausedFrame = renderedFixtureSeconds()
        let changedFrame = XCTNSPredicateExpectation(predicate: NSPredicate { [self] _, _ in
            guard let first = pausedFrame, let current = renderedFixtureSeconds() else { return false }
            return first != current
        }, object: app)
        changedFrame.isInverted = true
        XCTAssertEqual(XCTWaiter.wait(for: [changedFrame], timeout: 2), .completed,
                       "A paused network seek must retain the rendered frame even if VLC's cached time drifts")
        app.buttons["player.forward"].tap()
        waitForEngine("seeking=false"); waitForEngine("buffering=false")
        captureEngineState("network-forward-completed")
        waitForEngine("failed=false")
        assertRenderedFixtureTime(near: Double(target + 15))
        app.buttons["player.rewind"].tap()
        waitForEngine("seeking=false"); waitForEngine("buffering=false")
        captureEngineState("network-rewind-completed")
        waitForEngine("failed=false")
        assertRenderedFixtureTime(near: Double(target))
        waitForEngine("loads=1")
        // Reproduce the reported explicit 16:9 format, then inspect actual
        // decoder pixels across rotation while the stream remains paused.
        app.buttons["player.picture"].tap()
        app.buttons["player.picture.widescreen"].tap()
        app.buttons["player.panel.done"].tap()
        waitForEngine("ratio=16:9")
        tapPicture(); waitForControlsToHide(pause)
        assertRenderedFixtureTime(near: Double(target))
        capture("fixture-network-uncropped-portrait-16-9")
        XCUIDevice.shared.orientation = .landscapeLeft
        let rotationCapture = XCTAttachment(screenshot: XCUIScreen.main.screenshot())
        rotationCapture.name = "fixture-network-fullscreen-rotation-before-clock-check"
        rotationCapture.lifetime = .keepAlways; add(rotationCapture)
        let landscape = XCTNSPredicateExpectation(predicate: NSPredicate { [self] _, _ in
            app.frame.width > app.frame.height && renderedFixtureSeconds().map { abs(Double($0) - Double(target)) < 2 } == true
        }, object: app)
        XCTAssertEqual(XCTWaiter.wait(for: [landscape], timeout: 10), .completed,
                       "Rotation must retain the complete video frame and the paused playhead")
        waitForEngine("loads=1"); waitForEngine("paused=true")
        capture("fixture-network-visible-landscape-16-9")
        XCUIDevice.shared.orientation = .portrait
        let portrait = XCTNSPredicateExpectation(predicate: NSPredicate { [self] _, _ in
            app.frame.height > app.frame.width && renderedFixtureSeconds().map { abs(Double($0) - Double(target)) < 2 } == true
        }, object: app)
        XCTAssertEqual(XCTWaiter.wait(for: [portrait], timeout: 10), .completed,
                       "Returning to portrait must fit the complete frame without reopening the source")
        waitForEngine("loads=1")
        if !pause.exists { tapPicture() }
        pause.tap(); waitForValue(pause, key: "label", value: "Pause")
        let advancing = XCTNSPredicateExpectation(predicate: NSPredicate { [self] _, _ in
            guard let clock = engineNumber("clock"), let frame = renderedFixtureSeconds() else { return false }
            return clock > Double(target) + 1 && clock < Double(target) + 10 &&
                Double(frame) > Double(target) + 1 && Double(frame) < Double(target) + 10
        }, object: app)
        XCTAssertEqual(XCTWaiter.wait(for: [advancing], timeout: 8), .completed,
                       "The network decoder must continue after scrubbing and both skip directions")
        waitForControlsToHide(pause)
        assertBluePixels(at: CGPoint(x: app.frame.width * 0.25, y: app.frame.height * 0.5),
                         message: "Completed seeks must preserve the actual video surface")
        capture("fixture-network-video-after-forward-and-back")
        tapPicture(); app.buttons["player.close"].tap(); app.buttons["nowPlaying.stop"].tap()
    }

    func testAuthenticatedNetworkPlaybackSupportsBothPlayersAndRetainedReturn() throws {
        XCUIDevice.shared.orientation = .portrait
        app.terminate(); app.launchArguments = ["--torve-functional-review", "--torve-playback-review"]; app.launch()
        let open = app.buttons["playbackReview.auth"]
        XCTAssertTrue(open.waitForExistence(timeout: 10)); open.tap()
        let pause = app.buttons["player.playPause"]
        XCTAssertTrue(pause.waitForExistence(timeout: 15))
        waitForEngineNumber("duration", expected: 150); waitForEngine("buffering=false")
        waitForControlsToHide(pause)
        assertRenderedFixtureTime(near: engineNumber("position") ?? 0)
        tapPicture(); pause.tap(); waitForValue(pause, key: "label", value: "Play")
        // VLC's stale pause clock only reproduces after time spent paused.
        Thread.sleep(forTimeInterval: 3)
        app.sliders["player.seek"].adjust(toNormalizedSliderPosition: 0.3)
        waitForEngine("seeking=false"); waitForEngine("buffering=false")
        let target = elapsedSeconds(app.staticTexts["player.elapsed"].label)
        assertRenderedFixtureTime(near: Double(target)); waitForEngine("loads=1")
        app.buttons["player.settings"].tap()
        let native = app.buttons["player.mode.native"]
        scrollTo(native); native.tap(); app.buttons["player.panel.done"].tap()
        waitForEngine("mode=native"); waitForEngine("buffering=false")
        assertRenderedFixtureTime(near: Double(target))
        app.buttons["player.forward"].tap()
        waitForEngine("seeking=false"); waitForEngine("buffering=false")
        assertRenderedFixtureTime(near: Double(target + 15))
        waitForEngine("failed=false"); waitForEngine("loads=2")
        app.buttons["player.close"].tap()
        let resume = app.buttons["nowPlaying.return"]
        XCTAssertTrue(resume.waitForExistence(timeout: 5)); resume.tap()
        XCTAssertTrue(pause.waitForExistence(timeout: 5)); waitForEngine("loads=2")
        assertRenderedFixtureTime(near: Double(target + 15))
        capture("fixture-authenticated-range-playback-and-retained-return")
        app.buttons["player.settings"].tap()
        let stop = app.buttons["player.stop"]
        scrollTo(stop); stop.tap()
        XCTAssertTrue(open.waitForExistence(timeout: 5))
    }

    func testLocalArtworkFailureUsesShowFallback() throws {
        app.terminate(); app.launchArguments = ["--torve-functional-review", "--torve-playback-review"]; app.launch()
        let card = app.buttons["Artwork fallback check"]
        XCTAssertTrue(card.waitForExistence(timeout: 10))
        let visible = XCTNSPredicateExpectation(predicate: NSPredicate { [self] _, _ in
            let point = CGPoint(x: card.frame.midX, y: card.frame.minY + card.frame.height * 0.3)
            return hasBluePixels(at: point)
        }, object: card)
        XCTAssertEqual(XCTWaiter.wait(for: [visible], timeout: 10), .completed,
                       "A failed first image must load and render the next show artwork URL")
        let poster = app.otherElements["playbackReview.posterFallback"]
        XCTAssertTrue(poster.waitForExistence(timeout: 5))
        let posterVisible = XCTNSPredicateExpectation(predicate: NSPredicate { [self] _, _ in
            hasBluePixels(at: CGPoint(x: poster.frame.midX, y: poster.frame.minY + poster.frame.height * 0.3))
        }, object: poster)
        XCTAssertEqual(XCTWaiter.wait(for: [posterVisible], timeout: 10), .completed,
                       "Catalogue posters must recover from a failed image request too")
        capture("fixture-artwork-failure-with-visible-fallback")
    }

    private func assertBluePixels(at point: CGPoint, message: String) {
        XCTAssertTrue(hasBluePixels(at: point), message)
    }
    private func assertRenderedFixtureTime(near expected: Double) {
        let reached = XCTNSPredicateExpectation(predicate: NSPredicate { [self] _, _ in
            guard let seconds = renderedFixtureSeconds() else { return false }
            return abs(Double(seconds) - expected) < 2
        }, object: app)
        XCTAssertEqual(XCTWaiter.wait(for: [reached], timeout: 8), .completed,
                       "The decoded frame timestamp must reach the requested position within two seconds")
        guard let seconds = renderedFixtureSeconds() else {
            XCTFail("The video frame timestamp is absent or unreadable"); return
        }
        XCTAssertLessThan(abs(Double(seconds) - expected), 2, "The actual rendered video must match the seek")
    }
    private func renderedFixtureSeconds() -> Int? {
        let frame = app.frame
        // Element screenshots can crop landscape bounds in portrait screen
        // coordinates. Capture the complete physical screen before projecting.
        let screenshot = XCUIScreen.main.screenshot().image
        guard let image = screenshot.cgImage, frame.width > 0, frame.height > 0 else { return nil }
        // The recording retains portrait pixels while the application's bounds
        // rotate. Project logical screen points into those physical pixels;
        // orientation metadata must not apply a second transform.
        let rotatedPixels = frame.width > frame.height && image.width < image.height
        // The full original 16:9 fixture is fitted in either orientation. The
        // calibration cells span its width, so a cropped picture cannot pass.
        let videoWidth: CGFloat = min(frame.width, frame.height * 16 / 9)
        let videoHeight: CGFloat = videoWidth * 9 / 16
        let rowY: CGFloat = frame.midY - videoHeight / 2 + videoHeight * 190 / 1080
        var levels: [Double] = []
        for cell in 0..<10 {
            let cellX: CGFloat = frame.midX - videoWidth / 2 + videoWidth * (CGFloat(cell) + 0.5) / 10
            var point = CGPoint(x: cellX, y: rowY), sampleFrame = frame
            if rotatedPixels {
                sampleFrame = CGRect(x: 0, y: 0, width: frame.height, height: frame.width)
                switch XCUIDevice.shared.orientation {
                case .landscapeLeft: point = CGPoint(x: frame.height - (rowY - frame.minY), y: cellX - frame.minX)
                case .landscapeRight: point = CGPoint(x: rowY - frame.minY, y: frame.width - (cellX - frame.minX))
                default: return nil
                }
            }
            guard let level = pixelLuminance(image, at: point, frame: sampleFrame) else { return nil }
            levels.append(level)
        }
        if frame.width > frame.height {
            print("[TorveFrame] bounds=\(frame.size) pixels=\(image.width)x\(image.height) orientation=\(screenshot.imageOrientation.rawValue) device=\(XCUIDevice.shared.orientation.rawValue) levels=\(levels)")
        }
        let black: Double = levels[0]
        let contrast: Double = levels[9] - black
        guard contrast > 20 else { return nil }
        var seconds: Int = 0
        for bit in 0..<8 {
            let normalized: Double = (levels[bit + 1] - black) / contrast
            if normalized >= 0.75 { seconds |= 1 << bit }
            else if normalized > 0.25 { return nil }
        }
        return seconds
    }
    private func pixelLuminance(_ image: CGImage, at point: CGPoint, frame: CGRect) -> Double? {
        let x: CGFloat = (point.x - frame.minX) * CGFloat(image.width) / frame.width
        let y: CGFloat = (point.y - frame.minY) * CGFloat(image.height) / frame.height
        guard let sample = image.cropping(to: CGRect(x: x - 2, y: y - 2, width: 4, height: 4)) else { return nil }
        var pixels: [UInt8] = [UInt8](repeating: 0, count: 64)
        return pixels.withUnsafeMutableBytes { storage -> Double? in
            guard let context = CGContext(data: storage.baseAddress, width: 4, height: 4, bitsPerComponent: 8,
                bytesPerRow: 16, space: CGColorSpaceCreateDeviceRGB(),
                bitmapInfo: CGBitmapInfo.byteOrder32Big.rawValue | CGImageAlphaInfo.premultipliedLast.rawValue) else { return nil }
            context.draw(sample, in: CGRect(x: 0, y: 0, width: 4, height: 4))
            let data: UnsafeMutableBufferPointer<UInt8> = storage.bindMemory(to: UInt8.self)
            var sum: Int = 0
            for pixel in 0..<16 {
                let offset: Int = pixel * 4
                sum += Int(data[offset]) + Int(data[offset + 1]) + Int(data[offset + 2])
            }
            return Double(sum) / 48
        }
    }
    private func hasBluePixels(at point: CGPoint) -> Bool {
        guard let image = app.screenshot().image.cgImage, app.frame.width > 0, app.frame.height > 0 else { return false }
        let x = (point.x - app.frame.minX) * CGFloat(image.width) / app.frame.width
        let y = (point.y - app.frame.minY) * CGFloat(image.height) / app.frame.height
        guard let sample = image.cropping(to: CGRect(x: x - 4, y: y - 4, width: 8, height: 8)) else { return false }
        var pixels = [UInt8](repeating: 0, count: 8 * 8 * 4)
        return pixels.withUnsafeMutableBytes { storage in
            guard let context = CGContext(data: storage.baseAddress, width: 8, height: 8, bitsPerComponent: 8,
                bytesPerRow: 32, space: CGColorSpaceCreateDeviceRGB(),
                bitmapInfo: CGBitmapInfo.byteOrder32Big.rawValue | CGImageAlphaInfo.premultipliedLast.rawValue) else { return false }
            context.draw(sample, in: CGRect(x: 0, y: 0, width: 8, height: 8))
            let data: UnsafeMutableBufferPointer<UInt8> = storage.bindMemory(to: UInt8.self)
            var bluePixels: Int = 0
            for pixel in 0..<64 {
                let offset: Int = pixel * 4
                let red: Int = Int(data[offset])
                let green: Int = Int(data[offset + 1])
                let blue: Int = Int(data[offset + 2])
                if blue > red + 15 && blue > 25 && green > red { bluePixels += 1 }
            }
            return bluePixels > 48
        }
    }

    private func enter(_ identifier: String, text: String) {
        let field = app.textFields[identifier]
        XCTAssertTrue(field.waitForExistence(timeout: 5)); field.tap(); field.typeText(text)
    }
    func testSwitchDownloadPlayerWhilePlayingFitAndFill() throws {
        openLocalPlayback()
        waitForEngine("mode=vlc")
        waitForEngine("rendered=true")
        let pause = app.buttons["player.playPause"]
        waitForValue(pause, key: "label", value: "Pause")
        for (index, player) in ["software", "compatibility", "software"].enumerated() {
            waitForControlsToHide(pause)
            tapPicture()
            let before = try XCTUnwrap(engineNumber("position"))
            chooseLocalPlayer(player)
            waitForEngine("loads=\(index + 2)")
            waitForEngine("software=\(player == "software")")
            waitForEngine("rendered=true")
            waitForEngine("buffering=false")
            waitForControlsToHide(pause)
            tapPicture()
            app.buttons["player.picture"].tap()
            app.buttons["player.picture.fill"].tap()
            app.buttons["player.picture.source"].tap()
            app.buttons["player.panel.done"].tap()
            waitForEngine("paused=false")
            waitForEngine("failed=false")
            XCTAssertEqual(try XCTUnwrap(engineNumber("loads")), Double(index + 2))
            XCTAssertGreaterThan(try XCTUnwrap(engineNumber("position")), before)
            XCTAssertGreaterThan(try XCTUnwrap(engineNumber("frames")), 0)
        }
    }

    func testSwitchDownloadPlayerRetainsPausedFrame() throws {
        openLocalPlayback()
        waitForEngine("mode=vlc")
        waitForEngine("rendered=true")
        let play = app.buttons["player.playPause"]
        waitForValue(play, key: "label", value: "Pause")
        app.buttons["player.forward"].tap()
        waitForEngine("seeking=false")
        play.tap()
        waitForValue(play, key: "label", value: "Play")
        let time = try XCTUnwrap(engineNumber("position"))
        XCTAssertGreaterThan(time, 10)
        for (index, player) in ["native", "compatibility", "software"].enumerated() {
            chooseLocalPlayer(player)
            waitForEngine("loads=\(index + 2)")
            waitForEngine(player == "native" ? "mode=native" : "mode=vlc")
            waitForEngine("buffering=false")
            if player != "native" {
                waitForEngine("software=\(player == "software")")
                waitForEngine("rendered=true")
            }
            waitForValue(play, key: "label", value: "Play")
            XCTAssertEqual(try XCTUnwrap(engineNumber("clock")), time, accuracy: 1.0)
        }
    }

    private func chooseLocalPlayer(_ name: String) {
        app.buttons["player.settings"].tap()
        let mode = app.buttons["player.mode.\(name)"]
        scrollTo(mode); mode.tap()
        app.buttons["player.panel.done"].tap()
    }
    private func openLocalPlayback() {
        XCUIDevice.shared.orientation = .portrait
        app.terminate(); app.launchArguments = ["--torve-functional-review", "--torve-playback-review"]; app.launch()
        let open = app.buttons["playbackReview.open"]
        XCTAssertTrue(open.waitForExistence(timeout: 10)); open.tap()
        XCTAssertTrue(app.buttons["player.playPause"].waitForExistence(timeout: 10))
    }
    private func waitForValue(_ element: XCUIElement, key: String, value: String) {
        let expected = XCTNSPredicateExpectation(predicate: NSPredicate(format: "%K == %@", key, value), object: element)
        let result = XCTWaiter.wait(for: [expected], timeout: 10)
        if result != .completed {
            let attachment = XCTAttachment(string: "Expected \(key)=\(value). Actual label=\(element.exists ? element.label : "absent"); value=\(String(describing: element.exists ? element.value : nil))\n\(app.debugDescription)")
            attachment.name = "player-failure-state"; attachment.lifetime = .keepAlways; add(attachment)
        }
        XCTAssertEqual(result, .completed)
    }
    private func waitForEngine(_ fragment: String) {
        let expected = XCTNSPredicateExpectation(predicate: NSPredicate(format: "value CONTAINS %@", fragment), object: app.staticTexts["player.review.state"])
        XCTAssertEqual(XCTWaiter.wait(for: [expected], timeout: 10), .completed, "The real playback engine must apply \(fragment)")
    }
    private func captureEngineState(_ name: String) {
        let state = app.staticTexts["player.review.state"].value as? String ?? "Playback diagnostics absent"
        let attachment = XCTAttachment(string: state)
        attachment.name = name; attachment.lifetime = .keepAlways; add(attachment)
    }
    private func engineNumber(_ key: String) -> Double? {
        guard let state = app.staticTexts["player.review.state"].value as? String,
              let entry = state.split(separator: ";").first(where: { $0.hasPrefix(key + "=") }) else { return nil }
        return Double(entry.dropFirst(key.count + 1))
    }
    private func waitForEngineNumber(_ key: String, expected: Double) {
        let field = app.staticTexts["player.review.state"]
        let predicate = NSPredicate { _, _ in
            guard let state = field.value as? String,
                  let entry = state.split(separator: ";").first(where: { $0.hasPrefix(key + "=") }),
                  let number = Double(entry.dropFirst(key.count + 1)) else { return false }
            return abs(number - expected) < 0.03
        }
        let result = XCTWaiter.wait(for: [XCTNSPredicateExpectation(predicate: predicate, object: field)], timeout: 10)
        if result != .completed {
            let attachment = XCTAttachment(string: "Expected \(key)=\(expected); real engine: \(String(describing: field.value))")
            attachment.name = "actual-engine-setting"; attachment.lifetime = .keepAlways; add(attachment)
        }
        XCTAssertEqual(result, .completed)
    }
    private func percentageValue(_ slider: XCUIElement) -> Double {
        // XCTest's thumb placement is approximate. Verify the displayed request
        // against the independent native engine getter, rather than an ideal drag coordinate.
        let raw = slider.value as? String ?? ""
        let number = Double(raw.replacingOccurrences(of: "%", with: ""))
        XCTAssertNotNil(number, "The setting must expose its actual percentage")
        return (number ?? -100) / 100
    }
    private func elapsedSeconds(_ value: String) -> Int {
        value.split(separator: ":").reduce(0) { $0 * 60 + (Int($1) ?? 0) }
    }
    private func scrollTo(_ element: XCUIElement) {
        XCTAssertTrue(element.waitForExistence(timeout: 5))
        let scroll = app.scrollViews["player.panel.scroll"]
        for _ in 0..<6 { if element.isHittable { return }; scroll.swipeUp() }
        XCTAssertTrue(element.isHittable)
    }
    private func waitForControlsToHide(_ element: XCUIElement) {
        let hidden = XCTNSPredicateExpectation(predicate: NSPredicate(format: "exists == false"), object: element)
        XCTAssertEqual(XCTWaiter.wait(for: [hidden], timeout: 9), .completed, "Idle playback controls should hide without stopping playback")
    }
    private func tapPicture() { app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.3)).tap() }

    func testConnectionWarningLeadsToItsCause() throws {
        app.terminate(); app.launchArguments = ["--torve-health-review"]; app.launch()
        let settings = app.buttons["home.settings"]
        XCTAssertTrue(settings.waitForExistence(timeout: 15))
        let homeWarning = app.buttons["home.connectionWarning"]
        XCTAssertTrue(homeWarning.waitForExistence(timeout: 5), "Home must name a configured failing connection")
        XCTAssertTrue(homeWarning.label.contains("Trakt.tv"))
        capture("fixture-home-connection-warning")
        let hidden = XCTNSPredicateExpectation(predicate: NSPredicate(format: "exists == false"), object: homeWarning)
        XCTAssertEqual(XCTWaiter.wait(for: [hidden], timeout: 12), .completed, "Home warning must expire after ten seconds")
        settings.tap()
        let warning = app.buttons["settings.connectionWarning"]
        XCTAssertTrue(warning.waitForExistence(timeout: 10), "The Home warning must remain visible at the top of Settings")
        XCTAssertTrue(warning.label.contains("Trakt.tv"), "The warning names the affected provider")
        capture("fixture-settings-connection-warning")
        warning.tap()
        let repair = app.buttons["connections.repair.trakt:account"]
        XCTAssertTrue(repair.waitForExistence(timeout: 10))
        XCTAssertTrue(app.staticTexts["Authorization expired. Reconnect Trakt to restore watch-history sync."].exists)
        XCTAssertTrue(app.descendants(matching: .any)["connections.provider.seerr"].exists, "Optional unconfigured services remain inspectable")
        capture("fixture-connection-warning-explanation")
        repair.tap()
        XCTAssertTrue(app.navigationBars["Trakt.tv"].waitForExistence(timeout: 10), "Repair opens the affected service")
        app.navigationBars.buttons.firstMatch.tap()
        app.navigationBars.buttons.firstMatch.tap()
        XCTAssertTrue(warning.waitForExistence(timeout: 10), "Viewing a warning must not falsely clear it")
    }
    func testHomeHeroCarouselAndDirectChannelsShortcut() throws {
        app.terminate(); app.launchArguments = []; app.launch()
        let hero = app.buttons["home.hero"]
        XCTAssertTrue(hero.waitForExistence(timeout: 45))
        let second = app.buttons["home.carousel.page.1"]
        XCTAssertTrue(second.waitForExistence(timeout: 15), "Trending must provide multiple featured titles")
        let before = hero.label
        second.tap()
        let changed = XCTNSPredicateExpectation(predicate: NSPredicate(format: "label != %@", before), object: hero)
        XCTAssertEqual(XCTWaiter.wait(for: [changed], timeout: 5), .completed)
        capture("production-home-carousel")
        let originalY = hero.frame.minY
        hero.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.8)).press(forDuration: 0.05,
            thenDragTo: hero.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.15)))
        XCTAssertFalse(app.scrollViews["detail.content"].exists, "A vertical swipe on a hero must scroll Home without opening details")
        XCTAssertLessThan(hero.frame.minY, originalY - 20, "Home must move when a vertical swipe starts on the carousel")
        let channels = app.buttons["navigation.channels"]
        XCTAssertTrue(channels.exists && channels.isHittable)
        channels.tap()
        XCTAssertTrue(app.navigationBars["Channels"].waitForExistence(timeout: 15))
        capture("production-direct-channels")
        app.navigationBars.buttons.firstMatch.tap()
        XCTAssertTrue(channels.waitForExistence(timeout: 10))

        func revealSetting(_ element: XCUIElement) {
            if element.isHittable { return }
            // Settings is a List, distinct from the player's scroll panel.
            for _ in 0..<3 { app.swipeDown() }
            for _ in 0..<10 {
                if element.isHittable { return }
                app.swipeUp()
            }
            XCTAssertTrue(element.isHittable)
        }
        func openLayout() {
            app.buttons["home.settings"].tap()
            openSettingsGroup("appearance")
            let layout = app.buttons["settings.homeLayout"]
            revealSetting(layout); layout.tap()
            XCTAssertTrue(app.navigationBars["Home layout"].waitForExistence(timeout: 10))
        }
        func setRow(_ name: String, enabled: Bool) -> Bool {
            let toggle = app.switches["home.layout.section.\(name)"]
            revealSetting(toggle)
            XCTAssertTrue(toggle.waitForExistence(timeout: 5))
            let before = (toggle.value as? String) == "1"
            if before != enabled { toggle.coordinate(withNormalizedOffset: CGVector(dx: 0.92, dy: 0.5)).tap() }
            waitForValue(toggle, key: "value", value: enabled ? "1" : "0")
            return before
        }
        func returnHome() {
            app.navigationBars.buttons.firstMatch.tap()
            app.navigationBars.buttons.firstMatch.tap()
            app.navigationBars.buttons.firstMatch.tap()
            XCTAssertTrue(app.buttons["home.settings"].waitForExistence(timeout: 10))
        }
        // Verify the production settings/state-flow bridge and rows that the
        // former fixed renderer never showed. No extra Mac test-suite run.
        openLayout()
        var saved: [String: Bool] = [:]
        for name in ["STREAMING_SERVICES", "ACTORS", "DIRECTORS"] { saved[name] = setRow(name, enabled: true) }
        returnHome()
        for name in ["STREAMING_SERVICES", "ACTORS", "DIRECTORS"] {
            let row = app.descendants(matching: .any)["home.row.section:\(name)"].firstMatch
            for _ in 0..<14 {
                if row.exists && row.frame.intersects(app.frame) { break }
                app.swipeUp()
            }
            XCTAssertTrue(row.exists, "The selected \(name) row must render even after the first seven rows")
        }
        capture("production-home-configured-services-actors-directors")
        openLayout(); _ = setRow("DIRECTORS", enabled: false); returnHome()
        let disabled = app.descendants(matching: .any).matching(identifier: "home.row.section:DIRECTORS")
        // Count the matching rows without resolving a missing firstMatch. The
        // latter can spend the entire timeout retrying an already removed row.
        let removed = XCTNSPredicateExpectation(predicate: NSPredicate { _, _ in disabled.count == 0 }, object: app)
        XCTAssertEqual(XCTWaiter.wait(for: [removed], timeout: 15), .completed,
                       "Disabling a row in Settings must update Home without signing out or relaunching")
        openLayout()
        for name in ["STREAMING_SERVICES", "ACTORS", "DIRECTORS"] { _ = setRow(name, enabled: saved[name] ?? false) }
        returnHome()
    }
    func testUnusedConnectionWarningsCanBeTurnedOff() throws {
        app.terminate(); app.launchArguments = ["--torve-health-review"]; app.launch()
        app.buttons["home.settings"].tap()
        app.buttons["settings.connectionWarning"].tap()
        let preferences = app.buttons["connections.warningPreferences"]
        XCTAssertTrue(preferences.waitForExistence(timeout: 10)); preferences.tap()
        let trakt = app.switches["connections.alert.TRAKT"]
        XCTAssertTrue(trakt.waitForExistence(timeout: 10))
        // SwiftUI exposes the whole Form row as a switch. Tap its actual control.
        trakt.coordinate(withNormalizedOffset: CGVector(dx: 0.92, dy: 0.5)).tap()
        let off = XCTNSPredicateExpectation(predicate: NSPredicate(format: "value == %@", "0"), object: trakt)
        XCTAssertEqual(XCTWaiter.wait(for: [off], timeout: 5), .completed)
        app.buttons["Done"].tap()
        XCTAssertTrue(app.staticTexts["Warnings off"].waitForExistence(timeout: 10))
        XCTAssertTrue(app.buttons["connections.repair.trakt:account"].exists, "Muting a warning must preserve repair controls")
        capture("fixture-muted-trakt-warning")
        app.navigationBars.buttons.firstMatch.tap()
        XCTAssertFalse(app.buttons["settings.connectionWarning"].exists)
        app.navigationBars.buttons.firstMatch.tap()
        XCTAssertEqual(app.buttons["home.settings"].label, "Settings")
    }
    func testPublicBrowseAndPlaybackPremiumBoundary() throws {
        app.terminate(); app.launchArguments = []; app.launch()
        XCTAssertTrue(app.buttons["home.hero"].waitForExistence(timeout: 45), "Home must be browsable without sign-in or a subscription")
        capture("public-home-without-subscription")
        app.buttons["tab.search"].tap()
        let field = app.textFields["search.query.field"]
        XCTAssertTrue(field.waitForExistence(timeout: 10)); field.tap(); field.typeText("Arrival\n")
        let result = app.buttons.matching(NSPredicate(format: "identifier BEGINSWITH %@ AND label CONTAINS[c] %@", "search.result.", "Arrival")).firstMatch
        XCTAssertTrue(result.waitForExistence(timeout: 30)); result.tap()
        let details = app.scrollViews["detail.content"]
        XCTAssertTrue(details.waitForExistence(timeout: 30))
        capture("public-details-without-subscription")
        let trailer = app.buttons["detail.controls.trailer"]
        XCTAssertTrue(trailer.waitForExistence(timeout: 10), "A public trailer remains available without Apple premium")
        let trailerTop = trailer.frame.minY
        details.swipeUp()
        XCTAssertTrue(trailer.isHittable)
        XCTAssertEqual(trailer.frame.minY, trailerTop, accuracy: 1, "Trailer stays at the top while details scroll")
        trailer.tap()
        XCTAssertTrue(app.navigationBars["Trailer"].waitForExistence(timeout: 10))
        XCTAssertFalse(app.descendants(matching: .any)["premium.feature-gate"].exists)
        capture("public-trailer-without-subscription")
        app.buttons["Close"].tap()
        let play = app.buttons["Play"].firstMatch
        for _ in 0..<4 { if play.isHittable { break }; app.swipeUp() }
        XCTAssertTrue(play.isHittable); play.tap()
        XCTAssertTrue(app.descendants(matching: .any)["premium.feature-gate"].waitForExistence(timeout: 10), "Media playback must require independent Apple access")
        XCTAssertTrue(app.buttons["Sign in to continue"].exists)
        capture("playback-premium-boundary")
    }
    func testScheduledShowNavigationAndUnavailableDetails() throws {
        app.terminate()
        app.launchArguments = ["--torve-functional-review", "--torve-schedule-navigation-review"]
        app.launch()
        let scheduled = app.buttons.matching(NSPredicate(format: "label CONTAINS %@", "Future episode navigation")).firstMatch
        XCTAssertTrue(scheduled.waitForExistence(timeout: 15))
        scheduled.tap()
        XCTAssertTrue(app.scrollViews["detail.content"].waitForExistence(timeout: 35), "A future calendar card must open its parent show, not load its list key")
        XCTAssertTrue(detailHeroTitle("Game of Thrones").waitForExistence(timeout: 5))
        capture("upcoming-home-opens-parent-show")
        app.buttons["detail.controls.back"].tap()
        app.buttons["shelf.seeAll.Upcoming Schedule"].tap()
        XCTAssertTrue(app.navigationBars["Upcoming Schedule"].waitForExistence(timeout: 10))
        XCTAssertTrue(scheduled.waitForExistence(timeout: 10)); scheduled.tap()
        XCTAssertTrue(app.scrollViews["detail.content"].waitForExistence(timeout: 35))
        XCTAssertTrue(detailHeroTitle("Game of Thrones").waitForExistence(timeout: 5))
        capture("upcoming-see-all-opens-parent-show")
        app.buttons["detail.controls.back"].tap()
        app.navigationBars.buttons.firstMatch.tap()
        app.buttons["scheduleReview.resume"].tap()
        XCTAssertTrue(app.scrollViews["detail.content"].waitForExistence(timeout: 35))
        XCTAssertTrue(detailHeroTitle("The Big Bang Theory").waitForExistence(timeout: 5),
                      "Resume must use the show's metadata ID, not the saved entry ID")
        capture("up-next-resume-opens-show")
        app.buttons["detail.controls.back"].tap()
        let bookmark = app.buttons["resume.1418"]
        XCTAssertTrue(bookmark.waitForExistence(timeout: 10)); bookmark.tap()
        XCTAssertTrue(app.scrollViews["detail.content"].waitForExistence(timeout: 35))
        XCTAssertEqual(app.staticTexts["scheduleReview.episodeContext"].label, "S2 · E20",
                       "Continue Watching must retain the bookmarked episode rather than open general show details")
        capture("continue-watching-retains-bookmarked-episode")
        app.buttons["detail.controls.back"].tap()
        app.buttons["scheduleReview.unmapped"].tap()
        XCTAssertTrue(app.staticTexts["Details unavailable"].waitForExistence(timeout: 5), "An unresolvable key must never remain on a spinner")
        app.buttons["Try again"].tap()
        XCTAssertTrue(app.staticTexts["Details unavailable"].waitForExistence(timeout: 5))
        capture("unmapped-schedule-visible-recovery")
        app.buttons["Back to list"].tap()
        XCTAssertTrue(app.buttons["scheduleReview.resume"].waitForExistence(timeout: 5))
    }
    private func detailHeroTitle(_ title: String) -> XCUIElement {
        app.scrollViews["detail.content"].descendants(matching: .any)
            .matching(NSPredicate(format: "identifier IN %@ AND label == %@",
                                  ["media.title.artwork", "media.title.text"], title)).firstMatch
    }
    func testDetailScrollRevealsTheCompactTitleAndRestoresTheHero() {
        app.terminate()
        app.launchArguments = ["--torve-functional-review", "--torve-schedule-navigation-review"]
        app.launch()
        let scheduled = app.buttons.matching(NSPredicate(format: "label CONTAINS %@", "Future episode navigation")).firstMatch
        XCTAssertTrue(scheduled.waitForExistence(timeout: 15))
        scheduled.tap()
        let details = app.scrollViews["detail.content"]
        XCTAssertTrue(details.waitForExistence(timeout: 30))
        XCTAssertFalse(app.navigationBars.firstMatch.isHittable)
        let compactTitle = app.staticTexts["detail.compactTitle"]
        XCTAssertFalse(compactTitle.exists)

        details.swipeUp()
        if !compactTitle.exists { details.swipeUp() }
        XCTAssertTrue(compactTitle.waitForExistence(timeout: 5))
        XCTAssertEqual(compactTitle.label, "Game of Thrones")

        for _ in 0..<4 where compactTitle.exists { details.swipeDown() }
        let titleHidden = XCTNSPredicateExpectation(predicate: NSPredicate(format: "exists == false"), object: compactTitle)
        XCTAssertEqual(XCTWaiter.wait(for: [titleHidden], timeout: 5), .completed)
        app.buttons["detail.controls.back"].tap()
        XCTAssertTrue(scheduled.waitForExistence(timeout: 5))
    }
    func testSearchDetailsBackAndLibraryNavigation() throws {
        let home = app.buttons["home.hero"]
        XCTAssertTrue(home.waitForExistence(timeout: 45), "The production Home must load public catalogue data")
        XCTAssertTrue(app.images["home.brand"].exists, "Home must use the Torve logo artwork")
        capture("production-home")
        app.buttons["tab.search"].tap()
        let field = app.textFields["search.query.field"]
        XCTAssertTrue(field.waitForExistence(timeout: 10))
        field.tap(); field.typeText("Arrival\n")
        let completeQuery = XCTNSPredicateExpectation(predicate: NSPredicate(format: "value == %@", "Arrival"), object: field)
        XCTAssertEqual(XCTWaiter.wait(for: [completeQuery], timeout: 8), .completed, "Typing must preserve the full query")
        let result = app.buttons.matching(NSPredicate(format: "identifier BEGINSWITH %@ AND label CONTAINS[c] %@", "search.result.", "Arrival")).firstMatch
        XCTAssertTrue(result.waitForExistence(timeout: 30), "Search must return a real title")
        capture("production-search")
        result.tap()
        XCTAssertTrue(app.scrollViews["detail.content"].waitForExistence(timeout: 30))
        capture("production-detail")
        app.buttons["detail.controls.back"].tap()
        XCTAssertTrue(field.waitForExistence(timeout: 10), "Back returns to Search")
        app.buttons["tab.library"].tap()
        XCTAssertTrue(app.buttons["library.section.shows"].waitForExistence(timeout: 10))
        app.buttons["library.section.shows"].tap()
        XCTAssertTrue(app.buttons["tab.calendar"].waitForExistence(timeout: 10))
        capture("production-your-shows")
    }
    func testConnectionsAreReachableFromHome() throws {
        let settings = app.buttons["home.settings"]
        XCTAssertTrue(settings.waitForExistence(timeout: 15)); settings.tap()
        openSettingsGroup("connections")
        let center = app.buttons["settings.connectionCenter"].firstMatch
        if !center.waitForExistence(timeout: 8) { app.swipeUp() }
        XCTAssertTrue(center.waitForExistence(timeout: 8)); center.tap()
        capture("production-connections")
        XCTAssertTrue(app.navigationBars.buttons.firstMatch.exists)
        app.navigationBars.buttons.firstMatch.tap()
        app.navigationBars.buttons.firstMatch.tap()
        chooseTheme("Light")
        capture("production-theme-light")
        app.navigationBars.buttons.firstMatch.tap()
        app.navigationBars.buttons.firstMatch.tap()
        XCTAssertTrue(app.images["home.brand"].waitForExistence(timeout: 10))
        capture("production-home-light")
        app.terminate(); app.launch()
        XCTAssertTrue(app.images["home.brand"].waitForExistence(timeout: 15))
        capture("production-home-light-reopened")
        app.buttons["home.settings"].tap()
        let theme = findTheme()
        capture("production-theme-light-reopened")
        XCTAssertTrue(theme.label.contains("Light") || theme.value as? String == "Light", "The chosen light theme must survive relaunch")
        chooseTheme("Dark")
        app.navigationBars.buttons.firstMatch.tap()
    }
    func testAppearanceLanguageUpdatesSettingsAndTabsAndPersists() throws {
        let settings = app.buttons["home.settings"]
        XCTAssertTrue(settings.waitForExistence(timeout: 15))
        settings.tap()
        chooseAppearanceLanguage("English")
        XCTAssertTrue(app.navigationBars["Appearance & discovery"].waitForExistence(timeout: 5))
        chooseAppearanceLanguage("Deutsch")
        XCTAssertTrue(app.navigationBars["Darstellung & Entdecken"].waitForExistence(timeout: 5))
        XCTAssertTrue(app.staticTexts["Darstellung"].exists)
        XCTAssertTrue(app.tabBars.buttons["Filme"].exists)
        XCTAssertTrue(app.tabBars.buttons["Serien"].exists)
        XCTAssertTrue(app.tabBars.buttons["Suche"].exists)
        capture("production-appearance-german")
        app.navigationBars.buttons.firstMatch.tap()
        app.navigationBars.buttons.firstMatch.tap()
        app.tabBars.buttons["Filme"].tap()
        XCTAssertTrue(app.navigationBars["Filme"].waitForExistence(timeout: 5))
        app.tabBars.buttons["Suche"].tap()
        XCTAssertTrue(app.navigationBars["Suche"].waitForExistence(timeout: 5))
        app.tabBars.buttons["Startseite"].tap()
        app.terminate(); app.launch()
        XCTAssertTrue(app.tabBars.buttons["Filme"].waitForExistence(timeout: 15))
        XCTAssertTrue(settings.waitForExistence(timeout: 15)); settings.tap()
        XCTAssertTrue(app.navigationBars["Einstellungen"].waitForExistence(timeout: 5))
        chooseAppearanceLanguage("English")
        XCTAssertTrue(app.navigationBars["Appearance & discovery"].waitForExistence(timeout: 5))
        XCTAssertTrue(app.tabBars.buttons["Movies"].exists)
    }
    private func chooseAppearanceLanguage(_ language: String) {
        if app.buttons["settings.group.appearance"].exists { openSettingsGroup("appearance") }
        let picker = app.buttons["settings.language"]
        let tabBar = app.tabBars.firstMatch
        for _ in 0..<12 {
            if picker.exists && picker.isHittable && picker.frame.maxY < tabBar.frame.minY - 8 { break }
            app.swipeUp()
        }
        XCTAssertTrue(picker.exists && picker.isHittable)
        picker.tap()
        let choice = app.buttons[language]
        XCTAssertTrue(choice.waitForExistence(timeout: 5)); choice.tap()
    }
    private func findTheme() -> XCUIElement {
        if app.buttons["settings.group.appearance"].exists { openSettingsGroup("appearance") }
        let theme = app.buttons["settings.theme"]
        let tabBar = app.tabBars.firstMatch
        func visible() -> Bool {
            guard theme.exists, theme.isHittable else { return false }
            return !tabBar.exists || theme.frame.maxY < tabBar.frame.minY - 8
        }
        // A row partly behind the tab bar may report isHittable while its center
        // hits a tab. Scroll the entire control into view before selecting it.
        for _ in 0..<10 { if visible() { break }; app.swipeUp() }
        XCTAssertTrue(visible(), "Theme selection must be fully reachable above the tab bar")
        return theme
    }
    private func chooseTheme(_ name: String) {
        findTheme().tap()
        let choice = app.buttons[name]
        XCTAssertTrue(choice.waitForExistence(timeout: 5))
        choice.tap()
    }
    func testLibraryIconsReplaceBrowseMenuAndReachJellyfin() throws {
        XCTAssertFalse(app.buttons["navigation.browse"].exists)
        let library = app.buttons["tab.library"]
        XCTAssertTrue(library.waitForExistence(timeout: 15)); library.tap()
        for section in ["shows", "watchlist", "favorites", "downloads", "jellyfin", "collections"] {
            XCTAssertTrue(app.buttons["library.section." + section].exists)
        }
        let favorites = app.buttons["library.section.favorites"]
        favorites.tap(); XCTAssertTrue(favorites.isSelected)
        app.buttons["library.collectionHelp"].tap()
        XCTAssertTrue(app.alerts["Favorites & Watchlist"].waitForExistence(timeout: 5))
        XCTAssertTrue(app.alerts.staticTexts.matching(NSPredicate(format: "label CONTAINS %@", "Torve account")).firstMatch.exists)
        app.alerts.buttons["Close"].tap()
        app.buttons["library.section.jellyfin"].tap()
        XCTAssertTrue(app.buttons["Connect Jellyfin"].waitForExistence(timeout: 10))
        capture("production-library-jellyfin")
        app.buttons["library.section.collections"].tap()
        XCTAssertTrue(app.buttons["library.collections.trakt"].waitForExistence(timeout: 10))
        XCTAssertFalse(app.buttons["Sports"].exists)
        app.buttons["tab.home"].tap()
        XCTAssertTrue(app.buttons["home.content.home"].waitForExistence(timeout: 10))
        XCTAssertFalse(app.buttons["navigation.browse"].exists)
    }
    #else
    func testTVAppearanceLanguageUpdatesSettingsAndPersists() throws {
        app.terminate()
        app.launchArguments = ["--torve-functional-review", "--torve-tvos-catchup-review", "--torve-appearance-review"]
        app.launch()
        selectTV(app.buttons["settings.language"])
        selectTV(app.buttons["settings.language.option.en"], up: true)
        XCTAssertTrue(app.staticTexts["Settings"].waitForExistence(timeout: 5))
        selectTV(app.buttons["settings.language"])
        selectTV(app.buttons["settings.language.option.de"])
        XCTAssertTrue(app.staticTexts["Einstellungen"].waitForExistence(timeout: 5))
        XCTAssertTrue(app.staticTexts["Darstellung"].exists)
        capture("production-tv-appearance-german")
        app.terminate(); app.launch()
        XCTAssertTrue(app.staticTexts["Einstellungen"].waitForExistence(timeout: 15))
        selectTV(app.buttons["settings.language"])
        selectTV(app.buttons["settings.language.option.en"], up: true)
        XCTAssertTrue(app.staticTexts["Settings"].waitForExistence(timeout: 5))
    }
    private func launchTVReview(resetLanguage: Bool = true) {
        app.terminate()
        app.launchArguments = ["--torve-functional-review", "--torve-tvos-catchup-review"]
        if resetLanguage { app.launchArguments.append("--torve-tv-reset-language") }
        app.launch()
        XCTAssertTrue(app.buttons["tvReview.sources"].waitForExistence(timeout: 30))
    }
    private func selectTV(_ element: XCUIElement, up: Bool = false, right: Bool = false, left: Bool = false) {
        XCTAssertTrue(element.waitForExistence(timeout: 15))
        let remote = XCUIRemote.shared
        for _ in 0..<40 {
            if element.hasFocus { break }
            if right { remote.press(.right) }
            else if left { remote.press(.left) }
            else if up { remote.press(.up) }
            else { remote.press(.down) }
        }
        XCTAssertTrue(element.hasFocus, "The remote must focus the requested control before activation")
        remote.press(.select)
    }
    func testTVSourceTracksAndRemoteFilters() throws {
        launchTVReview()
        selectTV(app.buttons["tvReview.sources"])
        let cached = app.staticTexts["inspection.cached"]
        let checked = XCTNSPredicateExpectation(predicate: NSPredicate(format: "label == %@", "Checked files: 2"), object: cached)
        XCTAssertEqual(XCTWaiter.wait(for: [checked], timeout: 45), .completed)
        let rows = app.buttons.matching(NSPredicate(format: "identifier BEGINSWITH %@", "sources.row."))
        let audioOnly = XCTNSPredicateExpectation(predicate: NSPredicate(format: "count == 1"), object: rows)
        XCTAssertEqual(XCTWaiter.wait(for: [audioOnly], timeout: 10), .completed, "German subtitles alone must not match German audio")
        XCTAssertTrue(rows.firstMatch.label.contains("Original multi audio"))
        XCTAssertTrue(rows.firstMatch.label.contains("Tracks checked"))
        capture("tv-sources-verified-audio-only")
        selectTV(app.buttons["sources.language"], right: true)
        selectTV(app.buttons["sources.language.option.EN"])
        let both = XCTNSPredicateExpectation(predicate: NSPredicate(format: "count == 2"), object: rows)
        XCTAssertEqual(XCTWaiter.wait(for: [both], timeout: 10), .completed)
        capture("tv-sources-english-audio-filter")
        XCUIRemote.shared.press(.menu)
        XCTAssertTrue(app.buttons["tvReview.sources"].waitForExistence(timeout: 10))
        launchTVReview(resetLanguage: false)
        selectTV(app.buttons["tvReview.sources"])
        let retained = XCTNSPredicateExpectation(predicate: NSPredicate(format: "label == %@", "Checked files: 2"), object: app.staticTexts["inspection.cached"])
        XCTAssertEqual(XCTWaiter.wait(for: [retained], timeout: 10), .completed, "Verified tracks must survive relaunch")
    }
    func testTVPlaybackLanguageChoicePersists() throws {
        launchTVReview()
        selectTV(app.buttons["tvReview.language"])
        selectTV(app.buttons["playback.preferredLanguage"])
        selectTVLazy(app.buttons["playback.preferredLanguage.option.FR"])
        let french = XCTNSPredicateExpectation(predicate: NSPredicate(format: "label CONTAINS %@", "French"), object: app.buttons["playback.preferredLanguage"])
        XCTAssertEqual(XCTWaiter.wait(for: [french], timeout: 10), .completed)
        XCTAssertTrue(app.descendants(matching: .any)["playback.subtitleFallback"].firstMatch.exists)
        capture("tv-playback-language-and-subtitle-settings")
        // The settings VM writes to the account store asynchronously. Allow
        // that local write to finish before this fixture force-terminates it.
        Thread.sleep(forTimeInterval: 0.75)
        launchTVReview(resetLanguage: false)
        selectTV(app.buttons["tvReview.language"])
        let retained = XCTNSPredicateExpectation(predicate: NSPredicate(format: "label CONTAINS %@", "French"), object: app.buttons["playback.preferredLanguage"])
        XCTAssertEqual(XCTWaiter.wait(for: [retained], timeout: 10), .completed)
    }
    private func selectTVLazy(_ element: XCUIElement) {
        // A LazyVStack only creates choices near the visible area. Move the
        // actual remote until the requested row is created and focused.
        for _ in 0..<45 {
            if element.exists && element.hasFocus {
                XCUIRemote.shared.press(.select); return
            }
            XCUIRemote.shared.press(.down)
        }
        XCTFail("The remote could not reach the requested scrolling choice")
    }
    func testTVAutoSelectionWaitsForMatchingTrackEvidence() throws {
        app.terminate()
        app.launchArguments = ["--torve-functional-review", "--torve-tvos-catchup-review",
            "--torve-tv-reset-language", "--torve-tv-auto-select"]
        app.launch()
        selectTV(app.buttons["tvReview.sources"])
        let selected = app.staticTexts["tvReview.autoSelected"]
        let verified = XCTNSPredicateExpectation(predicate: NSPredicate(format: "label == %@", "Original multi audio · Tracks checked"), object: selected)
        XCTAssertEqual(XCTWaiter.wait(for: [verified], timeout: 45), .completed,
            "Automatic selection must not use the English-only source's misleading German filename")
        capture("tv-auto-source-selection-after-verified-audio")
    }
    func testTVPandaProviderStatusIsIndependent() throws {
        launchTVReview()
        selectTV(app.buttons["tvReview.panda"])
        selectTV(app.buttons["tvReview.prepareProvider"])
        let status = app.staticTexts["panda.provider.status"]
        XCTAssertTrue(status.waitForExistence(timeout: 15))
        selectTV(app.buttons["panda.provider.check"])
        let connected = XCTNSPredicateExpectation(predicate: NSPredicate(format: "label == %@", "Connected"), object: status)
        XCTAssertEqual(XCTWaiter.wait(for: [connected], timeout: 15), .completed)
        XCTAssertTrue(app.buttons["panda.provider.disconnect"].exists)
        selectTV(app.buttons["panda.provider.realdebrid"], up: true)
        let notConnected = XCTNSPredicateExpectation(predicate: NSPredicate(format: "label == %@", "Not connected"), object: status)
        XCTAssertEqual(XCTWaiter.wait(for: [notConnected], timeout: 10), .completed)
        XCTAssertTrue(app.descendants(matching: .any)["panda.provider.key"].firstMatch.exists)
        capture("tv-panda-other-provider-is-not-connected")
    }
    func testTVSearchHasExplicitAiModeAndSubmission() throws {
        launchTVReview()
        selectTV(app.buttons["tvReview.search"])
        let toggle = app.descendants(matching: .any)["search.ai.toggle"].firstMatch
        selectTV(toggle)
        let mode = app.staticTexts["search.mode"]
        let enabled = XCTNSPredicateExpectation(predicate: NSPredicate(format: "label CONTAINS %@", "Describe"), object: mode)
        XCTAssertEqual(XCTWaiter.wait(for: [enabled], timeout: 10), .completed)
        XCTAssertTrue(app.buttons["search.ai.submit"].exists)
        XCTAssertFalse(app.buttons["search.ai.submit"].isEnabled, "An empty prompt must not issue an AI request")
        capture("tv-search-ai-mode-and-explicit-submit")
    }
    func testPublicCatalogueIsAvailableWithoutSignIn() throws {
        app.terminate(); app.launchArguments = []; app.launch()
        let movies = app.buttons["menu.movies"]
        XCTAssertTrue(movies.waitForExistence(timeout: 45), "The public navigation must appear before sign-in")
        XCTAssertFalse(app.buttons["welcome.phone"].exists)
        capture("public-tv-home-without-subscription")
        XCUIRemote.shared.press(.down); XCUIRemote.shared.press(.select)
        XCUIRemote.shared.press(.right)
        XCTAssertTrue(app.otherElements["hero.header"].waitForExistence(timeout: 20))
        XCTAssertFalse(app.descendants(matching: .any)["premium.feature-gate"].exists)
        capture("public-tv-movies-without-subscription")
    }
    func testRemoteMenuCollapseAndBackRestoresFocus() throws {
        let remote = XCUIRemote.shared
        let movies = app.buttons["menu.movies"]
        XCTAssertTrue(movies.waitForExistence(timeout: 30))
        remote.press(.down); remote.press(.select)
        XCTAssertTrue(movies.hasFocus, "Selecting Movies keeps focus on its menu item")
        remote.press(.right)
        let hidden = XCTNSPredicateExpectation(predicate: NSPredicate(format: "exists == false"), object: movies)
        XCTAssertEqual(XCTWaiter.wait(for: [hidden], timeout: 20), .completed, "The sidebar should collapse when browsing")
        let hero = app.otherElements["hero.header"]
        XCTAssertTrue(hero.waitForExistence(timeout: 10))
        XCTAssertGreaterThan(hero.frame.height, 0)
        XCTAssertGreaterThanOrEqual(hero.frame.minY, app.frame.minY, "The title must remain above the scrolling catalogue")
        XCTAssertLessThanOrEqual(hero.frame.maxY, app.frame.maxY)
        capture("production-tv-movies")
        remote.press(.menu)
        XCTAssertTrue(movies.waitForExistence(timeout: 8))
        XCTAssertTrue(movies.hasFocus, "Back restores the Movies menu focus")
        XCTAssertTrue(app.buttons["menu.jellyfin"].isHittable)
        XCTAssertTrue(app.buttons["menu.channels"].isHittable, "Channels is a direct, visible main-menu destination")
        XCTAssertGreaterThanOrEqual(app.buttons["menu.channels"].frame.minY, app.frame.minY)
        XCTAssertLessThanOrEqual(app.buttons["menu.channels"].frame.maxY, app.frame.maxY)
        XCTAssertTrue(app.buttons["menu.connections"].isHittable, "The complete menu fits in the viewport")
        capture("production-tv-menu-focus")
    }
    #endif
}
