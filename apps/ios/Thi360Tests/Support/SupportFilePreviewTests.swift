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
}
