import Foundation
import OpenAPIURLSession
import XCTest
@testable import Thi360

private final class AutoRetryStartURLProtocol: URLProtocol {
    struct Recorded {
        let method: String
        let path: String
        let idempotencyKey: String?
    }

    typealias Handler = @Sendable (URLRequest, Int) throws -> (HTTPURLResponse, Data)

    private static let lock = NSLock()
    nonisolated(unsafe) private static var handler: Handler?
    nonisolated(unsafe) private static var recorded: [Recorded] = []

    static func install(_ handler: @escaping Handler) {
        lock.withLock {
            self.handler = handler
            recorded = []
        }
    }

    static func reset() {
        lock.withLock {
            handler = nil
            recorded = []
        }
    }

    static var requests: [Recorded] {
        lock.withLock { recorded }
    }

    override class func canInit(with request: URLRequest) -> Bool { true }
    override class func canonicalRequest(for request: URLRequest) -> URLRequest { request }

    override func startLoading() {
        let (handler, startIndex) = Self.lock.withLock { () -> (Handler?, Int) in
            let entry = Recorded(
                method: request.httpMethod ?? "GET",
                path: request.url?.path ?? "",
                idempotencyKey: request.value(forHTTPHeaderField: "Idempotency-Key")
            )
            Self.recorded.append(entry)
            let starts = Self.recorded.filter { $0.method == "POST" && $0.path == "/api/v1/me/attempts" }.count
            return (Self.handler, starts)
        }
        do {
            guard let handler else { throw URLError(.cannotConnectToHost) }
            let (response, data) = try handler(request, startIndex)
            client?.urlProtocol(self, didReceive: response, cacheStoragePolicy: .notAllowed)
            client?.urlProtocol(self, didLoad: data)
            client?.urlProtocolDidFinishLoading(self)
        } catch {
            client?.urlProtocol(self, didFailWithError: error)
        }
    }

    override func stopLoading() {}
}

@MainActor
final class StartCommandAutoRetryTests: XCTestCase {
    override func tearDown() {
        AutoRetryStartURLProtocol.reset()
        super.tearDown()
    }

    func testThreeBusyRestartsThenSuccessSendFourStartsWithFourDistinctKeysAndNeverReuseAbortedIds() async throws {
        let prepareData = try PrepareTestFixtures.loadIndexedData(
            operationId: Operations.prepare.id,
            status: 200,
            variant: "shared"
        )
        let prepared = try PrepareTestFixtures.decodePrepare(from: prepareData)
        var startBodies: [String: Data] = [:]
        var stateBodies: [String: Data] = [:]
        for index in 1...4 {
            let attemptId = "att-\(index)"
            startBodies[attemptId] = try PrepareTestFixtures.makeStartData(status: 202, variant: "starting", attemptId: attemptId)
            // Plan A6 derivation until PERF-3B certifies attempts-detail-200-aborted-generation-busy.json (UNI-2898): mutates only `attemptId` and `abortReason` (STALE_STARTING -> GENERATION_BUSY) on the certified getState `aborted` fixture.
            stateBodies[attemptId] = index < 4
                ? try PrepareTestFixtures.makeAttemptStateData(variant: "aborted", attemptId: attemptId, abortReason: .some("GENERATION_BUSY"))
                : try PrepareTestFixtures.makeAttemptStateData(variant: "in-progress-shared", attemptId: attemptId)
        }
        let starts = startBodies
        let states = stateBodies

        AutoRetryStartURLProtocol.install { request, startIndex in
            let path = request.url?.path ?? ""
            func json(_ status: Int, _ data: Data) -> (HTTPURLResponse, Data) {
                (HTTPURLResponse(url: request.url!, statusCode: status, httpVersion: "HTTP/1.1", headerFields: ["Content-Type": "application/json"])!, data)
            }
            if path.hasSuffix("/prepare") {
                return json(200, prepareData)
            }
            if request.httpMethod == "POST", path == "/api/v1/me/attempts" {
                guard let body = starts["att-\(startIndex)"] else { throw URLError(.badServerResponse) }
                return json(202, body)
            }
            let attemptId = (path as NSString).lastPathComponent
            guard let body = states[attemptId] else { throw URLError(.badServerResponse) }
            return json(200, body)
        }

        let config = URLSessionConfiguration.ephemeral
        config.protocolClasses = [AutoRetryStartURLProtocol.self]
        let tokenStore = InMemoryTokenStore(initialTokens: SessionTokens(
            accessToken: "auto-retry-access",
            refreshToken: "auto-retry-refresh",
            accessExpiresIn: 900,
            refreshExpiresIn: 86_400,
            mustChangePassword: false,
            username: "student.demo",
            accountId: "019320a0-0000-7000-8000-000000000001"
        ))
        let client = MobileAPIClient(
            serverURL: URL(string: "https://api.thi360.test")!,
            tokenStore: tokenStore,
            transport: URLSessionTransport(configuration: .init(session: URLSession(configuration: config))),
            logger: RedactingAppLogger(environment: .dev, sink: InMemoryLogSink()),
            localeProvider: { .vi }
        )

        let clock = VirtualPrepareClock()
        var openedIds: [String] = []
        let vm = PrepareViewModel(
            entitlementId: prepared.entitlementId,
            api: PrepareAPI(apiClient: client),
            clock: clock,
            onOpenAttempt: { openedIds.append($0) }
        )
        defer { vm.clear() }

        await vm.loadIfNeeded()
        await vm.startAttemptAndWait()
        for _ in 0..<160 where openedIds.isEmpty {
            await clock.advance(by: 0.25)
        }

        XCTAssertEqual(openedIds, ["att-4"])
        let requests = AutoRetryStartURLProtocol.requests
        let startRequests = requests.filter { $0.method == "POST" && $0.path == "/api/v1/me/attempts" }
        XCTAssertEqual(startRequests.count, 4)
        let keys = startRequests.compactMap(\.idempotencyKey)
        XCTAssertEqual(keys.count, 4, "Every start carries an Idempotency-Key")
        XCTAssertEqual(Set(keys).count, 4, "Each automatic restart sends a new Idempotency-Key")

        for aborted in ["att-1", "att-2", "att-3"] {
            let afterAbort = requests.drop { $0.path != "/api/v1/me/attempts/\(aborted)" }
                .drop { $0.path == "/api/v1/me/attempts/\(aborted)" }
            XCTAssertFalse(
                afterAbort.contains { $0.path.contains(aborted) },
                "\(aborted) is never polled or reused after it aborted"
            )
        }
    }
}
