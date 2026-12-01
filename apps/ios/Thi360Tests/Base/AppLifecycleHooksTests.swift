import Foundation
import SwiftUI
import XCTest
@testable import Thi360

@MainActor
final class AppLifecycleHooksTests: XCTestCase {
    func testForegroundRunsEachReturnOnlyWhenActiveUnlocked() async {
        let router = InboundLinkRouter()
        var foregroundCount = 0

        router.onForeground(id: "hook.fg") {
            foregroundCount += 1
        }

        await router.notifyAppStarted(sessionState: .signedOut(reason: .none))
        await router.notifyScenePhaseChanged(.background, sessionState: .signedOut(reason: .none))
        await router.notifyScenePhaseChanged(.active, sessionState: .signedOut(reason: .none))
        XCTAssertEqual(foregroundCount, 0)

        await router.notifyAppStarted(sessionState: .locked)
        await router.notifyScenePhaseChanged(.background, sessionState: .locked)
        await router.notifyScenePhaseChanged(.active, sessionState: .locked)
        XCTAssertEqual(foregroundCount, 0)

        await router.notifySessionStateChanged(.active)
        XCTAssertEqual(foregroundCount, 1)

        await router.notifyAppStarted(sessionState: .active)

        await router.notifyScenePhaseChanged(.background, sessionState: .active)
        await router.notifyScenePhaseChanged(.active, sessionState: .active)
        XCTAssertEqual(foregroundCount, 2)
    }
}
