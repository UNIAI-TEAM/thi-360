import Foundation
import OpenAPIRuntime

protocol PaymentGateway: Sendable {
    func listOrders(page: Int, size: Int) async throws -> Components.Schemas.PageResponseOrderSummary
    func getOrder(orderCode: String) async throws -> Components.Schemas.OrderDetail
    func cancelOrder(orderCode: String, idempotencyKey: String) async throws -> Components.Schemas.OrderDetail
}

final class OpenApiPaymentGateway: PaymentGateway, Sendable {
    private let authenticatedClient: Client

    init(authenticatedClient: Client) {
        self.authenticatedClient = authenticatedClient
    }

    convenience init(apiClient: MobileAPIClient) {
        self.init(authenticatedClient: apiClient.authenticatedClient)
    }

    func listOrders(page: Int, size: Int) async throws -> Components.Schemas.PageResponseOrderSummary {
        do {
            let output = try await authenticatedClient.listMyOrders(
                query: .init(page: Int32(page), size: Int32(size))
            )
            switch output {
            case let .ok(response):
                return try response.body.json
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
            case let .gone(response):
                throw await MobileApiError.decodeErrorBody(statusCode: 410, body: try response.body.any)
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
            case let .notImplemented(response):
                throw await MobileApiError.decodeErrorBody(statusCode: 501, body: try response.body.any)
            case let .badGateway(response):
                throw await MobileApiError.decodeErrorBody(statusCode: 502, body: try response.body.any)
            case let .undocumented(statusCode, payload):
                throw await Self.decodeOptionalError(statusCode: statusCode, body: payload.body)
            }
        } catch let clientError as ClientError {
            if let statusCode = clientError.response?.status.code {
                throw MobileApiError.unexpectedResponse(statusCode: statusCode)
            }
            throw MobileApiError.classify(clientError)
        } catch {
            throw MobileApiError.classify(error)
        }
    }

    func getOrder(orderCode: String) async throws -> Components.Schemas.OrderDetail {
        do {
            let output = try await authenticatedClient.getMyOrder(path: .init(code: orderCode))
            switch output {
            case let .ok(response):
                return try response.body.json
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
            case let .gone(response):
                throw await MobileApiError.decodeErrorBody(statusCode: 410, body: try response.body.any)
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
            case let .notImplemented(response):
                throw await MobileApiError.decodeErrorBody(statusCode: 501, body: try response.body.any)
            case let .badGateway(response):
                throw await MobileApiError.decodeErrorBody(statusCode: 502, body: try response.body.any)
            case let .undocumented(statusCode, payload):
                throw await Self.decodeOptionalError(statusCode: statusCode, body: payload.body)
            }
        } catch let clientError as ClientError {
            if let statusCode = clientError.response?.status.code {
                throw MobileApiError.unexpectedResponse(statusCode: statusCode)
            }
            throw MobileApiError.classify(clientError)
        } catch {
            throw MobileApiError.classify(error)
        }
    }

    func cancelOrder(orderCode: String, idempotencyKey: String) async throws -> Components.Schemas.OrderDetail {
        do {
            let output = try await authenticatedClient.cancelMyOrder(
                path: .init(code: orderCode),
                headers: .init(Idempotency_hyphen_Key: idempotencyKey)
            )
            switch output {
            case let .ok(response):
                return try response.body.json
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
            case let .gone(response):
                throw await MobileApiError.decodeErrorBody(statusCode: 410, body: try response.body.any)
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
            case let .notImplemented(response):
                throw await MobileApiError.decodeErrorBody(statusCode: 501, body: try response.body.any)
            case let .badGateway(response):
                throw await MobileApiError.decodeErrorBody(statusCode: 502, body: try response.body.any)
            case let .undocumented(statusCode, payload):
                throw await Self.decodeOptionalError(statusCode: statusCode, body: payload.body)
            }
        } catch let clientError as ClientError {
            if let statusCode = clientError.response?.status.code {
                throw MobileApiError.unexpectedResponse(statusCode: statusCode)
            }
            throw MobileApiError.classify(clientError)
        } catch {
            throw MobileApiError.classify(error)
        }
    }

    private static func decodeOptionalError(statusCode: Int, body: HTTPBody?) async -> MobileApiError {
        if let body {
            return await MobileApiError.decodeErrorBody(statusCode: statusCode, body: body)
        }
        return .unexpectedResponse(statusCode: statusCode)
    }
}
