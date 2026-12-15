import Foundation

enum AiFailureReason: String, Codable, Equatable, Hashable, Sendable {
    case timeout = "TIMEOUT"
    case providerUnavailable = "PROVIDER_UNAVAILABLE"
    case invalidResult = "INVALID_RESULT"
    case sourceUnavailable = "SOURCE_UNAVAILABLE"
    case unknown = "UNKNOWN"

    init(from decoder: Decoder) throws {
        let raw = try decoder.singleValueContainer().decode(String.self)
        self = AiFailureReason(rawValue: raw) ?? .unknown
    }
}

enum AiRefreshAction: String, Codable, Equatable, Hashable, Sendable {
    case create = "CREATE"
    case none = "NONE"
    case unknown = "UNKNOWN"

    init(from decoder: Decoder) throws {
        let raw = try decoder.singleValueContainer().decode(String.self)
        self = AiRefreshAction(rawValue: raw) ?? .unknown
    }
}

enum AiAppStatus: String, CaseIterable, Equatable, Hashable, Sendable {
    case grading
    case analyzing
    case notEnoughData
    case noBenefit
    case paused
    case serviceError

    func title(locale: AppLocale) -> String {
        switch self {
        case .grading:
            AiStrings.text("ai.appStatus.grading", locale: locale)
        case .analyzing:
            AiStrings.text("ai.appStatus.analyzing", locale: locale)
        case .notEnoughData:
            AiStrings.text("ai.appStatus.notEnoughData", locale: locale)
        case .noBenefit:
            AiStrings.text("ai.appStatus.noBenefit", locale: locale)
        case .paused:
            AiStrings.text("ai.appStatus.paused", locale: locale)
        case .serviceError:
            AiStrings.text("ai.appStatus.serviceError", locale: locale)
        }
    }

    func defaultSubtitle(locale: AppLocale) -> String? {
        switch self {
        case .grading:
            AiStrings.text("ai.appStatus.gradingSubtitle", locale: locale)
        case .analyzing:
            AiStrings.text("ai.appStatus.analyzingSubtitle", locale: locale)
        case .notEnoughData:
            nil
        case .noBenefit:
            AiStrings.text("ai.appStatus.noBenefitSubtitle", locale: locale)
        case .paused:
            AiStrings.text("ai.appStatus.pausedSubtitle", locale: locale)
        case .serviceError:
            AiStrings.text("ai.appStatus.serviceErrorSubtitle", locale: locale)
        }
    }
}

struct AiOutput<Content: Equatable & Sendable>: Equatable, Sendable {
    let id: String
    let createdAt: Date?
    let createdAtRaw: String
    let content: Content
    let underReview: Bool

    init(
        id: String,
        createdAt: Date?,
        createdAtRaw: String,
        content: Content,
        underReview: Bool
    ) {
        self.id = id
        self.createdAt = createdAt
        self.createdAtRaw = createdAtRaw
        self.content = content
        self.underReview = underReview
    }
}

extension AiOutput: Decodable where Content: Decodable {
    private enum CodingKeys: String, CodingKey {
        case id
        case createdAt
        case content
        case underReview
    }

    init(from decoder: Decoder) throws {
        let container = try decoder.container(keyedBy: CodingKeys.self)
        id = try container.decode(String.self, forKey: .id)
        createdAtRaw = try container.decode(String.self, forKey: .createdAt)
        createdAt = FlexibleISO8601DateTranscoder.parse(createdAtRaw)
        content = try container.decode(Content.self, forKey: .content)
        underReview = try container.decodeIfPresent(Bool.self, forKey: .underReview) ?? false
    }
}

enum AiBlockState<Content: Equatable & Sendable>: Equatable, Sendable {
    case hidden
    case creatable
    case generating(previous: AiOutput<Content>?)
    case failed(failure: AiFailureReason, previous: AiOutput<Content>?)
    case ready(output: AiOutput<Content>)
    case outdated(previous: AiOutput<Content>, refresh: AiRefreshAction)
    case paused
    case noBenefit
    case mediaUnsupported
    case notEnoughData(reasons: [String])
    case unknown(rawKind: String)

    var displayedOutput: AiOutput<Content>? {
        switch self {
        case let .ready(output):
            output
        case let .generating(previous), let .failed(_, previous):
            previous
        case let .outdated(previous, _):
            previous
        case .hidden, .creatable, .paused, .noBenefit, .mediaUnsupported, .notEnoughData, .unknown:
            nil
        }
    }

    var isGenerating: Bool {
        if case .generating = self { return true }
        return false
    }

    var isUpdatingPrevious: Bool {
        switch self {
        case let .generating(previous):
            previous != nil
        case let .outdated(_, refresh):
            refresh == .create
        default:
            false
        }
    }

    var isFailedWithPrevious: Bool {
        if case let .failed(_, previous) = self {
            return previous != nil
        }
        return false
    }
}

extension AiBlockState: Decodable where Content: Decodable {
    private enum CodingKeys: String, CodingKey {
        case kind
        case output
        case previous
        case failure
        case refresh
        case reasons
    }

    init(from decoder: Decoder) throws {
        let container = try decoder.container(keyedBy: CodingKeys.self)
        let kind = try container.decode(String.self, forKey: .kind)
        switch kind {
        case "Hidden":
            self = .hidden
        case "Creatable":
            self = .creatable
        case "Generating":
            let previous = try container.decodeIfPresent(AiOutput<Content>.self, forKey: .previous)
            self = .generating(previous: previous)
        case "Failed":
            let failure = try container.decode(AiFailureReason.self, forKey: .failure)
            let previous = try container.decodeIfPresent(AiOutput<Content>.self, forKey: .previous)
            self = .failed(failure: failure, previous: previous)
        case "Ready":
            let output = try container.decode(AiOutput<Content>.self, forKey: .output)
            self = .ready(output: output)
        case "Outdated":
            let previous = try container.decode(AiOutput<Content>.self, forKey: .previous)
            let refresh = try container.decode(AiRefreshAction.self, forKey: .refresh)
            self = .outdated(previous: previous, refresh: refresh)
        case "Paused":
            self = .paused
        case "NoBenefit":
            self = .noBenefit
        case "MediaUnsupported":
            self = .mediaUnsupported
        case "NotEnoughData":
            let reasons = try container.decodeIfPresent([String].self, forKey: .reasons) ?? []
            self = .notEnoughData(reasons: reasons)
        default:
            self = .unknown(rawKind: kind)
        }
    }
}

struct AiExplanationContent: Equatable, Hashable, Sendable, Decodable {
    enum Outcome: String, Decodable, Equatable, Hashable, Sendable {
        case wrong = "WRONG"
        case partial = "PARTIAL"
        case correct = "CORRECT"
        case blank = "BLANK"
        case unknown = "UNKNOWN"

        init(from decoder: Decoder) throws {
            let raw = try decoder.singleValueContainer().decode(String.self)
            self = Outcome(rawValue: raw) ?? .unknown
        }
    }

    enum PartStatus: String, Decodable, Equatable, Hashable, Sendable, CaseIterable {
        case correct = "CORRECT"
        case wrong = "WRONG"
        case missing = "MISSING"
        case unknown = "UNKNOWN"

        static let knownCases: [PartStatus] = [.correct, .wrong, .missing]

        init(from decoder: Decoder) throws {
            let raw = try decoder.singleValueContainer().decode(String.self)
            self = PartStatus(rawValue: raw) ?? .unknown
        }
    }

    struct PartItem: Identifiable, Equatable, Hashable, Sendable, Decodable {
        let label: String
        let status: PartStatus
        let note: String

        var id: String { "\(status.rawValue):\(label)" }

        var formattedLabel: String {
            if label.hasSuffix(".") || label.hasSuffix(":") {
                return label
            }
            return "\(label)."
        }

        private enum CodingKeys: String, CodingKey {
            case label
            case status
            case note
        }

        init(label: String, status: PartStatus, note: String) {
            self.label = label
            self.status = status
            self.note = note
        }

        init(from decoder: Decoder) throws {
            let container = try decoder.container(keyedBy: CodingKeys.self)
            label = try container.decode(String.self, forKey: .label).trimmingCharacters(in: .whitespacesAndNewlines)
            status = try container.decode(PartStatus.self, forKey: .status)
            note = try container.decode(String.self, forKey: .note).trimmingCharacters(in: .whitespacesAndNewlines)
        }
    }

    let outcome: Outcome
    let whyCorrect: String?
    let whyChosenWrong: String?
    let basis: String?
    let howToStart: String?
    let howToSolve: String?
    let parts: [PartItem]

    init(
        outcome: Outcome,
        whyCorrect: String? = nil,
        whyChosenWrong: String? = nil,
        basis: String? = nil,
        howToStart: String? = nil,
        howToSolve: String? = nil,
        parts: [PartItem] = []
    ) {
        self.outcome = outcome
        self.whyCorrect = Self.trimmed(whyCorrect)
        self.whyChosenWrong = Self.trimmed(whyChosenWrong)
        self.basis = Self.trimmed(basis)
        self.howToStart = Self.trimmed(howToStart)
        self.howToSolve = Self.trimmed(howToSolve)
        self.parts = parts
    }

    private enum CodingKeys: String, CodingKey {
        case outcome
        case whyCorrect
        case whyChosenWrong
        case basis
        case howToStart
        case howToSolve
        case parts
    }

    init(from decoder: Decoder) throws {
        let container = try decoder.container(keyedBy: CodingKeys.self)
        outcome = try container.decode(Outcome.self, forKey: .outcome)
        whyCorrect = Self.trimmed(try container.decodeIfPresent(String.self, forKey: .whyCorrect))
        whyChosenWrong = Self.trimmed(try container.decodeIfPresent(String.self, forKey: .whyChosenWrong))
        basis = Self.trimmed(try container.decodeIfPresent(String.self, forKey: .basis))
        howToStart = Self.trimmed(try container.decodeIfPresent(String.self, forKey: .howToStart))
        howToSolve = Self.trimmed(try container.decodeIfPresent(String.self, forKey: .howToSolve))
        let rawParts = try container.decodeIfPresent([PartItem].self, forKey: .parts) ?? []
        parts = rawParts.filter { !$0.label.isEmpty && !$0.note.isEmpty }
    }

    private static func trimmed(_ value: String?) -> String? {
        guard let value = value?.trimmingCharacters(in: .whitespacesAndNewlines), !value.isEmpty else {
            return nil
        }
        return value
    }
}

enum AiStrings {
    static let table = "AI"

    static func text(
        _ key: String,
        locale: AppLocale,
        replacements: [String: String] = [:],
        bundle: Bundle = .main
    ) -> String {
        AppStrings.text(key, table: table, locale: locale, replacements: replacements, bundle: bundle)
    }
}

enum AiTimestampFormatter {
    static func format(date: Date?, raw: String) -> String {
        guard let date else { return raw }
        let formatter = DateFormatter()
        formatter.calendar = Calendar(identifier: .gregorian)
        formatter.locale = Locale(identifier: "en_US_POSIX")
        formatter.timeZone = TimeZone(identifier: "Asia/Ho_Chi_Minh")
        formatter.dateFormat = "dd/MM/yyyy '·' HH:mm"
        return formatter.string(from: date)
    }
}
