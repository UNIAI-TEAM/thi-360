import Foundation
import SwiftUI
import XCTest
@testable import Thi360

@MainActor
final class InboundLinkRouterTests: XCTestCase {
    func testRegisteredParserWaitsForUnlockedActiveSessionWhileResetLinkBypassesLock() async {
        let router = AppRouter()
        var receivedAttempts: [String] = []

        router.inboundLinkRouter.register(id: "sample.result", requiresUnlockedSession: true) { url, _ in
            guard url.path == "/sample-result",
                  let components = URLComponents(url: url, resolvingAgainstBaseURL: false),
                  let attemptId = components.queryItems?.first(where: { $0.name == "attempt" })?.value
            else {
                return nil
            }
            return {
                receivedAttempts.append(attemptId)
                router.openResult(attemptId: attemptId)
            }
        }

        let sampleURL = URL(string: "https://student.thi360.test/sample-result?attempt=att-55")!
        let env = AppEnvironment(
            kind: .dev,
            apiBaseURL: URL(string: "https://api.thi360.test")!,
            webBaseURL: URL(string: "https://student.thi360.test")!
        )

        await router.inboundLinkRouter.notifySessionStateChanged(.locked)
        XCTAssertTrue(router.handleIncomingURL(sampleURL, environment: env))
        XCTAssertTrue(router.inboundLinkRouter.hasPendingLink)
        XCTAssertTrue(receivedAttempts.isEmpty)
        XCTAssertEqual(router.path(for: .myExams), [])

        let resetURL = URL(string: "https://student.thi360.test/reset-password?token=reset-tok-123")!
        XCTAssertTrue(router.handleIncomingURL(resetURL, environment: env))
        XCTAssertEqual(router.activeResetLink?.token, "reset-tok-123")

        await router.inboundLinkRouter.notifySessionStateChanged(.active)
        XCTAssertFalse(router.inboundLinkRouter.hasPendingLink)
        XCTAssertEqual(receivedAttempts, ["att-55"])
        XCTAssertEqual(router.path(for: .myExams), [.result(attemptId: "att-55")])
    }

    func testPendingNotificationTapThroughPushRuntimeDelegateKeepsLatestAcrossLockAndExpiredAndClearsOnSignOut() async throws {
        let dir = FileManager.default.temporaryDirectory
            .appendingPathComponent("thi360-inbound-push-\(UUID().uuidString)", isDirectory: true)
        defer { try? FileManager.default.removeItem(at: dir) }

        let router = AppRouter()
        let runtime = PushRuntime()
        let installStore = InstallationIdStore(directoryURL: dir)
        let apsReader = BundleAPSEnvironmentReader(infoDictionary: [BundleAPSEnvironmentReader.infoPlistKey: "development"])
        let pushCoord = PushRegistrationCoordinator(
            installationStore: installStore,
            stateStore: InMemoryPushStateStore(),
            api: InboundStubPushAPI(),
            apsEnvironmentReader: apsReader
        )
        let permController = PushPermissionController(
            installationStore: installStore,
            apsEnvironmentReader: apsReader
        )

        var receivedIds: [String?] = []
        router.inboundLinkRouter.registerNotificationTapHandler { tap in
            receivedIds.append(tap.notificationId)
            return true
        }

        await TestNotificationResponseFactory.deliverTap(
            to: runtime.notificationCenterDelegate,
            userInfo: ["notificationId": "notif-pre-attach", "kind": "ANNOUNCEMENT"]
        )
        try await Task.sleep(for: .milliseconds(25))

        runtime.attach(
            coordinator: pushCoord,
            permissionController: permController,
            inboundLinkRouter: router.inboundLinkRouter,
            foregroundBellRefresh: {}
        )
        XCTAssertEqual(router.inboundLinkRouter.currentPendingNotificationTap?.notificationId, "notif-pre-attach")
        XCTAssertTrue(receivedIds.isEmpty)

        await router.inboundLinkRouter.notifySessionStateChanged(.locked)
        for id in ["notif-1", "notif-2", "notif-3"] {
            await TestNotificationResponseFactory.deliverTap(
                to: runtime.notificationCenterDelegate,
                userInfo: ["notificationId": id, "kind": "ESSAY_GRADED"]
            )
        }
        let lockDeadline = Date().addingTimeInterval(2.0)
        while router.inboundLinkRouter.currentPendingNotificationTap?.notificationId != "notif-3" && Date() < lockDeadline {
            try await Task.sleep(for: .milliseconds(15))
        }
        XCTAssertTrue(router.inboundLinkRouter.hasPendingNotificationTap)
        XCTAssertEqual(router.inboundLinkRouter.currentPendingNotificationTap?.notificationId, "notif-3")
        XCTAssertTrue(receivedIds.isEmpty)

        router.resetForSessionCleared(reason: .expired)
        XCTAssertEqual(
            router.inboundLinkRouter.currentPendingNotificationTap?.notificationId,
            "notif-3",
            "Session expiry must preserve latest pending tap for re-login"
        )

        router.resetForSessionCleared(reason: .none)
        XCTAssertFalse(router.inboundLinkRouter.hasPendingNotificationTap)

        await router.inboundLinkRouter.notifySessionStateChanged(.mustChangePassword)
        await TestNotificationResponseFactory.deliverTap(
            to: runtime.notificationCenterDelegate,
            userInfo: ["notificationId": "notif-4", "kind": "ANNOUNCEMENT"]
        )
        let pwdDeadline = Date().addingTimeInterval(2.0)
        while router.inboundLinkRouter.currentPendingNotificationTap?.notificationId != "notif-4" && Date() < pwdDeadline {
            try await Task.sleep(for: .milliseconds(15))
        }
        XCTAssertTrue(receivedIds.isEmpty)

        await router.inboundLinkRouter.notifySessionStateChanged(.active)
        XCTAssertFalse(router.inboundLinkRouter.hasPendingNotificationTap)
        XCTAssertEqual(receivedIds, ["notif-4"])
    }

    func testScenePhaseActivationBeforeAppStartedDoesNotPrematurelyConsumePendingTap() async throws {
        let dir = FileManager.default.temporaryDirectory
            .appendingPathComponent("thi360-inbound-cold-scene-\(UUID().uuidString)", isDirectory: true)
        defer { try? FileManager.default.removeItem(at: dir) }

        let router = AppRouter()
        let runtime = PushRuntime()
        let installStore = InstallationIdStore(directoryURL: dir)
        let apsReader = BundleAPSEnvironmentReader(infoDictionary: [BundleAPSEnvironmentReader.infoPlistKey: "development"])
        let pushCoord = PushRegistrationCoordinator(
            installationStore: installStore,
            stateStore: InMemoryPushStateStore(),
            api: InboundStubPushAPI(),
            apsEnvironmentReader: apsReader
        )
        let permController = PushPermissionController(
            installationStore: installStore,
            apsEnvironmentReader: apsReader
        )

        var receivedIds: [String?] = []
        var coordinatorAcceptsTap = false
        router.inboundLinkRouter.registerNotificationTapHandler { tap in
            guard coordinatorAcceptsTap else { return false }
            receivedIds.append(tap.notificationId)
            return true
        }

        runtime.attach(
            coordinator: pushCoord,
            permissionController: permController,
            inboundLinkRouter: router.inboundLinkRouter,
            foregroundBellRefresh: {}
        )

        await TestNotificationResponseFactory.deliverTap(
            to: runtime.notificationCenterDelegate,
            userInfo: ["notificationId": "notif-before-scene", "kind": "ANNOUNCEMENT"]
        )
        let beforeDeadline = Date().addingTimeInterval(2.0)
        while router.inboundLinkRouter.currentPendingNotificationTap?.notificationId != "notif-before-scene" && Date() < beforeDeadline {
            try await Task.sleep(for: .milliseconds(15))
        }

        await router.inboundLinkRouter.notifyScenePhaseChanged(.inactive, sessionState: .active)
        await router.inboundLinkRouter.notifyScenePhaseChanged(.active, sessionState: .active)

        XCTAssertTrue(receivedIds.isEmpty, "Scene activation before notifyAppStarted must not dispatch pending tap")
        XCTAssertEqual(router.inboundLinkRouter.currentPendingNotificationTap?.notificationId, "notif-before-scene")

        await TestNotificationResponseFactory.deliverTap(
            to: runtime.notificationCenterDelegate,
            userInfo: ["notificationId": "notif-after-scene", "kind": "ESSAY_GRADED"]
        )
        let afterDeadline = Date().addingTimeInterval(2.0)
        while router.inboundLinkRouter.currentPendingNotificationTap?.notificationId != "notif-after-scene" && Date() < afterDeadline {
            try await Task.sleep(for: .milliseconds(15))
        }

        XCTAssertTrue(receivedIds.isEmpty, "Tap after scene activation before notifyAppStarted must remain queued")
        XCTAssertEqual(router.inboundLinkRouter.currentPendingNotificationTap?.notificationId, "notif-after-scene")

        await router.inboundLinkRouter.notifyAppStarted(sessionState: .active)
        XCTAssertTrue(receivedIds.isEmpty, "Rejected handler must not consume pending tap")
        XCTAssertEqual(router.inboundLinkRouter.currentPendingNotificationTap?.notificationId, "notif-after-scene")

        coordinatorAcceptsTap = true
        router.inboundLinkRouter.flushPendingNotificationTapIfReady()
        XCTAssertEqual(receivedIds, ["notif-after-scene"])
        XCTAssertFalse(router.inboundLinkRouter.hasPendingNotificationTap)
    }
}

private final class InboundStubPushAPI: PushDeviceAPIClient, @unchecked Sendable {
    func register(installationId: String, payload: PushRegisterPayload) async throws -> PushRegisterResult {
        .registered(version: 1)
    }

    func unregister(installationId: String, registrationVersion: Int32, sequence: Int64) async throws -> PushUnregisterResult {
        .unregistered
    }
}
