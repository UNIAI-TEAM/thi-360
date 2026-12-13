import Foundation
import UserNotifications

@MainActor
final class PushRuntime {
    static let shared = PushRuntime()

    let notificationCenterDelegate = Thi360NotificationCenterDelegate()

    private var coordinator: PushRegistrationCoordinator?
    private var permissionController: PushPermissionController?
    private var tapCoordinator: PushNotificationTapCoordinator?
    private var foregroundBellRefresh: (@MainActor () async -> Void)?
    private var bufferedDeviceTokenHex: String?
    private var bufferedTap: PendingNotificationTap?

    private init() {
        notificationCenterDelegate.setHandlers(
            onForegroundNotification: {
                Task { @MainActor in
                    await PushRuntime.shared.handleForegroundNotification()
                }
            },
            onNotificationTap: { tap in
                Task { @MainActor in
                    PushRuntime.shared.handleNotificationTap(tap)
                }
            }
        )
    }

    func installNotificationCenterDelegate() {
        UNUserNotificationCenter.current().delegate = notificationCenterDelegate
    }

    func attach(
        coordinator: PushRegistrationCoordinator,
        permissionController: PushPermissionController,
        tapCoordinator: PushNotificationTapCoordinator,
        foregroundBellRefresh: @escaping @MainActor () async -> Void
    ) {
        self.coordinator = coordinator
        self.permissionController = permissionController
        self.tapCoordinator = tapCoordinator
        self.foregroundBellRefresh = foregroundBellRefresh

        if let token = bufferedDeviceTokenHex {
            bufferedDeviceTokenHex = nil
            Task {
                await coordinator.onDeviceToken(token)
            }
        }
        if let tap = bufferedTap {
            bufferedTap = nil
            tapCoordinator.receiveTap(tap)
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
        if let tapCoordinator {
            tapCoordinator.receiveTap(tap)
        } else {
            bufferedTap = tap
        }
    }
}
