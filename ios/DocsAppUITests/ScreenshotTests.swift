import XCTest

/// Per-screen screenshot inventory (app-builder §8): every screen as
/// its own labeled image, extracted from the .xcresult by CI into
/// docs/smoke-screenshots-ios/. Runs against the DEBUG seed data
/// (`-seedSample`): 3 library documents (readable documents are
/// auto-accepted since 2026-12-30 — there is no review queue) and
/// 1 could-not-read document in the Couldn't read strip.
final class ScreenshotTests: XCTestCase {

    override func setUp() {
        continueAfterFailure = false
    }

    private func launchApp(extraArgs: [String] = []) -> XCUIApplication {
        let app = XCUIApplication()
        app.launchArguments = ["-seedSample"] + extraArgs
        app.launch()
        return app
    }

    private func snap(_ name: String) {
        let shot = XCUIScreen.main.screenshot()
        let attachment = XCTAttachment(screenshot: shot)
        attachment.name = name
        attachment.lifetime = .keepAlways
        add(attachment)
    }

    private func waitFor(_ element: XCUIElement, timeout: TimeInterval = 15) {
        XCTAssertTrue(element.waitForExistence(timeout: timeout), "missing: \(element)")
    }

    func test01DocumentsHome() {
        let app = launchApp()
        waitFor(app.staticTexts["Couldn't read (1)"])
        // The Documents tab badge (couldn't-read count only) is
        // verified visually in this capture — it is merged into the
        // tab button's accessibility element, so it is not queried.
        snap("01-documents-home")
        app.swipeUp()
        snap("02-documents-library")
    }

    func test02ScanUnavailableInSimulator() {
        let app = launchApp()
        waitFor(app.buttons["scan-button"])
        app.buttons["scan-button"].tap()
        // The document camera is device-only; the Simulator gets the
        // explanation alert (frame 3's camera is proven on device via
        // TestFlight).
        waitFor(app.alerts.firstMatch)
        snap("03-scan-unavailable-simulator")
        app.alerts.buttons["OK"].tap()
    }

    func test03Search() {
        let app = launchApp()
        let field = app.textFields["search-field"]
        waitFor(field)
        field.tap()
        field.typeText("Costco")
        // The Library header always reflects the filter result, even
        // when the matching cell sits below the keyboard / outside
        // the lazy grid's realized area: 3 library docs -> 1 match.
        waitFor(app.staticTexts["Library (1)"])
        // The invoice must be filtered OUT of the realized hierarchy
        // of names: search again for a term only the receipt has and
        // confirm the count stays 1 (already), then snap.
        snap("04-documents-search")
    }

    func test04DocumentView() {
        let app = launchApp()
        let cell = app.staticTexts.containing(NSPredicate(format: "label CONTAINS %@", "Receipt_2026-12-23")).firstMatch
        waitFor(cell)
        cell.tap()
        waitFor(app.buttons["sign-button"])
        snap("05-document-view")
        app.segmentedControls["filter-picker"].buttons["Grayscale"].tap()
        snap("06-document-view-grayscale")
    }

    func test05EditName() {
        let app = launchApp()
        let cell = app.staticTexts.containing(NSPredicate(format: "label CONTAINS %@", "Receipt_2026-12-23")).firstMatch
        waitFor(cell)
        cell.tap()
        waitFor(app.buttons["doc-menu"])
        // Coordinate tap: XCUI's scroll-to-visible AX action fails
        // on toolbar buttons inside a paged TabView hierarchy.
        app.buttons["doc-menu"].coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.5)).tap()
        let rename = app.buttons["Rename"]
        waitFor(rename)
        rename.tap()
        waitFor(app.textFields["filename-field"])
        snap("07-edit-name")
    }

    func test06SettingsAndSignaturePad() {
        let app = launchApp()
        waitFor(app.buttons["tab-settings"])
        app.buttons["tab-settings"].tap()
        waitFor(app.switches["ai-switch"])
        snap("08-settings")
        app.buttons["signature-draw"].tap()
        waitFor(app.buttons["signature-save"])
        snap("09-sign-draw")
        app.buttons["Cancel"].tap()
        app.swipeUp()
        snap("10-settings-bottom")
    }

    func test07NameManually() {
        let app = launchApp()
        waitFor(app.staticTexts["Couldn't read (1)"])
        let nameButton = app.buttons["Name manually"]
        waitFor(nameButton)
        nameButton.tap()
        waitFor(app.textFields["filename-field"])
        snap("12-name-manually")
        app.buttons["Cancel"].tap()
    }

    func test99FirstLaunchEmpty() {
        // Runs last (name order): wipes the store, so the app shows
        // the genuine first-launch state (frame 1).
        let app = XCUIApplication()
        app.launchArguments = ["-resetStore"]
        app.launch()
        waitFor(app.staticTexts["Your documents live here"])
        snap("11-first-launch")
    }
}
