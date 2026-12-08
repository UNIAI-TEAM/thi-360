import Foundation

// No credential, holder key or issuer URL is selected by a link, user preference or launch argument.
// Provisioning supplies a signed-bundle plist and the matching P-256 identity in the app's keychain.
struct NativeEnrollment: Decodable, Sendable {
    let apiOrigin: URL
    let issuer: URL
    let certificateSHA256: String

    private enum CodingKeys: String, CodingKey { case apiOrigin, issuer, certificateSHA256 }

    init(from decoder: Decoder) throws {
        let fields = try decoder.container(keyedBy: CodingKeys.self)
        func url(_ key: CodingKeys) throws -> URL {
            let raw = try fields.decode(String.self, forKey: key)
            guard let value = URL(string: raw), Self.origin(value) != nil,
                  value.query == nil, value.fragment == nil else {
                throw DecodingError.dataCorruptedError(forKey: key, in: fields, debugDescription: "Invalid enrollment URL")
            }
            return value
        }
        apiOrigin = try url(.apiOrigin)
        issuer = try url(.issuer)
        certificateSHA256 = try fields.decode(String.self, forKey: .certificateSHA256)
        guard ["", "/"].contains(apiOrigin.path), issuer.scheme == "https",
              certificateSHA256.utf8.count == 64,
              certificateSHA256.utf8.allSatisfy({ (48...57).contains($0) || (97...102).contains($0) }) else {
            throw DecodingError.dataCorruptedError(forKey: .certificateSHA256, in: fields, debugDescription: "Invalid enrollment configuration")
        }
    }

    static func load(for server: URL) -> Self? {
        guard let file = Bundle.main.url(forResource: "NativeEnrollment", withExtension: "plist"),
              let data = try? Data(contentsOf: file),
              let config = try? PropertyListDecoder().decode(Self.self, from: data),
              origin(config.apiOrigin) == origin(server),
              (server.scheme == "https" || ["localhost","127.0.0.1","::1"].contains(server.host)) else { return nil }
        return config
    }

    static func origin(_ url: URL) -> String? {
        guard let scheme = url.scheme?.lowercased(), let host = url.host?.lowercased(),
              ["https","http"].contains(scheme), url.user == nil, url.password == nil else { return nil }
        return "\(scheme)://\(host):\(url.port ?? (scheme == "https" ? 443 : 80))"
    }
}
