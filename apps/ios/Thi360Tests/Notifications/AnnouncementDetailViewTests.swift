import Foundation
import SwiftUI
import XCTest
@testable import Thi360

@MainActor
final class AnnouncementDetailViewTests: XCTestCase {
    func testAnnouncementDetailRendersPlainTextMarkupNewlinesEncodesExamAndBundleLinksAndHandlesBrowserFailure() async throws {
        let createdAt = Date(timeIntervalSince1970: 1_797_152_700)
        let trickyBody = "Dòng 1: <b>không chạy HTML</b>\nDòng 2: giữ nguyên xuống dòng."

        // EXAM link with special characters (/, space, #, ?).
        let examLink = AnnouncementLink(type: .exam, code: "DE/01 #2?x=1")
        let baseURL = URL(string: "https://student.thi360.test")!
        XCTAssertEqual(
            examLink.webURL(baseURL: baseURL)?.absoluteString,
            "https://student.thi360.test/exams/DE%2F01%20%232%3Fx%3D1"
        )

        let bundleLink = AnnouncementLink(type: .bundle, code: "BD/02 #3")
        XCTAssertEqual(
            bundleLink.webURL(baseURL: baseURL)?.absoluteString,
            "https://student.thi360.test/exams/BD%2F02%20%233"
        )

        var openedURLs: [URL] = []
        var openShouldSucceed = true

        let annWithExam = AnnouncementNotificationData(
            id: "ann-1",
            title: "Lịch thi <i>mới</i>",
            body: trickyBody,
            link: examLink,
            createdAt: createdAt,
            readAt: nil
        )

        let (examWin, _, examSink, _) = ResultViewTestHelper.host(
            NavigationStack {
                AnnouncementDetailView(
                    announcement: annWithExam,
                    locale: .vi,
                    webBaseURL: baseURL,
                    openExternalURL: { url in
                        openedURLs.append(url)
                        return openShouldSucceed
                    }
                )
            },
            size: CGSize(width: 390, height: 844)
        )
        defer { examWin.isHidden = true }

        XCTAssertEqual(examSink.nodes["announcement.detail.badge"]?.label, "Thông báo")
        XCTAssertEqual(examSink.nodes["announcement.detail.title"]?.label, "Lịch thi <i>mới</i>")
        XCTAssertEqual(examSink.nodes["announcement.detail.body"]?.label, trickyBody)
        XCTAssertEqual(examSink.nodes["announcement.detail.linkCard"]?.label, "Đề thi · DE/01 #2?x=1")
        XCTAssertEqual(examSink.nodes["announcement.detail.viewExamButton"]?.label, "Xem bài thi")

        XCTAssertTrue(examSink.performAction(for: "announcement.detail.viewExamButton"))
        try await Task.sleep(for: .milliseconds(50))
        XCTAssertEqual(openedURLs.map(\.absoluteString), ["https://student.thi360.test/exams/DE%2F01%20%232%3Fx%3D1"])
        XCTAssertNil(examSink.nodes["announcement.detail.browserError"])

        // When browser fails to open, show warning error.
        openShouldSucceed = false
        XCTAssertTrue(examSink.performAction(for: "announcement.detail.viewExamButton"))
        try await Task.sleep(for: .milliseconds(80))
        XCTAssertEqual(
            examSink.nodes["announcement.detail.browserError"]?.label,
            "Không mở được liên kết. Hãy kiểm tra trình duyệt mặc định."
        )

        // BUNDLE link in English.
        let annWithBundle = AnnouncementNotificationData(
            id: "ann-2",
            title: "Bundle update",
            body: "Updated bundle",
            link: bundleLink,
            createdAt: createdAt,
            readAt: createdAt
        )
        let (bundleWin, _, bundleSink, _) = ResultViewTestHelper.host(
            NavigationStack {
                AnnouncementDetailView(
                    announcement: annWithBundle,
                    locale: .en,
                    webBaseURL: baseURL,
                    openExternalURL: { url in
                        openedURLs.append(url)
                        return true
                    }
                )
            },
            size: CGSize(width: 390, height: 844)
        )
        defer { bundleWin.isHidden = true }
        XCTAssertEqual(bundleSink.nodes["announcement.detail.badge"]?.label, "Announcement")
        XCTAssertEqual(bundleSink.nodes["announcement.detail.linkCard"]?.label, "Bundle · BD/02 #3")
        XCTAssertEqual(bundleSink.nodes["announcement.detail.viewExamButton"]?.label, "View exam")

        // No link -> hides link card and button.
        let annNoLink = AnnouncementNotificationData(
            id: "ann-3",
            title: "Maintenance",
            body: "No link body",
            link: nil,
            createdAt: createdAt,
            readAt: nil
        )
        let (noLinkWin, _, noLinkSink, _) = ResultViewTestHelper.host(
            NavigationStack {
                AnnouncementDetailView(announcement: annNoLink, locale: .vi, webBaseURL: baseURL)
            },
            size: CGSize(width: 390, height: 844)
        )
        defer { noLinkWin.isHidden = true }
        XCTAssertNil(noLinkSink.nodes["announcement.detail.linkCard"])
        XCTAssertNil(noLinkSink.nodes["announcement.detail.viewExamButton"])
    }
}
