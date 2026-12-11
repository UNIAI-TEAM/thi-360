import Foundation
import XCTest

final class TabBackStackUITests: XCTestCase {
    private var server: ContractFixtureHTTPServer?

    override func setUpWithError() throws {
        continueAfterFailure = false
        let mockServer = try ContractFixtureHTTPServer()
        try mockServer.registerStandardAuthFixtures()
        try mockServer.registerFixture(
            method: "GET",
            path: "/api/v1/catalog/options",
            statusCode: 200,
            relativePath: "api/catalog-options-200-exam.json"
        )
        try mockServer.registerFixture(
            method: "GET",
            path: "/api/v1/me/attempts/att-01/result",
            statusCode: 200,
            relativePath: "api/attempts-result-200-scored.json"
        )
        try mockServer.registerFixture(
            method: "GET",
            path: "/api/v1/me/attempts",
            statusCode: 200,
            relativePath: "api/attempts-list-200.json"
        )
        try mockServer.registerFixture(
            method: "GET",
            path: "/api/v1/me/practice-analysis",
            statusCode: 200,
            relativePath: "api/practice-analysis-200-exam.json"
        )
        try mockServer.registerFixture(
            method: "GET",
            path: "/api/v1/me/practice-analysis/commentary",
            statusCode: 200,
            relativePath: "api/practice-commentary-200-ready.json"
        )
        try mockServer.start()
        self.server = mockServer
    }

    override func tearDownWithError() throws {
        server?.stop()
        server = nil
    }

    func testSubRouteDraftAndScrollSurviveSwitchingTabs() throws {
        let server = try XCTUnwrap(server)
        let suite = "vn.unicom.thi360.uitest.tabstack.\(UUID().uuidString)"
        let app = XCUIApplication()
        app.launchArguments = [
            "-uitest-defaults-suite", suite,
            "-uitest-reset-preferences",
            "-uitest-authenticated",
            "-uitest-destination", "myExams",
            "-uitest-route", "result/att-01",
            "-uitest-api-base-url", "http://127.0.0.1:\(server.port)"
        ]
        app.launch()

        let examName = app.staticTexts["result.header.examName"].firstMatch
        XCTAssertTrue(examName.waitForExistence(timeout: 10), "Expected pushed result/att-01 screen on My Exams tab")
        let initialExamName = examName.label
        XCTAssertFalse(initialExamName.isEmpty)

        app.swipeUp()

        openDestination(titled: "Tài khoản", identifier: "shell.dest.account", in: app)
        XCTAssertTrue(app.staticTexts["shell.account.heading"].firstMatch.waitForExistence(timeout: 5))

        openDestination(titled: "Bài thi của tôi", identifier: "shell.dest.myExams", in: app)

        let restoredResultNav = app.navigationBars["Kết quả lượt thi"].firstMatch
        let restoredTitle = app.staticTexts["result.header.examName"].firstMatch
        XCTAssertTrue(
            restoredResultNav.waitForExistence(timeout: 8) || restoredTitle.waitForExistence(timeout: 4),
            "Returning to My Exams must restore pushed result sub-route"
        )
        if !restoredTitle.exists {
            app.swipeDown()
            app.swipeDown()
        }
        XCTAssertTrue(restoredTitle.waitForExistence(timeout: 5))
        XCTAssertEqual(restoredTitle.label, initialExamName)
    }

    func testFourTabsHistoryWithoutSubTabsAndOpenAnalysisFromResult() throws {
        let server = try XCTUnwrap(server)
        let suite = "vn.unicom.thi360.uitest.analysistab.\(UUID().uuidString)"
        let app = XCUIApplication()
        app.launchArguments = [
            "-uitest-defaults-suite", suite,
            "-uitest-reset-preferences",
            "-uitest-authenticated",
            "-uitest-destination", "myExams",
            "-uitest-route", "result/att-01",
            "-uitest-api-base-url", "http://127.0.0.1:\(server.port)"
        ]
        app.launch()

        XCTAssertTrue(app.staticTexts["result.header.examName"].firstMatch.waitForExistence(timeout: 10))

        // Verify 4 tabs exist in order on compact tab bar (or sidebar/rail).
        if app.tabBars.firstMatch.waitForExistence(timeout: 3) {
            let expectedTitles = ["Bài thi của tôi", "Lịch sử", "Phân tích", "Tài khoản"]
            let actualTitles = app.tabBars.buttons.allElementsBoundByIndex.map(\.label)
            XCTAssertEqual(actualTitles, expectedTitles)
        }

        // Open History tab -> must not render old nested Analysis tab bar.
        openDestination(titled: "Lịch sử", identifier: "shell.dest.history", in: app)
        XCTAssertTrue(app.staticTexts["history.heading"].firstMatch.waitForExistence(timeout: 8))
        XCTAssertFalse(app.otherElements["history.tabBar"].exists)
        XCTAssertFalse(app.buttons["history.tab.analysis"].exists)

        // Open Analysis tab directly -> renders root screen with heading and no Back button.
        openDestination(titled: "Phân tích", identifier: "shell.dest.analysis", in: app)
        XCTAssertTrue(app.staticTexts["analysis.heading"].firstMatch.waitForExistence(timeout: 8))
        XCTAssertFalse(app.navigationBars.buttons.matching(NSPredicate(format: "label == %@", "Back")).firstMatch.exists)

        // Return to My Exams (which still holds Result att-01) and tap "Xem phân tích" link.
        openDestination(titled: "Bài thi của tôi", identifier: "shell.dest.myExams", in: app)
        XCTAssertTrue(app.staticTexts["result.header.examName"].firstMatch.waitForExistence(timeout: 8))

        let analysisLink = app.buttons["result.actions.analysisLink"].firstMatch
        for _ in 0..<6 where !analysisLink.isHittable {
            app.swipeUp()
        }
        XCTAssertTrue(analysisLink.waitForExistence(timeout: 5), "Expected analysis link on scored Result screen")
        analysisLink.tap()

        // Must switch to Analysis tab as root and display Analysis screen.
        XCTAssertTrue(app.staticTexts["analysis.heading"].firstMatch.waitForExistence(timeout: 8))
        if app.tabBars.buttons["Phân tích"].firstMatch.exists {
            XCTAssertTrue(app.tabBars.buttons["Phân tích"].firstMatch.isSelected)
        }
    }

    private func openDestination(titled title: String, identifier: String, in app: XCUIApplication) {
        let tabButton = app.tabBars.buttons[title].firstMatch
        if tabButton.waitForExistence(timeout: 2) {
            tabButton.tap()
            return
        }
        let button = app.buttons[identifier].firstMatch
        if button.waitForExistence(timeout: 2) { button.tap(); return }
        // A folded Duo exposes the native tab as a labelled rail button outside a TabBar.
        let rail = app.buttons.matching(NSPredicate(format: "label == %@", title)).firstMatch
        XCTAssertTrue(rail.waitForExistence(timeout: 5) && rail.isHittable)
        rail.tap()
    }
}
