import Foundation
import XCTest

final class SupportEvidenceSamplesTests: XCTestCase {
    private func withEvidenceCopy(_ body: (URL) throws -> Void) throws {
        let fm = FileManager.default
        let scratch = fm.temporaryDirectory.appendingPathComponent(UUID().uuidString, isDirectory: true)
        try fm.createDirectory(at: scratch, withIntermediateDirectories: true)
        defer { try? fm.removeItem(at: scratch) }
        let root = try XCTUnwrap(Bundle(for: SupportFlowUITests.self).resourceURL)
        let copy = scratch.appendingPathComponent("evidence", isDirectory: true)
        try fm.copyItem(at: root.appendingPathComponent("evidence", isDirectory: true), to: copy)
        try body(copy)
    }

    func testSeedAndLaterComparisonsKeepGitBytesAfterResourceDirectoryMoves() throws {
        try withEvidenceCopy { directory in
            let samples = try SupportEvidenceSamples(directory: directory)
            let moved = directory.deletingLastPathComponent().appendingPathComponent("retired")
            try FileManager.default.moveItem(at: directory, to: moved)
            for ext in ["pdf", "png"] {
                let name = "sample." + ext
                XCTAssertThrowsError(try Data(contentsOf: directory.appendingPathComponent(name))) {
                    XCTAssertEqual(($0 as NSError).domain, NSCocoaErrorDomain)
                    XCTAssertEqual(($0 as NSError).code, NSFileReadNoSuchFileError)
                }
                let original = try Data(contentsOf: moved.appendingPathComponent(name))
                XCTAssertEqual(try samples.bytes(for: ext), original)
                XCTAssertEqual(try SupportTestInput.sample(ext), original)
            }
        }
    }

    func testRejectsDamagedPNGWhilePreparingThePair() throws {
        try withEvidenceCopy { directory in
            let file = directory.appendingPathComponent("sample.png")
            var bytes = try Data(contentsOf: file)
            bytes.removeLast()
            try bytes.write(to: file)
            XCTAssertThrowsError(try SupportEvidenceSamples(directory: directory)) { error in
                guard case SupportTestInput.Failure.invalid("Fixture digest: png") = error else {
                    return XCTFail("Expected PNG digest rejection, got \(error)")
                }
            }
        }
    }
}
