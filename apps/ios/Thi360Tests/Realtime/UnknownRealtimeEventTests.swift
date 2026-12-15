import Foundation
import OpenAPIRuntime
import XCTest
@testable import Thi360

final class UnknownRealtimeEventTests: XCTestCase {
    private let session = RealtimeSessionContext(accountId: "acc-V5", principal: "principal-V5", epoch: 1)

    func testSSEParserAndRealtimeHubIgnoreUnknownEventWithoutDroppingConnection() async throws {
        let rawPayload = """
        event: ready
        data: {"ok":true}

        event: future_event_v9
        data: {"topic":"future.topic","key":"123"}

        event: attempt
        data: {"key":"att-1"}

        """

        let parsedFrames = try await collectFrames(from: rawPayload)
        XCTAssertEqual(parsedFrames.map(\.event), ["ready", "future_event_v9", "attempt"])

        let clock = FakeRealtimeClock()
        let driver = MockSseHubDriver()
        let stream1 = driver.enqueueOpen()

        let hub = RealtimeHub(openStream: driver.makeOpener(), clock: clock, initiallyForeground: true)
        await hub.setSession(session)

        let received = LockedBox<[SyncReason]>([])
        let subTask = Task {
            let stream = await hub.subscribe(topic: .attempt, key: "att-1")
            for await reasons in stream {
                received.append(contentsOf: reasons)
            }
        }
        defer { subTask.cancel() }

        let opened = await waitUntilCondition { driver.openCalls.count == 1 }
        XCTAssertTrue(opened)

        // Feed ready -> unknown event -> known attempt event into the live hub.
        stream1.send(parsedFrames[0])
        let healthy = await waitUntilCondition { await hub.health().isHealthy }
        XCTAssertTrue(healthy)

        stream1.send(parsedFrames[1])
        await clock.settle()
        XCTAssertEqual(driver.openCalls.count, 1, "Unknown SSE event must NOT trigger reconnect")
        XCTAssertFalse(stream1.isClosed, "Unknown SSE event must NOT close active stream")
        let stillHealthy = await hub.health().isHealthy
        XCTAssertTrue(stillHealthy)

        stream1.send(parsedFrames[2])
        let delivered = await waitUntilCondition {
            received.snapshot().contains(.event(key: "att-1"))
        }
        XCTAssertTrue(delivered, "Known SSE event after unknown event must still be delivered")
        XCTAssertEqual(driver.openCalls.count, 1)
    }

    private func collectFrames(from text: String) async throws -> [SseFrame] {
        let body = HTTPBody(Data(text.utf8))
        var result: [SseFrame] = []
        for try await frame in SSEParser.frames(from: body) {
            result.append(frame)
        }
        return result
    }
}
