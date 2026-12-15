import Foundation
import Observation
import SwiftUI
import UIKit

enum SignedOutRoute: Equatable, Sendable {
    case login
    case register
    case forgotPassword
}

enum RecoveryOverlay: Equatable, Sendable {
    case resetPassword(ResetLink)
    case forgotPassword
}

@Observable
@MainActor
final class AppRouter {
    var selectedDestination: Destination = .myExams {
        didSet {
            if oldValue == .history && selectedDestination != .history {
                historyResetFilters = false
            }
        }
    }
    var paths: [Destination: [AppRoute]] = [:]
    var presentedAttempt: AttemptRef?
    var reloadTokens: [Destination: Int] = [:]
    var historyResetFilters: Bool = false
    var analysisTarget: AnalysisRouteTarget = AnalysisRouteTarget()
    var analysisTargetVersion: Int = 0
    var signedOutPath: [AppRoute] = []
    var draftProbeText: String = ""
    let stateProbeEnabled: Bool
    var forcedSizeClassForUITest: UserInterfaceSizeClass?
    var signedOutRoute: SignedOutRoute = .login
    var recoveryOverlay: RecoveryOverlay?
    var isPresentingChangePassword: Bool
    var notificationsUnavailableBanner: Bool = false

    let routeStateStore = RouteStateStore()
    let inboundLinkRouter = InboundLinkRouter()
    let resumeFlowController = ResumeFlowController()

    @ObservationIgnored private var cachedVoluntaryPasswordVM: NewPasswordViewModel?
    @ObservationIgnored private var cachedResetPasswordVM: NewPasswordViewModel?
    @ObservationIgnored private var cachedResetLinkID: UUID?
    @ObservationIgnored private var cachedAccountVM: AccountViewModel?
    @ObservationIgnored private var cachedLockVM: LockViewModel?
    @ObservationIgnored private var cachedRegisterVM: RegisterViewModel?

    init(
        initialDestination: Destination = .myExams,
        initialRoute: AppRoute? = nil,
        stateProbeEnabled: Bool = false,
        initialResetLink: ResetLink? = nil,
        isPresentingChangePassword: Bool = false
    ) {
        self.selectedDestination = initialDestination
        self.stateProbeEnabled = stateProbeEnabled
        self.recoveryOverlay = initialResetLink.map { .resetPassword($0) }
        self.isPresentingChangePassword = isPresentingChangePassword

        if let initialRoute {
            switch initialRoute {
            case .myExams:
                self.selectedDestination = .myExams
            case let .history(resetFilters):
                self.selectedDestination = .history
                self.historyResetFilters = resetFilters
            case let .analysis(target):
                self.selectedDestination = .analysis
                self.analysisTarget = target
            case let .attempt(attemptId):
                self.presentedAttempt = AttemptRef(
                    attemptId: attemptId,
                    originDestination: initialDestination
                )
            default:
                self.paths[initialDestination] = [initialRoute]
            }
        }

        self.inboundLinkRouter.register(
            id: "auth.resetLink",
            requiresUnlockedSession: false
        ) { [weak self] url, environment in
            guard let resetLink = ResetLink.parse(url, environment: environment) else {
                return nil
            }
            return { [weak self] in
                self?.openResetLink(resetLink)
            }
        }

        self.inboundLinkRouter.register(id: "legacy.paymentReturn") { [weak self] url, environment in
            guard LegacyPaymentReturnLink.matches(url, environment: environment) else {
                return nil
            }
            return { [weak self] in
                self?.switchTab(.myExams)
                self?.setPath([], for: .myExams)
            }
        }
    }

    var activeResetLink: ResetLink? {
        guard case let .resetPassword(link) = recoveryOverlay else { return nil }
        return link
    }

    var cachedAccountDisplayName: String? {
        cachedAccountVM?.loadedProfile?.displayName
    }

    func toggleForcedSizeClass(current: UserInterfaceSizeClass?) {
        guard stateProbeEnabled else { return }
        let active = forcedSizeClassForUITest ?? current ?? .compact
        forcedSizeClassForUITest = (active == .compact) ? .regular : .compact
    }

    @discardableResult
    func handleIncomingURL(
        _ url: URL,
        environment: AppEnvironment = .current
    ) -> Bool {
        inboundLinkRouter.handleIncomingURL(url, environment: environment)
    }

    @discardableResult
    func handleUserActivity(
        _ userActivity: NSUserActivity,
        environment: AppEnvironment = .current
    ) -> Bool {
        inboundLinkRouter.handleUserActivity(userActivity, environment: environment)
    }

    func openResetLink(_ resetLink: ResetLink) {
        cachedResetPasswordVM?.clearResetToken()
        cachedResetPasswordVM = nil
        cachedResetLinkID = nil
        recoveryOverlay = .resetPassword(resetLink)
    }

    func clearRecoveryOverlay() {
        cachedResetPasswordVM?.clearResetToken()
        cachedResetPasswordVM = nil
        cachedResetLinkID = nil
        recoveryOverlay = nil
    }

    func openForgotPasswordFromExpiredResetLink(isAuthenticated: Bool) {
        cachedResetPasswordVM?.clearResetToken()
        cachedResetPasswordVM = nil
        cachedResetLinkID = nil
        if isAuthenticated {
            recoveryOverlay = .forgotPassword
        } else {
            recoveryOverlay = nil
            signedOutRoute = .forgotPassword
        }
    }

    func resetPasswordViewModel(
        for resetLink: ResetLink,
        sessionStore: SessionStore
    ) -> NewPasswordViewModel {
        if let existing = cachedResetPasswordVM, cachedResetLinkID == resetLink.id {
            return existing
        }
        cachedResetPasswordVM?.clearResetToken()
        let viewModel = NewPasswordViewModel(
            mode: .fromLink(resetLink),
            sessionStore: sessionStore,
            onResetCompleted: { [weak self] in
                self?.signedOutRoute = .login
                self?.clearRecoveryOverlay()
            }
        )
        cachedResetPasswordVM = viewModel
        cachedResetLinkID = resetLink.id
        return viewModel
    }

    func voluntaryChangePasswordViewModel(sessionStore: SessionStore) -> NewPasswordViewModel {
        if let existing = cachedVoluntaryPasswordVM {
            return existing
        }
        let viewModel = NewPasswordViewModel(
            mode: .voluntary(username: sessionStore.currentUsername),
            sessionStore: sessionStore
        )
        cachedVoluntaryPasswordVM = viewModel
        return viewModel
    }

    func accountViewModel(
        sessionStore: SessionStore,
        biometricManager: BiometricManager? = nil,
        pushPermissionController: PushPermissionController? = nil
    ) -> AccountViewModel {
        if let existing = cachedAccountVM,
           existing.sessionStore === sessionStore,
           biometricManager.map({ existing.biometricManager === $0 }) ?? true,
           pushPermissionController.map({ existing.pushPermissionController === $0 }) ?? true
        {
            return existing
        }
        let resolvedBiometricManager = biometricManager ?? sessionStore.biometricManager ?? BiometricManager()
        let viewModel = AccountViewModel(
            sessionStore: sessionStore,
            biometricManager: resolvedBiometricManager,
            pushPermissionController: pushPermissionController
        )
        cachedAccountVM = viewModel
        return viewModel
    }

    func lockViewModel(
        sessionStore: SessionStore,
        biometricManager: BiometricManager
    ) -> LockViewModel {
        if let existing = cachedLockVM,
           existing.sessionStore === sessionStore,
           existing.biometricManager === biometricManager
        {
            return existing
        }
        let viewModel = LockViewModel(
            sessionStore: sessionStore,
            biometricManager: biometricManager
        )
        cachedLockVM = viewModel
        return viewModel
    }

    func registerViewModel(
        sessionStore: SessionStore,
        legalRepository: LegalRepository = LegalRepository()
    ) -> RegisterViewModel {
        if let existing = cachedRegisterVM {
            return existing
        }
        let viewModel = RegisterViewModel(
            sessionStore: sessionStore,
            legalRepository: legalRepository
        )
        cachedRegisterVM = viewModel
        return viewModel
    }

    func clearRegisterViewModel() {
        cachedRegisterVM = nil
        signedOutPath = []
    }

    func dismissChangePassword() {
        cachedVoluntaryPasswordVM?.clearSensitiveInputs()
        cachedVoluntaryPasswordVM = nil
        isPresentingChangePassword = false
    }

    func resetForSessionCleared(reason: SignedOutReason = .none) {
        dismissChangePassword()
        cachedAccountVM?.resetForSessionChange()
        cachedAccountVM = nil
        cachedLockVM?.reset()
        cachedLockVM = nil
        cachedRegisterVM = nil
        paths.removeAll()
        presentedAttempt = nil
        reloadTokens.removeAll()
        historyResetFilters = false
        analysisTarget = AnalysisRouteTarget()
        analysisTargetVersion = 0
        signedOutPath.removeAll()
        routeStateStore.removeAll()
        if reason == .expired {
            inboundLinkRouter.resetPendingWorkForSessionExpired()
        } else {
            inboundLinkRouter.resetPendingWorkForSignOut()
        }
        notificationsUnavailableBanner = false
        selectedDestination = .myExams
    }

    func resetForSessionReplaced() {
        dismissChangePassword()
        cachedAccountVM?.resetForSessionChange()
        cachedAccountVM = nil
        cachedLockVM?.reset()
        cachedLockVM = nil
        cachedRegisterVM = nil
        paths.removeAll()
        presentedAttempt = nil
        reloadTokens.removeAll()
        historyResetFilters = false
        analysisTarget = AnalysisRouteTarget()
        analysisTargetVersion = 0
        signedOutPath.removeAll()
        routeStateStore.removeAll()
        notificationsUnavailableBanner = false
        selectedDestination = .myExams
    }

    static func makeForCurrentProcess(
        arguments: [String] = ProcessInfo.processInfo.arguments,
        environment: AppEnvironment = .current
    ) -> AppRouter {
        guard environment.isDev else {
            return AppRouter()
        }

        let probeEnabled = arguments.contains("-uitest-state-probe")
        var initialDestination: Destination = .myExams
        if let index = arguments.firstIndex(of: "-uitest-destination"),
           index + 1 < arguments.count,
           let parsed = Destination(rawValue: arguments[index + 1])
        {
            initialDestination = parsed
        }
        var initialRoute: AppRoute?
        if let index = arguments.firstIndex(of: "-uitest-route"),
           index + 1 < arguments.count
        {
            initialRoute = AppRoute.decode(path: arguments[index + 1])
        }
        let initialResetLink = ResetLink.fromLaunchArguments(arguments, environment: environment)
        let openChangePassword = arguments.contains("-uitest-open-change-password")

        return AppRouter(
            initialDestination: initialDestination,
            initialRoute: initialRoute,
            stateProbeEnabled: probeEnabled,
            initialResetLink: initialResetLink,
            isPresentingChangePassword: openChangePassword
        )
    }
}

struct AppRootView: View {
    @Bindable var router: AppRouter
    @Bindable var preferences: AppPreferences
    var sessionStore: SessionStore? = nil
    var appearanceRepository: AppearanceRepository? = nil
    var biometricManager: BiometricManager? = nil
    var imageLoader: ImageLoader? = nil
    var catalogOptionsCache: CatalogOptionsCache? = nil
    var connectivityMonitor: ConnectivityMonitor? = nil
    var pushCoordinator: PushRegistrationCoordinator? = nil
    var pushPermissionController: PushPermissionController? = nil
    var pushTapCoordinator: PushNotificationTapCoordinator? = nil
    var appUpdateController: AppUpdateController? = nil
    var storeLauncher: any AppStoreLaunching = AppStoreLauncher()
    var resumeExamsFetcher: (@Sendable () async throws -> [MyExamCard])? = nil
    var legalRepository: LegalRepository = LegalRepository()
    var webBaseURL: URL = AppEnvironment.current.webBaseURL
    var paletteSet: BrandPaletteSet = .defaultThi360Green
    var idiomOverride: UIUserInterfaceIdiom?

    @Environment(\.horizontalSizeClass) private var horizontalSizeClass
    @Environment(\.scenePhase) private var scenePhase
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    private var resolvedPaletteSet: BrandPaletteSet {
        appearanceRepository?.current ?? paletteSet
    }

    private var effectiveThemeMode: ThemeMode {
        preferences.effectiveThemeMode(serverDefault: resolvedPaletteSet.defaultMode)
    }

    private var activePalette: BrandPalette {
        resolvedPaletteSet.palette(for: effectiveThemeMode)
    }

    private var activeStatusPalette: StatusPalette {
        StatusPalette.forMode(effectiveThemeMode)
    }

    private var resolvedIdiom: UIUserInterfaceIdiom {
        idiomOverride ?? UIDevice.current.userInterfaceIdiom
    }

    private var resolvedBiometricManager: BiometricManager? {
        biometricManager ?? sessionStore?.biometricManager
    }

    private var showsPrivacyShield: Bool {
        guard let sessionStore, sessionStore.state.isAuthenticated else { return false }
        if resolvedBiometricManager?.isPrivacyShieldVisible == true {
            return true
        }
        return sessionStore.state == .locked && scenePhase != .active
    }

    private var isInMainShellAttempt: Bool {
        guard router.presentedAttempt != nil else { return false }
        guard let sessionStore else { return true }
        switch sessionStore.state {
        case .active, .locked:
            return true
        case .signedOut, .mustChangePassword:
            return false
        }
    }

    private var isInAttemptScreen: Bool {
        isInMainShellAttempt || router.resumeFlowController.isInPlayer
    }

    private var showsRequiredUpdateFlow: Bool {
        guard let appUpdateController else { return false }
        if router.resumeFlowController.isOpen && router.resumeFlowController.isInPlayer {
            return true
        }
        if isInMainShellAttempt {
            return false
        }
        return appUpdateController.state == .required
    }

    private var isRealtimeBlockedByRequiredUpdate: Bool {
        guard let appUpdateController else { return false }
        if isInAttemptScreen {
            return false
        }
        return appUpdateController.state == .required
    }

    private var shouldRealtimeBeForeground: Bool {
        scenePhase == .active && !isRealtimeBlockedByRequiredUpdate
    }

    private var hasBlockingPromptForRecommended: Bool {
        if showsRequiredUpdateFlow || isInAttemptScreen || showsPrivacyShield {
            return true
        }
        if router.recoveryOverlay != nil {
            return true
        }
        if pushTapCoordinator?.loadFailure != nil {
            return true
        }
        if resolvedBiometricManager?.isPromptingEnable == true {
            return true
        }
        if pushPermissionController?.isPresentingPrime == true {
            return true
        }
        if let state = sessionStore?.state {
            switch state {
            case .locked, .mustChangePassword, .signedOut(.studentOnly):
                return true
            case .active, .signedOut:
                break
            }
        }
        return false
    }

    private var showsRecommendedUpdateOverlay: Bool {
        guard let appUpdateController else { return false }
        return appUpdateController.shouldShowRecommended(
            hasBlockingPrompt: hasBlockingPromptForRecommended
        )
    }

    private var currentResumeAccountKey: String? {
        guard let accountId = sessionStore?.currentAccountId?.trimmingCharacters(in: .whitespacesAndNewlines),
              !accountId.isEmpty
        else {
            return nil
        }
        return accountId
    }

    private func makeResumeExamsFetcher() -> @Sendable () async throws -> [MyExamCard] {
        if let resumeExamsFetcher {
            return resumeExamsFetcher
        }
        guard let sessionStore else {
            return { [] }
        }
        let api = MyExamsAPI(apiClient: sessionStore.apiClient)
        return {
            let blockedBefore = await MainActor.run {
                sessionStore.isSigningOut || sessionStore.state != .active
            }
            if blockedBefore {
                throw CancellationError()
            }
            if await MainActor.run(body: { sessionStore.currentAccountId }) == nil {
                await sessionStore.fetchAndPersistAccountIdIfMissing()
            }
            let blockedAfter = await MainActor.run {
                sessionStore.isSigningOut || sessionStore.state != .active
            }
            if blockedAfter {
                throw CancellationError()
            }
            return try await api.fetchMyExams()
        }
    }

    private func syncUpdateRuntimeState() {
        appUpdateController?.setInAttemptScreen(isInAttemptScreen)
        router.inboundLinkRouter.setBlockedByRequiredUpdate(showsRequiredUpdateFlow)
        if showsRequiredUpdateFlow {
            pushTapCoordinator?.dismissFailure()
        }
        if !showsRequiredUpdateFlow && router.resumeFlowController.isOpen {
            router.resumeFlowController.close(releaseAttempt: { PlayerRuntime.shared.release(attemptId: $0) })
        }
    }

    var body: some View {
        ZStack {
            rootContent

            if showsRecommendedUpdateOverlay, let appUpdateController {
                UpdateRecommendedOverlay(
                    locale: preferences.locale,
                    onUpdate: {
                        storeLauncher.openAppStore()
                    },
                    onLater: {
                        appUpdateController.dismissRecommended()
                    }
                )
                .zIndex(85)
            }

            if !showsRequiredUpdateFlow, let tapCoordinator = pushTapCoordinator, tapCoordinator.loadFailure != nil {
                pushTapFailureOverlay(tapCoordinator)
                    .zIndex(90)
            }

            if showsPrivacyShield {
                PrivacyShieldView(locale: preferences.locale)
                    .zIndex(100)
            }
        }
        .environment(\.brandPalette, activePalette)
        .environment(\.statusPalette, activeStatusPalette)
        .environment(\.sessionStore, sessionStore)
        .environment(\.appRouter, router)
        .environment(\.imageLoader, imageLoader)
        .environment(\.catalogOptionsCache, catalogOptionsCache)
        .environment(\.connectivityMonitor, connectivityMonitor)
        .environment(\.locale, preferences.locale.locale)
        .tint(activePalette.primaryFillColor)
        .preferredColorScheme(effectiveThemeMode.colorScheme)
        .onAppear {
            syncUpdateRuntimeState()
        }
        .onChange(of: isInAttemptScreen) { _, _ in
            syncUpdateRuntimeState()
        }
        .onChange(of: showsRequiredUpdateFlow) { _, _ in
            syncUpdateRuntimeState()
        }
        .onChange(of: pushTapCoordinator?.loadFailure) { _, newFailure in
            if newFailure != nil && showsRequiredUpdateFlow {
                pushTapCoordinator?.dismissFailure()
            }
        }
        .onChange(of: isRealtimeBlockedByRequiredUpdate) { _, _ in
            let active = shouldRealtimeBeForeground
            Task {
                await sessionStore?.setRealtimeForeground(active)
            }
        }
        .onChange(of: sessionStore?.state) { _, newState in
            syncUpdateRuntimeState()
            guard let newState else { return }
            if newState.isAuthenticated {
                router.signedOutRoute = .login
                router.clearRegisterViewModel()
            } else if case let .signedOut(reason) = newState {
                router.resetForSessionCleared(reason: reason)
                pushTapCoordinator?.handleSessionCleared(reason: reason)
            }
            let sessionContext = sessionStore?.currentPushSessionContext
            pushTapCoordinator?.notifySessionChanged(
                state: newState,
                sessionId: sessionContext?.sessionId
            )
            let isBiometricPromptActive = resolvedBiometricManager?.isPromptingEnable == true
            Task {
                await router.inboundLinkRouter.notifySessionStateChanged(newState)
                await pushCoordinator?.updateSession(newState.isAuthenticated ? sessionContext : nil)
                await pushPermissionController?.evaluateOnEligibleSession(
                    sessionState: newState,
                    isBiometricPromptActive: isBiometricPromptActive
                )
            }
        }
        .onChange(of: resolvedBiometricManager?.isPromptingEnable) { _, isPrompting in
            guard let sessionStore else { return }
            let state = sessionStore.state
            Task {
                await pushPermissionController?.evaluateOnEligibleSession(
                    sessionState: state,
                    isBiometricPromptActive: isPrompting == true
                )
            }
        }
        .onChange(of: scenePhase) { _, newPhase in
            if let sessionStore, let manager = resolvedBiometricManager {
                let shouldLock = manager.handleScenePhaseChange(newPhase, sessionState: sessionStore.state)
                if shouldLock {
                    sessionStore.lockSession()
                }
            }
            let currentState = sessionStore?.state ?? .active
            let isBiometricPromptActive = resolvedBiometricManager?.isPromptingEnable == true
            let realtimeActive = (newPhase == .active) && !isRealtimeBlockedByRequiredUpdate
            Task {
                await sessionStore?.setRealtimeForeground(realtimeActive)
                await router.inboundLinkRouter.notifyScenePhaseChanged(newPhase, sessionState: currentState)
            }
            if newPhase == .active {
                Task {
                    await appUpdateController?.checkForUpdates()
                }
                Task {
                    await appearanceRepository?.refreshOnForegroundIfNeeded()
                    await pushPermissionController?.handleForegroundReturn(
                        sessionState: currentState,
                        isBiometricPromptActive: isBiometricPromptActive
                    )
                }
            }
        }
        .task {
            syncUpdateRuntimeState()
            if let appUpdateController {
                Task {
                    await appUpdateController.checkForUpdates()
                }
            }
            if isRealtimeBlockedByRequiredUpdate {
                await sessionStore?.setRealtimeForeground(false)
            }
            async let appearanceTask: Void = {
                _ = await appearanceRepository?.refreshOnLaunch()
            }()
            async let sessionTask: Void = {
                await sessionStore?.validateSessionOnLaunch()
            }()
            _ = await (appearanceTask, sessionTask)
            let state = sessionStore?.state ?? .active
            let sessionContext = sessionStore?.currentPushSessionContext
            pushTapCoordinator?.notifySessionChanged(
                state: state,
                sessionId: sessionContext?.sessionId
            )
            await router.inboundLinkRouter.notifyAppStarted(
                sessionState: state
            )
            await pushCoordinator?.updateSession(state.isAuthenticated ? sessionContext : nil)
            await pushPermissionController?.evaluateOnEligibleSession(
                sessionState: state,
                isBiometricPromptActive: resolvedBiometricManager?.isPromptingEnable == true
            )
        }
    }

    @ViewBuilder
    private var rootContent: some View {
        #if THI360_DEV
        if let richScenario = RichContentUITestScenario.fromLaunchArguments() {
            RichContentUITestHarnessView(scenario: richScenario, preferences: preferences)
        } else if let questionScenario = QuestionUITestScenario.fromLaunchArguments() {
            QuestionUITestHarnessView(scenario: questionScenario, preferences: preferences)
        } else if let attachmentsScenario = AttachmentsUITestScenario.fromLaunchArguments(),
                  sessionStore == nil || (sessionStore?.state == .active && resolvedBiometricManager?.isPromptingEnable != true)
        {
            AttachmentsUITestHarnessView(
                scenario: attachmentsScenario,
                preferences: preferences,
                sessionStore: sessionStore,
                connectivityMonitor: connectivityMonitor
            )
        } else {
            standardRootContent
        }
        #else
        standardRootContent
        #endif
    }

    @ViewBuilder
    private var standardRootContent: some View {
        if showsRequiredUpdateFlow {
            if router.resumeFlowController.isOpen, let sessionStore {
                ResumeFlowHostView(
                    flowController: router.resumeFlowController,
                    router: router,
                    preferences: preferences,
                    sessionStore: sessionStore,
                    biometricManager: resolvedBiometricManager,
                    fetchExams: makeResumeExamsFetcher(),
                    onExitToRequired: {
                        router.resumeFlowController.close(releaseAttempt: { PlayerRuntime.shared.release(attemptId: $0) })
                        syncUpdateRuntimeState()
                    }
                )
            } else {
                UpdateRequiredView(
                    locale: preferences.locale,
                    onUpdate: { storeLauncher.openAppStore() },
                    onResumeUnfinishedExam: {
                        guard let sessionStore, !sessionStore.isSigningOut else { return }
                        router.resumeFlowController.open(
                            sessionState: sessionStore.state,
                            accountKey: currentResumeAccountKey,
                            sessionEpoch: sessionStore.apiClient.principalStore.epoch(),
                            locale: preferences.locale,
                            fetchExams: makeResumeExamsFetcher()
                        )
                        syncUpdateRuntimeState()
                    },
                    isResumeDisabled: sessionStore?.isSigningOut == true
                )
            }
        } else if let sessionStore, let overlay = router.recoveryOverlay {
            recoveryOverlayView(overlay, sessionStore: sessionStore)
        } else if let sessionStore {
            switch sessionStore.state {
            case let .signedOut(reason):
                switch reason {
                case let .studentOnly(username):
                    RoleNoticeView(
                        username: username,
                        preferences: preferences,
                        onSwitchAccount: {
                            sessionStore.acknowledgeRoleNotice()
                        }
                    )
                case .none, .expired, .passwordReset, .accountDeleted:
                    SignedOutFlowHostView(
                        router: router,
                        sessionStore: sessionStore,
                        preferences: preferences,
                        idiom: resolvedIdiom,
                        reason: reason,
                        legalRepository: legalRepository,
                        webBaseURL: webBaseURL
                    )
                }

            case .mustChangePassword:
                VStack(spacing: 0) {
                    if sessionStore.connectivityState == .offline {
                        OfflineStatusBanner(
                            locale: preferences.locale,
                            isRetrying: sessionStore.isRetryingConnection,
                            onRetry: { Task { await sessionStore.retryConnection() } }
                        )
                        .transition(Motion.bannerTransition(edge: .top, reduceMotion: reduceMotion))
                    }
                    ForcedPasswordChangeHostView(
                        sessionStore: sessionStore,
                        preferences: preferences
                    )
                }
                .animation(
                    Motion.presenceAnimation(
                        isPresented: sessionStore.connectivityState == .offline,
                        reduceMotion: reduceMotion
                    ),
                    value: sessionStore.connectivityState == .offline
                )

            case .active:
                if let manager = resolvedBiometricManager, manager.isPromptingEnable {
                    BiometricEnableView(
                        biometricManager: manager,
                        preferences: preferences,
                        sessionStore: sessionStore
                    )
                } else if let pushPermissionController, pushPermissionController.isPresentingPrime {
                    PushPrimeView(
                        locale: preferences.locale,
                        onEnable: {
                            Task {
                                await pushPermissionController.confirmEnableFromPrime()
                            }
                        },
                        onLater: {
                            pushPermissionController.deferFromPrime()
                        }
                    )
                } else {
                    VStack(spacing: 0) {
                        if sessionStore.connectivityState == .offline {
                            OfflineStatusBanner(
                                locale: preferences.locale,
                                isRetrying: sessionStore.isRetryingConnection,
                                onRetry: { Task { await sessionStore.retryConnection() } }
                            )
                            .transition(Motion.bannerTransition(edge: .top, reduceMotion: reduceMotion))
                        }
                        if router.isPresentingChangePassword {
                            let effectiveSizeClass = router.stateProbeEnabled
                                ? (router.forcedSizeClassForUITest ?? horizontalSizeClass)
                                : horizontalSizeClass
                            NewPasswordView(
                                viewModel: router.voluntaryChangePasswordViewModel(sessionStore: sessionStore),
                                preferences: preferences,
                                onClose: { router.dismissChangePassword() },
                                stateProbeToggleAction: router.stateProbeEnabled
                                    ? { router.toggleForcedSizeClass(current: effectiveSizeClass) }
                                    : nil
                            )
                            .environment(\.horizontalSizeClass, effectiveSizeClass)
                        } else if let attempt = router.presentedAttempt {
                            AttemptRoutes.attempt(
                                attemptId: attempt.attemptId,
                                destination: attempt.originDestination,
                                router: router,
                                preferences: preferences
                            )
                        } else {
                            AdaptiveShellView(
                                router: router,
                                preferences: preferences,
                                idiom: resolvedIdiom,
                                sessionStore: sessionStore,
                                accountViewModel: resolvedBiometricManager.map {
                                    router.accountViewModel(
                                        sessionStore: sessionStore,
                                        biometricManager: $0,
                                        pushPermissionController: pushPermissionController
                                    )
                                },
                                serverDefaultThemeMode: resolvedPaletteSet.defaultMode,
                                legalRepository: legalRepository,
                                webBaseURL: webBaseURL
                            )
                        }
                    }
                    .animation(
                        Motion.presenceAnimation(
                            isPresented: sessionStore.connectivityState == .offline,
                            reduceMotion: reduceMotion
                        ),
                        value: sessionStore.connectivityState == .offline
                    )
                }

            case .locked:
                if let manager = resolvedBiometricManager {
                    LockFlowHostView(
                        router: router,
                        sessionStore: sessionStore,
                        biometricManager: manager,
                        preferences: preferences,
                        idiom: resolvedIdiom
                    )
                } else {
                    LockedGateView(
                        locale: preferences.locale,
                        onSignOut: { Task { await sessionStore.signOut() } }
                    )
                }
            }
        } else {
            if let attempt = router.presentedAttempt {
                AttemptRoutes.attempt(
                    attemptId: attempt.attemptId,
                    destination: attempt.originDestination,
                    router: router,
                    preferences: preferences
                )
            } else {
                AdaptiveShellView(
                    router: router,
                    preferences: preferences,
                    idiom: resolvedIdiom,
                    serverDefaultThemeMode: resolvedPaletteSet.defaultMode,
                    legalRepository: legalRepository,
                    webBaseURL: webBaseURL
                )
            }
        }
    }

    @ViewBuilder
    private func recoveryOverlayView(
        _ overlay: RecoveryOverlay,
        sessionStore: SessionStore
    ) -> some View {
        switch overlay {
        case let .resetPassword(resetLink):
            NewPasswordView(
                viewModel: router.resetPasswordViewModel(for: resetLink, sessionStore: sessionStore),
                preferences: preferences,
                onClose: {
                    router.clearRecoveryOverlay()
                },
                onRequestNewResetLink: {
                    router.openForgotPasswordFromExpiredResetLink(
                        isAuthenticated: sessionStore.state.isAuthenticated
                    )
                }
            )
        case .forgotPassword:
            ForgotPasswordHostView(
                apiClient: sessionStore.apiClient,
                preferences: preferences,
                onBackToLogin: {
                    router.clearRecoveryOverlay()
                }
            )
        }
    }

    private func pushTapFailureOverlay(_ tapCoordinator: PushNotificationTapCoordinator) -> some View {
        let title = PushStrings.text("push.tap.errorTitle", locale: preferences.locale)
        let desc = PushStrings.text("push.tap.errorDescription", locale: preferences.locale)
        let retry = AppStrings.common("common.retry", locale: preferences.locale)
        let close = AppStrings.common("common.close", locale: preferences.locale)

        return VStack {
            Spacer()
            VStack(alignment: .leading, spacing: 12) {
                HStack(alignment: .top, spacing: 10) {
                    Image(systemName: "wifi.slash")
                        .font(.body.weight(.semibold))
                        .foregroundStyle(activePalette.dangerTextColor)
                        .accessibilityHidden(true)

                    VStack(alignment: .leading, spacing: 4) {
                        Text(title)
                            .font(.subheadline.weight(.bold))
                            .foregroundStyle(activePalette.textColor)
                        Text(desc)
                            .font(.footnote)
                            .foregroundStyle(activePalette.textSecondaryColor)
                    }
                    Spacer(minLength: 0)
                }

                HStack(spacing: 10) {
                    Button {
                        tapCoordinator.dismissFailure()
                    } label: {
                        Text(close)
                            .font(.subheadline.weight(.semibold))
                            .foregroundStyle(activePalette.textSecondaryColor)
                            .frame(maxWidth: .infinity, minHeight: 44)
                            .background(RoundedRectangle(cornerRadius: 12, style: .continuous).fill(activePalette.bgSubtleColor))
                    }
                    .buttonStyle(.pressScale)
                    .accessibilityIdentifier("push.tap.error.closeButton")

                    Button {
                        tapCoordinator.retryFailedTap()
                    } label: {
                        Text(retry)
                            .font(.subheadline.weight(.semibold))
                            .foregroundStyle(activePalette.onPrimaryColor)
                            .frame(maxWidth: .infinity, minHeight: 44)
                            .background(RoundedRectangle(cornerRadius: 12, style: .continuous).fill(activePalette.primaryFillColor))
                    }
                    .buttonStyle(.pressScale)
                    .accessibilityIdentifier("push.tap.error.retryButton")
                }
            }
            .padding(16)
            .background(RoundedRectangle(cornerRadius: 16, style: .continuous).fill(activePalette.bgSurfaceColor))
            .overlay(RoundedRectangle(cornerRadius: 16, style: .continuous).strokeBorder(activePalette.borderStrongColor, lineWidth: 1))
            .shadow(radius: 10, y: 4)
            .padding(16)
        }
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier("push.tap.errorOverlay")
    }
}

private struct LockFlowHostView: View {
    @Bindable var router: AppRouter
    let sessionStore: SessionStore
    let biometricManager: BiometricManager
    @Bindable var preferences: AppPreferences
    let idiom: UIUserInterfaceIdiom

    @Environment(\.scenePhase) private var scenePhase

    var body: some View {
        let lockVM = router.lockViewModel(sessionStore: sessionStore, biometricManager: biometricManager)
        content(lockVM: lockVM)
            .task(id: scenePhase) {
                // Face ID chỉ hỏi được khi app đang hoạt động; mỗi lần khóa tự hỏi một lần.
                guard scenePhase == .active else { return }
                await lockVM.autoPromptIfNeeded(locale: preferences.locale)
            }
    }

    @ViewBuilder
    private func content(lockVM: LockViewModel) -> some View {
        if lockVM.isShowingPasswordFallback {
            LockPasswordFallbackHostView(
                sessionStore: sessionStore,
                preferences: preferences,
                idiom: idiom,
                prefilledIdentifier: lockVM.lockedUsername,
                onBackToLock: { lockVM.closePasswordFallback() },
                onForgotPassword: { router.recoveryOverlay = .forgotPassword }
            )
        } else {
            LockView(
                viewModel: lockVM,
                preferences: preferences,
                displayName: router.cachedAccountDisplayName
            )
        }
    }
}

private struct LockPasswordFallbackHostView: View {
    @Bindable var preferences: AppPreferences
    let idiom: UIUserInterfaceIdiom
    let onBackToLock: () -> Void
    let onForgotPassword: () -> Void

    @State private var viewModel: LoginViewModel

    init(
        sessionStore: SessionStore,
        preferences: AppPreferences,
        idiom: UIUserInterfaceIdiom,
        prefilledIdentifier: String,
        onBackToLock: @escaping () -> Void,
        onForgotPassword: @escaping () -> Void
    ) {
        self.preferences = preferences
        self.idiom = idiom
        self.onBackToLock = onBackToLock
        self.onForgotPassword = onForgotPassword
        _viewModel = State(
            initialValue: LoginViewModel(
                sessionStore: sessionStore,
                prefilledIdentifier: prefilledIdentifier,
                initialReason: .none,
                isLockPasswordFallback: true
            )
        )
    }

    var body: some View {
        LoginView(
            viewModel: viewModel,
            preferences: preferences,
            idiom: idiom,
            onForgotPassword: onForgotPassword,
            onRegister: {},
            onBackToLock: onBackToLock
        )
    }
}

private struct SignedOutFlowHostView: View {
    @Bindable var router: AppRouter
    let sessionStore: SessionStore
    @Bindable var preferences: AppPreferences
    let idiom: UIUserInterfaceIdiom
    let reason: SignedOutReason
    let legalRepository: LegalRepository
    let webBaseURL: URL

    var body: some View {
        switch router.signedOutRoute {
        case .login:
            LoginFlowHostView(
                sessionStore: sessionStore,
                preferences: preferences,
                idiom: idiom,
                reason: reason,
                onForgotPassword: { router.signedOutRoute = .forgotPassword },
                onRegister: {
                    router.signedOutPath = []
                    router.signedOutRoute = .register
                }
            )
        case .register:
            NavigationStack(path: $router.signedOutPath) {
                RegisterView(
                    viewModel: router.registerViewModel(
                        sessionStore: sessionStore,
                        legalRepository: legalRepository
                    ),
                    preferences: preferences,
                    onBackToLogin: {
                        router.clearRegisterViewModel()
                        router.signedOutRoute = .login
                    },
                    onOpenLegal: { legalId in
                        router.openSignedOutLegal(legalId)
                    }
                )
                .toolbar(.hidden, for: .navigationBar)
                .navigationDestination(for: AppRoute.self) { route in
                    AppRouteView(
                        route: route,
                        destination: .myExams,
                        router: router,
                        preferences: preferences,
                        legalRepository: legalRepository,
                        webBaseURL: webBaseURL
                    )
                }
            }
        case .forgotPassword:
            ForgotPasswordHostView(
                apiClient: sessionStore.apiClient,
                preferences: preferences,
                onBackToLogin: { router.signedOutRoute = .login }
            )
        }
    }
}

private struct LoginFlowHostView: View {
    let sessionStore: SessionStore
    @Bindable var preferences: AppPreferences
    let idiom: UIUserInterfaceIdiom
    let reason: SignedOutReason
    let onForgotPassword: () -> Void
    let onRegister: () -> Void

    @State private var viewModel: LoginViewModel

    init(
        sessionStore: SessionStore,
        preferences: AppPreferences,
        idiom: UIUserInterfaceIdiom,
        reason: SignedOutReason,
        onForgotPassword: @escaping () -> Void,
        onRegister: @escaping () -> Void
    ) {
        self.sessionStore = sessionStore
        self.preferences = preferences
        self.idiom = idiom
        self.reason = reason
        self.onForgotPassword = onForgotPassword
        self.onRegister = onRegister
        _viewModel = State(
            initialValue: LoginViewModel(sessionStore: sessionStore, initialReason: reason)
        )
    }

    var body: some View {
        LoginView(
            viewModel: viewModel,
            preferences: preferences,
            idiom: idiom,
            onForgotPassword: onForgotPassword,
            onRegister: onRegister
        )
        .onChange(of: reason) { _, newReason in
            viewModel.updateSignedOutReason(newReason)
        }
    }
}

private struct ForgotPasswordHostView: View {
    @Bindable var preferences: AppPreferences
    let onBackToLogin: () -> Void
    @State private var viewModel: ForgotPasswordViewModel

    init(
        apiClient: any MobileRecoveryClientProtocol,
        preferences: AppPreferences,
        onBackToLogin: @escaping () -> Void
    ) {
        self.preferences = preferences
        self.onBackToLogin = onBackToLogin
        _viewModel = State(initialValue: ForgotPasswordViewModel(apiClient: apiClient))
    }

    var body: some View {
        ForgotPasswordView(
            viewModel: viewModel,
            preferences: preferences,
            onBackToLogin: onBackToLogin
        )
    }
}

private struct ForcedPasswordChangeHostView: View {
    let sessionStore: SessionStore
    @Bindable var preferences: AppPreferences
    @State private var viewModel: NewPasswordViewModel

    init(
        sessionStore: SessionStore,
        preferences: AppPreferences
    ) {
        self.sessionStore = sessionStore
        self.preferences = preferences
        _viewModel = State(
            initialValue: NewPasswordViewModel(
                mode: .forced(username: sessionStore.currentUsername),
                sessionStore: sessionStore
            )
        )
    }

    var body: some View {
        NewPasswordView(
            viewModel: viewModel,
            preferences: preferences,
            onSignOut: {
                Task { await sessionStore.signOut() }
            }
        )
    }
}

private struct AppRouterEnvironmentKey: EnvironmentKey {
    static let defaultValue: AppRouter? = nil
}

extension EnvironmentValues {
    var appRouter: AppRouter? {
        get { self[AppRouterEnvironmentKey.self] }
        set { self[AppRouterEnvironmentKey.self] = newValue }
    }
}
