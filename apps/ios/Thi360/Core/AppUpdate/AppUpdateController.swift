import Foundation
import Observation

@Observable
@MainActor
final class AppUpdateController {
    static let snoozeDurationMillis: Int64 = 3 * 24 * 60 * 60 * 1_000
    static let policyTimeoutNanoseconds: UInt64 = 5_000_000_000
    nonisolated static let updateRequiredErrorCode = "APP_UPDATE_REQUIRED"

    private(set) var state: UpdateState = .none
    private(set) var inAttemptScreen: Bool = false

    @ObservationIgnored private let gateway: any AppVersionPolicyGateway
    @ObservationIgnored private let buildInfo: AppUpdateBuildInfo
    @ObservationIgnored private let snoozeStore: any AppUpdateSnoozeStoring
    @ObservationIgnored private let nowMillis: @Sendable () -> Int64
    @ObservationIgnored private let timeoutNanoseconds: UInt64

    @ObservationIgnored private var externalMutationEpoch: UInt64 = 0
    @ObservationIgnored private var nextCheckSeq: UInt64 = 0
    @ObservationIgnored private var lastAppliedCheckSeq: UInt64 = 0
    @ObservationIgnored private var errorCodeObservationTask: Task<Void, Never>?

    var visibleState: UpdateState {
        inAttemptScreen ? .none : state
    }

    init(
        gateway: any AppVersionPolicyGateway,
        buildInfo: AppUpdateBuildInfo = .current(),
        snoozeStore: any AppUpdateSnoozeStoring,
        nowMillis: @escaping @Sendable () -> Int64 = { Int64(Date().timeIntervalSince1970 * 1_000) },
        timeoutNanoseconds: UInt64 = AppUpdateController.policyTimeoutNanoseconds
    ) {
        self.gateway = gateway
        self.buildInfo = buildInfo
        self.snoozeStore = snoozeStore
        self.nowMillis = nowMillis
        self.timeoutNanoseconds = timeoutNanoseconds
    }

    deinit {
        errorCodeObservationTask?.cancel()
    }

    func setInAttemptScreen(_ active: Bool) {
        guard inAttemptScreen != active else { return }
        inAttemptScreen = active
    }

    func startObservingApiErrorCodes(_ stream: AsyncStream<String>) {
        errorCodeObservationTask?.cancel()
        errorCodeObservationTask = Task { @MainActor [weak self] in
            for await code in stream {
                guard !Task.isCancelled, let self else { break }
                self.onApiErrorCode(code)
            }
        }
    }

    func stopObservingApiErrorCodes() {
        errorCodeObservationTask?.cancel()
        errorCodeObservationTask = nil
    }

    func checkForUpdates() async {
        guard !buildInfo.isDebugBuild else { return }

        let startedExternalEpoch = externalMutationEpoch
        nextCheckSeq &+= 1
        let checkSeq = nextCheckSeq

        guard let policy = await fetchPolicyWithTimeout() else {
            return
        }
        guard case let .valid(nextState) = evaluatePolicy(policy) else {
            return
        }
        guard startedExternalEpoch == externalMutationEpoch, checkSeq > lastAppliedCheckSeq else {
            return
        }

        lastAppliedCheckSeq = checkSeq
        state = nextState
    }

    func onApiErrorCode(_ code: String) {
        guard code == Self.updateRequiredErrorCode else { return }
        externalMutationEpoch &+= 1
        state = .required
    }

    func dismissRecommended() {
        guard case let .recommended(build) = state else { return }
        externalMutationEpoch &+= 1
        snoozeStore.save(
            UpdateReminderSnooze(
                recommendedBuild: build,
                snoozedAtMillis: nowMillis()
            )
        )
        state = .none
    }

    func shouldShowRecommended(hasBlockingPrompt: Bool) -> Bool {
        guard !hasBlockingPrompt else { return false }
        if case .recommended = visibleState {
            return true
        }
        return false
    }

    private func fetchPolicyWithTimeout() async -> AppVersionPolicy? {
        let gateway = self.gateway
        let timeoutNs = self.timeoutNanoseconds
        do {
            return try await withThrowingTaskGroup(of: AppVersionPolicy.self) { group in
                group.addTask {
                    try await gateway.fetchPolicy()
                }
                group.addTask {
                    try await Task.sleep(nanoseconds: timeoutNs)
                    throw AppVersionPolicyGatewayError.timedOut
                }
                guard let first = try await group.next() else {
                    throw AppVersionPolicyGatewayError.timedOut
                }
                group.cancelAll()
                return first
            }
        } catch {
            return nil
        }
    }

    private enum PolicyEvaluation {
        case invalid
        case valid(UpdateState)
    }

    private func evaluatePolicy(_ policy: AppVersionPolicy) -> PolicyEvaluation {
        switch (policy.minimumBuild, policy.recommendedBuild) {
        case (.none, .none):
            return .valid(.none)
        case (.some(let minBuild), .some(let recBuild)):
            guard minBuild > 0, recBuild > 0, minBuild <= recBuild else {
                return .invalid
            }
            if buildInfo.buildNumber < minBuild {
                return .valid(.required)
            }
            if buildInfo.buildNumber < recBuild {
                if let snooze = snoozeStore.read(), snooze.recommendedBuild >= recBuild {
                    let elapsed = nowMillis() - snooze.snoozedAtMillis
                    if elapsed >= 0 && elapsed < Self.snoozeDurationMillis {
                        return .valid(.none)
                    }
                }
                return .valid(.recommended(build: recBuild))
            }
            return .valid(.none)
        default:
            return .invalid
        }
    }
}
