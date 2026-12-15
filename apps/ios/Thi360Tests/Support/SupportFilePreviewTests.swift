import Foundation
import XCTest
@testable import Thi360

final class SupportFilePreviewTests: XCTestCase {
    // Represents a transport that can still deliver bytes or an error after cancellation.
    @MainActor private final class DelayedFile {
        private var response: CheckedContinuation<SupportSelection, Error>?
        private var started: CheckedContinuation<Void, Never>?
        func read() async throws -> SupportSelection {
            try await withCheckedThrowingContinuation { continuation in
                response = continuation
                started?.resume()
                started = nil
            }
        }
        func waitForRequest() async {
            if response == nil { await withCheckedContinuation { started = $0 } }
        }
        func finish(_ result: Result<SupportSelection, Error>) {
            response?.resume(with: result)
            response = nil
        }
    }

    @MainActor func testLatePDFDoesNotReplaceSelectedPNGOrReopenAfterClose() async throws {
        for close in [false, true] {
            let preview = SupportFilePreview(), pdf = UUID(), png = UUID(), delayed = DelayedFile()
            let first = preview.open(pdf, isCurrent: { true }) { _ in try await delayed.read() }
            await delayed.waitForRequest()
            await preview.open(png, isCurrent: { true }) { _ in
                SupportSelection(media: .png, data: Data([1]))
            }.value
            XCTAssertEqual(preview.item?.fileID, png)
            if close { preview.close() }
            delayed.finish(.success(.init(media: .pdf, data: Data([2]))))
            await first.value
            XCTAssertEqual(preview.item?.fileID, close ? nil : png)
            XCTAssertFalse(preview.failed)
        }
    }

    @MainActor func testLeavingThreadDiscardsLateBytesAndLateError() async {
        for outcome in [Result<SupportSelection, Error>.success(.init(media: .pdf, data: Data([3]))),
                        .failure(URLError(.noPermissionsToReadFile))] {
            let preview = SupportFilePreview(), delayed = DelayedFile()
            let task = preview.open(UUID(), isCurrent: { true }) { _ in try await delayed.read() }
            await delayed.waitForRequest()
            preview.close()
            delayed.finish(outcome)
            await task.value
            XCTAssertNil(preview.item)
            XCTAssertFalse(preview.failed)
        }
    }

    @MainActor func testPermissionReadbackCannotRevokeNewPresentationOfSameFile() async throws {
        let preview = SupportFilePreview(), id = UUID()
        await preview.open(id, isCurrent: { true }) { _ in .init(media: .pdf, data: Data()) }.value
        let old = try XCTUnwrap(preview.item?.id)
        preview.close()
        await preview.open(id, isCurrent: { true }) { _ in .init(media: .pdf, data: Data()) }.value
        let current = try XCTUnwrap(preview.item?.id)
        XCTAssertNotEqual(old, current)
        preview.revoked(old)
        XCTAssertEqual(preview.item?.id, current)
        preview.revoked(current)
        XCTAssertNil(preview.item)
        XCTAssertTrue(preview.failed)
    }

    @MainActor func testPreviewMonitorKeeps5SecondHeadAndRunsImmediateHeadOnMatchingUploadSignal() async {
        let ticketA = UUID()
        let ticketB = UUID()
        let fileId = UUID()

        let driver = MockSseHubDriver()
        let sseStream = driver.enqueueOpen()
        let hub = RealtimeHub(openStream: driver.makeOpener(), clock: FakeRealtimeClock())
        await hub.setSession(RealtimeSessionContext(accountId: "acc-1", principal: "p1", epoch: 1))
        let preSub = Task {
            let s = await hub.subscribe(topic: .learnerBell, key: nil)
            for await _ in s {}
        }
        defer { preSub.cancel() }
        _ = await waitUntilCondition { driver.openCalls.count == 1 }
        sseStream.send(SseFrame(event: "ready"))
        _ = await waitUntilCondition { await hub.health().isHealthy }

        // Case 1: Keeps 5s HEAD even when healthy + immediate HEAD on matching signal -> revoked when HEAD returns false.
        do {
            let clock = FakeRealtimeClock()
            let countLock = NSLock()
            var headCalls = 0
            var revoked = false

            let monitorTask = Task {
                await SupportFilePreviewMonitor.monitor(
                    ticketId: ticketA,
                    fileId: fileId,
                    interval: .seconds(5),
                    clock: clock,
                    realtimeHub: hub,
                    headCheck: {
                        let call = countLock.withLock { () -> Int in
                            headCalls += 1
                            return headCalls
                        }
                        return call < 2 // 1st (5s) ok, 2nd (signal) revoked!
                    },
                    onRevoked: {
                        revoked = true
                    }
                )
            }

            await clock.waitForWaiter()
            await clock.advance(by: .seconds(5))
            let got5sHead = await waitUntilCondition { countLock.withLock { headCalls } == 1 }
            XCTAssertTrue(got5sHead, "D-6: HEAD must still run every 5s when SSE channel is healthy")
            XCTAssertFalse(revoked)

            // Non-matching ticketId ignored.
            sseStream.send(SseFrame(event: "support.upload", key: ticketB.uuidString.lowercased()))
            await clock.settle()
            XCTAssertEqual(countLock.withLock { headCalls }, 1)

            // Matching ticketId triggers immediate HEAD -> returns false -> revokes preview!
            sseStream.send(SseFrame(event: "support.upload", key: ticketA.uuidString.lowercased()))
            await monitorTask.value
            XCTAssertEqual(countLock.withLock { headCalls }, 2)
            XCTAssertTrue(revoked, "Rejected HEAD after support.upload signal must close preview")
        }

        // Case 2: Network error on HEAD closes preview immediately.
        do {
            let clock = FakeRealtimeClock()
            var revoked = false
            let monitorTask = Task {
                await SupportFilePreviewMonitor.monitor(
                    ticketId: ticketA,
                    fileId: fileId,
                    interval: .seconds(5),
                    clock: clock,
                    realtimeHub: hub,
                    headCheck: {
                        throw URLError(.networkConnectionLost)
                    },
                    onRevoked: {
                        revoked = true
                    }
                )
            }
            await clock.waitForWaiter()
            await clock.advance(by: .seconds(5))
            await monitorTask.value
            XCTAssertTrue(revoked, "Network error on HEAD must close preview")
        }
    }

    @MainActor func testPreviewMonitorCancelsImmediatelyWithoutAdvancingClock() async {
        let ticketA = UUID()
        let fileId = UUID()

        let driver = MockSseHubDriver()
        let sseStream = driver.enqueueOpen()
        let hub = RealtimeHub(openStream: driver.makeOpener(), clock: FakeRealtimeClock())
        await hub.setSession(RealtimeSessionContext(accountId: "acc-1", principal: "p1", epoch: 1))
        let preSub = Task {
            let s = await hub.subscribe(topic: .learnerBell, key: nil)
            for await _ in s {}
        }
        defer { preSub.cancel() }
        _ = await waitUntilCondition { driver.openCalls.count == 1 }
        sseStream.send(SseFrame(event: "ready"))
        _ = await waitUntilCondition { await hub.health().isHealthy }

        let clock = FakeRealtimeClock()
        let finished = LockedBox<Bool>(false)
        let monitorTask = Task {
            await SupportFilePreviewMonitor.monitor(
                ticketId: ticketA,
                fileId: fileId,
                interval: .seconds(5),
                clock: clock,
                realtimeHub: hub,
                headCheck: { true },
                onRevoked: {}
            )
            finished.set(true)
        }
        defer {
            monitorTask.cancel()
            Task { await clock.advance(by: .seconds(10)) }
        }

        await clock.waitForWaiter()
        let subAttached = await waitUntilCondition { await hub.subscriberCount() == 2 }
        XCTAssertTrue(subAttached)

        monitorTask.cancel()
        let exitedPromptly = await waitUntilCondition(timeoutSeconds: 0.4) { finished.snapshot() }
        XCTAssertTrue(exitedPromptly, "Cancelling SupportFilePreviewMonitor.monitor must exit immediately without advancing clock")
        XCTAssertEqual(clock.activeWaiterCount, 0, "Cancelled preview monitor must cancel pending 5s sleep immediately")
        let unsubscribed = await waitUntilCondition(timeoutSeconds: 0.4) { await hub.subscriberCount() == 1 }
        XCTAssertTrue(unsubscribed, "Cancelled preview monitor must release its RealtimeHub subscriber immediately")
    }
}
