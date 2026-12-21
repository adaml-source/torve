#if os(iOS)
import XCTest

/// Production phone screens and transfer service against authenticated loopback media.
final class ServerDownloadsPhoneTests: XCTestCase {
    private var app: XCUIApplication!
    override func setUpWithError() throws { continueAfterFailure = false; app = XCUIApplication() }
    private func launch(downloads: Bool = false) {
        app.terminate()
        app.launchArguments = ["--torve-functional-review", "--torve-provider-language-review", "--torve-language-account", "--torve-channel-navigation-review", "--torve-player-diagnostics",
            "--torve-plex-detail-review", "--torve-library-navigation-review", "-AppleLanguages", "(en)", "-AppleLocale", "en_US"]
        if downloads { app.launchArguments += ["--torve-library-downloads"] }
        app.launch()
    }
    private func tap(_ id: String) {
        let control = app.buttons[id].firstMatch
        XCTAssertTrue(control.waitForExistence(timeout: 35), app.debugDescription)
        expectation(for: NSPredicate(format: "enabled == true"), evaluatedWith: control)
        waitForExpectations(timeout: 15)
        control.tap()
    }
    private func confirm(_ id: String = "library.server.download", status: String = "Available offline") {
        tap("library.server.download.confirm")
        let control = app.buttons[id].firstMatch
        expectation(for: NSPredicate(format: "value == %@", status), evaluatedWith: control)
        waitForExpectations(timeout: 45)
    }
    private func assertSize() {
        let size = app.descendants(matching: .any)["library.server.download.size"].firstMatch
        XCTAssertTrue(size.waitForExistence(timeout: 25), app.debugDescription)
        XCTAssertFalse(size.label.contains("unavailable"), size.label)
        XCTAssertTrue(size.label.contains("MB") || size.label.contains("GB") || size.label.contains("KB"), size.label)
    }
    private func capture(_ title: String) {
        let attachment = XCTAttachment(screenshot: app.screenshot())
        attachment.name = title; attachment.lifetime = .keepAlways; add(attachment)
    }
    func testServerMovieEpisodeAndSeasonDownloadsStayGroupedAndSkipExistingFiles() {
        launch()
        tap("library.server.title.10")
        XCTAssertFalse(app.buttons["More actions"].exists)
        let download = app.buttons["library.server.download"]
        XCTAssertTrue(download.waitForExistence(timeout: 25))
        let watch = app.buttons["library.server.watch"].firstMatch
        XCTAssertTrue(watch.waitForExistence(timeout: 25))
        XCTAssertLessThan(abs(download.frame.midY - watch.frame.midY), 8)
        XCTAssertGreaterThan(download.frame.minX, watch.frame.minX)
        capture("phone-download-beside-watch")
        tap("library.server.download")
        XCTAssertTrue(app.staticTexts["1 video to download"].waitForExistence(timeout: 25))
        assertSize(); capture("phone-movie-download-file-size")
        confirm(); capture("phone-server-movie-downloaded")
        tap("library.server.back")
        tap("library.server.section")
        tap("TV shows")
        tap("library.server.title.20")
        let season = app.buttons["library.server.season.21"]
        if !season.isHittable { app.swipeUp() }
        XCTAssertTrue(season.waitForExistence(timeout: 25)); season.tap()
        let episodeDownload = app.buttons["library.server.episode.download.211"]
        if !episodeDownload.isHittable { app.swipeUp() }
        XCTAssertTrue(episodeDownload.waitForExistence(timeout: 25))
        capture("phone-episode-download-arrows")
        episodeDownload.tap()
        XCTAssertTrue(app.staticTexts["1 video to download"].waitForExistence(timeout: 25))
        assertSize()
        confirm("library.server.episode.download.211")
        tap("library.server.download"); tap("Download season")
        XCTAssertTrue(app.staticTexts["5 videos to download"].waitForExistence(timeout: 25))
        assertSize()
        capture("phone-season-skips-existing-episode")
        confirm(status: "6 episodes offline")
        tap("library.server.back")
        tap("library.server.download"); tap("Download entire show")
        XCTAssertTrue(app.staticTexts["30 videos to download"].waitForExistence(timeout: 25))
        assertSize()
        capture("phone-entire-show-download-options")
        tap("Close")
        launch(downloads: true)
        let groups = app.buttons.matching(NSPredicate(format: "identifier BEGINSWITH %@", "downloads.group.server:"))
        expectation(for: NSPredicate(format: "count == 2"), evaluatedWith: groups)
        waitForExpectations(timeout: 45)
        XCTAssertTrue(app.staticTexts["Movies"].exists)
        XCTAssertTrue(app.staticTexts["TV Shows"].exists)
        capture("phone-downloads-movie-and-consolidated-show")
        let movie = groups.matching(NSPredicate(format: "label CONTAINS %@", "Northbound")).firstMatch
        XCTAssertTrue(movie.exists); movie.tap()
        let playback = app.descendants(matching: .any)["player.review.state"]
        XCTAssertTrue(playback.waitForExistence(timeout: 20))
        expectation(for: NSPredicate { object, _ in
            guard let element = object as? XCUIElement, let value = element.value as? String else { return false }
            let position = value.split(separator: ";").first { $0.hasPrefix("position=") }
                .flatMap { Double($0.dropFirst("position=".count)) } ?? 0
            return position > 1 && value.contains("failed=false")
        }, evaluatedWith: playback)
        waitForExpectations(timeout: 30)
        capture("phone-offline-movie-playing-from-downloads")
    }
}
#endif
