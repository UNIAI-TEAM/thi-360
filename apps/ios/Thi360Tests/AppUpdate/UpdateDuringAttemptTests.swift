import Foundation
import HTTPTypes
import OpenAPIRuntime
import OpenAPIURLSession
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

    func testActiveAttemptThroughAppRootViewKeepsSaveAudioAndSubmitWorkingOnRequiredAnd410FromPublicAndAuthClients() async throws {
        let suite = "vn.unicom.thi360.tests.appupdate.r13.\(UUID().uuidString)"
        let defaults = UserDefaults(suiteName: suite)!
        defer { defaults.removePersistentDomain(forName: suite) }

        let attemptId = "att-r13-\(UUID().uuidString.lowercased())"
        let harness = try PlayerTestHarness(
            attemptId: attemptId,
            useRichTextAttempt50: true,
            autoStart: false,
            mutateInitialState: { json in
                guard var parts = json["parts"] as? [[String: Any]], !parts.isEmpty,
                      let items = parts[0]["items"] as? [[String: Any]],
                      let parent = items.first(where: { ($0["questionType"] as? String) == "QUESTION_SET" }),
                      let parentId = parent["itemId"] as? String,
                      let firstChildId = items.first(where: { ($0["parentItemId"] as? String) == parentId })?["itemId"] as? String,
                      let partId = parts[0]["partId"] as? String
                else {
                    return
                }
                json["lastPosition"] = ["partId": partId, "itemId": firstChildId]
            }
        )
        defer {
            PlayerRuntime.shared.release(attemptId: attemptId)
            harness.dispose()
        }

        let transport = harness.server.transport
        let apiErrorCodes = ApiErrorCodes()
        let tokenStore = InMemoryTokenStore(
            initialTokens: AccountTestFactory.sampleTokens(
                username: "student.r13",
                accountId: harness.accountId
            )
        )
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
            storeProvider: harness.storeProvider,
            initialStateOverride: .active,
            skipsLaunchValidation: true
        )

        let policyGateway = StubAppVersionPolicyGateway(policy: .unconfigured)
        let controller = AppUpdateController(
            gateway: policyGateway,
            buildInfo: AppUpdateBuildInfo(buildNumber: 202612141332, isDebugBuild: false),
            snoozeStore: InMemoryAppUpdateSnoozeStore()
        )
        controller.startObservingApiErrorCodes(apiErrorCodes.stream())
        defer { controller.stopObservingApiErrorCodes() }

        let preferences = AppPreferences(userDefaults: defaults)
        let router = AppRouter(initialDestination: .myExams)
        router.openAttempt(attemptId: attemptId)

        let sink = ResultInspectionSink()
        let questionSink = QuestionInspectionSink()
        let rootView = AppRootView(
            router: router,
            preferences: preferences,
            sessionStore: sessionStore,
            connectivityMonitor: harness.connectivity,
            appUpdateController: controller
        )
        .environment(\.resultInspector, sink)
        .environment(\.questionInspector, questionSink)

        let (window, _) = HostedViewInspector.host(
            rootView,
            size: CGSize(width: 390, height: 844),
            sizeClass: .compact,
            settleSeconds: 0.25
        )
        defer { window.isHidden = true }

        let engine = try XCTUnwrap(PlayerRuntime.shared.engineRegistry.existingEngine(for: attemptId))
        let editingReady = await HostedViewInspector.waitUntil {
            if engine.state.attempt != nil, case .editing = engine.state.session {
                return true
            }
            return false
        }
        XCTAssertTrue(editingReady, "Real AttemptEngine inside AppRootView must claim editing session")
        await engine.waitForIdleForTesting()

        let items = engine.state.attempt?.parts?.first?.items ?? []
        let parentItem = try XCTUnwrap(items.first(where: { $0.questionType == .QUESTION_SET }))
        let audioAssetId = try XCTUnwrap(
            parentItem.attachments?.first(where: { ($0.mime ?? "").lowercased().hasPrefix("audio/") })?.assetId
        )
        let answerItemId = harness.server.firstLeafItemId(inPartIndex: 0)
        let chosenOptionId = "opt-a"

        let openAudioFixture = try AttemptFixtureCatalog.loadData(
            operationId: Operations.openAudioPlay.id,
            status: 200
        )
        let audioPayload = try AttachmentsTestResources.silence35sWav()
        transport.registerJSON(
            method: .post,
            path: "/api/v1/me/attempts/\(attemptId)/audio/\(audioAssetId)/plays",
            statusCode: 200,
            data: openAudioFixture
        )
        transport.register(
            method: .get,
            path: "/api/v1/me/attempts/\(attemptId)/assets/\(audioAssetId)"
        ) { _ in
            var fields = HTTPFields()
            fields[.contentType] = "audio/wav"
            fields[.cacheControl] = "private, no-store"
            return (HTTPResponse(status: .ok, headerFields: fields), HTTPBody(audioPayload))
        }

        let audioPlayerRendered = await HostedViewInspector.waitUntil {
            window.layoutIfNeeded()
            return questionSink.nodes["audio.player.\(audioAssetId)"] != nil
        }
        XCTAssertTrue(audioPlayerRendered, "LivePlayerAttachmentHost inside AppRootView must render audio player")

        // Non-APP_UPDATE_REQUIRED 410 from both publicClient and authenticatedClient must NOT activate required update.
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
        try? await Task.sleep(nanoseconds: 40_000_000)
        XCTAssertEqual(controller.state, .none)

        // 410 APP_UPDATE_REQUIRED from publicClient must activate controller.state == .required while staying hidden in attempt.
        transport.registerJSON(
            method: .get,
            path: "/api/v1/public/app-versions/IOS",
            statusCode: 410,
            data: Data(#"{"code":"APP_UPDATE_REQUIRED","message":"update","fieldErrors":[]}"#.utf8)
        )
        _ = try? await OpenAPIAppVersionPolicyGateway(apiClient: apiClient).fetchPolicy()
        let public410Activated = await HostedViewInspector.waitUntil { controller.state == .required }
        XCTAssertTrue(public410Activated, "410 APP_UPDATE_REQUIRED from publicClient must trigger required state")
        HostedViewInspector.settle(window: window)
        XCTAssertEqual(controller.visibleState, .none)
        XCTAssertNil(sink.nodes["appUpdate.required.title"])

        // Also confirm checkForUpdates() returning .required and 410 APP_UPDATE_REQUIRED from authenticatedClient keep UpdateRequired hidden.
        policyGateway.setHandler {
            AppVersionPolicy(minimumBuild: 202612150000, recommendedBuild: 202612150100)
        }
        await controller.checkForUpdates()
        transport.registerJSON(
            method: .get,
            path: "/api/v1/me",
            statusCode: 410,
            data: Data(#"{"code":"APP_UPDATE_REQUIRED","message":"update","fieldErrors":[]}"#.utf8)
        )
        _ = try? await apiClient.me()
        HostedViewInspector.settle(window: window)
        XCTAssertEqual(controller.state, .required)
        XCTAssertEqual(controller.visibleState, .none)
        XCTAssertNil(sink.nodes["appUpdate.required.title"])

        // 1. Save answers continues working through real client while required update is pending.
        engine.answer(itemId: answerItemId, value: .singleChoice(optionId: chosenOptionId))
        let answerSaved = await HostedViewInspector.waitUntil {
            harness.server.callCount(for: .saveAnswers) >= 1 && engine.state.save == .saved
        }
        XCTAssertTrue(answerSaved, "Answer saving must keep working through real AttemptAPIClient during required update")

        // 2. Audio play + asset download continues working through real OpenAPIAttemptAudioGateway while required update is pending.
        let audioGateway = OpenAPIAttemptAudioGateway(
            attemptId: attemptId,
            apiClient: sessionStore.apiClient,
            activeSessionIdProvider: { @MainActor in engine.state.session.activeSessionId }
        )
        let playSnapshot = try await audioGateway.openPlay(assetId: audioAssetId, requestId: "req-r13-1")
        let playId = try XCTUnwrap(playSnapshot.playId)
        XCTAssertFalse(playId.isEmpty)
        let downloadedAudio = try await audioGateway.fetchAudio(assetId: audioAssetId, playId: playId)
        XCTAssertEqual(downloadedAudio, audioPayload, "Audio download must succeed during active attempt under required update")
        XCTAssertEqual(
            transport.callCount(method: .post, path: "/api/v1/me/attempts/\(attemptId)/audio/\(audioAssetId)/plays"),
            1
        )
        XCTAssertEqual(
            transport.callCount(method: .get, path: "/api/v1/me/attempts/\(attemptId)/assets/\(audioAssetId)"),
            1
        )

        // 3. Submitting attempt continues working through real AttemptAPIClient while required update is pending.
        engine.submit()
        let submitted = await HostedViewInspector.waitUntil {
            harness.server.callCount(for: .submit) == 1 && engine.state.closed == .submitted
        }
        XCTAssertTrue(submitted, "Submit must succeed during active attempt under required update")
        HostedViewInspector.settle(window: window)
        XCTAssertNil(sink.nodes["appUpdate.required.title"], "UpdateRequiredView must stay hidden until learner leaves the attempt screen")

        // 4. Leaving attempt immediately shows UpdateRequiredView.
        router.closeAttempt()
        HostedViewInspector.settle(window: window)
        XCTAssertEqual(controller.visibleState, .required)
        XCTAssertNotNil(sink.nodes["appUpdate.required.title"])
    }

    func testRealtimeSSELifecycleAcrossBackgroundReopenRecommendedAndDirect410() async throws {
        defer { MockSSEURLProtocol.reset() }

        let suite = "vn.unicom.thi360.tests.appupdate.sseLifecycle.\(UUID().uuidString)"
        let defaults = UserDefaults(suiteName: suite)!
        defer { defaults.removePersistentDomain(forName: suite) }

        let dir = FileManager.default.temporaryDirectory
            .appendingPathComponent("thi360-v6-sselife-\(UUID().uuidString)", isDirectory: true)
        defer { try? FileManager.default.removeItem(at: dir) }

        let preferences = AppPreferences(userDefaults: defaults)
        let clock = FakeRealtimeClock()
        let hubDriver = MockSseHubDriver()
        let stream1 = hubDriver.enqueueOpen(principal: "p-life")
        let stream2 = hubDriver.enqueueOpen(principal: "p-life")
        let stream3 = hubDriver.enqueueOpen(principal: "p-life")
        let realtimeHub = RealtimeHub(openStream: hubDriver.makeOpener(), clock: clock, initiallyForeground: true)

        let transport = ContractFakeTransport()
        let tokenStore = InMemoryTokenStore(
            initialTokens: AccountTestFactory.sampleTokens(username: "student.sse", accountId: "acc-sse")
        )
        let principalStore = PrincipalStore()
        _ = principalStore.bind("p-life")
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

        let sub = await realtimeHub.subscribe(topic: .attempt, key: "att-life-1")
        let subTask = Task {
            for await _ in sub {}
        }
        defer { subTask.cancel() }

        await sessionStore.syncRealtimeSessionNow()
        let openedFirst = await waitUntilCondition { hubDriver.openCalls.count == 1 }
        XCTAssertTrue(openedFirst)
        stream1.send(SseFrame(event: "ready", key: nil))
        let initialHealthy = await waitUntilCondition { await realtimeHub.health().isHealthy }
        XCTAssertTrue(initialHealthy)
        XCTAssertEqual(hubDriver.openCalls.count, 1)

        let policyGateway = StubAppVersionPolicyGateway(
            policy: AppVersionPolicy(minimumBuild: 202612150000, recommendedBuild: 202612150100)
        )
        let controller = AppUpdateController(
            gateway: policyGateway,
            buildInfo: AppUpdateBuildInfo(buildNumber: 202612141332, isDebugBuild: false),
            snoozeStore: InMemoryAppUpdateSnoozeStore()
        )
        let router = AppRouter(initialDestination: .myExams)
        router.openAttempt(attemptId: "att-life-1")
        defer {
            PlayerRuntime.shared.release(attemptId: "att-life-1")
            PlayerRuntime.shared.release(attemptId: "att-life-resume")
        }

        let resumeCard = MyExamCard(
            entitlementId: "ent-life",
            code: "HSA-LIFE",
            name: "Đề SSE Life",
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
            activeAttemptId: "att-life-resume",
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
        let phaseDriver = TestScenePhaseDriver(phase: .active)
        let sink = ResultInspectionSink()
        let hostView = TestScenePhaseHost(driver: phaseDriver) {
            AppRootView(
                router: router,
                preferences: preferences,
                sessionStore: sessionStore,
                appUpdateController: controller,
                resumeExamsFetcher: { [resumeCard] }
            )
            .environment(\.resultInspector, sink)
        }
        let (window, _) = HostedViewInspector.host(hostView)
        defer { window.isHidden = true }

        await controller.checkForUpdates()
        HostedViewInspector.settle(window: window)
        XCTAssertEqual(controller.state, .required)
        XCTAssertFalse(stream1.isClosed)

        // Leave attempt -> SSE closes to .idle.
        router.closeAttempt()
        HostedViewInspector.settle(window: window, seconds: 0.12)
        await clock.settle()
        let closed1 = await HostedViewInspector.waitUntil { stream1.isClosed }
        XCTAssertTrue(closed1)
        let healthIdle = await realtimeHub.health()
        XCTAssertEqual(healthIdle, .idle)
        XCTAssertEqual(hubDriver.openCalls.count, 1)

        // (a) scenePhase .background -> .active on UpdateRequiredView must keep SSE closed.
        phaseDriver.phase = .background
        HostedViewInspector.settle(window: window, seconds: 0.1)
        await clock.settle()
        phaseDriver.phase = .active
        HostedViewInspector.settle(window: window, seconds: 0.12)
        await clock.settle()
        let healthAfterBgFg = await realtimeHub.health()
        XCTAssertEqual(healthAfterBgFg, .idle, "SSE must stay closed across background->active while on UpdateRequiredView")
        XCTAssertEqual(hubDriver.openCalls.count, 1)

        // (b1) Entering ResumePlayerHostView via "Làm tiếp bài đang dở" must reopen SSE exactly once (openCalls == 2).
        XCTAssertTrue(sink.performAction(for: "appUpdate.required.resumeButton"))
        let reopenedInResume = await HostedViewInspector.waitUntil {
            router.resumeFlowController.activeAttemptId == "att-life-resume" && hubDriver.openCalls.count == 2
        }
        XCTAssertTrue(reopenedInResume, "Entering ResumePlayerHostView must reopen SSE exactly once")
        stream2.send(SseFrame(event: "ready", key: nil))
        await clock.settle()
        let healthInResume = await realtimeHub.health()
        XCTAssertTrue(healthInResume.isHealthy)
        XCTAssertEqual(hubDriver.openCalls.count, 2)

        // Exit resume flow back to UpdateRequiredView -> stream2 closes.
        router.resumeFlowController.close(releaseAttempt: { PlayerRuntime.shared.release(attemptId: $0) })
        HostedViewInspector.settle(window: window, seconds: 0.12)
        await clock.settle()
        let closed2 = await HostedViewInspector.waitUntil { stream2.isClosed }
        XCTAssertTrue(closed2)
        XCTAssertEqual(hubDriver.openCalls.count, 2)

        // (b2) Policy clears .required -> SSE reopens exactly once (openCalls == 3).
        policyGateway.setHandler { .unconfigured }
        await controller.checkForUpdates()
        HostedViewInspector.settle(window: window, seconds: 0.12)
        await clock.settle()
        let reopenedAfterClear = await HostedViewInspector.waitUntil { hubDriver.openCalls.count == 3 }
        XCTAssertTrue(reopenedAfterClear, "Clearing required update must reopen SSE exactly once")
        stream3.send(SseFrame(event: "ready", key: nil))
        await clock.settle()
        let healthAfterClear = await realtimeHub.health()
        XCTAssertTrue(healthAfterClear.isHealthy)
        XCTAssertEqual(hubDriver.openCalls.count, 3)

        // (c) UpdateState.recommended keeps SSE healthy and tapping "Để sau" causes zero extra opens.
        policyGateway.setHandler {
            AppVersionPolicy(minimumBuild: 202612141332, recommendedBuild: 202612150100)
        }
        await controller.checkForUpdates()
        HostedViewInspector.settle(window: window, seconds: 0.1)
        await clock.settle()
        XCTAssertNotNil(sink.nodes["appUpdate.recommended.laterButton"])
        let healthOnRecommended = await realtimeHub.health()
        XCTAssertTrue(healthOnRecommended.isHealthy, "Recommended update overlay must keep SSE healthy")
        XCTAssertEqual(hubDriver.openCalls.count, 3)

        XCTAssertTrue(sink.performAction(for: "appUpdate.recommended.laterButton"))
        HostedViewInspector.settle(window: window, seconds: 0.1)
        await clock.settle()
        let healthAfterDismiss = await realtimeHub.health()
        XCTAssertTrue(healthAfterDismiss.isHealthy, "Dismissing recommended overlay must keep SSE healthy")
        XCTAssertEqual(hubDriver.openCalls.count, 3, "Dismissing recommended overlay must not reopen SSE redundantly")

        // (d) Direct 410 APP_UPDATE_REQUIRED on /api/v1/me/events through real SSEClient + MobileAPIClient while in attempt.
        let sseClock = FakeRealtimeClock()
        let sseApiErrorCodes = ApiErrorCodes()
        let sseCalls = LockedBox<Int>(0)
        let config = URLSessionConfiguration.ephemeral
        config.protocolClasses = [MockSSEURLProtocol.self]
        config.urlCache = nil
        config.httpCookieStorage = nil
        config.httpShouldSetCookies = false
        let sseSession = URLSession(configuration: config)
        let sseTransport = URLSessionTransport(configuration: .init(session: sseSession))

        MockSSEURLProtocol.configure { request, proto in
            if request.url?.path == "/api/v1/me/events" {
                sseCalls.modify { $0 += 1 }
                proto.sendResponse(
                    statusCode: 410,
                    headers: ["Content-Type": "application/json"]
                )
                proto.sendData(Data(#"{"code":"APP_UPDATE_REQUIRED","message":"update","fieldErrors":[]}"#.utf8))
                proto.finish()
            } else {
                proto.sendResponse(statusCode: 404, headers: [:])
                proto.finish()
            }
        }

        let ssePrincipalStore = PrincipalStore()
        _ = ssePrincipalStore.bind("p-sse-410")
        let sseTokenStore = InMemoryTokenStore(
            initialTokens: AccountTestFactory.sampleTokens(username: "student.sse410", accountId: "acc-sse410")
        )
        let sseApiClient = MobileAPIClient(
            serverURL: URL(string: "https://api.thi360.test")!,
            tokenStore: sseTokenStore,
            transport: sseTransport,
            principalStore: ssePrincipalStore,
            apiErrorCodes: sseApiErrorCodes,
            localeProvider: { .vi }
        )
        let sseHub = RealtimeHub(
            openStream: SSEClient.makeOpener(apiClient: sseApiClient),
            clock: sseClock,
            initiallyForeground: true
        )
        let sseStoreProvider = AccountScopedStoreProvider(rootDirectoryURL: dir.appendingPathComponent("sse410"))
        let sseSessionStore = SessionStore(
            tokenStore: sseTokenStore,
            apiClient: sseApiClient,
            realtimeHub: sseHub,
            storeProvider: sseStoreProvider,
            initialStateOverride: .active,
            skipsLaunchValidation: true
        )
        let sseAccountStore = try XCTUnwrap(sseSessionStore.currentAccountStore())
        let sseDraftStore = DraftStore(store: sseAccountStore)
        let sseDraft = ItemDraftRecord(
            itemId: "item-sse-410",
            partId: "part-1",
            seq: 1,
            answer: .singleChoice(optionId: "opt-a"),
            flagged: false
        )
        try await sseDraftStore.saveDraft(sseDraft, attemptId: "att-sse-410")

        let sseController = AppUpdateController(
            gateway: StubAppVersionPolicyGateway(policy: .unconfigured),
            buildInfo: AppUpdateBuildInfo(buildNumber: 202612141332, isDebugBuild: false),
            snoozeStore: InMemoryAppUpdateSnoozeStore()
        )
        sseController.startObservingApiErrorCodes(sseApiErrorCodes.stream())
        defer { sseController.stopObservingApiErrorCodes() }

        let sseRouter = AppRouter(initialDestination: .myExams)
        sseRouter.openAttempt(attemptId: "att-sse-410")
        defer { PlayerRuntime.shared.release(attemptId: "att-sse-410") }

        let sseSink = ResultInspectionSink()
        let sseRoot = AppRootView(
            router: sseRouter,
            preferences: preferences,
            sessionStore: sseSessionStore,
            appUpdateController: sseController
        )
        .environment(\.resultInspector, sseSink)
        let (sseWindow, _) = HostedViewInspector.host(sseRoot)
        defer { sseWindow.isHidden = true }

        let sseSub = await sseHub.subscribe(topic: .attempt, key: "att-sse-410")
        let sseSubTask = Task {
            for await _ in sseSub {}
        }
        defer { sseSubTask.cancel() }

        await sseSessionStore.syncRealtimeSessionNow()
        let sse410Triggered = await HostedViewInspector.waitUntil {
            sseController.state == .required
                && sseCalls.snapshot() == 1
                && sseClock.recordedSleepDurations.contains(RealtimeHub.reconnectDelays[0])
        }
        XCTAssertTrue(sse410Triggered, "Direct 410 APP_UPDATE_REQUIRED on /api/v1/me/events must activate controller.state == .required and schedule backoff")
        XCTAssertTrue(
            sseClock.recordedSleepDurations.contains(RealtimeHub.reconnectDelays[0]),
            "SSE 410 must back off cleanly instead of tight reconnect spam"
        )
        XCTAssertEqual(sseCalls.snapshot(), 1)
        HostedViewInspector.settle(window: sseWindow)
        XCTAssertEqual(sseController.visibleState, .none)
        XCTAssertNil(sseSink.nodes["appUpdate.required.title"])
        let draftKeptInAttempt = await sseDraftStore.readDraft(attemptId: "att-sse-410", itemId: "item-sse-410")
        XCTAssertEqual(draftKeptInAttempt, sseDraft)

        // Leaving attempt stops SSE permanently on UpdateRequiredView.
        sseRouter.closeAttempt()
        HostedViewInspector.settle(window: sseWindow, seconds: 0.12)
        await sseClock.settle()
        let sseStoppedIdle = await waitUntilCondition {
            await sseHub.health() == .idle
        }
        XCTAssertTrue(sseStoppedIdle)
        let callsOnLeave = sseCalls.snapshot()
        await sseClock.advance(by: .seconds(120))
        XCTAssertEqual(sseCalls.snapshot(), callsOnLeave, "No further /api/v1/me/events calls may fire after leaving attempt onto UpdateRequiredView")
        XCTAssertNotNil(sseSink.nodes["appUpdate.required.title"])
        let draftKeptAfterLeave = await sseDraftStore.readDraft(attemptId: "att-sse-410", itemId: "item-sse-410")
        XCTAssertEqual(draftKeptAfterLeave, sseDraft)
    }

    func testImageLoader410AppUpdateRequiredTriggersRequiredUpdateAndRespectsActiveAttempt() async throws {
        let suite = "vn.unicom.thi360.tests.appupdate.img410.\(UUID().uuidString)"
        let defaults = UserDefaults(suiteName: suite)!
        defer { defaults.removePersistentDomain(forName: suite) }

        let dir = FileManager.default.temporaryDirectory
            .appendingPathComponent("thi360-v6-img410-\(UUID().uuidString)", isDirectory: true)
        defer { try? FileManager.default.removeItem(at: dir) }

        let apiBaseURL = URL(string: "https://api.thi360.test")!
        let update410Body = Data(#"{"code":"APP_UPDATE_REQUIRED","message":"Cần cập nhật ứng dụng"}"#.utf8)

        let transport = ContractFakeTransport()
        transport.registerJSON(method: .get, path: "/api/v1/me/avatar", statusCode: 410, data: update410Body)
        transport.registerJSON(method: .get, path: "/api/v1/public/exam-cover", statusCode: 410, data: update410Body)
        transport.registerJSON(method: .get, path: "/third-party/cover.png", statusCode: 410, data: update410Body)
        transport.registerJSON(
            method: .get,
            path: "/api/v1/me/exams",
            statusCode: 200,
            data: try MyExamsTestFixtures.makeMyExamsPayload(items: [])
        )

        let tokenStore = InMemoryTokenStore(
            initialTokens: AccountTestFactory.sampleTokens(
                username: "student.img410",
                accountId: "019320a0-0000-7000-8000-000000000410"
            )
        )
        let apiErrorCodes = ApiErrorCodes()
        let apiClient = MobileAPIClient(
            serverURL: apiBaseURL,
            tokenStore: tokenStore,
            transport: transport,
            apiErrorCodes: apiErrorCodes,
            localeProvider: { .vi }
        )
        let imageLoader = ImageLoader(
            apiBaseURL: apiBaseURL,
            tokenStore: tokenStore,
            refresher: apiClient.refresher,
            fetcher: ClientTransportImageDataFetcher(transport: transport),
            apiErrorCodes: apiErrorCodes
        )
        let sessionStore = SessionStore(
            tokenStore: tokenStore,
            apiClient: apiClient,
            storeProvider: AccountScopedStoreProvider(rootDirectoryURL: dir),
            initialStateOverride: .active,
            skipsLaunchValidation: true
        )
        let preferences = AppPreferences(userDefaults: defaults)

        // (a) Third-party origin 410 APP_UPDATE_REQUIRED must NOT trigger required update.
        let outsideController = AppUpdateController(
            gateway: StubAppVersionPolicyGateway(policy: .unconfigured),
            buildInfo: AppUpdateBuildInfo(buildNumber: 202612141332, isDebugBuild: false),
            snoozeStore: InMemoryAppUpdateSnoozeStore()
        )
        outsideController.startObservingApiErrorCodes(apiErrorCodes.stream())
        defer { outsideController.stopObservingApiErrorCodes() }

        let outsideRouter = AppRouter(initialDestination: .myExams)
        let outsideSink = ResultInspectionSink()
        let outsideRoot = AppRootView(
            router: outsideRouter,
            preferences: preferences,
            sessionStore: sessionStore,
            imageLoader: imageLoader,
            appUpdateController: outsideController
        )
        .environment(\.resultInspector, outsideSink)
        let (outsideWindow, _) = HostedViewInspector.host(outsideRoot)
        defer { outsideWindow.isHidden = true }

        do {
            _ = try await imageLoader.loadImage(from: "https://cdn.other.example/third-party/cover.png", authenticated: false)
            XCTFail("Expected HTTP 410 error from third-party image URL")
        } catch ImageLoaderError.httpStatus(410) {
            // expected
        }
        HostedViewInspector.settle(window: outsideWindow)
        XCTAssertEqual(outsideController.state, .none, "Third-party 410 must not trigger UpdateRequiredView")
        XCTAssertNil(outsideSink.nodes["appUpdate.required.title"])

        // (b) Public /api/v1 image 410 on apiBaseURL outside attempt immediately shows UpdateRequiredView.
        do {
            _ = try await imageLoader.loadImage(from: "/api/v1/public/exam-cover", authenticated: false)
            XCTFail("Expected HTTP 410 error from /api/v1/public/exam-cover")
        } catch ImageLoaderError.httpStatus(410) {
            // expected
        }
        let outsideTriggered = await HostedViewInspector.waitUntil {
            outsideController.state == .required && outsideSink.nodes["appUpdate.required.title"] != nil
        }
        XCTAssertTrue(outsideTriggered, "ImageLoader 410 APP_UPDATE_REQUIRED from apiBaseURL must show UpdateRequiredView")
        outsideController.stopObservingApiErrorCodes()

        // (c) Authenticated /api/v1 image 410 during active attempt marks .required without interrupting attempt; leaving shows UpdateRequiredView.
        let attemptId = "att-img410-\(UUID().uuidString.lowercased())"
        defer { PlayerRuntime.shared.release(attemptId: attemptId) }

        let attemptController = AppUpdateController(
            gateway: StubAppVersionPolicyGateway(policy: .unconfigured),
            buildInfo: AppUpdateBuildInfo(buildNumber: 202612141332, isDebugBuild: false),
            snoozeStore: InMemoryAppUpdateSnoozeStore()
        )
        attemptController.startObservingApiErrorCodes(apiErrorCodes.stream())
        defer { attemptController.stopObservingApiErrorCodes() }

        let attemptRouter = AppRouter(initialDestination: .myExams)
        attemptRouter.openAttempt(attemptId: attemptId)
        let attemptSink = ResultInspectionSink()
        let attemptRoot = AppRootView(
            router: attemptRouter,
            preferences: preferences,
            sessionStore: sessionStore,
            imageLoader: imageLoader,
            appUpdateController: attemptController
        )
        .environment(\.resultInspector, attemptSink)
        let (attemptWindow, _) = HostedViewInspector.host(attemptRoot)
        defer { attemptWindow.isHidden = true }

        do {
            _ = try await imageLoader.loadImage(from: "/api/v1/me/avatar", authenticated: true)
            XCTFail("Expected HTTP 410 error from /api/v1/me/avatar")
        } catch ImageLoaderError.httpStatus(410) {
            // expected
        }
        let attemptRequired = await HostedViewInspector.waitUntil {
            attemptController.state == .required
        }
        XCTAssertTrue(attemptRequired, "Authenticated ImageLoader 410 must set AppUpdateController.state == .required")
        HostedViewInspector.settle(window: attemptWindow)
        XCTAssertEqual(attemptController.visibleState, .none, "Active attempt must not be interrupted by ImageLoader 410")
        XCTAssertNil(attemptSink.nodes["appUpdate.required.title"])

        attemptRouter.closeAttempt()
        HostedViewInspector.settle(window: attemptWindow)
        XCTAssertNotNil(
            attemptSink.nodes["appUpdate.required.title"],
            "Leaving active attempt after ImageLoader 410 must show UpdateRequiredView immediately"
        )
    }
}
