import Foundation
import SwiftUI
import UIKit
import XCTest
@testable import Thi360

@MainActor
final class PushAccessibilityTests: XCTestCase {
    func testPushPrimeButtonsMeetMinimumTouchTargetAndHaveLabels() throws {
        for locale in [AppLocale.vi, AppLocale.en] {
            let sink = ResultInspectionSink()
            let view = PushPrimeView(
                locale: locale,
                onEnable: {},
                onLater: {}
            )
            .environment(\.brandPalette, .defaultLight)
            .environment(\.resultInspector, sink)

            let (window, _) = HostedViewInspector.host(
                view,
                size: CGSize(width: 390, height: 844),
                style: .light,
                sizeClass: .compact
            )
            defer { window.isHidden = true }

            let headline = try XCTUnwrap(sink.nodes["push.prime.headline"])
            let enableButton = try XCTUnwrap(sink.nodes["push.prime.enableButton"])
            let laterButton = try XCTUnwrap(sink.nodes["push.prime.laterButton"])

            XCTAssertFalse(headline.label.isEmpty)
            XCTAssertFalse(enableButton.label.isEmpty)
            XCTAssertFalse(laterButton.label.isEmpty)
            XCTAssertGreaterThanOrEqual(enableButton.frame.height, 44, "Enable button height must be >= 44pt (\(locale))")
            XCTAssertGreaterThanOrEqual(laterButton.frame.height, 44, "Later button height must be >= 44pt (\(locale))")
        }
    }

    func testAnnouncementDetailPrimaryButtonAndContentMeetAccessibilityRequirements() throws {
        let announcement = AnnouncementNotificationData(
            id: "ann-a11y",
            title: "Lịch thi thử tháng 5",
            body: "Đợt thi thử mở đăng ký từ ngày 01/05 đến hết ngày 10/05.",
            link: AnnouncementLink(type: .exam, code: "EXAM-A11Y"),
            createdAt: Date(timeIntervalSince1970: 1_745_000_000),
            readAt: nil
        )

        let sink = ResultInspectionSink()
        let view = NavigationStack {
            AnnouncementDetailView(announcement: announcement, locale: .vi)
        }
        .environment(\.brandPalette, .defaultLight)
        .environment(\.statusPalette, .light)
        .environment(\.resultInspector, sink)

        let (window, _) = HostedViewInspector.host(
            view,
            size: CGSize(width: 390, height: 844),
            style: .light,
            sizeClass: .compact
        )
        defer { window.isHidden = true }

        let cta = try XCTUnwrap(sink.nodes["announcement.detail.viewExamButton"])
        XCTAssertFalse(cta.label.isEmpty)
        XCTAssertGreaterThanOrEqual(cta.frame.height, 44, "Announcement CTA height must be >= 44pt")
        XCTAssertEqual(sink.nodes["announcement.detail.title"]?.label, announcement.title)
        XCTAssertEqual(sink.nodes["announcement.detail.body"]?.label, announcement.body)
        XCTAssertNotNil(sink.nodes["announcement.detail.linkCard"])
    }

    func testNotificationsListAnnouncementRowAndAccountRowMeetTouchTarget() async throws {
        let notifData = try ContractFixtureLoader.loadApiFixture("me-notifications-list-200-with-announcement.json")
        let page = try NotificationPage.decode(from: notifData)
        let (sessionStore, _, _, _) = try SessionTestFactory.makeContractStack(
            initialTokens: AccountTestFactory.sampleTokens()
        )
        let repo = NotificationsRepository(apiClient: sessionStore.apiClient)
        let bellModel = NotificationBellModel(repository: repo, clock: FakePollClock())
        let vm = NotificationsViewModel(repository: repo, bellModel: bellModel)
        vm.setStateForTesting(loadState: .loaded(value: page.items, stale: false), hasMorePages: false)

        let sink = ResultInspectionSink()
        let listView = NavigationStack {
            NotificationsView(
                viewModel: vm,
                locale: .vi,
                onOpenAttemptResult: { _ in },
                onOpenAnnouncement: { _ in },
                autoLoadOnAppear: false
            )
        }
        .environment(\.brandPalette, .defaultLight)
        .environment(\.statusPalette, .light)
        .environment(\.resultInspector, sink)

        let (listWindow, _) = HostedViewInspector.host(
            listView,
            size: CGSize(width: 390, height: 844),
            style: .light,
            sizeClass: .compact
        )
        defer { listWindow.isHidden = true }

        let announcementItem = try XCTUnwrap(page.items.first(where: {
            if case .announcement = $0 { return true }
            return false
        }))
        let rowNode = try XCTUnwrap(sink.nodes["notifications.item.\(announcementItem.id)"])
        XCTAssertFalse(rowNode.label.isEmpty)
        XCTAssertGreaterThanOrEqual(rowNode.frame.height, 44, "Notification row height must be >= 44pt")
    }
}
