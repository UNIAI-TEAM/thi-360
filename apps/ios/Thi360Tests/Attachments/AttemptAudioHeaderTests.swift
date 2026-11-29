import Foundation
import HTTPTypes
import XCTest
@testable import Thi360

@MainActor
final class AttemptAudioHeaderTests: XCTestCase {
    private let assetId = "00000000-0000-7000-8000-000000000008"

    private static let responseHeaderCases: [(name: String, headers: HTTPFields)] = [
        ("legacy no-store", [.cacheControl: "private, no-store"]),
        ("R-4 server", [.cacheControl: "private, no-store", .acceptRanges: "bytes"]),
        ("cacheable", [.cacheControl: "private, max-age=1800", .acceptRanges: "bytes"])
    ]

    func testTwoFullBodyPlaysAndAntiSeekUnchangedForEveryServerHeaderVariant() async throws {
        for variant in Self.responseHeaderCases {
            let stack = try AttachmentsTestStack.make()
            defer { stack.cleanup() }
            let payload = try AttachmentsTestResources.silence35sWav()
            try stack.router.configureAsset(assetId: assetId, maxPlays: 2, durationMs: 35_000, audioData: payload)
            stack.router.setAudioResponseHeaders(variant.headers)
            stack.router.enqueue(
                .progress,
                try .fixture(operationId: Operations.updateAudioProgress.id, status: 409, variant: "audio-seek-rejected") { obj in
                    obj["positionMs"] = 9_500
                }
            )

            let ready = await stack.clock.waitUntil { stack.engine.state.activeSessionId != nil }
            XCTAssertTrue(ready, variant.name)

            let playback = FakeAudioPlaybackEngine(durationMs: 35_000, clock: stack.clock)
            let controller = stack.makeController(assetId: assetId, playbackEngine: playback)
            defer { controller.close() }

            controller.onPrimaryAction()
            let playing1 = await stack.clock.waitUntil {
                if case .playing = controller.uiState.playbackState { return true }
                return false
            }
            XCTAssertTrue(playing1, variant.name)

            playback.setManualPositionMs(25_000)
            await stack.clock.advance(by: .seconds(10))
            let snappedBack = await stack.clock.waitUntil { playback.seekCalls == [9_500] }
            XCTAssertTrue(snappedBack, "\(variant.name): anti-seek still snaps back to the server position")

            playback.setManualPositionMs(35_000)
            playback.simulateCompletion()
            let idle = await stack.clock.waitUntil { controller.uiState.playbackState == .idle(playsLeft: 1) }
            XCTAssertTrue(idle, variant.name)

            controller.onPrimaryAction()
            let playing2 = await stack.clock.waitUntil {
                if case .playing = controller.uiState.playbackState { return true }
                return false
            }
            XCTAssertTrue(playing2, variant.name)
            playback.simulateCompletion()
            let exhausted = await stack.clock.waitUntil { controller.uiState.playbackState == .exhausted }
            XCTAssertTrue(exhausted, "\(variant.name): two plays then exhausted")

            let fetches = stack.router.recordedCalls(for: .fetchAudio)
            XCTAssertEqual(fetches.count, 2, "\(variant.name): one full download per play")
            for fetch in fetches {
                XCTAssertNil(fetch.headerValue("Range"), "\(variant.name): audio never requests a byte range")
                XCTAssertEqual(fetch.headerValue("Cache-Control"), "no-store", variant.name)
            }
            XCTAssertEqual(playback.startCalls.map(\.byteCount), [payload.count, payload.count], "\(variant.name): plays from the whole in-memory body")
        }
    }
}
