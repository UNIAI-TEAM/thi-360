import Foundation
import XCTest
@testable import Thi360

@MainActor
final class AnalysisCommentaryPollingTests: XCTestCase {
    private final class StubAnalysisAPI: AnalysisAPIClient, @unchecked Sendable {
        typealias Handler = @Sendable (Int) async throws -> AnalysisCommentaryPayload

        private let lock = NSLock()
        private let model: PracticeAnalysisModel
        private var commentaryCalls = 0
        private let handler: Handler

        init(model: PracticeAnalysisModel, handler: @escaping Handler) {
            self.model = model
            self.handler = handler
        }

        var getCommentaryCount: Int {
            lock.withLock { commentaryCalls }
        }

        func getPracticeAnalysis(
            kind: String?,
            subjectItemId: String?,
            range: AnalysisRange
        ) async throws -> PracticeAnalysisModel {
            model
        }

        func getCommentary(
            kind: String,
            subjectItemId: String?,
            range: AnalysisRange
        ) async throws -> AnalysisCommentaryPayload {
            let call = lock.withLock { () -> Int in
                commentaryCalls += 1
                return commentaryCalls
            }
            return try await handler(call)
        }

        func requestCommentary(
            kind: String,
            subjectItemId: String?,
            range: AnalysisRange
        ) async throws -> AnalysisCommentaryPayload {
            try await getCommentary(kind: kind, subjectItemId: subjectItemId, range: range)
        }

        func recordOutputView(outputId: String) async throws {}
    }

    nonisolated private static func makePayload(_ state: AiBlockState<AnalysisCommentaryContent>) -> AnalysisCommentaryPayload {
        AnalysisCommentaryPayload(fingerprint: "fp-1", locale: "vi", state: state)
    }

    nonisolated private static func makeReadyContent(_ summary: String) -> AiOutput<AnalysisCommentaryContent> {
        AiOutput(
            id: "out-1",
            createdAt: Date(),
            createdAtRaw: "2026-12-15T00:00:00Z",
            content: AnalysisCommentaryContent(summary: summary),
            underReview: false
        )
    }

    func testDilatedPast300sRunsSingleMakeupGetAndKeepsTimeoutWhenStillGenerating() async throws {
        let model = try AnalysisR23Fixtures.wholeExamFiveSubjectsModel()
        let driver = MockSseHubDriver()
        let stream = driver.enqueueOpen()
        let hubClock = FakeRealtimeClock()
        let hub = RealtimeHub(openStream: driver.makeOpener(), clock: hubClock)
        await hub.setSession(RealtimeSessionContext(accountId: "acc-1", principal: "p1", epoch: 1))

        let preSub = Task {
            let s = await hub.subscribe(topic: .learnerBell, key: nil)
            for await _ in s {}
        }
        defer { preSub.cancel() }
        _ = await waitUntilCondition { driver.openCalls.count == 1 }
        stream.send(SseFrame(event: "ready"))
        _ = await waitUntilCondition { await hub.health().isHealthy }

        // Case 1: Makeup GET at >=300s returns .ready -> displays ready, NO .timeout.
        do {
            let pollClock = FakeRealtimeClock()
            let api = StubAnalysisAPI(model: model) { call in
                // Call 1 = initial load (t=0), calls 2..5 = 60,120,180,240s, call 6 = 300s makeup.
                if call >= 6 {
                    return Self.makePayload(.ready(output: Self.makeReadyContent("Nhận xét đã xong")))
                }
                return Self.makePayload(.generating(previous: nil))
            }
            let vm = AnalysisViewModel(
                api: api,
                pollInterval: .seconds(2),
                realtimeHub: hub,
                pollClock: pollClock
            )
            await vm.loadNow()
            XCTAssertTrue(vm.state.commentaryState.isGenerating)
            XCTAssertEqual(api.getCommentaryCount, 1)

            await pollClock.waitForWaiter()
            for step in 1...4 {
                await pollClock.advance(by: .seconds(60))
                await pollClock.waitForWaiter()
                XCTAssertEqual(api.getCommentaryCount, 1 + step)
            }
            // Advance to 300s -> single makeup GET returns .ready!
            await pollClock.advance(by: .seconds(60))
            let becameReady = await waitUntilCondition {
                await MainActor.run {
                    if case .ready = vm.state.commentaryState { return true }
                    return false
                }
            }
            XCTAssertTrue(becameReady, "Makeup GET at 300s returning ready must show commentary without timeout")
            XCTAssertEqual(api.getCommentaryCount, 6)
            vm.onDisappear()
        }

        // Case 2: Makeup GET at >=300s still returns .generating -> keeps .timeout.
        do {
            let pollClock = FakeRealtimeClock()
            let api = StubAnalysisAPI(model: model) { _ in
                Self.makePayload(.generating(previous: nil))
            }
            let vm = AnalysisViewModel(
                api: api,
                pollInterval: .seconds(2),
                realtimeHub: hub,
                pollClock: pollClock
            )
            await vm.loadNow()
            await pollClock.waitForWaiter()

            for step in 1...4 {
                await pollClock.advance(by: .seconds(60))
                await pollClock.waitForWaiter()
                XCTAssertEqual(api.getCommentaryCount, 1 + step)
            }
            await pollClock.advance(by: .seconds(60))
            let timedOut = await waitUntilCondition {
                await MainActor.run {
                    if case .failed(failure: .timeout, _) = vm.state.commentaryState { return true }
                    return false
                }
            }
            XCTAssertTrue(timedOut, "Analysis commentary must keep .timeout if post-300s makeup GET is still generating")
            XCTAssertEqual(api.getCommentaryCount, 6)
            vm.onDisappear()
        }
    }

    func testSignalUpdatesCommentaryImmediatelyAndFiveConsecutiveErrorsSetProviderUnavailable() async throws {
        let model = try AnalysisR23Fixtures.wholeExamFiveSubjectsModel()
        let driver = MockSseHubDriver()
        let stream = driver.enqueueOpen()
        let hub = RealtimeHub(openStream: driver.makeOpener(), clock: FakeRealtimeClock())
        await hub.setSession(RealtimeSessionContext(accountId: "acc-1", principal: "p1", epoch: 1))

        let preSub = Task {
            let s = await hub.subscribe(topic: .learnerBell, key: nil)
            for await _ in s {}
        }
        defer { preSub.cancel() }
        _ = await waitUntilCondition { driver.openCalls.count == 1 }
        stream.send(SseFrame(event: "ready"))
        _ = await waitUntilCondition { await hub.health().isHealthy }

        // Signal wakes commentary poll immediately.
        let pollClock = FakeRealtimeClock()
        let api = StubAnalysisAPI(model: model) { call in
            if call == 1 {
                return Self.makePayload(.generating(previous: nil))
            }
            return Self.makePayload(.ready(output: Self.makeReadyContent("Hoàn tất từ tín hiệu")))
        }
        let vm = AnalysisViewModel(api: api, pollInterval: .seconds(2), realtimeHub: hub, pollClock: pollClock)
        await vm.loadNow()
        await pollClock.waitForWaiter()
        XCTAssertEqual(api.getCommentaryCount, 1)

        stream.send(SseFrame(event: "practice.commentary"))
        let becameReady = await waitUntilCondition {
            await MainActor.run {
                if case .ready = vm.state.commentaryState { return true }
                return false
            }
        }
        XCTAssertTrue(becameReady)
        XCTAssertEqual(api.getCommentaryCount, 2)
        vm.onDisappear()

        // Unhealthy fallback: 5 consecutive real GET errors -> .providerUnavailable.
        let errClock = FakeRealtimeClock()
        let errApi = StubAnalysisAPI(model: model) { call in
            if call == 1 {
                return Self.makePayload(.generating(previous: nil))
            }
            throw URLError(.timedOut)
        }
        let vmErr = AnalysisViewModel(api: errApi, pollInterval: .seconds(2), realtimeHub: nil, pollClock: errClock)
        await vmErr.loadNow()
        await errClock.waitForWaiter()

        for step in 1...4 {
            await errClock.advance(by: .seconds(2))
            await errClock.waitForWaiter()
            XCTAssertEqual(errApi.getCommentaryCount, 1 + step)
        }
        await errClock.advance(by: .seconds(2))
        let failedProvider = await waitUntilCondition {
            await MainActor.run {
                if case .failed(failure: .providerUnavailable, _) = vmErr.state.commentaryState { return true }
                return false
            }
        }
        XCTAssertTrue(failedProvider)
        XCTAssertEqual(errApi.getCommentaryCount, 6)
        vmErr.onDisappear()
    }

    func testFallbackToFastCadenceAfterHealthyIdleConnectingUnhealthyAndNoTimerShiftOnReconnect() async throws {
        let model = try AnalysisR23Fixtures.wholeExamFiveSubjectsModel()
        let driver = MockSseHubDriver()
        let stream1 = driver.enqueueOpen()
        driver.enqueue { _ in .rejected(statusCode: 503, code: nil) }
        driver.enqueue { _ in .rejected(statusCode: 503, code: nil) }

        let hubClock = FakeRealtimeClock()
        let hub = RealtimeHub(openStream: driver.makeOpener(), clock: hubClock)
        await hub.setSession(RealtimeSessionContext(accountId: "acc-1", principal: "p1", epoch: 1))

        let preSub = Task {
            let s = await hub.subscribe(topic: .learnerBell, key: nil)
            for await _ in s {}
        }
        defer { preSub.cancel() }
        _ = await waitUntilCondition { driver.openCalls.count == 1 }
        stream1.send(SseFrame(event: "ready"))
        _ = await waitUntilCondition { await hub.health().isHealthy }

        let pollClock = FakeRealtimeClock()
        let api = StubAnalysisAPI(model: model) { _ in
            Self.makePayload(.generating(previous: nil))
        }
        let vm = AnalysisViewModel(api: api, pollInterval: .seconds(2), realtimeHub: hub, pollClock: pollClock)
        await vm.loadNow()
        await pollClock.waitForWaiter()
        XCTAssertEqual(api.getCommentaryCount, 1)

        // Healthy -> Idle (background) -> Connecting -> Unhealthy(.error) while sleeping on 60s timer.
        await hub.setForeground(false)
        let becameIdle = await waitUntilCondition { await hub.health() == .idle }
        XCTAssertTrue(becameIdle)
        XCTAssertEqual(api.getCommentaryCount, 1, "Backgrounding to Idle must not wake dilated sleep early")

        await hub.setForeground(true)
        let becameUnhealthy = await waitUntilCondition { await hub.health() == .unhealthy(.error) }
        XCTAssertTrue(becameUnhealthy)

        // Must immediately wake out of 60s timer into fallback sync (call 2) and then poll every 2s (not wait 60s).
        let ranFallback = await waitUntilCondition { api.getCommentaryCount == 2 }
        XCTAssertTrue(ranFallback, "Healthy -> Idle -> Connecting -> Unhealthy must wake out of 60s timer immediately")
        await pollClock.waitForWaiter()

        // Next reconnect attempt (Unhealthy -> Connecting -> Unhealthy) at t=5s must NOT shift or wake the 2s poll timer.
        await hubClock.waitForWaiter()
        await hubClock.advance(by: .seconds(5))
        let attempted3 = await waitUntilCondition { driver.openCalls.count == 3 }
        XCTAssertTrue(attempted3)
        XCTAssertEqual(api.getCommentaryCount, 2, "Subsequent Connecting -> Unhealthy must not trigger extra GET or shift 2s timer")

        await pollClock.advance(by: .seconds(2))
        let ranFastCadence = await waitUntilCondition { api.getCommentaryCount == 3 }
        XCTAssertTrue(ranFastCadence, "Fallback poll must run on 2s cadence")
        vm.onDisappear()
    }
}
