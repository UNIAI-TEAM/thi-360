import Foundation
import XCTest
@testable import Thi360

@MainActor
final class InstallationIdStoreTests: XCTestCase {
    func testFileIsExcludedFromBackupPersistsAcrossReloadAndSurvivesLogout() async throws {
        let rootDir = FileManager.default.temporaryDirectory
            .appendingPathComponent("thi360-install-id-\(UUID().uuidString)", isDirectory: true)
        defer { try? FileManager.default.removeItem(at: rootDir) }

        let pushDir = rootDir.appendingPathComponent("Thi360Push", isDirectory: true)
        let store = InstallationIdStore(directoryURL: pushDir)
        let originalId = store.installationId
        XCTAssertNotNil(UUID(uuidString: originalId), "installationId must be a valid UUID")

        let dirValues = try pushDir.resourceValues(forKeys: [.isExcludedFromBackupKey])
        XCTAssertEqual(dirValues.isExcludedFromBackup, true, "Push directory must be excluded from backup")

        let fileValues = try store.fileURL.resourceValues(forKeys: [.isExcludedFromBackupKey])
        XCTAssertEqual(fileValues.isExcludedFromBackup, true, "Installation file must be excluded from backup")

        store.markPermissionPrompted(deferred: true)
        XCTAssertEqual(store.nextSequence(), 1)
        XCTAssertEqual(store.nextSequence(), 2)

        let reloaded = InstallationIdStore(directoryURL: pushDir)
        XCTAssertEqual(reloaded.installationId, originalId)
        XCTAssertTrue(reloaded.hasPromptedPushPermission)
        XCTAssertTrue(reloaded.permissionDeferred)
        XCTAssertEqual(reloaded.currentSequence, 2)

        let accountProvider = AccountScopedStoreProvider(
            rootDirectoryURL: rootDir.appendingPathComponent("AccountScoped", isDirectory: true)
        )
        let cleanup = SessionCleanup(storeProvider: accountProvider)
        _ = try await accountProvider.write(Data("x".utf8), accountId: "acc-1", namespace: "drafts", key: "k")
        await cleanup.runLogout(accountId: "acc-1")

        let afterLogout = InstallationIdStore(directoryURL: pushDir)
        XCTAssertEqual(afterLogout.installationId, originalId, "Logout must never wipe installationId")
        XCTAssertTrue(afterLogout.hasPromptedPushPermission, "Logout must preserve prompt flag")
        XCTAssertEqual(afterLogout.currentSequence, 2, "Logout must preserve sequence counter")
    }

    func testFreshInstallGeneratesNewIdAndDropsStaleKeychainState() throws {
        let dir1 = FileManager.default.temporaryDirectory
            .appendingPathComponent("thi360-install-1-\(UUID().uuidString)", isDirectory: true)
        let dir2 = FileManager.default.temporaryDirectory
            .appendingPathComponent("thi360-install-2-\(UUID().uuidString)", isDirectory: true)
        defer {
            try? FileManager.default.removeItem(at: dir1)
            try? FileManager.default.removeItem(at: dir2)
        }

        let install1 = InstallationIdStore(directoryURL: dir1)
        let install2 = InstallationIdStore(directoryURL: dir2)
        XCTAssertNotEqual(install1.installationId, install2.installationId, "Fresh install must generate a new UUID")

        let service = "vn.unicom.thi360.tests.install.\(UUID().uuidString)"
        let account = "state-\(UUID().uuidString)"
        let stateStore = KeychainPushStateStore(service: service, account: account)
        stateStore.clear()
        defer { stateStore.clear() }
        stateStore.write(
            PushPersistedState(
                installationId: install1.installationId,
                pendingPut: PendingPushPut(
                    sessionId: "sid:old",
                    accountId: "acc-1",
                    sequence: 1,
                    token: "test-token-22222222-2222-4222-8222-222222222222",
                    apnsEnvironment: .development,
                    appVersion: "1.0.0",
                    appLocale: "vi"
                )
            )
        )

        XCTAssertNil(
            KeychainPushStateStore(service: service, account: account).read(expectedInstallationId: install2.installationId),
            "Leftover Keychain state from old installation must be discarded on reinstall"
        )
        XCTAssertNil(
            KeychainPushStateStore(service: service, account: account).read(expectedInstallationId: install1.installationId),
            "Discarded state must be cleared from Keychain"
        )
    }

    func testInstallationFileNeverContainsRawPushToken() async throws {
        let dir = FileManager.default.temporaryDirectory
            .appendingPathComponent("thi360-install-notoken-\(UUID().uuidString)", isDirectory: true)
        defer { try? FileManager.default.removeItem(at: dir) }

        let install = InstallationIdStore(directoryURL: dir)
        let stateStore = InMemoryPushStateStore()
        let token = "test-token-33333333-3333-4333-8333-333333333333"
        let api = FakePushDeviceAPI()
        let coordinator = PushRegistrationCoordinator(
            installationStore: install,
            stateStore: stateStore,
            api: api,
            apsEnvironmentReader: BundleAPSEnvironmentReader(infoDictionary: [BundleAPSEnvironmentReader.infoPlistKey: "development"])
        )

        await coordinator.setPermissionGranted(true)
        await coordinator.updateSession(PushSessionContext(sessionId: "sid:1", accountId: "acc-1"))
        await coordinator.onDeviceToken(token)

        let rawFile = try String(contentsOf: install.fileURL, encoding: .utf8)
        XCTAssertFalse(rawFile.contains(token), "Plain installation file must never store push token")
    }
}

private final class FakePushDeviceAPI: PushDeviceAPIClient, @unchecked Sendable {
    func register(installationId: String, payload: PushRegisterPayload) async throws -> PushRegisterResult {
        .registered(version: 1)
    }

    func unregister(installationId: String, registrationVersion: Int32, sequence: Int64) async throws -> PushUnregisterResult {
        .unregistered
    }
}
