import Foundation

enum SupportMedia: String, Codable, Sendable {
    case pdf, png, jpeg

    static let maxBytes = 10 * 1024 * 1024
    static let maximumFiles = 3

    static func inspect(bytes: Data, extension ext: String) throws -> Self {
        guard !bytes.isEmpty, bytes.count <= maxBytes else { throw SupportFailure.invalidIntent }
        switch ext.lowercased() {
        case "pdf" where bytes.starts(with: Array("%PDF-".utf8)): return .pdf
        case "png" where bytes.starts(with: [137,80,78,71,13,10,26,10]): return .png
        case "jpeg" where bytes.starts(with: [255,216,255]), "jpg" where bytes.starts(with: [255,216,255]): return .jpeg
        default: throw SupportFailure.invalidIntent
        }
    }
}
