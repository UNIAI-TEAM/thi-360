import Foundation
import SwiftUI
import UIKit
import XCTest
@testable import Thi360

@MainActor
final class AccountNotificationRowTests: XCTestCase {
    private final class StubPushAdapter: PushAuthorizationAdapting, @unchecked Sendable {
        var status: PushOSAuthorizationStatus
        var grantOnRequest: Bool
        var requestCount = 0
        var registerCount = 0

        init(status: PushOSAuthorizationStatus, grantOnRequest: Bool = true) {
            self.status = status
            self.grantOnRequest = grantOnRequest
        }

        func authorizationStatus() async -> PushOSAuthorizationStatus { status }

        func requestAuthorization() async -> Bool {
            requestCount += 1
            status = grantOnRequest ? .authorized : .denied
            return grantOnRequest
        }

        func registerForRemoteNotifications() async {
            registerCount += 1
        }
    }

    func testNotificationsRowSitsAboveDeleteAccountAndDeleteAccountRemainsBelowLogout() async throws {
        let profileData = try ContractFixtureLoader.loadApiFixture("me-profile-200.json")
        let stack = AccountTestFactory.makeContractStack(
            initialTokens: AccountTestFactory.sampleTokens(),
            capability: .faceIDAvailable,
            initialEnrolled: true
        ) { transport in
            transport.registerJSON(method: .get, path: "/api/v1/me/profile", statusCode: 200, data: profileData)
        }
        defer { UserDefaults(suiteName: stack.defaultsSuiteName)?.removePersistentDomain(forName: stack.defaultsSuiteName) }
        stack.sessionStore.unlockSession()

        let router = AppRouter(initialDestination: .account)
        let accountVM = router.accountViewModel(
            sessionStore: stack.sessionStore,
            biometricManager: stack.biometricManager
        )
        accountVM.notificationRowStateOverride = .granted
        await accountVM.loadProfile()

        let view = AccountView(
            viewModel: accountVM,
            router: router,
            preferences: stack.preferences,
            effectiveSizeClass: .compact,
            serverDefaultThemeMode: .light,
            onOpenChangePassword: {}
        )
        .environment(\.brandPalette, .defaultLight)
        .environment(\.statusPalette, .light)

        let (window, controller) = ProfileFixtureHelper.host(
            view,
            size: CGSize(width: 390, height: 1500),
            sizeClass: .compact,
            themeMode: .light
        )
        defer { ProfileFixtureHelper.teardown(window) }

        let ready = await ProfileFixtureHelper.waitUntil(timeout: 5.0) {
            ProfileFixtureHelper.findElementFrame(identifier: "account.notificationsRow", in: controller.view, window: window) != nil
                && ProfileFixtureHelper.findElementFrame(identifier: "account.logoutButton", in: controller.view, window: window) != nil
                && ProfileFixtureHelper.findElementFrame(identifier: "account.deleteAccountRow", in: controller.view, window: window) != nil
        }
        XCTAssertTrue(ready)

        let notifFrame = try XCTUnwrap(ProfileFixtureHelper.findElementFrame(identifier: "account.notificationsRow", in: controller.view, window: window))
        let logoutFrame = try XCTUnwrap(ProfileFixtureHelper.findElementFrame(identifier: "account.logoutButton", in: controller.view, window: window))
        let deleteFrame = try XCTUnwrap(ProfileFixtureHelper.findElementFrame(identifier: "account.deleteAccountRow", in: controller.view, window: window))

        XCTAssertLessThan(notifFrame.maxY, logoutFrame.minY, "Notifications row must appear above Logout")
        XCTAssertLessThan(logoutFrame.maxY, deleteFrame.minY, "Delete account row must remain last below Logout")
        XCTAssertGreaterThanOrEqual(notifFrame.height, 44, "Notifications row touch target must be at least 44pt")
    }

    func testAllFourRowStatesRenderLocalizedCopyAndActions() async throws {
        let dir = FileManager.default.temporaryDirectory
            .appendingPathComponent("thi360-account-notif-\(UUID().uuidString)", isDirectory: true)
        defer { try? FileManager.default.removeItem(at: dir) }

        let installStore = InstallationIdStore(directoryURL: dir)
        let adapter = StubPushAdapter(status: .notDetermined, grantOnRequest: true)
        var settingsOpened = 0

        let stack = AccountTestFactory.makeContractStack(
            initialTokens: AccountTestFactory.sampleTokens()
        )
        defer { UserDefaults(suiteName: stack.defaultsSuiteName)?.removePersistentDomain(forName: stack.defaultsSuiteName) }

        let availableEnv = BundleAPSEnvironmentReader(infoDictionary: [BundleAPSEnvironmentReader.infoPlistKey: "development"])
        let missingEnv = BundleAPSEnvironmentReader(infoDictionary: [:])

        let controller = PushPermissionController(
            installationStore: installStore,
            authorizationAdapter: adapter,
            apsEnvironmentReader: availableEnv
        )
        let vm = AccountViewModel(
            sessionStore: stack.sessionStore,
            biometricManager: stack.biometricManager,
            pushPermissionController: controller,
            openSettings: { settingsOpened += 1 }
        )

        await controller.refreshStatusOnly()
        XCTAssertEqual(vm.notificationRowState, .deferred)

        await vm.handleNotificationRowTap()
        XCTAssertEqual(adapter.requestCount, 1, "Tapping deferred row must request OS permission directly")
        XCTAssertEqual(adapter.registerCount, 1)
        XCTAssertEqual(vm.notificationRowState, .granted)
        XCTAssertEqual(settingsOpened, 0)

        await vm.handleNotificationRowTap()
        XCTAssertEqual(settingsOpened, 1, "Tapping granted row must open iOS Settings")

        adapter.status = .denied
        await controller.refreshStatusOnly()
        XCTAssertEqual(vm.notificationRowState, .denied)
        await vm.handleNotificationRowTap()
        XCTAssertEqual(settingsOpened, 2, "Tapping denied row must open iOS Settings")

        let unavailableController = PushPermissionController(
            installationStore: installStore,
            authorizationAdapter: adapter,
            apsEnvironmentReader: missingEnv
        )
        let unavailableVM = AccountViewModel(
            sessionStore: stack.sessionStore,
            biometricManager: stack.biometricManager,
            pushPermissionController: unavailableController,
            openSettings: { settingsOpened += 1 }
        )
        XCTAssertEqual(unavailableVM.notificationRowState, .unavailable)
        await unavailableVM.handleNotificationRowTap()
        XCTAssertEqual(settingsOpened, 2, "Tapping unavailable row must not open settings")

        let states: [(AccountNotificationRowState, String, String)] = [
            (.granted, "account.notifications.statusGranted", "account.notifications.actionGranted"),
            (.deferred, "account.notifications.statusDeferred", "account.notifications.actionDeferred"),
            (.denied, "account.notifications.statusDenied", "account.notifications.actionDenied"),
            (.unavailable, "account.notifications.statusUnavailable", "account.notifications.actionUnavailable")
        ]

        for locale in [AppLocale.vi, AppLocale.en] {
            stack.preferences.locale = locale
            for (state, statusKey, actionKey) in states {
                vm.notificationRowStateOverride = state
                let router = AppRouter(initialDestination: .account)
                let view = AccountView(
                    viewModel: vm,
                    router: router,
                    preferences: stack.preferences,
                    effectiveSizeClass: .compact,
                    serverDefaultThemeMode: .light,
                    onOpenChangePassword: {}
                )
                .environment(\.brandPalette, .defaultLight)
                .environment(\.statusPalette, .light)

                let (window, hosting) = ProfileFixtureHelper.host(
                    view,
                    size: CGSize(width: 390, height: 1500),
                    sizeClass: .compact,
                    themeMode: .light
                )
                let labels = ProfileFixtureHelper.collectAccessibilityLabels(in: hosting.view)
                let joined = labels.joined(separator: " | ")
                let expectedStatus = AccountStrings.text(statusKey, locale: locale)
                let expectedAction = AccountStrings.text(actionKey, locale: locale)
                XCTAssertTrue(joined.contains(expectedStatus), "Missing \(expectedStatus) for \(state) in \(locale)")
                XCTAssertTrue(joined.contains(expectedAction), "Missing \(expectedAction) for \(state) in \(locale)")
                ProfileFixtureHelper.teardown(window)
            }
        }
    }
}
