import SwiftUI
import UIKit
import XCTest
@testable import Thi360

@MainActor
final class UpdateDuringAttemptTests: XCTestCase {
    func testRequiredUpdateDoesNotInterruptActiveAttempt() async {
        let suite = "vn.unicom.thi360.tests.appupdate.duringAttempt.\(UUID().uuidString)"
        let defaults = UserDefaults(suiteName: suite)!
        defer { defaults.removePersistentDomain(forName: suite) }

        let preferences = AppPreferences(userDefaults: defaults)
        let router = AppRouter(initialDestination: .myExams)
        router.openAttempt(attemptId: "att-red-1")
        defer { PlayerRuntime.shared.release(attemptId: "att-red-1") }

        let gateway = StubAppVersionPolicyGateway(
            policy: AppVersionPolicy(
                minimumBuild: 202612150000,
                recommendedBuild: 202612150100
            )
        )
        let controller = AppUpdateController(
            gateway: gateway,
            buildInfo: AppUpdateBuildInfo(buildNumber: 202612141332, isDebugBuild: false),
            snoozeStore: InMemoryAppUpdateSnoozeStore()
        )
        let sink = ResultInspectionSink()

        let rootView = AppRootView(
            router: router,
            preferences: preferences,
            appUpdateController: controller
        )
        .environment(\.resultInspector, sink)

        let (window, _) = HostedViewInspector.host(rootView)
        defer { window.isHidden = true }

        await controller.checkForUpdates()
        HostedViewInspector.settle(window: window)

        XCTAssertEqual(controller.state, .required)
        XCTAssertEqual(
            controller.visibleState,
            .none,
            "UpdateRequired must stay hidden while the learner is inside an active attempt"
        )
        XCTAssertNil(
            sink.nodes["appUpdate.required.title"],
            "UpdateRequiredView must not appear over an active attempt"
        )

        router.closeAttempt()
        HostedViewInspector.settle(window: window)

        XCTAssertEqual(
            controller.visibleState,
            .required,
            "UpdateRequired must appear immediately after leaving the attempt"
        )
        XCTAssertNotNil(
            sink.nodes["appUpdate.required.title"],
            "UpdateRequiredView must appear once the learner leaves the attempt"
        )
    }
}
