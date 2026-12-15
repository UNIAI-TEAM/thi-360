import Foundation
import OpenAPIURLSession
import UIKit
import XCTest
@testable import Thi360

@MainActor
final class AvatarEditorModelTests: XCTestCase {
    func testNetworkLossReconcilesBeforeReporting() async throws {
        let initialProfile = AccountProfile(
            username: "student.demo",
            fullName: "Nguyễn Minh Anh",
            email: "student.demo@thi360.vn",
            emailVerified: false,
            phone: "0912345678",
            avatarAssetId: "00000000-0000-7000-8000-000000000001",
            avatarUrl: "/api/v1/avatars/00000000-0000-7000-8000-000000000001",
            avatarSourceUrl: "/api/v1/me/avatar/source/00000000-0000-7000-8000-000000000010",
            avatarFocus: AvatarFocusPoint(x: 0.5, y: 0.5)
        )
        let profileAfterOtherDeviceReplaced = try ProfileFixtureHelper.mutateJSON("me-profile-200-with-avatar-source.json") { dict in
            dict["avatarAssetId"] = "00000000-0000-7000-8000-000000000099"
            dict["avatarUrl"] = "/api/v1/avatars/00000000-0000-7000-8000-000000000099"
            dict["avatarSourceUrl"] = "/api/v1/me/avatar/source/00000000-0000-7000-8000-000000000098"
            dict["avatarFocus"] = ["x": 0.25, "y": 0.75]
        }

        let probe = AvatarEditorURLProtocolHarness()
        defer { probe.reset() }
        probe.setHandler { request in
            let path = request.url?.path ?? ""
            let method = request.httpMethod ?? "GET"
            if method == "PUT", path == "/api/v1/me/avatar/focus" {
                throw URLError(.networkConnectionLost)
            }
            if method == "GET", path == "/api/v1/me/profile" {
                return (200, ["Content-Type": "application/json"], profileAfterOtherDeviceReplaced)
            }
            return (404, ["Content-Type": "application/json"], Data("{}".utf8))
        }

        let service = probe.makeProfileService()
        var recordedOutcome: AvatarEditorOutcome?
        let image = try XCTUnwrap(UIImage(data: ProfileFixtureHelper.makeSamplePNG(width: 200, height: 400)))
        let model = AvatarEditorModel(
            profile: initialProfile,
            sourceImage: image,
            sourceUrl: try XCTUnwrap(initialProfile.avatarSourceUrl),
            assetId: try XCTUnwrap(initialProfile.avatarAssetId),
            profileService: service,
            onComplete: { outcome in
                recordedOutcome = outcome
            }
        )
        model.updateFocus(AvatarFocusPoint(x: 0.25, y: 0.75))

        await model.save()

        XCTAssertEqual(
            probe.requestCount(method: "GET", path: "/api/v1/me/profile"),
            1,
            "Network loss on PUT /api/v1/me/avatar/focus must fetch GET /api/v1/me/profile to reconcile before reporting"
        )
        if case .saved = model.saveState {
            XCTFail("Network loss when another device replaced avatarSourceUrl must never report .saved")
        }
        guard case let .changedElsewhere(reloaded) = recordedOutcome else {
            return XCTFail("Expected .changedElsewhere after reconciling different avatarSourceUrl, got \(String(describing: recordedOutcome))")
        }
        XCTAssertEqual(reloaded.avatarSourceUrl, "/api/v1/me/avatar/source/00000000-0000-7000-8000-000000000098")
    }
}

private final class AvatarEditorURLProtocolHarness: @unchecked Sendable {
    typealias Handler = @Sendable (URLRequest) throws -> (Int, [String: String], Data)

    private final class Box: @unchecked Sendable {
        let lock = NSLock()
        var handler: Handler?
        var requests: [(method: String, path: String, headers: [String: String], body: Data?)] = []
    }

    private static let sharedBox = Box()

    private final class StubURLProtocol: URLProtocol {
        override class func canInit(with request: URLRequest) -> Bool { true }
        override class func canonicalRequest(for request: URLRequest) -> URLRequest { request }

        override func startLoading() {
            let bodyData = readBody(from: request)
            let method = request.httpMethod ?? "GET"
            let path = request.url?.path ?? ""
            let headers = request.allHTTPHeaderFields ?? [:]

            let handler: Handler? = AvatarEditorURLProtocolHarness.sharedBox.lock.withLock {
                AvatarEditorURLProtocolHarness.sharedBox.requests.append((method, path, headers, bodyData))
                return AvatarEditorURLProtocolHarness.sharedBox.handler
            }

            guard let handler, let url = request.url else {
                client?.urlProtocol(self, didFailWithError: URLError(.badURL))
                return
            }

            do {
                let (status, responseHeaders, data) = try handler(request)
                guard let response = HTTPURLResponse(
                    url: url,
                    statusCode: status,
                    httpVersion: "HTTP/1.1",
                    headerFields: responseHeaders
                ) else {
                    client?.urlProtocol(self, didFailWithError: URLError(.badServerResponse))
                    return
                }
                client?.urlProtocol(self, didReceive: response, cacheStoragePolicy: .notAllowed)
                client?.urlProtocol(self, didLoad: data)
                client?.urlProtocolDidFinishLoading(self)
            } catch {
                client?.urlProtocol(self, didFailWithError: error)
            }
        }

        override func stopLoading() {}

        private func readBody(from request: URLRequest) -> Data? {
            if let body = request.httpBody {
                return body
            }
            guard let stream = request.httpBodyStream else { return nil }
            stream.open()
            defer { stream.close() }
            var data = Data()
            var buffer = [UInt8](repeating: 0, count: 4096)
            while stream.hasBytesAvailable {
                let count = stream.read(&buffer, maxLength: buffer.count)
                if count <= 0 { break }
                data.append(buffer, count: count)
            }
            return data
        }
    }

    func setHandler(_ handler: @escaping Handler) {
        Self.sharedBox.lock.withLock {
            Self.sharedBox.requests.removeAll()
            Self.sharedBox.handler = handler
        }
    }

    func reset() {
        Self.sharedBox.lock.withLock {
            Self.sharedBox.requests.removeAll()
            Self.sharedBox.handler = nil
        }
    }

    func requestCount(method: String, path: String) -> Int {
        Self.sharedBox.lock.withLock {
            Self.sharedBox.requests.filter { $0.method == method && $0.path == path }.count
        }
    }

    @MainActor
    func makeProfileService() -> OpenAPIProfileService {
        let config = URLSessionConfiguration.ephemeral
        config.protocolClasses = [StubURLProtocol.self]
        let session = URLSession(configuration: config)
        let transport = URLSessionTransport(configuration: .init(session: session))
        let tokenStore = InMemoryTokenStore(initialTokens: AccountTestFactory.sampleTokens())
        let client = MobileAPIClient(
            serverURL: URL(string: "https://api.thi360.test")!,
            tokenStore: tokenStore,
            transport: transport,
            localeProvider: { .vi }
        )
        return OpenAPIProfileService(apiClient: client)
    }
}

private extension NSLock {
    func withLock<T>(_ body: () -> T) -> T {
        lock()
        defer { unlock() }
        return body()
    }
}
