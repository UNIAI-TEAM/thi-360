import UIKit
import XCTest
@testable import Thi360

@MainActor
final class KeyboardDismissalTests: XCTestCase {
    func testTapsOnTextInputsKeepTheKeyboard() {
        XCTAssertTrue(KeyboardDismissal.keepsKeyboard(for: UITextField()))
        XCTAssertTrue(KeyboardDismissal.keepsKeyboard(for: UITextView()))
        let field = UITextField()
        let inner = UIView()
        field.addSubview(inner)
        XCTAssertTrue(KeyboardDismissal.keepsKeyboard(for: inner), "A subview of a field still counts as the field")
    }

    func testTapsElsewhereDismiss() {
        XCTAssertFalse(KeyboardDismissal.keepsKeyboard(for: nil))
        XCTAssertFalse(KeyboardDismissal.keepsKeyboard(for: UIView()))
        XCTAssertFalse(KeyboardDismissal.keepsKeyboard(for: UIButton()))
    }

    func testInstallsOneRecognizerPerWindow() {
        let window = UIWindow(frame: CGRect(x: 0, y: 0, width: 100, height: 100))
        KeyboardDismissal.shared.install(on: window)
        KeyboardDismissal.shared.install(on: window)
        let ours = window.gestureRecognizers?.filter { $0.delegate === KeyboardDismissal.shared } ?? []
        XCTAssertEqual(ours.count, 1)
        XCTAssertFalse(ours.first?.cancelsTouchesInView ?? true, "Taps still reach buttons and links")
    }
}
