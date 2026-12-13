import Foundation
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

    func testPendingNotificationTapKeepsLatestAcrossLockAndClearsOnSignOut() async {
        let router = AppRouter()
        var receivedIds: [String] = []
        router.inboundLinkRouter.registerNotificationTapHandler { tap in
            receivedIds.append(tap.notificationId)
        }

        await router.inboundLinkRouter.notifySessionStateChanged(.locked)
        router.inboundLinkRouter.handleNotificationTap(PendingNotificationTap(notificationId: "notif-1")!)
        router.inboundLinkRouter.handleNotificationTap(PendingNotificationTap(notificationId: "notif-2")!)
        router.inboundLinkRouter.handleNotificationTap(PendingNotificationTap(notificationId: "notif-3")!)
        XCTAssertTrue(router.inboundLinkRouter.hasPendingNotificationTap)
        XCTAssertEqual(router.inboundLinkRouter.currentPendingNotificationTap?.notificationId, "notif-3")
        XCTAssertTrue(receivedIds.isEmpty)

        router.inboundLinkRouter.resetPendingWorkForSignOut()
        XCTAssertFalse(router.inboundLinkRouter.hasPendingNotificationTap)

        await router.inboundLinkRouter.notifySessionStateChanged(.mustChangePassword)
        router.inboundLinkRouter.handleNotificationTap(PendingNotificationTap(notificationId: "notif-4")!)
        XCTAssertTrue(receivedIds.isEmpty)

        await router.inboundLinkRouter.notifySessionStateChanged(.active)
        XCTAssertFalse(router.inboundLinkRouter.hasPendingNotificationTap)
        XCTAssertEqual(receivedIds, ["notif-4"])
    }
}
