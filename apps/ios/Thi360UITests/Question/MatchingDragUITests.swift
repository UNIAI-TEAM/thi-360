import XCTest
import notify

@MainActor
final class MatchingDragUITests: XCTestCase {
    override func setUpWithError() throws {
        continueAfterFailure = false
    }

    func testItemLockedBetweenPickingAndPlacingDoesNotSave() throws {
        try checkInterruptedPlacement("itemLock")
    }

    func testDeadlineBetweenPickingAndPlacingDoesNotSave() throws {
        try checkInterruptedPlacement("deadline")
    }

    func testTakeoverBetweenPickingAndPlacingDoesNotSave() throws {
        try checkInterruptedPlacement("takeover")
    }

    private func checkInterruptedPlacement(_ reason: String) throws {
        let app = XCUIApplication()
        let channel = "vn.unicom.thi360.uitest.matching." + UUID().uuidString
        let fixture = try ContractFixtureHTTPServer.loadFixture("api/attempts-detail-200-tsa.json")
        app.launchArguments = ["-uitest-question-harness", "matching"]
        app.launchEnvironment = [
            "matchingFixture": String(decoding: fixture, as: UTF8.self),
            "matchingChannel": channel,
            "matchingInterruption": reason
        ]
        app.launch()

        let saves = app.staticTexts["harness.match.saves"]
        let mode = app.staticTexts["harness.match.mode"]
        XCTAssertTrue(saves.waitForExistence(timeout: 10))
        XCTAssertEqual(mode.label, "answering")
        XCTAssertEqual(saves.label, "0:")

        func button(_ suffix: String) -> XCUIElement {
            app.buttons.matching(NSPredicate(format: "identifier ENDSWITH %@", suffix)).firstMatch
        }
        let legacy = button(".match.l1.picker").exists
        func startPlacement(left: String, right: String) -> XCUIElement {
            let source = button(legacy ? ".match.\(left).picker" : ".match.tray.\(right)")
            XCTAssertTrue(source.exists && source.isEnabled, "Missing editable source for \(left), \(right)")
            source.tap()
            let target = button(legacy ? ".matchSheet.\(right)" : ".match.slot.\(left)")
            XCTAssertTrue(target.waitForExistence(timeout: 4) && target.isEnabled)
            if !legacy { XCTAssertTrue(source.isSelected, "The card must be held before the interruption") }
            return target
        }

        startPlacement(left: "l1", right: "r3").tap()
        XCTAssertTrue(saves.waitForExistence(timeout: 4))
        XCTAssertEqual(saves.label, "1:l1=r3", "The editable control must actually emit one save")

        let target = startPlacement(left: "l2", right: "r2")
        XCTAssertTrue(target.isHittable)
        let center = CGVector(dx: 0.5, dy: 0.5)
        let appOrigin = app.coordinate(withNormalizedOffset: .zero)
        let point = target.coordinate(withNormalizedOffset: center).screenPoint
        let oldLocation = appOrigin.withOffset(CGVector(dx: point.x - appOrigin.screenPoint.x, dy: point.y - appOrigin.screenPoint.y))

        let locked = XCTDarwinNotificationExpectation(notificationName: channel + ".locked")
        XCTAssertEqual(notify_post(channel), UInt32(NOTIFY_STATUS_OK))
        XCTAssertEqual(XCTWaiter.wait(for: [locked], timeout: 5), .completed, "The question must receive .locked before placing")
        if legacy && !target.exists {
            oldLocation.tap()
        } else {
            XCTAssertTrue(target.exists, "The destination slot must remain visible while locked")
            target.coordinate(withNormalizedOffset: center).tap()
        }

        XCTAssertTrue(saves.waitForExistence(timeout: 4))
        XCTAssertEqual(mode.label, reason)
        XCTAssertEqual(saves.label, "1:l1=r3", "Completing a pending placement after \(reason) must not save or change either slot")
    }
}
