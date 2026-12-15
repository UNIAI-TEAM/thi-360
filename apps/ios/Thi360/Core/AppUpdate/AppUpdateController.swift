import Foundation
import Observation

@Observable
@MainActor
final class AppUpdateController {
    static let snoozeDurationMillis: Int64 = 3 * 24 * 60 * 60 * 1_000
    static let policyTimeoutNanoseconds: UInt64 = 5_000_000_000
    static let updateRequiredErrorCode = "APP_UPDATE_REQUIRED"

    private(set) var state: UpdateState = .none
    private(set) var inAttemptScreen: Bool = false

    @ObservationIgnored private let gateway: any AppVersionPolicyGateway
    @ObservationIgnored private let buildInfo: AppUpdateBuildInfo
    @ObservationIgnored private let snoozeStore: any AppUpdateSnoozeStoring
    @ObservationIgnored private let nowMillis: @Sendable () -> Int64
    @ObservationIgnored private let timeoutNanoseconds: UInt64

    var visibleState: UpdateState {
        state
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

    func setInAttemptScreen(_ active: Bool) {
        inAttemptScreen = active
    }

    func checkForUpdates() async {
        guard !buildInfo.isDebugBuild else { return }
        if let policy = try? await gateway.fetchPolicy(),
           let minBuild = policy.minimumBuild,
           let recBuild = policy.recommendedBuild,
           minBuild > 0, recBuild >= minBuild
        {
            if buildInfo.buildNumber < minBuild {
                state = .required
            } else if buildInfo.buildNumber < recBuild {
                state = .recommended(build: recBuild)
            } else {
                state = .none
            }
        }
    }

    func onApiErrorCode(_ code: String) {
        if code == Self.updateRequiredErrorCode {
            state = .required
        }
    }

    func dismissRecommended() {
        state = .none
    }

    func shouldShowRecommended(hasBlockingPrompt: Bool) -> Bool {
        guard !hasBlockingPrompt else { return false }
        if case .recommended = visibleState {
            return true
        }
        return false
    }
}
