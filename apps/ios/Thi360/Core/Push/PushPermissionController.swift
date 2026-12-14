import Foundation
import Observation
import UIKit
import UserNotifications

enum PushOSAuthorizationStatus: Equatable, Sendable {
    case notDetermined
    case authorized
    case provisional
    case denied

    var isGranted: Bool {
        self == .authorized || self == .provisional
    }
}

enum PushPermissionState: Equatable, Sendable {
    case notDetermined
    case granted
    case deferred
    case denied
}

protocol PushAuthorizationAdapting: Sendable {
    func authorizationStatus() async -> PushOSAuthorizationStatus
    func requestAuthorization() async -> Bool
    func registerForRemoteNotifications() async
}

final class SystemPushAuthorizationAdapter: PushAuthorizationAdapting, @unchecked Sendable {
    func authorizationStatus() async -> PushOSAuthorizationStatus {
        let settings = await UNUserNotificationCenter.current().notificationSettings()
        switch settings.authorizationStatus {
        case .notDetermined:
            return .notDetermined
        case .authorized:
            return .authorized
        case .provisional:
            return .provisional
        case .denied, .ephemeral:
            return .denied
        @unknown default:
            return .denied
        }
    }

    func requestAuthorization() async -> Bool {
        (try? await UNUserNotificationCenter.current().requestAuthorization(options: [.alert, .badge, .sound])) ?? false
    }

    func registerForRemoteNotifications() async {
        await MainActor.run {
            UIApplication.shared.registerForRemoteNotifications()
        }
    }
}

@Observable
@MainActor
final class PushPermissionController {
    private(set) var permissionState: PushPermissionState = .notDetermined
    private(set) var isPresentingPrime: Bool = false
    private(set) var isPushAvailable: Bool

    @ObservationIgnored private let installationStore: any InstallationIdStoring
    @ObservationIgnored private let authorizationAdapter: any PushAuthorizationAdapting
    @ObservationIgnored private let apsEnvironmentReader: any APSEnvironmentReading
    @ObservationIgnored private let onPermissionEvaluated: @Sendable (Bool) async -> Void

    init(
        installationStore: any InstallationIdStoring,
        authorizationAdapter: any PushAuthorizationAdapting = SystemPushAuthorizationAdapter(),
        apsEnvironmentReader: any APSEnvironmentReading = BundleAPSEnvironmentReader(),
        onPermissionEvaluated: @escaping @Sendable (Bool) async -> Void = { _ in }
    ) {
        self.installationStore = installationStore
        self.authorizationAdapter = authorizationAdapter
        self.apsEnvironmentReader = apsEnvironmentReader
        self.onPermissionEvaluated = onPermissionEvaluated
        self.isPushAvailable = apsEnvironmentReader.read() != nil
    }

    func refreshAvailability() {
        isPushAvailable = apsEnvironmentReader.read() != nil
    }

    func evaluateOnEligibleSession(
        sessionState: SessionState,
        isBiometricPromptActive: Bool
    ) async {
        refreshAvailability()
        guard sessionState == .active, !isBiometricPromptActive else {
            isPresentingPrime = false
            return
        }

        let osStatus = await authorizationAdapter.authorizationStatus()
        await apply(osStatus: osStatus, allowAutoPrime: true)
    }

    func handleForegroundReturn(
        sessionState: SessionState,
        isBiometricPromptActive: Bool
    ) async {
        refreshAvailability()
        guard sessionState == .active, !isBiometricPromptActive else {
            return
        }
        let osStatus = await authorizationAdapter.authorizationStatus()
        await apply(osStatus: osStatus, allowAutoPrime: false)
    }

    func refreshStatusOnly() async {
        refreshAvailability()
        let osStatus = await authorizationAdapter.authorizationStatus()
        permissionState = resolveState(from: osStatus)
    }

    func confirmEnableFromPrime() async {
        installationStore.markPermissionPrompted(deferred: false)
        isPresentingPrime = false
        await requestSystemPermission()
    }

    func deferFromPrime() {
        installationStore.markPermissionPrompted(deferred: true)
        permissionState = .deferred
        isPresentingPrime = false
    }

    func handleAccountRowTap(openSettings: @MainActor () -> Void) async {
        refreshAvailability()
        guard isPushAvailable else { return }

        let osStatus = await authorizationAdapter.authorizationStatus()
        permissionState = resolveState(from: osStatus)

        switch permissionState {
        case .notDetermined, .deferred:
            installationStore.markPermissionPrompted(deferred: false)
            await requestSystemPermission()
        case .granted, .denied:
            openSettings()
        }
    }

    private func requestSystemPermission() async {
        let granted = await authorizationAdapter.requestAuthorization()
        if granted {
            installationStore.clearDeferred()
            permissionState = .granted
            if isPushAvailable {
                await authorizationAdapter.registerForRemoteNotifications()
            }
            await onPermissionEvaluated(true)
        } else {
            let updated = await authorizationAdapter.authorizationStatus()
            await apply(osStatus: updated, allowAutoPrime: false)
        }
    }

    private func apply(osStatus: PushOSAuthorizationStatus, allowAutoPrime: Bool) async {
        let resolved = resolveState(from: osStatus)
        permissionState = resolved

        switch resolved {
        case .granted:
            installationStore.clearDeferred()
            isPresentingPrime = false
            if isPushAvailable {
                await authorizationAdapter.registerForRemoteNotifications()
            }
            await onPermissionEvaluated(true)
        case .denied:
            isPresentingPrime = false
            await onPermissionEvaluated(false)
        case .deferred:
            isPresentingPrime = false
            await onPermissionEvaluated(false)
        case .notDetermined:
            if allowAutoPrime && isPushAvailable && !installationStore.hasPromptedPushPermission {
                isPresentingPrime = true
            } else {
                isPresentingPrime = false
            }
            await onPermissionEvaluated(false)
        }
    }

    private func resolveState(from osStatus: PushOSAuthorizationStatus) -> PushPermissionState {
        switch osStatus {
        case .authorized, .provisional:
            return .granted
        case .denied:
            return .denied
        case .notDetermined:
            return installationStore.hasPromptedPushPermission ? .deferred : .notDetermined
        }
    }
}
