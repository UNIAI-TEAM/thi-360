import Foundation
import OpenAPIRuntime

protocol AnalysisAPIClient: Sendable {
    func getPracticeAnalysis(
        kind: String?,
        subjectItemId: String?,
        range: AnalysisRange
    ) async throws -> PracticeAnalysisModel

    func getCommentary(
        kind: String,
        subjectItemId: String?,
        range: AnalysisRange
    ) async throws -> AnalysisCommentaryPayload

    func requestCommentary(
        kind: String,
        subjectItemId: String?,
        range: AnalysisRange
    ) async throws -> AnalysisCommentaryPayload

    func recordOutputView(outputId: String) async throws
}

final class AnalysisAPI: AnalysisAPIClient, Sendable {
    private let client: Client
    private let aiAPI: AiAPI

    init(apiClient: MobileAPIClient) {
        self.client = apiClient.authenticatedClient
        self.aiAPI = AiAPI(apiClient: apiClient)
    }

    func getPracticeAnalysis(
        kind: String?,
        subjectItemId: String?,
        range: AnalysisRange
    ) async throws -> PracticeAnalysisModel {
        do {
            let output = try await client.getPracticeAnalysis(
                query: .init(
                    kind: kind,
                    subjectItemId: subjectItemId,
                    range: range.rawValue
                )
            )
            switch output {
            case let .ok(response):
                return try await MobileAPIClient.decodeJSONBody(
                    PracticeAnalysisModel.self,
                    from: try response.body.any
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
            case let .notImplemented(response):
                throw await MobileApiError.decodeErrorBody(statusCode: 501, body: try response.body.any)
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

    func getCommentary(
        kind: String,
        subjectItemId: String?,
        range: AnalysisRange
    ) async throws -> AnalysisCommentaryPayload {
        do {
            let output = try await client.getCommentary(
                query: .init(
                    kind: kind,
                    subjectItemId: subjectItemId,
                    range: range.rawValue
                )
            )
            switch output {
            case let .ok(response):
                return try await MobileAPIClient.decodeJSONBody(
                    AnalysisCommentaryPayload.self,
                    from: try response.body.any
                )
            case let .badRequest(response):
                throw Self.mapApiError(statusCode: 400, dto: try response.body.json)
            case let .unauthorized(response):
                throw Self.mapApiError(statusCode: 401, dto: try response.body.json)
            case let .forbidden(response):
                throw await Self.mapAnyError(statusCode: 403, body: try response.body.any)
            case .notFound:
                throw AiRequestError.notFound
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

    func requestCommentary(
        kind: String,
        subjectItemId: String?,
        range: AnalysisRange
    ) async throws -> AnalysisCommentaryPayload {
        do {
            let output = try await client.requestCommentary(
                query: .init(
                    kind: kind,
                    subjectItemId: subjectItemId,
                    range: range.rawValue
                )
            )
            switch output {
            case let .ok(response):
                return try await MobileAPIClient.decodeJSONBody(
                    AnalysisCommentaryPayload.self,
                    from: try response.body.any
                )
            case let .badRequest(response):
                throw Self.mapApiError(statusCode: 400, dto: try response.body.json)
            case let .unauthorized(response):
                throw Self.mapApiError(statusCode: 401, dto: try response.body.json)
            case let .forbidden(response):
                throw Self.mapApiError(statusCode: 403, dto: try response.body.json)
            case .notFound:
                throw AiRequestError.notFound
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

    func recordOutputView(outputId: String) async throws {
        try await aiAPI.recordOutputView(outputId: outputId)
    }

    private static func mapApiError(statusCode: Int, dto: Components.Schemas.ApiError) -> AiRequestError {
        let apiError = ApiError(
            code: dto.code,
            message: dto.message,
            fieldErrors: dto.fieldErrors.map {
                ApiFieldError(field: $0.field, code: $0.code, message: $0.message)
            },
            traceId: dto.traceId
        )
        return classifyDomainError(statusCode: statusCode, apiError: apiError)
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
        if statusCode == 404 {
            return .notFound
        }
        if statusCode == 409 {
            return .conflict(code: apiError.code)
        }
        return .service(.api(statusCode: statusCode, error: apiError))
    }
}
