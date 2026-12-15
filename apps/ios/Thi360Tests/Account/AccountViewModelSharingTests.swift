import Foundation
import SwiftUI
import UIKit
import XCTest
@testable import Thi360

@Observable
@MainActor
fileprivate final class AccountSharingScenePhaseBox {
    var phase: ScenePhase = .active
}

fileprivate struct AccountSharingScenePhaseHost<Content: View>: View {
    @Bindable var phaseBox: AccountSharingScenePhaseBox
    let content: () -> Content

    var body: some View {
        content()
            .environment(\.scenePhase, phaseBox.phase)
    }
}

@MainActor
final class AccountViewModelSharingTests: XCTestCase {
    private final class StubPushAdapter: PushAuthorizationAdapting, @unchecked Sendable {
        let status: PushOSAuthorizationStatus

        init(status: PushOSAuthorizationStatus = .authorized) {
            self.status = status
        }

        func authorizationStatus() async -> PushOSAuthorizationStatus { status }
        func requestAuthorization() async -> Bool { status == .authorized }
        func registerForRemoteNotifications() async {}
    }

    private func makePushController(directory: URL) -> PushPermissionController {
        PushPermissionController(
            installationStore: InstallationIdStore(directoryURL: directory),
            authorizationAdapter: StubPushAdapter(status: .authorized),
            apsEnvironmentReader: BundleAPSEnvironmentReader(
                infoDictionary: [BundleAPSEnvironmentReader.infoPlistKey: "development"]
            )
        )
    }

    func testAppRootViewAndProfileRoutesShareSingleAccountViewModelAndPropagateAvatar() async throws {
        let dir = FileManager.default.temporaryDirectory
            .appendingPathComponent("thi360-x4-share-\(UUID().uuidString)", isDirectory: true)
        defer { try? FileManager.default.removeItem(at: dir) }

        let initialData = try ContractFixtureLoader.loadApiFixture("me-profile-200.json")
        let uploadedAvatarData = try ContractFixtureLoader.loadApiFixture("me-avatar-put-200.json")
        let stack = AccountTestFactory.makeContractStack(
            initialTokens: AccountTestFactory.sampleTokens()
        ) { transport in
            transport.registerJSON(method: .get, path: "/api/v1/me/profile", statusCode: 200, data: initialData)
            transport.register(method: .put, path: "/api/v1/me/avatar") { [weak transport] _ in
                transport?.registerJSON(method: .get, path: "/api/v1/me/profile", statusCode: 200, data: uploadedAvatarData)
                return ContractFakeTransport.jsonResponse(statusCode: 200, data: uploadedAvatarData)
            }
        }
        defer { UserDefaults(suiteName: stack.defaultsSuiteName)?.removePersistentDomain(forName: stack.defaultsSuiteName) }

        let pushController = makePushController(directory: dir)
        let router = AppRouter(initialDestination: .account)
        let rootAccountVM = router.accountViewModel(
            sessionStore: stack.sessionStore,
            biometricManager: stack.biometricManager,
            pushPermissionController: pushController
        )
        await rootAccountVM.loadProfile()
        XCTAssertNil(rootAccountVM.loadedProfile?.avatarUrl)

        let rootView = AppRootView(
            router: router,
            preferences: stack.preferences,
            sessionStore: stack.sessionStore,
            biometricManager: stack.biometricManager,
            pushPermissionController: pushController,
            idiomOverride: .phone
        )
        let (window, controller) = ProfileFixtureHelper.host(
            rootView,
            size: CGSize(width: 390, height: 844),
            sizeClass: .compact,
            themeMode: .light
        )
        defer { ProfileFixtureHelper.teardown(window) }

        router.openProfile()
        let profileMounted = await ProfileFixtureHelper.waitUntil(timeout: 5.0) {
            router.path(for: .account) == [.profile]
                && ProfileFixtureHelper.findControllers(ofType: UINavigationController.self, in: controller)
                    .contains { $0.viewControllers.count == 2 && $0.transitionCoordinator == nil }
                && !RecoveryViewTestHelper.findViews(ofType: UITextField.self, in: controller.view).isEmpty
        }
        XCTAssertTrue(profileMounted, "ProfileView must mount on compact navigation stack")

        let profileVM = try XCTUnwrap(
            rootAccountVM.existingProfileViewModel(),
            "ProfileRouteHostView must reuse AppRootView's AccountViewModel instead of creating a second instance"
        )
        let cachedAfterProfile = router.accountViewModel(
            sessionStore: stack.sessionStore,
            biometricManager: stack.biometricManager,
            pushPermissionController: pushController
        )
        XCTAssertTrue(cachedAfterProfile === rootAccountVM, "Opening Profile must not replace cached AccountViewModel")

        let png = try ProfileFixtureHelper.makeSamplePNG()
        await profileVM.handleSelectedImageData(png, locale: .vi)
        XCTAssertEqual(
            rootAccountVM.loadedProfile?.avatarUrl,
            "/api/v1/avatars/00000000-0000-7000-8000-000000000001",
            "Avatar uploaded on ProfileView must propagate immediately to Account tab's AccountViewModel"
        )
        let profileGetsAfterUpload = stack.transport.callCount(method: .get, path: "/api/v1/me/profile")

        router.back()
        let backAfterUpload = await ProfileFixtureHelper.waitUntil(timeout: 5.0) {
            router.path(for: .account).isEmpty
                && ProfileFixtureHelper.findControllers(ofType: UINavigationController.self, in: controller)
                    .allSatisfy { $0.viewControllers.count <= 1 && $0.transitionCoordinator == nil }
        }
        XCTAssertTrue(backAfterUpload)
        XCTAssertEqual(
            rootAccountVM.loadedProfile?.avatarUrl,
            "/api/v1/avatars/00000000-0000-7000-8000-000000000001",
            "Returning to Account tab after avatar upload must display the new avatar immediately"
        )
        XCTAssertEqual(
            stack.transport.callCount(method: .get, path: "/api/v1/me/profile"),
            profileGetsAfterUpload,
            "Returning to Account tab must show the new avatar from the shared AccountViewModel without extra GET"
        )

        router.setPath([.profileVerifyEmail], for: .account)
        let verifyMounted = await ProfileFixtureHelper.waitUntil(timeout: 5.0) {
            router.path(for: .account) == [.profileVerifyEmail]
                && ProfileFixtureHelper.findControllers(ofType: UINavigationController.self, in: controller)
                    .contains { $0.viewControllers.count == 2 && $0.transitionCoordinator == nil }
        }
        XCTAssertTrue(verifyMounted)
        let cachedAfterVerify = router.accountViewModel(
            sessionStore: stack.sessionStore,
            biometricManager: stack.biometricManager,
            pushPermissionController: pushController
        )
        XCTAssertTrue(cachedAfterVerify === rootAccountVM, "Opening VerifyEmail must keep the same AccountViewModel")

        router.setPath([.deleteAccount], for: .account)
        let deleteMounted = await ProfileFixtureHelper.waitUntil(timeout: 5.0) {
            router.path(for: .account) == [.deleteAccount]
                && ProfileFixtureHelper.findControllers(ofType: UINavigationController.self, in: controller)
                    .contains { $0.viewControllers.count == 2 && $0.transitionCoordinator == nil }
        }
        XCTAssertTrue(deleteMounted)
        let cachedAfterDelete = router.accountViewModel(
            sessionStore: stack.sessionStore,
            biometricManager: stack.biometricManager,
            pushPermissionController: pushController
        )
        XCTAssertTrue(cachedAfterDelete === rootAccountVM, "Opening DeleteAccount must keep the same AccountViewModel")

        router.setPath([], for: .account)
        let backToAccount = await ProfileFixtureHelper.waitUntil(timeout: 5.0) {
            router.path(for: .account).isEmpty
                && ProfileFixtureHelper.findControllers(ofType: UINavigationController.self, in: controller)
                    .allSatisfy { $0.viewControllers.count <= 1 && $0.transitionCoordinator == nil }
        }
        XCTAssertTrue(backToAccount)
        XCTAssertEqual(
            rootAccountVM.loadedProfile?.avatarUrl,
            "/api/v1/avatars/00000000-0000-7000-8000-000000000001",
            "Returning to Account tab must display the updated avatar"
        )
    }

    func testOfflineLocaleAndBackgroundTransitionsPreserveProfileViewModelAndAvatarFlow() async throws {
        let dir = FileManager.default.temporaryDirectory
            .appendingPathComponent("thi360-x4-preserve-\(UUID().uuidString)", isDirectory: true)
        defer { try? FileManager.default.removeItem(at: dir) }

        let initialData = try ContractFixtureLoader.loadApiFixture("me-profile-200.json")
        let stack = AccountTestFactory.makeContractStack(
            initialTokens: AccountTestFactory.sampleTokens(),
            lockTimeout: 300
        ) { transport in
            transport.registerJSON(method: .get, path: "/api/v1/me/profile", statusCode: 200, data: initialData)
            transport.register(method: .post, path: "/api/v1/auth/mobile/refresh") { _ in
                throw URLError(.notConnectedToInternet)
            }
        }
        defer { UserDefaults(suiteName: stack.defaultsSuiteName)?.removePersistentDomain(forName: stack.defaultsSuiteName) }

        let pushController = makePushController(directory: dir)
        let router = AppRouter(initialDestination: .account)
        let rootAccountVM = router.accountViewModel(
            sessionStore: stack.sessionStore,
            biometricManager: stack.biometricManager,
            pushPermissionController: pushController
        )
        await rootAccountVM.loadProfile()

        let phaseBox = AccountSharingScenePhaseBox()
        let hosted = AccountSharingScenePhaseHost(phaseBox: phaseBox) {
            AppRootView(
                router: router,
                preferences: stack.preferences,
                sessionStore: stack.sessionStore,
                biometricManager: stack.biometricManager,
                pushPermissionController: pushController,
                idiomOverride: .phone
            )
        }
        let (window, controller) = ProfileFixtureHelper.host(
            hosted,
            size: CGSize(width: 390, height: 844),
            sizeClass: .compact,
            themeMode: .light
        )
        defer { ProfileFixtureHelper.teardown(window) }

        router.openProfile()
        let profileMounted = await ProfileFixtureHelper.waitUntil(timeout: 5.0) {
            router.path(for: .account) == [.profile]
                && ProfileFixtureHelper.findControllers(ofType: UINavigationController.self, in: controller)
                    .contains { $0.viewControllers.count == 2 && $0.transitionCoordinator == nil }
                && !RecoveryViewTestHelper.findViews(ofType: UITextField.self, in: controller.view).isEmpty
        }
        XCTAssertTrue(profileMounted)

        let profileVM = try XCTUnwrap(
            rootAccountVM.existingProfileViewModel(),
            "ProfileView must use the root AccountViewModel's ProfileViewModel"
        )
        profileVM.selectGallerySource()
        profileVM.updateFullName("Nguyễn Đang Chỉnh Ảnh")
        XCTAssertTrue(profileVM.isShowingPhotosPicker)

        await stack.sessionStore.retryConnection()
        XCTAssertEqual(stack.sessionStore.connectivityState, .offline)
        ProfileFixtureHelper.pumpMainRunLoop(seconds: 0.1)

        stack.preferences.locale = .en
        ProfileFixtureHelper.pumpMainRunLoop(seconds: 0.1)
        stack.preferences.locale = .vi
        ProfileFixtureHelper.pumpMainRunLoop(seconds: 0.1)

        phaseBox.phase = .background
        ProfileFixtureHelper.pumpMainRunLoop(seconds: 0.1)
        phaseBox.phase = .active
        ProfileFixtureHelper.pumpMainRunLoop(seconds: 0.1)

        let accountVMAfter = router.accountViewModel(
            sessionStore: stack.sessionStore,
            biometricManager: stack.biometricManager,
            pushPermissionController: pushController
        )
        XCTAssertTrue(accountVMAfter === rootAccountVM, "Offline, locale, and background transitions must keep the same AccountViewModel")
        XCTAssertTrue(
            rootAccountVM.existingProfileViewModel() === profileVM,
            "Offline, locale, and background transitions must not recreate ProfileViewModel"
        )
        XCTAssertTrue(profileVM.isShowingPhotosPicker, "Avatar picker state must not be dismissed on offline/locale/background updates")
        XCTAssertEqual(profileVM.fullName, "Nguyễn Đang Chỉnh Ảnh")
    }

    func testSignOutAndAccountSwitchDiscardCachedAccountViewModelWithoutGlobalState() async throws {
        let dir = FileManager.default.temporaryDirectory
            .appendingPathComponent("thi360-x4-reset-\(UUID().uuidString)", isDirectory: true)
        defer { try? FileManager.default.removeItem(at: dir) }

        let profileData = try ContractFixtureLoader.loadApiFixture("me-profile-200.json")
        let meData = try ContractFixtureLoader.loadApiFixture("me-200.json")
        let userBLoginJSON = """
        {
          "accessToken": "userB-access",
          "refreshToken": "userB-refresh",
          "accessExpiresIn": 300,
          "refreshExpiresIn": 604800,
          "mustChangePassword": false
        }
        """
        let stack = AccountTestFactory.makeContractStack(
            initialTokens: AccountTestFactory.sampleTokens(username: "userA", accountId: "acc-A")
        ) { transport in
            transport.registerJSON(method: .get, path: "/api/v1/me", statusCode: 200, data: meData)
            transport.registerJSON(method: .get, path: "/api/v1/me/profile", statusCode: 200, data: profileData)
            transport.registerEmpty(method: .post, path: "/api/v1/auth/mobile/logout", statusCode: 204)
            transport.registerJSON(method: .post, path: "/api/v1/auth/mobile/login", statusCode: 200, data: Data(userBLoginJSON.utf8))
        }
        defer { UserDefaults(suiteName: stack.defaultsSuiteName)?.removePersistentDomain(forName: stack.defaultsSuiteName) }

        let pushController = makePushController(directory: dir)
        let router = AppRouter(initialDestination: .account)
        stack.sessionStore.onSessionCleared = { [weak router] in
            router?.resetForSessionCleared(reason: .none)
        }
        stack.sessionStore.onSessionReplaced = { [weak router] in
            router?.resetForSessionReplaced()
        }

        let vmA = router.accountViewModel(
            sessionStore: stack.sessionStore,
            biometricManager: stack.biometricManager,
            pushPermissionController: pushController
        )
        let vmASameViaDefaultCall = router.accountViewModel(
            sessionStore: stack.sessionStore,
            biometricManager: stack.biometricManager
        )
        XCTAssertTrue(vmASameViaDefaultCall === vmA, "Omitting pushPermissionController must reuse cached AccountViewModel for the same session")

        await vmA.loadProfile()
        XCTAssertNotNil(vmA.loadedProfile)

        await stack.sessionStore.signOut()
        XCTAssertNil(vmA.loadedProfile, "Signing out must wipe cached profile state")

        try await stack.sessionStore.login(identifier: "userB", password: "Password123!")
        let vmB = router.accountViewModel(
            sessionStore: stack.sessionStore,
            biometricManager: stack.biometricManager,
            pushPermissionController: pushController
        )
        XCTAssertFalse(vmB === vmA, "Signing out and logging in must allocate a fresh AccountViewModel")

        try await stack.sessionStore.login(identifier: "userC", password: "Password123!")
        let vmC = router.accountViewModel(
            sessionStore: stack.sessionStore,
            biometricManager: stack.biometricManager,
            pushPermissionController: pushController
        )
        XCTAssertFalse(vmC === vmB, "Direct account replacement must discard the previous AccountViewModel")

        let secondRouter = AppRouter(initialDestination: .account)
        let secondRouterVM = secondRouter.accountViewModel(
            sessionStore: stack.sessionStore,
            biometricManager: stack.biometricManager,
            pushPermissionController: pushController
        )
        XCTAssertFalse(secondRouterVM === vmC, "AccountViewModel cache must stay scoped to AppRouter without global state")
    }

    func testProfileRouteReusesAppRootAccountViewModelWhenSessionStoreBiometricManagerIsNil() async throws {
        let profileData = try ContractFixtureLoader.loadApiFixture("me-profile-200.json")
        let tokenStore = InMemoryTokenStore(initialTokens: AccountTestFactory.sampleTokens())
        let transport = ContractFakeTransport()
        transport.registerJSON(method: .get, path: "/api/v1/me/profile", statusCode: 200, data: profileData)
        let suite = "vn.unicom.thi360.tests.x4.nobiometric.\(UUID().uuidString)"
        let defaults = UserDefaults(suiteName: suite)!
        defer { UserDefaults(suiteName: suite)?.removePersistentDomain(forName: suite) }
        let preferences = AppPreferences(userDefaults: defaults)
        let apiClient = MobileAPIClient(
            serverURL: URL(string: "https://api.thi360.test")!,
            tokenStore: tokenStore,
            transport: transport,
            localeProvider: { .vi }
        )
        let storeDir = FileManager.default.temporaryDirectory
            .appendingPathComponent("thi360-x4-store-\(UUID().uuidString)", isDirectory: true)
        defer { try? FileManager.default.removeItem(at: storeDir) }
        let sessionStore = SessionStore(
            tokenStore: tokenStore,
            apiClient: apiClient,
            biometricManager: nil,
            storeProvider: AccountScopedStoreProvider(rootDirectoryURL: storeDir),
            skipsLaunchValidation: true
        )
        let rootBiometricManager = BiometricManager(
            authenticator: FakeBiometricAuthenticator(capability: .faceIDAvailable),
            secretStore: InMemoryBiometricSecretStore(),
            enrollmentStore: InMemoryBiometricEnrollmentStore(initial: .disabled),
            promptMemoryStore: InMemoryPromptMemoryStore(initial: PromptMemory(lastAnswer: nil))
        )

        let router = AppRouter(initialDestination: .account)
        let rootAccountVM = router.accountViewModel(
            sessionStore: sessionStore,
            biometricManager: rootBiometricManager
        )
        await rootAccountVM.loadProfile()

        let rootView = AppRootView(
            router: router,
            preferences: preferences,
            sessionStore: sessionStore,
            biometricManager: rootBiometricManager,
            idiomOverride: .phone
        )
        let (window, controller) = ProfileFixtureHelper.host(
            rootView,
            size: CGSize(width: 390, height: 844),
            sizeClass: .compact,
            themeMode: .light
        )
        defer { ProfileFixtureHelper.teardown(window) }

        router.openProfile()
        let profileMounted = await ProfileFixtureHelper.waitUntil(timeout: 5.0) {
            router.path(for: .account) == [.profile]
                && ProfileFixtureHelper.findControllers(ofType: UINavigationController.self, in: controller)
                    .contains { $0.viewControllers.count == 2 && $0.transitionCoordinator == nil }
                && !RecoveryViewTestHelper.findViews(ofType: UITextField.self, in: controller.view).isEmpty
        }
        XCTAssertTrue(profileMounted)
        XCTAssertNotNil(
            rootAccountVM.existingProfileViewModel(),
            "ProfileRouteHostView must reuse AppRootView's AccountViewModel even when sessionStore.biometricManager is nil"
        )
    }
}
