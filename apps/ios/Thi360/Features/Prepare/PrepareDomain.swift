import Foundation

typealias AttemptPrepareResponse = Components.Schemas.AttemptPrepareResponse

enum PrepareConstants {
    static let reviewBuildMode = "REVIEW"
}

enum StartGate: Equatable, Sendable {
    case open
    case inProgress(attemptId: String)
    case exhausted(isClassAssigned: Bool)
    case noServingOption

    static func resolve(response: AttemptPrepareResponse) -> StartGate {
        if let open = response.openAttempt,
           open.state == .IN_PROGRESS,
           let attemptId = open.attemptId?.trimmingCharacters(in: .whitespacesAndNewlines),
           !attemptId.isEmpty
        {
            return .inProgress(attemptId: attemptId)
        }

        if response.attemptsLeft <= 0 {
            return .exhausted(isClassAssigned: response.grantSource?.source == .CLASS)
        }

        if response.afterStartChoices.contains(where: { ($0.options ?? []).isEmpty }) {
            return .noServingOption
        }

        return .open
    }
}

enum StartRefusal: Equatable, Sendable {
    case noAttemptsLeft
    case noServingOption
    case rateLimited
    case generic
}

enum StartState: Equatable, Sendable {
    case idle
    case sending
    case refused(StartRefusal)
}

enum AttemptOpenState: Equatable, Sendable {
    case starting
    case inProgress
    case aborted(abortReason: String?)
    case closed
}

enum StartOutcome: Equatable, Sendable {
    case reloadPreparation
    case opened(attemptId: String, AttemptOpenState)
    case refused(StartRefusal)
}

enum WaitingPhase: Equatable, Sendable {
    case polling(elapsed: TimeInterval)
    case busy
    case autoRetrying(used: Int)
    case failed(abortReason: String?)
    case retrying
    case retryRefused(StartRefusal)
}

enum WaitingOrigin: Equatable, Sendable {
    case prepare
    case player
}

enum PrepareTimingDisplay: Equatable, Sendable {
    case free
    case perPart
    case shared

    static func resolve(for response: AttemptPrepareResponse) -> PrepareTimingDisplay {
        if response.navigationMode == .FREE {
            return .free
        }
        if response.timing == .PER_PART {
            return .perPart
        }
        return .shared
    }

    var localizationKeySegment: String {
        switch self {
        case .free: "FREE"
        case .perPart: "PER_PART"
        case .shared: "SHARED"
        }
    }
}

struct StartAttemptResult: Equatable, Sendable {
    let attemptId: String
    let state: AttemptOpenState
    let resumed: Bool
    let retryable: Bool
}

struct AttemptPollResult: Equatable, Sendable {
    let attemptId: String
    let state: AttemptOpenState
}

struct PrepareScreenState: Equatable, Sendable {
    var load: LoadState<AttemptPrepareResponse> = .loading
    var gate: StartGate = .open
    var start: StartState = .idle
    var waiting: WaitingPhase? = nil
    var waitingAttemptId: String? = nil
    var waitingContext: StartContext? = nil
    var waitingAbortReason: String? = nil
}
