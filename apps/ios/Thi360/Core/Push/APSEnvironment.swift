import Foundation

enum APSEnvironment: String, Codable, Equatable, Hashable, Sendable {
    case development
    case production

    var apiPayload: Components.Schemas.RegisterPushDeviceRequest.apnsEnvironmentPayload {
        switch self {
        case .development: .development
        case .production: .production
        }
    }
}

protocol APSEnvironmentReading: Sendable {
    func read() -> APSEnvironment?
}

struct BundleAPSEnvironmentReader: APSEnvironmentReading {
    static let infoPlistKey = "Thi360APSEnvironment"

    private let infoDictionaryProvider: @Sendable () -> [String: Any]?
    private let logger: RedactingAppLogger

    init(
        infoDictionaryProvider: @escaping @Sendable () -> [String: Any]? = { Bundle.main.infoDictionary },
        logger: RedactingAppLogger = RedactingAppLogger()
    ) {
        self.infoDictionaryProvider = infoDictionaryProvider
        self.logger = logger
    }

    init(
        infoDictionary: [String: Any]?,
        logger: RedactingAppLogger = RedactingAppLogger()
    ) {
        let extracted = infoDictionary?[Self.infoPlistKey] as? String
        self.infoDictionaryProvider = { extracted.map { [Self.infoPlistKey: $0] } }
        self.logger = logger
    }

    func read() -> APSEnvironment? {
        let raw = (infoDictionaryProvider()?[Self.infoPlistKey] as? String)?
            .trimmingCharacters(in: .whitespacesAndNewlines)
            .lowercased()
        guard let raw, let parsed = APSEnvironment(rawValue: raw) else {
            logger.log(.warning, category: "push", message: "aps_environment_unknown")
            return nil
        }
        return parsed
    }
}
