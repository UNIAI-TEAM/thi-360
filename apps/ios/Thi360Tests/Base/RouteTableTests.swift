import Foundation
import XCTest
@testable import Thi360

final class RouteTableTests: XCTestCase {
    func testAllTwelveRoutesHaveDistinctLogicalNamesAndLocalizedKeys() {
        let allRoutes: [AppRoute] = [
            .orders,
            .order(orderCode: "ORD-1"),
            .myExams,
            .history(resetFilters: true),
            .prepare(entitlementId: "ent-1"),
            .attempt(attemptId: "att-1"),
            .result(attemptId: "att-1"),
            .review(attemptId: "att-1"),
            .profile,
            .profileVerifyEmail,
            .deleteAccount,
            .legal(.terms)
        ]

        XCTAssertEqual(allRoutes.count, 12)
        XCTAssertEqual(Set(allRoutes.map(\.logicalName)).count, 12)

        for route in allRoutes {
            XCTAssertFalse(ShellStrings.text(route.nameKey, locale: .vi).isEmpty, "Missing vi name for \(route.logicalName)")
            XCTAssertFalse(ShellStrings.text(route.nameKey, locale: .en).isEmpty, "Missing en name for \(route.logicalName)")
        }
    }

    func testDecodeValidPathsAndRejectMalformedOrUnsupportedPaths() {
        XCTAssertEqual(AppRoute.decode(path: "orders"), .orders)
        XCTAssertEqual(AppRoute.decode(path: "/order/ORD-9"), .order(orderCode: "ORD-9"))
        XCTAssertEqual(AppRoute.decode(path: "order/ORD-9"), .order(orderCode: "ORD-9"))
        XCTAssertEqual(AppRoute.decode(path: "my-exams"), .myExams)
        XCTAssertEqual(AppRoute.decode(path: "history"), .history(resetFilters: false))
        XCTAssertEqual(AppRoute.decode(path: "history?resetFilters=true"), .history(resetFilters: true))
        XCTAssertEqual(AppRoute.decode(path: "prepare/ent-7"), .prepare(entitlementId: "ent-7"))
        XCTAssertEqual(AppRoute.decode(path: "attempt/att-7"), .attempt(attemptId: "att-7"))
        XCTAssertEqual(AppRoute.decode(path: "result/att-7"), .result(attemptId: "att-7"))
        XCTAssertEqual(AppRoute.decode(path: "review/att-7"), .review(attemptId: "att-7"))
        XCTAssertEqual(AppRoute.decode(path: "profile"), .profile)
        XCTAssertEqual(AppRoute.decode(path: "profile/verify-email"), .profileVerifyEmail)
        XCTAssertEqual(AppRoute.decode(path: "account/delete"), .deleteAccount)
        XCTAssertEqual(AppRoute.decode(path: "legal/terms"), .legal(.terms))
        XCTAssertEqual(AppRoute.decode(path: "legal/privacy"), .legal(.privacy))

        XCTAssertNil(AppRoute.decode(path: "profile/email"), "profile/email must not exist in route table")
        XCTAssertNil(AppRoute.decode(path: ""))
        XCTAssertNil(AppRoute.decode(path: "order"))
        XCTAssertNil(AppRoute.decode(path: "order/"))
        XCTAssertNil(AppRoute.decode(path: "history?resetFilters=maybe"))
        XCTAssertNil(AppRoute.decode(path: "prepare"))
        XCTAssertNil(AppRoute.decode(path: "attempt"))
        XCTAssertNil(AppRoute.decode(path: "result"))
        XCTAssertNil(AppRoute.decode(path: "review"))
        XCTAssertNil(AppRoute.decode(path: "legal/unknown"))
        XCTAssertNil(AppRoute.decode(path: "unknown/route"))
    }
}
