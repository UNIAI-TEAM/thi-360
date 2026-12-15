import Foundation
import XCTest
@testable import Thi360

final class AvatarSourcePathTests: XCTestCase {
    func testExtractsSourceIdFromRelativeFullAndQueryURLs() {
        let sourceId = "00000000-0000-7000-8000-000000000002"

        XCTAssertEqual(
            AvatarSourcePath.extractSourceId(from: "/api/v1/me/avatar/source/\(sourceId)"),
            sourceId
        )
        XCTAssertEqual(
            AvatarSourcePath.extractSourceId(from: "  /api/v1/me/avatar/source/\(sourceId) \n"),
            sourceId
        )
        XCTAssertEqual(
            AvatarSourcePath.extractSourceId(from: "https://api.thi360.vn/api/v1/me/avatar/source/\(sourceId)"),
            sourceId
        )
        XCTAssertEqual(
            AvatarSourcePath.extractSourceId(from: "http://localhost:8080/api/v1/me/avatar/source/\(sourceId)"),
            sourceId
        )
        XCTAssertEqual(
            AvatarSourcePath.extractSourceId(from: "/api/v1/me/avatar/source/\(sourceId)?v=2&cache=0#top"),
            sourceId
        )
        XCTAssertEqual(
            AvatarSourcePath.extractSourceId(from: "https://api.thi360.vn/api/v1/me/avatar/source/\(sourceId)?v=2"),
            sourceId
        )
    }

    func testRejectsWrongPrefix() {
        XCTAssertNil(AvatarSourcePath.extractSourceId(from: "/api/v1/avatars/00000000-0000-7000-8000-000000000002"))
        XCTAssertNil(AvatarSourcePath.extractSourceId(from: "/api/v2/me/avatar/source/00000000-0000-7000-8000-000000000002"))
        XCTAssertNil(AvatarSourcePath.extractSourceId(from: "/api/v1/me/avatar/source-other/00000000-0000-7000-8000-000000000002"))
        XCTAssertNil(AvatarSourcePath.extractSourceId(from: "https://api.thi360.vn/api/v1/avatars/00000000-0000-7000-8000-000000000002"))
        XCTAssertNil(AvatarSourcePath.extractSourceId(from: "api/v1/me/avatar/source/00000000-0000-7000-8000-000000000002"))
    }

    func testRejectsMissingId() {
        XCTAssertNil(AvatarSourcePath.extractSourceId(from: ""))
        XCTAssertNil(AvatarSourcePath.extractSourceId(from: "   "))
        XCTAssertNil(AvatarSourcePath.extractSourceId(from: "/api/v1/me/avatar/source/"))
        XCTAssertNil(AvatarSourcePath.extractSourceId(from: "/api/v1/me/avatar/source"))
        XCTAssertNil(AvatarSourcePath.extractSourceId(from: "/api/v1/me/avatar/source/?v=1"))
        XCTAssertNil(AvatarSourcePath.extractSourceId(from: "https://api.thi360.vn/api/v1/me/avatar/source/"))
        XCTAssertNil(AvatarSourcePath.extractSourceId(from: "https://api.thi360.vn/api/v1/me/avatar/source/?v=1"))
    }

    func testRejectsExtraSegmentsAndInvalidURLs() {
        XCTAssertNil(AvatarSourcePath.extractSourceId(from: "/api/v1/me/avatar/source/abc/extra"))
        XCTAssertNil(AvatarSourcePath.extractSourceId(from: "/api/v1/me/avatar/source/abc/"))
        XCTAssertNil(AvatarSourcePath.extractSourceId(from: "https://api.thi360.vn/api/v1/me/avatar/source/abc/extra"))
        XCTAssertNil(AvatarSourcePath.extractSourceId(from: "https://api.thi360.vn/api/v1/me/avatar/source/abc/"))
        XCTAssertNil(AvatarSourcePath.extractSourceId(from: "/api/v1/me/avatar/source/abc%2Fextra"))
        XCTAssertNil(AvatarSourcePath.extractSourceId(from: "//api.thi360.vn/api/v1/me/avatar/source/abc"))
        XCTAssertNil(AvatarSourcePath.extractSourceId(from: "file:///api/v1/me/avatar/source/abc"))
        XCTAssertNil(AvatarSourcePath.extractSourceId(from: "/api/v1/me/avatar/source/abc def"))
    }
}
