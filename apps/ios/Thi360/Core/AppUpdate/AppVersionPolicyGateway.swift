import Foundation
import OpenAPIRuntime

struct AppVersionPolicy: Equatable, Sendable {
    let minimumBuild: Int64?
    let recommendedBuild: Int64?

    static let unconfigured = AppVersionPolicy(minimumBuild: nil, recommendedBuild: nil)
}

enum AppVersionPolicyGatewayError: Error, Sendable {
    case unexpectedStatus(Int)
    case timedOut
}

protocol AppVersionPolicyGateway: Sendable {
    func fetchPolicy() async throws -> AppVersionPolicy
}

final class OpenAPIAppVersionPolicyGateway: AppVersionPolicyGateway, Sendable {
    private let client: Client

    init(client: Client) {
        self.client = client
    }

    convenience init(apiClient: MobileAPIClient) {
        self.init(client: apiClient.publicClient)
    }

    func fetchPolicy() async throws -> AppVersionPolicy {
        let output = try await client.getAppVersionPolicy(path: .init(platform: .IOS))
        switch output {
        case let .ok(response):
            let payload = try response.body.json
            return AppVersionPolicy(
                minimumBuild: payload.minimumBuild,
                recommendedBuild: payload.recommendedBuild
            )
        case let .badRequest(_):
            throw AppVersionPolicyGatewayError.unexpectedStatus(400)
        case let .unauthorized(_):
            throw AppVersionPolicyGatewayError.unexpectedStatus(401)
        case let .forbidden(_):
            throw AppVersionPolicyGatewayError.unexpectedStatus(403)
        case let .notFound(_):
            throw AppVersionPolicyGatewayError.unexpectedStatus(404)
        case let .conflict(_):
            throw AppVersionPolicyGatewayError.unexpectedStatus(409)
        case let .preconditionFailed(_):
            throw AppVersionPolicyGatewayError.unexpectedStatus(412)
        case let .contentTooLarge(_):
            throw AppVersionPolicyGatewayError.unexpectedStatus(413)
        case let .unprocessableContent(_):
            throw AppVersionPolicyGatewayError.unexpectedStatus(422)
        case let .tooManyRequests(_):
            throw AppVersionPolicyGatewayError.unexpectedStatus(429)
        case let .internalServerError(_):
            throw AppVersionPolicyGatewayError.unexpectedStatus(500)
        case let .badGateway(_):
            throw AppVersionPolicyGatewayError.unexpectedStatus(502)
        case let .undocumented(statusCode, _):
            throw AppVersionPolicyGatewayError.unexpectedStatus(statusCode)
        }
    }
}
