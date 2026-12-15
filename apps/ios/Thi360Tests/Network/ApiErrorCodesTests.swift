import Foundation
import HTTPTypes
import OpenAPIRuntime
import XCTest
@testable import Thi360

final class ApiErrorCodesTests: XCTestCase {
    func testPublishesErrorCodesToMultipleSubscribersAndIgnoresBlank() async {
        let bus = ApiErrorCodes()
        let firstStream = bus.stream()
        let secondStream = bus.stream()

        let firstTask = Task<[String], Never> {
            var received: [String] = []
            for await code in firstStream {
                received.append(code)
                if received.count == 2 { break }
            }
            return received
        }
        let secondTask = Task<[String], Never> {
            var received: [String] = []
            for await code in secondStream {
                received.append(code)
                if received.count == 2 { break }
            }
            return received
        }

        await Task.yield()
        bus.publish("   ")
        bus.publish("APP_UPDATE_REQUIRED")
        bus.publish("  RATE_LIMITED  ")

        let firstResult = await firstTask.value
        let secondResult = await secondTask.value
        XCTAssertEqual(firstResult, ["APP_UPDATE_REQUIRED", "RATE_LIMITED"])
        XCTAssertEqual(secondResult, ["APP_UPDATE_REQUIRED", "RATE_LIMITED"])
    }

    func testPublishErrorBodyExtractsCodeAndIgnoresInvalidPayloads() {
        let bus = ApiErrorCodes()
        let valid = Data(#"{"code":"APP_UPDATE_REQUIRED","message":"Update","fieldErrors":[],"traceId":"t1"}"#.utf8)
        XCTAssertEqual(bus.publishErrorBody(valid), "APP_UPDATE_REQUIRED")

        let missingCode = Data(#"{"message":"No code"}"#.utf8)
        XCTAssertNil(bus.publishErrorBody(missingCode))

        let blankCode = Data(#"{"code":"   "}"#.utf8)
        XCTAssertNil(bus.publishErrorBody(blankCode))

        let invalidJSON = Data("not json".utf8)
        XCTAssertNil(bus.publishErrorBody(invalidJSON))
        XCTAssertNil(bus.publishErrorBody(Data()))
    }

    func testMiddlewarePublishesErrorCodeWithoutConsumingResponseBody() async throws {
        let bus = ApiErrorCodes()
        let stream = bus.stream()
        let receivedTask = Task<String?, Never> {
            for await code in stream {
                return code
            }
            return nil
        }
        await Task.yield()

        let middleware = AppBuildHeaderMiddleware(
            allowedOrigins: [URL(string: "https://api.thi360.test")!],
            buildInfo: AppBuildInfo(build: 100, version: "1.0.2"),
            apiErrorCodes: bus
        )

        let payload = Data(#"{"code":"APP_UPDATE_REQUIRED","message":"Please update","fieldErrors":[],"traceId":"tr-1"}"#.utf8)
        let request = HTTPRequest(method: .get, scheme: nil, authority: nil, path: "/api/v1/me")
        let (response, responseBody) = try await middleware.intercept(
            request,
            body: nil,
            baseURL: URL(string: "https://api.thi360.test")!,
            operationID: "me"
        ) { _, _, _ in
            (HTTPResponse(status: HTTPResponse.Status(code: 410)), HTTPBody(payload))
        }

        XCTAssertEqual(response.status.code, 410)
        let unwrappedBody = try XCTUnwrap(responseBody)
        let downstreamBytes = try await Data(collecting: unwrappedBody, upTo: 65_536)
        XCTAssertEqual(downstreamBytes, payload)

        let emitted = await receivedTask.value
        XCTAssertEqual(emitted, "APP_UPDATE_REQUIRED")
    }
}
