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
            dispatchedNotifications.append(tap.notificationId)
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

        // 0 attempts -> .empty
        controller.open(sessionState: .active, accountKey: "acc-1", locale: .vi, fetchExams: { [] })
        let reachedEmpty = await HostedViewInspector.waitUntil { controller.listState == .empty }
        XCTAssertTrue(reachedEmpty)
        XCTAssertEqual(controller.step, .list)

        // 1 attempt -> enters player directly
        let singleCard = Self.makeExamCard(
            code: "HSA-01",
            name: "Đề HSA số 1",
            activeAttemptId: "att-single-1",
            activeAttemptState: "IN_PROGRESS"
        )
        controller.open(sessionState: .active, accountKey: "acc-1", locale: .vi, fetchExams: { [singleCard] })
        let enteredPlayer = await HostedViewInspector.waitUntil { controller.step == .player(attemptId: "att-single-1") }
        XCTAssertTrue(enteredPlayer)

        // Multiple attempts across exams (including STARTING) -> stays on .list with both items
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

        // Network/server error -> .error (NEVER .empty), then retry succeeds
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
            gateway: StubAppVersionPolicyGateway(policy: .unconfigured),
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

        // Open ResumeFlow while signed out -> shows ResumeLoginFormHostView without Forgot Password or Register.
        XCTAssertTrue(sink.performAction(for: "appUpdate.required.resumeButton"))
        HostedViewInspector.settle(window: window)
        XCTAssertNotNil(sink.nodes["appUpdate.resume.loginHeading"])
        XCTAssertNotNil(sink.nodes["appUpdate.resume.authCancelButton"])
        let renderedStrings = HostedViewInspector.allStrings(in: hosting.view, window: window)
        XCTAssertFalse(renderedStrings.contains(AuthStrings.text("auth.login.forgotLink", locale: .vi)))
        XCTAssertFalse(renderedStrings.contains(AuthStrings.text("auth.login.registerLink", locale: .vi)))

        // Cancel returns cleanly to UpdateRequiredView.
        XCTAssertTrue(sink.performAction(for: "appUpdate.resume.authCancelButton"))
        HostedViewInspector.settle(window: window)
        XCTAssertFalse(router.resumeFlowController.isOpen)
        XCTAssertNotNil(sink.nodes["appUpdate.required.title"])

        // Re-open, sign in as account A -> loads account A's attempt; switch to account B -> loads ONLY account B's attempt.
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

        // Switching account clears account A's attempt and loads ONLY account B's attempt.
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

        // Biometric lock triggers while taking exam in ResumeFlow.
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

        // Unlock same account while offline -> stays in player with 0 extra /me/exams fetches!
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
        transport.registerJSON(
            method: .get,
            path: "/api/v1/me/attempts/att-starting-1",
            statusCode: 200,
            data: Data(#"{"attemptId":"att-starting-1","state":"ABORTED","abortReason":"GENERATION_FAILED"}"#.utf8)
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

        // prepare() and startAttempt() MUST fail locally without hitting the network.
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
            $0.method == "POST" && $0.path.contains("/api/v1/me/attempts")
        }
        XCTAssertTrue(postCreateRequests.isEmpty, "Resume flow must never send POST /api/v1/me/attempts")

        // Polling a STARTING attempt that transitions to ABORTED notifies closed handler.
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

        // Open att-1, discover it was already submitted elsewhere (!sawInProgress) -> returns to list with notice & refreshes.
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

        // Open att-2, observe IN_PROGRESS -> sawInProgress becomes true and stays true across view re-evaluations.
        flow.selectAttempt("att-2", accountKey: "acc-1")
        flow.markActiveAttemptSawInProgress("att-2")
        XCTAssertTrue(flow.sawInProgressForActiveAttempt)
        XCTAssertEqual(flow.step, .player(attemptId: "att-2"))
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
