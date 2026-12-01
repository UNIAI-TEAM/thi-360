import SwiftUI
import UIKit
import XCTest
@testable import Thi360

@MainActor
final class RoutePlaceholderTests: XCTestCase {
    func testEveryRouteRendersPlaceholderWithTypedParameters() {
        let suite = "vn.unicom.thi360.tests.routeplaceholder.\(UUID().uuidString)"
        let defaults = UserDefaults(suiteName: suite)!
        defer { defaults.removePersistentDomain(forName: suite) }
        let preferences = AppPreferences(userDefaults: defaults)
        let router = AppRouter()

        let routes: [AppRoute] = [
            .orders,
            .order(orderCode: "ORD-123"),
            .myExams,
            .history(resetFilters: true),
            .prepare(entitlementId: "ent-99"),
            .attempt(attemptId: "att-99"),
            .result(attemptId: "att-99"),
            .review(attemptId: "att-99"),
            .profile,
            .profileVerifyEmail,
            .deleteAccount,
            .legal(.terms),
            .legal(.privacy)
        ]

        let window = UIWindow(frame: CGRect(x: 0, y: 0, width: 390, height: 844))
        defer { window.isHidden = true }

        for route in routes {
            let view = NavigationStack {
                AppRouteView(
                    route: route,
                    destination: .myExams,
                    router: router,
                    preferences: preferences
                )
            }
            .environment(\.brandPalette, .defaultLight)
            .environment(\.statusPalette, .light)

            let controller = UIHostingController(rootView: view)
            window.rootViewController = controller
            window.makeKeyAndVisible()
            window.layoutIfNeeded()
            RunLoop.main.run(until: Date().addingTimeInterval(0.02))

            XCTAssertGreaterThan(controller.view.bounds.width, 0, "Route \(route.logicalName) must lay out")
        }

        XCTAssertEqual(
            AppRoute.prepare(entitlementId: "ent-99").parameterSummary.map(\.value),
            ["ent-99"]
        )
        XCTAssertEqual(
            AppRoute.order(orderCode: "ORD-123").parameterSummary.map(\.value),
            ["ORD-123"]
        )
    }
}
