import Foundation

enum AttemptResultState: String, Codable, Hashable, Sendable, CaseIterable {
    case grading = "GRADING"
    case pendingReview = "PENDING_REVIEW"
    case scored = "SCORED"
    case gradingError = "GRADING_ERROR"
    case unknown = "UNKNOWN"

    init(contractState: WireEnum.AttemptResultResponseState?) {
        switch contractState {
        case .GRADING:
            self = .grading
        case .PENDING_REVIEW:
            self = .pendingReview
        case .SCORED:
            self = .scored
        case .GRADING_ERROR:
            self = .gradingError
        case .UNKNOWN_DEFAULT:
            self = .unknown
        case .STARTING, .IN_PROGRESS, .ABORTED, .none:
            self = .grading
        }
    }

    init?(reviewContractState: WireEnum.AttemptReviewResponseState?) {
        switch reviewContractState {
        case .GRADING:
            self = .grading
        case .PENDING_REVIEW:
            self = .pendingReview
        case .SCORED:
            self = .scored
        case .GRADING_ERROR:
            self = .gradingError
        case .UNKNOWN_DEFAULT:
            self = .unknown
        case .STARTING, .IN_PROGRESS, .ABORTED, .none:
            return nil
        }
    }
}

enum AttemptResultEndReason: Equatable, Hashable, Sendable {
    case submitted
    case timeUp
    case choiceTimeout
    case faultClosed
    case unknown(String)

    init?(contractReason: WireEnum.AttemptResultResponseEndReason?) {
        guard let contractReason else { return nil }
        switch contractReason {
        case .SUBMITTED:
            self = .submitted
        case .TIME_UP:
            self = .timeUp
        case .CHOICE_TIMEOUT:
            self = .choiceTimeout
        case .FAULT_CLOSED:
            self = .faultClosed
        case .UNKNOWN_DEFAULT:
            self = .unknown("")
        }
    }

    var localizationKey: String? {
        switch self {
        case .submitted: "result.endReasons.SUBMITTED"
        case .timeUp: "result.endReasons.TIME_UP"
        case .choiceTimeout: "result.endReasons.CHOICE_TIMEOUT"
        case .faultClosed: "result.endReasons.FAULT_CLOSED"
        case .unknown: nil
        }
    }

    var fallbackText: String {
        switch self {
        case .submitted: "SUBMITTED"
        case .timeUp: "TIME_UP"
        case .choiceTimeout: "CHOICE_TIMEOUT"
        case .faultClosed: "FAULT_CLOSED"
        case let .unknown(raw): raw
        }
    }
}

enum AttemptResultScope: Equatable, Hashable, Sendable {
    case full
    case part
    case subject
    case unknown(String)

    init?(rawValue: String?) {
        guard let rawValue, !rawValue.isEmpty else { return nil }
        switch rawValue {
        case "FULL": self = .full
        case "PART": self = .part
        case "SUBJECT": self = .subject
        default: self = .unknown(rawValue)
        }
    }

    var localizationKey: String? {
        switch self {
        case .full: "result.scopes.FULL"
        case .part: "result.scopes.PART"
        case .subject: "result.scopes.SUBJECT"
        case .unknown: nil
        }
    }

    var fallbackText: String {
        switch self {
        case .full: "FULL"
        case .part: "PART"
        case .subject: "SUBJECT"
        case let .unknown(raw): raw
        }
    }
}

struct AttemptResultStats: Equatable, Hashable, Sendable {
    let correctCount: Int
    let partialCount: Int
    let wrongCount: Int
    let blankCount: Int
    let pendingReviewCount: Int
    let totalCount: Int

    init(
        correctCount: Int,
        partialCount: Int,
        wrongCount: Int,
        blankCount: Int,
        pendingReviewCount: Int,
        totalCount: Int? = nil
    ) {
        self.correctCount = correctCount
        self.partialCount = partialCount
        self.wrongCount = wrongCount
        self.blankCount = blankCount
        self.pendingReviewCount = pendingReviewCount
        self.totalCount = totalCount ?? (correctCount + partialCount + wrongCount + blankCount + pendingReviewCount)
    }

    init(dto: Components.Schemas.AttemptResultUnitStats) {
        let correct = Int(dto.correctCount ?? 0)
        let partial = Int(dto.partialCount ?? 0)
        let wrong = Int(dto.wrongCount ?? 0)
        let blank = Int(dto.blankCount ?? 0)
        let pending = Int(dto.pendingReviewCount ?? 0)
        self.init(
            correctCount: correct,
            partialCount: partial,
            wrongCount: wrong,
            blankCount: blank,
            pendingReviewCount: pending,
            totalCount: dto.totalCount.map(Int.init)
        )
    }
}

struct AttemptChoiceItem: Equatable, Hashable, Sendable {
    let key: String
    let optionCode: String
    let subjectCodes: [String]
}

struct AttemptResultPartItem: Identifiable, Equatable, Hashable, Sendable {
    let id: String
    let partId: String?
    let partCode: String?
    let partName: String?
    let ord: Int?
    let skipped: Bool
    let pendingReview: Bool
    let score: Double?
    let maxScore: Double?
    let stats: AttemptResultStats?

    var displayTitle: String {
        if let partName, !partName.isEmpty { return partName }
        if let partCode, !partCode.isEmpty { return partCode }
        return "—"
    }
}

struct AttemptResultSegmentItem: Identifiable, Equatable, Hashable, Sendable {
    let id: String
    let partCode: String?
    let code: String?
    let name: String?
    let fromPosition: Int?
    let toPosition: Int?
    let pendingReview: Bool
    let score: Double?
    let maxPoints: Double?
    let stats: AttemptResultStats?

    var displayTitle: String {
        if let name, !name.isEmpty { return name }
        if let code, !code.isEmpty { return code }
        return "—"
    }
}

struct AttemptResultSubjectItem: Identifiable, Equatable, Hashable, Sendable {
    let id: String
    let code: String?
    let name: String?
    let pendingReview: Bool
    let score: Double?
    let maxScore: Double?
    let stats: AttemptResultStats?
}

struct AttemptResultVactSubsectionItem: Identifiable, Equatable, Hashable, Sendable {
    let id: String
    let sectionId: String?
    let label: String?
    let questionCount: Int?
    let correctCount: Int
    let totalCount: Int
    let correctRate: Double
}

struct AttemptResultVactComponentItem: Identifiable, Equatable, Hashable, Sendable {
    let id: String
    let componentCode: String
    let name: String?
    let correctCount: Int
    let totalCount: Int
    let correctRate: Double
    let subsections: [AttemptResultVactSubsectionItem]
}

struct AttemptEvaluationLevel: Equatable, Hashable, Sendable {
    let code: AnalysisCompetencyLevelCode
    let rate: Double?

    init(code: AnalysisCompetencyLevelCode, rate: Double? = nil) {
        self.code = code
        self.rate = rate
    }

    init(dto: Components.Schemas.AttemptEvaluationLevel?) {
        let mappedCode = dto?.code.flatMap { AnalysisCompetencyLevelCode(rawValue: $0.rawValue) } ?? .notEnough
        self.code = mappedCode
        self.rate = mappedCode == .notEnough ? nil : dto?.rate
    }

    var asLevelView: AnalysisLevelView {
        AnalysisLevelView(code: code, rate: rate)
    }
}

struct AttemptEvaluationQuestionTypeStat: Identifiable, Equatable, Hashable, Sendable {
    let id: String
    let questionType: String
    let total: Int
    let correct: Int
    let partial: Int
    let wrong: Int
    let blank: Int
    let rate: Double?
    let level: AttemptEvaluationLevel

    init(
        id: String? = nil,
        questionType: String,
        total: Int,
        correct: Int,
        partial: Int,
        wrong: Int,
        blank: Int,
        rate: Double?,
        level: AttemptEvaluationLevel
    ) {
        self.id = id ?? questionType
        self.questionType = questionType
        self.total = total
        self.correct = correct
        self.partial = partial
        self.wrong = wrong
        self.blank = blank
        self.rate = rate
        self.level = level
    }

    init(dto: Components.Schemas.AttemptEvaluationQuestionTypeStat, index: Int = 0) {
        let rawType = dto.questionType?.rawValue ?? ""
        self.questionType = rawType
        self.id = (dto.questionType == .UNKNOWN_DEFAULT || rawType.isEmpty)
            ? "UNKNOWN_DEFAULT-\(index)"
            : rawType
        self.total = Int(dto.total ?? 0)
        self.correct = Int(dto.correct ?? 0)
        self.partial = Int(dto.partial ?? 0)
        self.wrong = Int(dto.wrong ?? 0)
        self.blank = Int(dto.blank ?? 0)
        self.rate = dto.rate
        self.level = AttemptEvaluationLevel(dto: dto.level)
    }
}

struct AttemptEvaluationDifficultyStat: Identifiable, Equatable, Hashable, Sendable {
    let id: String
    let levelCode: String
    let levelItemId: String?
    let nameVi: String?
    let nameEn: String?
    let total: Int
    let correct: Int
    let partial: Int
    let wrong: Int
    let blank: Int
    let rate: Double?
    let level: AttemptEvaluationLevel

    init(
        id: String? = nil,
        levelCode: String,
        levelItemId: String?,
        nameVi: String?,
        nameEn: String?,
        total: Int,
        correct: Int,
        partial: Int,
        wrong: Int,
        blank: Int,
        rate: Double?,
        level: AttemptEvaluationLevel
    ) {
        self.id = id ?? (levelItemId ?? levelCode)
        self.levelCode = levelCode
        self.levelItemId = levelItemId
        self.nameVi = nameVi
        self.nameEn = nameEn
        self.total = total
        self.correct = correct
        self.partial = partial
        self.wrong = wrong
        self.blank = blank
        self.rate = rate
        self.level = level
    }

    init(dto: Components.Schemas.AttemptEvaluationDifficultyStat, index: Int = 0) {
        let code = dto.levelCode?.rawValue ?? "UNASSIGNED"
        self.levelCode = code
        self.levelItemId = dto.levelItemId
        if let itemId = dto.levelItemId, !itemId.isEmpty {
            self.id = itemId
        } else if dto.levelCode == .UNKNOWN_DEFAULT {
            self.id = "UNKNOWN_DEFAULT-\(index)"
        } else {
            self.id = code
        }
        self.nameVi = dto.nameVi
        self.nameEn = dto.nameEn
        self.total = Int(dto.total ?? 0)
        self.correct = Int(dto.correct ?? 0)
        self.partial = Int(dto.partial ?? 0)
        self.wrong = Int(dto.wrong ?? 0)
        self.blank = Int(dto.blank ?? 0)
        self.rate = dto.rate
        self.level = AttemptEvaluationLevel(dto: dto.level)
    }

    func displayName(locale: AppLocale) -> String {
        AnalysisFormat.difficultyLevelTitle(
            code: levelCode,
            nameVi: nameVi,
            nameEn: nameEn,
            locale: locale
        )
    }
}

struct AttemptEvaluation: Equatable, Hashable, Sendable {
    let level: AttemptEvaluationLevel
    let rate: Double?
    let correct: Int
    let partial: Int
    let wrong: Int
    let blank: Int
    let pendingReview: Int
    let questionTypeStats: [AttemptEvaluationQuestionTypeStat]
    let difficultyStats: [AttemptEvaluationDifficultyStat]

    init(
        level: AttemptEvaluationLevel,
        rate: Double?,
        correct: Int,
        partial: Int,
        wrong: Int,
        blank: Int,
        pendingReview: Int,
        questionTypeStats: [AttemptEvaluationQuestionTypeStat],
        difficultyStats: [AttemptEvaluationDifficultyStat]
    ) {
        self.level = level
        self.rate = rate
        self.correct = correct
        self.partial = partial
        self.wrong = wrong
        self.blank = blank
        self.pendingReview = pendingReview
        self.questionTypeStats = questionTypeStats
        self.difficultyStats = difficultyStats
    }

    init(dto: Components.Schemas.AttemptEvaluation) {
        self.level = AttemptEvaluationLevel(dto: dto.level)
        self.rate = dto.rate
        self.correct = Int(dto.correct ?? 0)
        self.partial = Int(dto.partial ?? 0)
        self.wrong = Int(dto.wrong ?? 0)
        self.blank = Int(dto.blank ?? 0)
        self.pendingReview = Int(dto.pendingReview ?? 0)
        self.questionTypeStats = (dto.questionTypeStats ?? []).enumerated().map {
            AttemptEvaluationQuestionTypeStat(dto: $0.element, index: $0.offset)
        }
        self.difficultyStats = (dto.difficultyStats ?? []).enumerated().map {
            AttemptEvaluationDifficultyStat(dto: $0.element, index: $0.offset)
        }
    }
}

struct AttemptPreliminaryCriterion: Identifiable, Equatable, Hashable, Sendable {
    let id: String
    let name: String
    let points: Double?
    let max: Double?
    let reason: String?

    init(id: String, name: String, points: Double?, max: Double?, reason: String?) {
        self.id = id
        self.name = name
        self.points = points
        self.max = max
        self.reason = reason
    }

    init(dto: Components.Schemas.AttemptPreliminaryCriterion, index: Int) {
        let trimmedId = dto.id?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
        let trimmedName = dto.name?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
        self.id = trimmedId.isEmpty ? "criterion-\(index + 1)" : trimmedId
        self.name = trimmedName.isEmpty ? self.id : trimmedName
        self.points = dto.points
        self.max = dto.max
        let trimmedReason = dto.reason?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
        self.reason = trimmedReason.isEmpty ? nil : trimmedReason
    }
}

struct AttemptPreliminaryItem: Identifiable, Equatable, Hashable, Sendable {
    let itemId: String
    let number: Int
    let points: Double?
    let max: Double?
    let criteria: [AttemptPreliminaryCriterion]
    let summary: String?

    var id: String { itemId }

    init(
        itemId: String,
        number: Int,
        points: Double?,
        max: Double?,
        criteria: [AttemptPreliminaryCriterion],
        summary: String?
    ) {
        self.itemId = itemId
        self.number = number
        self.points = points
        self.max = max
        self.criteria = criteria
        self.summary = summary
    }

    init(dto: Components.Schemas.AttemptPreliminaryItem, index: Int = 0) {
        let rawId = dto.itemId?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
        self.itemId = rawId.isEmpty ? "prelim-\(index + 1)" : rawId
        self.number = Int(dto.number ?? Int32(index + 1))
        self.points = dto.points
        self.max = dto.max
        self.criteria = (dto.criteria ?? []).enumerated().map { idx, c in
            AttemptPreliminaryCriterion(dto: c, index: idx)
        }
        let trimmedSummary = dto.summary?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
        self.summary = trimmedSummary.isEmpty ? nil : trimmedSummary
    }
}

struct AttemptPreliminaryTotal: Equatable, Hashable, Sendable {
    let displayScore: Double
    let scaleMax: Double?

    init(displayScore: Double, scaleMax: Double?) {
        self.displayScore = displayScore
        self.scaleMax = scaleMax
    }

    init?(dto: Components.Schemas.AttemptPreliminaryTotal?) {
        guard let dto, let displayScore = dto.displayScore else {
            return nil
        }
        self.displayScore = displayScore
        self.scaleMax = dto.scaleMax
    }
}

struct AttemptPreliminaryResult: Equatable, Hashable, Sendable {
    let items: [AttemptPreliminaryItem]
    let total: AttemptPreliminaryTotal?

    var isEmpty: Bool {
        items.isEmpty && total == nil
    }

    init(items: [AttemptPreliminaryItem], total: AttemptPreliminaryTotal?) {
        self.items = items
        self.total = total
    }

    init?(dto: Components.Schemas.AttemptPreliminaryResult?) {
        guard let dto else { return nil }
        let mappedItems = (dto.items ?? []).enumerated().map { idx, item in
            AttemptPreliminaryItem(dto: item, index: idx)
        }
        let mappedTotal = AttemptPreliminaryTotal(dto: dto.total)
        guard !mappedItems.isEmpty || mappedTotal != nil else { return nil }
        self.items = mappedItems
        self.total = mappedTotal
    }
}

enum AppealCaseState: Equatable, Hashable, Sendable {
    case submitted
    case approved
    case resolved
    case rejected
    case unknown(String)

    init(rawValue: String) {
        switch rawValue {
        case "SUBMITTED": self = .submitted
        case "APPROVED": self = .approved
        case "RESOLVED": self = .resolved
        case "REJECTED": self = .rejected
        default: self = .unknown(rawValue)
        }
    }
}

struct AttemptOpenAppeal: Equatable, Hashable, Sendable {
    let state: AppealCaseState

    init(state: AppealCaseState) {
        self.state = state
    }

    init?(dto: Components.Schemas.AttemptOpenAppeal?) {
        guard let raw = dto?.state?.trimmingCharacters(in: .whitespacesAndNewlines), !raw.isEmpty else {
            return nil
        }
        self.state = AppealCaseState(rawValue: raw)
    }
}

struct AttemptLastAppeal: Equatable, Hashable, Sendable {
    let state: AppealCaseState
    let rejectReason: String?
    let before: Double?
    let after: Double?

    init(state: AppealCaseState, rejectReason: String?, before: Double?, after: Double?) {
        self.state = state
        self.rejectReason = rejectReason
        self.before = before
        self.after = after
    }

    init?(dto: Components.Schemas.AttemptLastAppeal?) {
        guard let raw = dto?.state?.trimmingCharacters(in: .whitespacesAndNewlines), !raw.isEmpty else {
            return nil
        }
        self.state = AppealCaseState(rawValue: raw)
        let reason = dto?.rejectReason?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
        self.rejectReason = reason.isEmpty ? nil : reason
        self.before = dto?.before
        self.after = dto?.after
    }
}

struct AttemptAppealStatus: Equatable, Hashable, Sendable {
    let canSubmit: Bool
    let windowEndsAt: Date?
    let remaining: Int
    let openCase: AttemptOpenAppeal?
    let last: AttemptLastAppeal?

    var hasOpenCase: Bool {
        openCase != nil
    }

    init(
        canSubmit: Bool,
        windowEndsAt: Date?,
        remaining: Int,
        openCase: AttemptOpenAppeal?,
        last: AttemptLastAppeal?
    ) {
        self.canSubmit = canSubmit
        self.windowEndsAt = windowEndsAt
        self.remaining = remaining
        self.openCase = openCase
        self.last = last
    }

    init?(dto: Components.Schemas.AttemptAppealStatus?) {
        guard let dto else { return nil }
        self.canSubmit = dto.canSubmit ?? false
        self.windowEndsAt = dto.windowEndsAt
        self.remaining = max(0, Int(dto.remaining ?? 0))
        self.openCase = AttemptOpenAppeal(dto: dto.openCase)
        self.last = AttemptLastAppeal(dto: dto.last)
    }
}

struct SubmittedAppealResult: Equatable, Hashable, Sendable {
    let state: AppealCaseState
    let submittedAt: Date

    init(state: AppealCaseState, submittedAt: Date) {
        self.state = state
        self.submittedAt = submittedAt
    }

    init(dto: Components.Schemas.AppealView) {
        self.state = AppealCaseState(rawValue: dto.state)
        self.submittedAt = dto.submittedAt
    }
}

struct AppealSelectableEssayItem: Identifiable, Equatable, Hashable, Sendable {
    let itemId: String
    let displayNo: Int
    let earnedPoints: Double?
    let pointsMax: Double

    var id: String { itemId }
}

struct AttemptResult: Equatable, Hashable, Sendable {
    let attemptId: String
    let officialRevisionId: String?
    let examName: String
    let examKindCode: String?
    let scope: AttemptResultScope?
    let partCode: String?
    let partName: String?
    let subjectCode: String?
    let attemptNo: Int?
    let state: AttemptResultState
    let regrading: Bool
    let endReason: AttemptResultEndReason?
    let startedAt: Date?
    let finishedAt: Date?
    let displayScore: Double?
    let rawScore: Double?
    let scaleMax: Double?
    let rawMaxScore: Double?
    let reviewAvailable: Bool
    let compensated: Bool
    let faultFlag: String?
    let faultReason: String?
    // Intentionally omits `faultMessage` so UI layers cannot display raw backend fault copy (R-149 / AC-580).
    let choices: [AttemptChoiceItem]
    let statistics: AttemptResultStats?
    let parts: [AttemptResultPartItem]
    let segments: [AttemptResultSegmentItem]
    let subjects: [AttemptResultSubjectItem]
    let vactComponents: [AttemptResultVactComponentItem]
    let evaluation: AttemptEvaluation?
    let preliminary: AttemptPreliminaryResult?
    let essayAiPending: Bool
    let appeal: AttemptAppealStatus?

    init(dto: Components.Schemas.AttemptResultResponse, fallbackAttemptId: String) {
        self.attemptId = dto.attemptId ?? fallbackAttemptId
        self.officialRevisionId = dto.officialRevisionId
        self.examName = dto.examName ?? ""
        self.examKindCode = Self.nonEmpty(dto.examKindCode)
        self.scope = AttemptResultScope(rawValue: dto.scope)
        self.partCode = Self.nonEmpty(dto.partCode)
        self.partName = Self.nonEmpty(dto.partName)
        self.subjectCode = Self.nonEmpty(dto.subjectCode)
        self.attemptNo = dto.attemptNo.map(Int.init)
        self.state = AttemptResultState(contractState: dto.state)
        self.regrading = dto.regrading ?? false
        self.endReason = AttemptResultEndReason(contractReason: dto.endReason)
        self.startedAt = dto.startedAt
        self.finishedAt = dto.finishedAt
        self.displayScore = dto.displayScore
        self.rawScore = dto.rawScore
        self.scaleMax = dto.scaleMax
        self.rawMaxScore = dto.rawMaxScore
        self.reviewAvailable = dto.reviewAvailable ?? false
        self.compensated = dto.compensated ?? false
        self.faultFlag = Self.nonEmpty(dto.faultFlag)
        self.faultReason = Self.nonEmpty(dto.faultReason)

        let rawChoices = dto.choices?.additionalProperties ?? [:]
        self.choices = rawChoices.keys.sorted().compactMap { key in
            guard let summary = rawChoices[key] else { return nil }
            let code = summary.optionCode.trimmingCharacters(in: .whitespacesAndNewlines)
            guard !code.isEmpty else { return nil }
            return AttemptChoiceItem(
                key: key,
                optionCode: code,
                subjectCodes: summary.subjectCodes ?? []
            )
        }

        self.statistics = dto.statistics.map(AttemptResultStats.init(dto:))
        self.parts = (dto.parts ?? []).enumerated().map { index, part in
            AttemptResultPartItem(
                id: part.partId ?? part.partCode ?? "part-\(index)",
                partId: Self.nonEmpty(part.partId),
                partCode: Self.nonEmpty(part.partCode),
                partName: Self.nonEmpty(part.partName),
                ord: part.ord.map(Int.init),
                skipped: part.skipped ?? false,
                pendingReview: part.pendingReview ?? false,
                score: part.score,
                maxScore: part.maxScore,
                stats: part.stats.map(AttemptResultStats.init(dto:))
            )
        }
        self.segments = (dto.segments ?? []).enumerated().map { index, segment in
            AttemptResultSegmentItem(
                id: "\(segment.partCode ?? "")-\(segment.code ?? String(index))",
                partCode: Self.nonEmpty(segment.partCode),
                code: Self.nonEmpty(segment.code),
                name: Self.nonEmpty(segment.name),
                fromPosition: segment.fromPosition.map(Int.init),
                toPosition: segment.toPosition.map(Int.init),
                pendingReview: segment.pendingReview ?? false,
                score: segment.score,
                maxPoints: segment.maxPoints,
                stats: segment.stats.map(AttemptResultStats.init(dto:))
            )
        }
        self.subjects = (dto.subjects ?? []).enumerated().map { index, subject in
            AttemptResultSubjectItem(
                id: subject.code ?? "subject-\(index)",
                code: Self.nonEmpty(subject.code),
                name: Self.nonEmpty(subject.name),
                pendingReview: subject.pendingReview ?? false,
                score: subject.score,
                maxScore: subject.maxScore,
                stats: subject.stats.map(AttemptResultStats.init(dto:))
            )
        }
        self.vactComponents = (dto.vactComponents ?? []).enumerated().map { index, comp in
            let code = comp.componentCode ?? ""
            let subs = (comp.subsections ?? []).enumerated().map { sIdx, sub in
                let qCount = sub.questionCount.map(Int.init)
                let total = sub.totalCount.map(Int.init) ?? qCount ?? 0
                return AttemptResultVactSubsectionItem(
                    id: sub.sectionId ?? "\(code)-sub-\(sIdx)",
                    sectionId: Self.nonEmpty(sub.sectionId),
                    label: Self.nonEmpty(sub.label),
                    questionCount: qCount,
                    correctCount: Int(sub.correctCount ?? 0),
                    totalCount: total,
                    correctRate: sub.correctRate ?? 0
                )
            }
            return AttemptResultVactComponentItem(
                id: code.isEmpty ? "vact-\(index)" : code,
                componentCode: code,
                name: Self.nonEmpty(comp.name),
                correctCount: Int(comp.correctCount ?? 0),
                totalCount: Int(comp.totalCount ?? 0),
                correctRate: comp.correctRate ?? 0,
                subsections: subs
            )
        }
        self.evaluation = dto.evaluation.map(AttemptEvaluation.init(dto:))
        self.preliminary = AttemptPreliminaryResult(dto: dto.preliminary)
        self.essayAiPending = dto.essayAiPending ?? false
        self.appeal = AttemptAppealStatus(dto: dto.appeal)
    }

    var visiblePreliminary: AttemptPreliminaryResult? {
        guard state == .pendingReview, !regrading, let preliminary, !preliminary.isEmpty else {
            return nil
        }
        return preliminary
    }

    var isVact: Bool {
        examKindCode == "VACT"
    }

    var showsSystemFaultBanner: Bool {
        compensated || faultFlag == "SYSTEM_FAULT" || endReason == .faultClosed
    }

    var canOpenReview: Bool {
        reviewAvailable && (state == .scored || state == .pendingReview)
    }

    var isPendingUnregraded: Bool {
        state == .pendingReview && !regrading
    }

    private static func nonEmpty(_ value: String?) -> String? {
        guard let trimmed = value?.trimmingCharacters(in: .whitespacesAndNewlines), !trimmed.isEmpty else {
            return nil
        }
        return trimmed
    }
}
