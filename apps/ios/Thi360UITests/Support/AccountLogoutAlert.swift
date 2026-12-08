import XCTest

enum AccountLogoutAlert {
    /// SwiftUI's confirmation alert doesn't expose button identifiers on every iOS runtime.
    static func confirm(in app: XCUIApplication, timeout: TimeInterval,
                                   file: StaticString = #filePath, line: UInt = #line) {
        let alert = app.alerts.firstMatch
        guard alert.waitForExistence(timeout: timeout) else {
            return XCTFail("Sign-out alert did not appear", file: file, line: line)
        }
        let titles = ["Đăng xuất khỏi Thi360?", "Sign out of Thi360?"]
        let title = alert.staticTexts.matching(NSPredicate(format: "label IN %@", titles)).firstMatch
        guard titles.contains(alert.label) || title.exists else {
            return XCTFail("Presented alert is not the sign-out confirmation", file: file, line: line)
        }
        // UIKit may expose the same action twice inside this alert. Both matches must
        // represent the destructive action; the cancel action has a different ID and label.
        let byID = alert.buttons.matching(identifier: "account.logout.confirmButton").firstMatch
        let byLabel = alert.buttons.matching(NSPredicate(format: "label IN %@", ["Đăng xuất", "Sign out"])).firstMatch
        if byID.waitForExistence(timeout: 2), byID.isHittable {
            byID.tap()
        } else if byLabel.waitForExistence(timeout: timeout), byLabel.isHittable {
            byLabel.tap()
        } else {
            return XCTFail("No reachable sign-out action inside the confirmation", file: file, line: line)
        }
        XCTAssertTrue(app.textFields["login.identifierField"].waitForExistence(timeout: timeout),
                      "Sign-out must return to login", file: file, line: line)
    }
}

@MainActor
final class AccountLogoutAlertUITests: XCTestCase {
    func testVietnameseAlertReturnsToLogin() { exercise(locale: "vi") }
    func testEnglishAlertReturnsToLogin() { exercise(locale: "en") }

    private func exercise(locale: String) {
        continueAfterFailure = false
        let scope = "vn.unicom.thi360.logout." + UUID().uuidString
        let app = XCUIApplication()
        app.launchArguments = ["-uitest-defaults-suite", scope, "-uitest-keychain-service", scope,
                               "-uitest-reset-preferences", "-uitest-authenticated",
                               "-uitest-locale", locale, "-uitest-destination", "account",
                               "-uitest-api-base-url", "http://127.0.0.1:23981"]
        app.launch()
        let logout = app.buttons["account.logoutButton"]
        XCTAssertTrue(logout.waitForExistence(timeout: 10))
        for _ in 0..<8 where !logout.isHittable { app.swipeUp() }
        XCTAssertTrue(logout.isHittable)
        logout.tap()
        let title = locale == "vi" ? "Đăng xuất khỏi Thi360?" : "Sign out of Thi360?"
        let alert = app.alerts.firstMatch
        XCTAssertTrue(alert.waitForExistence(timeout: 5))
        XCTAssertTrue(alert.label == title || alert.staticTexts[title].exists)
        AccountLogoutAlert.confirm(in: app, timeout: 10)
    }
}
