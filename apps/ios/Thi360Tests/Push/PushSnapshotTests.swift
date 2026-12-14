import Foundation
import SwiftUI
import UIKit
import XCTest
@testable import Thi360

@MainActor
final class PushSnapshotTests: XCTestCase {
    func testPushPrimeSnapshotsLightAndDarkViAndEn() throws {
        for locale in [AppLocale.vi, AppLocale.en] {
            let light = try capture(
                name: "push-prime-\(locale.rawValue)-light",
                style: .light,
                palette: .defaultLight,
                statusPalette: .light
            ) {
                PushPrimeView(locale: locale, onEnable: {}, onLater: {})
            }
            let dark = try capture(
                name: "push-prime-\(locale.rawValue)-dark",
                style: .dark,
                palette: .defaultDark,
                statusPalette: .dark
            ) {
                PushPrimeView(locale: locale, onEnable: {}, onLater: {})
            }
            XCTAssertNotEqual(light, dark, "PushPrime light/dark snapshots must differ (\(locale))")
        }
    }

    func testAnnouncementDetailSnapshotsWithAndWithoutLinkLightAndDark() throws {
        let withLink = AnnouncementNotificationData(
            id: "ann-link",
            title: "Mở đăng ký kỳ thi thử tháng 5",
            body: "Đợt thi thử mở đăng ký từ ngày 01/05 đến hết 10/05. Xem chi tiết lịch thi và hướng dẫn làm bài.",
            link: AnnouncementLink(type: .exam, code: "EXAM-2026-05"),
            createdAt: Date(timeIntervalSince1970: 1_745_000_000),
            readAt: nil
        )
        let withoutLink = AnnouncementNotificationData(
            id: "ann-plain",
            title: "Thông báo bảo trì hệ thống",
            body: "Hệ thống bảo trì từ 02:00 đến 03:00 sáng Chủ nhật. Vui lòng hoàn tất bài thi trước thời điểm này.",
            link: nil,
            createdAt: Date(timeIntervalSince1970: 1_745_000_000),
            readAt: Date(timeIntervalSince1970: 1_745_003_600)
        )

        for (label, data) in [("with-link", withLink), ("no-link", withoutLink)] {
            let light = try capture(
                name: "announcement-detail-\(label)-light",
                style: .light,
                palette: .defaultLight,
                statusPalette: .light
            ) {
                NavigationStack {
                    AnnouncementDetailView(announcement: data, locale: .vi)
                }
            }
            let dark = try capture(
                name: "announcement-detail-\(label)-dark",
                style: .dark,
                palette: .defaultDark,
                statusPalette: .dark
            ) {
                NavigationStack {
                    AnnouncementDetailView(announcement: data, locale: .vi)
                }
            }
            XCTAssertNotEqual(light, dark, "AnnouncementDetail \(label) light/dark snapshots must differ")
        }
    }

    func testNotificationsListWithAnnouncementAndBannerSnapshotsLightAndDark() throws {
        let notifData = try ContractFixtureLoader.loadApiFixture("me-notifications-list-200-with-announcement.json")
        let page = try NotificationPage.decode(from: notifData)
        let (sessionStore, _, _, _) = try SessionTestFactory.makeContractStack(
            initialTokens: AccountTestFactory.sampleTokens()
        )
        let repo = NotificationsRepository(apiClient: sessionStore.apiClient)
        let bellModel = NotificationBellModel(repository: repo, clock: FakePollClock())
        let vm = NotificationsViewModel(repository: repo, bellModel: bellModel)
        vm.setStateForTesting(loadState: .loaded(value: page.items, stale: false), hasMorePages: false)

        let bannerKey = "notifications.unavailable"
        let bannerMessage = NotificationsStrings.text(bannerKey, locale: .vi)
        XCTAssertNotEqual(bannerMessage, bannerKey, "Unavailable banner must resolve to localized copy, not raw key")
        XCTAssertFalse(bannerMessage.isEmpty)
        let light = try capture(
            name: "notifications-push-unavailable-light",
            style: .light,
            palette: .defaultLight,
            statusPalette: .light
        ) {
            NavigationStack {
                NotificationsView(
                    viewModel: vm,
                    locale: .vi,
                    onOpenAttemptResult: { _ in },
                    onOpenAnnouncement: { _ in },
                    unavailableBannerMessage: bannerMessage,
                    autoLoadOnAppear: false
                )
            }
        }
        let dark = try capture(
            name: "notifications-push-unavailable-dark",
            style: .dark,
            palette: .defaultDark,
            statusPalette: .dark
        ) {
            NavigationStack {
                NotificationsView(
                    viewModel: vm,
                    locale: .vi,
                    onOpenAttemptResult: { _ in },
                    onOpenAnnouncement: { _ in },
                    unavailableBannerMessage: bannerMessage,
                    autoLoadOnAppear: false
                )
            }
        }
        XCTAssertNotEqual(light, dark, "Notifications list light/dark snapshots must differ")
    }

    func testAccountNotificationRowSnapshotsLightAndDark() async throws {
        let profileData = try ContractFixtureLoader.loadApiFixture("me-profile-200.json")
        let stack = AccountTestFactory.makeContractStack(
            initialTokens: AccountTestFactory.sampleTokens(),
            capability: .faceIDAvailable,
            initialEnrolled: true
        ) { transport in
            transport.registerJSON(method: .get, path: "/api/v1/me/profile", statusCode: 200, data: profileData)
        }
        defer { UserDefaults(suiteName: stack.defaultsSuiteName)?.removePersistentDomain(forName: stack.defaultsSuiteName) }

        let router = AppRouter(initialDestination: .account)
        let vm = router.accountViewModel(
            sessionStore: stack.sessionStore,
            biometricManager: stack.biometricManager
        )
        vm.notificationRowStateOverride = .denied
        await vm.loadProfile()

        let light = try capture(
            name: "account-notifications-row-light",
            size: CGSize(width: 390, height: 1200),
            style: .light,
            palette: .defaultLight,
            statusPalette: .light
        ) {
            AccountView(
                viewModel: vm,
                router: router,
                preferences: stack.preferences,
                effectiveSizeClass: .compact,
                serverDefaultThemeMode: .light,
                onOpenChangePassword: {}
            )
        }
        let dark = try capture(
            name: "account-notifications-row-dark",
            size: CGSize(width: 390, height: 1200),
            style: .dark,
            palette: .defaultDark,
            statusPalette: .dark
        ) {
            AccountView(
                viewModel: vm,
                router: router,
                preferences: stack.preferences,
                effectiveSizeClass: .compact,
                serverDefaultThemeMode: .dark,
                onOpenChangePassword: {}
            )
        }
        XCTAssertNotEqual(light, dark, "Account notification row light/dark snapshots must differ")
    }

    private func capture<Content: View>(
        name: String,
        size: CGSize = CGSize(width: 390, height: 844),
        style: UIUserInterfaceStyle,
        palette: BrandPalette,
        statusPalette: StatusPalette,
        @ViewBuilder content: () -> Content
    ) throws -> Data {
        let view = content()
            .environment(\.brandPalette, palette)
            .environment(\.statusPalette, statusPalette)
        let (window, _) = HostedViewInspector.host(
            view,
            size: size,
            style: style,
            sizeClass: .compact,
            settleSeconds: 0.08
        )
        defer { window.isHidden = true }
        let (image, png) = try HostedViewInspector.renderPNG(window: window, size: size)
        XCTAssertGreaterThan(png.count, 2048, "Snapshot \(name) unexpectedly empty")
        let attachment = XCTAttachment(image: image)
        attachment.name = "\(name).png"
        attachment.lifetime = .keepAlways
        add(attachment)
        return png
    }
}
