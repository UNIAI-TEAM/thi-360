import Foundation
import HTTPTypes
import XCTest
@testable import Thi360

@MainActor
final class AppUpdateControllerTests: XCTestCase {
    func testPolicyComparisonSupports64BitBuildsAboveInt32Max() async {
        let minBuild: Int64 = 202612141332
        let recBuild: Int64 = 202612151500
        let gateway = StubAppVersionPolicyGateway(
            policy: AppVersionPolicy(minimumBuild: minBuild, recommendedBuild: recBuild)
        )

        let tooOld = AppUpdateController(
            gateway: gateway,
            buildInfo: AppUpdateBuildInfo(buildNumber: 202612141331, isDebugBuild: false),
            snoozeStore: InMemoryAppUpdateSnoozeStore()
        )
        await tooOld.checkForUpdates()
        XCTAssertEqual(tooOld.state, .required)
        XCTAssertEqual(tooOld.visibleState, .required)

        let atMinimum = AppUpdateController(
            gateway: gateway,
            buildInfo: AppUpdateBuildInfo(buildNumber: 202612141332, isDebugBuild: false),
            snoozeStore: InMemoryAppUpdateSnoozeStore()
        )
        await atMinimum.checkForUpdates()
        XCTAssertEqual(atMinimum.state, .recommended(build: recBuild))
        XCTAssertEqual(atMinimum.visibleState, .recommended(build: recBuild))

        let atRecommended = AppUpdateController(
            gateway: gateway,
            buildInfo: AppUpdateBuildInfo(buildNumber: 202612151500, isDebugBuild: false),
            snoozeStore: InMemoryAppUpdateSnoozeStore()
        )
        await atRecommended.checkForUpdates()
        XCTAssertEqual(atRecommended.state, .none)

        let aboveRecommended = AppUpdateController(
            gateway: gateway,
            buildInfo: AppUpdateBuildInfo(buildNumber: 202612160000, isDebugBuild: false),
            snoozeStore: InMemoryAppUpdateSnoozeStore()
        )
        await aboveRecommended.checkForUpdates()
        XCTAssertEqual(aboveRecommended.state, .none)
    }

    func testUnconfiguredPolicyAndDebugBuildBehaveSafely() async {
        let emptyGateway = StubAppVersionPolicyGateway(policy: .unconfigured)
        let controller = AppUpdateController(
            gateway: emptyGateway,
            buildInfo: AppUpdateBuildInfo(buildNumber: 1, isDebugBuild: false),
            snoozeStore: InMemoryAppUpdateSnoozeStore()
        )
        await controller.checkForUpdates()
        XCTAssertEqual(controller.state, .none)

        let strictGateway = StubAppVersionPolicyGateway(
            policy: AppVersionPolicy(minimumBuild: 999999999999, recommendedBuild: 999999999999)
        )
        let debugController = AppUpdateController(
            gateway: strictGateway,
            buildInfo: AppUpdateBuildInfo(buildNumber: 1, isDebugBuild: true),
            snoozeStore: InMemoryAppUpdateSnoozeStore()
        )
        await debugController.checkForUpdates()
        XCTAssertEqual(strictGateway.callCount, 0, "Debug builds must skip version policy polling")
        XCTAssertEqual(debugController.state, .none)

        debugController.onApiErrorCode("APP_UPDATE_REQUIRED")
        XCTAssertEqual(debugController.state, .required)
    }

    func testRecommendedSnoozeLastsThreeDaysRePromptsWhenBuildIncreasesOrClockRollsBack() async {
        let now = LockedBox<Int64>(1_700_000_000_000)
        let snoozeStore = InMemoryAppUpdateSnoozeStore()
        let gateway = StubAppVersionPolicyGateway(
            policy: AppVersionPolicy(minimumBuild: 202612141332, recommendedBuild: 202612151500)
        )
        let controller = AppUpdateController(
            gateway: gateway,
            buildInfo: AppUpdateBuildInfo(buildNumber: 202612141332, isDebugBuild: false),
            snoozeStore: snoozeStore,
            nowMillis: { now.snapshot() }
        )

        await controller.checkForUpdates()
        XCTAssertEqual(controller.state, .recommended(build: 202612151500))

        controller.dismissRecommended()
        XCTAssertEqual(controller.state, .none)
        XCTAssertEqual(snoozeStore.stored, UpdateReminderSnooze(recommendedBuild: 202612151500, snoozedAtMillis: now.snapshot()))

        now.modify { $0 += AppUpdateController.snoozeDurationMillis - 1 }
        await controller.checkForUpdates()
        XCTAssertEqual(controller.state, .none, "Reminder must remain snoozed before 3 full days elapse")

        now.modify { $0 += 1 }
        await controller.checkForUpdates()
        XCTAssertEqual(controller.state, .recommended(build: 202612151500), "Reminder must reappear at 3 full days")

        controller.dismissRecommended()
        XCTAssertEqual(controller.state, .none)

        // Higher recommendedBuild must prompt immediately even within the 3-day window.
        gateway.setHandler {
            AppVersionPolicy(minimumBuild: 202612141332, recommendedBuild: 202612160000)
        }
        now.modify { $0 += 1_000 }
        await controller.checkForUpdates()
        XCTAssertEqual(controller.state, .recommended(build: 202612160000))

        // Clock rolled backwards must not permanently silence reminders.
        controller.dismissRecommended()
        now.modify { $0 -= 60_000 }
        await controller.checkForUpdates()
        XCTAssertEqual(controller.state, .recommended(build: 202612160000))
    }

    func testRecommendedIsSuppressedInAttemptScreenAndWaitsBehindBlockingPromptsLikePushPrime() async {
        let gateway = StubAppVersionPolicyGateway(
            policy: AppVersionPolicy(minimumBuild: 202612141332, recommendedBuild: 202612151500)
        )
        let controller = AppUpdateController(
            gateway: gateway,
            buildInfo: AppUpdateBuildInfo(buildNumber: 202612141332, isDebugBuild: false),
            snoozeStore: InMemoryAppUpdateSnoozeStore()
        )
        await controller.checkForUpdates()
        XCTAssertEqual(controller.state, .recommended(build: 202612151500))

        XCTAssertFalse(
            controller.shouldShowRecommended(hasBlockingPrompt: true),
            "Recommended dialog must wait while PushPrime or another blocking prompt is visible"
        )
        XCTAssertTrue(controller.shouldShowRecommended(hasBlockingPrompt: false))

        controller.setInAttemptScreen(true)
        XCTAssertEqual(controller.visibleState, .none)
        XCTAssertFalse(controller.shouldShowRecommended(hasBlockingPrompt: false))

        controller.setInAttemptScreen(false)
        XCTAssertEqual(controller.visibleState, .recommended(build: 202612151500))
        XCTAssertTrue(controller.shouldShowRecommended(hasBlockingPrompt: false))
    }

    func testNetworkError5xxTimeoutCorruptOrInvalidPolicyPreservesCurrentStateAndRecoveryClosesRequired() async {
        let gateway = StubAppVersionPolicyGateway {
            throw URLError(.notConnectedToInternet)
        }
        let controller = AppUpdateController(
            gateway: gateway,
            buildInfo: AppUpdateBuildInfo(buildNumber: 202612141332, isDebugBuild: false),
            snoozeStore: InMemoryAppUpdateSnoozeStore(),
            timeoutNanoseconds: 60_000_000
        )

        // When state is .none, errors/timeouts/invalid payloads keep .none.
        await controller.checkForUpdates()
        XCTAssertEqual(controller.state, .none)

        gateway.setHandler {
            throw AppVersionPolicyGatewayError.unexpectedStatus(503)
        }
        await controller.checkForUpdates()
        XCTAssertEqual(controller.state, .none)

        gateway.setHandler {
            try await Task.sleep(nanoseconds: 500_000_000)
            return AppVersionPolicy(minimumBuild: 999999999999, recommendedBuild: 999999999999)
        }
        let startedAt = Date()
        await controller.checkForUpdates()
        XCTAssertLessThan(Date().timeIntervalSince(startedAt), 0.4)
        XCTAssertEqual(controller.state, .none)

        for invalid in [
            AppVersionPolicy(minimumBuild: 202612150000, recommendedBuild: nil),
            AppVersionPolicy(minimumBuild: nil, recommendedBuild: 202612150000),
            AppVersionPolicy(minimumBuild: 0, recommendedBuild: 202612150000),
            AppVersionPolicy(minimumBuild: 202612160000, recommendedBuild: 202612150000)
        ] {
            gateway.setHandler { invalid }
            await controller.checkForUpdates()
            XCTAssertEqual(controller.state, .none)
        }

        // Trigger .required via APP_UPDATE_REQUIRED error code.
        controller.onApiErrorCode("SOME_OTHER_410")
        XCTAssertEqual(controller.state, .none)
        controller.onApiErrorCode("APP_UPDATE_REQUIRED")
        XCTAssertEqual(controller.state, .required)

        // Errors while .required must keep .required.
        gateway.setHandler { throw URLError(.timedOut) }
        await controller.checkForUpdates()
        XCTAssertEqual(controller.state, .required)

        // Successful check with unconfigured policy closes .required even on same build.
        gateway.setHandler { .unconfigured }
        await controller.checkForUpdates()
        XCTAssertEqual(controller.state, .none)

        // Trigger again via API error, then close via compliant policy.
        controller.onApiErrorCode("APP_UPDATE_REQUIRED")
        XCTAssertEqual(controller.state, .required)
        gateway.setHandler {
            AppVersionPolicy(minimumBuild: 202612141332, recommendedBuild: 202612141332)
        }
        await controller.checkForUpdates()
        XCTAssertEqual(controller.state, .none)
    }

    func testStaleCheckDoesNotOverwriteNewerSuccessAndNewerFailureDoesNotSwallowOlderSuccess() async {
        final class Gate: @unchecked Sendable {
            private let lock = NSLock()
            private var continuations: [CheckedContinuation<AppVersionPolicy, Error>] = []

            func wait() async throws -> AppVersionPolicy {
                try await withCheckedThrowingContinuation { cont in
                    lock.lock()
                    continuations.append(cont)
                    lock.unlock()
                }
            }

            func waitForCount(_ target: Int) async {
                let deadline = Date().addingTimeInterval(2.0)
                while Date() < deadline {
                    let count = lock.withLock { continuations.count }
                    if count >= target { return }
                    try? await Task.sleep(nanoseconds: 5_000_000)
                }
            }

            func resolve(index: Int, result: Result<AppVersionPolicy, Error>) {
                let cont: CheckedContinuation<AppVersionPolicy, Error> = lock.withLock {
                    continuations[index]
                }
                cont.resume(with: result)
            }
        }

        let gate = Gate()
        let gateway = StubAppVersionPolicyGateway {
            try await gate.wait()
        }
        let controller = AppUpdateController(
            gateway: gateway,
            buildInfo: AppUpdateBuildInfo(buildNumber: 202612141332, isDebugBuild: false),
            snoozeStore: InMemoryAppUpdateSnoozeStore()
        )
        controller.onApiErrorCode("APP_UPDATE_REQUIRED")
        XCTAssertEqual(controller.state, .required)

        // Check 1 starts (will succeed and clear .required); Check 2 starts later and fails.
        let check1 = Task { await controller.checkForUpdates() }
        await gate.waitForCount(1)
        let check2 = Task { await controller.checkForUpdates() }
        await gate.waitForCount(2)

        gate.resolve(index: 1, result: .failure(URLError(.cannotConnectToHost)))
        await check2.value
        XCTAssertEqual(controller.state, .required)

        gate.resolve(index: 0, result: .success(.unconfigured))
        await check1.value
        XCTAssertEqual(
            controller.state,
            .none,
            "A newer failing check must not swallow an older in-flight check that succeeded"
        )

        // Check 3 starts (slow .required); Check 4 starts later and succeeds with .none.
        let check3 = Task { await controller.checkForUpdates() }
        await gate.waitForCount(3)
        let check4 = Task { await controller.checkForUpdates() }
        await gate.waitForCount(4)

        gate.resolve(index: 3, result: .success(AppVersionPolicy(minimumBuild: 1, recommendedBuild: 202612141332)))
        await check4.value
        XCTAssertEqual(controller.state, .none)

        gate.resolve(index: 2, result: .success(AppVersionPolicy(minimumBuild: 999999999999, recommendedBuild: 999999999999)))
        await check3.value
        XCTAssertEqual(
            controller.state,
            .none,
            "An older slow check must not overwrite a newer completed check"
        )

        // Check 5 starts (in-flight .none); APP_UPDATE_REQUIRED arrives before Check 5 returns.
        let check5 = Task { await controller.checkForUpdates() }
        await gate.waitForCount(5)
        controller.onApiErrorCode("APP_UPDATE_REQUIRED")
        XCTAssertEqual(controller.state, .required)

        gate.resolve(index: 4, result: .success(.unconfigured))
        await check5.value
        XCTAssertEqual(
            controller.state,
            .required,
            "An in-flight check started before APP_UPDATE_REQUIRED must not overwrite .required"
        )
    }

    func testOpenAPIGatewayDecodesContractFixturesAndHandlesCorruptJSON() async throws {
        let transport = ContractFakeTransport()
        try transport.registerFixture(
            method: .get,
            path: "/api/v1/public/app-versions/IOS",
            relativeFixturePath: "api/app-versions-200-configured.json"
        )
        let client = MobileAPIClient(
            serverURL: URL(string: "https://api.thi360.test")!,
            tokenStore: InMemoryTokenStore(),
            transport: transport,
            localeProvider: { .vi }
        )
        let gateway = OpenAPIAppVersionPolicyGateway(apiClient: client)

        let configured = try await gateway.fetchPolicy()
        XCTAssertEqual(configured.minimumBuild, 202612141332)
        XCTAssertEqual(configured.recommendedBuild, 202612151500)

        try transport.registerFixture(
            method: .get,
            path: "/api/v1/public/app-versions/IOS",
            relativeFixturePath: "api/app-versions-200-empty.json"
        )
        let empty = try await gateway.fetchPolicy()
        XCTAssertNil(empty.minimumBuild)
        XCTAssertNil(empty.recommendedBuild)

        transport.registerJSON(
            method: .get,
            path: "/api/v1/public/app-versions/IOS",
            statusCode: 200,
            data: Data("{corrupt".utf8)
        )
        do {
            _ = try await gateway.fetchPolicy()
            XCTFail("Corrupt JSON must throw")
        } catch {
            // Expected
        }
    }

    func testAppPreferencesSnoozeStorePersistsAndAppStoreLauncherUsesPinnedID() {
        let suite = "vn.unicom.thi360.tests.appupdate.prefs.\(UUID().uuidString)"
        let defaults = UserDefaults(suiteName: suite)!
        defer { defaults.removePersistentDomain(forName: suite) }

        let prefs1 = AppPreferences(userDefaults: defaults)
        let store1 = AppPreferencesUpdateSnoozeStore(preferences: prefs1)
        XCTAssertNil(store1.read())

        let saved = UpdateReminderSnooze(recommendedBuild: 202612151500, snoozedAtMillis: 1_700_000_000_000)
        store1.save(saved)

        let prefs2 = AppPreferences(userDefaults: defaults)
        let store2 = AppPreferencesUpdateSnoozeStore(preferences: prefs2)
        XCTAssertEqual(store2.read(), saved)

        var openedURLs: [URL] = []
        let launcher = AppStoreLauncher { url in
            openedURLs.append(url)
        }
        launcher.openAppStore()
        XCTAssertEqual(openedURLs, [URL(string: "https://apps.apple.com/app/id6845434387")!])
    }
}
