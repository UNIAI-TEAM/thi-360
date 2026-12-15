import Foundation
import HTTPTypes
import OpenAPIRuntime
import OpenAPIURLSession
import XCTest
@testable import Thi360

final class FakeRealtimeClock: RealtimeClock, @unchecked Sendable {
    private struct Waiter {
        let id: UUID
        let duration: Duration?
        let target: Duration
        let continuation: CheckedContinuation<Void, Error>
    }

    private let lock = NSLock()
    private var currentTime: Duration = .zero
    private var waiters: [Waiter] = []
    private var sleepRequests: [Duration] = []

    var now: Duration {
        lock.withLock { currentTime }
    }

    var recordedSleepDurations: [Duration] {
        lock.withLock { sleepRequests }
    }

    var activeWaiterCount: Int {
        lock.withLock { waiters.count }
    }

    func hasActiveWaiter(duration: Duration) -> Bool {
        lock.withLock {
            waiters.contains { $0.duration == duration }
        }
    }

    func sleep(for duration: Duration) async throws {
        guard duration > .zero else { return }
        try await sleepInternal(duration: duration, explicitTarget: nil)
    }

    func sleep(until target: Duration) async throws {
        try await sleepInternal(duration: nil, explicitTarget: target)
    }

    private func sleepInternal(duration: Duration?, explicitTarget: Duration?) async throws {
        let id = UUID()
        enum Action {
            case cancel
            case resume
            case wait
        }
        try await withTaskCancellationHandler {
            try await withCheckedThrowingContinuation { (continuation: CheckedContinuation<Void, Error>) in
                let action: Action = lock.withLock {
                    if Task.isCancelled {
                        return .cancel
                    }
                    let target: Duration
                    if let duration {
                        sleepRequests.append(duration)
                        target = currentTime + duration
                    } else {
                        target = explicitTarget ?? currentTime
                    }
                    if target <= currentTime {
                        return .resume
                    }
                    waiters.append(Waiter(id: id, duration: duration, target: target, continuation: continuation))
                    return .wait
                }
                switch action {
                case .cancel:
                    continuation.resume(throwing: CancellationError())
                case .resume:
                    continuation.resume()
                case .wait:
                    break
                }
            }
        } onCancel: { [weak self] in
            self?.cancelWaiter(id: id)
        }
    }

    func advance(by delta: Duration) async {
        let ready = lock.withLock { () -> [Waiter] in
            currentTime += delta
            let due = waiters.filter { $0.target <= currentTime }
            waiters.removeAll { $0.target <= currentTime }
            return due
        }
        for waiter in ready {
            waiter.continuation.resume()
        }
        await settle()
    }

    func waitForWaiter(count: Int = 1, timeoutNanoseconds: UInt64 = 2_000_000_000) async {
        let deadline = DispatchTime.now().uptimeNanoseconds + timeoutNanoseconds
        while activeWaiterCount < count && DispatchTime.now().uptimeNanoseconds < deadline {
            await Task.yield()
            try? await Task.sleep(nanoseconds: 5_000_000)
        }
    }

    func waitForWaiter(duration: Duration, timeoutNanoseconds: UInt64 = 2_000_000_000) async {
        let deadline = DispatchTime.now().uptimeNanoseconds + timeoutNanoseconds
        while !hasActiveWaiter(duration: duration) && DispatchTime.now().uptimeNanoseconds < deadline {
            await Task.yield()
            try? await Task.sleep(nanoseconds: 5_000_000)
        }
    }

    func settle(turns: Int = 12) async {
        for _ in 0..<turns {
            await Task.yield()
        }
    }

    private func cancelWaiter(id: UUID) {
        let removed: Waiter? = lock.withLock {
            guard let idx = waiters.firstIndex(where: { $0.id == id }) else { return nil }
            return waiters.remove(at: idx)
        }
        removed?.continuation.resume(throwing: CancellationError())
    }
}

final class MockSseStreamController: @unchecked Sendable {
    private let lock = NSLock()
    private var continuation: AsyncThrowingStream<SseFrame, Error>.Continuation?
    private var _isClosed = false
    let stream: AsyncThrowingStream<SseFrame, Error>

    init() {
        var captured: AsyncThrowingStream<SseFrame, Error>.Continuation?
        self.stream = AsyncThrowingStream { continuation in
            captured = continuation
        }
        self.continuation = captured
    }

    var isClosed: Bool {
        lock.withLock { _isClosed }
    }

    func send(_ frame: SseFrame) {
        let cont = lock.withLock { continuation }
        cont?.yield(frame)
    }

    func finish() {
        let cont = lock.withLock { () -> AsyncThrowingStream<SseFrame, Error>.Continuation? in
            _isClosed = true
            let current = continuation
            continuation = nil
            return current
        }
        cont?.finish()
    }

    func fail(_ error: Error) {
        let cont = lock.withLock { () -> AsyncThrowingStream<SseFrame, Error>.Continuation? in
            _isClosed = true
            let current = continuation
            continuation = nil
            return current
        }
        cont?.finish(throwing: error)
    }

    func markClosed() {
        finish()
    }
}

final class MockSseHubDriver: @unchecked Sendable {
    private let lock = NSLock()
    private var results: [@Sendable (RealtimeSessionContext) async throws -> RealtimeStreamOpenResult] = []
    private var _openCalls: [RealtimeSessionContext] = []

    var openCalls: [RealtimeSessionContext] {
        lock.withLock { _openCalls }
    }

    func enqueue(_ handler: @escaping @Sendable (RealtimeSessionContext) async throws -> RealtimeStreamOpenResult) {
        lock.withLock { results.append(handler) }
    }

    func enqueueOpen(
        principal: String? = nil,
        controller: MockSseStreamController = MockSseStreamController()
    ) -> MockSseStreamController {
        enqueue { session in
            .open(
                principal: principal ?? session.principal,
                frames: controller.stream,
                close: { controller.markClosed() }
            )
        }
        return controller
    }

    func makeOpener() -> RealtimeStreamOpener {
        { [weak self] session in
            guard let self else { throw CancellationError() }
            let handler: (@Sendable (RealtimeSessionContext) async throws -> RealtimeStreamOpenResult)? = self.lock.withLock {
                self._openCalls.append(session)
                guard !self.results.isEmpty else { return nil }
                return self.results.removeFirst()
            }
            guard let handler else {
                return .rejected(statusCode: 503, code: nil)
            }
            return try await handler(session)
        }
    }
}

final class MockSSEURLProtocol: URLProtocol {
    typealias Handler = @Sendable (URLRequest, MockSSEURLProtocol) -> Void

    private static let lock = NSLock()
    private static var _handler: Handler?
    private static var _recordedRequests: [URLRequest] = []

    static func configure(handler: @escaping Handler) {
        lock.withLock {
            _handler = handler
            _recordedRequests.removeAll()
        }
    }

    static func reset() {
        lock.withLock {
            _handler = nil
            _recordedRequests.removeAll()
        }
    }

    static var recordedRequests: [URLRequest] {
        lock.withLock { _recordedRequests }
    }

    override class func canInit(with request: URLRequest) -> Bool {
        true
    }

    override class func canonicalRequest(for request: URLRequest) -> URLRequest {
        request
    }

    override func startLoading() {
        let handler: Handler? = Self.lock.withLock {
            Self._recordedRequests.append(request)
            return Self._handler
        }
        handler?(request, self)
    }

    override func stopLoading() {}

    func sendResponse(statusCode: Int, headers: [String: String]) {
        guard let url = request.url,
              let response = HTTPURLResponse(
                  url: url,
                  statusCode: statusCode,
                  httpVersion: "HTTP/1.1",
                  headerFields: headers
              )
        else { return }
        client?.urlProtocol(self, didReceive: response, cacheStoragePolicy: .notAllowed)
    }

    func sendChunk(_ string: String) {
        client?.urlProtocol(self, didLoad: Data(string.utf8))
    }

    func sendData(_ data: Data) {
        client?.urlProtocol(self, didLoad: data)
    }

    func finish() {
        client?.urlProtocolDidFinishLoading(self)
    }

    func fail(_ error: Error) {
        client?.urlProtocol(self, didFailWithError: error)
    }
}

func waitUntilCondition(
    timeoutSeconds: TimeInterval = 2.0,
    condition: @escaping @Sendable () async -> Bool
) async -> Bool {
    let deadline = Date().addingTimeInterval(timeoutSeconds)
    while Date() < deadline {
        if await condition() {
            return true
        }
        try? await Task.sleep(for: .milliseconds(10))
    }
    return await condition()
}

struct UncheckedSendableRef<Value>: @unchecked Sendable {
    let value: Value
}

final class LockedBox<T>: @unchecked Sendable {
    private let lock = NSLock()
    private var value: T

    init(_ value: T) {
        self.value = value
    }

    func snapshot() -> T {
        lock.withLock { value }
    }

    func set(_ next: T) {
        lock.withLock { value = next }
    }

    @discardableResult
    func modify<R>(_ transform: (inout T) -> R) -> R {
        lock.withLock { transform(&value) }
    }

    func append<E>(contentsOf elements: [E]) where T == [E] {
        lock.withLock { value.append(contentsOf: elements) }
    }
}
