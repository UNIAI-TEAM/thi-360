import XCTest

@MainActor
enum SupportEditorSubmit {
    static func send(_ expectedText: String, in app: XCUIApplication) throws {
        let editor = app.textViews["support.editor.text"]
        let form = try XCTUnwrap(app.scrollViews.containing(.textView, identifier: "support.editor.text")
            .allElementsBoundByAccessibilityElement.onlyElement, "Expected one support form")
        let send = form.buttons["support.editor.send"]
        let keyboard = app.keyboards.firstMatch

        for attempt in 0...8 {
            guard editor.exists, editor.value as? String == expectedText, form.exists else {
                return XCTFail("Lost the support editor or its draft before Send")
            }
            // The form can extend under the software keyboard even though its whole
            // frame is reported as a scroll view. Use only the exposed part of it.
            let bounds = form.frame.intersection(app.frame)
            var top = bounds.minY, bottom = bounds.maxY
            for bar in app.navigationBars.allElementsBoundByIndex where bar.frame.intersects(bounds) {
                top = max(top, bar.frame.maxY)
            }
            if keyboard.exists, keyboard.frame.intersects(bounds) { bottom = min(bottom, keyboard.frame.minY) }
            for bar in app.tabBars.allElementsBoundByIndex where bar.frame.width > bar.frame.height && bar.frame.intersects(bounds) {
                bottom = min(bottom, bar.frame.minY)
            }
            guard bounds.width > 20, bottom - top > 44 else { return XCTFail("No exposed support form above keyboard") }

            if send.exists, send.isEnabled, send.isHittable, (top...bottom).contains(send.frame.midY) {
                send.tap()
                return
            }
            guard attempt < 8 else { break }
            // Start in the form's padding rather than inside the scrolling TextEditor.
            let x = min(bounds.maxX - 8, max(bounds.minX + 8, editor.frame.minX - 8))
            let base = app.coordinate(withNormalizedOffset: .zero)
            func point(_ fraction: CGFloat) -> XCUICoordinate {
                base.withOffset(CGVector(dx: x - app.frame.minX, dy: top + (bottom - top) * fraction - app.frame.minY))
            }
            point(0.82).press(forDuration: 0.08, thenDragTo: point(0.24), withVelocity: .slow, thenHoldForDuration: 0.10)
        }
        XCTFail("Could not bring Send into the exposed support form")
    }
}

private extension Array {
    var onlyElement: Element? { count == 1 ? self[0] : nil }
}
