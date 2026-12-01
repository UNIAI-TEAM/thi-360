import Foundation
import XCTest
@testable import Thi360

@MainActor
final class RouteStateStoreTests: XCTestCase {
    func testPersistsDraftAndScrollPerDestinationAndRouteAndClearsOnPopOrSessionChange() {
        let router = AppRouter()
        router.selectedDestination = .account
        router.openOrder(orderCode: "ORD-1")
        router.routeStateStore.setDraftText("draft note", for: .account, route: .order(orderCode: "ORD-1"))
        router.routeStateStore.setScrollRowIndex(14, for: .account, route: .order(orderCode: "ORD-1"))

        router.switchTab(.myExams)
        router.openResult(attemptId: "att-1")
        router.routeStateStore.setDraftText("my exams result", for: .myExams, route: .result(attemptId: "att-1"))

        router.switchTab(.history)
        router.openResult(attemptId: "att-1")
        router.routeStateStore.setDraftText("history result", for: .history, route: .result(attemptId: "att-1"))

        router.switchTab(.account)
        let restored = router.routeStateStore.state(for: .account, route: .order(orderCode: "ORD-1"))
        XCTAssertEqual(restored.draftText, "draft note")
        XCTAssertEqual(restored.scrollRowIndex, 14)

        XCTAssertEqual(
            router.routeStateStore.state(for: .myExams, route: .result(attemptId: "att-1")).draftText,
            "my exams result"
        )
        XCTAssertEqual(
            router.routeStateStore.state(for: .history, route: .result(attemptId: "att-1")).draftText,
            "history result"
        )

        router.back()
        XCTAssertEqual(router.routeStateStore.state(for: .account, route: .order(orderCode: "ORD-1")).draftText, "")
        XCTAssertEqual(router.routeStateStore.state(for: .account, route: .order(orderCode: "ORD-1")).scrollRowIndex, 0)

        router.resetForSessionCleared()
        XCTAssertEqual(router.routeStateStore.count, 0)
    }
}
