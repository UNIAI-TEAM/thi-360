import XCTest

final class LocaleSwitchOnPortalRoutesUITests: XCTestCase {
    private var server: ContractFixtureHTTPServer?

    override func setUpWithError() throws {
        continueAfterFailure = false
        let fixtureServer = try ContractFixtureHTTPServer()
        try fixtureServer.registerStandardAuthFixtures()
        try fixtureServer.registerFixture(method: "GET", path: "/api/v1/me/exams", relativePath: "api/my-exams-list-200.json")
        try fixtureServer.registerFixture(method: "GET", path: "/api/v1/me/orders/DH261126000001", relativePath: "api/orders-detail-200-fulfilled.json")
        try fixtureServer.start()
        self.server = fixtureServer
    }

    override func tearDownWithError() throws {
        server?.stop()
        server = nil
    }

    func testSwitchingLocaleUpdatesPortalSubRouteTitleImmediatelyAndKeepsServerParameters() throws {
        let server = try XCTUnwrap(server)
        let baseURL = "http://127.0.0.1:\(server.port)"
        let suite = "vn.unicom.thi360.uitest.portallocale.\(UUID().uuidString)"
        let app = XCUIApplication()
        app.launchArguments = [
            "-uitest-defaults-suite", suite,
            "-uitest-reset-preferences",
            "-uitest-authenticated",
            "-uitest-api-base-url", baseURL,
            "-uitest-destination", "myExams",
            "-uitest-route", "order/DH261126000001"
        ]
        app.launch()

        let heading = app.staticTexts["orderDetail.heading"].firstMatch
        XCTAssertTrue(heading.waitForExistence(timeout: 8))
        XCTAssertEqual(heading.label, "Đơn DH261126000001")

        openDestination(titled: "Tài khoản", identifier: "shell.dest.account", in: app)
        let englishButton = app.buttons["shell.account.locale.en"].firstMatch
        XCTAssertTrue(englishButton.waitForExistence(timeout: 5))
        if !englishButton.isHittable {
            app.swipeUp()
        }
        englishButton.tap()

        openDestination(titled: "My exams", identifier: "shell.dest.myExams", in: app)

        let updatedHeading = app.staticTexts["orderDetail.heading"].firstMatch
        XCTAssertTrue(updatedHeading.waitForExistence(timeout: 8))
        XCTAssertEqual(
            updatedHeading.label,
            "Order DH261126000001",
            "Locale switch must update OrderDetailView immediately while keeping the server order code unchanged"
        )
        XCTAssertFalse(app.textFields["login.identifierField"].exists, "Locale switch must not sign out")
    }

    private func openDestination(titled title: String, identifier: String, in app: XCUIApplication) {
        let tabButton = app.tabBars.buttons[title].firstMatch
        if tabButton.waitForExistence(timeout: 2) {
            tabButton.tap()
            return
        }
        let button = app.buttons[identifier].firstMatch
        XCTAssertTrue(button.waitForExistence(timeout: 5))
        button.tap()
    }
}
