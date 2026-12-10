import XCTest

/// The ticket list is lazy: at AX XXXL the header card can occupy most of the viewport.
@MainActor
struct SupportConversationList {
    let element: XCUIElement

    init(in app: XCUIApplication, file: StaticString = #filePath, line: UInt = #line) throws {
        // Bind to the collection itself while its detail header is still on screen.
        // A query requiring that header to remain mounted would go stale after scrolling.
        let lists = app.collectionViews.allElementsBoundByAccessibilityElement.filter {
            $0.staticTexts["support.detail.code"].exists
        }
        XCTAssertEqual(lists.count, 1, "Expected one ticket detail list", file: file, line: line)
        element = try XCTUnwrap(lists.first, file: file, line: line)
    }

    func reveal(_ type: XCUIElement.ElementType, id: String,
                file: StaticString = #filePath, line: UInt = #line) throws -> XCUIElement {
        let target = element.descendants(matching: type).matching(identifier: id).firstMatch
        // After closing a preview the next file may be above or below the current position.
        for down in [true, false] {
            for _ in 0..<16 {
                if target.exists, target.isHittable { return target }
                drag(towardEnd: down)
            }
        }
        if target.exists, target.isHittable { return target }
        return try XCTUnwrap(nil as XCUIElement?, "Unreachable ticket row: " + id, file: file, line: line)
    }

    func drag(towardEnd: Bool) {
        let upper = element.coordinate(withNormalizedOffset: CGVector(dx: 0.52, dy: 0.33))
        let lower = element.coordinate(withNormalizedOffset: CGVector(dx: 0.52, dy: 0.74))
        let from = towardEnd ? lower : upper, to = towardEnd ? upper : lower
        from.press(forDuration: 0.08, thenDragTo: to, withVelocity: .slow, thenHoldForDuration: 0.15)
    }
}
