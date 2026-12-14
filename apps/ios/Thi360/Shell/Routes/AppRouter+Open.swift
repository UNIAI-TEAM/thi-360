import Foundation
import SwiftUI

extension AppRouter {
    func path(for destination: Destination) -> [AppRoute] {
        paths[destination] ?? []
    }

    func pathBinding(for destination: Destination) -> Binding<[AppRoute]> {
        Binding(
            get: { self.paths[destination] ?? [] },
            set: { newPath in
                self.setPath(newPath, for: destination)
            }
        )
    }

    func setPath(_ newPath: [AppRoute], for destination: Destination) {
        paths[destination] = newPath
        var active = Set(newPath)
        if let attempt = presentedAttempt, attempt.originDestination == destination {
            active.insert(.attempt(attemptId: attempt.attemptId))
        }
        routeStateStore.removeStates(for: destination, notIn: active)
    }

    func reloadCount(for destination: Destination) -> Int {
        reloadTokens[destination] ?? 0
    }

    func openOrders() {
        push(.orders)
    }

    func openNotifications(unavailableBanner: Bool = false) {
        notificationsUnavailableBanner = unavailableBanner
        if presentedAttempt != nil {
            closeAttempt()
        }
        push(.notifications)
    }

    func openAnnouncementDetail(_ announcement: AnnouncementNotificationData) {
        notificationsUnavailableBanner = false
        if presentedAttempt != nil {
            closeAttempt()
        }
        push(.announcementDetail(announcement))
    }

    func openSupport(_ screen: SupportScreen = .list) {
        push(.support(screen))
    }

    func openOrder(orderCode: String) {
        push(.order(orderCode: orderCode))
    }

    func openPrepare(entitlementId: String) {
        push(.prepare(entitlementId: entitlementId))
    }

    func openResult(attemptId: String) {
        push(.result(attemptId: attemptId))
    }

    func openReview(attemptId: String) {
        push(.review(attemptId: attemptId))
    }

    func openReview(attemptId: String, focusItemId: String?) {
        if let itemId = focusItemId?.trimmingCharacters(in: .whitespacesAndNewlines), !itemId.isEmpty {
            push(.reviewItem(attemptId: attemptId, itemId: itemId))
        } else {
            push(.review(attemptId: attemptId))
        }
    }

    func openAnalysis(_ target: AnalysisRouteTarget = AnalysisRouteTarget()) {
        if presentedAttempt != nil {
            closeAttempt()
        }
        let hasExplicitTarget = target != AnalysisRouteTarget()
        selectedDestination = .analysis
        setPath([], for: .analysis)
        if hasExplicitTarget {
            analysisTarget = target
            analysisTargetVersion += 1
        }
    }

    func openProfile() {
        push(.profile)
    }

    func openProfileVerifyEmail() {
        push(.profileVerifyEmail)
    }

    func openDeleteAccount() {
        push(.deleteAccount)
    }

    func openLegal(_ id: LegalId) {
        push(.legal(id))
    }

    func openHistory(resetFilters: Bool = false) {
        if presentedAttempt != nil {
            closeAttempt()
        }
        selectedDestination = .history
        historyResetFilters = resetFilters
        if resetFilters {
            setPath([], for: .history)
            reloadTokens[.history, default: 0] += 1
        }
    }

    @discardableResult
    func consumeHistoryResetFilters() -> Bool {
        defer { historyResetFilters = false }
        return historyResetFilters
    }

    func openSignedOutLegal(_ id: LegalId) {
        signedOutPath.append(.legal(id))
    }

    func openAttempt(attemptId: String) {
        if let previous = presentedAttempt {
            routeStateStore.removeState(
                for: previous.originDestination,
                route: .attempt(attemptId: previous.attemptId)
            )
        }
        presentedAttempt = AttemptRef(attemptId: attemptId, originDestination: selectedDestination)
    }

    func openAttemptAfterStart(attemptId: String) {
        let origin = selectedDestination
        var stack = paths[origin] ?? []
        let removed = stack.filter { route in
            if case .prepare = route { return true }
            return false
        }
        stack.removeAll { route in
            if case .prepare = route { return true }
            return false
        }
        paths[origin] = stack
        for route in removed {
            routeStateStore.removeState(for: origin, route: route)
        }
        presentedAttempt = AttemptRef(attemptId: attemptId, originDestination: origin)
    }

    func replaceAttempt(attemptId: String) {
        let origin = presentedAttempt?.originDestination ?? selectedDestination
        if let previous = presentedAttempt {
            routeStateStore.removeState(
                for: previous.originDestination,
                route: .attempt(attemptId: previous.attemptId)
            )
        }
        presentedAttempt = AttemptRef(attemptId: attemptId, originDestination: origin)
    }

    func closeAttempt() {
        guard let current = presentedAttempt else { return }
        routeStateStore.removeState(
            for: current.originDestination,
            route: .attempt(attemptId: current.attemptId)
        )
        presentedAttempt = nil
        selectedDestination = current.originDestination
    }

    func openResultFromAttempt(attemptId: String) {
        let origin = presentedAttempt?.originDestination ?? selectedDestination
        if let current = presentedAttempt {
            routeStateStore.removeState(
                for: current.originDestination,
                route: .attempt(attemptId: current.attemptId)
            )
            presentedAttempt = nil
        }

        var stack = paths[origin] ?? []
        let removed = stack.filter(\.isAttemptFlowRoute)
        stack.removeAll(where: \.isAttemptFlowRoute)
        for route in removed {
            routeStateStore.removeState(for: origin, route: route)
        }
        stack.append(.result(attemptId: attemptId))
        paths[origin] = stack
        selectedDestination = origin
    }

    func switchTab(_ destination: Destination, reload: Bool = false) {
        selectedDestination = destination
        if destination == .history {
            historyResetFilters = false
        }
        if reload {
            if destination == .analysis {
                analysisTarget = AnalysisRouteTarget()
            }
            setPath([], for: destination)
            reloadTokens[destination, default: 0] += 1
        }
    }

    func back() {
        if presentedAttempt != nil {
            closeAttempt()
            return
        }
        var stack = paths[selectedDestination] ?? []
        guard let removed = stack.popLast() else { return }
        paths[selectedDestination] = stack
        routeStateStore.removeState(for: selectedDestination, route: removed)
    }

    private func push(_ route: AppRoute) {
        var stack = paths[selectedDestination] ?? []
        stack.append(route)
        paths[selectedDestination] = stack
    }
}
