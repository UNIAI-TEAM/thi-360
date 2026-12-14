import Foundation
import OpenAPIRuntime

struct PushRegisterPayload: Equatable, Sendable, CustomStringConvertible, CustomDebugStringConvertible {
    let sequence: Int64
    let token: String
    let apnsEnvironment: APSEnvironment
    let appVersion: String?
    let appLocale: AppLocale?

    var description: String {
        "PushRegisterPayload(seq: \(sequence), env: \(apnsEnvironment.rawValue), appVersion: \(appVersion ?? "nil"), locale: \(appLocale?.rawValue ?? "nil"), token: <redacted>)"
    }

    var debugDescription: String { description }
}

enum PushRegisterResult: Equatable, Sendable {
    case registered(version: Int32)
    case stale
    case rejected(statusCode: Int, code: String?)
}

enum PushUnregisterResult: Equatable, Sendable {
    case unregistered
    case rejected(statusCode: Int, code: String?)
}

protocol PushDeviceAPIClient: Sendable {
    func register(installationId: String, payload: PushRegisterPayload) async throws -> PushRegisterResult
    func unregister(installationId: String, registrationVersion: Int32, sequence: Int64) async throws -> PushUnregisterResult
}

final class OpenAPIPushDeviceAPI: PushDeviceAPIClient, Sendable {
    private let client: Client

    init(apiClient: MobileAPIClient) {
        self.client = apiClient.authenticatedClient
    }

    init(client: Client) {
        self.client = client
    }

    func register(installationId: String, payload: PushRegisterPayload) async throws -> PushRegisterResult {
        do {
            let trimmedVersion = payload.appVersion
                .map { String($0.trimmingCharacters(in: .whitespacesAndNewlines).prefix(32)) }
                .flatMap { $0.isEmpty ? nil : $0 }
            let localePayload: Components.Schemas.RegisterPushDeviceRequest.appLocalePayload? = payload.appLocale.map {
                switch $0 {
                case .vi: .vi
                case .en: .en
                }
            }
            let body = Components.Schemas.RegisterPushDeviceRequest(
                apnsEnvironment: payload.apnsEnvironment.apiPayload,
                appLocale: localePayload,
                appVersion: trimmedVersion,
                platform: .IOS,
                sequence: payload.sequence,
                token: payload.token
            )
            let output = try await client.registerMyPushDevice(
                path: .init(installationId: installationId),
                body: .json(body)
            )
            switch output {
            case let .ok(response):
                return .registered(version: try response.body.json.registrationVersion)
            case .conflict:
                return .stale
            case let .badRequest(response):
                let err = try? response.body.json
                return .rejected(statusCode: 400, code: err?.code)
            case let .unauthorized(response):
                let err = try? response.body.json
                return .rejected(statusCode: 401, code: err?.code)
            case let .forbidden(response):
                let err = try? response.body.json
                return .rejected(statusCode: 403, code: err?.code)
            case let .notFound(response):
                throw await MobileApiError.decodeErrorBody(statusCode: 404, body: try response.body.any)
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

    func unregister(installationId: String, registrationVersion: Int32, sequence: Int64) async throws -> PushUnregisterResult {
        do {
            let output = try await client.unregisterMyPushDevice(
                path: .init(installationId: installationId),
                query: .init(registrationVersion: registrationVersion, sequence: sequence)
            )
            switch output {
            case .noContent:
                return .unregistered
            case let .badRequest(response):
                let err = try? response.body.json
                return .rejected(statusCode: 400, code: err?.code)
            case let .unauthorized(response):
                let err = try? response.body.json
                return .rejected(statusCode: 401, code: err?.code)
            case let .forbidden(response):
                let err = try? response.body.json
                return .rejected(statusCode: 403, code: err?.code)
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
