import Foundation
import SwiftUI

@MainActor
final class InboundLinkRouter {
    struct RegisteredParser {
        let id: String
        let requiresUnlockedSession: Bool
        let parse: @MainActor (URL, AppEnvironment) -> (@MainActor () -> Void)?
    }

    private struct PendingLink {
        let action: @MainActor () -> Void
    }

    private var parsers: [RegisteredParser] = []
    private var pendingLink: PendingLink?
    private var pendingNotificationTap: PendingNotificationTap?
    private var notificationTapHandler: (@MainActor (PendingNotificationTap) -> Bool)?

    private var foregroundHooks: [(id: String, action: @MainActor () async -> Void)] = []
    private var pendingForeground = false
    private var hasEnteredNonActivePhase = false
    private var currentSessionState: SessionState = .signedOut(reason: .none)
    private var notificationTapSessionState: SessionState = .signedOut(reason: .none)
    private(set) var isBlockedByRequiredUpdate: Bool = false

    func setBlockedByRequiredUpdate(_ blocked: Bool) {
        isBlockedByRequiredUpdate = blocked
        if blocked {
            pendingLink = nil
            pendingNotificationTap = nil
        }
    }

    func register(
        id: String,
        requiresUnlockedSession: Bool = true,
        parser: @escaping @MainActor (URL, AppEnvironment) -> (@MainActor () -> Void)?
    ) {
        parsers.removeAll { $0.id == id }
        parsers.append(
            RegisteredParser(
                id: id,
                requiresUnlockedSession: requiresUnlockedSession,
                parse: parser
            )
        )
    }

    func onForeground(id: String, action: @escaping @MainActor () async -> Void) {
        foregroundHooks.removeAll { $0.id == id }
        foregroundHooks.append((id: id, action: action))
    }

    func registerNotificationTapHandler(_ handler: @escaping @MainActor (PendingNotificationTap) -> Bool) {
        notificationTapHandler = handler
        flushPendingNotificationTapIfReady()
    }

    func handleNotificationTap(_ tap: PendingNotificationTap) {
        guard !isBlockedByRequiredUpdate else { return }
        if tryDispatchNotificationTap(tap) {
            pendingNotificationTap = nil
        } else {
            pendingNotificationTap = tap
        }
    }

    func flushPendingNotificationTapIfReady() {
        guard !isBlockedByRequiredUpdate, let tap = pendingNotificationTap else { return }
        if tryDispatchNotificationTap(tap) {
            if pendingNotificationTap == tap {
                pendingNotificationTap = nil
            }
        }
    }

    @discardableResult
    func handleIncomingURL(
        _ url: URL,
        environment: AppEnvironment = .current
    ) -> Bool {
        guard !isBlockedByRequiredUpdate else { return false }
        for entry in parsers where !entry.requiresUnlockedSession {
            if let action = entry.parse(url, environment) {
                action()
                return true
            }
        }

        for entry in parsers where entry.requiresUnlockedSession {
            if let action = entry.parse(url, environment) {
                if currentSessionState == .active {
                    action()
                } else {
                    pendingLink = PendingLink(action: action)
                }
                return true
            }
        }

        return false
    }

    @discardableResult
    func handleUserActivity(
        _ userActivity: NSUserActivity,
        environment: AppEnvironment = .current
    ) -> Bool {
        guard userActivity.activityType == NSUserActivityTypeBrowsingWeb,
              let url = userActivity.webpageURL
        else {
            return false
        }
        return handleIncomingURL(url, environment: environment)
    }

    func notifyAppStarted(sessionState: SessionState) async {
        currentSessionState = sessionState
        notificationTapSessionState = sessionState
        await flushEligibleWork()
    }

    func notifyScenePhaseChanged(_ phase: ScenePhase, sessionState: SessionState) async {
        currentSessionState = sessionState
        if sessionState != .active {
            notificationTapSessionState = sessionState
        }
        switch phase {
        case .background, .inactive:
            hasEnteredNonActivePhase = true
        case .active:
            if hasEnteredNonActivePhase {
                hasEnteredNonActivePhase = false
                pendingForeground = true
                await flushEligibleWork()
            }
        @unknown default:
            break
        }
    }

    func notifySessionStateChanged(_ newState: SessionState) async {
        currentSessionState = newState
        notificationTapSessionState = newState
        if newState == .active {
            await flushEligibleWork()
        } else if !newState.isAuthenticated {
            // Do not fire foreground hooks while signed out; keep pendingLink in memory for same-run sign-in.
            pendingForeground = false
        }
    }

    func resetPendingWorkForSignOut() {
        notificationTapSessionState = .signedOut(reason: .none)
        pendingForeground = false
        pendingNotificationTap = nil
    }

    func resetPendingWorkForSessionExpired() {
        notificationTapSessionState = .signedOut(reason: .expired)
        pendingForeground = false
    }

    func requeueNotificationTapIfEmpty(_ tap: PendingNotificationTap) {
        guard !isBlockedByRequiredUpdate else { return }
        if pendingNotificationTap == nil {
            pendingNotificationTap = tap
        }
    }

    var hasPendingLink: Bool {
        pendingLink != nil
    }

    var hasPendingNotificationTap: Bool {
        pendingNotificationTap != nil
    }

    var currentPendingNotificationTap: PendingNotificationTap? {
        pendingNotificationTap
    }

    private var isNotificationTapSessionReady: Bool {
        notificationTapSessionState == .active
    }

    private func tryDispatchNotificationTap(_ tap: PendingNotificationTap) -> Bool {
        guard isNotificationTapSessionReady, let handler = notificationTapHandler else {
            return false
        }
        return handler(tap)
    }

    private func flushEligibleWork() async {
        guard currentSessionState == .active else { return }

        if !isBlockedByRequiredUpdate {
            if let pending = pendingLink {
                pendingLink = nil
                pending.action()
            }

            flushPendingNotificationTapIfReady()
        }

        if pendingForeground {
            pendingForeground = false
            let hooks = foregroundHooks
            for hook in hooks {
                await hook.action()
            }
        }
    }
}
