import Foundation
import XCTest

final class MyExamsUITests: XCTestCase {
    private var server: ContractFixtureHTTPServer?

    override func tearDownWithError() throws {
        server?.stop()
        server = nil
    }

    func testColdStartShowsFreshLoad() throws {
        let rawListData = try ContractFixtureHTTPServer.loadFixture("api/my-exams-list-200.json")
        var listRoot = try XCTUnwrap(JSONSerialization.jsonObject(with: rawListData) as? [String: Any])
        var items = try XCTUnwrap(listRoot["items"] as? [[String: Any]])
        var firstRunCard = try XCTUnwrap(items.first(where: { ($0["state"] as? String) == "CAN_START" }))
        firstRunCard["code"] = "COLD-RUN-1"
        firstRunCard["name"] = "Đề lần chạy một"
        firstRunCard["bundles"] = []
        listRoot["items"] = [firstRunCard]
        let firstRunPayload = try JSONSerialization.data(withJSONObject: listRoot)

        var secondRunCard = firstRunCard
        secondRunCard["code"] = "COLD-RUN-2"
        secondRunCard["name"] = "Đề lần chạy hai"
        listRoot["items"] = [secondRunCard]
        let secondRunPayload = try JSONSerialization.data(withJSONObject: listRoot)

        let lock = NSLock()
        var isSecondRun = false
        let secondRunGate = DispatchSemaphore(value: 0)
        let secondRunEntered = DispatchSemaphore(value: 0)

        let mockServer = try ContractFixtureHTTPServer()
        try mockServer.registerStandardAuthFixtures()
        mockServer.register(method: "GET", path: "/api/v1/me/exams") { _, _, _ in
            lock.lock()
            let second = isSecondRun
            lock.unlock()
            if !second {
                return ContractHTTPResponse(statusCode: 200, body: firstRunPayload)
            }
            secondRunEntered.signal()
            _ = secondRunGate.wait(timeout: .now() + 10)
            return ContractHTTPResponse(statusCode: 200, body: secondRunPayload)
        }
        try mockServer.start()
        self.server = mockServer

        let baseURL = "http://127.0.0.1:\(mockServer.port)"
        let suite = "vn.unicom.thi360.uitest.myexams.coldstart.\(UUID().uuidString)"

        let app = XCUIApplication()
        app.launchArguments = [
            "-uitest-defaults-suite", suite,
            "-uitest-reset-preferences",
            "-uitest-authenticated",
            "-uitest-destination", "myExams",
            "-uitest-api-base-url", baseURL
        ]
        app.launch()

        let firstTitle = app.staticTexts["myExams.card.title.COLD-RUN-1"].firstMatch
        XCTAssertTrue(firstTitle.waitForExistence(timeout: 10), "Run 1 must load MyExams list from fixture server")
        XCTAssertEqual(firstTitle.label, "Đề lần chạy một")

        app.terminate()
        lock.lock()
        isSecondRun = true
        lock.unlock()

        app.launch()

        let entered = secondRunEntered.wait(timeout: .now() + 10)
        XCTAssertEqual(entered, .success, "Cold start must request GET /api/v1/me/exams anew")

        let skeleton = app.descendants(matching: .any).matching(identifier: "myExams.loadingSkeleton").firstMatch
        XCTAssertTrue(skeleton.waitForExistence(timeout: 6), "Cold start must display fresh loading skeleton")
        XCTAssertFalse(app.staticTexts["myExams.card.title.COLD-RUN-1"].firstMatch.exists, "Cold start must NOT display data from previous process run")

        secondRunGate.signal()

        let secondTitle = app.staticTexts["myExams.card.title.COLD-RUN-2"].firstMatch
        XCTAssertTrue(secondTitle.waitForExistence(timeout: 10), "Cold start must render newly fetched data once response arrives")
        XCTAssertEqual(secondTitle.label, "Đề lần chạy hai")
    }

    func testMoreExamsButtonAtEndOfListOpensSafariAndReturnsToMyExams() throws {
        try verifyMoreExamsOpensSafari(
            fixture: "api/my-exams-list-200.json",
            buttonID: "myExams.moreExamsButton"
        )
    }

    func testMoreExamsButtonInEmptyStateOpensSafariAndReturnsToMyExams() throws {
        try verifyMoreExamsOpensSafari(
            fixture: "api/my-exams-list-200-empty.json",
            buttonID: "myExams.empty.moreExamsButton"
        )
    }

    private func verifyMoreExamsOpensSafari(fixture: String, buttonID: String) throws {
        continueAfterFailure = false
        let mockServer = try ContractFixtureHTTPServer()
        try mockServer.registerStandardAuthFixtures()
        try mockServer.registerFixture(method: "GET", path: "/api/v1/me/exams", relativePath: fixture)
        try mockServer.start()
        self.server = mockServer

        let app = XCUIApplication()
        app.launchArguments = [
            "-uitest-defaults-suite", "vn.unicom.thi360.uitest.myexams.more.\(UUID().uuidString)",
            "-uitest-reset-preferences",
            "-uitest-authenticated",
            "-uitest-destination", "myExams",
            "-uitest-api-base-url", "http://127.0.0.1:\(mockServer.port)"
        ]
        app.launch()

        let button = app.buttons[buttonID].firstMatch
        XCTAssertTrue(button.waitForExistence(timeout: 12), "Expected \(buttonID) on My Exams")
        let tabBar = app.tabBars.firstMatch
        XCTAssertTrue(tabBar.waitForExistence(timeout: 5))
        for _ in 0..<8 where !(button.isHittable && button.frame.maxY <= tabBar.frame.minY) {
            app.swipeUp()
        }
        XCTAssertTrue(button.isHittable, "\(buttonID) must be reachable by scrolling")

        let safari = XCUIApplication(bundleIdentifier: "com.apple.mobilesafari")
        addTeardownBlock { safari.terminate() }
        XCTAssertNotEqual(safari.state, .runningForeground, "Safari must not be in front before the tap")
        button.tap()
        XCTAssertTrue(safari.wait(for: .runningForeground, timeout: 15), "\(buttonID) must open Safari")

        // activate() relaunches a dead app with the same arguments, which would hide a crash.
        XCTAssertNotEqual(app.state, .notRunning, "The app must stay alive while Safari is in front")
        app.activate()
        XCTAssertTrue(app.wait(for: .runningForeground, timeout: 10))
        XCTAssertTrue(
            app.staticTexts["myExams.heading"].firstMatch.waitForExistence(timeout: 10),
            "Returning from Safari must keep My Exams"
        )
        XCTAssertTrue(app.tabBars.buttons["Bài thi của tôi"].firstMatch.isSelected)
        XCTAssertTrue(app.buttons[buttonID].firstMatch.exists)
        XCTAssertFalse(app.staticTexts["\(buttonID).notice"].exists)
    }
}
