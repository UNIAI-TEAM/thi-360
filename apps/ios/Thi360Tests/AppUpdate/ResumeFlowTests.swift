import Foundation
import XCTest
@testable import Thi360

@MainActor
final class ResumeFlowTests: XCTestCase {
    func testInboundLinkDoesNotEscapeRequiredUpdateResumeFlow() async {
        let router = AppRouter(initialDestination: .myExams)
        await router.inboundLinkRouter.notifySessionStateChanged(.active)

        var dispatchedNotifications: [String] = []
        router.inboundLinkRouter.registerNotificationTapHandler { tap in
            dispatchedNotifications.append(tap.notificationId)
            return true
        }

        var customLinkExecuted = false
        router.inboundLinkRouter.register(id: "test.exam", requiresUnlockedSession: true) { url, _ in
            guard url.path == "/exam-open" else { return nil }
            return {
                customLinkExecuted = true
                router.openHistory(resetFilters: true)
            }
        }

        let env = AppEnvironment(
            kind: .dev,
            apiBaseURL: URL(string: "https://api.thi360.test")!,
            webBaseURL: URL(string: "https://student.thi360.test")!
        )

        router.inboundLinkRouter.setBlockedByRequiredUpdate(true)

        let resetURL = URL(string: "https://student.thi360.test/reset-password?token=tok-escape-1")!
        let resetHandled = router.handleIncomingURL(resetURL, environment: env)
        XCTAssertFalse(resetHandled, "Reset link must be blocked while required update flow is active")
        XCTAssertNil(router.recoveryOverlay, "Reset link must not open recovery overlay from required update flow")

        let examURL = URL(string: "https://student.thi360.test/exam-open")!
        let examHandled = router.handleIncomingURL(examURL, environment: env)
        XCTAssertFalse(examHandled, "Deep link must be blocked while required update flow is active")
        XCTAssertFalse(customLinkExecuted, "Deep link action must not execute while required update flow is active")
        XCTAssertFalse(router.inboundLinkRouter.hasPendingLink, "Blocked deep link must not remain pending")
        XCTAssertEqual(router.selectedDestination, .myExams)

        let tap = PendingNotificationTap(notificationId: "notif-escape-1")!
        router.inboundLinkRouter.handleNotificationTap(tap)
        XCTAssertTrue(dispatchedNotifications.isEmpty, "Notification tap must not dispatch while required update flow is active")
        XCTAssertFalse(router.inboundLinkRouter.hasPendingNotificationTap, "Blocked notification tap must not remain pending")
    }
}
