import Foundation

enum AnalysisRange: String, CaseIterable, Codable, Equatable, Hashable, Sendable, Identifiable {
    case d30 = "D30"
    case d90 = "D90"
    case all = "ALL"

    var id: String { rawValue }

    func title(locale: AppLocale) -> String {
        switch self {
        case .d30:
            AnalysisStrings.text("analysis.range.D30", locale: locale)
        case .d90:
            AnalysisStrings.text("analysis.range.D90", locale: locale)
        case .all:
            AnalysisStrings.text("analysis.range.ALL", locale: locale)
        }
    }
}

struct AnalysisRouteTarget: Equatable, Hashable, Sendable {
    let kindCode: String?
    let subjectCode: String?
    let subjectItemId: String?
    let range: AnalysisRange?

    init(
        kindCode: String? = nil,
        subjectCode: String? = nil,
        subjectItemId: String? = nil,
        range: AnalysisRange? = nil
    ) {
        self.kindCode = Self.trimmed(kindCode)
        self.subjectCode = Self.trimmed(subjectCode)
        self.subjectItemId = Self.trimmed(subjectItemId)
        self.range = range
    }

    private static func trimmed(_ value: String?) -> String? {
        guard let value = value?.trimmingCharacters(in: .whitespacesAndNewlines), !value.isEmpty else {
            return nil
        }
        return value
    }
}

enum AnalysisLabelCode: String, Codable, Equatable, Hashable, Sendable, CaseIterable {
    case noData = "NO_DATA"
    case notEnough = "NOT_ENOUGH"
    case strength = "STRENGTH"
    case needsWork = "NEEDS_WORK"
    case neutral = "NEUTRAL"

    init(from decoder: Decoder) throws {
        let raw = try decoder.singleValueContainer().decode(String.self)
        self = AnalysisLabelCode(rawValue: raw) ?? .neutral
    }
}

enum AnalysisPracticeStatus: String, Codable, Equatable, Hashable, Sendable {
    case practiced = "PRACTICED"
    case unpracticed = "UNPRACTICED"
    case notEnoughSample = "NOT_ENOUGH_SAMPLE"

    init(from decoder: Decoder) throws {
        let raw = try decoder.singleValueContainer().decode(String.self)
        self = AnalysisPracticeStatus(rawValue: raw) ?? .notEnoughSample
    }
}

enum AnalysisCompetencyLevelCode: String, Codable, Equatable, Hashable, Sendable, CaseIterable {
    case excellent = "EXCELLENT"
    case good = "GOOD"
    case fair = "FAIR"
    case average = "AVERAGE"
    case weak = "WEAK"
    case veryWeak = "VERY_WEAK"
    case notEnough = "NOT_ENOUGH"

    init(from decoder: Decoder) throws {
        let raw = try decoder.singleValueContainer().decode(String.self)
        self = AnalysisCompetencyLevelCode(rawValue: raw) ?? .notEnough
    }
}

struct AnalysisLevelView: Equatable, Hashable, Sendable, Decodable {
    let code: AnalysisCompetencyLevelCode
    let rate: Double?
    let wilsonLower: Double?
    let wilsonUpper: Double?

    init(
        code: AnalysisCompetencyLevelCode,
        rate: Double? = nil,
        wilsonLower: Double? = nil,
        wilsonUpper: Double? = nil
    ) {
        self.code = code
        self.rate = rate
        self.wilsonLower = wilsonLower
        self.wilsonUpper = wilsonUpper
    }
}

enum AnalysisMissingSubjectReason: String, Codable, Equatable, Hashable, Sendable {
    case notEnough = "NOT_ENOUGH"
    case notPracticed = "NOT_PRACTICED"

    init(from decoder: Decoder) throws {
        let raw = try decoder.singleValueContainer().decode(String.self)
        self = AnalysisMissingSubjectReason(rawValue: raw) ?? .notEnough
    }
}

struct AnalysisMissingSubject: Identifiable, Equatable, Hashable, Sendable, Decodable {
    let subjectItemId: String
    let code: String
    let nameVi: String?
    let nameEn: String?
    let reason: AnalysisMissingSubjectReason

    var id: String { subjectItemId }

    func displayName(locale: AppLocale) -> String {
        AnalysisFormat.pickName(vi: nameVi, en: nameEn, fallback: code, locale: locale)
    }
}

struct AnalysisExamLevel: Equatable, Hashable, Sendable, Decodable {
    let level: AnalysisLevelView
    let missingSubjects: [AnalysisMissingSubject]

    private enum CodingKeys: String, CodingKey {
        case level, missingSubjects
    }

    init(level: AnalysisLevelView, missingSubjects: [AnalysisMissingSubject] = []) {
        self.level = level
        self.missingSubjects = missingSubjects
    }

    init(from decoder: Decoder) throws {
        let container = try decoder.container(keyedBy: CodingKeys.self)
        level = try container.decode(AnalysisLevelView.self, forKey: .level)
        missingSubjects = try container.decodeIfPresent([AnalysisMissingSubject].self, forKey: .missingSubjects) ?? []
    }
}

enum AnalysisStabilityCode: String, Codable, Equatable, Hashable, Sendable {
    case steady = "STEADY"
    case variable = "VARIABLE"
    case erratic = "ERRATIC"
    case notEnough = "NOT_ENOUGH"

    init(from decoder: Decoder) throws {
        let raw = try decoder.singleValueContainer().decode(String.self)
        self = AnalysisStabilityCode(rawValue: raw) ?? .notEnough
    }
}

struct AnalysisStability: Equatable, Hashable, Sendable, Decodable {
    let code: AnalysisStabilityCode
    let stdDevPoints: Double?
    let attemptCount: Int
}

enum AnalysisTrendCode: String, Codable, Equatable, Hashable, Sendable {
    case improving = "IMPROVING"
    case declining = "DECLINING"
    case flat = "FLAT"
    case notEnough = "NOT_ENOUGH"

    init(from decoder: Decoder) throws {
        let raw = try decoder.singleValueContainer().decode(String.self)
        self = AnalysisTrendCode(rawValue: raw) ?? .notEnough
    }
}

struct AnalysisTrend: Equatable, Hashable, Sendable, Decodable {
    let code: AnalysisTrendCode
    let deltaPoints: Double?
    let attemptCount: Int
}

enum AnalysisPracticePlanKind: String, Codable, Equatable, Hashable, Sendable {
    case practice = "PRACTICE"
    case fillGap = "FILL_GAP"

    init(from decoder: Decoder) throws {
        let raw = try decoder.singleValueContainer().decode(String.self)
        self = AnalysisPracticePlanKind(rawValue: raw) ?? .practice
    }
}

struct AnalysisMissingStrandRef: Identifiable, Equatable, Hashable, Sendable, Decodable {
    let strandKey: String
    let name: String
    let missingCount: Int

    var id: String { strandKey }
}

struct AnalysisPracticePlan: Equatable, Hashable, Sendable, Decodable {
    let kind: AnalysisPracticePlanKind
    let questionCount: Int?
    let levelCode: String?
    let questionTypes: [String]
    let missingQuestions: Int?
    let missingAttempts: Int?
    let missingStrands: [AnalysisMissingStrandRef]
    let coverageUnknown: Bool

    private enum CodingKeys: String, CodingKey {
        case kind, questionCount, levelCode, questionTypes
        case missingQuestions, missingAttempts, missingStrands, coverageUnknown
    }

    init(
        kind: AnalysisPracticePlanKind,
        questionCount: Int? = nil,
        levelCode: String? = nil,
        questionTypes: [String] = [],
        missingQuestions: Int? = nil,
        missingAttempts: Int? = nil,
        missingStrands: [AnalysisMissingStrandRef] = [],
        coverageUnknown: Bool = false
    ) {
        self.kind = kind
        self.questionCount = questionCount
        self.levelCode = levelCode
        self.questionTypes = questionTypes
        self.missingQuestions = missingQuestions
        self.missingAttempts = missingAttempts
        self.missingStrands = missingStrands
        self.coverageUnknown = coverageUnknown
    }

    init(from decoder: Decoder) throws {
        let container = try decoder.container(keyedBy: CodingKeys.self)
        kind = try container.decode(AnalysisPracticePlanKind.self, forKey: .kind)
        questionCount = try container.decodeIfPresent(Int.self, forKey: .questionCount)
        levelCode = try container.decodeIfPresent(String.self, forKey: .levelCode)
        questionTypes = try container.decodeIfPresent([String].self, forKey: .questionTypes) ?? []
        missingQuestions = try container.decodeIfPresent(Int.self, forKey: .missingQuestions)
        missingAttempts = try container.decodeIfPresent(Int.self, forKey: .missingAttempts)
        missingStrands = try container.decodeIfPresent([AnalysisMissingStrandRef].self, forKey: .missingStrands) ?? []
        coverageUnknown = try container.decodeIfPresent(Bool.self, forKey: .coverageUnknown) ?? false
    }
}

struct AnalysisQuestionTypeStat: Identifiable, Equatable, Hashable, Sendable, Decodable {
    let questionType: String
    let sampleQuestions: Int
    let correct: Int
    let partial: Int
    let wrong: Int
    let rate: Double?
    let level: AnalysisLevelView
    let label: AnalysisLabel?
    let missingQuestions: Int

    var id: String { questionType }
}

struct AnalysisDifficultyStat: Identifiable, Equatable, Hashable, Sendable, Decodable {
    let levelCode: String
    let levelItemId: String?
    let nameVi: String?
    let nameEn: String?
    let sampleQuestions: Int
    let correct: Int
    let rate: Double?
    let level: AnalysisLevelView

    var id: String { levelItemId ?? levelCode }

    func displayName(locale: AppLocale) -> String {
        AnalysisFormat.difficultyLevelTitle(
            code: levelCode,
            nameVi: nameVi,
            nameEn: nameEn,
            locale: locale
        )
    }
}

enum AnalysisTargetKind: String, Codable, Equatable, Hashable, Sendable {
    case subject = "SUBJECT"
    case topic = "TOPIC"

    init(from decoder: Decoder) throws {
        let raw = try decoder.singleValueContainer().decode(String.self)
        self = AnalysisTargetKind(rawValue: raw) ?? .subject
    }
}

enum AnalysisAttemptScope: String, Codable, Equatable, Hashable, Sendable {
    case full = "FULL"
    case part = "PART"
    case subject = "SUBJECT"

    init(from decoder: Decoder) throws {
        let raw = try decoder.singleValueContainer().decode(String.self)
        self = AnalysisAttemptScope(rawValue: raw) ?? .full
    }
}

enum AnalysisBasisOutcome: String, Codable, Equatable, Hashable, Sendable {
    case correct = "CORRECT"
    case partial = "PARTIAL"
    case wrong = "WRONG"
    case blank = "BLANK"

    init(from decoder: Decoder) throws {
        let raw = try decoder.singleValueContainer().decode(String.self)
        self = AnalysisBasisOutcome(rawValue: raw) ?? .blank
    }
}

enum AnalysisNoticeCode: Equatable, Hashable, Sendable {
    case noScoredAttempts
    case partialSubjectsPracticed
    case notEnoughData
    case noHighlightNeedsWork
    case unknown(String)

    init(rawValue: String) {
        switch rawValue {
        case "NO_SCORED_ATTEMPTS":
            self = .noScoredAttempts
        case "PARTIAL_SUBJECTS_PRACTICED":
            self = .partialSubjectsPracticed
        case "NOT_ENOUGH_DATA":
            self = .notEnoughData
        case "NO_HIGHLIGHT_NEEDS_WORK":
            self = .noHighlightNeedsWork
        default:
            self = .unknown(rawValue)
        }
    }
}

enum AnalysisJSONValue: Equatable, Hashable, Sendable, Decodable {
    case string(String)
    case int(Int)
    case double(Double)
    case bool(Bool)
    case array([AnalysisJSONValue])
    case null

    init(from decoder: Decoder) throws {
        let container = try decoder.singleValueContainer()
        if container.decodeNil() {
            self = .null
        } else if let value = try? container.decode(Bool.self) {
            self = .bool(value)
        } else if let value = try? container.decode(Int.self) {
            self = .int(value)
        } else if let value = try? container.decode(Double.self) {
            self = .double(value)
        } else if let value = try? container.decode(String.self) {
            self = .string(value)
        } else if let value = try? container.decode([AnalysisJSONValue].self) {
            self = .array(value)
        } else {
            self = .null
        }
    }

    var stringValue: String? {
        if case let .string(value) = self { return value }
        return nil
    }

    var stringArrayValue: [String]? {
        guard case let .array(items) = self else { return nil }
        return items.compactMap(\.stringValue)
    }
}

struct AnalysisKindOption: Identifiable, Equatable, Hashable, Sendable, Decodable {
    let code: String
    let nameVi: String?
    let nameEn: String?
    let latestFinishedAt: Date?

    var id: String { code }

    private enum CodingKeys: String, CodingKey {
        case code, nameVi, nameEn, latestFinishedAt
    }

    init(code: String, nameVi: String?, nameEn: String?, latestFinishedAt: Date? = nil) {
        self.code = code
        self.nameVi = nameVi
        self.nameEn = nameEn
        self.latestFinishedAt = latestFinishedAt
    }

    init(from decoder: Decoder) throws {
        let container = try decoder.container(keyedBy: CodingKeys.self)
        code = try container.decode(String.self, forKey: .code)
        nameVi = try container.decodeIfPresent(String.self, forKey: .nameVi)
        nameEn = try container.decodeIfPresent(String.self, forKey: .nameEn)
        let rawDate = try container.decodeIfPresent(String.self, forKey: .latestFinishedAt)
        latestFinishedAt = rawDate.flatMap(FlexibleISO8601DateTranscoder.parse)
    }

    func displayName(locale: AppLocale) -> String {
        AnalysisFormat.pickName(vi: nameVi, en: nameEn, fallback: code, locale: locale)
    }
}

struct AnalysisSubjectOption: Identifiable, Equatable, Hashable, Sendable, Decodable {
    let subjectItemId: String
    let code: String
    let nameVi: String?
    let nameEn: String?

    var id: String { subjectItemId }

    func displayName(locale: AppLocale) -> String {
        AnalysisFormat.pickName(vi: nameVi, en: nameEn, fallback: code, locale: locale)
    }
}

struct AnalysisFilters: Equatable, Hashable, Sendable, Decodable {
    let selectedKindCode: String?
    let selectedSubjectItemId: String?
    let selectedRange: AnalysisRange
    let availableKinds: [AnalysisKindOption]
    let availableSubjects: [AnalysisSubjectOption]

    private enum CodingKeys: String, CodingKey {
        case selectedKindCode, selectedSubjectItemId, selectedRange, availableKinds, availableSubjects
    }

    init(
        selectedKindCode: String?,
        selectedSubjectItemId: String?,
        selectedRange: AnalysisRange,
        availableKinds: [AnalysisKindOption],
        availableSubjects: [AnalysisSubjectOption]
    ) {
        self.selectedKindCode = selectedKindCode
        self.selectedSubjectItemId = selectedSubjectItemId
        self.selectedRange = selectedRange
        self.availableKinds = availableKinds
        self.availableSubjects = availableSubjects
    }

    init(from decoder: Decoder) throws {
        let container = try decoder.container(keyedBy: CodingKeys.self)
        selectedKindCode = try container.decodeIfPresent(String.self, forKey: .selectedKindCode)
        selectedSubjectItemId = try container.decodeIfPresent(String.self, forKey: .selectedSubjectItemId)
        let rawRange = try container.decodeIfPresent(String.self, forKey: .selectedRange) ?? AnalysisRange.d90.rawValue
        selectedRange = AnalysisRange(rawValue: rawRange) ?? .d90
        availableKinds = try container.decodeIfPresent([AnalysisKindOption].self, forKey: .availableKinds) ?? []
        availableSubjects = try container.decodeIfPresent([AnalysisSubjectOption].self, forKey: .availableSubjects) ?? []
    }
}

struct AnalysisSummary: Equatable, Hashable, Sendable, Decodable {
    let attemptCount: Int
    let countableCount: Int
    let answeredCount: Int
    let correctCount: Int
    let partialCount: Int
    let wrongCount: Int
    let blankCount: Int
    let completionRate: Double?
    let accuracyRate: Double?
}

struct AnalysisMissingStrand: Identifiable, Equatable, Hashable, Sendable, Decodable {
    let strandKey: String
    let name: String
    let actualCount: Int
    let requiredCount: Int
    let missingCount: Int

    var id: String { strandKey }
}

struct AnalysisMissingStrandSummary: Identifiable, Equatable, Hashable, Sendable {
    let strandKey: String
    let name: String
    let actualCount: Int
    let requiredCount: Int
    let missingCount: Int
    let lineText: String

    var id: String { strandKey }
}

struct AnalysisMissingSummary: Equatable, Hashable, Sendable {
    let haveText: String
    let needParts: [String]
    let strands: [AnalysisMissingStrandSummary]
    let expandsStrandsByDefault: Bool

    var needText: String? {
        needParts.isEmpty ? nil : needParts.joined(separator: " · ")
    }
}

struct AnalysisLabel: Equatable, Hashable, Sendable, Decodable {
    let code: AnalysisLabelCode
    let sampleQuestions: Int
    let requiredQuestions: Int
    let sampleAttempts: Int
    let requiredAttempts: Int
    let missingQuestions: Int
    let missingAttempts: Int
    let missingStrands: [AnalysisMissingStrand]
    let coverageUnknown: Bool
    let wilsonLower: Double?
    let wilsonUpper: Double?

    private enum CodingKeys: String, CodingKey {
        case code, sampleQuestions, requiredQuestions, sampleAttempts, requiredAttempts
        case missingQuestions, missingAttempts, missingStrands, coverageUnknown, wilsonLower, wilsonUpper
    }

    init(
        code: AnalysisLabelCode,
        sampleQuestions: Int = 0,
        requiredQuestions: Int = 0,
        sampleAttempts: Int = 0,
        requiredAttempts: Int = 0,
        missingQuestions: Int = 0,
        missingAttempts: Int = 0,
        missingStrands: [AnalysisMissingStrand] = [],
        coverageUnknown: Bool = false,
        wilsonLower: Double? = nil,
        wilsonUpper: Double? = nil
    ) {
        self.code = code
        self.sampleQuestions = sampleQuestions
        self.requiredQuestions = requiredQuestions
        self.sampleAttempts = sampleAttempts
        self.requiredAttempts = requiredAttempts
        self.missingQuestions = missingQuestions
        self.missingAttempts = missingAttempts
        self.missingStrands = missingStrands
        self.coverageUnknown = coverageUnknown
        self.wilsonLower = wilsonLower
        self.wilsonUpper = wilsonUpper
    }

    init(from decoder: Decoder) throws {
        let container = try decoder.container(keyedBy: CodingKeys.self)
        let rawCode = try container.decode(String.self, forKey: .code)
        code = AnalysisLabelCode(rawValue: rawCode) ?? .noData
        sampleQuestions = try container.decodeIfPresent(Int.self, forKey: .sampleQuestions) ?? 0
        requiredQuestions = try container.decodeIfPresent(Int.self, forKey: .requiredQuestions) ?? 0
        sampleAttempts = try container.decodeIfPresent(Int.self, forKey: .sampleAttempts) ?? 0
        requiredAttempts = try container.decodeIfPresent(Int.self, forKey: .requiredAttempts) ?? 0
        missingQuestions = try container.decodeIfPresent(Int.self, forKey: .missingQuestions) ?? 0
        missingAttempts = try container.decodeIfPresent(Int.self, forKey: .missingAttempts) ?? 0
        missingStrands = try container.decodeIfPresent([AnalysisMissingStrand].self, forKey: .missingStrands) ?? []
        coverageUnknown = try container.decodeIfPresent(Bool.self, forKey: .coverageUnknown) ?? false
        wilsonLower = try container.decodeIfPresent(Double.self, forKey: .wilsonLower)
        wilsonUpper = try container.decodeIfPresent(Double.self, forKey: .wilsonUpper)
    }
}

struct AnalysisStrand: Identifiable, Equatable, Hashable, Sendable, Decodable {
    let strandKey: String
    let name: String
    let source: String
    let sampleCount: Int
    let requiredCount: Int
    let covered: Bool

    var id: String { strandKey }
}

struct AnalysisBasisItem: Identifiable, Equatable, Hashable, Sendable, Decodable {
    let itemId: String
    let attemptId: String
    let questionId: String
    let outcome: AnalysisBasisOutcome
    let answeredAt: Date?
    let leafNamesVi: [String]
    let leafNamesEn: [String]

    var id: String { itemId }

    private enum CodingKeys: String, CodingKey {
        case itemId, attemptId, questionId, outcome, answeredAt, leafNamesVi, leafNamesEn
    }

    init(
        itemId: String,
        attemptId: String,
        questionId: String,
        outcome: AnalysisBasisOutcome,
        answeredAt: Date?,
        leafNamesVi: [String],
        leafNamesEn: [String]
    ) {
        self.itemId = itemId
        self.attemptId = attemptId
        self.questionId = questionId
        self.outcome = outcome
        self.answeredAt = answeredAt
        self.leafNamesVi = leafNamesVi
        self.leafNamesEn = leafNamesEn
    }

    init(from decoder: Decoder) throws {
        let container = try decoder.container(keyedBy: CodingKeys.self)
        itemId = try container.decode(String.self, forKey: .itemId)
        attemptId = try container.decode(String.self, forKey: .attemptId)
        questionId = try container.decode(String.self, forKey: .questionId)
        let rawOutcome = try container.decodeIfPresent(String.self, forKey: .outcome) ?? "WRONG"
        outcome = AnalysisBasisOutcome(rawValue: rawOutcome) ?? .wrong
        let rawDate = try container.decodeIfPresent(String.self, forKey: .answeredAt)
        answeredAt = rawDate.flatMap(FlexibleISO8601DateTranscoder.parse)
        leafNamesVi = try container.decodeIfPresent([String].self, forKey: .leafNamesVi) ?? []
        leafNamesEn = try container.decodeIfPresent([String].self, forKey: .leafNamesEn) ?? []
    }

    func leafSummary(locale: AppLocale) -> String? {
        let names = locale == .en ? (leafNamesEn.isEmpty ? leafNamesVi : leafNamesEn) : (leafNamesVi.isEmpty ? leafNamesEn : leafNamesVi)
        let trimmed = names.map { $0.trimmingCharacters(in: .whitespacesAndNewlines) }.filter { !$0.isEmpty }
        guard !trimmed.isEmpty else { return nil }
        return trimmed.joined(separator: ", ")
    }
}

struct AnalysisSuggestion: Identifiable, Equatable, Hashable, Sendable, Decodable {
    let entitlementId: String
    let examId: String
    let title: String
    let scope: AnalysisAttemptScope
    let remainingAttempts: Int
    let expiresAt: Date?
    let attemptsTaken: Int

    var id: String { entitlementId }

    private enum CodingKeys: String, CodingKey {
        case entitlementId, examId, title, scope, remainingAttempts, expiresAt, attemptsTaken
    }

    init(
        entitlementId: String,
        examId: String,
        title: String,
        scope: AnalysisAttemptScope,
        remainingAttempts: Int,
        expiresAt: Date?,
        attemptsTaken: Int
    ) {
        self.entitlementId = entitlementId
        self.examId = examId
        self.title = title
        self.scope = scope
        self.remainingAttempts = remainingAttempts
        self.expiresAt = expiresAt
        self.attemptsTaken = attemptsTaken
    }

    init(from decoder: Decoder) throws {
        let container = try decoder.container(keyedBy: CodingKeys.self)
        entitlementId = try container.decode(String.self, forKey: .entitlementId)
        examId = try container.decode(String.self, forKey: .examId)
        title = try container.decode(String.self, forKey: .title)
        let rawScope = try container.decodeIfPresent(String.self, forKey: .scope) ?? "FULL"
        scope = AnalysisAttemptScope(rawValue: rawScope) ?? .full
        remainingAttempts = try container.decodeIfPresent(Int.self, forKey: .remainingAttempts) ?? 0
        let rawDate = try container.decodeIfPresent(String.self, forKey: .expiresAt)
        expiresAt = rawDate.flatMap(FlexibleISO8601DateTranscoder.parse)
        attemptsTaken = try container.decodeIfPresent(Int.self, forKey: .attemptsTaken) ?? 0
    }
}

enum AnalysisSuggestions: Equatable, Hashable, Sendable, Decodable {
    case exams([AnalysisSuggestion])
    case storefront(kindCode: String)

    private enum CodingKeys: String, CodingKey {
        case kind, items, storefrontKind
    }

    init(from decoder: Decoder) throws {
        let container = try decoder.container(keyedBy: CodingKeys.self)
        let kind = try container.decode(String.self, forKey: .kind)
        if kind == "EXAMS" {
            let items = try container.decodeIfPresent([AnalysisSuggestion].self, forKey: .items) ?? []
            if !items.isEmpty {
                self = .exams(items)
                return
            }
        }
        let storefrontKind = try container.decodeIfPresent(String.self, forKey: .storefrontKind) ?? ""
        self = .storefront(kindCode: storefrontKind)
    }
}

struct AnalysisFocusItem: Identifiable, Equatable, Hashable, Sendable, Decodable {
    let kind: AnalysisTargetKind
    let subjectItemId: String
    let subjectCode: String
    let subjectNameVi: String?
    let subjectNameEn: String?
    let subjectLabelCode: AnalysisLabelCode?
    let topicItemId: String?
    let topicCode: String?
    let topicNameVi: String?
    let topicNameEn: String?
    let label: AnalysisLabel
    let sampleQuestionCount: Int
    let sampleAttemptCount: Int
    let correctCount: Int
    let partialCount: Int
    let wrongCount: Int
    let basisItems: [AnalysisBasisItem]
    let suggestions: AnalysisSuggestions?
    let level: AnalysisLevelView?
    let practicePlan: AnalysisPracticePlan?

    var id: String {
        switch kind {
        case .subject:
            "subject:\(subjectItemId)"
        case .topic:
            "topic:\(topicItemId ?? subjectItemId)"
        }
    }

    var targetId: String {
        topicItemId ?? subjectItemId
    }

    func subjectDisplayName(locale: AppLocale) -> String {
        AnalysisFormat.pickName(vi: subjectNameVi, en: subjectNameEn, fallback: subjectCode, locale: locale)
    }

    func topicDisplayName(locale: AppLocale) -> String {
        AnalysisFormat.pickName(
            vi: topicNameVi,
            en: topicNameEn,
            fallback: topicCode ?? subjectDisplayName(locale: locale),
            locale: locale
        )
    }

    func primaryTitle(locale: AppLocale) -> String {
        switch kind {
        case .subject:
            subjectDisplayName(locale: locale)
        case .topic:
            topicDisplayName(locale: locale)
        }
    }

    private enum CodingKeys: String, CodingKey {
        case kind, subjectItemId, subjectCode, subjectNameVi, subjectNameEn, subjectLabelCode
        case topicItemId, topicCode, topicNameVi, topicNameEn, label
        case sampleQuestionCount, sampleAttemptCount, correctCount, partialCount, wrongCount
        case basisItems, suggestions, level, practicePlan
    }

    init(from decoder: Decoder) throws {
        let container = try decoder.container(keyedBy: CodingKeys.self)
        let rawKind = try container.decode(String.self, forKey: .kind)
        kind = AnalysisTargetKind(rawValue: rawKind) ?? .topic
        subjectItemId = try container.decode(String.self, forKey: .subjectItemId)
        subjectCode = try container.decode(String.self, forKey: .subjectCode)
        subjectNameVi = try container.decodeIfPresent(String.self, forKey: .subjectNameVi)
        subjectNameEn = try container.decodeIfPresent(String.self, forKey: .subjectNameEn)
        let rawSubLabel = try container.decodeIfPresent(String.self, forKey: .subjectLabelCode)
        subjectLabelCode = rawSubLabel.flatMap(AnalysisLabelCode.init(rawValue:))
        topicItemId = try container.decodeIfPresent(String.self, forKey: .topicItemId)
        topicCode = try container.decodeIfPresent(String.self, forKey: .topicCode)
        topicNameVi = try container.decodeIfPresent(String.self, forKey: .topicNameVi)
        topicNameEn = try container.decodeIfPresent(String.self, forKey: .topicNameEn)
        label = try container.decode(AnalysisLabel.self, forKey: .label)
        sampleQuestionCount = try container.decodeIfPresent(Int.self, forKey: .sampleQuestionCount) ?? 0
        sampleAttemptCount = try container.decodeIfPresent(Int.self, forKey: .sampleAttemptCount) ?? 0
        correctCount = try container.decodeIfPresent(Int.self, forKey: .correctCount) ?? 0
        partialCount = try container.decodeIfPresent(Int.self, forKey: .partialCount) ?? 0
        wrongCount = try container.decodeIfPresent(Int.self, forKey: .wrongCount) ?? 0
        basisItems = try container.decodeIfPresent([AnalysisBasisItem].self, forKey: .basisItems) ?? []
        suggestions = try container.decodeIfPresent(AnalysisSuggestions.self, forKey: .suggestions)
        level = try container.decodeIfPresent(AnalysisLevelView.self, forKey: .level)
        practicePlan = try container.decodeIfPresent(AnalysisPracticePlan.self, forKey: .practicePlan)
    }
}

struct AnalysisStrengthItem: Identifiable, Equatable, Hashable, Sendable, Decodable {
    let kind: AnalysisTargetKind
    let subjectItemId: String
    let subjectCode: String
    let subjectNameVi: String?
    let subjectNameEn: String?
    let topicItemId: String?
    let topicCode: String?
    let topicNameVi: String?
    let topicNameEn: String?
    let label: AnalysisLabel
    let sampleQuestionCount: Int
    let sampleAttemptCount: Int
    let correctCount: Int
    let level: AnalysisLevelView?

    var id: String {
        switch kind {
        case .subject:
            "strength:subject:\(subjectItemId)"
        case .topic:
            "strength:topic:\(topicItemId ?? subjectItemId)"
        }
    }

    func subjectDisplayName(locale: AppLocale) -> String {
        AnalysisFormat.pickName(vi: subjectNameVi, en: subjectNameEn, fallback: subjectCode, locale: locale)
    }

    func displayTitle(isWholeExamScope: Bool, locale: AppLocale) -> String {
        let subject = subjectDisplayName(locale: locale)
        switch kind {
        case .subject:
            return subject
        case .topic:
            let topic = AnalysisFormat.pickName(vi: topicNameVi, en: topicNameEn, fallback: topicCode ?? subject, locale: locale)
            return isWholeExamScope ? "\(subject) · \(topic)" : topic
        }
    }

    private enum CodingKeys: String, CodingKey {
        case kind, subjectItemId, subjectCode, subjectNameVi, subjectNameEn
        case topicItemId, topicCode, topicNameVi, topicNameEn, label
        case sampleQuestionCount, sampleAttemptCount, correctCount, level
    }

    init(from decoder: Decoder) throws {
        let container = try decoder.container(keyedBy: CodingKeys.self)
        let rawKind = try container.decode(String.self, forKey: .kind)
        kind = AnalysisTargetKind(rawValue: rawKind) ?? .topic
        subjectItemId = try container.decode(String.self, forKey: .subjectItemId)
        subjectCode = try container.decode(String.self, forKey: .subjectCode)
        subjectNameVi = try container.decodeIfPresent(String.self, forKey: .subjectNameVi)
        subjectNameEn = try container.decodeIfPresent(String.self, forKey: .subjectNameEn)
        topicItemId = try container.decodeIfPresent(String.self, forKey: .topicItemId)
        topicCode = try container.decodeIfPresent(String.self, forKey: .topicCode)
        topicNameVi = try container.decodeIfPresent(String.self, forKey: .topicNameVi)
        topicNameEn = try container.decodeIfPresent(String.self, forKey: .topicNameEn)
        label = try container.decode(AnalysisLabel.self, forKey: .label)
        sampleQuestionCount = try container.decodeIfPresent(Int.self, forKey: .sampleQuestionCount) ?? 0
        sampleAttemptCount = try container.decodeIfPresent(Int.self, forKey: .sampleAttemptCount) ?? 0
        correctCount = try container.decodeIfPresent(Int.self, forKey: .correctCount) ?? 0
        level = try container.decodeIfPresent(AnalysisLevelView.self, forKey: .level)
    }
}

struct AnalysisMilestone: Identifiable, Equatable, Hashable, Sendable, Decodable {
    let targetKind: AnalysisTargetKind
    let targetId: String
    let targetCode: String?
    let targetNameVi: String?
    let targetNameEn: String?
    let fromLabel: AnalysisLabelCode
    let toLabel: AnalysisLabelCode

    var id: String { "\(targetKind.rawValue):\(targetId):\(fromLabel.rawValue)->\(toLabel.rawValue)" }

    func targetDisplayName(locale: AppLocale) -> String {
        AnalysisFormat.pickName(vi: targetNameVi, en: targetNameEn, fallback: targetCode ?? "", locale: locale)
    }

    private enum CodingKeys: String, CodingKey {
        case targetKind, targetId, targetCode, targetNameVi, targetNameEn, fromLabel, toLabel
    }

    init(from decoder: Decoder) throws {
        let container = try decoder.container(keyedBy: CodingKeys.self)
        let rawKind = try container.decode(String.self, forKey: .targetKind)
        targetKind = AnalysisTargetKind(rawValue: rawKind) ?? .subject
        targetId = try container.decode(String.self, forKey: .targetId)
        targetCode = try container.decodeIfPresent(String.self, forKey: .targetCode)
        targetNameVi = try container.decodeIfPresent(String.self, forKey: .targetNameVi)
        targetNameEn = try container.decodeIfPresent(String.self, forKey: .targetNameEn)
        fromLabel = AnalysisLabelCode(rawValue: try container.decode(String.self, forKey: .fromLabel)) ?? .notEnough
        toLabel = AnalysisLabelCode(rawValue: try container.decode(String.self, forKey: .toLabel)) ?? .neutral
    }
}

struct AnalysisProgressPoint: Identifiable, Equatable, Hashable, Sendable, Decodable {
    let attemptId: String
    let examId: String
    let examName: String
    let attemptScope: AnalysisAttemptScope
    let finishedAt: Date?
    let countableCount: Int
    let answeredCount: Int
    let correctCount: Int
    let partialCount: Int
    let wrongCount: Int
    let blankCount: Int
    let completionRate: Double?
    let accuracyRate: Double?
    let noAnsweredItems: Bool
    let fullExamScore: Double?
    let fullExamScaleMax: Double?
    let milestones: [AnalysisMilestone]
    let topicMilestones: [AnalysisMilestone]

    var id: String { attemptId }

    var isPlottable: Bool {
        !noAnsweredItems && accuracyRate != nil
    }

    func activeMilestones(selectedTopicId: String?) -> [AnalysisMilestone] {
        if let selectedTopicId {
            return topicMilestones.filter { $0.targetId == selectedTopicId }
        }
        return milestones
    }

    private enum CodingKeys: String, CodingKey {
        case attemptId, examId, examName, attemptScope, finishedAt
        case countableCount, answeredCount, correctCount, partialCount, wrongCount, blankCount
        case completionRate, accuracyRate, noAnsweredItems, fullExamScore, fullExamScaleMax
        case milestones, topicMilestones
    }

    init(from decoder: Decoder) throws {
        let container = try decoder.container(keyedBy: CodingKeys.self)
        attemptId = try container.decode(String.self, forKey: .attemptId)
        examId = try container.decode(String.self, forKey: .examId)
        examName = try container.decode(String.self, forKey: .examName)
        let rawScope = try container.decodeIfPresent(String.self, forKey: .attemptScope) ?? "FULL"
        attemptScope = AnalysisAttemptScope(rawValue: rawScope) ?? .full
        let rawDate = try container.decodeIfPresent(String.self, forKey: .finishedAt)
        finishedAt = rawDate.flatMap(FlexibleISO8601DateTranscoder.parse)
        countableCount = try container.decodeIfPresent(Int.self, forKey: .countableCount) ?? 0
        answeredCount = try container.decodeIfPresent(Int.self, forKey: .answeredCount) ?? 0
        correctCount = try container.decodeIfPresent(Int.self, forKey: .correctCount) ?? 0
        partialCount = try container.decodeIfPresent(Int.self, forKey: .partialCount) ?? 0
        wrongCount = try container.decodeIfPresent(Int.self, forKey: .wrongCount) ?? 0
        blankCount = try container.decodeIfPresent(Int.self, forKey: .blankCount) ?? 0
        completionRate = try container.decodeIfPresent(Double.self, forKey: .completionRate)
        accuracyRate = try container.decodeIfPresent(Double.self, forKey: .accuracyRate)
        noAnsweredItems = try container.decodeIfPresent(Bool.self, forKey: .noAnsweredItems) ?? false
        fullExamScore = try container.decodeIfPresent(Double.self, forKey: .fullExamScore)
        fullExamScaleMax = try container.decodeIfPresent(Double.self, forKey: .fullExamScaleMax)
        milestones = try container.decodeIfPresent([AnalysisMilestone].self, forKey: .milestones) ?? []
        topicMilestones = try container.decodeIfPresent([AnalysisMilestone].self, forKey: .topicMilestones) ?? []
    }
}

struct AnalysisFullExamScore: Identifiable, Equatable, Hashable, Sendable, Decodable {
    let attemptId: String
    let examId: String
    let examName: String
    let finishedAt: Date?
    let displayScore: Double
    let scaleMax: Double?

    var id: String { attemptId }

    private enum CodingKeys: String, CodingKey {
        case attemptId, examId, examName, finishedAt, displayScore, scaleMax
    }

    init(from decoder: Decoder) throws {
        let container = try decoder.container(keyedBy: CodingKeys.self)
        attemptId = try container.decode(String.self, forKey: .attemptId)
        examId = try container.decode(String.self, forKey: .examId)
        examName = try container.decode(String.self, forKey: .examName)
        let rawDate = try container.decodeIfPresent(String.self, forKey: .finishedAt)
        finishedAt = rawDate.flatMap(FlexibleISO8601DateTranscoder.parse)
        displayScore = try container.decode(Double.self, forKey: .displayScore)
        scaleMax = try container.decodeIfPresent(Double.self, forKey: .scaleMax)
    }
}

struct AnalysisSubjectRow: Identifiable, Equatable, Hashable, Sendable, Decodable {
    let subjectItemId: String
    let subjectCode: String
    let subjectNameVi: String?
    let subjectNameEn: String?
    let mandatory: Bool
    let practiceStatus: AnalysisPracticeStatus
    let attemptCount: Int
    let countableCount: Int
    let answeredCount: Int
    let correctCount: Int
    let partialCount: Int
    let wrongCount: Int
    let blankCount: Int
    let completionRate: Double?
    let accuracyRate: Double?
    let sampleQuestionCount: Int
    let sampleAttemptCount: Int
    let label: AnalysisLabel
    let strands: [AnalysisStrand]
    let level: AnalysisLevelView?
    let practicePlan: AnalysisPracticePlan?

    var id: String { subjectItemId }

    func displayName(locale: AppLocale) -> String {
        AnalysisFormat.pickName(vi: subjectNameVi, en: subjectNameEn, fallback: subjectCode, locale: locale)
    }

    private enum CodingKeys: String, CodingKey {
        case subjectItemId, subjectCode, subjectNameVi, subjectNameEn, mandatory, practiceStatus
        case attemptCount, countableCount, answeredCount, correctCount, partialCount, wrongCount, blankCount
        case completionRate, accuracyRate, sampleQuestionCount, sampleAttemptCount, label, strands
        case level, practicePlan
    }

    init(from decoder: Decoder) throws {
        let container = try decoder.container(keyedBy: CodingKeys.self)
        subjectItemId = try container.decode(String.self, forKey: .subjectItemId)
        subjectCode = try container.decode(String.self, forKey: .subjectCode)
        subjectNameVi = try container.decodeIfPresent(String.self, forKey: .subjectNameVi)
        subjectNameEn = try container.decodeIfPresent(String.self, forKey: .subjectNameEn)
        mandatory = try container.decodeIfPresent(Bool.self, forKey: .mandatory) ?? false
        let rawStatus = try container.decodeIfPresent(String.self, forKey: .practiceStatus) ?? "UNPRACTICED"
        practiceStatus = AnalysisPracticeStatus(rawValue: rawStatus) ?? .unpracticed
        attemptCount = try container.decodeIfPresent(Int.self, forKey: .attemptCount) ?? 0
        countableCount = try container.decodeIfPresent(Int.self, forKey: .countableCount) ?? 0
        answeredCount = try container.decodeIfPresent(Int.self, forKey: .answeredCount) ?? 0
        correctCount = try container.decodeIfPresent(Int.self, forKey: .correctCount) ?? 0
        partialCount = try container.decodeIfPresent(Int.self, forKey: .partialCount) ?? 0
        wrongCount = try container.decodeIfPresent(Int.self, forKey: .wrongCount) ?? 0
        blankCount = try container.decodeIfPresent(Int.self, forKey: .blankCount) ?? 0
        completionRate = try container.decodeIfPresent(Double.self, forKey: .completionRate)
        accuracyRate = try container.decodeIfPresent(Double.self, forKey: .accuracyRate)
        sampleQuestionCount = try container.decodeIfPresent(Int.self, forKey: .sampleQuestionCount) ?? 0
        sampleAttemptCount = try container.decodeIfPresent(Int.self, forKey: .sampleAttemptCount) ?? 0
        label = try container.decode(AnalysisLabel.self, forKey: .label)
        strands = try container.decodeIfPresent([AnalysisStrand].self, forKey: .strands) ?? []
        level = try container.decodeIfPresent(AnalysisLevelView.self, forKey: .level)
        practicePlan = try container.decodeIfPresent(AnalysisPracticePlan.self, forKey: .practicePlan)
    }
}

struct AnalysisTopicRow: Identifiable, Equatable, Hashable, Sendable, Decodable {
    let topicItemId: String
    let topicCode: String
    let topicNameVi: String?
    let topicNameEn: String?
    let chapterItemId: String?
    let chapterNameVi: String?
    let chapterNameEn: String?
    let attemptCount: Int
    let countableCount: Int
    let answeredCount: Int
    let correctCount: Int
    let partialCount: Int
    let wrongCount: Int
    let blankCount: Int
    let completionRate: Double?
    let accuracyRate: Double?
    let sampleQuestionCount: Int
    let sampleAttemptCount: Int
    let label: AnalysisLabel
    let basisItems: [AnalysisBasisItem]
    let level: AnalysisLevelView?
    let practicePlan: AnalysisPracticePlan?

    var id: String { topicItemId }

    func displayName(locale: AppLocale) -> String {
        AnalysisFormat.pickName(vi: topicNameVi, en: topicNameEn, fallback: topicCode, locale: locale)
    }

    func chapterDisplayName(locale: AppLocale) -> String? {
        let name = AnalysisFormat.pickName(vi: chapterNameVi, en: chapterNameEn, fallback: "", locale: locale)
        return name.isEmpty ? nil : name
    }

    private enum CodingKeys: String, CodingKey {
        case topicItemId, topicCode, topicNameVi, topicNameEn
        case chapterItemId, chapterNameVi, chapterNameEn
        case attemptCount, countableCount, answeredCount, correctCount, partialCount, wrongCount, blankCount
        case completionRate, accuracyRate, sampleQuestionCount, sampleAttemptCount, label, basisItems
        case level, practicePlan
    }

    init(from decoder: Decoder) throws {
        let container = try decoder.container(keyedBy: CodingKeys.self)
        topicItemId = try container.decode(String.self, forKey: .topicItemId)
        topicCode = try container.decode(String.self, forKey: .topicCode)
        topicNameVi = try container.decodeIfPresent(String.self, forKey: .topicNameVi)
        topicNameEn = try container.decodeIfPresent(String.self, forKey: .topicNameEn)
        chapterItemId = try container.decodeIfPresent(String.self, forKey: .chapterItemId)
        chapterNameVi = try container.decodeIfPresent(String.self, forKey: .chapterNameVi)
        chapterNameEn = try container.decodeIfPresent(String.self, forKey: .chapterNameEn)
        attemptCount = try container.decodeIfPresent(Int.self, forKey: .attemptCount) ?? 0
        countableCount = try container.decodeIfPresent(Int.self, forKey: .countableCount) ?? 0
        answeredCount = try container.decodeIfPresent(Int.self, forKey: .answeredCount) ?? 0
        correctCount = try container.decodeIfPresent(Int.self, forKey: .correctCount) ?? 0
        partialCount = try container.decodeIfPresent(Int.self, forKey: .partialCount) ?? 0
        wrongCount = try container.decodeIfPresent(Int.self, forKey: .wrongCount) ?? 0
        blankCount = try container.decodeIfPresent(Int.self, forKey: .blankCount) ?? 0
        completionRate = try container.decodeIfPresent(Double.self, forKey: .completionRate)
        accuracyRate = try container.decodeIfPresent(Double.self, forKey: .accuracyRate)
        sampleQuestionCount = try container.decodeIfPresent(Int.self, forKey: .sampleQuestionCount) ?? 0
        sampleAttemptCount = try container.decodeIfPresent(Int.self, forKey: .sampleAttemptCount) ?? 0
        label = try container.decode(AnalysisLabel.self, forKey: .label)
        basisItems = try container.decodeIfPresent([AnalysisBasisItem].self, forKey: .basisItems) ?? []
        level = try container.decodeIfPresent(AnalysisLevelView.self, forKey: .level)
        practicePlan = try container.decodeIfPresent(AnalysisPracticePlan.self, forKey: .practicePlan)
    }
}

struct AnalysisNotice: Identifiable, Equatable, Hashable, Sendable, Decodable {
    let rawCode: String
    let code: AnalysisNoticeCode
    let params: [String: AnalysisJSONValue]

    var id: String { rawCode }

    private enum CodingKeys: String, CodingKey {
        case code, params
    }

    init(code: String, params: [String: AnalysisJSONValue] = [:]) {
        self.rawCode = code
        self.code = AnalysisNoticeCode(rawValue: code)
        self.params = params
    }

    init(from decoder: Decoder) throws {
        let container = try decoder.container(keyedBy: CodingKeys.self)
        let raw = try container.decode(String.self, forKey: .code)
        rawCode = raw
        code = AnalysisNoticeCode(rawValue: raw)
        params = try container.decodeIfPresent([String: AnalysisJSONValue].self, forKey: .params) ?? [:]
    }
}

struct PracticeAnalysisModel: Equatable, Hashable, Sendable, Decodable {
    let analysisRunId: String?
    let ruleVersion: Int
    let computedAt: Date?
    let rangeFrom: Date?
    let filters: AnalysisFilters
    let summary: AnalysisSummary
    let scopeLabel: AnalysisLabel?
    let crossSubjectPriorityEnabled: Bool
    let focusItems: [AnalysisFocusItem]
    let strengthItems: [AnalysisStrengthItem]
    let progress: [AnalysisProgressPoint]
    let fullExamScores: [AnalysisFullExamScore]
    let subjectStats: [AnalysisSubjectRow]
    let topicStats: [AnalysisTopicRow]
    let notices: [AnalysisNotice]
    let level: AnalysisLevelView?
    let examLevel: AnalysisExamLevel?
    let questionTypeStats: [AnalysisQuestionTypeStat]
    let difficultyStats: [AnalysisDifficultyStat]
    let stability: AnalysisStability?
    let trend: AnalysisTrend?
    let practicePlan: AnalysisPracticePlan?

    var isWholeExamScope: Bool {
        filters.selectedSubjectItemId == nil
    }

    var isEmpty: Bool {
        summary.attemptCount == 0
    }

    var selectedSubjectOption: AnalysisSubjectOption? {
        guard let subjectId = filters.selectedSubjectItemId else { return nil }
        return filters.availableSubjects.first(where: { $0.subjectItemId == subjectId })
    }

    private enum CodingKeys: String, CodingKey {
        case analysisRunId, ruleVersion, computedAt, rangeFrom, filters, summary, scopeLabel
        case crossSubjectPriorityEnabled, focusItems, strengthItems, progress, fullExamScores
        case subjectStats, topicStats, notices
        case level, examLevel, questionTypeStats, difficultyStats, stability, trend, practicePlan
    }

    init(from decoder: Decoder) throws {
        let container = try decoder.container(keyedBy: CodingKeys.self)
        analysisRunId = try container.decodeIfPresent(String.self, forKey: .analysisRunId)
        ruleVersion = try container.decodeIfPresent(Int.self, forKey: .ruleVersion) ?? 1
        computedAt = (try container.decodeIfPresent(String.self, forKey: .computedAt)).flatMap(FlexibleISO8601DateTranscoder.parse)
        rangeFrom = (try container.decodeIfPresent(String.self, forKey: .rangeFrom)).flatMap(FlexibleISO8601DateTranscoder.parse)
        filters = try container.decode(AnalysisFilters.self, forKey: .filters)
        summary = try container.decode(AnalysisSummary.self, forKey: .summary)
        scopeLabel = try container.decodeIfPresent(AnalysisLabel.self, forKey: .scopeLabel)
        crossSubjectPriorityEnabled = try container.decodeIfPresent(Bool.self, forKey: .crossSubjectPriorityEnabled) ?? false
        focusItems = try container.decodeIfPresent([AnalysisFocusItem].self, forKey: .focusItems) ?? []
        strengthItems = try container.decodeIfPresent([AnalysisStrengthItem].self, forKey: .strengthItems) ?? []
        progress = try container.decodeIfPresent([AnalysisProgressPoint].self, forKey: .progress) ?? []
        fullExamScores = try container.decodeIfPresent([AnalysisFullExamScore].self, forKey: .fullExamScores) ?? []
        subjectStats = try container.decodeIfPresent([AnalysisSubjectRow].self, forKey: .subjectStats) ?? []
        topicStats = try container.decodeIfPresent([AnalysisTopicRow].self, forKey: .topicStats) ?? []
        notices = try container.decodeIfPresent([AnalysisNotice].self, forKey: .notices) ?? []
        level = try container.decodeIfPresent(AnalysisLevelView.self, forKey: .level)
        examLevel = try container.decodeIfPresent(AnalysisExamLevel.self, forKey: .examLevel)
        questionTypeStats = try container.decodeIfPresent([AnalysisQuestionTypeStat].self, forKey: .questionTypeStats) ?? []
        difficultyStats = try container.decodeIfPresent([AnalysisDifficultyStat].self, forKey: .difficultyStats) ?? []
        stability = try container.decodeIfPresent(AnalysisStability.self, forKey: .stability)
        trend = try container.decodeIfPresent(AnalysisTrend.self, forKey: .trend)
        practicePlan = try container.decodeIfPresent(AnalysisPracticePlan.self, forKey: .practicePlan)
    }
}

struct AnalysisCommentaryPriority: Identifiable, Equatable, Hashable, Sendable, Decodable {
    let targetKind: AnalysisTargetKind
    let targetId: String
    let focus: String
    let evidence: String
    let observation: String
    let whyPriority: String
    let nextAction: String
    let selfCheck: String
    let practicePlan: String?

    var id: String { "\(targetKind.rawValue):\(targetId)" }

    private enum CodingKeys: String, CodingKey {
        case targetKind, targetId, focus, evidence, observation, whyPriority, nextAction, selfCheck, practicePlan
    }

    init(
        targetKind: AnalysisTargetKind,
        targetId: String,
        focus: String,
        evidence: String,
        observation: String,
        whyPriority: String,
        nextAction: String,
        selfCheck: String,
        practicePlan: String? = nil
    ) {
        self.targetKind = targetKind
        self.targetId = targetId
        self.focus = focus
        self.evidence = evidence
        self.observation = observation
        self.whyPriority = whyPriority
        self.nextAction = nextAction
        self.selfCheck = selfCheck
        self.practicePlan = practicePlan
    }

    init(from decoder: Decoder) throws {
        let container = try decoder.container(keyedBy: CodingKeys.self)
        let rawKind = try container.decode(String.self, forKey: .targetKind)
        targetKind = AnalysisTargetKind(rawValue: rawKind) ?? .topic
        targetId = try container.decode(String.self, forKey: .targetId)
        focus = try container.decode(String.self, forKey: .focus)
        evidence = try container.decode(String.self, forKey: .evidence)
        observation = try container.decode(String.self, forKey: .observation)
        whyPriority = try container.decode(String.self, forKey: .whyPriority)
        nextAction = try container.decode(String.self, forKey: .nextAction)
        selfCheck = try container.decode(String.self, forKey: .selfCheck)
        practicePlan = try container.decodeIfPresent(String.self, forKey: .practicePlan)
    }
}

struct AnalysisCommentaryStrength: Identifiable, Equatable, Hashable, Sendable, Decodable {
    let targetKind: AnalysisTargetKind
    let targetId: String
    let focus: String
    let evidence: String
    let keepUpAction: String

    var id: String { "\(targetKind.rawValue):\(targetId)" }

    private enum CodingKeys: String, CodingKey {
        case targetKind, targetId, focus, evidence, keepUpAction
    }

    init(
        targetKind: AnalysisTargetKind,
        targetId: String,
        focus: String,
        evidence: String,
        keepUpAction: String
    ) {
        self.targetKind = targetKind
        self.targetId = targetId
        self.focus = focus
        self.evidence = evidence
        self.keepUpAction = keepUpAction
    }

    init(from decoder: Decoder) throws {
        let container = try decoder.container(keyedBy: CodingKeys.self)
        let rawKind = try container.decode(String.self, forKey: .targetKind)
        targetKind = AnalysisTargetKind(rawValue: rawKind) ?? .topic
        targetId = try container.decode(String.self, forKey: .targetId)
        focus = try container.decode(String.self, forKey: .focus)
        evidence = try container.decode(String.self, forKey: .evidence)
        keepUpAction = try container.decode(String.self, forKey: .keepUpAction)
    }
}

enum AnalysisPreliminaryGroup: String, Codable, Equatable, Hashable, Sendable {
    case lower = "LOWER"
    case higher = "HIGHER"

    init(from decoder: Decoder) throws {
        let raw = try decoder.singleValueContainer().decode(String.self)
        self = AnalysisPreliminaryGroup(rawValue: raw) ?? .lower
    }
}

struct AnalysisCommentaryPreliminaryNote: Identifiable, Equatable, Hashable, Sendable, Decodable {
    let targetKind: AnalysisTargetKind
    let targetId: String
    let targetName: String
    let group: AnalysisPreliminaryGroup
    let focus: String
    let evidence: String
    let observation: String
    let nextAction: String

    var id: String { "\(targetKind.rawValue):\(targetId)" }

    private enum CodingKeys: String, CodingKey {
        case targetKind, targetId, targetName, group, focus, evidence, observation, nextAction
    }

    init(
        targetKind: AnalysisTargetKind,
        targetId: String,
        targetName: String,
        group: AnalysisPreliminaryGroup,
        focus: String,
        evidence: String,
        observation: String,
        nextAction: String
    ) {
        self.targetKind = targetKind
        self.targetId = targetId
        self.targetName = targetName
        self.group = group
        self.focus = focus
        self.evidence = evidence
        self.observation = observation
        self.nextAction = nextAction
    }

    init(from decoder: Decoder) throws {
        let container = try decoder.container(keyedBy: CodingKeys.self)
        let rawKind = try container.decode(String.self, forKey: .targetKind)
        targetKind = AnalysisTargetKind(rawValue: rawKind) ?? .topic
        targetId = try container.decode(String.self, forKey: .targetId)
        targetName = try container.decode(String.self, forKey: .targetName)
        let rawGroup = try container.decode(String.self, forKey: .group)
        group = AnalysisPreliminaryGroup(rawValue: rawGroup) ?? .lower
        focus = try container.decode(String.self, forKey: .focus)
        evidence = try container.decode(String.self, forKey: .evidence)
        observation = try container.decode(String.self, forKey: .observation)
        nextAction = try container.decode(String.self, forKey: .nextAction)
    }
}

struct AnalysisCommentaryNotEnoughData: Equatable, Hashable, Sendable, Decodable {
    let whatIsMissing: String
    let recommendedNextStep: String
}

struct AnalysisCommentaryContent: Equatable, Hashable, Sendable, Decodable {
    let summary: String
    let priorities: [AnalysisCommentaryPriority]
    let strengths: [AnalysisCommentaryStrength]
    let notEnoughData: AnalysisCommentaryNotEnoughData?
    let trend: String?
    let preliminary: Bool
    let preliminaryNotes: [AnalysisCommentaryPreliminaryNote]

    private enum CodingKeys: String, CodingKey {
        case summary, priorities, strengths, notEnoughData, trend, preliminary, preliminaryNotes
    }

    init(
        summary: String,
        priorities: [AnalysisCommentaryPriority] = [],
        strengths: [AnalysisCommentaryStrength] = [],
        notEnoughData: AnalysisCommentaryNotEnoughData? = nil,
        trend: String? = nil,
        preliminary: Bool = false,
        preliminaryNotes: [AnalysisCommentaryPreliminaryNote] = []
    ) {
        self.summary = summary
        self.priorities = priorities
        self.strengths = strengths
        self.notEnoughData = notEnoughData
        self.trend = trend
        self.preliminary = preliminary
        self.preliminaryNotes = preliminaryNotes
    }

    init(from decoder: Decoder) throws {
        let container = try decoder.container(keyedBy: CodingKeys.self)
        summary = try container.decode(String.self, forKey: .summary)
        priorities = try container.decodeIfPresent([AnalysisCommentaryPriority].self, forKey: .priorities) ?? []
        strengths = try container.decodeIfPresent([AnalysisCommentaryStrength].self, forKey: .strengths) ?? []
        notEnoughData = try container.decodeIfPresent(AnalysisCommentaryNotEnoughData.self, forKey: .notEnoughData)
        trend = try container.decodeIfPresent(String.self, forKey: .trend)
        preliminary = try container.decodeIfPresent(Bool.self, forKey: .preliminary) ?? false
        preliminaryNotes = try container.decodeIfPresent([AnalysisCommentaryPreliminaryNote].self, forKey: .preliminaryNotes) ?? []
    }
}

struct AnalysisCommentaryPayload: Equatable, Sendable, Decodable {
    let fingerprint: String
    let locale: String
    let state: AiBlockState<AnalysisCommentaryContent>
}

enum AnalysisFocusDisplayEntry: Identifiable, Equatable, Sendable {
    case standalone(AnalysisFocusItem)
    case subjectTopicGroup(subjectItemId: String, subjectName: String, items: [AnalysisFocusItem])

    var id: String {
        switch self {
        case let .standalone(item):
            item.id
        case let .subjectTopicGroup(subjectItemId, _, _):
            "group:\(subjectItemId)"
        }
    }
}

enum AnalysisFocusDisplayBuilder {
    static func build(
        focusItems: [AnalysisFocusItem],
        isWholeExamScope: Bool,
        locale: AppLocale
    ) -> [AnalysisFocusDisplayEntry] {
        guard isWholeExamScope else {
            return focusItems.map { .standalone($0) }
        }

        var entries: [AnalysisFocusDisplayEntry] = []
        var groupIndexBySubjectId: [String: Int] = [:]

        for item in focusItems {
            if item.kind == .topic && item.subjectLabelCode != .needsWork {
                if let existingIndex = groupIndexBySubjectId[item.subjectItemId],
                   case let .subjectTopicGroup(subjectItemId, subjectName, existingItems) = entries[existingIndex]
                {
                    entries[existingIndex] = .subjectTopicGroup(
                        subjectItemId: subjectItemId,
                        subjectName: subjectName,
                        items: existingItems + [item]
                    )
                } else {
                    groupIndexBySubjectId[item.subjectItemId] = entries.count
                    entries.append(
                        .subjectTopicGroup(
                            subjectItemId: item.subjectItemId,
                            subjectName: item.subjectDisplayName(locale: locale),
                            items: [item]
                        )
                    )
                }
            } else {
                entries.append(.standalone(item))
            }
        }
        return entries
    }
}

enum AnalysisStrings {
    static let table = "Analysis"

    static func text(
        _ key: String,
        locale: AppLocale,
        replacements: [String: String] = [:],
        bundle: Bundle = .main
    ) -> String {
        AppStrings.text(key, table: table, locale: locale, replacements: replacements, bundle: bundle)
    }
}

enum AnalysisFormat {
    static func pickName(vi: String?, en: String?, fallback: String, locale: AppLocale) -> String {
        let primary = locale == .en ? en : vi
        let secondary = locale == .en ? vi : en
        if let primary = primary?.trimmingCharacters(in: .whitespacesAndNewlines), !primary.isEmpty {
            return primary
        }
        if let secondary = secondary?.trimmingCharacters(in: .whitespacesAndNewlines), !secondary.isEmpty {
            return secondary
        }
        return fallback
    }

    static func formatPercent(_ rate: Double?, locale: AppLocale) -> String {
        guard let rate, rate.isFinite else { return "—" }
        let percent = (rate * 1000).rounded() / 10
        let isWhole = abs(percent.rounded() - percent) < 0.0001
        let decimalSeparator = locale == .en ? "." : ","
        if isWhole {
            return "\(Int(percent.rounded()))%"
        }
        let formatted = String(format: "%.1f", percent)
        return formatted.replacingOccurrences(of: ".", with: decimalSeparator) + "%"
    }

    static func formatScore(_ value: Double, locale: AppLocale) -> String {
        ResultFormat.formatScore(value, locale: locale)
    }

    static func formatShortDate(_ date: Date?) -> String {
        guard let date else { return "—" }
        let formatter = DateFormatter()
        formatter.calendar = Calendar(identifier: .gregorian)
        formatter.locale = Locale(identifier: "en_US_POSIX")
        formatter.timeZone = TimeZone(identifier: "Asia/Ho_Chi_Minh")
        formatter.dateFormat = "dd/MM"
        return formatter.string(from: date)
    }

    static func formatFullDate(_ date: Date?) -> String {
        guard let date else { return "—" }
        let formatter = DateFormatter()
        formatter.calendar = Calendar(identifier: .gregorian)
        formatter.locale = Locale(identifier: "en_US_POSIX")
        formatter.timeZone = TimeZone(identifier: "Asia/Ho_Chi_Minh")
        formatter.dateFormat = "dd/MM/yyyy"
        return formatter.string(from: date)
    }

    static func labelTitle(_ code: AnalysisLabelCode, locale: AppLocale) -> String {
        AnalysisStrings.text("analysis.label.\(code.rawValue)", locale: locale)
    }

    static func practiceStatusTitle(_ status: AnalysisPracticeStatus, locale: AppLocale) -> String {
        AnalysisStrings.text("analysis.practiceStatus.\(status.rawValue)", locale: locale)
    }

    static func scopeTitle(_ scope: AnalysisAttemptScope, locale: AppLocale) -> String {
        AnalysisStrings.text("analysis.scope.\(scope.rawValue)", locale: locale)
    }

    static func outcomeTitle(_ outcome: AnalysisBasisOutcome, locale: AppLocale) -> String {
        AnalysisStrings.text("analysis.outcome.\(outcome.rawValue)", locale: locale)
    }

    static func missingSummary(for label: AnalysisLabel, locale: AppLocale) -> AnalysisMissingSummary? {
        guard label.code == .notEnough else { return nil }

        let sampleQuestions = max(0, label.sampleQuestions)
        let requiredQuestions = max(0, label.requiredQuestions)
        let sampleAttempts = max(0, label.sampleAttempts)
        let haveKey = (locale == .en && sampleAttempts == 1)
            ? "analysis.missing.have.oneAttempt"
            : "analysis.missing.have.otherAttempts"
        let haveText = AnalysisStrings.text(
            haveKey,
            locale: locale,
            replacements: [
                "sample": String(sampleQuestions),
                "required": String(requiredQuestions),
                "attempts": String(sampleAttempts)
            ]
        )

        let sortedStrands: [AnalysisMissingStrandSummary] = label.missingStrands
            .enumerated()
            .filter { $0.element.missingCount > 0 }
            .sorted { lhs, rhs in
                if lhs.element.missingCount != rhs.element.missingCount {
                    return lhs.element.missingCount > rhs.element.missingCount
                }
                return lhs.offset < rhs.offset
            }
            .map { entry in
                let strand = entry.element
                let actual = max(0, strand.actualCount)
                let required = max(0, strand.requiredCount)
                let lineText = AnalysisStrings.text(
                    "analysis.missing.strandLine",
                    locale: locale,
                    replacements: [
                        "name": strand.name,
                        "actual": String(actual),
                        "required": String(required),
                        "missing": String(strand.missingCount)
                    ]
                )
                return AnalysisMissingStrandSummary(
                    strandKey: strand.strandKey,
                    name: strand.name,
                    actualCount: actual,
                    requiredCount: required,
                    missingCount: strand.missingCount,
                    lineText: lineText
                )
            }

        let missingQuestions = max(0, label.missingQuestions)
        let missingAttempts = max(0, label.missingAttempts)
        let strandCount = sortedStrands.count
        let hasQuantityGap = missingQuestions > 0 || missingAttempts > 0

        var needParts: [String] = []
        if hasQuantityGap {
            if missingQuestions > 0 {
                let key = (locale == .en && missingQuestions == 1)
                    ? "analysis.missing.need.oneQuestion"
                    : "analysis.missing.need.otherQuestions"
                needParts.append(
                    AnalysisStrings.text(key, locale: locale, replacements: ["count": String(missingQuestions)])
                )
            }
            if missingAttempts > 0 {
                let key = (locale == .en && missingAttempts == 1)
                    ? "analysis.missing.need.oneAttempt"
                    : "analysis.missing.need.otherAttempts"
                needParts.append(
                    AnalysisStrings.text(key, locale: locale, replacements: ["count": String(missingAttempts)])
                )
            }
            if strandCount > 0 {
                let key = (locale == .en && strandCount == 1)
                    ? "analysis.missing.need.oneStrand"
                    : "analysis.missing.need.otherStrands"
                needParts.append(
                    AnalysisStrings.text(key, locale: locale, replacements: ["count": String(strandCount)])
                )
            }
        } else if label.coverageUnknown {
            needParts.append(AnalysisStrings.text("analysis.missing.need.coverageUnknown", locale: locale))
        } else if strandCount > 0 {
            let key = (locale == .en && strandCount == 1)
                ? "analysis.missing.need.oneStrand"
                : "analysis.missing.need.otherStrands"
            needParts.append(
                AnalysisStrings.text(key, locale: locale, replacements: ["count": String(strandCount)])
            )
        }

        let expandsStrandsByDefault = !sortedStrands.isEmpty && !hasQuantityGap && !label.coverageUnknown
        return AnalysisMissingSummary(
            haveText: haveText,
            needParts: needParts,
            strands: sortedStrands,
            expandsStrandsByDefault: expandsStrandsByDefault
        )
    }

    static func toggleStrandsTitle(count: Int, expanded: Bool, locale: AppLocale) -> String {
        let key: String
        if expanded {
            key = (locale == .en && count == 1)
                ? "analysis.missing.strands.hideOne"
                : "analysis.missing.strands.hideOther"
        } else {
            key = (locale == .en && count == 1)
                ? "analysis.missing.strands.showOne"
                : "analysis.missing.strands.showOther"
        }
        return AnalysisStrings.text(key, locale: locale, replacements: ["count": String(count)])
    }

    static func noticeText(_ notice: AnalysisNotice, locale: AppLocale) -> String? {
        switch notice.code {
        case .noScoredAttempts:
            return AnalysisStrings.text("analysis.notice.noScoredAttempts", locale: locale)
        case .partialSubjectsPracticed:
            let namesKey = locale == .en ? "practicedSubjectNamesEn" : "practicedSubjectNamesVi"
            let fallbackKey = locale == .en ? "practicedSubjectNamesVi" : "practicedSubjectNamesEn"
            let names = notice.params[namesKey]?.stringArrayValue
                ?? notice.params[fallbackKey]?.stringArrayValue
                ?? notice.params["practicedSubjectCodes"]?.stringArrayValue
                ?? []
            let kind = notice.params["examKindCode"]?.stringValue ?? ""
            guard !names.isEmpty, !kind.isEmpty else { return nil }
            return AnalysisStrings.text(
                "analysis.notice.partialSubjects",
                locale: locale,
                replacements: [
                    "subjects": names.joined(separator: ", "),
                    "kind": kind
                ]
            )
        case .notEnoughData:
            return AnalysisStrings.text("analysis.notice.notEnoughData", locale: locale)
        case .noHighlightNeedsWork:
            return AnalysisStrings.text("analysis.notice.noHighlightNeedsWork", locale: locale)
        case .unknown:
            return nil
        }
    }

    static func summaryHeadline(model: PracticeAnalysisModel, locale: AppLocale) -> String {
        let attempts = String(model.summary.attemptCount)
        let answered = String(model.summary.answeredCount)
        let countable = String(model.summary.countableCount)
        let completion = formatPercent(model.summary.completionRate, locale: locale)

        if let subject = model.selectedSubjectOption {
            return AnalysisStrings.text(
                "analysis.summary.subjectLine",
                locale: locale,
                replacements: [
                    "attempts": attempts,
                    "subject": subject.displayName(locale: locale),
                    "answered": answered,
                    "countable": countable,
                    "completion": completion
                ]
            )
        }

        let kindCode = model.filters.selectedKindCode ?? ""
        return AnalysisStrings.text(
            "analysis.summary.examLine",
            locale: locale,
            replacements: [
                "attempts": attempts,
                "kind": kindCode,
                "answered": answered,
                "countable": countable,
                "completion": completion
            ]
        )
    }

    static func storefrontURL(webBaseURL: URL, kindCode: String) -> URL {
        var components = URLComponents(url: webBaseURL, resolvingAgainstBaseURL: false) ?? URLComponents()
        if !components.path.hasSuffix("/") {
            components.path += "/"
        }
        let trimmed = kindCode.trimmingCharacters(in: .whitespacesAndNewlines)
        components.queryItems = trimmed.isEmpty ? nil : [URLQueryItem(name: "kind", value: trimmed)]
        components.fragment = nil
        return components.url ?? webBaseURL
    }

    private static let knownQuestionTypes: Set<String> = [
        "SINGLE_CHOICE", "MULTIPLE_CHOICE", "TRUE_FALSE", "SHORT_ANSWER", "CLOZE", "MATCHING", "ESSAY"
    ]

    private static let knownDifficultyCodes: Set<String> = [
        "NB", "TH", "VD", "VDC", "UNASSIGNED"
    ]

    static func formatRoundedPercent(_ rate: Double?) -> String? {
        guard let rate, rate.isFinite else { return nil }
        let rounded = Int((rate * 100.0).rounded(.toNearestOrAwayFromZero))
        return "\(rounded)%"
    }

    static func levelTitle(_ code: AnalysisCompetencyLevelCode, locale: AppLocale) -> String {
        AnalysisStrings.text("analysis.level.\(code.rawValue)", locale: locale)
    }

    static func formatLevelChipText(
        _ level: AnalysisLevelView,
        includeInterval: Bool,
        locale: AppLocale
    ) -> String {
        let title = levelTitle(level.code, locale: locale)
        guard level.code != .notEnough, let rateText = formatRoundedPercent(level.rate) else {
            return title
        }
        if includeInterval,
           let lower = level.wilsonLower, lower.isFinite,
           let upper = level.wilsonUpper, upper.isFinite
        {
            let lowerPct = Int((lower * 100.0).rounded(.toNearestOrAwayFromZero))
            let upperPct = Int((upper * 100.0).rounded(.toNearestOrAwayFromZero))
            let interval = AnalysisStrings.text(
                "analysis.level.interval",
                locale: locale,
                replacements: [
                    "lower": String(lowerPct),
                    "upper": String(upperPct)
                ]
            )
            return "\(title) · \(rateText) (\(interval))"
        }
        return "\(title) · \(rateText)"
    }

    static func formatPoints(_ value: Double, locale: AppLocale, signed: Bool = false) -> String {
        guard value.isFinite else { return "—" }
        let rounded = (value * 10.0).rounded(.toNearestOrAwayFromZero) / 10.0
        let absVal = abs(rounded)
        let isWhole = abs(absVal.rounded() - absVal) < 0.0001
        let decimalSeparator = locale == .en ? "." : ","
        let magnitude: String = if isWhole {
            String(Int(absVal.rounded()))
        } else {
            String(format: "%.1f", absVal).replacingOccurrences(of: ".", with: decimalSeparator)
        }
        if !signed {
            return magnitude
        }
        if rounded > 0 {
            return "+\(magnitude)"
        }
        if rounded < 0 {
            return "−\(magnitude)"
        }
        return "0"
    }

    static func formatStabilityLine(_ stability: AnalysisStability, locale: AppLocale) -> String {
        guard stability.code != .notEnough, let stdDev = stability.stdDevPoints, stdDev.isFinite else {
            return AnalysisStrings.text("analysis.stability.notEnoughLine", locale: locale)
        }
        let status = AnalysisStrings.text("analysis.stability.\(stability.code.rawValue)", locale: locale)
        let points = formatPoints(stdDev, locale: locale, signed: false)
        return AnalysisStrings.text(
            "analysis.stability.detailLine",
            locale: locale,
            replacements: [
                "status": status,
                "points": points
            ]
        )
    }

    static func formatTrendLine(_ trend: AnalysisTrend, locale: AppLocale) -> String {
        guard trend.code != .notEnough, let delta = trend.deltaPoints, delta.isFinite else {
            return AnalysisStrings.text("analysis.trend.notEnoughLine", locale: locale)
        }
        let status = AnalysisStrings.text("analysis.trend.\(trend.code.rawValue)", locale: locale)
        let formattedDelta = formatPoints(delta, locale: locale, signed: true)
        return AnalysisStrings.text(
            "analysis.trend.detailLine",
            locale: locale,
            replacements: [
                "status": status,
                "delta": formattedDelta
            ]
        )
    }

    static func formatPracticePlan(_ plan: AnalysisPracticePlan, locale: AppLocale) -> String? {
        guard plan.kind == .practice else { return nil }
        var parts: [String] = []
        if let count = plan.questionCount, count > 0 {
            parts.append(
                AnalysisStrings.text(
                    "analysis.practicePlan.questionCount",
                    locale: locale,
                    replacements: ["count": String(count)]
                )
            )
        }
        if let levelCode = plan.levelCode?.trimmingCharacters(in: .whitespacesAndNewlines), !levelCode.isEmpty {
            parts.append(difficultyLevelTitle(code: levelCode, nameVi: nil, nameEn: nil, locale: locale))
        }
        if !plan.questionTypes.isEmpty {
            let types = plan.questionTypes.map { questionTypeTitle($0, locale: locale) }.joined(separator: ", ")
            if !types.isEmpty {
                parts.append(types)
            }
        }
        return parts.isEmpty ? nil : parts.joined(separator: " · ")
    }

    static func questionTypeTitle(_ rawType: String, locale: AppLocale) -> String {
        if rawType.isEmpty || rawType == "UNKNOWN_DEFAULT" {
            return UnknownDataStrings.updateToView(locale: locale)
        }
        guard knownQuestionTypes.contains(rawType) else { return rawType }
        return AnalysisStrings.text("analysis.questionType.\(rawType)", locale: locale)
    }

    static func difficultyLevelTitle(
        code: String,
        nameVi: String?,
        nameEn: String?,
        locale: AppLocale
    ) -> String {
        let fromPayload = pickName(vi: nameVi, en: nameEn, fallback: "", locale: locale)
        if !fromPayload.isEmpty {
            return fromPayload
        }
        if code.isEmpty || code == "UNKNOWN_DEFAULT" {
            return UnknownDataStrings.updateToView(locale: locale)
        }
        if knownDifficultyCodes.contains(code) {
            return AnalysisStrings.text("analysis.difficulty.\(code)", locale: locale)
        }
        return code
    }
}
