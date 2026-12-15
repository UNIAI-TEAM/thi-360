import Foundation
import HTTPTypes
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

    func test410AppUpdateRequiredThroughRealClientStaysHiddenInAttemptWhileOther410IsIgnored() async throws {
        let suite = "vn.unicom.thi360.tests.appupdate.410.\(UUID().uuidString)"
        let defaults = UserDefaults(suiteName: suite)!
        defer { defaults.removePersistentDomain(forName: suite) }

        let dir = FileManager.default.temporaryDirectory
            .appendingPathComponent("thi360-v6-410-\(UUID().uuidString)", isDirectory: true)
        defer { try? FileManager.default.removeItem(at: dir) }

        let preferences = AppPreferences(userDefaults: defaults)
        let transport = ContractFakeTransport()
        let apiErrorCodes = ApiErrorCodes()
        let tokenStore = InMemoryTokenStore(initialTokens: AccountTestFactory.sampleTokens())
        let storeProvider = AccountScopedStoreProvider(rootDirectoryURL: dir)
        let apiClient = MobileAPIClient(
            serverURL: URL(string: "https://api.thi360.test")!,
            tokenStore: tokenStore,
            transport: transport,
            apiErrorCodes: apiErrorCodes,
            localeProvider: { .vi }
        )
        let sessionStore = SessionStore(
            tokenStore: tokenStore,
            apiClient: apiClient,
            storeProvider: storeProvider,
            initialStateOverride: .active,
            skipsLaunchValidation: true
        )

        let controller = AppUpdateController(
            gateway: StubAppVersionPolicyGateway(policy: .unconfigured),
            buildInfo: AppUpdateBuildInfo(buildNumber: 202612141332, isDebugBuild: false),
            snoozeStore: InMemoryAppUpdateSnoozeStore()
        )
        controller.startObservingApiErrorCodes(apiErrorCodes.stream())
        defer { controller.stopObservingApiErrorCodes() }

        let router = AppRouter(initialDestination: .myExams)
        router.openAttempt(attemptId: "att-410-1")
        defer { PlayerRuntime.shared.release(attemptId: "att-410-1") }

        let sink = ResultInspectionSink()
        let rootView = AppRootView(
            router: router,
            preferences: preferences,
            sessionStore: sessionStore,
            appUpdateController: controller
        )
        .environment(\.resultInspector, sink)

        let (window, _) = HostedViewInspector.host(rootView)
        defer { window.isHidden = true }

        let accountStore = try XCTUnwrap(sessionStore.currentAccountStore())
        let draftStore = DraftStore(store: accountStore)
        let savedDraft = ItemDraftRecord(
            itemId: "item-1",
            partId: "part-1",
            seq: 1,
            answer: .singleChoice(optionId: "opt-a"),
            flagged: false
        )
        try await draftStore.saveDraft(savedDraft, attemptId: "att-410-1")

        transport.registerJSON(
            method: .get,
            path: "/api/v1/public/app-versions/IOS",
            statusCode: 410,
            data: Data(#"{"code":"RESOURCE_GONE","message":"gone","fieldErrors":[]}"#.utf8)
        )
        transport.registerJSON(
            method: .get,
            path: "/api/v1/me",
            statusCode: 410,
            data: Data(#"{"code":"OTHER_410","message":"gone","fieldErrors":[]}"#.utf8)
        )

        _ = try? await OpenAPIAppVersionPolicyGateway(apiClient: apiClient).fetchPolicy()
        _ = try? await apiClient.me()
        apiErrorCodes.publishErrorBody(Data(#"{"code":"IMAGE_GONE"}"#.utf8))
        try? await Task.sleep(nanoseconds: 40_000_000)
        XCTAssertEqual(controller.state, .none, "Non-APP_UPDATE_REQUIRED 410 responses must not activate required update")

        transport.registerJSON(
            method: .get,
            path: "/api/v1/me",
            statusCode: 410,
            data: Data(#"{"code":"APP_UPDATE_REQUIRED","message":"update","fieldErrors":[]}"#.utf8)
        )
        _ = try? await apiClient.me()

        let reachedRequired = await HostedViewInspector.waitUntil {
            controller.state == .required
        }
        XCTAssertTrue(reachedRequired, "410 APP_UPDATE_REQUIRED from real client must update controller.state")
        HostedViewInspector.settle(window: window)

        XCTAssertEqual(controller.visibleState, .none)
        XCTAssertNil(sink.nodes["appUpdate.required.title"])
        let draftDuringAttempt = await draftStore.readDraft(attemptId: "att-410-1", itemId: "item-1")
        XCTAssertEqual(draftDuringAttempt, savedDraft)

        router.closeAttempt()
        HostedViewInspector.settle(window: window)
        XCTAssertEqual(controller.visibleState, .required)
        XCTAssertNotNil(sink.nodes["appUpdate.required.title"])
        let draftAfterLeave = await draftStore.readDraft(attemptId: "att-410-1", itemId: "item-1")
        XCTAssertEqual(draftAfterLeave, savedDraft)
    }

    func testRealtimeSSEStaysActiveDuringAttemptStopsOnRequiredScreenAndDoesNotReopen() async throws {
        let suite = "vn.unicom.thi360.tests.appupdate.sse.\(UUID().uuidString)"
        let defaults = UserDefaults(suiteName: suite)!
        defer { defaults.removePersistentDomain(forName: suite) }

        let dir = FileManager.default.temporaryDirectory
            .appendingPathComponent("thi360-v6-sse-\(UUID().uuidString)", isDirectory: true)
        defer { try? FileManager.default.removeItem(at: dir) }

        let preferences = AppPreferences(userDefaults: defaults)
        let clock = FakeRealtimeClock()
        let hubDriver = MockSseHubDriver()
        let firstStream = hubDriver.enqueueOpen(principal: "p-1")
        let realtimeHub = RealtimeHub(openStream: hubDriver.makeOpener(), clock: clock, initiallyForeground: true)

        let transport = ContractFakeTransport()
        let tokenStore = InMemoryTokenStore(initialTokens: AccountTestFactory.sampleTokens())
        let principalStore = PrincipalStore()
        _ = principalStore.bind("p-1")
        let apiClient = MobileAPIClient(
            serverURL: URL(string: "https://api.thi360.test")!,
            tokenStore: tokenStore,
            transport: transport,
            principalStore: principalStore,
            localeProvider: { .vi }
        )
        let sessionStore = SessionStore(
            tokenStore: tokenStore,
            apiClient: apiClient,
            realtimeHub: realtimeHub,
            storeProvider: AccountScopedStoreProvider(rootDirectoryURL: dir),
            initialStateOverride: .active,
            skipsLaunchValidation: true
        )

        let sub = await realtimeHub.subscribe(topic: .attempt, key: "att-sse-1")
        let subTask = Task {
            for await _ in sub {}
        }
        defer { subTask.cancel() }

        await sessionStore.syncRealtimeSessionNow()
        await clock.settle()
        firstStream.send(SseFrame(event: "ready", key: nil))
        await clock.settle()

        let initialHealth = await realtimeHub.health()
        XCTAssertTrue(initialHealth.isHealthy)

        let controller = AppUpdateController(
            gateway: StubAppVersionPolicyGateway(policy: .unconfigured),
            buildInfo: AppUpdateBuildInfo(buildNumber: 202612141332, isDebugBuild: false),
            snoozeStore: InMemoryAppUpdateSnoozeStore()
        )
        let router = AppRouter(initialDestination: .myExams)
        router.openAttempt(attemptId: "att-sse-1")
        defer { PlayerRuntime.shared.release(attemptId: "att-sse-1") }

        let sink = ResultInspectionSink()
        let rootView = AppRootView(
            router: router,
            preferences: preferences,
            sessionStore: sessionStore,
            appUpdateController: controller
        )
        .environment(\.resultInspector, sink)

        let (window, _) = HostedViewInspector.host(rootView)
        defer { window.isHidden = true }

        controller.onApiErrorCode("APP_UPDATE_REQUIRED")
        HostedViewInspector.settle(window: window)
        await clock.settle()

        let healthInAttempt = await realtimeHub.health()
        XCTAssertTrue(healthInAttempt.isHealthy, "SSE must not stop while the learner is still inside the attempt")
        XCTAssertFalse(firstStream.isClosed)
        XCTAssertEqual(hubDriver.openCalls.count, 1)

        router.closeAttempt()
        HostedViewInspector.settle(window: window, seconds: 0.15)
        await clock.settle()

        let stopped = await HostedViewInspector.waitUntil {
            firstStream.isClosed
        }
        XCTAssertTrue(stopped, "SSE stream must close when UpdateRequiredView is displayed")
        let healthOnRequired = await realtimeHub.health()
        XCTAssertEqual(healthOnRequired, .idle, "RealtimeHub must transition to .idle on UpdateRequiredView")
        XCTAssertEqual(hubDriver.openCalls.count, 1, "SSE must not auto-reconnect while UpdateRequiredView is shown")
    }

    func testBiometricLockDuringActiveAttemptDoesNotShowRequiredUpdateUntilSignOut() async {
        let suite = "vn.unicom.thi360.tests.appupdate.lock.\(UUID().uuidString)"
        let defaults = UserDefaults(suiteName: suite)!
        defer { defaults.removePersistentDomain(forName: suite) }

        let preferences = AppPreferences(userDefaults: defaults)
        let tokenStore = InMemoryTokenStore(initialTokens: AccountTestFactory.sampleTokens())
        let apiClient = MobileAPIClient(
            serverURL: URL(string: "https://api.thi360.test")!,
            tokenStore: tokenStore,
            transport: ContractFakeTransport(),
            localeProvider: { .vi }
        )
        let sessionStore = SessionStore(
            tokenStore: tokenStore,
            apiClient: apiClient,
            initialStateOverride: .active,
            skipsLaunchValidation: true
        )

        let controller = AppUpdateController(
            gateway: StubAppVersionPolicyGateway(
                policy: AppVersionPolicy(minimumBuild: 202612150000, recommendedBuild: 202612150100)
            ),
            buildInfo: AppUpdateBuildInfo(buildNumber: 202612141332, isDebugBuild: false),
            snoozeStore: InMemoryAppUpdateSnoozeStore()
        )
        let router = AppRouter(initialDestination: .myExams)
        router.openAttempt(attemptId: "att-lock-1")
        defer { PlayerRuntime.shared.release(attemptId: "att-lock-1") }

        let sink = ResultInspectionSink()
        let rootView = AppRootView(
            router: router,
            preferences: preferences,
            sessionStore: sessionStore,
            appUpdateController: controller
        )
        .environment(\.resultInspector, sink)

        let (window, _) = HostedViewInspector.host(rootView)
        defer { window.isHidden = true }

        controller.onApiErrorCode("APP_UPDATE_REQUIRED")
        HostedViewInspector.settle(window: window)
        XCTAssertEqual(controller.visibleState, .none)

        sessionStore.lockSession()
        HostedViewInspector.settle(window: window)
        XCTAssertEqual(controller.visibleState, .none)
        XCTAssertNil(sink.nodes["appUpdate.required.title"])

        sessionStore.unlockSession()
        HostedViewInspector.settle(window: window)
        XCTAssertEqual(controller.visibleState, .none)
        XCTAssertEqual(router.presentedAttempt?.attemptId, "att-lock-1")

        await sessionStore.clearLocalSession(reason: .none)
        HostedViewInspector.settle(window: window)
        XCTAssertEqual(controller.visibleState, .required)
        XCTAssertNotNil(sink.nodes["appUpdate.required.title"])
    }

    func testUpgradingBuildClearsRequiredScreenWhilePreservingSessionAndDraft() async throws {
        let suite = "vn.unicom.thi360.tests.appupdate.upgrade.\(UUID().uuidString)"
        let defaults = UserDefaults(suiteName: suite)!
        defer { defaults.removePersistentDomain(forName: suite) }

        let dir = FileManager.default.temporaryDirectory
            .appendingPathComponent("thi360-v6-upgrade-\(UUID().uuidString)", isDirectory: true)
        defer { try? FileManager.default.removeItem(at: dir) }

        let preferences = AppPreferences(userDefaults: defaults)
        let tokens = AccountTestFactory.sampleTokens(username: "learner.upgrade", accountId: "acc-upgrade")
        let tokenStore = InMemoryTokenStore(initialTokens: tokens)
        let storeProvider = AccountScopedStoreProvider(rootDirectoryURL: dir)
        let accountStore = try XCTUnwrap(storeProvider.store(for: "acc-upgrade"))
        let draftStore = DraftStore(store: accountStore)
        let draft = ItemDraftRecord(
            itemId: "item-upgrade",
            partId: "part-1",
            seq: 3,
            answer: .singleChoice(optionId: "opt-b"),
            flagged: true
        )
        try await draftStore.saveDraft(draft, attemptId: "att-upgrade-1")

        let policyGateway = StubAppVersionPolicyGateway(
            policy: AppVersionPolicy(minimumBuild: 202612150000, recommendedBuild: 202612150100)
        )

        let oldController = AppUpdateController(
            gateway: policyGateway,
            buildInfo: AppUpdateBuildInfo(buildNumber: 202612141332, isDebugBuild: false),
            snoozeStore: AppPreferencesUpdateSnoozeStore(preferences: preferences)
        )
        await oldController.checkForUpdates()
        XCTAssertEqual(oldController.visibleState, .required)

        let newController = AppUpdateController(
            gateway: policyGateway,
            buildInfo: AppUpdateBuildInfo(buildNumber: 202612150100, isDebugBuild: false),
            snoozeStore: AppPreferencesUpdateSnoozeStore(preferences: preferences)
        )
        await newController.checkForUpdates()
        XCTAssertEqual(newController.visibleState, .none)
        XCTAssertEqual(try tokenStore.read(), tokens, "Session tokens must survive app upgrade")
        let restoredDraft = await draftStore.readDraft(attemptId: "att-upgrade-1", itemId: "item-upgrade")
        XCTAssertEqual(restoredDraft, draft, "Saved attempt draft must survive app upgrade")
    }

    func testLeavingAttemptWhenRequiredNeverFlashesMainShellOrClosesResumeFlow() async throws {
        let suite = "vn.unicom.thi360.tests.appupdate.r11.\(UUID().uuidString)"
        let defaults = UserDefaults(suiteName: suite)!
        defer { defaults.removePersistentDomain(forName: suite) }

        let dir = FileManager.default.temporaryDirectory
            .appendingPathComponent("thi360-v6-r11-\(UUID().uuidString)", isDirectory: true)
        defer { try? FileManager.default.removeItem(at: dir) }

        let preferences = AppPreferences(userDefaults: defaults)
        let transport = ContractFakeTransport()
        transport.registerJSON(
            method: .get,
            path: "/api/v1/me/exams",
            statusCode: 200,
            data: Data(#"{"items":[]}"#.utf8)
        )
        transport.registerJSON(
            method: .get,
            path: "/api/v1/me/notifications/unread-count",
            statusCode: 200,
            data: Data(#"{"count":0}"#.utf8)
        )

        let tokenStore = InMemoryTokenStore(
            initialTokens: AccountTestFactory.sampleTokens(username: "student.r11", accountId: "acc-r11")
        )
        let apiClient = MobileAPIClient(
            serverURL: URL(string: "https://api.thi360.test")!,
            tokenStore: tokenStore,
            transport: transport,
            localeProvider: { .vi }
        )
        let sessionStore = SessionStore(
            tokenStore: tokenStore,
            apiClient: apiClient,
            storeProvider: AccountScopedStoreProvider(rootDirectoryURL: dir),
            initialStateOverride: .active,
            skipsLaunchValidation: true
        )
        let biometricManager = BiometricManager(
            authenticator: FakeBiometricAuthenticator(capability: .unavailable(.noHardware)),
            secretStore: InMemoryBiometricSecretStore(),
            enrollmentStore: UserDefaultsBiometricEnrollmentStore(userDefaults: defaults),
            promptMemoryStore: UserDefaultsPromptMemoryStore(userDefaults: defaults)
        )
        let controller = AppUpdateController(
            gateway: StubAppVersionPolicyGateway(
                policy: AppVersionPolicy(minimumBuild: 202612150000, recommendedBuild: 202612150100)
            ),
            buildInfo: AppUpdateBuildInfo(buildNumber: 202612141332, isDebugBuild: false),
            snoozeStore: InMemoryAppUpdateSnoozeStore()
        )
        let router = AppRouter(initialDestination: .myExams)
        let sharedAccountVM = router.accountViewModel(
            sessionStore: sessionStore,
            biometricManager: biometricManager
        )
        XCTAssertFalse(sharedAccountVM.isInTwoPaneLayout)
        router.openAttempt(attemptId: "att-r11-shell")
        defer {
            PlayerRuntime.shared.release(attemptId: "att-r11-shell")
            PlayerRuntime.shared.release(attemptId: "att-r11-closed")
            PlayerRuntime.shared.release(attemptId: "att-r11-expired")
        }

        let sink = ResultInspectionSink()
        let resumeCardClosed = MyExamCard(
            entitlementId: "ent-r11-1",
            code: "HSA-R11",
            name: "Đề HSA R11",
            examKind: MyExamKind(code: "HSA", name: MyExamLocalizedName(nameVi: "ĐGNL HSA", nameEn: "HSA")),
            format: "MIXED",
            scopeLabel: nil,
            buildMode: "FIXED",
            questionCount: nil,
            durationMinutes: nil,
            attemptsLeft: 1,
            attemptsTotal: 2,
            saleState: "ON_SALE",
            state: "IN_PROGRESS",
            activeAttemptId: "att-r11-closed",
            activeAttemptState: "IN_PROGRESS",
            resultAttemptId: nil,
            hasPendingFulfillment: false,
            pendingOrderCode: nil,
            actions: ["CONTINUE"],
            bundles: [],
            entitlementSource: "PURCHASE",
            classId: nil,
            className: nil
        )
        let resumeCardsBox = LockedBox<[MyExamCard]>([resumeCardClosed])

        let rootView = AppRootView(
            router: router,
            preferences: preferences,
            sessionStore: sessionStore,
            biometricManager: biometricManager,
            appUpdateController: controller,
            resumeExamsFetcher: { resumeCardsBox.snapshot() },
            idiomOverride: .pad
        )
        .environment(\.resultInspector, sink)

        let (window, hosting) = HostedViewInspector.host(
            rootView,
            size: CGSize(width: 1180, height: 820),
            sizeClass: .regular
        )
        defer { window.isHidden = true }

        await controller.checkForUpdates()
        HostedViewInspector.settle(window: window)
        XCTAssertEqual(controller.state, .required)
        XCTAssertEqual(controller.visibleState, .none)
        XCTAssertFalse(sharedAccountVM.isInTwoPaneLayout)
        XCTAssertEqual(transport.callCount(method: .get, path: "/api/v1/me/exams"), 0)

        // (a) Leaving main shell attempt under .required must render UpdateRequiredView immediately without mounting AdaptiveShellView for even a single render pass.
        router.closeAttempt()
        HostedViewInspector.settle(window: window, seconds: 0.15)
        XCTAssertFalse(
            sharedAccountVM.isInTwoPaneLayout,
            "AdaptiveShellView must never mount for even one render pass when leaving attempt under required update"
        )
        XCTAssertNotNil(
            sink.nodes["appUpdate.required.title"],
            "UpdateRequiredView must render immediately after leaving the attempt"
        )
        XCTAssertEqual(
            transport.callCount(method: .get, path: "/api/v1/me/exams"),
            0,
            "AdaptiveShellView/MyExamsView must never trigger /api/v1/me/exams when leaving attempt under required update"
        )
        XCTAssertEqual(
            transport.callCount(method: .get, path: "/api/v1/me/notifications/unread-count"),
            0,
            "NotificationBell must never trigger unread-count when leaving attempt under required update"
        )

        // (b) handleAttemptAlreadyClosed inside ResumePlayerHostView must stay inside ResumeFlowHostView without mounting AdaptiveShellView for even one render pass.
        sharedAccountVM.isInTwoPaneLayout = false
        XCTAssertTrue(sink.performAction(for: "appUpdate.required.resumeButton"))
        let enteredClosed = await HostedViewInspector.waitUntil {
            router.resumeFlowController.activeAttemptId == "att-r11-closed"
        }
        XCTAssertTrue(enteredClosed)
        HostedViewInspector.settle(window: window)

        resumeCardsBox.set([])
        router.resumeFlowController.handleAttemptAlreadyClosed(
            attemptId: "att-r11-closed",
            accountKey: sessionStore.currentAccountId,
            locale: .vi,
            fetchExams: { resumeCardsBox.snapshot() },
            releaseAttempt: { PlayerRuntime.shared.release(attemptId: $0) }
        )
        HostedViewInspector.settle(window: window, seconds: 0.15)
        XCTAssertFalse(
            sharedAccountVM.isInTwoPaneLayout,
            "AdaptiveShellView must never mount for even one render pass when handleAttemptAlreadyClosed leaves ResumePlayerHostView"
        )
        XCTAssertTrue(
            router.resumeFlowController.isOpen,
            "Leaving ResumePlayerHostView via handleAttemptAlreadyClosed must keep ResumeFlowController open without dipping showsRequiredUpdateFlow"
        )
        XCTAssertTrue(
            router.resumeFlowController.showClosedNotice,
            "Closed notice must remain visible after handleAttemptAlreadyClosed inside AppRootView"
        )
        XCTAssertNotNil(
            sink.nodes["appUpdate.resume.closedNotice"],
            "ResumeAttemptListView closed notice must remain mounted"
        )
        XCTAssertEqual(transport.callCount(method: .get, path: "/api/v1/me/exams"), 0)

        // (c) Session expiry inside ResumePlayerHostView must transition directly to ResumeAuthStepView without flashing SignedOutFlowHostView.
        router.resumeFlowController.selectAttempt("att-r11-expired", accountKey: sessionStore.currentAccountId)
        HostedViewInspector.settle(window: window)
        XCTAssertEqual(router.resumeFlowController.activeAttemptId, "att-r11-expired")

        await sessionStore.clearLocalSession(reason: .expired)
        HostedViewInspector.settle(window: window, seconds: 0.15)
        let stringsAfterExpire = HostedViewInspector.allStrings(in: hosting.view, window: window)
        XCTAssertFalse(
            stringsAfterExpire.contains(AuthStrings.text("auth.login.forgotLink", locale: .vi)),
            "SignedOutFlowHostView (with Forgot Password) must never flash on session expiry inside ResumePlayerHostView"
        )
        XCTAssertFalse(
            stringsAfterExpire.contains(AuthStrings.text("auth.login.registerLink", locale: .vi)),
            "SignedOutFlowHostView (with Register) must never flash on session expiry inside ResumePlayerHostView"
        )
        XCTAssertNotNil(
            sink.nodes["appUpdate.resume.loginHeading"],
            "ResumeAuthStepView login heading must appear immediately on session expiry"
        )
        XCTAssertTrue(
            router.resumeFlowController.isOpen,
            "Session expiry inside ResumePlayerHostView must keep ResumeFlowController open"
        )
        XCTAssertNil(sink.nodes["appUpdate.required.title"])
    }
}
