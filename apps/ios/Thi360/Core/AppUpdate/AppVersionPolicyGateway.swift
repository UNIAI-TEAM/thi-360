import Foundation

struct AppVersionPolicy: Equatable, Sendable {
    let minimumBuild: Int64?
    let recommendedBuild: Int64?

    static let unconfigured = AppVersionPolicy(minimumBuild: nil, recommendedBuild: nil)
}

protocol AppVersionPolicyGateway: Sendable {
    func fetchPolicy() async throws -> AppVersionPolicy
}
