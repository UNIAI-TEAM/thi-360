import Foundation
import Observation

struct ClosedGradingState: Equatable, Sendable {
    let result: AttemptResult?
    let isTimedOut: Bool
    let isReloading: Bool

    init(
        result: AttemptResult? = nil,
        isTimedOut: Bool = false,
        isReloading: Bool = false
    ) {
        self.result = result
        self.isTimedOut = isTimedOut
        self.isReloading = isReloading
    }
}

extension AttemptResultState {
    var asAttemptStatePayload: Components.Schemas.AttemptStateResponse.statePayload {
        switch self {
        case .grading:
            return .GRADING
        case .pendingReview:
            return .PENDING_REVIEW
        case .scored:
            return .SCORED
        case .gradingError:
            return .GRADING_ERROR
        }
    }
}

@Observable
@MainActor
final class ClosedGradingViewModel {
    private(set) var state = ClosedGradingState()

    @ObservationIgnored private let pollerFactory: @Sendable () -> GradingPoller
    @ObservationIgnored private let realtimeHub: RealtimeHub?
    @ObservationIgnored private var poller: GradingPoller
    @ObservationIgnored private var boundAttemptId: String?
    @ObservationIgnored private var isClosedActive: Bool = false
    @ObservationIgnored private var isSceneActive: Bool = true
    @ObservationIgnored private var isFetching: Bool = false
    @ObservationIgnored private var fetchTask: Task<Void, Never>?
    @ObservationIgnored private var pollerSyncTask: Task<Void, Never>?
    @ObservationIgnored private var fetchResultProvider: (@Sendable (String) async throws -> AttemptResult)?

    init(
        pollerFactory: @escaping @Sendable () -> GradingPoller = { GradingPoller() },
        realtimeHub: RealtimeHub? = RealtimeHubRegistry.shared.defaultHub
    ) {
        self.pollerFactory = pollerFactory
        self.realtimeHub = realtimeHub
        self.poller = pollerFactory()
    }

    func sync(
        attemptId: String,
        isClosed: Bool,
        attemptState: Components.Schemas.AttemptStateResponse.statePayload?,
        isSceneActive: Bool,
        fetchResult: (@Sendable (String) async throws -> AttemptResult)?
    ) {
        pollerSyncTask?.cancel()
        pollerSyncTask = Task { [weak self] in
            await self?.syncNow(
                attemptId: attemptId,
                isClosed: isClosed,
                attemptState: attemptState,
                isSceneActive: isSceneActive,
                fetchResult: fetchResult
            )
        }
    }

    func syncNow(
        attemptId: String,
        isClosed: Bool,
        attemptState: Components.Schemas.AttemptStateResponse.statePayload?,
        isSceneActive: Bool,
        fetchResult: (@Sendable (String) async throws -> AttemptResult)?
    ) async {
        self.isSceneActive = isSceneActive
        self.fetchResultProvider = fetchResult

        guard isClosed, fetchResult != nil else {
            await resetAndStop()
            return
        }

        if boundAttemptId != attemptId {
            fetchTask?.cancel()
            fetchTask = nil
            isFetching = false
            await poller.stop()
            poller = pollerFactory()
            boundAttemptId = attemptId
            state = ClosedGradingState()
        }

        isClosedActive = true

        let effectiveState = state.result?.state.asAttemptStatePayload ?? attemptState
        if effectiveState == .GRADING {
            if !state.isTimedOut {
                await poller.configureRealtime(hub: realtimeHub, attemptId: attemptId)
                await poller.startIfNeeded(
                    isSceneActive: isSceneActive,
                    onPoll: { [weak self] in
                        await self?.executeScheduledPoll() ?? false
                    },
                    onTimeout: { [weak self] in
                        await self?.handlePollerTimeout()
                    }
                )
            }
        } else {
            if state.isTimedOut || state.isReloading {
                state = ClosedGradingState(
                    result: state.result,
                    isTimedOut: false,
                    isReloading: false
                )
            }
            await poller.stop()
        }
    }

    func handleSceneActiveChanged(_ active: Bool) {
        isSceneActive = active
        guard isClosedActive else { return }
        let activePoller = poller
        Task {
            await activePoller.setSceneActive(active)
        }
    }

    func handleSceneActiveChangedNow(_ active: Bool) async {
        isSceneActive = active
        guard isClosedActive else { return }
        await poller.setSceneActive(active)
    }

    func reloadFromTimeout() {
        guard isClosedActive,
              !state.isReloading,
              !isFetching,
              boundAttemptId != nil,
              fetchResultProvider != nil
        else {
            return
        }
        state = ClosedGradingState(
            result: state.result,
            isTimedOut: state.isTimedOut,
            isReloading: true
        )
        fetchTask?.cancel()
        fetchTask = Task { [weak self] in
            await self?.performTimeoutReload()
        }
    }

    func reloadFromTimeoutNow() async {
        guard isClosedActive,
              !state.isReloading,
              !isFetching,
              boundAttemptId != nil,
              fetchResultProvider != nil
        else {
            return
        }
        state = ClosedGradingState(
            result: state.result,
            isTimedOut: state.isTimedOut,
            isReloading: true
        )
        await performTimeoutReload()
    }

    func stop() {
        pollerSyncTask?.cancel()
        pollerSyncTask = nil
        fetchTask?.cancel()
        fetchTask = nil
        isClosedActive = false
        isFetching = false
        boundAttemptId = nil
        fetchResultProvider = nil
        state = ClosedGradingState()
        let activePoller = poller
        Task {
            await activePoller.stop()
        }
    }

    private func resetAndStop() async {
        fetchTask?.cancel()
        fetchTask = nil
        isClosedActive = false
        isFetching = false
        boundAttemptId = nil
        if state != ClosedGradingState() {
            state = ClosedGradingState()
        }
        await poller.stop()
    }

    private func executeScheduledPoll() async -> Bool {
        guard isClosedActive,
              let attemptId = boundAttemptId,
              let fetchResult = fetchResultProvider
        else {
            return false
        }
        guard !isFetching else {
            return true
        }

        isFetching = true
        defer { isFetching = false }

        do {
            let fetched = try await fetchResult(attemptId)
            guard !Task.isCancelled, isClosedActive, boundAttemptId == attemptId else {
                return false
            }
            if fetched.state == .grading {
                state = ClosedGradingState(
                    result: fetched,
                    isTimedOut: state.isTimedOut,
                    isReloading: false
                )
                return true
            } else {
                state = ClosedGradingState(
                    result: fetched,
                    isTimedOut: false,
                    isReloading: false
                )
                return false
            }
        } catch is CancellationError {
            return false
        } catch {
            // Keep polling on transient failures until the grading window expires.
            return isClosedActive && boundAttemptId == attemptId
        }
    }

    private func handlePollerTimeout() {
        guard isClosedActive else { return }
        if state.result == nil || state.result?.state == .grading {
            state = ClosedGradingState(
                result: state.result,
                isTimedOut: true,
                isReloading: false
            )
        }
    }

    private func performTimeoutReload() async {
        guard let attemptId = boundAttemptId,
              let fetchResult = fetchResultProvider
        else {
            state = ClosedGradingState(
                result: state.result,
                isTimedOut: state.isTimedOut,
                isReloading: false
            )
            return
        }

        isFetching = true
        defer { isFetching = false }

        do {
            let fetched = try await fetchResult(attemptId)
            guard !Task.isCancelled, isClosedActive, boundAttemptId == attemptId else {
                return
            }
            if fetched.state == .grading {
                state = ClosedGradingState(
                    result: fetched,
                    isTimedOut: false,
                    isReloading: false
                )
                await poller.restartWindowAfterReload(
                    isSceneActive: isSceneActive,
                    onPoll: { [weak self] in
                        await self?.executeScheduledPoll() ?? false
                    },
                    onTimeout: { [weak self] in
                        await self?.handlePollerTimeout()
                    }
                )
            } else {
                state = ClosedGradingState(
                    result: fetched,
                    isTimedOut: false,
                    isReloading: false
                )
                await poller.stop()
            }
        } catch is CancellationError {
            if isClosedActive, boundAttemptId == attemptId {
                state = ClosedGradingState(
                    result: state.result,
                    isTimedOut: state.isTimedOut,
                    isReloading: false
                )
            }
        } catch {
            if isClosedActive, boundAttemptId == attemptId {
                state = ClosedGradingState(
                    result: state.result,
                    isTimedOut: true,
                    isReloading: false
                )
            }
        }
    }
}
