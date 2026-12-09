import Foundation
import OpenAPIRuntime

struct AttemptExplanationsPayload: Equatable, Sendable {
    let attemptId: String
    let locale: String
    let statesByItemId: [String: AiBlockState<AiExplanationContent>]
    let orderedItemIds: [String]
}

enum AiRequestError: Error, Equatable, Sendable {
    case benefitNotIncluded(code: String)
    case mediaNotSupported(code: String)
    case notFound
    case conflict(code: String)
    case service(MobileApiError)
}

protocol AiAPIClient: Sendable {
    func listAttemptExplanations(attemptId: String) async throws -> AttemptExplanationsPayload
    func requestAttemptItemExplanation(attemptId: String, itemId: String) async throws -> AiBlockState<AiExplanationContent>
    func recordOutputView(outputId: String) async throws
}

final class AiAPI: AiAPIClient, Sendable {
    private struct WireAttemptExplanationsResponse: Decodable {
        let attemptId: String
        let locale: String
        let items: [WireItemExplanation]
    }

    private struct WireItemExplanation: Decodable {
        let itemId: String
        let state: AiBlockState<AiExplanationContent>
    }

    private let client: Client

    init(apiClient: MobileAPIClient) {
        self.client = apiClient.authenticatedClient
    }

    init(client: Client) {
        self.client = client
    }

    func listAttemptExplanations(attemptId: String) async throws -> AttemptExplanationsPayload {
        do {
            let output = try await client.listAttemptAiExplanations(path: .init(attemptId: attemptId))
            switch output {
            case let .ok(response):
                let wire = try await MobileAPIClient.decodeJSONBody(
                    WireAttemptExplanationsResponse.self,
                    from: try response.body.any
                )
                var statesByItemId: [String: AiBlockState<AiExplanationContent>] = [:]
                statesByItemId.reserveCapacity(wire.items.count)
                var orderedIds: [String] = []
                orderedIds.reserveCapacity(wire.items.count)
                for item in wire.items {
                    statesByItemId[item.itemId] = item.state
                    orderedIds.append(item.itemId)
                }
                return AttemptExplanationsPayload(
                    attemptId: wire.attemptId,
                    locale: wire.locale,
                    statesByItemId: statesByItemId,
                    orderedItemIds: orderedIds
                )
            case let .forbidden(response):
                throw Self.mapApiError(statusCode: 403, dto: try response.body.json)
            case .notFound:
                throw AiRequestError.notFound
            case let .conflict(response):
                throw Self.mapApiError(statusCode: 409, dto: try response.body.json)
            case let .badRequest(response):
                throw await Self.mapAnyError(statusCode: 400, body: try response.body.any)
            case let .unauthorized(response):
                throw Self.mapApiError(statusCode: 401, dto: try response.body.json)
            case let .preconditionFailed(response):
                throw await Self.mapAnyError(statusCode: 412, body: try response.body.any)
            case let .contentTooLarge(response):
                throw await Self.mapAnyError(statusCode: 413, body: try response.body.any)
            case let .unprocessableContent(response):
                throw await Self.mapAnyError(statusCode: 422, body: try response.body.any)
            case let .tooManyRequests(response):
                throw await Self.mapAnyError(statusCode: 429, body: try response.body.any)
            case let .internalServerError(response):
                throw await Self.mapAnyError(statusCode: 500, body: try response.body.any)
            case let .notImplemented(response):
                throw await Self.mapAnyError(statusCode: 501, body: try response.body.any)
            case let .badGateway(response):
                throw await Self.mapAnyError(statusCode: 502, body: try response.body.any)
            case let .undocumented(statusCode, payload):
                throw await Self.mapOptionalError(statusCode: statusCode, body: payload.body)
            }
        } catch let error as AiRequestError {
            throw error
        } catch {
            throw AiRequestError.service(MobileApiError.classify(error))
        }
    }

    func requestAttemptItemExplanation(
        attemptId: String,
        itemId: String
    ) async throws -> AiBlockState<AiExplanationContent> {
        do {
            let output = try await client.requestAttemptItemAiExplanation(
                path: .init(attemptId: attemptId, itemId: itemId)
            )
            switch output {
            case let .ok(response):
                return try await MobileAPIClient.decodeJSONBody(
                    AiBlockState<AiExplanationContent>.self,
                    from: try response.body.any
                )
            case let .forbidden(response):
                throw Self.mapApiError(statusCode: 403, dto: try response.body.json)
            case .notFound:
                throw AiRequestError.notFound
            case let .conflict(response):
                throw Self.mapApiError(statusCode: 409, dto: try response.body.json)
            case let .badRequest(response):
                throw await Self.mapAnyError(statusCode: 400, body: try response.body.any)
            case let .unauthorized(response):
                throw Self.mapApiError(statusCode: 401, dto: try response.body.json)
            case let .preconditionFailed(response):
                throw await Self.mapAnyError(statusCode: 412, body: try response.body.any)
            case let .contentTooLarge(response):
                throw await Self.mapAnyError(statusCode: 413, body: try response.body.any)
            case let .unprocessableContent(response):
                throw await Self.mapAnyError(statusCode: 422, body: try response.body.any)
            case let .tooManyRequests(response):
                throw await Self.mapAnyError(statusCode: 429, body: try response.body.any)
            case let .internalServerError(response):
                throw await Self.mapAnyError(statusCode: 500, body: try response.body.any)
            case let .notImplemented(response):
                throw await Self.mapAnyError(statusCode: 501, body: try response.body.any)
            case let .badGateway(response):
                throw await Self.mapAnyError(statusCode: 502, body: try response.body.any)
            case let .undocumented(statusCode, payload):
                throw await Self.mapOptionalError(statusCode: statusCode, body: payload.body)
            }
        } catch let error as AiRequestError {
            throw error
        } catch {
            throw AiRequestError.service(MobileApiError.classify(error))
        }
    }

    func recordOutputView(outputId: String) async throws {
        guard Self.isValidPathIdentifier(outputId) else {
            throw AiRequestError.notFound
        }
        do {
            let output = try await client.recordAiOutputView(path: .init(outputId: outputId))
            switch output {
            case .noContent:
                return
            case .notFound:
                throw AiRequestError.notFound
            case let .unauthorized(response):
                throw Self.mapApiError(statusCode: 401, dto: try response.body.json)
            case let .forbidden(response):
                throw await Self.mapAnyError(statusCode: 403, body: try response.body.any)
            case let .badRequest(response):
                throw await Self.mapAnyError(statusCode: 400, body: try response.body.any)
            case let .conflict(response):
                throw await Self.mapAnyError(statusCode: 409, body: try response.body.any)
            case let .preconditionFailed(response):
                throw await Self.mapAnyError(statusCode: 412, body: try response.body.any)
            case let .contentTooLarge(response):
                throw await Self.mapAnyError(statusCode: 413, body: try response.body.any)
            case let .unprocessableContent(response):
                throw await Self.mapAnyError(statusCode: 422, body: try response.body.any)
            case let .tooManyRequests(response):
                throw await Self.mapAnyError(statusCode: 429, body: try response.body.any)
            case let .internalServerError(response):
                throw await Self.mapAnyError(statusCode: 500, body: try response.body.any)
            case let .notImplemented(response):
                throw await Self.mapAnyError(statusCode: 501, body: try response.body.any)
            case let .badGateway(response):
                throw await Self.mapAnyError(statusCode: 502, body: try response.body.any)
            case let .undocumented(statusCode, payload):
                throw await Self.mapOptionalError(statusCode: statusCode, body: payload.body)
            }
        } catch let error as AiRequestError {
            throw error
        } catch {
            throw AiRequestError.service(MobileApiError.classify(error))
        }
    }

    static func isValidPathIdentifier(_ value: String) -> Bool {
        let trimmed = value.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty, trimmed != ".", trimmed != ".." else { return false }
        let forbidden = CharacterSet.whitespacesAndNewlines.union(CharacterSet(charactersIn: "/?#\\"))
        return trimmed.rangeOfCharacter(from: forbidden) == nil
    }

    private static func mapApiError(statusCode: Int, dto: Components.Schemas.ApiError) -> AiRequestError {
        let error = ApiError(
            code: dto.code,
            message: dto.message,
            fieldErrors: dto.fieldErrors.map {
                ApiFieldError(field: $0.field, code: $0.code, message: $0.message)
            },
            traceId: dto.traceId
        )
        return classifyDomainError(statusCode: statusCode, apiError: error)
    }

    private static func mapAnyError(statusCode: Int, body: HTTPBody) async -> AiRequestError {
        let mobileError = await MobileApiError.decodeErrorBody(statusCode: statusCode, body: body)
        if case let .api(codeStatus, apiError) = mobileError {
            return classifyDomainError(statusCode: codeStatus, apiError: apiError)
        }
        return .service(mobileError)
    }

    private static func mapOptionalError(statusCode: Int, body: HTTPBody?) async -> AiRequestError {
        if let body {
            return await mapAnyError(statusCode: statusCode, body: body)
        }
        if statusCode == 404 {
            return .notFound
        }
        return .service(.unexpectedResponse(statusCode: statusCode))
    }

    private static func classifyDomainError(statusCode: Int, apiError: ApiError) -> AiRequestError {
        if statusCode == 403 && apiError.code == "AI_BENEFIT_NOT_INCLUDED" {
            return .benefitNotIncluded(code: apiError.code)
        }
        if statusCode == 409 && apiError.code == "AI_MEDIA_NOT_SUPPORTED" {
            return .mediaNotSupported(code: apiError.code)
        }
        if statusCode == 404 {
            return .notFound
        }
        if statusCode == 409 {
            return .conflict(code: apiError.code)
        }
        return .service(.api(statusCode: statusCode, error: apiError))
    }
}
