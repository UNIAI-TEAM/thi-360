import Foundation

enum LegacyPaymentReturnLink {
    static let path = "/checkout/result/app"

    static func matches(_ url: URL, environment: AppEnvironment) -> Bool {
        guard let allowedHost = environment.webBaseURL.host?.lowercased(),
              !allowedHost.isEmpty,
              let components = URLComponents(url: url, resolvingAgainstBaseURL: false),
              components.user == nil,
              components.password == nil,
              let scheme = components.scheme?.lowercased(),
              components.host?.lowercased() == allowedHost,
              components.path == path
        else {
            return false
        }
        switch environment.kind {
        case .demo:
            return scheme == "https"
        case .dev:
            return scheme == "https" || scheme == "http"
        }
    }
}
