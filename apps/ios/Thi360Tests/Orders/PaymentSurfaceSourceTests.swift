import Foundation
import XCTest

final class PaymentSurfaceSourceTests: XCTestCase {
    func testOrdersSourceContainsNoWebViewInAppBrowserOrCookieStorage() throws {
        let paymentRoot = URL(fileURLWithPath: #filePath)
            .deletingLastPathComponent()
            .deletingLastPathComponent()
            .deletingLastPathComponent()
            .appendingPathComponent("Thi360/Features/Orders", isDirectory: true)

        let routeFile = URL(fileURLWithPath: #filePath)
            .deletingLastPathComponent()
            .deletingLastPathComponent()
            .deletingLastPathComponent()
            .appendingPathComponent("Thi360/Shell/Routes/OrderRoutes.swift")

        let forbiddenTokens = [
            "import WebKit",
            "WKWebView",
            "UIWebView",
            "HTTPCookieStorage",
            "WKWebsiteDataStore",
            "ASWebAuthenticationSession",
            "SFSafariViewController",
            "import SafariServices",
            "import AuthenticationServices"
        ]

        var files: [URL] = [routeFile]
        if let enumerator = FileManager.default.enumerator(at: paymentRoot, includingPropertiesForKeys: nil) {
            for case let fileURL as URL in enumerator where fileURL.pathExtension == "swift" {
                files.append(fileURL)
            }
        }
        XCTAssertFalse(files.isEmpty)

        var violations: [String] = []
        for fileURL in files {
            let content = try String(contentsOf: fileURL, encoding: .utf8)
            for token in forbiddenTokens where content.contains(token) {
                violations.append("\(fileURL.lastPathComponent) contains forbidden token '\(token)'")
            }
        }

        XCTAssertTrue(violations.isEmpty, violations.joined(separator: "\n"))
    }

    func testAppSourceHasNoInAppBrowserOrWebView() throws {
        let appRoot = URL(fileURLWithPath: #filePath)
            .deletingLastPathComponent()
            .deletingLastPathComponent()
            .deletingLastPathComponent()
            .appendingPathComponent("Thi360", isDirectory: true)

        let forbiddenTokens = [
            "ASWebAuthenticationSession",
            "SFSafariViewController",
            "import SafariServices",
            "import AuthenticationServices",
            "import WebKit",
            "WKWebView"
        ]

        var scanned = 0
        var violations: [String] = []
        if let enumerator = FileManager.default.enumerator(at: appRoot, includingPropertiesForKeys: nil) {
            for case let fileURL as URL in enumerator where fileURL.pathExtension == "swift" {
                scanned += 1
                let content = try String(contentsOf: fileURL, encoding: .utf8)
                for token in forbiddenTokens where content.contains(token) {
                    violations.append("\(fileURL.lastPathComponent) contains forbidden token '\(token)'")
                }
            }
        }
        XCTAssertGreaterThan(scanned, 0)
        XCTAssertTrue(violations.isEmpty, violations.joined(separator: "\n"))
    }
}
