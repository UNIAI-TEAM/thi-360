import SwiftUI

@main
struct Thi360App: App {
    @UIApplicationDelegateAdaptor(Thi360AppDelegate.self) private var appDelegate

    @State private var preferences: AppPreferences
    @State private var router: AppRouter
    @State private var biometricManager: BiometricManager
    @State private var appearanceRepository: AppearanceRepository
    @State private var sessionStore: SessionStore
    @State private var connectivityMonitor: ConnectivityMonitor
    @State private var pushPermissionController: PushPermissionController
    @State private var pushTapCoordinator: PushNotificationTapCoordinator
    private let pushCoordinator: PushRegistrationCoordinator
    private let sessionCleanup: SessionCleanup
    private let imageLoader: ImageLoader
    private let attemptDataCleanup: AttemptDataCleanup
    private let catalogOptionsCache: CatalogOptionsCache

    init() {
        let preferences = AppPreferences.makeForCurrentProcess()
        let router = AppRouter.makeForCurrentProcess()
        let biometricManager = BiometricManager.makeForCurrentProcess()
        let appearanceRepository = AppearanceRepository.makeForCurrentProcess()
        let storeProvider = AccountScopedStoreProvider()
        let sessionCleanup = SessionCleanup(storeProvider: storeProvider)
        let sessionStore = SessionStore.makeForCurrentProcess(
            preferences: preferences,
            biometricManager: biometricManager,
            storeProvider: storeProvider,
            sessionCleanup: sessionCleanup
        )
        let imageLoader = ImageLoader(
            apiBaseURL: sessionStore.apiClient.serverURL,
            tokenStore: sessionStore.tokenStore,
            refresher: sessionStore.apiClient.refresher
        )
        let catalogOptionsCache = CatalogOptionsCache(apiClient: sessionStore.apiClient)
        let connectivityMonitor = ConnectivityMonitor()
        connectivityMonitor.start()

        let installationStore = InstallationIdStore()
        let pushStateStore = KeychainPushStateStore()
        let apsReader = BundleAPSEnvironmentReader(
            logger: RedactingAppLogger(environment: AppEnvironment.current.kind)
        )
        let pushCoordinator = PushRegistrationCoordinator(
            installationStore: installationStore,
            stateStore: pushStateStore,
            api: OpenAPIPushDeviceAPI(apiClient: sessionStore.apiClient),
            apsEnvironmentReader: apsReader,
            localeProvider: {
                await MainActor.run { preferences.locale }
            },
            logger: RedactingAppLogger(environment: AppEnvironment.current.kind)
        )
        let pushPermissionController = PushPermissionController(
            installationStore: installationStore,
            apsEnvironmentReader: apsReader,
            onPermissionEvaluated: { granted in
                await pushCoordinator.setPermissionGranted(granted)
            }
        )
        let pushTapCoordinator = PushNotificationTapCoordinator(
            repositoryProvider: {
                NotificationBellRegistry.shared.model(sessionStore: sessionStore).repository
            },
            bellModelProvider: {
                NotificationBellRegistry.shared.model(sessionStore: sessionStore)
            },
            onOpenAttemptResult: { attemptId in
                router.openResult(attemptId: attemptId)
            },
            onOpenAnnouncementDetail: { announcement in
                router.openAnnouncementDetail(announcement)
            },
            onOpenUnavailableNotificationsList: {
                router.openNotifications(unavailableBanner: true)
            }
        )

        sessionStore.onBeforeSignOut = { session in
            await pushCoordinator.unregisterForLogout(session: session)
        }
        sessionStore.onSessionCleared = {
            router.resetForSessionCleared()
            pushTapCoordinator.clearForSignOut()
        }
        sessionStore.onSessionReplaced = {
            router.resetForSessionReplaced()
            let ctx = sessionStore.currentPushSessionContext
            pushTapCoordinator.notifySessionChanged(state: sessionStore.state, sessionId: ctx?.sessionId)
            Task {
                await pushCoordinator.updateSession(ctx)
            }
        }

        PushRuntime.shared.attach(
            coordinator: pushCoordinator,
            permissionController: pushPermissionController,
            tapCoordinator: pushTapCoordinator,
            foregroundBellRefresh: {
                guard sessionStore.state == .active else { return }
                let bell = NotificationBellRegistry.shared.model(sessionStore: sessionStore)
                await bell.refreshUnreadCountNow()
            }
        )

        _preferences = State(initialValue: preferences)
        _router = State(initialValue: router)
        _biometricManager = State(initialValue: biometricManager)
        _appearanceRepository = State(initialValue: appearanceRepository)
        _sessionStore = State(initialValue: sessionStore)
        _connectivityMonitor = State(initialValue: connectivityMonitor)
        _pushPermissionController = State(initialValue: pushPermissionController)
        _pushTapCoordinator = State(initialValue: pushTapCoordinator)
        self.pushCoordinator = pushCoordinator
        self.sessionCleanup = sessionCleanup
        self.imageLoader = imageLoader
        self.attemptDataCleanup = AttemptDataCleanup(storeProvider: storeProvider)
        self.catalogOptionsCache = catalogOptionsCache
    }

    var body: some Scene {
        WindowGroup {
            StartupCleanupGateView(
                sessionCleanup: sessionCleanup,
                participants: [imageLoader, attemptDataCleanup]
            ) {
                AppRootView(
                    router: router,
                    preferences: preferences,
                    sessionStore: sessionStore,
                    appearanceRepository: appearanceRepository,
                    biometricManager: biometricManager,
                    imageLoader: imageLoader,
                    catalogOptionsCache: catalogOptionsCache,
                    connectivityMonitor: connectivityMonitor,
                    pushCoordinator: pushCoordinator,
                    pushPermissionController: pushPermissionController,
                    pushTapCoordinator: pushTapCoordinator
                )
            }
            // UNI-3225: dragging any scroll view also hides the keyboard, on every screen.
            .scrollDismissesKeyboard(.interactively)
            .onOpenURL { url in
                _ = router.handleIncomingURL(url)
            }
            .onContinueUserActivity(NSUserActivityTypeBrowsingWeb) { userActivity in
                _ = router.handleUserActivity(userActivity)
            }
        }
    }
}

struct StartupCleanupGateView<Content: View>: View {
    let sessionCleanup: SessionCleanup
    let participants: [any SessionCleanupParticipant]
    @ViewBuilder let content: () -> Content

    @State private var isReady = false

    var body: some View {
        Group {
            if isReady {
                content()
            } else {
                Color.clear
                    .accessibilityIdentifier("app.startupCleanupGate")
            }
        }
        .task {
            guard !isReady else { return }
            for participant in participants {
                await sessionCleanup.register(participant)
            }
            await sessionCleanup.runAppStart()
            isReady = true
        }
    }
}
