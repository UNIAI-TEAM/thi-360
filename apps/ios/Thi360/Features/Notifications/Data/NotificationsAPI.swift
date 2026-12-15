import Foundation
import HTTPTypes
import OpenAPIRuntime

private final class NotificationsWireCallContext: @unchecked Sendable {
    private let lock = NSLock()
    private var _rawResponseData: Data?

    var rawResponseData: Data? {
        lock.lock()
        defer { lock.unlock() }
        return _rawResponseData
    }

    func setRawResponseData(_ data: Data) {
        lock.lock()
        _rawResponseData = data
        lock.unlock()
    }
}

private enum NotificationsWireContext {
    @TaskLocal static var current: NotificationsWireCallContext?
}

struct NotificationsWireMiddleware: ClientMiddleware {
    func intercept(
        _ request: HTTPRequest,
        body: HTTPBody?,
        baseURL: URL,
        operationID: String,
        next: @Sendable (HTTPRequest, HTTPBody?, URL) async throws -> (HTTPResponse, HTTPBody?)
    ) async throws -> (HTTPResponse, HTTPBody?) {
        let (response, responseBody) = try await next(request, body, baseURL)
        if let context = NotificationsWireContext.current,
           response.status.code == 200,
           (operationID == Operations.listMyNotifications.id || operationID == Operations.getMyNotification.id),
           let responseBody
        {
            let data = try await Data(collecting: responseBody, upTo: 4_194_304)
            context.setRawResponseData(data)
            return (response, HTTPBody(data))
        }
        return (response, responseBody)
    }
}

protocol NotificationsAPIClient: Sendable {
    func listNotifications(page: Int, size: Int) async throws -> NotificationPage
    func getNotification(id: String) async throws -> StudentNotification
    func unreadCount() async throws -> Int
    func markRead(id: String) async throws
    func markAllRead() async throws
}

final class OpenAPINotificationsAPI: NotificationsAPIClient, Sendable {
    static let supportedKinds = ["ANNOUNCEMENT"]

    private let client: Client
    private let principalProvider: @Sendable () -> String?

    init(apiClient: MobileAPIClient) {
        self.client = apiClient.makeAuthenticatedClient(leadingMiddlewares: [NotificationsWireMiddleware()])
        self.principalProvider = { apiClient.principalStore.current() }
    }

    init(
        client: Client,
        principalProvider: @escaping @Sendable () -> String? = { nil }
    ) {
        self.client = client
        self.principalProvider = principalProvider
    }

    func listNotifications(page: Int, size: Int) async throws -> NotificationPage {
        let context = NotificationsWireCallContext()
        return try await NotificationsWireContext.$current.withValue(context) {
            do {
                let output = try await client.listMyNotifications(
                    query: .init(page: Int32(page), size: Int32(size), supports: Self.supportedKinds)
                )
                switch output {
                case let .ok(response):
                    let dto = try response.body.json
                    if let raw = context.rawResponseData {
                        return try NotificationPage.decode(from: raw)
                    }
                    return NotificationPage(
                        items: [],
                        page: Int(dto.page),
                        size: Int(dto.size),
                        totalItems: Int(dto.totalItems),
                        totalPages: Int(dto.totalPages)
                    )
                case let .badRequest(response):
                    throw await MobileApiError.decodeErrorBody(statusCode: 400, body: try response.body.any)
                case let .unauthorized(response):
                    throw await MobileApiError.decodeErrorBody(statusCode: 401, body: try response.body.any)
                case let .forbidden(response):
                    throw await MobileApiError.decodeErrorBody(statusCode: 403, body: try response.body.any)
                case let .notFound(response):
                    throw await MobileApiError.decodeErrorBody(statusCode: 404, body: try response.body.any)
                case let .conflict(response):
                    throw await MobileApiError.decodeErrorBody(statusCode: 409, body: try response.body.any)
                case let .preconditionFailed(response):
                    throw await MobileApiError.decodeErrorBody(statusCode: 412, body: try response.body.any)
                case let .contentTooLarge(response):
                    throw await MobileApiError.decodeErrorBody(statusCode: 413, body: try response.body.any)
                case let .unprocessableContent(response):
                    throw await MobileApiError.decodeErrorBody(statusCode: 422, body: try response.body.any)
                case let .tooManyRequests(response):
                    throw await MobileApiError.decodeErrorBody(statusCode: 429, body: try response.body.any)
                case let .internalServerError(response):
                    throw await MobileApiError.decodeErrorBody(statusCode: 500, body: try response.body.any)
                case let .badGateway(response):
                    throw await MobileApiError.decodeErrorBody(statusCode: 502, body: try response.body.any)
                case let .undocumented(statusCode, payload):
                    if let body = payload.body {
                        throw await MobileApiError.decodeErrorBody(statusCode: statusCode, body: body)
                    }
                    throw MobileApiError.unexpectedResponse(statusCode: statusCode)
                }
            } catch {
                throw MobileApiError.classify(error)
            }
        }
    }

    func getNotification(id: String) async throws -> StudentNotification {
        let context = NotificationsWireCallContext()
        return try await NotificationsWireContext.$current.withValue(context) {
            do {
                let output = try await client.getMyNotification(path: .init(id: id))
                switch output {
                case let .ok(response):
                    _ = try response.body.json
                    guard let raw = context.rawResponseData else {
                        throw MobileApiError.unexpectedResponse(statusCode: 200)
                    }
                    return try MobileAPIClient.makeJSONDecoder().decode(StudentNotification.self, from: raw)
                case let .badRequest(response):
                    throw await MobileApiError.decodeErrorBody(statusCode: 400, body: try response.body.any)
                case let .unauthorized(response):
                    throw await MobileApiError.decodeErrorBody(statusCode: 401, body: try response.body.any)
                case let .forbidden(response):
                    throw await MobileApiError.decodeErrorBody(statusCode: 403, body: try response.body.any)
                case let .notFound(response):
                    throw MobileApiError.api(statusCode: 404, error: Self.toApiError(try response.body.json))
                case let .conflict(response):
                    throw await MobileApiError.decodeErrorBody(statusCode: 409, body: try response.body.any)
                case let .preconditionFailed(response):
                    throw await MobileApiError.decodeErrorBody(statusCode: 412, body: try response.body.any)
                case let .contentTooLarge(response):
                    throw await MobileApiError.decodeErrorBody(statusCode: 413, body: try response.body.any)
                case let .unprocessableContent(response):
                    throw await MobileApiError.decodeErrorBody(statusCode: 422, body: try response.body.any)
                case let .tooManyRequests(response):
                    throw await MobileApiError.decodeErrorBody(statusCode: 429, body: try response.body.any)
                case let .internalServerError(response):
                    throw await MobileApiError.decodeErrorBody(statusCode: 500, body: try response.body.any)
                case let .badGateway(response):
                    throw await MobileApiError.decodeErrorBody(statusCode: 502, body: try response.body.any)
                case let .undocumented(statusCode, payload):
                    if let body = payload.body {
                        throw await MobileApiError.decodeErrorBody(statusCode: statusCode, body: body)
                    }
                    throw MobileApiError.unexpectedResponse(statusCode: statusCode)
                }
            } catch {
                throw MobileApiError.classify(error)
            }
        }
    }

    func unreadCount() async throws -> Int {
        do {
            let output = try await client.getMyUnreadNotificationCount(
                query: .init(supports: Self.supportedKinds)
            )
            switch output {
            case let .ok(response):
                return max(0, Int(try response.body.json.count))
            case let .badRequest(response):
                throw await MobileApiError.decodeErrorBody(statusCode: 400, body: try response.body.any)
            case let .unauthorized(response):
                throw await MobileApiError.decodeErrorBody(statusCode: 401, body: try response.body.any)
            case let .forbidden(response):
                throw await MobileApiError.decodeErrorBody(statusCode: 403, body: try response.body.any)
            case let .notFound(response):
                throw await MobileApiError.decodeErrorBody(statusCode: 404, body: try response.body.any)
            case let .conflict(response):
                throw await MobileApiError.decodeErrorBody(statusCode: 409, body: try response.body.any)
            case let .preconditionFailed(response):
                throw await MobileApiError.decodeErrorBody(statusCode: 412, body: try response.body.any)
            case let .contentTooLarge(response):
                throw await MobileApiError.decodeErrorBody(statusCode: 413, body: try response.body.any)
            case let .unprocessableContent(response):
                throw await MobileApiError.decodeErrorBody(statusCode: 422, body: try response.body.any)
            case let .tooManyRequests(response):
                throw await MobileApiError.decodeErrorBody(statusCode: 429, body: try response.body.any)
            case let .internalServerError(response):
                throw await MobileApiError.decodeErrorBody(statusCode: 500, body: try response.body.any)
            case let .badGateway(response):
                throw await MobileApiError.decodeErrorBody(statusCode: 502, body: try response.body.any)
            case let .undocumented(statusCode, payload):
                if let body = payload.body {
                    throw await MobileApiError.decodeErrorBody(statusCode: statusCode, body: body)
                }
                throw MobileApiError.unexpectedResponse(statusCode: statusCode)
            }
        } catch {
            throw MobileApiError.classify(error)
        }
    }

    func markRead(id: String) async throws {
        do {
            let output = try await client.markMyNotificationRead(path: .init(id: id))
            switch output {
            case .noContent:
                return
            case let .badRequest(response):
                throw await MobileApiError.decodeErrorBody(statusCode: 400, body: try response.body.any)
            case let .unauthorized(response):
                throw await MobileApiError.decodeErrorBody(statusCode: 401, body: try response.body.any)
            case let .forbidden(response):
                throw await MobileApiError.decodeErrorBody(statusCode: 403, body: try response.body.any)
            case let .notFound(response):
                throw MobileApiError.api(statusCode: 404, error: Self.toApiError(try response.body.json))
            case let .conflict(response):
                throw await MobileApiError.decodeErrorBody(statusCode: 409, body: try response.body.any)
            case let .preconditionFailed(response):
                throw await MobileApiError.decodeErrorBody(statusCode: 412, body: try response.body.any)
            case let .contentTooLarge(response):
                throw await MobileApiError.decodeErrorBody(statusCode: 413, body: try response.body.any)
            case let .unprocessableContent(response):
                throw await MobileApiError.decodeErrorBody(statusCode: 422, body: try response.body.any)
            case let .tooManyRequests(response):
                throw await MobileApiError.decodeErrorBody(statusCode: 429, body: try response.body.any)
            case let .internalServerError(response):
                throw await MobileApiError.decodeErrorBody(statusCode: 500, body: try response.body.any)
            case let .badGateway(response):
                throw await MobileApiError.decodeErrorBody(statusCode: 502, body: try response.body.any)
            case let .undocumented(statusCode, payload):
                if let body = payload.body {
                    throw await MobileApiError.decodeErrorBody(statusCode: statusCode, body: body)
                }
                throw MobileApiError.unexpectedResponse(statusCode: statusCode)
            }
        } catch {
            throw MobileApiError.classify(error)
        }
    }

    func markAllRead() async throws {
        guard let expectedPrincipal = principalProvider()?.trimmingCharacters(in: .whitespacesAndNewlines),
              !expectedPrincipal.isEmpty
        else {
            throw PrincipalError.missingPrincipal
        }
        do {
            let output = try await client.markAllMyNotificationsRead(
                query: .init(supports: Self.supportedKinds, expectedPrincipal: expectedPrincipal)
            )
            switch output {
            case .noContent:
                return
            case let .badRequest(response):
                throw await MobileApiError.decodeErrorBody(statusCode: 400, body: try response.body.any)
            case let .unauthorized(response):
                throw await MobileApiError.decodeErrorBody(statusCode: 401, body: try response.body.any)
            case let .forbidden(response):
                throw await MobileApiError.decodeErrorBody(statusCode: 403, body: try response.body.any)
            case let .notFound(response):
                throw await MobileApiError.decodeErrorBody(statusCode: 404, body: try response.body.any)
            case let .conflict(response):
                throw MobileApiError.api(statusCode: 409, error: Self.toApiError(try response.body.json))
            case let .preconditionFailed(response):
                throw await MobileApiError.decodeErrorBody(statusCode: 412, body: try response.body.any)
            case let .contentTooLarge(response):
                throw await MobileApiError.decodeErrorBody(statusCode: 413, body: try response.body.any)
            case let .unprocessableContent(response):
                throw await MobileApiError.decodeErrorBody(statusCode: 422, body: try response.body.any)
            case let .tooManyRequests(response):
                throw await MobileApiError.decodeErrorBody(statusCode: 429, body: try response.body.any)
            case let .internalServerError(response):
                throw await MobileApiError.decodeErrorBody(statusCode: 500, body: try response.body.any)
            case let .badGateway(response):
                throw await MobileApiError.decodeErrorBody(statusCode: 502, body: try response.body.any)
            case let .undocumented(statusCode, payload):
                if let body = payload.body {
                    throw await MobileApiError.decodeErrorBody(statusCode: statusCode, body: body)
                }
                throw MobileApiError.unexpectedResponse(statusCode: statusCode)
            }
        } catch let error as PrincipalError {
            throw error
        } catch let clientError as ClientError {
            if let principalError = clientError.underlyingError as? PrincipalError {
                throw principalError
            }
            throw MobileApiError.classify(clientError)
        } catch {
            throw MobileApiError.classify(error)
        }
    }

    private static func toApiError(_ response: Components.Schemas.ApiError) -> ApiError {
        ApiError(
            code: response.code,
            message: response.message,
            fieldErrors: response.fieldErrors.map {
                ApiFieldError(field: $0.field, code: $0.code, message: $0.message)
            },
            traceId: response.traceId
        )
    }
}
