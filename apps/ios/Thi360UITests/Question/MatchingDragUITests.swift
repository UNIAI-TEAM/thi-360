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

    private func launch(_ reason: String = "itemLock", duringDrag: Bool = false, longList: Bool = false) throws -> (XCUIApplication, String) {
        let app = XCUIApplication()
        let channel = "vn.unicom.thi360.uitest.matching." + UUID().uuidString
        var fixture = try ContractFixtureHTTPServer.loadFixture("api/attempts-detail-200-tsa.json")
        if longList {
            var root = try XCTUnwrap(JSONSerialization.jsonObject(with: fixture) as? [String: Any])
            var parts = try XCTUnwrap(root["parts"] as? [[String: Any]])
            var items = try XCTUnwrap(parts[0]["items"] as? [[String: Any]])
            let index = try XCTUnwrap(items.firstIndex { $0["questionType"] as? String == "MATCHING" })
            var body = try XCTUnwrap(items[index]["questionBody"] as? [String: Any])
            body["left"] = (1...16).map { ["id": "l\($0)", "content": "<p>Vế trái \($0)</p>"] }
            items[index]["questionBody"] = body
            parts[0]["items"] = items
            root["parts"] = parts
            fixture = try JSONSerialization.data(withJSONObject: root)
        }
        app.launchArguments = ["-uitest-question-harness", "matching", "-uitest-defaults-suite", channel, "-uitest-locale", "vi"]
        app.launchEnvironment = [
            "matchingFixture": String(decoding: fixture, as: UTF8.self),
            "matchingChannel": channel,
            "matchingInterruption": reason,
            "matchingInterruptOnDrag": duringDrag ? "1" : "0"
        ]
        app.launch()
        return (app, channel)
    }

    private func control(_ suffix: String, _ app: XCUIApplication) -> XCUIElement {
        app.buttons.matching(NSPredicate(format: "identifier ENDSWITH %@", ".match." + suffix)).firstMatch
    }

    func testDragThenTapSwapsTwoFilledSlotsAndDraggingBackUnpairs() throws {
        let (app, _) = try launch()
        let first = control("slot.l1", app), second = control("slot.l2", app)
        let saves = app.staticTexts["harness.match.saves"]
        let option = control("tray.r3", app)
        XCTAssertTrue(option.waitForExistence(timeout: 8))
        option.press(forDuration: 0.20, thenDragTo: first)
        XCTAssertEqual(saves.label, "1:l1=r3")
        XCTAssertFalse(option.exists)
        control("tray.r2", app).tap()
        second.tap()
        XCTAssertEqual(saves.label, "2:l1=r3,l2=r2")
        first.tap()
        second.tap()
        XCTAssertEqual(saves.label, "3:l1=r2,l2=r3")
        second.press(forDuration: 0.20, thenDragTo: control("tray.r4", app))
        XCTAssertEqual(saves.label, "4:l1=r2")
        XCTAssertTrue(option.exists)
        control("l1.clear", app).tap()
        XCTAssertEqual(saves.label, "5:")
    }

    func testDraggingAtDeadlineReturnsCardWithoutSaving() throws { try checkInterruptedDrag("deadline") }
    func testDraggingAtTakeoverReturnsCardWithoutSaving() throws { try checkInterruptedDrag("takeover") }

    func testAccessibilityTraitsAndDescriptionsAreAvailableWhenHoldingACard() throws {
        let (app, _) = try launch()
        let card = control("tray.r3", app), slot = control("slot.l1", app)
        XCTAssertTrue(card.waitForExistence(timeout: 8))
        card.tap()
        XCTAssertTrue(card.isSelected)
        XCTAssertTrue(card.label.contains("Vế phải 3"))
        XCTAssertTrue(slot.label.contains("Vế trái 1"))
        XCTAssertTrue(slot.label.contains("Đặt a vào đây"))
        try app.performAccessibilityAudit(for: [.trait, .hitRegion, .elementDetection, .sufficientElementDescription])
    }

    private func checkInterruptedDrag(_ reason: String) throws {
        let (app, channel) = try launch(reason, duringDrag: true)
        let first = control("tray.r3", app)
        XCTAssertTrue(first.waitForExistence(timeout: 8))
        first.tap()
        control("slot.l1", app).tap()
        let saves = app.staticTexts["harness.match.saves"]
        XCTAssertEqual(saves.label, "1:l1=r3")
        let dragging = XCTDarwinNotificationExpectation(notificationName: channel + ".dragging")
        let locked = XCTDarwinNotificationExpectation(notificationName: channel + ".locked")
        XCTAssertEqual(notify_post(channel), UInt32(NOTIFY_STATUS_OK))
        let card = control("tray.r2", app), target = control("slot.l2", app)
        XCTAssertTrue(card.isHittable && target.isHittable)
        card.press(forDuration: 0.7, thenDragTo: target, withVelocity: .slow, thenHoldForDuration: 0.2)
        XCTAssertEqual(XCTWaiter.wait(for: [dragging, locked], timeout: 4, enforceOrder: true), .completed)
        XCTAssertEqual(app.staticTexts["harness.match.mode"].label, reason)
        XCTAssertEqual(saves.label, "1:l1=r3")
        XCTAssertTrue(card.exists && !card.isSelected)
        XCTAssertFalse(target.isEnabled)
    }

    func testSavedPairSurvivesRotationAndBackgroundOnQuestion() throws {
        let (app, _) = try launch()
        let device = XCUIDevice.shared
        let original = device.orientation
        defer { device.orientation = original }
        let card = control("tray.r3", app), slot = control("slot.l1", app)
        XCTAssertTrue(card.waitForExistence(timeout: 8))
        card.tap()
        slot.tap()
        let savedLabel = slot.label
        XCTAssertTrue(savedLabel.contains("Vế phải 3"))
        device.orientation = device.orientation.isLandscape ? .portrait : .landscapeLeft
        XCTAssertEqual(slot.label, savedLabel)
        device.press(.home)
        XCTAssertTrue(app.wait(for: .runningBackground, timeout: 5))
        app.activate()
        XCTAssertTrue(slot.waitForExistence(timeout: 5))
        XCTAssertEqual(slot.label, savedLabel)
        XCTAssertFalse(card.exists)
        XCTAssertEqual(app.staticTexts["harness.match.saves"].label, "1:l1=r3")
        control("l1.clear", app).tap()
        XCTAssertTrue(card.exists)
        XCTAssertEqual(app.staticTexts["harness.match.saves"].label, "2:")
    }

    func testFastPanOnCardScrollsAndHoldingAtEdgeScrollsFurther() throws {
        let (app, _) = try launch(longList: true)
        let card = control("tray.r3", app), slot = control("slot.l2", app)
        XCTAssertTrue(card.waitForExistence(timeout: 8))
        let before = slot.frame.midY
        let center = card.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.5))
        center.press(forDuration: 0, thenDragTo: center.withOffset(CGVector(dx: 0, dy: -150)), withVelocity: .fast, thenHoldForDuration: 0)
        XCTAssertLessThan(slot.frame.midY, before - 20, "An early pan on a card must scroll the question")
        XCTAssertEqual(app.staticTexts["harness.match.saves"].label, "0:")
        XCTAssertTrue(card.isHittable, "The narrow tray must stay at the top")
        let farSlot = control("slot.l12", app)
        let farBefore = farSlot.frame.midY
        let bottom = app.scrollViews.firstMatch.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.975))
        card.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.5))
            .press(forDuration: 0.2, thenDragTo: bottom, withVelocity: .fast, thenHoldForDuration: 0.8)
        XCTAssertLessThan(farSlot.frame.midY, farBefore - 50, "A stationary finger at the edge must continue scrolling")
    }

    func testHoldingAtTopEdgeScrollsBackToEarlierSlots() throws {
        let (app, _) = try launch(longList: true)
        let card = control("tray.r3", app), firstSlot = control("slot.l1", app)
        XCTAssertTrue(card.waitForExistence(timeout: 8))
        let initial = firstSlot.frame.midY
        let scroll = app.scrollViews.firstMatch
        scroll.swipeUp(velocity: .slow)
        let before = firstSlot.frame.midY
        XCTAssertLessThan(before, initial - 100, "There must be room to scroll up")
        XCTAssertTrue(card.isHittable)
        let top = scroll.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.025))
        card.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.5))
            .press(forDuration: 0.2, thenDragTo: top, withVelocity: .fast, thenHoldForDuration: 0.8)
        XCTAssertGreaterThan(firstSlot.frame.midY, before + 50, "Holding at the top must move the question toward its first slot")
    }

    private func checkInterruptedPlacement(_ reason: String) throws {
        let (app, channel) = try launch(reason)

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
