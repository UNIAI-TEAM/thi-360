import Foundation
import UserNotifications

@MainActor
final class PushRuntime {
    static let shared = PushRuntime()

    let notificationCenterDelegate = Thi360NotificationCenterDelegate()

    private var coordinator: PushRegistrationCoordinator?
    private var permissionController: PushPermissionController?
    private weak var inboundLinkRouter: InboundLinkRouter?
    private var foregroundBellRefresh: (@MainActor () async -> Void)?
    private var bufferedDeviceTokenHex: String?
    private var bufferedTap: PendingNotificationTap?

    init() {
        notificationCenterDelegate.setHandlers(
            onForegroundNotification: { [weak self] in
                Task { @MainActor [weak self] in
                    await self?.handleForegroundNotification()
                }
            },
            onNotificationTap: { [weak self] tap in
                Task { @MainActor [weak self] in
                    self?.handleNotificationTap(tap)
                }
            }
        )
    }

    func installNotificationCenterDelegate() {
        UNUserNotificationCenter.current().delegate = notificationCenterDelegate
    }

    func bind(
        sessionStore: SessionStore,
        router: AppRouter,
        coordinator: PushRegistrationCoordinator,
        permissionController: PushPermissionController,
        tapCoordinator: PushNotificationTapCoordinator,
        foregroundBellRefresh: @escaping @MainActor () async -> Void
    ) {
        router.inboundLinkRouter.registerNotificationTapHandler { [weak tapCoordinator] tap in
            tapCoordinator?.resolveTap(tap) != nil
        }
        tapCoordinator.onRequeueTapOnSessionExpired = { [weak router] tap in
            router?.inboundLinkRouter.requeueNotificationTapIfEmpty(tap)
        }
        tapCoordinator.onBecameReadyForPendingTap = { [weak router] in
            router?.inboundLinkRouter.flushPendingNotificationTapIfReady()
        }

        sessionStore.onBeforeSignOut = { session in
            await coordinator.unregisterForLogout(session: session)
        }
        sessionStore.onSessionCleared = { [weak sessionStore, weak router, weak tapCoordinator] in
            let reason: SignedOutReason
            if case let .signedOut(signedOutReason) = sessionStore?.state {
                reason = signedOutReason
            } else {
                reason = .none
            }
            router?.resetForSessionCleared(reason: reason)
            tapCoordinator?.handleSessionCleared(reason: reason)
        }
        sessionStore.onSessionReplaced = { [weak sessionStore, weak router, weak tapCoordinator] in
            router?.resetForSessionReplaced()
            let ctx = sessionStore?.currentPushSessionContext
            tapCoordinator?.notifySessionChanged(
                state: sessionStore?.state ?? .signedOut(reason: .none),
                sessionId: ctx?.sessionId
            )
            Task {
                await coordinator.updateSession(ctx)
            }
        }

        attach(
            coordinator: coordinator,
            permissionController: permissionController,
            inboundLinkRouter: router.inboundLinkRouter,
            foregroundBellRefresh: foregroundBellRefresh
        )
    }

    func attach(
        coordinator: PushRegistrationCoordinator,
        permissionController: PushPermissionController,
        inboundLinkRouter: InboundLinkRouter,
        foregroundBellRefresh: @escaping @MainActor () async -> Void
    ) {
        self.coordinator = coordinator
        self.permissionController = permissionController
        self.inboundLinkRouter = inboundLinkRouter
        self.foregroundBellRefresh = foregroundBellRefresh

        if let token = bufferedDeviceTokenHex {
            bufferedDeviceTokenHex = nil
            Task {
                await coordinator.onDeviceToken(token)
            }
        }
        if let tap = bufferedTap {
            bufferedTap = nil
            inboundLinkRouter.handleNotificationTap(tap)
        }
    }

    func didRegisterDeviceToken(_ tokenData: Data) {
        let hex = tokenData.map { String(format: "%02x", $0) }.joined()
        guard !hex.isEmpty else { return }
        if let coordinator {
            Task {
                await coordinator.onDeviceToken(hex)
            }
        } else {
            bufferedDeviceTokenHex = hex
        }
    }

    func didFailToRegisterForRemoteNotifications(error: Error) {
        let description = error.localizedDescription
        if let coordinator {
            Task {
                await coordinator.onFailedToRegister(errorDescription: description)
            }
        }
    }

    func handleForegroundNotification() async {
        await foregroundBellRefresh?()
    }

    func handleNotificationTap(_ tap: PendingNotificationTap) {
        if let inboundLinkRouter {
            inboundLinkRouter.handleNotificationTap(tap)
        } else {
            bufferedTap = tap
        }
    }
}
