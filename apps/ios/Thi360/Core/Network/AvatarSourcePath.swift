import Foundation

enum AvatarSourcePath {
    private static let prefix = "/api/v1/me/avatar/source/"

    static func extractSourceId(from rawURL: String) -> String? {
        let trimmed = rawURL.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty,
              let components = URLComponents(string: trimmed, encodingInvalidCharacters: false)
        else {
            return nil
        }

        let path: String
        if trimmed.hasPrefix("/") {
            guard !trimmed.hasPrefix("//"), components.scheme == nil, components.host == nil else {
                return nil
            }
            path = components.path
        } else {
            guard let scheme = components.scheme?.lowercased(),
                  scheme == "http" || scheme == "https",
                  let host = components.host,
                  !host.isEmpty
            else {
                return nil
            }
            path = components.path
        }

        guard path.hasPrefix(prefix) else { return nil }
        let id = String(path.dropFirst(prefix.count))
        guard !id.isEmpty,
              !id.contains("/"),
              id.rangeOfCharacter(from: .whitespacesAndNewlines) == nil
        else {
            return nil
        }
        return id
    }
}
