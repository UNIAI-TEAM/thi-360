import Foundation
import XCTest
@testable import Thi360

@MainActor
final class LegacyPurchaseLinkTests: XCTestCase {
    private let demoEnv = AppEnvironment(
        kind: .demo,
        apiBaseURL: URL(string: "https://thi360.zone17.click")!,
        webBaseURL: URL(string: "https://thi360.zone17.click")!
    )

    private let devEnv = AppEnvironment(
        kind: .dev,
        apiBaseURL: URL(string: "http://localhost:8080")!,
        webBaseURL: URL(string: "http://localhost:3000")!
    )

    func testShellHasFourDestinationsAndOpensOnMyExams() {
        XCTAssertEqual(Destination.allCases, [.myExams, .history, .analysis, .account])
        XCTAssertEqual(AppRouter().selectedDestination, .myExams)

        let router = AppRouter(initialDestination: .history)
        router.resetForSessionCleared()
        XCTAssertEqual(router.selectedDestination, .myExams)

        router.selectedDestination = .account
        router.resetForSessionReplaced()
        XCTAssertEqual(router.selectedDestination, .myExams)
    }

    func testOldAppPaymentReturnLinkWaitsForUnlockThenLandsOnMyExams() async {
        let router = AppRouter(initialDestination: .history)
        router.switchTab(.myExams)
        router.openPrepare(entitlementId: "ent-1")
        router.switchTab(.history)
        let url = URL(string: "https://thi360.zone17.click/checkout/result/app?vnp_TxnRef=ORD-55&vnp_ResponseCode=00")!

        await router.inboundLinkRouter.notifySessionStateChanged(.locked)
        XCTAssertTrue(router.handleIncomingURL(url, environment: demoEnv))
        XCTAssertTrue(router.inboundLinkRouter.hasPendingLink)
        XCTAssertEqual(router.selectedDestination, .history)

        await router.inboundLinkRouter.notifySessionStateChanged(.active)
        XCTAssertFalse(router.inboundLinkRouter.hasPendingLink)
        XCTAssertEqual(router.selectedDestination, .myExams)
        XCTAssertEqual(router.path(for: .myExams), [])
    }

    func testOldAppPaymentReturnLinkWithoutQueryAlsoLandsOnMyExams() async {
        let router = AppRouter(initialDestination: .account)
        await router.inboundLinkRouter.notifySessionStateChanged(.active)

        XCTAssertTrue(
            router.handleIncomingURL(URL(string: "http://localhost:3000/checkout/result/app")!, environment: devEnv)
        )
        XCTAssertEqual(router.selectedDestination, .myExams)
    }

    func testColdStartWithActiveSessionReplaysWaitingLink() async {
        let router = makeRouterWithLinkWaitingAtColdStart()

        await router.inboundLinkRouter.notifyAppStarted(sessionState: .active)

        XCTAssertFalse(router.inboundLinkRouter.hasPendingLink)
        XCTAssertEqual(router.selectedDestination, .myExams)
        XCTAssertEqual(router.path(for: .myExams), [])
    }

    func testColdStartWithLockedSessionKeepsLinkWaiting() async {
        let router = makeRouterWithLinkWaitingAtColdStart()

        await router.inboundLinkRouter.notifyAppStarted(sessionState: .locked)

        XCTAssertTrue(router.inboundLinkRouter.hasPendingLink)
        XCTAssertEqual(router.selectedDestination, .history)
    }

    private func makeRouterWithLinkWaitingAtColdStart() -> AppRouter {
        let router = AppRouter(initialDestination: .history)
        let url = URL(string: "https://thi360.zone17.click/checkout/result/app?vnp_TxnRef=ORD-55&vnp_ResponseCode=00")!
        XCTAssertTrue(router.handleIncomingURL(url, environment: demoEnv))
        XCTAssertTrue(router.inboundLinkRouter.hasPendingLink)
        XCTAssertEqual(router.selectedDestination, .history)
        return router
    }

    func testOtherWebPurchasePathsAreNotClaimed() {
        let router = AppRouter()
        for path in ["/checkout/result", "/checkout/TOEIC-2026", "/exams/TOEIC-2026", "/", "/checkout/result/app/extra"] {
            let url = URL(string: "https://thi360.zone17.click\(path)")!
            XCTAssertFalse(router.handleIncomingURL(url, environment: demoEnv), path)
        }
    }

    func testForeignHostAndInsecureDemoSchemeAreNotClaimed() {
        let router = AppRouter()
        XCTAssertFalse(
            router.handleIncomingURL(URL(string: "https://evil.example/checkout/result/app?vnp_TxnRef=ORD-1")!, environment: demoEnv)
        )
        XCTAssertFalse(
            router.handleIncomingURL(URL(string: "http://thi360.zone17.click/checkout/result/app")!, environment: demoEnv)
        )
    }

    func testRemovedRoutesNoLongerDecode() {
        for path in ["catalog", "product/TOEIC-2026", "checkout/TOEIC-2026", "payment-result/ORD-1", "payment-result?orderCode=ORD-1"] {
            XCTAssertNil(AppRoute.decode(path: path), path)
        }
        XCTAssertEqual(AppRoute.decode(path: "orders"), .orders)
        XCTAssertEqual(AppRoute.decode(path: "order/ORD-1"), .order(orderCode: "ORD-1"))
    }

    func testRestoredStatePointingAtRemovedTabOrScreenOpensMyExams() {
        let router = AppRouter.makeForCurrentProcess(
            arguments: ["Thi360", "-uitest-destination", "home", "-uitest-route", "product/TOEIC-2026"],
            environment: devEnv
        )

        XCTAssertNil(Destination(rawValue: "home"))
        XCTAssertEqual(router.selectedDestination, .myExams)
        XCTAssertTrue(router.paths.values.allSatisfy(\.isEmpty))
    }
}
