import Foundation
import HTTPTypes
import SwiftUI
import UIKit
import XCTest
@testable import Thi360

@MainActor
final class ResumeFlowTests: XCTestCase {
    func testInboundLinkDoesNotEscapeRequiredUpdateResumeFlow() async {
        let router = AppRouter(initialDestination: .myExams)
        await router.inboundLinkRouter.notifySessionStateChanged(.active)

        var dispatchedNotifications: [String] = []
        router.inboundLinkRouter.registerNotificationTapHandler { tap in
            dispatchedNotifications.append(tap.notificationId ?? "")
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

    func testZeroOneManyAndNetworkErrorFlows() async {
        let controller = ResumeFlowController()

        controller.open(sessionState: .active, accountKey: "acc-1", locale: .vi, fetchExams: { [] })
        let reachedEmpty = await HostedViewInspector.waitUntil { controller.listState == .empty }
        XCTAssertTrue(reachedEmpty)
        XCTAssertEqual(controller.step, .list)

        let singleCard = Self.makeExamCard(
            code: "HSA-01",
            name: "Đề HSA số 1",
            activeAttemptId: "att-single-1",
            activeAttemptState: "IN_PROGRESS"
        )
        controller.open(sessionState: .active, accountKey: "acc-1", locale: .vi, fetchExams: { [singleCard] })
        let enteredPlayer = await HostedViewInspector.waitUntil { controller.step == .player(attemptId: "att-single-1") }
        XCTAssertTrue(enteredPlayer)

        let cardA = Self.makeExamCard(
            code: "HSA-01",
            name: "Đề HSA số 1",
            activeAttemptId: "11111111-1111-1111-1111-111111111111",
            activeAttemptState: "IN_PROGRESS"
        )
        let cardB = Self.makeExamCard(
            code: "TSA-02",
            name: "Đề TSA số 2",
            activeAttemptId: "22222222-2222-2222-2222-222222222222",
            activeAttemptState: "STARTING"
        )
        let cardNoAttempt = Self.makeExamCard(
            code: "VACT-03",
            name: "Đề chưa làm",
            activeAttemptId: nil,
            activeAttemptState: nil
        )
        controller.open(
            sessionState: .active,
            accountKey: "acc-1",
            locale: .vi,
            fetchExams: { [cardA, cardB, cardNoAttempt] }
        )
        let loadedMany = await HostedViewInspector.waitUntil {
            if case let .loaded(items) = controller.listState {
                return items.count == 2
            }
            return false
        }
        XCTAssertTrue(loadedMany)
        XCTAssertEqual(controller.step, .list)
        if case let .loaded(items) = controller.listState {
            XCTAssertFalse(items[0].isStarting)
            XCTAssertTrue(items[1].isStarting)
            XCTAssertEqual(items[0].subtitle, "HSA-01 · ĐGNL HSA")
        }

        let shouldFail = LockedBox(true)
        controller.open(sessionState: .active, accountKey: "acc-1", locale: .vi) {
            if shouldFail.snapshot() {
                throw URLError(.notConnectedToInternet)
            }
            return [cardA, cardB]
        }
        let reachedError = await HostedViewInspector.waitUntil { controller.listState == .error }
        XCTAssertTrue(reachedError)
        XCTAssertNotEqual(controller.listState, .empty)

        shouldFail.set(false)
        controller.retryLoad(accountKey: "acc-1", locale: .vi) {
            [cardA, cardB]
        }
        let recovered = await HostedViewInspector.waitUntil {
            if case let .loaded(items) = controller.listState {
                return items.count == 2
            }
            return false
        }
        XCTAssertTrue(recovered)
    }

    func testAuthStepsHideForgotPasswordAndRegisterCancelReturnsToRequiredAndAccountSwitchReloads() async throws {
        let suite = "vn.unicom.thi360.tests.appupdate.resumeAuth.\(UUID().uuidString)"
        let defaults = UserDefaults(suiteName: suite)!
        defer { defaults.removePersistentDomain(forName: suite) }

        let preferences = AppPreferences(userDefaults: defaults)
        let tokenStore = InMemoryTokenStore(initialTokens: nil)
        let apiClient = MobileAPIClient(
            serverURL: URL(string: "https://api.thi360.test")!,
            tokenStore: tokenStore,
            transport: ContractFakeTransport(),
            localeProvider: { .vi }
        )
        let sessionStore = SessionStore(
            tokenStore: tokenStore,
            apiClient: apiClient,
            initialStateOverride: .signedOut(reason: .none),
            skipsLaunchValidation: true
        )
        let controller = AppUpdateController(
            gateway: StubAppVersionPolicyGateway(
                policy: AppVersionPolicy(minimumBuild: 202612150000, recommendedBuild: 202612150100)
            ),
            buildInfo: AppUpdateBuildInfo(buildNumber: 202612141332, isDebugBuild: false),
            snoozeStore: InMemoryAppUpdateSnoozeStore()
        )
        controller.onApiErrorCode("APP_UPDATE_REQUIRED")

        let router = AppRouter(initialDestination: .myExams)
        let sink = ResultInspectionSink()

        let cardAccA = Self.makeExamCard(
            code: "ACC-A-01",
            name: "Đề của tài khoản A",
            activeAttemptId: "att-acc-a",
            activeAttemptState: "IN_PROGRESS"
        )
        let cardAccB = Self.makeExamCard(
            code: "ACC-B-01",
            name: "Đề của tài khoản B",
            activeAttemptId: "att-acc-b",
            activeAttemptState: "IN_PROGRESS"
        )

        let rootView = AppRootView(
            router: router,
            preferences: preferences,
            sessionStore: sessionStore,
            appUpdateController: controller,
            resumeExamsFetcher: {
                let accountId = await MainActor.run { sessionStore.currentAccountId }
                return accountId == "acc-b" ? [cardAccB] : [cardAccA]
            }
        )
        .environment(\.resultInspector, sink)

        let (window, hosting) = HostedViewInspector.host(rootView)
        defer { window.isHidden = true }

        XCTAssertTrue(sink.performAction(for: "appUpdate.required.resumeButton"))
        HostedViewInspector.settle(window: window)
        XCTAssertNotNil(sink.nodes["appUpdate.resume.loginHeading"])
        XCTAssertNotNil(sink.nodes["appUpdate.resume.authCancelButton"])
        let renderedStrings = HostedViewInspector.allStrings(in: hosting.view, window: window)
        XCTAssertFalse(renderedStrings.contains(AuthStrings.text("auth.login.forgotLink", locale: .vi)))
        XCTAssertFalse(renderedStrings.contains(AuthStrings.text("auth.login.registerLink", locale: .vi)))

        XCTAssertTrue(sink.performAction(for: "appUpdate.resume.authCancelButton"))
        HostedViewInspector.settle(window: window)
        XCTAssertFalse(router.resumeFlowController.isOpen)
        XCTAssertNotNil(sink.nodes["appUpdate.required.title"])

        let flow = router.resumeFlowController
        flow.open(sessionState: .signedOut(reason: .none), accountKey: nil, locale: .vi, fetchExams: { [cardAccA] })
        flow.handleSessionChange(
            state: .active,
            accountKey: "acc-a",
            locale: .vi,
            fetchExams: { [cardAccA] },
            releaseAttempt: { _ in }
        )
        let enteredA = await HostedViewInspector.waitUntil { flow.activeAttemptId == "att-acc-a" }
        XCTAssertTrue(enteredA)

        var releasedIds: [String] = []
        flow.handleSessionChange(
            state: .active,
            accountKey: "acc-b",
            locale: .vi,
            fetchExams: { [cardAccB] },
            releaseAttempt: { releasedIds.append($0) }
        )
        let enteredB = await HostedViewInspector.waitUntil { flow.activeAttemptId == "att-acc-b" }
        XCTAssertTrue(enteredB)
        XCTAssertEqual(releasedIds, ["att-acc-a"])
    }

    func testLockedAndUnlockedInResumePlayerKeepsAttemptOfflineWithoutRefetchingExams() async {
        let flow = ResumeFlowController()
        let fetchCalls = LockedBox(0)
        let card = Self.makeExamCard(
            code: "OFF-01",
            name: "Đề ngoại tuyến",
            activeAttemptId: "att-offline-1",
            activeAttemptState: "IN_PROGRESS"
        )
        flow.open(sessionState: .active, accountKey: "acc-1", locale: .vi) {
            fetchCalls.modify { $0 += 1 }
            return [card]
        }
        let entered = await HostedViewInspector.waitUntil { flow.activeAttemptId == "att-offline-1" }
        XCTAssertTrue(entered)
        XCTAssertEqual(fetchCalls.snapshot(), 1)

        flow.handleSessionChange(
            state: .locked,
            accountKey: "acc-1",
            locale: .vi,
            fetchExams: {
                fetchCalls.modify { $0 += 1 }
                throw URLError(.notConnectedToInternet)
            },
            releaseAttempt: { XCTFail("Must not release active attempt on biometric lock: \($0)") }
        )
        XCTAssertEqual(flow.activeAttemptId, "att-offline-1")

        flow.handleSessionChange(
            state: .active,
            accountKey: "acc-1",
            locale: .vi,
            fetchExams: {
                fetchCalls.modify { $0 += 1 }
                throw URLError(.notConnectedToInternet)
            },
            releaseAttempt: { XCTFail("Must not release active attempt on same-account unlock: \($0)") }
        )
        XCTAssertEqual(flow.activeAttemptId, "att-offline-1")
        XCTAssertEqual(fetchCalls.snapshot(), 1)
    }

    func testResumeOnlyPrepareAPINeverSendsPostCreateAttemptAndReportsAbortedStartingAttempt() async throws {
        let transport = ContractFakeTransport()
        try transport.registerFixture(
            method: .get,
            path: "/api/v1/me/attempts/att-starting-1",
            relativeFixturePath: "api/attempts-detail-200-aborted.json"
        )

        let apiClient = MobileAPIClient(
            serverURL: URL(string: "https://api.thi360.test")!,
            tokenStore: InMemoryTokenStore(initialTokens: AccountTestFactory.sampleTokens()),
            transport: transport,
            localeProvider: { .vi }
        )
        var closedNotified = false
        let resumePrepareAPI = ResumeOnlyPrepareAPI(
            delegate: PrepareAPI(apiClient: apiClient),
            onAttemptAlreadyClosed: { closedNotified = true }
        )

        do {
            _ = try await resumePrepareAPI.prepare(entitlementId: "ent-1")
            XCTFail("ResumeOnlyPrepareAPI.prepare must throw")
        } catch let error as MobileApiError {
            XCTAssertEqual(error.statusCode, 403)
        }

        do {
            _ = try await resumePrepareAPI.startAttempt(
                entitlementId: "ent-1",
                preparationToken: "tok",
                idempotencyKey: "idem-1"
            )
            XCTFail("ResumeOnlyPrepareAPI.startAttempt must throw")
        } catch let error as MobileApiError {
            XCTAssertEqual(error.statusCode, 403)
        }

        let postCreateRequests = transport.recordedRequests.filter {
            $0.method == .post && $0.path.contains("/api/v1/me/attempts")
        }
        XCTAssertTrue(postCreateRequests.isEmpty, "Resume flow must never send POST /api/v1/me/attempts")

        let poll = try await resumePrepareAPI.getAttemptState(attemptId: "att-starting-1")
        if case .aborted = poll.state {
            XCTAssertTrue(closedNotified)
        } else {
            XCTFail("Expected aborted state")
        }
    }

    func testAlreadyClosedElsewhereShowsNoticeAndRefreshesWhileSubmittedHerePreservesSawInProgress() async {
        let flow = ResumeFlowController()
        let card1 = Self.makeExamCard(
            code: "HSA-01",
            name: "Đề 1",
            activeAttemptId: "att-1",
            activeAttemptState: "IN_PROGRESS"
        )
        let card2 = Self.makeExamCard(
            code: "TSA-02",
            name: "Đề 2",
            activeAttemptId: "att-2",
            activeAttemptState: "IN_PROGRESS"
        )

        flow.open(sessionState: .active, accountKey: "acc-1", locale: .vi, fetchExams: { [card1, card2] })
        let loaded = await HostedViewInspector.waitUntil {
            if case .loaded = flow.listState { return true }
            return false
        }
        XCTAssertTrue(loaded)

        flow.selectAttempt("att-1", accountKey: "acc-1")
        XCTAssertFalse(flow.sawInProgressForActiveAttempt)

        var released: [String] = []
        flow.handleAttemptAlreadyClosed(
            attemptId: "att-1",
            accountKey: "acc-1",
            locale: .vi,
            fetchExams: { [card2] },
            releaseAttempt: { released.append($0) }
        )
        let refreshed = await HostedViewInspector.waitUntil {
            if case let .loaded(items) = flow.listState {
                return items.count == 1 && items[0].attemptId == "att-2"
            }
            return false
        }
        XCTAssertTrue(refreshed)
        XCTAssertEqual(released, ["att-1"])
        XCTAssertEqual(flow.step, .list)
        XCTAssertTrue(flow.showClosedNotice, "Closed notice must display after an attempt closes elsewhere")

        flow.selectAttempt("att-2", accountKey: "acc-1")
        flow.markActiveAttemptSawInProgress("att-2")
        XCTAssertTrue(flow.sawInProgressForActiveAttempt)
        XCTAssertEqual(flow.step, .player(attemptId: "att-2"))
    }

    func testRealLoginAndLockReauthWithDelayedMeKeepAttemptAndNeverUseAnonymousStore() async throws {
        let suite = "vn.unicom.thi360.tests.appupdate.r12.\(UUID().uuidString)"
        let defaults = UserDefaults(suiteName: suite)!
        defer { defaults.removePersistentDomain(forName: suite) }

        let dir = FileManager.default.temporaryDirectory
            .appendingPathComponent("thi360-v6-r12-\(UUID().uuidString)", isDirectory: true)
        defer { try? FileManager.default.removeItem(at: dir) }

        let accountAId = "019320a0-0000-7000-8000-00000000000a"
        let accountBId = "019320a0-0000-7000-8000-00000000000b"
        let attemptAId = "att-r12-a-\(UUID().uuidString.lowercased())"
        let attemptBId = "att-r12-b-\(UUID().uuidString.lowercased())"
        defer {
            PlayerRuntime.shared.release(attemptId: attemptAId)
            PlayerRuntime.shared.release(attemptId: attemptBId)
        }

        let loginAData = Data("""
        {
          "accessToken": "accA-access",
          "refreshToken": "accA-refresh",
          "accessExpiresIn": 300,
          "refreshExpiresIn": 604800,
          "mustChangePassword": false
        }
        """.utf8)
        let loginBData = Data("""
        {
          "accessToken": "accB-access",
          "refreshToken": "accB-refresh",
          "accessExpiresIn": 300,
          "refreshExpiresIn": 604800,
          "mustChangePassword": false
        }
        """.utf8)
        let meAData = Data("""
        {
          "id": "\(accountAId)",
          "username": "student.a",
          "fullName": "Học viên A",
          "realm": "APP",
          "access": "EXAM",
          "permissions": [],
          "homeUrl": "http://localhost:3000/home",
          "avatarUrl": null
        }
        """.utf8)
        let meBData = Data("""
        {
          "id": "\(accountBId)",
          "username": "student.b",
          "fullName": "Học viên B",
          "realm": "APP",
          "access": "EXAM",
          "permissions": [],
          "homeUrl": "http://localhost:3000/home",
          "avatarUrl": null
        }
        """.utf8)

        let examsAData = try Self.makeMyExamsJSON(
            code: "HSA-A1",
            name: "Đề của tài khoản A",
            activeAttemptId: attemptAId,
            activeAttemptState: "IN_PROGRESS"
        )
        let examsBData = try Self.makeMyExamsJSON(
            code: "HSA-B1",
            name: "Đề của tài khoản B",
            activeAttemptId: attemptBId,
            activeAttemptState: "IN_PROGRESS"
        )
        let stateAData = try Self.makeAttemptStateJSON(attemptId: attemptAId, variant: "in-progress-shared")
        let stateBData = try Self.makeAttemptStateJSON(attemptId: attemptBId, variant: "in-progress-shared")
        let claimData = try AttemptFixtureCatalog.loadData(operationId: Operations.claimSession.id, status: 200)

        let meAGate = AppUpdateAsyncGate()
        let meBGate = AppUpdateAsyncGate()
        let transport = ContractFakeTransport()
        transport.enqueue(method: .post, path: "/api/v1/auth/mobile/login", handlers: [
            { _ in ContractFakeTransport.jsonResponse(statusCode: 200, data: loginAData) },
            { _ in ContractFakeTransport.jsonResponse(statusCode: 200, data: loginBData) }
        ])
        transport.enqueue(method: .get, path: "/api/v1/me", handlers: [
            { _ in
                await meAGate.enterAndWait()
                return ContractFakeTransport.jsonResponse(
                    statusCode: 200,
                    data: meAData,
                    headers: ["Thi360-Principal": "principal-A"]
                )
            },
            { _ in
                await meBGate.enterAndWait()
                return ContractFakeTransport.jsonResponse(
                    statusCode: 200,
                    data: meBData,
                    headers: ["Thi360-Principal": "principal-B"]
                )
            }
        ])
        transport.register(method: .get, path: "/api/v1/me/exams") { req in
            if req.header(.authorization) == "Bearer accB-access" {
                return ContractFakeTransport.jsonResponse(
                    statusCode: 200,
                    data: examsBData,
                    headers: ["Thi360-Principal": "principal-B"]
                )
            }
            return ContractFakeTransport.jsonResponse(
                statusCode: 200,
                data: examsAData,
                headers: ["Thi360-Principal": "principal-A"]
            )
        }
        transport.registerJSON(method: .get, path: "/api/v1/me/attempts/\(attemptAId)", statusCode: 200, data: stateAData)
        transport.registerJSON(method: .post, path: "/api/v1/me/attempts/\(attemptAId)/session", statusCode: 200, data: claimData)
        transport.registerJSON(method: .get, path: "/api/v1/me/attempts/\(attemptBId)", statusCode: 200, data: stateBData)
        transport.registerJSON(method: .post, path: "/api/v1/me/attempts/\(attemptBId)/session", statusCode: 200, data: claimData)
        transport.registerEmpty(method: .post, path: "/api/v1/auth/mobile/logout", statusCode: 204)

        let preferences = AppPreferences(userDefaults: defaults)
        let storeProvider = AccountScopedStoreProvider(rootDirectoryURL: dir)
        let tokenStore = InMemoryTokenStore(initialTokens: nil)
        let apiClient = MobileAPIClient(
            serverURL: URL(string: "https://api.thi360.test")!,
            tokenStore: tokenStore,
            transport: transport,
            localeProvider: { .vi }
        )
        let sessionStore = SessionStore(
            tokenStore: tokenStore,
            apiClient: apiClient,
            storeProvider: storeProvider,
            initialStateOverride: .signedOut(reason: .expired),
            skipsLaunchValidation: true
        )
        let controller = AppUpdateController(
            gateway: StubAppVersionPolicyGateway(
                policy: AppVersionPolicy(minimumBuild: 202612150000, recommendedBuild: 202612150100)
            ),
            buildInfo: AppUpdateBuildInfo(buildNumber: 202612141332, isDebugBuild: false),
            snoozeStore: InMemoryAppUpdateSnoozeStore()
        )
        controller.onApiErrorCode("APP_UPDATE_REQUIRED")

        let router = AppRouter(initialDestination: .myExams)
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

        XCTAssertTrue(sink.performAction(for: "appUpdate.required.resumeButton"))
        HostedViewInspector.settle(window: window)

        let loginTask = Task {
            try await sessionStore.login(identifier: "student.a", password: "Password123!")
        }
        await meAGate.waitUntilEntered()
        HostedViewInspector.settle(window: window, seconds: 0.1)

        XCTAssertNotEqual(
            sessionStore.state,
            .active,
            "SessionStore.login must resolve accountId before transitioning to .active"
        )
        XCTAssertNil(
            PlayerRuntime.shared.engineRegistry.existingEngine(for: attemptAId),
            "AttemptEngine must not be created under anonymous before /api/v1/me finishes"
        )

        await meAGate.release()
        try await loginTask.value
        HostedViewInspector.settle(window: window, seconds: 0.15)

        let enteredA = await HostedViewInspector.waitUntil {
            router.resumeFlowController.activeAttemptId == attemptAId
                && PlayerRuntime.shared.engineRegistry.existingEngine(for: attemptAId) != nil
        }
        XCTAssertTrue(enteredA)
        HostedViewInspector.settle(window: window, seconds: 0.15)

        XCTAssertEqual(sessionStore.currentAccountId, accountAId)
        XCTAssertEqual(
            router.resumeFlowController.activeAttemptId,
            attemptAId,
            "Learner must stay in account A's attempt and not be kicked back to list"
        )
        let engineA = try XCTUnwrap(PlayerRuntime.shared.engineRegistry.existingEngine(for: attemptAId))
        XCTAssertEqual(engineA.accountId, accountAId, "AttemptEngine must belong to real accountId, never anonymous")
        XCTAssertFalse(storeProvider.accountDirectoryExists(for: "anonymous"))

        // Lock and switch to Account B via reauthenticateFromLock with delayed /api/v1/me.
        sessionStore.lockSession()
        HostedViewInspector.settle(window: window)

        let reauthTask = Task {
            try await sessionStore.reauthenticateFromLock(identifier: "student.b", password: "Password123!")
        }
        await meBGate.waitUntilEntered()
        HostedViewInspector.settle(window: window, seconds: 0.1)
        XCTAssertEqual(
            sessionStore.state,
            .locked,
            "reauthenticateFromLock must resolve accountId before transitioning to .active"
        )

        await meBGate.release()
        try await reauthTask.value
        HostedViewInspector.settle(window: window, seconds: 0.15)

        let enteredB = await HostedViewInspector.waitUntil {
            router.resumeFlowController.activeAttemptId == attemptBId
                && PlayerRuntime.shared.engineRegistry.existingEngine(for: attemptBId) != nil
        }
        XCTAssertTrue(enteredB)
        HostedViewInspector.settle(window: window, seconds: 0.15)

        XCTAssertEqual(sessionStore.currentAccountId, accountBId)
        XCTAssertNil(
            PlayerRuntime.shared.engineRegistry.existingEngine(for: attemptAId),
            "Account A's engine must be released when switching to Account B"
        )
        let engineB = try XCTUnwrap(PlayerRuntime.shared.engineRegistry.existingEngine(for: attemptBId))
        XCTAssertEqual(engineB.accountId, accountBId, "Account B's AttemptEngine must belong to real accountBId")
        XCTAssertFalse(storeProvider.accountDirectoryExists(for: "anonymous"))
    }

    func testInFlightPushNotificationTapDoesNotRequeueOrLeakFailureWhenRequiredUpdateActivates() async {
        let suite = "vn.unicom.thi360.tests.appupdate.r15.\(UUID().uuidString)"
        let defaults = UserDefaults(suiteName: suite)!
        defer { defaults.removePersistentDomain(forName: suite) }

        let router = AppRouter(initialDestination: .myExams)
        router.inboundLinkRouter.setBlockedByRequiredUpdate(true)

        let tap = PendingNotificationTap(notificationId: "notif-requeue-r15")!
        router.inboundLinkRouter.requeueNotificationTapIfEmpty(tap)
        XCTAssertFalse(
            router.inboundLinkRouter.hasPendingNotificationTap,
            "requeueNotificationTapIfEmpty must ignore taps while blocked by required update"
        )

        let preferences = AppPreferences(userDefaults: defaults)
        let transport = ContractFakeTransport()
        transport.registerNetworkError(
            method: .get,
            path: "/api/v1/me/notifications/notif-fail-r15",
            code: .notConnectedToInternet
        )
        let tokenStore = InMemoryTokenStore(
            initialTokens: AccountTestFactory.sampleTokens(username: "student.r15", accountId: "acc-r15")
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
            initialStateOverride: .active,
            skipsLaunchValidation: true
        )
        let repo = NotificationsRepository(api: OpenAPINotificationsAPI(apiClient: apiClient))
        let tapCoordinator = PushNotificationTapCoordinator(
            repositoryProvider: { repo },
            bellModelProvider: { nil },
            onOpenAttemptResult: { _ in },
            onOpenAnnouncementDetail: { _ in },
            onOpenUnavailableNotificationsList: {}
        )
        tapCoordinator.notifySessionChanged(
            state: .active,
            sessionId: sessionStore.currentPushSessionContext?.sessionId
        )

        let failingTap = PendingNotificationTap(notificationId: "notif-fail-r15")!
        let resolveTask = tapCoordinator.resolveTap(failingTap)
        await resolveTask?.value
        XCTAssertNotNil(tapCoordinator.loadFailure, "Precondition: failing tap should record loadFailure")

        let controller = AppUpdateController(
            gateway: StubAppVersionPolicyGateway(policy: .unconfigured),
            buildInfo: AppUpdateBuildInfo(buildNumber: 202612141332, isDebugBuild: false),
            snoozeStore: InMemoryAppUpdateSnoozeStore()
        )
        let rootView = AppRootView(
            router: router,
            preferences: preferences,
            sessionStore: sessionStore,
            pushTapCoordinator: tapCoordinator,
            appUpdateController: controller
        )
        let (window, _) = HostedViewInspector.host(rootView)
        defer { window.isHidden = true }

        controller.onApiErrorCode("APP_UPDATE_REQUIRED")
        HostedViewInspector.settle(window: window, seconds: 0.1)

        XCTAssertNil(
            tapCoordinator.loadFailure,
            "Entering required update flow must dismiss pushTapCoordinator.loadFailure so it never resurfaces"
        )
    }

    func testNormalLoginOutsideUpdateFlowResolvesAccountIdBeforeActiveAndNeverUsesAnonymousStore() async throws {
        let dir = FileManager.default.temporaryDirectory
            .appendingPathComponent("thi360-v6-r12-normal-\(UUID().uuidString)", isDirectory: true)
        defer { try? FileManager.default.removeItem(at: dir) }

        let accountId = "019320a0-0000-7000-8000-000000000099"
        let attemptId = "att-r12-normal-\(UUID().uuidString.lowercased())"
        defer { PlayerRuntime.shared.release(attemptId: attemptId) }

        let loginData = Data("""
        {
          "accessToken": "normal-access",
          "refreshToken": "normal-refresh",
          "accessExpiresIn": 300,
          "refreshExpiresIn": 604800,
          "mustChangePassword": false
        }
        """.utf8)
        let meData = Data("""
        {
          "id": "\(accountId)",
          "username": "student.normal",
          "fullName": "Học viên Thường",
          "realm": "APP",
          "access": "EXAM",
          "permissions": [],
          "homeUrl": "http://localhost:3000/home",
          "avatarUrl": null
        }
        """.utf8)

        let meGate = AppUpdateAsyncGate()
        let transport = ContractFakeTransport()
        transport.registerJSON(method: .post, path: "/api/v1/auth/mobile/login", statusCode: 200, data: loginData)
        transport.register(method: .get, path: "/api/v1/me") { _ in
            await meGate.enterAndWait()
            return ContractFakeTransport.jsonResponse(
                statusCode: 200,
                data: meData,
                headers: ["Thi360-Principal": "principal-normal"]
            )
        }
        let stateData = try Self.makeAttemptStateJSON(attemptId: attemptId, variant: "in-progress-shared")
        let claimData = try AttemptFixtureCatalog.loadData(operationId: Operations.claimSession.id, status: 200)
        transport.registerJSON(method: .get, path: "/api/v1/me/attempts/\(attemptId)", statusCode: 200, data: stateData)
        transport.registerJSON(method: .post, path: "/api/v1/me/attempts/\(attemptId)/session", statusCode: 200, data: claimData)

        let storeProvider = AccountScopedStoreProvider(rootDirectoryURL: dir)
        let tokenStore = InMemoryTokenStore(initialTokens: nil)
        let apiClient = MobileAPIClient(
            serverURL: URL(string: "https://api.thi360.test")!,
            tokenStore: tokenStore,
            transport: transport,
            localeProvider: { .vi }
        )
        let sessionStore = SessionStore(
            tokenStore: tokenStore,
            apiClient: apiClient,
            storeProvider: storeProvider,
            initialStateOverride: .signedOut(reason: .none),
            skipsLaunchValidation: true
        )

        let loginTask = Task {
            try await sessionStore.login(identifier: "student.normal", password: "Password123!")
        }
        await meGate.waitUntilEntered()
        XCTAssertEqual(
            sessionStore.state,
            .signedOut(reason: .none),
            "Normal login must not expose .active while /api/v1/me is still resolving accountId"
        )

        await meGate.release()
        try await loginTask.value

        XCTAssertEqual(sessionStore.state, .active)
        XCTAssertEqual(sessionStore.currentAccountId, accountId)

        let engine = PlayerRuntime.shared.engine(
            for: attemptId,
            sessionStore: sessionStore,
            connectivity: nil
        )
        XCTAssertEqual(engine.accountId, accountId, "Normal login AttemptEngine must use real accountId, never anonymous")
        XCTAssertFalse(storeProvider.accountDirectoryExists(for: "anonymous"))
    }

    func testResumeFlowThroughAppRootViewCoversAutoLinkBlockingLockedMustChangeAbortedClosedAndRotation() async throws {
        let suite = "vn.unicom.thi360.tests.appupdate.r14.\(UUID().uuidString)"
        let defaults = UserDefaults(suiteName: suite)!
        defer { defaults.removePersistentDomain(forName: suite) }

        let dir = FileManager.default.temporaryDirectory
            .appendingPathComponent("thi360-v6-r14-\(UUID().uuidString)", isDirectory: true)
        defer { try? FileManager.default.removeItem(at: dir) }

        let accountId = "019320a0-0000-7000-8000-000000000044"
        let startingAttemptId = "att-r14-starting-\(UUID().uuidString.lowercased())"
        let closedElsewhereAttemptId = "att-r14-closed-\(UUID().uuidString.lowercased())"
        let localSubmitAttemptId = "att-r14-submit-\(UUID().uuidString.lowercased())"
        defer {
            PlayerRuntime.shared.release(attemptId: startingAttemptId)
            PlayerRuntime.shared.release(attemptId: closedElsewhereAttemptId)
            PlayerRuntime.shared.release(attemptId: localSubmitAttemptId)
        }

        let transport = ContractFakeTransport()
        let meData = Data("""
        {
          "id": "\(accountId)",
          "username": "student.r14",
          "fullName": "Học viên R14",
          "realm": "APP",
          "access": "EXAM",
          "permissions": [],
          "homeUrl": "http://localhost:3000/home",
          "avatarUrl": null
        }
        """.utf8)
        let refreshData = try ContractFixtureLoader.loadAuthFixture("refresh-200.json")
        let notifGate = AppUpdateAsyncGate()
        let notifData = try ContractFixtureLoader.loadApiFixture("me-notifications-get-200-system.json")
        transport.registerJSON(
            method: .get,
            path: "/api/v1/me",
            statusCode: 200,
            data: meData,
            headers: ["Thi360-Principal": "principal-r14"]
        )
        transport.registerJSON(method: .post, path: "/api/v1/auth/mobile/refresh", statusCode: 200, data: refreshData)
        transport.register(method: .get, path: "/api/v1/me/notifications/notif-inflight-r15") { _ in
            await notifGate.enterAndWait()
            return ContractFakeTransport.jsonResponse(statusCode: 200, data: notifData)
        }
        transport.registerEmpty(method: .post, path: "/api/v1/me/notifications/notif-inflight-r15/read", statusCode: 204)

        let startingData = try Self.makeAttemptStateJSON(attemptId: startingAttemptId, variant: "starting")
        let abortedData = try Self.makeAttemptStateJSON(attemptId: startingAttemptId, variant: "aborted")
        transport.enqueue(method: .get, path: "/api/v1/me/attempts/\(startingAttemptId)", handlers: [
            { _ in ContractFakeTransport.jsonResponse(statusCode: 200, data: startingData) },
            { _ in ContractFakeTransport.jsonResponse(statusCode: 200, data: abortedData) }
        ])

        let closedElsewhereData = try Self.makeAttemptStateJSON(attemptId: closedElsewhereAttemptId, variant: "closed-submitted")
        transport.registerJSON(
            method: .get,
            path: "/api/v1/me/attempts/\(closedElsewhereAttemptId)",
            statusCode: 200,
            data: closedElsewhereData
        )

        let inProgressSubmitData = try Self.makeAttemptStateJSON(attemptId: localSubmitAttemptId, variant: "in-progress-shared")
        let claimData = try AttemptFixtureCatalog.loadData(operationId: Operations.claimSession.id, status: 200)
        let submitData = try AttemptFixtureCatalog.loadData(operationId: Operations.submit.id, status: 200)
        let closedSubmitData = try Self.makeAttemptStateJSON(attemptId: localSubmitAttemptId, variant: "closed-submitted")
        let submittedFlag = LockedBox<Bool>(false)
        transport.register(method: .get, path: "/api/v1/me/attempts/\(localSubmitAttemptId)") { _ in
            let data = submittedFlag.snapshot() ? closedSubmitData : inProgressSubmitData
            return ContractFakeTransport.jsonResponse(statusCode: 200, data: data)
        }
        transport.registerJSON(
            method: .post,
            path: "/api/v1/me/attempts/\(localSubmitAttemptId)/session",
            statusCode: 200,
            data: claimData
        )
        transport.register(method: .post, path: "/api/v1/me/attempts/\(localSubmitAttemptId)/submit") { _ in
            submittedFlag.set(true)
            return ContractFakeTransport.jsonResponse(statusCode: 200, data: submitData)
        }

        let examsListPayload = try MyExamsTestFixtures.makeMyExamsPayload(items: [
            try MyExamsTestFixtures.cloneMyExamCardJSON(templateState: "IN_PROGRESS") { card in
                card["entitlementId"] = "ent-start"
                card["code"] = "HSA-START"
                card["name"] = "Đề đang tạo"
                card["state"] = "IN_PROGRESS"
                card["activeAttemptId"] = startingAttemptId
                card["activeAttemptState"] = "STARTING"
                card["actions"] = ["CONTINUE"]
            },
            try MyExamsTestFixtures.cloneMyExamCardJSON(templateState: "IN_PROGRESS") { card in
                card["entitlementId"] = "ent-closed"
                card["code"] = "HSA-CLOSED"
                card["name"] = "Đề đã đóng nơi khác"
                card["state"] = "IN_PROGRESS"
                card["activeAttemptId"] = closedElsewhereAttemptId
                card["activeAttemptState"] = "IN_PROGRESS"
                card["actions"] = ["CONTINUE"]
            },
            try MyExamsTestFixtures.cloneMyExamCardJSON(templateState: "IN_PROGRESS") { card in
                card["entitlementId"] = "ent-submit"
                card["code"] = "HSA-SUBMIT"
                card["name"] = "Đề nộp tại máy"
                card["state"] = "IN_PROGRESS"
                card["activeAttemptId"] = localSubmitAttemptId
                card["activeAttemptState"] = "IN_PROGRESS"
                card["actions"] = ["CONTINUE"]
            }
        ])
        transport.registerJSON(method: .get, path: "/api/v1/me/exams", statusCode: 200, data: examsListPayload)

        let tokenStore = InMemoryTokenStore(
            initialTokens: AccountTestFactory.sampleTokens(username: "student.r14", accountId: accountId)
        )
        let apiClient = MobileAPIClient(
            serverURL: URL(string: "https://api.thi360.test")!,
            tokenStore: tokenStore,
            transport: transport,
            localeProvider: { .vi }
        )
        let biometricAuth = FakeBiometricAuthenticator(
            capability: .touchIDAvailable,
            enableResults: [.succeeded]
        )
        let secretStore = InMemoryBiometricSecretStore()
        let biometricManager = BiometricManager(
            authenticator: biometricAuth,
            secretStore: secretStore,
            enrollmentStore: InMemoryBiometricEnrollmentStore(),
            promptMemoryStore: InMemoryPromptMemoryStore()
        )
        let enableResult = await biometricManager.enable(refreshToken: "fixture-refresh-token", reason: "test")
        XCTAssertEqual(enableResult, .succeeded)
        let sessionStore = SessionStore(
            tokenStore: tokenStore,
            apiClient: apiClient,
            biometricManager: biometricManager,
            storeProvider: AccountScopedStoreProvider(rootDirectoryURL: dir),
            initialStateOverride: .active,
            skipsLaunchValidation: true
        )

        let router = AppRouter(initialDestination: .myExams)
        let tapCoordinator = Thi360App.makePushTapCoordinator(router: router, sessionStore: sessionStore)
        tapCoordinator.notifySessionChanged(
            state: .active,
            sessionId: sessionStore.currentPushSessionContext?.sessionId
        )

        let controller = AppUpdateController(
            gateway: StubAppVersionPolicyGateway(policy: .unconfigured),
            buildInfo: AppUpdateBuildInfo(buildNumber: 202612141332, isDebugBuild: false),
            snoozeStore: InMemoryAppUpdateSnoozeStore()
        )
        let preferences = AppPreferences(userDefaults: defaults)
        let sink = ResultInspectionSink()
        let rootView = AppRootView(
            router: router,
            preferences: preferences,
            sessionStore: sessionStore,
            biometricManager: biometricManager,
            pushTapCoordinator: tapCoordinator,
            appUpdateController: controller
        )
        .environment(\.resultInspector, sink)
        .environment(\.scenePhase, .active)

        let (window, hosting) = HostedViewInspector.host(rootView)
        defer { window.isHidden = true }

        // (a) Start an in-flight push notification tap, then activate required update -> AppRootView auto-sets
        // isBlockedByRequiredUpdate(true) and Thi360App callbacks ignore completion + inbound links are blocked.
        let inFlightTap = PendingNotificationTap(notificationId: "notif-inflight-r15")!
        let inFlightTask = tapCoordinator.resolveTap(inFlightTap)
        await notifGate.waitUntilEntered()

        controller.onApiErrorCode("APP_UPDATE_REQUIRED")
        HostedViewInspector.settle(window: window, seconds: 0.1)
        XCTAssertTrue(
            router.inboundLinkRouter.isBlockedByRequiredUpdate,
            "AppRootView must automatically enable inboundLinkRouter.isBlockedByRequiredUpdate on required update"
        )

        await notifGate.release()
        await inFlightTask?.value
        HostedViewInspector.settle(window: window)
        XCTAssertTrue(
            router.paths.values.allSatisfy(\.isEmpty),
            "In-flight push notification tap finishing after UpdateRequired must not mutate router.paths"
        )
        XCTAssertFalse(router.notificationsUnavailableBanner)

        let env = AppEnvironment(
            kind: .dev,
            apiBaseURL: URL(string: "https://api.thi360.test")!,
            webBaseURL: URL(string: "https://student.thi360.test")!
        )
        XCTAssertFalse(router.handleIncomingURL(URL(string: "https://student.thi360.test/reset-password?token=tok-auto-1")!, environment: env))
        XCTAssertNil(router.recoveryOverlay)

        // (b) .locked inside ResumeFlowHostView: LockView -> password fallback (no forgot/register) -> cancel -> unlock with biometrics.
        secretStore.nextReadOutcomeOverride = .cancelled
        sessionStore.lockSession()
        HostedViewInspector.settle(window: window)
        XCTAssertTrue(sink.performAction(for: "appUpdate.required.resumeButton"))
        HostedViewInspector.settle(window: window)
        XCTAssertNotNil(sink.nodes["appUpdate.resume.authCancelButton"])

        let lockVM = router.lockViewModel(sessionStore: sessionStore, biometricManager: biometricManager)
        let autoPromptSettled = await HostedViewInspector.waitUntil {
            lockVM.hasAutoPrompted && !lockVM.isAuthenticating
        }
        XCTAssertTrue(autoPromptSettled, "Initial biometric auto-prompt must settle before manual actions")
        lockVM.openPasswordFallback()
        HostedViewInspector.settle(window: window)
        XCTAssertNotNil(sink.nodes["appUpdate.resume.loginHeading"])
        let fallbackStrings = HostedViewInspector.allStrings(in: hosting.view, window: window)
        XCTAssertFalse(fallbackStrings.contains(AuthStrings.text("auth.login.forgotLink", locale: .vi)))
        XCTAssertFalse(fallbackStrings.contains(AuthStrings.text("auth.login.registerLink", locale: .vi)))
        lockVM.closePasswordFallback()
        HostedViewInspector.settle(window: window)

        XCTAssertTrue(sink.performAction(for: "appUpdate.resume.authCancelButton"))
        HostedViewInspector.settle(window: window)
        XCTAssertFalse(router.resumeFlowController.isOpen)
        XCTAssertNotNil(sink.nodes["appUpdate.required.title"])

        XCTAssertTrue(sink.performAction(for: "appUpdate.required.resumeButton"))
        HostedViewInspector.settle(window: window)
        secretStore.nextReadOutcomeOverride = nil
        await lockVM.unlockWithBiometrics(locale: .vi)
        XCTAssertEqual(
            sessionStore.state,
            .active,
            "Biometric unlock must transition sessionStore to .active (error=\(String(describing: lockVM.errorMessageKey)), invalidated=\(lockVM.requiresPasswordAfterInvalidation), authenticating=\(lockVM.isAuthenticating), bioState=\(biometricManager.state), enrolled=\(biometricManager.hasActiveEnrollmentRecord))"
        )
        HostedViewInspector.settle(window: window)
        let loadedAfterUnlock = await HostedViewInspector.waitUntil {
            if case let .loaded(items) = router.resumeFlowController.listState {
                return items.count == 3
            }
            return false
        }
        XCTAssertTrue(loadedAfterUnlock, "Biometric unlock inside ResumeFlowHostView must load unfinished attempts")

        // (c) .mustChangePassword inside ResumeFlowHostView: shows forced password screen, cancel works, completion loads list.
        let forcedTokens = SessionTokens(
            accessToken: "forced-access",
            refreshToken: "forced-refresh",
            accessExpiresIn: 300,
            refreshExpiresIn: 604_800,
            mustChangePassword: true,
            username: "student.r14",
            accountId: accountId
        )
        try await sessionStore.adoptSession(forcedTokens)
        HostedViewInspector.settle(window: window)
        XCTAssertEqual(sessionStore.state, .mustChangePassword)
        XCTAssertEqual(
            RecoveryViewTestHelper.findViews(ofType: UITextField.self, in: hosting.view).count,
            3,
            "ResumeFlowHostView must render forced change password screen for .mustChangePassword"
        )
        XCTAssertTrue(sink.performAction(for: "appUpdate.resume.authCancelButton"))
        HostedViewInspector.settle(window: window)
        XCTAssertNotNil(sink.nodes["appUpdate.required.title"])

        XCTAssertTrue(sink.performAction(for: "appUpdate.required.resumeButton"))
        HostedViewInspector.settle(window: window)
        try await sessionStore.completeForcedPasswordChange()
        let loadedAfterForced = await HostedViewInspector.waitUntil {
            if case let .loaded(items) = router.resumeFlowController.listState {
                return items.count == 3
            }
            return false
        }
        XCTAssertTrue(loadedAfterForced, "Completing forced password change inside ResumeFlowHostView must load list")

        // (d1) STARTING -> ABORTED in ResumePlayerHostView: shows closed notice banner, refreshes list, 0 POST /api/v1/me/attempts.
        router.resumeFlowController.selectAttempt(
            startingAttemptId,
            accountKey: sessionStore.currentAccountId,
            sessionEpoch: sessionStore.apiClient.principalStore.epoch()
        )
        let abortedReturnedToList = await HostedViewInspector.waitUntil(timeout: 6.0) {
            router.resumeFlowController.step == .list && router.resumeFlowController.showClosedNotice
        }
        XCTAssertTrue(abortedReturnedToList, "STARTING->ABORTED in ResumePlayerHostView must return to list with closed notice")
        HostedViewInspector.settle(window: window)
        XCTAssertNotNil(sink.nodes["appUpdate.resume.closedNotice"])

        // (d2) Already closed elsewhere on first getState: returns to list with closed notice, 0 POST /api/v1/me/attempts.
        router.resumeFlowController.selectAttempt(
            closedElsewhereAttemptId,
            accountKey: sessionStore.currentAccountId,
            sessionEpoch: sessionStore.apiClient.principalStore.epoch()
        )
        let closedReturnedToList = await HostedViewInspector.waitUntil {
            router.resumeFlowController.step == .list && router.resumeFlowController.showClosedNotice
        }
        XCTAssertTrue(closedReturnedToList, "Attempt already closed elsewhere must return to list with closed notice")
        HostedViewInspector.settle(window: window)
        XCTAssertNotNil(sink.nodes["appUpdate.resume.closedNotice"])

        let postCreateCalls = transport.recordedRequests.filter {
            $0.method == .post && $0.path == "/api/v1/me/attempts"
        }
        XCTAssertTrue(postCreateCalls.isEmpty, "Resume flow must send ZERO POST /api/v1/me/attempts requests")

        // (d3) Submit locally inside ResumePlayerHostView -> PlayerClosedView survives size-class rotation (V4 R2-2).
        router.resumeFlowController.selectAttempt(
            localSubmitAttemptId,
            accountKey: sessionStore.currentAccountId,
            sessionEpoch: sessionStore.apiClient.principalStore.epoch()
        )
        let inProgressEngine = await HostedViewInspector.waitUntil {
            guard let eng = PlayerRuntime.shared.engineRegistry.existingEngine(for: localSubmitAttemptId) else { return false }
            if case .editing = eng.state.session {
                return router.resumeFlowController.sawInProgressForActiveAttempt
            }
            return false
        }
        XCTAssertTrue(inProgressEngine, "ResumePlayerHostView must mark sawInProgressForActiveAttempt when IN_PROGRESS")

        let submitEngine = try XCTUnwrap(PlayerRuntime.shared.engineRegistry.existingEngine(for: localSubmitAttemptId))
        submitEngine.submit()
        let closedLocally = await HostedViewInspector.waitUntil {
            submitEngine.state.closed == .submitted
        }
        XCTAssertTrue(closedLocally)
        HostedViewInspector.settle(window: window)
        XCTAssertEqual(router.resumeFlowController.activeAttemptId, localSubmitAttemptId)

        hosting.traitOverrides.horizontalSizeClass = .regular
        window.frame = CGRect(x: 0, y: 0, width: 951, height: 669)
        HostedViewInspector.settle(window: window, seconds: 0.15)
        hosting.traitOverrides.horizontalSizeClass = .compact
        window.frame = CGRect(x: 0, y: 0, width: 390, height: 844)
        HostedViewInspector.settle(window: window, seconds: 0.15)

        XCTAssertEqual(
            router.resumeFlowController.activeAttemptId,
            localSubmitAttemptId,
            "Size-class / rotation on PlayerClosedView after local submit must keep learner on PlayerClosedView"
        )
        XCTAssertTrue(router.resumeFlowController.sawInProgressForActiveAttempt)
        XCTAssertFalse(router.resumeFlowController.showClosedNotice)
    }

    func testR31LoginDuringSignOutWithStale401RefreshKeepsNewActiveSession() async throws {
        try await assertStale401RefreshDuringEstablishKeepsNewSession(mode: .loginDuringSignOut)
    }

    func testR31ReauthenticateFromLockWithStale401RefreshKeepsNewActiveSession() async throws {
        try await assertStale401RefreshDuringEstablishKeepsNewSession(mode: .reauthenticateFromLock)
    }

    private enum R31EstablishMode {
        case loginDuringSignOut
        case reauthenticateFromLock
    }

    private func assertStale401RefreshDuringEstablishKeepsNewSession(mode: R31EstablishMode) async throws {
        let dir = FileManager.default.temporaryDirectory
            .appendingPathComponent("thi360-v6-r31-\(UUID().uuidString)", isDirectory: true)
        defer { try? FileManager.default.removeItem(at: dir) }

        let accountA = "019320a0-0000-7000-8000-000000000311"
        let accountB = "019320a0-0000-7000-8000-000000000312"

        let loginBPayload = Data("""
        {
          "accessToken": "access-b-r31",
          "refreshToken": "refresh-b-r31",
          "accessExpiresIn": 300,
          "refreshExpiresIn": 604800,
          "mustChangePassword": false
        }
        """.utf8)
        let meBPayload = Data("""
        {
          "id": "\(accountB)",
          "username": "student.b.r31",
          "fullName": "Học viên B R31",
          "realm": "APP",
          "access": "EXAM",
          "permissions": [],
          "homeUrl": "http://localhost:3000/home",
          "avatarUrl": null
        }
        """.utf8)
        let revoked401 = try ContractFixtureLoader.loadAuthFixture("refresh-401-session-revoked.json")

        let refreshGate = AppUpdateAsyncGate()
        let signOutGate = AppUpdateAsyncGate()
        let transport = ContractFakeTransport()
        transport.register(method: .post, path: "/api/v1/auth/mobile/refresh") { _ in
            await refreshGate.enterAndWait()
            return ContractFakeTransport.jsonResponse(statusCode: 401, data: revoked401)
        }
        transport.registerJSON(method: .post, path: "/api/v1/auth/mobile/login", statusCode: 200, data: loginBPayload)
        transport.registerJSON(
            method: .get,
            path: "/api/v1/me",
            statusCode: 200,
            data: meBPayload,
            headers: ["Thi360-Principal": "principal-b-r31"]
        )
        transport.registerEmpty(method: .post, path: "/api/v1/auth/mobile/logout", statusCode: 204)

        let tokenStore = InMemoryTokenStore(
            initialTokens: AccountTestFactory.sampleTokens(
                username: "student.a.r31",
                accountId: accountA,
                accessToken: "access-a-r31",
                refreshToken: "refresh-a-r31"
            )
        )
        let apiClient = MobileAPIClient(
            serverURL: URL(string: "https://api.thi360.test")!,
            tokenStore: tokenStore,
            transport: transport,
            localeProvider: { .vi }
        )
        apiClient.principalStore.bind("principal-a-r31")

        let streamOpened = LockedBox<Bool>(false)
        let onCloseHook = LockedBox<(@Sendable () -> Void)?>(nil)
        let realtimeHub = RealtimeHub(openStream: { _ in
            streamOpened.set(true)
            let frames = AsyncThrowingStream<SseFrame, Error> { _ in }
            return .open(
                principal: "principal-a-r31",
                frames: frames,
                close: {
                    if let hook = onCloseHook.snapshot() {
                        onCloseHook.set(nil)
                        hook()
                    }
                }
            )
        })

        let initialState: SessionState = (mode == .loginDuringSignOut) ? .active : .locked
        let onBeforeSignOut: (@Sendable (PushSessionContext?) async -> Void)?
        if mode == .loginDuringSignOut {
            onBeforeSignOut = { _ in
                await signOutGate.enterAndWait()
            }
        } else {
            onBeforeSignOut = nil
        }
        let sessionStore = SessionStore(
            tokenStore: tokenStore,
            apiClient: apiClient,
            realtimeHub: realtimeHub,
            storeProvider: AccountScopedStoreProvider(rootDirectoryURL: dir),
            initialStateOverride: initialState,
            skipsLaunchValidation: true,
            onBeforeSignOut: onBeforeSignOut
        )
        var clearedCount = 0
        sessionStore.onSessionCleared = {
            clearedCount += 1
        }

        var signOutTask: Task<Void, Never>?
        if mode == .loginDuringSignOut {
            signOutTask = Task {
                await sessionStore.signOut(reason: .none)
            }
            await signOutGate.waitUntilEntered()
        }

        // Open a probe stream on RealtimeHub so closeRealtimeForAccountBoundary() deterministically invokes onCloseHook
        // after sessionGeneration increments and before the post-await principalStore.reset() in the unfixed code.
        let probeSub = await realtimeHub.subscribe(topic: .attempt, key: "r31-probe")
        let probeSubTask = Task {
            for await _ in probeSub {}
        }
        defer { probeSubTask.cancel() }

        let epochBefore = apiClient.principalStore.epoch()
        await realtimeHub.setSession(
            RealtimeSessionContext(accountId: accountA, principal: "principal-a-r31", epoch: epochBefore)
        )
        let opened = await HostedViewInspector.waitUntil {
            streamOpened.snapshot()
        }
        XCTAssertTrue(opened)

        // Start a stale refresh from Account A that pauses inside POST /refresh with principalEpochAtStart == epochBefore.
        let refreshDoneSem = DispatchSemaphore(value: 0)
        let refreshTask = Task {
            _ = try? await apiClient.refresher.refreshIfNeeded(failedAccessToken: nil)
            refreshDoneSem.signal()
        }
        await refreshGate.waitUntilEntered()

        onCloseHook.set {
            Task {
                await refreshGate.release()
            }
            _ = refreshDoneSem.wait(timeout: .now() + 2.0)
        }

        switch mode {
        case .loginDuringSignOut:
            try await sessionStore.login(identifier: "student.b.r31", password: "Password123!")
        case .reauthenticateFromLock:
            try await sessionStore.reauthenticateFromLock(identifier: "student.b.r31", password: "Password123!")
        }

        await refreshTask.value
        if let signOutTask {
            await signOutGate.release()
            await signOutTask.value
        }

        XCTAssertEqual(
            sessionStore.state,
            .active,
            "R3-1: valid login/reauth must stay .active when stale 401 refresh arrives during closeRealtimeForAccountBoundary"
        )
        XCTAssertEqual(sessionStore.currentAccountId, accountB)
        XCTAssertEqual(try tokenStore.read()?.refreshToken, "refresh-b-r31")
        XCTAssertEqual(
            clearedCount,
            0,
            "R3-1: stale 401 refresh must not fire onSessionCleared after new login begins"
        )
    }

    func testR32SignOutReceiving410AppUpdateRequiredBlocksResumeFlowUntilSignOutCompletes() async throws {
        let suite = "vn.unicom.thi360.tests.appupdate.r32.\(UUID().uuidString)"
        let defaults = UserDefaults(suiteName: suite)!
        defer { defaults.removePersistentDomain(forName: suite) }

        let dir = FileManager.default.temporaryDirectory
            .appendingPathComponent("thi360-v6-r32-\(UUID().uuidString)", isDirectory: true)
        defer { try? FileManager.default.removeItem(at: dir) }

        let accountA = "019320a0-0000-7000-8000-000000000321"
        let attemptId = "att-r32-\(UUID().uuidString.lowercased())"
        defer { PlayerRuntime.shared.release(attemptId: attemptId) }

        let storeProvider = AccountScopedStoreProvider(rootDirectoryURL: dir)
        _ = try await storeProvider.write(
            Data("account-a-draft".utf8),
            accountId: accountA,
            namespace: "drafts",
            key: "item-1"
        )
        XCTAssertTrue(storeProvider.accountDirectoryExists(for: accountA))

        let examsPayload = try Self.makeMyExamsJSON(
            code: "HSA-R32",
            name: "Đề R32",
            activeAttemptId: attemptId,
            activeAttemptState: "IN_PROGRESS"
        )
        let stateData = try Self.makeAttemptStateJSON(attemptId: attemptId, variant: "in-progress-shared")
        let claimData = try AttemptFixtureCatalog.loadData(operationId: Operations.claimSession.id, status: 200)

        let transport = ContractFakeTransport()
        transport.registerJSON(method: .get, path: "/api/v1/me/exams", statusCode: 200, data: examsPayload)
        transport.registerJSON(method: .get, path: "/api/v1/me/attempts/\(attemptId)", statusCode: 200, data: stateData)
        transport.registerJSON(method: .post, path: "/api/v1/me/attempts/\(attemptId)/session", statusCode: 200, data: claimData)
        transport.registerEmpty(method: .post, path: "/api/v1/auth/mobile/logout", statusCode: 204)

        let apiErrorCodes = ApiErrorCodes()
        let tokenStore = InMemoryTokenStore(
            initialTokens: AccountTestFactory.sampleTokens(
                username: "student.a.r32",
                accountId: accountA
            )
        )
        let apiClient = MobileAPIClient(
            serverURL: URL(string: "https://api.thi360.test")!,
            tokenStore: tokenStore,
            transport: transport,
            apiErrorCodes: apiErrorCodes,
            localeProvider: { .vi }
        )

        let signOutGate = AppUpdateAsyncGate()
        let sessionStore = SessionStore(
            tokenStore: tokenStore,
            apiClient: apiClient,
            storeProvider: storeProvider,
            initialStateOverride: .active,
            skipsLaunchValidation: true,
            onBeforeSignOut: { _ in
                await signOutGate.enterAndWait()
            }
        )

        let controller = AppUpdateController(
            gateway: StubAppVersionPolicyGateway(policy: .unconfigured),
            buildInfo: AppUpdateBuildInfo(buildNumber: 202612141332, isDebugBuild: false),
            snoozeStore: InMemoryAppUpdateSnoozeStore()
        )
        controller.startObservingApiErrorCodes(apiErrorCodes.stream())
        defer { controller.stopObservingApiErrorCodes() }

        let router = AppRouter(initialDestination: .myExams)
        let preferences = AppPreferences(userDefaults: defaults)
        let sink = ResultInspectionSink()
        let rootView = AppRootView(
            router: router,
            preferences: preferences,
            sessionStore: sessionStore,
            appUpdateController: controller
        )
        .environment(\.resultInspector, sink)
        .environment(\.scenePhase, .active)

        let (window, _) = HostedViewInspector.host(rootView)
        defer { window.isHidden = true }

        // Start signOut and pause inside onBeforeSignOut while state is still .active.
        let signOutTask = Task {
            await sessionStore.signOut(reason: .none)
        }
        await signOutGate.waitUntilEntered()
        XCTAssertEqual(sessionStore.state, .active)

        let examsCallsBefore = transport.callCount(method: .get, path: "/api/v1/me/exams")

        // 410 APP_UPDATE_REQUIRED arrives during signOut -> UpdateRequiredView appears immediately.
        apiErrorCodes.publish("APP_UPDATE_REQUIRED")
        let requiredVisible = await HostedViewInspector.waitUntil {
            controller.state == .required && sink.nodes["appUpdate.required.title"] != nil
        }
        XCTAssertTrue(requiredVisible)

        // Tapping "Resume unfinished exam" during signOut must NOT open ResumeFlow, call /me/exams, or create AttemptEngine.
        _ = sink.performAction(for: "appUpdate.required.resumeButton")
        HostedViewInspector.settle(window: window, seconds: 0.15)

        XCTAssertFalse(
            router.resumeFlowController.isOpen,
            "R3-2: ResumeFlow must not open while SessionStore.signOut is in progress"
        )
        XCTAssertEqual(
            transport.callCount(method: .get, path: "/api/v1/me/exams"),
            examsCallsBefore,
            "R3-2: GET /api/v1/me/exams must not fire while SessionStore.signOut is in progress"
        )
        XCTAssertNil(
            PlayerRuntime.shared.engineRegistry.existingEngine(for: attemptId),
            "R3-2: AttemptEngine must not be created for a signing-out session"
        )

        // Complete signOut -> account A directory is cleanly wiped and tapping Resume now opens login step.
        await signOutGate.release()
        await signOutTask.value
        HostedViewInspector.settle(window: window)

        XCTAssertEqual(sessionStore.state, .signedOut(reason: .none))
        XCTAssertFalse(
            storeProvider.accountDirectoryExists(for: accountA),
            "Account A directory on disk must stay cleanly wiped after signOut"
        )
        XCTAssertTrue(sink.performAction(for: "appUpdate.required.resumeButton"))
        HostedViewInspector.settle(window: window)
        XCTAssertTrue(router.resumeFlowController.isOpen)
        XCTAssertNotNil(
            sink.nodes["appUpdate.resume.loginHeading"],
            "After signOut finishes, tapping Resume must open login step"
        )
    }

    private static func makeMyExamsJSON(
        code: String,
        name: String,
        activeAttemptId: String,
        activeAttemptState: String
    ) throws -> Data {
        let item = try MyExamsTestFixtures.cloneMyExamCardJSON(templateState: "IN_PROGRESS") { card in
            card["entitlementId"] = "ent-\(code)"
            card["code"] = code
            card["name"] = name
            card["state"] = "IN_PROGRESS"
            card["activeAttemptId"] = activeAttemptId
            card["activeAttemptState"] = activeAttemptState
            card["actions"] = ["CONTINUE"]
        }
        return try MyExamsTestFixtures.makeMyExamsPayload(items: [item])
    }

    private static func makeAttemptStateJSON(attemptId: String, variant: String) throws -> Data {
        var obj = try AttemptFixtureCatalog.loadJSONObject(
            operationId: Operations.getState.id,
            status: 200,
            variant: variant
        )
        obj["attemptId"] = attemptId
        return try JSONSerialization.data(withJSONObject: obj)
    }

    private static func makeExamCard(
        code: String,
        name: String,
        activeAttemptId: String?,
        activeAttemptState: String?
    ) -> MyExamCard {
        MyExamCard(
            entitlementId: "ent-\(code)",
            code: code,
            name: name,
            examKind: MyExamKind(
                code: "HSA",
                name: MyExamLocalizedName(nameVi: "ĐGNL HSA", nameEn: "HSA")
            ),
            format: "MIXED",
            scopeLabel: nil,
            buildMode: "FIXED",
            questionCount: nil,
            durationMinutes: nil,
            attemptsLeft: 1,
            attemptsTotal: 2,
            saleState: "ON_SALE",
            state: activeAttemptId == nil ? "CAN_START" : "IN_PROGRESS",
            activeAttemptId: activeAttemptId,
            activeAttemptState: activeAttemptState,
            resultAttemptId: nil,
            hasPendingFulfillment: false,
            pendingOrderCode: nil,
            actions: activeAttemptId == nil ? ["START"] : ["CONTINUE"],
            bundles: [],
            entitlementSource: "PURCHASE",
            classId: nil,
            className: nil
        )
    }
}
