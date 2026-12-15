import Foundation

protocol OpenEnum: RawRepresentable, Codable, Hashable, Sendable, CaseIterable where RawValue == String {
    static var UNKNOWN_DEFAULT: Self { get }
}

extension OpenEnum {
    var isUnknown: Bool {
        self == .UNKNOWN_DEFAULT
    }

    init(from decoder: any Decoder) throws {
        let raw = try decoder.singleValueContainer().decode(String.self)
        self = Self(rawValue: raw) ?? .UNKNOWN_DEFAULT
    }

    func encode(to encoder: any Encoder) throws {
        guard self != .UNKNOWN_DEFAULT else {
            throw EncodingError.invalidValue(
                self,
                EncodingError.Context(
                    codingPath: encoder.codingPath,
                    debugDescription: "Cannot encode unknown enum value \(Self.self).UNKNOWN_DEFAULT"
                )
            )
        }
        var container = encoder.singleValueContainer()
        try container.encode(rawValue)
    }
}
