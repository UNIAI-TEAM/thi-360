import Foundation
import HTTPTypes
import OpenAPIRuntime

enum SSEClient {
    static func makeOpener(apiClient: MobileAPIClient) -> RealtimeStreamOpener {
        { session in
            try await openStream(apiClient: apiClient, session: session)
        }
    }

    static func openStream(
        apiClient: MobileAPIClient,
        session: RealtimeSessionContext
    ) async throws -> RealtimeStreamOpenResult {
        let client = apiClient.makeRealtimeClient(account: session.accountId)
        let headerBox = PrincipalHeaderBox()

        do {
            let output = try await PrincipalHeaderCapture.$box.withValue(headerBox) {
                try await client.streamMyEvents()
            }
            switch output {
            case let .ok(response):
                let capturedPrincipal = headerBox.value?.trimmingCharacters(in: .whitespacesAndNewlines)
                if !session.principal.isEmpty {
                    guard let capturedPrincipal, !capturedPrincipal.isEmpty else {
                        // A 200 stream without Thi360-Principal (e.g. proxy/captive portal) is a transport error, not a principal mismatch.
                        return .rejected(statusCode: 502, code: "MISSING_SSE_PRINCIPAL")
                    }
                    if capturedPrincipal != session.principal {
                        apiClient.principalStore.reportMismatch(
                            expected: session.principal,
                            received: capturedPrincipal,
                            requestEpoch: session.epoch
                        )
                        return .mismatch
                    }
                }
                let body = try response.body.text_event_hyphen_stream
                let stream = SSEParser.frames(from: body)
                let closeBox = StreamCloseBox()
                let wrapped = AsyncThrowingStream<SseFrame, Error> { continuation in
                    let forwardTask = Task {
                        do {
                            for try await frame in stream {
                                try Task.checkCancellation()
                                continuation.yield(frame)
                            }
                            continuation.finish()
                        } catch is CancellationError {
                            continuation.finish()
                        } catch {
                            continuation.finish(throwing: error)
                        }
                    }
                    closeBox.setCancel {
                        forwardTask.cancel()
                    }
                    continuation.onTermination = { _ in
                        forwardTask.cancel()
                    }
                }
                return .open(
                    principal: capturedPrincipal,
                    frames: wrapped,
                    close: { closeBox.cancel() }
                )

            case let .unauthorized(response):
                let code = await extractErrorCode(from: try? response.body.json)
                return .rejected(statusCode: 401, code: code)

            case let .forbidden(response):
                let code = await extractErrorCode(from: try? response.body.json)
                return .rejected(statusCode: 403, code: code)

            case .badRequest:
                return .rejected(statusCode: 400, code: nil)
            case .notFound:
                return .rejected(statusCode: 404, code: nil)
            case .conflict:
                return .rejected(statusCode: 409, code: nil)
            case .preconditionFailed:
                return .rejected(statusCode: 412, code: nil)
            case .contentTooLarge:
                return .rejected(statusCode: 413, code: nil)
            case .unprocessableContent:
                return .rejected(statusCode: 422, code: nil)
            case .tooManyRequests:
                return .rejected(statusCode: 429, code: nil)
            case .internalServerError:
                return .rejected(statusCode: 500, code: nil)
            case .badGateway:
                return .rejected(statusCode: 502, code: nil)
            case let .undocumented(statusCode, _):
                return .rejected(statusCode: statusCode, code: nil)
            }
        } catch is CancellationError {
            throw CancellationError()
        } catch let error as PrincipalError {
            switch error {
            case .mismatch:
                return .mismatch
            case .staleSessionEpoch, .missingPrincipal:
                throw CancellationError()
            }
        } catch let clientError as ClientError {
            if let principalError = clientError.underlyingError as? PrincipalError {
                switch principalError {
                case .mismatch:
                    return .mismatch
                case .staleSessionEpoch, .missingPrincipal:
                    throw CancellationError()
                }
            }
            if clientError.underlyingError is CancellationError {
                throw CancellationError()
            }
            throw MobileApiError.classify(clientError)
        } catch {
            throw MobileApiError.classify(error)
        }
    }

    private static func extractErrorCode(from apiError: Components.Schemas.ApiError?) async -> String? {
        apiError?.code
    }
}

private final class StreamCloseBox: @unchecked Sendable {
    private let lock = NSLock()
    private var cancelled = false
    private var cancelHandler: (@Sendable () -> Void)?

    func setCancel(_ handler: @escaping @Sendable () -> Void) {
        let shouldCancelImmediately = lock.withLock { () -> Bool in
            if cancelled {
                return true
            }
            cancelHandler = handler
            return false
        }
        if shouldCancelImmediately {
            handler()
        }
    }

    func cancel() {
        let handler = lock.withLock { () -> (@Sendable () -> Void)? in
            cancelled = true
            let current = cancelHandler
            cancelHandler = nil
            return current
        }
        handler?()
    }
}
