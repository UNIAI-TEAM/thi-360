import Foundation
import XCTest
@testable import Thi360

private final class FakePushAuthorizationAdapter: PushAuthorizationAdapting, @unchecked Sendable {
    private let lock = NSLock()
    var status: PushOSAuthorizationStatus
    var grantOnRequest: Bool
    private(set) var requestAuthorizationCalls = 0
    private(set) var registerRemoteCalls = 0

    init(status: PushOSAuthorizationStatus, grantOnRequest: Bool = true) {
        self.status = status
        self.grantOnRequest = grantOnRequest
    }

    func setStatus(_ newStatus: PushOSAuthorizationStatus) {
        lock.lock()
        status = newStatus
        lock.unlock()
    }

    func authorizationStatus() async -> PushOSAuthorizationStatus {
        lock.lock()
        defer { lock.unlock() }
        return status
    }

    func requestAuthorization() async -> Bool {
        lock.lock()
        requestAuthorizationCalls += 1
        let shouldGrant = grantOnRequest
        if shouldGrant {
            status = .authorized
        } else {
            status = .denied
        }
        lock.unlock()
        return shouldGrant
    }

    func registerForRemoteNotifications() async {
        lock.lock()
        registerRemoteCalls += 1
        lock.unlock()
    }
}

private final class StubPushAPI: PushDeviceAPIClient, @unchecked Sendable {
    private let lock = NSLock()
    private(set) var putCount = 0
    private(set) var deleteCount = 0

    func register(installationId: String, payload: PushRegisterPayload) async throws -> PushRegisterResult {
        lock.lock()
        putCount += 1
        lock.unlock()
        return .registered(version: 1)
    }

    func unregister(installationId: String, registrationVersion: Int32, sequence: Int64) async throws -> PushUnregisterResult {
        lock.lock()
        deleteCount += 1
        lock.unlock()
        return .unregistered
    }
}

@MainActor
final class PushPermissionFlowTests: XCTestCase {
    private func makeTempDir() -> URL {
        FileManager.default.temporaryDirectory
            .appendingPathComponent("thi360-push-perm-\(UUID().uuidString)", isDirectory: true)
    }

    func testGrantedAtLaunchRegistersForRemoteNotificationsAndTriggersPutOnTokenCallback() async {
        let dir = makeTempDir()
        defer { try? FileManager.default.removeItem(at: dir) }

        let install = InstallationIdStore(directoryURL: dir)
        let state = InMemoryPushStateStore()
        let api = StubPushAPI()
        let adapter = FakePushAuthorizationAdapter(status: .authorized)
        let envReader = BundleAPSEnvironmentReader(infoDictionary: [BundleAPSEnvironmentReader.infoPlistKey: "development"])

        let coord = PushRegistrationCoordinator(installationStore: install, stateStore: state, api: api, apsEnvironmentReader: envReader)
        await coord.updateSession(PushSessionContext(sessionId: "sid:1", accountId: "acc-1"))

        let controller = PushPermissionController(
            installationStore: install,
            authorizationAdapter: adapter,
            apsEnvironmentReader: envReader,
            onPermissionEvaluated: { granted in
                await coord.setPermissionGranted(granted)
            }
        )

        await controller.evaluateOnEligibleSession(sessionState: .active, isBiometricPromptActive: false)
        XCTAssertEqual(controller.permissionState, .granted)
        XCTAssertFalse(controller.isPresentingPrime)
        XCTAssertEqual(adapter.registerRemoteCalls, 1)

        await coord.onDeviceTokenData(Data([0xAA, 0xBB, 0xCC, 0x01]))
        XCTAssertEqual(api.putCount, 1)
    }

    func testPrimeWaitsForUnlockPasswordChangeAndBiometricThenShowsOncePerInstallation() async {
        let dir = makeTempDir()
        defer { try? FileManager.default.removeItem(at: dir) }

        let install = InstallationIdStore(directoryURL: dir)
        let adapter = FakePushAuthorizationAdapter(status: .notDetermined, grantOnRequest: true)
        let envReader = BundleAPSEnvironmentReader(infoDictionary: [BundleAPSEnvironmentReader.infoPlistKey: "development"])

        let controller = PushPermissionController(
            installationStore: install,
            authorizationAdapter: adapter,
            apsEnvironmentReader: envReader
        )

        await controller.evaluateOnEligibleSession(sessionState: .locked, isBiometricPromptActive: false)
        XCTAssertFalse(controller.isPresentingPrime)

        await controller.evaluateOnEligibleSession(sessionState: .mustChangePassword, isBiometricPromptActive: false)
        XCTAssertFalse(controller.isPresentingPrime)

        await controller.evaluateOnEligibleSession(sessionState: .active, isBiometricPromptActive: true)
        XCTAssertFalse(controller.isPresentingPrime)

        await controller.evaluateOnEligibleSession(sessionState: .active, isBiometricPromptActive: false)
        XCTAssertTrue(controller.isPresentingPrime)

        controller.deferFromPrime()
        XCTAssertFalse(controller.isPresentingPrime)
        XCTAssertEqual(controller.permissionState, .deferred)
        XCTAssertTrue(install.hasPromptedPushPermission)

        let relaunched = PushPermissionController(
            installationStore: InstallationIdStore(directoryURL: dir),
            authorizationAdapter: adapter,
            apsEnvironmentReader: envReader
        )
        await relaunched.evaluateOnEligibleSession(sessionState: .active, isBiometricPromptActive: false)
        XCTAssertFalse(relaunched.isPresentingPrime, "Must never auto-prompt again after Defer")
        XCTAssertEqual(relaunched.permissionState, .deferred)

        var openedSettings = false
        await relaunched.handleAccountRowTap(openSettings: { openedSettings = true })
        XCTAssertFalse(openedSettings)
        XCTAssertEqual(adapter.requestAuthorizationCalls, 1)
        XCTAssertEqual(adapter.registerRemoteCalls, 1)
        XCTAssertEqual(relaunched.permissionState, .granted)
    }

    func testConfirmEnableFromPrimeRequestsAuthorizationAndDeniedOpensSettings() async {
        let dir = makeTempDir()
        defer { try? FileManager.default.removeItem(at: dir) }

        let install = InstallationIdStore(directoryURL: dir)
        let adapter = FakePushAuthorizationAdapter(status: .notDetermined, grantOnRequest: false)
        let envReader = BundleAPSEnvironmentReader(infoDictionary: [BundleAPSEnvironmentReader.infoPlistKey: "development"])

        let controller = PushPermissionController(
            installationStore: install,
            authorizationAdapter: adapter,
            apsEnvironmentReader: envReader
        )

        await controller.evaluateOnEligibleSession(sessionState: .active, isBiometricPromptActive: false)
        XCTAssertTrue(controller.isPresentingPrime)

        await controller.confirmEnableFromPrime()
        XCTAssertFalse(controller.isPresentingPrime)
        XCTAssertEqual(adapter.requestAuthorizationCalls, 1)
        XCTAssertEqual(adapter.registerRemoteCalls, 0, "Denied must not register for APNs")
        XCTAssertEqual(controller.permissionState, .denied)

        var openedSettings = false
        await controller.handleAccountRowTap(openSettings: { openedSettings = true })
        XCTAssertTrue(openedSettings, "Denied row tap must open Settings")
    }

    func testForegroundReturnRegistersOnExternalGrantAndDeletesOnExternalRevoke() async {
        let dir = makeTempDir()
        defer { try? FileManager.default.removeItem(at: dir) }

        let install = InstallationIdStore(directoryURL: dir)
        let state = InMemoryPushStateStore()
        let api = StubPushAPI()
        let adapter = FakePushAuthorizationAdapter(status: .denied)
        let envReader = BundleAPSEnvironmentReader(infoDictionary: [BundleAPSEnvironmentReader.infoPlistKey: "development"])

        let coord = PushRegistrationCoordinator(installationStore: install, stateStore: state, api: api, apsEnvironmentReader: envReader)
        await coord.updateSession(PushSessionContext(sessionId: "sid:1", accountId: "acc-1"))
        await coord.onDeviceToken("test-token-cccccccc-cccc-4ccc-8ccc-cccccccccccc")

        let controller = PushPermissionController(
            installationStore: install,
            authorizationAdapter: adapter,
            apsEnvironmentReader: envReader,
            onPermissionEvaluated: { granted in
                await coord.setPermissionGranted(granted)
            }
        )

        await controller.handleForegroundReturn(sessionState: .active, isBiometricPromptActive: false)
        XCTAssertEqual(api.putCount, 0)

        adapter.setStatus(.authorized)
        await controller.handleForegroundReturn(sessionState: .active, isBiometricPromptActive: false)
        XCTAssertEqual(controller.permissionState, .granted)
        XCTAssertEqual(adapter.registerRemoteCalls, 1)
        XCTAssertEqual(api.putCount, 1)

        adapter.setStatus(.denied)
        await controller.handleForegroundReturn(sessionState: .active, isBiometricPromptActive: false)
        XCTAssertEqual(controller.permissionState, .denied)
        XCTAssertEqual(api.deleteCount, 1)
        XCTAssertFalse(controller.isPresentingPrime)
    }

    func testColdStartAppOrderSessionBeforeEvaluatePreservesExistingRegistrationAndDeletesWhenDenied() async {
        let dir = makeTempDir()
        defer { try? FileManager.default.removeItem(at: dir) }

        let install = InstallationIdStore(directoryURL: dir)
        let seq1 = install.nextSequence()
        let token1 = "test-token-dddddddd-dddd-4ddd-8ddd-dddddddddddd"
        let state = InMemoryPushStateStore(
            initialState: PushPersistedState(
                installationId: install.installationId,
                activeRegistration: ActivePushRegistration(
                    sessionId: "sid:1",
                    accountId: "acc-1",
                    token: token1,
                    apnsEnvironment: .development,
                    registrationVersion: 1,
                    appVersion: "1.0.0",
                    appLocale: "vi",
                    sequence: seq1
                )
            )
        )
        let api = StubPushAPI()
        let adapter = FakePushAuthorizationAdapter(status: .authorized)
        let envReader = BundleAPSEnvironmentReader(infoDictionary: [BundleAPSEnvironmentReader.infoPlistKey: "development"])

        let coord = PushRegistrationCoordinator(installationStore: install, stateStore: state, api: api, apsEnvironmentReader: envReader)
        let controller = PushPermissionController(
            installationStore: install,
            authorizationAdapter: adapter,
            apsEnvironmentReader: envReader,
            onPermissionEvaluated: { granted in
                await coord.setPermissionGranted(granted)
            }
        )

        await coord.updateSession(PushSessionContext(sessionId: "sid:1", accountId: "acc-1"))
        await controller.evaluateOnEligibleSession(sessionState: .active, isBiometricPromptActive: false)
        await coord.onDeviceToken(token1)

        XCTAssertEqual(api.deleteCount, 0)
        XCTAssertEqual(api.putCount, 0)
        let active = await coord.activeRegistration
        XCTAssertEqual(active?.registrationVersion, 1)

        adapter.setStatus(.denied)
        await controller.handleForegroundReturn(sessionState: .active, isBiometricPromptActive: false)
        XCTAssertEqual(api.deleteCount, 1)
        let activeAfterRevoke = await coord.activeRegistration
        XCTAssertNil(activeAfterRevoke)
    }
}
