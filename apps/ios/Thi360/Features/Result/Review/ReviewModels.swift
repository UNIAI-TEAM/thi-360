import Foundation

struct ReviewPartItem: Identifiable, Equatable, Hashable, Sendable {
    let id: String
    let partId: String?
    let partCode: String?
    let partName: String?
    let ord: Int
    let state: String?
    let pendingReview: Bool
    let score: Double?
    let maxScore: Double?

    var isSkipped: Bool {
        state == "SKIPPED"
    }

    var displayTitle: String {
        if let partName, !partName.isEmpty { return partName }
        if let partCode, !partCode.isEmpty { return partCode }
        return "—"
    }

    var stableKey: String {
        partCode ?? partId ?? id
    }
}

struct ReviewEssayCriterionRow: Identifiable, Equatable, Hashable, Sendable {
    let id: String
    let index: Int
    let criterionId: String?
    let name: String?
    let points: Double?
    let max: Double?
    let comment: String?

    init(
        id: String,
        index: Int,
        criterionId: String?,
        name: String? = nil,
        points: Double?,
        max: Double? = nil,
        comment: String?
    ) {
        self.id = id
        self.index = index
        self.criterionId = criterionId
        self.name = name
        self.points = points
        self.max = max
        self.comment = comment
    }
}

struct ReviewEssayCriteriaSectionModel: Identifiable, Equatable, Hashable, Sendable {
    let id: String
    let childDisplayNo: Int?
    let criteria: [ReviewEssayCriterionRow]
}

struct ReviewEssayPreliminarySectionModel: Identifiable, Equatable, Hashable, Sendable {
    let id: String
    let childDisplayNo: Int?
    let preliminary: AttemptPreliminaryItem
}

struct ReviewGroup: Identifiable, Equatable, Hashable, Sendable {
    let id: String
    let partId: String?
    let partCode: String?
    let displayNo: Int
    let rangeFrom: Int?
    let rangeTo: Int?
    let outcome: QuestionOutcome
    let item: QuestionItem
    let studentAnswer: AnswerValue?
    let childAnswers: [String: AnswerValue]
    let mode: QuestionMode
    let essayCriteria: [ReviewEssayCriteriaSectionModel]
    let essayPreliminary: [ReviewEssayPreliminarySectionModel]
    let blankNumbers: [Int]?

    init(
        id: String,
        partId: String?,
        partCode: String?,
        displayNo: Int,
        rangeFrom: Int?,
        rangeTo: Int?,
        outcome: QuestionOutcome,
        item: QuestionItem,
        studentAnswer: AnswerValue?,
        childAnswers: [String: AnswerValue],
        mode: QuestionMode,
        essayCriteria: [ReviewEssayCriteriaSectionModel],
        essayPreliminary: [ReviewEssayPreliminarySectionModel] = [],
        blankNumbers: [Int]? = nil
    ) {
        self.id = id
        self.partId = partId
        self.partCode = partCode
        self.displayNo = displayNo
        self.rangeFrom = rangeFrom
        self.rangeTo = rangeTo
        self.outcome = outcome
        self.item = item
        self.studentAnswer = studentAnswer
        self.childAnswers = childAnswers
        self.mode = mode
        self.essayCriteria = essayCriteria
        self.essayPreliminary = essayPreliminary
        self.blankNumbers = blankNumbers
    }

    var badgeText: String {
        if let rangeFrom, let rangeTo {
            return "\(rangeFrom)–\(rangeTo)"
        }
        return String(displayNo)
    }

    func accessibleTitle(locale: AppLocale) -> String {
        if let rangeFrom, let rangeTo {
            return ResultStrings.text(
                "review.questionRangeLabel",
                locale: locale,
                replacements: ["from": String(rangeFrom), "to": String(rangeTo)]
            )
        }
        return ResultStrings.text(
            "review.questionLabel",
            locale: locale,
            replacements: ["no": String(displayNo)]
        )
    }
}

struct ReviewPaletteSummary: Equatable, Hashable, Sendable {
    let correct: Int
    let partial: Int
    let wrong: Int
    let blank: Int
}

enum ReviewAiPresentation: Equatable, Sendable {
    case hidden
    case inlineCard(showNoBenefitCard: Bool)
    case expandableButton
}

enum ReviewAiDisplayPolicy {
    static func supportsExplanation(item: QuestionItem, outcome: QuestionOutcome?) -> Bool {
        if outcome == .pendingReview {
            return false
        }
        switch item {
        case .questionSet, .essay, .unsupported:
            return false
        case .singleChoice, .multipleChoice, .shortAnswer, .cloze, .trueFalse, .matching:
            return true
        }
    }

    static func presentation(
        for state: AiBlockState<AiExplanationContent>?,
        rejectedNoBenefitCode: String?
    ) -> ReviewAiPresentation {
        guard let state else { return .hidden }
        switch state {
        case .hidden, .mediaUnsupported:
            return .hidden
        case .noBenefit:
            return rejectedNoBenefitCode != nil ? .inlineCard(showNoBenefitCard: true) : .hidden
        case .paused, .notEnoughData, .unknown:
            return .inlineCard(showNoBenefitCard: false)
        case .creatable, .generating, .failed, .ready, .outdated:
            return .expandableButton
        }
    }

    static func normalizeExplanationState(
        _ state: AiBlockState<AiExplanationContent>
    ) -> AiBlockState<AiExplanationContent> {
        switch state {
        case .generating:
            return .generating(previous: nil)
        case let .failed(failure, _):
            return .failed(failure: failure, previous: nil)
        case let .outdated(_, refresh):
            return refresh == .create ? .creatable : .paused
        case .hidden, .creatable, .ready, .paused, .noBenefit, .mediaUnsupported, .notEnoughData, .unknown:
            return state
        }
    }
}

struct ReviewModel: Equatable, Sendable {
    let attemptId: String
    let state: AttemptResultState?
    let selectedPartCode: String?
    let parts: [ReviewPartItem]
    let groups: [ReviewGroup]
    var resultSummary: AttemptResult?

    func groups(for part: ReviewPartItem?) -> [ReviewGroup] {
        guard let part else { return groups }
        return groups.filter { group in
            if let pId = part.partId, let gId = group.partId, pId == gId {
                return true
            }
            if let pCode = part.partCode, let gCode = group.partCode, pCode == gCode {
                return true
            }
            return false
        }
    }

    static func paletteSummary(for groups: [ReviewGroup]) -> ReviewPaletteSummary {
        var correct = 0
        var partial = 0
        var wrong = 0
        var blank = 0

        func tally(_ outcome: QuestionOutcome?) {
            switch outcome {
            case .correct:
                correct += 1
            case .partial:
                partial += 1
            case .wrong:
                wrong += 1
            case .blank, .pendingReview, .none:
                blank += 1
            case .unknown:
                break
            }
        }

        for group in groups {
            if case let .questionSet(_, _, _, _, _, children) = group.item, !children.isEmpty {
                let childReviews = group.mode.reviewData?.children ?? [:]
                for child in children {
                    tally(childReviews[child.id]?.outcome)
                }
            } else {
                tally(group.outcome)
            }
        }

        return ReviewPaletteSummary(
            correct: correct,
            partial: partial,
            wrong: wrong,
            blank: blank
        )
    }
}
