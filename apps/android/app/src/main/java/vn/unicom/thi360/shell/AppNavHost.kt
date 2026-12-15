package vn.unicom.thi360.shell

import android.Manifest
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.util.Consumer
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.navigation
import androidx.navigation.compose.rememberNavController
import coil3.ImageLoader
import coil3.SingletonImageLoader
import java.time.Clock
import java.util.UUID
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import vn.unicom.thi360.R
import vn.unicom.thi360.Thi360Application
import vn.unicom.thi360.core.appupdate.AndroidStoreLauncher
import vn.unicom.thi360.core.appupdate.AppUpdateController
import vn.unicom.thi360.core.appupdate.StoreLauncher
import vn.unicom.thi360.core.appupdate.UpdateState
import vn.unicom.thi360.core.biometric.BiometricAuthenticator
import vn.unicom.thi360.core.biometric.BiometricController
import vn.unicom.thi360.core.biometric.BiometricState
import vn.unicom.thi360.core.biometric.BiometricUnavailableReason
import vn.unicom.thi360.core.biometric.RecentsPrivacyPolicy
import vn.unicom.thi360.core.biometric.applyRecentsPrivacy
import vn.unicom.thi360.core.brand.BrandMark
import vn.unicom.thi360.core.config.AppEnvironment
import vn.unicom.thi360.core.legal.LegalRepository
import vn.unicom.thi360.core.network.ApiResult
import vn.unicom.thi360.core.network.MutableConnectivityMonitor
import vn.unicom.thi360.core.preferences.AppLocale
import vn.unicom.thi360.core.preferences.AppPreferences
import vn.unicom.thi360.core.preferences.ThemeMode
import vn.unicom.thi360.core.push.AccountNotificationRowState
import vn.unicom.thi360.core.push.PushPrimeScreen
import vn.unicom.thi360.core.push.PushRuntime
import vn.unicom.thi360.core.push.PushTestTags
import vn.unicom.thi360.core.session.AppSessionContainer
import vn.unicom.thi360.core.session.SessionCleanup
import vn.unicom.thi360.core.session.SessionManager
import vn.unicom.thi360.core.session.SessionState
import vn.unicom.thi360.core.session.SignOutReason
import vn.unicom.thi360.core.theme.BrandPalette
import vn.unicom.thi360.core.theme.Thi360Motion
import vn.unicom.thi360.core.theme.Thi360Theme
import vn.unicom.thi360.core.ui.LoadState
import vn.unicom.thi360.core.ui.Thi360OutlinedButton
import vn.unicom.thi360.core.ui.Thi360TextButton
import vn.unicom.thi360.feature.account.AccountDeletionGateway
import vn.unicom.thi360.feature.account.AccountDetailPane
import vn.unicom.thi360.feature.account.AccountProfileGateway
import vn.unicom.thi360.feature.account.AccountProfileStore
import vn.unicom.thi360.feature.account.AccountScreen
import vn.unicom.thi360.feature.account.AvatarImagePreparer
import vn.unicom.thi360.feature.account.CameraAccess
import vn.unicom.thi360.feature.account.LocalProfileDependencies
import vn.unicom.thi360.feature.account.OpenApiAccountDeletionGateway
import vn.unicom.thi360.feature.account.OpenApiProfileGateway
import vn.unicom.thi360.feature.account.ProfileDependencies
import vn.unicom.thi360.feature.account.ProfileDraftViewModel
import vn.unicom.thi360.feature.account.ProfileGateway
import vn.unicom.thi360.feature.account.ReadOnlyProfileGatewayAdapter
import vn.unicom.thi360.feature.account.UserProfile
import vn.unicom.thi360.feature.account.rememberSessionProfileDraftStore
import vn.unicom.thi360.feature.appupdate.ResumableAttemptsGateway
import vn.unicom.thi360.feature.appupdate.ResumeFlowHost
import vn.unicom.thi360.feature.appupdate.UpdateRecommendedDialog
import vn.unicom.thi360.feature.appupdate.UpdateRequiredScreen
import vn.unicom.thi360.feature.lock.BiometricEnablePromptScreen
import vn.unicom.thi360.feature.lock.LockHost
import vn.unicom.thi360.feature.lock.LockTestTags
import vn.unicom.thi360.feature.login.LoginIcons
import vn.unicom.thi360.feature.login.LoginRoutes
import vn.unicom.thi360.feature.login.LoginScreen
import vn.unicom.thi360.feature.login.OfflineSessionBanner
import vn.unicom.thi360.feature.login.RoleNoticeScreen
import vn.unicom.thi360.feature.notifications.ExternalBrowserOpener
import vn.unicom.thi360.feature.notifications.NotificationItem
import vn.unicom.thi360.feature.notifications.NotificationSessionMemory
import vn.unicom.thi360.feature.password.ChangePasswordDraftViewModel
import vn.unicom.thi360.feature.password.InvalidResetLinkScreen
import vn.unicom.thi360.feature.password.NewPasswordMode
import vn.unicom.thi360.feature.password.NewPasswordScreen
import vn.unicom.thi360.feature.recovery.ForgotPasswordScreen
import vn.unicom.thi360.feature.recovery.OpenApiRecoveryGateway
import vn.unicom.thi360.feature.recovery.RecoveryGateway
import vn.unicom.thi360.feature.recovery.RecoveryRoutes
import vn.unicom.thi360.feature.recovery.ResetLink
import vn.unicom.thi360.feature.register.RegistrationFlowScreen
import vn.unicom.thi360.shell.routes.AppNavigator
import vn.unicom.thi360.shell.routes.AppRoute
import vn.unicom.thi360.shell.routes.InboundLinkRouter
import vn.unicom.thi360.shell.routes.LocalExternalBrowserOpenerOverride
import vn.unicom.thi360.shell.routes.LocalNotificationsViewModelOverride
import vn.unicom.thi360.shell.routes.analysisGraph
import vn.unicom.thi360.shell.routes.attemptGraph
import vn.unicom.thi360.shell.routes.authLegalGraph
import vn.unicom.thi360.shell.routes.legalGraph
import vn.unicom.thi360.shell.routes.myExamsGraph
import vn.unicom.thi360.shell.routes.paymentGraph
import vn.unicom.thi360.shell.routes.prepareGraph
import vn.unicom.thi360.shell.routes.profileGraph
import vn.unicom.thi360.shell.routes.supportGraph
import vn.unicom.thi360.shell.routes.resultGraph

internal sealed interface ActiveResetOverlay {
    data class Valid(val link: ResetLink) : ActiveResetOverlay {
        override fun toString(): String = "Valid(link=[REDACTED])"
    }

    data object InvalidLink : ActiveResetOverlay
}

private tailrec fun Context.findComponentActivityOrNull(): ComponentActivity? = when (this) {
    is ComponentActivity -> this
    is ContextWrapper -> baseContext.findComponentActivityOrNull()
    else -> null
}

@Composable
fun AppRoot(
    preferences: AppPreferences,
    onSelectLocale: (AppLocale) -> Unit,
    onSelectThemeMode: (ThemeMode) -> Unit,
    brandPalette: BrandPalette = BrandPalette.Default,
    navController: NavHostController? = null,
    startDestination: String? = null,
    accountContent: (@Composable (isTwoPaneWidth: Boolean) -> Unit)? = null,
    extraDestinations: NavGraphBuilder.() -> Unit = {},
    sessionManager: SessionManager? = null,
    validateOnLaunch: Boolean = true,
    onForgotPasswordClick: (() -> Unit)? = null,
    onRegisterClick: (() -> Unit)? = null,
    recoveryGateway: RecoveryGateway? = null,
    initialIntent: Intent? = null,
    lockedContent: (@Composable () -> Unit)? = null,
    clockMillis: () -> Long = System::currentTimeMillis,
    biometricController: BiometricController? = null,
    biometricAuthenticator: BiometricAuthenticator? = null,
    profileGateway: AccountProfileGateway? = null,
    isAppBackgrounded: Boolean = false,
    inboundLinkRouter: InboundLinkRouter? = null,
    legalRepository: LegalRepository? = null,
    navigator: AppNavigator? = null,
    myExamsExtraRoutes: NavGraphBuilder.() -> Unit = {},
    accountDeletionGateway: AccountDeletionGateway? = null,
    profileStore: AccountProfileStore? = null,
    imageLoader: ImageLoader? = null,
    apiBaseUrl: String? = null,
    clock: Clock = Clock.systemUTC(),
    cameraAccess: CameraAccess? = null,
    avatarPreparer: AvatarImagePreparer? = null,
    onAnnounceCooldown: ((String) -> Unit)? = null,
    sessionCleanup: SessionCleanup? = null,
    pushRuntime: PushRuntime? = null,
    pushPermissionRequester: (((Boolean) -> Unit) -> Unit)? = null,
    externalBrowserOpener: ExternalBrowserOpener? = null,
    appUpdateController: AppUpdateController? = null,
    storeLauncher: StoreLauncher? = null,
    resumableAttemptsGateway: ResumableAttemptsGateway? = null,
) {
    if (startDestination != null && sessionManager == null && initialIntent == null) {
        Thi360App(
            preferences = preferences,
            brandPalette = brandPalette,
            onSelectLocale = onSelectLocale,
            onSelectThemeMode = onSelectThemeMode,
            navController = navController ?: rememberShellNavController(),
            startDestination = startDestination,
            accountContent = accountContent,
            extraDestinations = extraDestinations,
            myExamsExtraRoutes = myExamsExtraRoutes,
            navigator = navigator,
            legalRepository = legalRepository,
        )
        return
    }

    val context = LocalContext.current
    val activity = remember(context) { context.findComponentActivityOrNull() }
    val app = remember(context) { context.applicationContext as? Thi360Application }
    val activeApiBaseUrl = apiBaseUrl ?: AppEnvironment.apiBaseUrl
    val activeSessionCleanup = sessionCleanup ?: app?.sessionCleanup
    val activeSessionManager = remember(sessionManager, context) {
        sessionManager ?: AppSessionContainer.get(context).sessionManager
    }
    val activeRecoveryGateway = remember(recoveryGateway, context) {
        recoveryGateway ?: AppSessionContainer.get(context).let { stack ->
            OpenApiRecoveryGateway(
                publicAuthApi = stack.publicAuthApi,
                authenticatedAuthApi = stack.authenticatedAuthApi,
            )
        }
    }
    val activeProfileGateway = remember(profileGateway, context, activeApiBaseUrl) {
        when (profileGateway) {
            is ProfileGateway -> profileGateway
            null -> OpenApiProfileGateway.fromSessionStack(
                stack = AppSessionContainer.get(context),
                baseUrl = activeApiBaseUrl,
            )
            else -> ReadOnlyProfileGatewayAdapter(
                reader = profileGateway,
                fallback = OpenApiProfileGateway.fromSessionStack(
                    stack = AppSessionContainer.get(context),
                    baseUrl = activeApiBaseUrl,
                ),
            )
        }
    }
    val activeAccountDeletionGateway = remember(accountDeletionGateway, context, activeApiBaseUrl) {
        accountDeletionGateway ?: OpenApiAccountDeletionGateway.fromSessionStack(
            stack = AppSessionContainer.get(context),
            baseUrl = activeApiBaseUrl,
        )
    }
    val activeImageLoader = remember(imageLoader, app, context) {
        imageLoader ?: app?.imageLoader?.imageLoader ?: SingletonImageLoader.get(context)
    }
    val activeLinkRouter = remember(inboundLinkRouter, app) {
        inboundLinkRouter ?: app?.inboundLinkRouter ?: InboundLinkRouter(
            allowedHostProvider = { ResetLink.allowedHostFromWebBaseUrl(AppEnvironment.webBaseUrl) },
        )
    }
    val activeLegalRepository = remember(legalRepository, app, context) {
        legalRepository ?: app?.legalRepository ?: LegalRepository.create(context)
    }
    val activePushRuntime = remember(pushRuntime, app) {
        pushRuntime ?: app?.pushRuntime
    }
    val activeAppUpdateController = remember(appUpdateController, app) {
        appUpdateController ?: app?.appUpdateController
    }
    val activeStoreLauncher = remember(storeLauncher, context) {
        storeLauncher ?: AndroidStoreLauncher(context)
    }

    LaunchedEffect(pushRuntime, activeSessionManager) {
        pushRuntime?.attachToSessionManager(activeSessionManager)
    }

    SideEffect {
        AppSessionContainer.setLocale(preferences.effectiveLocale)
    }

    val sessionState by activeSessionManager.state.collectAsStateWithLifecycle()
    val biometricState by (biometricController?.state
        ?: remember { MutableStateFlow<BiometricState>(BiometricState.Unavailable(BiometricUnavailableReason.NO_HARDWARE)) })
        .collectAsStateWithLifecycle()

    LaunchedEffect(activeLinkRouter, sessionState) {
        activeLinkRouter.onSessionStateChanged(sessionState)
    }

    val protectWindow = RecentsPrivacyPolicy.shouldProtectWindow(
        biometricState = biometricState,
        sessionState = sessionState,
    )
    SideEffect {
        activity?.applyRecentsPrivacy(protectWindow)
    }

    LaunchedEffect(activeSessionManager, validateOnLaunch) {
        if (validateOnLaunch && activeSessionManager.state.value !is SessionState.Locked) {
            activeSessionManager.validateSessionOnLaunch()
        }
    }

    val activeResetOverlay by activeLinkRouter.activeResetOverlay.collectAsStateWithLifecycle()
    var openForgotPasswordOverlay by remember { mutableStateOf(false) }
    var initialIntentConsumed by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(activeResetOverlay) {
        if (activeResetOverlay != null) {
            openForgotPasswordOverlay = false
        }
    }

    LaunchedEffect(initialIntent, activity, activeLinkRouter) {
        if (!initialIntentConsumed) {
            initialIntentConsumed = true
            activeLinkRouter.handleIntent(initialIntent ?: activity?.intent, activity)
        }
    }

    DisposableEffect(activity, activeLinkRouter) {
        if (activity == null) {
            onDispose {}
        } else {
            val listener = Consumer<Intent> { newIntent ->
                activeLinkRouter.handleIntent(newIntent, activity)
            }
            activity.addOnNewIntentListener(listener)
            onDispose {
                activity.removeOnNewIntentListener(listener)
            }
        }
    }

    AppSessionContent(
        sessionState = sessionState,
        sessionManager = activeSessionManager,
        recoveryGateway = activeRecoveryGateway,
        profileGateway = activeProfileGateway,
        accountDeletionGateway = activeAccountDeletionGateway,
        profileStoreOverride = profileStore,
        imageLoader = activeImageLoader,
        apiBaseUrl = activeApiBaseUrl,
        clock = clock,
        cameraAccess = cameraAccess,
        avatarPreparer = avatarPreparer,
        onAnnounceCooldown = onAnnounceCooldown,
        sessionCleanup = activeSessionCleanup,
        isOnlineProvider = { app?.connectivityMonitor?.online?.value ?: true },
        preferences = preferences,
        brandPalette = brandPalette,
        onSelectLocale = onSelectLocale,
        onSelectThemeMode = onSelectThemeMode,
        navController = navController,
        startDestination = startDestination,
        accountContent = accountContent,
        extraDestinations = extraDestinations,
        onForgotPasswordClick = onForgotPasswordClick,
        onRegisterClick = onRegisterClick,
        lockedContent = lockedContent,
        activeResetOverlay = activeResetOverlay,
        onDismissResetOverlay = {
            activeLinkRouter.dismissResetOverlay(activity)
        },
        onMarkResetLinkInvalid = {
            activeLinkRouter.markResetLinkInvalid(activity)
        },
        openForgotPasswordOverlay = openForgotPasswordOverlay,
        onOpenForgotPasswordOverlay = { openForgotPasswordOverlay = it },
        clockMillis = clockMillis,
        biometricController = biometricController,
        biometricAuthenticator = biometricAuthenticator,
        isAppBackgrounded = isAppBackgrounded,
        legalRepository = activeLegalRepository,
        navigator = navigator,
        myExamsExtraRoutes = myExamsExtraRoutes,
        inboundLinkRouter = activeLinkRouter,
        pushRuntime = activePushRuntime,
        pushPermissionRequester = pushPermissionRequester,
        externalBrowserOpener = externalBrowserOpener,
        appUpdateController = activeAppUpdateController,
        storeLauncher = activeStoreLauncher,
        resumableAttemptsGateway = resumableAttemptsGateway,
    )
}

@Composable
internal fun AppSessionContent(
    sessionState: SessionState,
    sessionManager: SessionManager,
    recoveryGateway: RecoveryGateway,
    preferences: AppPreferences,
    brandPalette: BrandPalette,
    onSelectLocale: (AppLocale) -> Unit,
    onSelectThemeMode: (ThemeMode) -> Unit,
    navController: NavHostController?,
    startDestination: String?,
    accountContent: (@Composable (isTwoPaneWidth: Boolean) -> Unit)?,
    extraDestinations: NavGraphBuilder.() -> Unit,
    onForgotPasswordClick: (() -> Unit)?,
    onRegisterClick: (() -> Unit)?,
    lockedContent: (@Composable () -> Unit)?,
    activeResetOverlay: ActiveResetOverlay?,
    onDismissResetOverlay: () -> Unit,
    onMarkResetLinkInvalid: () -> Unit,
    openForgotPasswordOverlay: Boolean,
    onOpenForgotPasswordOverlay: (Boolean) -> Unit,
    clockMillis: () -> Long,
    profileGateway: ProfileGateway? = null,
    accountDeletionGateway: AccountDeletionGateway? = null,
    profileStoreOverride: AccountProfileStore? = null,
    imageLoader: ImageLoader? = null,
    apiBaseUrl: String = AppEnvironment.apiBaseUrl,
    clock: Clock = Clock.systemUTC(),
    cameraAccess: CameraAccess? = null,
    avatarPreparer: AvatarImagePreparer? = null,
    onAnnounceCooldown: ((String) -> Unit)? = null,
    sessionCleanup: SessionCleanup? = null,
    isOnlineProvider: () -> Boolean = { true },
    biometricController: BiometricController? = null,
    biometricAuthenticator: BiometricAuthenticator? = null,
    isAppBackgrounded: Boolean = false,
    legalRepository: LegalRepository? = null,
    navigator: AppNavigator? = null,
    myExamsExtraRoutes: NavGraphBuilder.() -> Unit = {},
    inboundLinkRouter: InboundLinkRouter? = null,
    pushRuntime: PushRuntime? = null,
    pushPermissionRequester: (((Boolean) -> Unit) -> Unit)? = null,
    externalBrowserOpener: ExternalBrowserOpener? = null,
    appUpdateController: AppUpdateController? = null,
    storeLauncher: StoreLauncher? = null,
    resumableAttemptsGateway: ResumableAttemptsGateway? = null,
) {
    val context = LocalContext.current
    val latestSelectLocale by rememberUpdatedState(onSelectLocale)
    val latestForgotPasswordClick by rememberUpdatedState(onForgotPasswordClick)
    val latestRegisterClick by rememberUpdatedState(onRegisterClick)
    val coroutineScope = rememberCoroutineScope()
    val tapFetchJobRef = remember(sessionManager) { AtomicReference<Job?>(null) }
    var isRetryingOffline by remember { mutableStateOf(false) }
    var pendingSignedOutRoute by remember { mutableStateOf<String?>(null) }

    val sessionGeneration by sessionManager.sessionGeneration.collectAsStateWithLifecycle()

    LaunchedEffect(sessionGeneration, sessionState is SessionState.Active) {
        if (sessionState !is SessionState.Active) {
            tapFetchJobRef.getAndSet(null)?.cancel()
        }
    }
    DisposableEffect(sessionManager) {
        onDispose {
            tapFetchJobRef.getAndSet(null)?.cancel()
        }
    }
    val biometricState by (biometricController?.state
        ?: remember { MutableStateFlow<BiometricState>(BiometricState.Unavailable(BiometricUnavailableReason.NO_HARDWARE)) })
        .collectAsStateWithLifecycle()
    val shouldPromptEnable by (biometricController?.shouldPromptEnable
        ?: remember { MutableStateFlow(false) })
        .collectAsStateWithLifecycle()
    val shouldShowPushPrime by (pushRuntime?.permissionController?.shouldShowPrimePrompt
        ?: remember { MutableStateFlow(false) })
        .collectAsStateWithLifecycle()
    val rawUpdateState by (appUpdateController?.state
        ?: remember { MutableStateFlow<UpdateState>(UpdateState.None) })
        .collectAsStateWithLifecycle()
    val visibleUpdateState by (appUpdateController?.visibleState
        ?: remember { MutableStateFlow<UpdateState>(UpdateState.None) })
        .collectAsStateWithLifecycle()
    val rootActivity = remember(context) { context.findComponentActivityOrNull() }
    var isResumeFlowOpen by rememberSaveable { mutableStateOf(false) }
    var activeResumeAttemptId by rememberSaveable { mutableStateOf<String?>(null) }
    var activeResumeAttemptUsername by rememberSaveable { mutableStateOf<String?>(null) }
    var shellInAttemptRoute by rememberSaveable(sessionGeneration) { mutableStateOf(false) }
    var tapErrorNotificationId by remember(sessionGeneration) { mutableStateOf<UUID?>(null) }
    val currentSessionUsername = when (sessionState) {
        is SessionState.Active -> sessionState.username
        is SessionState.Locked -> sessionState.username
        else -> null
    }
    val resumeAttemptMatchesUser = activeResumeAttemptId != null &&
        (sessionState is SessionState.Active || sessionState is SessionState.Locked) &&
        (activeResumeAttemptUsername == null ||
            currentSessionUsername == null ||
            activeResumeAttemptUsername == currentSessionUsername)
    val effectiveResumeAttemptId = if (isResumeFlowOpen && resumeAttemptMatchesUser) {
        activeResumeAttemptId
    } else {
        null
    }
    val inMainShellAttempt = shellInAttemptRoute &&
        (sessionState is SessionState.Active || sessionState is SessionState.Locked)
    val inResumeAttempt = effectiveResumeAttemptId != null
    val isInAttemptScreen = inMainShellAttempt || inResumeAttempt
    val showRequiredUpdateFlow = visibleUpdateState == UpdateState.Required ||
        inResumeAttempt ||
        (isResumeFlowOpen && rawUpdateState == UpdateState.Required)
    val resolvedStoreLauncher = remember(storeLauncher, context) {
        storeLauncher ?: AndroidStoreLauncher(context)
    }

    LaunchedEffect(showRequiredUpdateFlow) {
        if (!showRequiredUpdateFlow) {
            isResumeFlowOpen = false
            activeResumeAttemptId = null
            activeResumeAttemptUsername = null
        }
    }

    val hasBlockingPromptForRecommended = (sessionState is SessionState.Active &&
        ((shouldPromptEnable && biometricController != null) ||
            (shouldShowPushPrime && pushRuntime != null) ||
            tapErrorNotificationId != null)) ||
        activeResetOverlay != null ||
        openForgotPasswordOverlay ||
        sessionState is SessionState.Locked ||
        sessionState is SessionState.MustChangePassword

    SideEffect {
        inboundLinkRouter?.setUpdateRequiredBlocking(showRequiredUpdateFlow)
        appUpdateController?.setInAttemptScreen(isInAttemptScreen)
        appUpdateController?.setBlockingPromptActive(hasBlockingPromptForRecommended)
    }
    val activeRealtimeHub = AppSessionContainer.currentRealtimeHubOrNull()
    LaunchedEffect(activeRealtimeHub, visibleUpdateState) {
        if (visibleUpdateState == UpdateState.Required) {
            activeRealtimeHub?.onBackground()
        }
    }
    DisposableEffect(inboundLinkRouter, appUpdateController, rootActivity) {
        onDispose {
            inboundLinkRouter?.setUpdateRequiredBlocking(false)
            if (rootActivity?.isChangingConfigurations != true) {
                appUpdateController?.setInAttemptScreen(false)
            }
        }
    }
    val accountNotificationRowState by (pushRuntime?.permissionController?.accountRowState
        ?: remember { MutableStateFlow(AccountNotificationRowState.Unavailable) })
        .collectAsStateWithLifecycle()

    val hasActivityResultRegistry = LocalActivityResultRegistryOwner.current != null
    val osPermissionLauncher = if (pushPermissionRequester == null && hasActivityResultRegistry) {
        rememberLauncherForActivityResult(
            contract = ActivityResultContracts.RequestPermission(),
        ) { granted ->
            coroutineScope.launch {
                pushRuntime?.onOsPermissionResult(granted)
            }
        }
    } else {
        null
    }
    val triggerOsNotificationPermission: () -> Unit = {
        if (pushPermissionRequester != null) {
            pushPermissionRequester { granted ->
                coroutineScope.launch {
                    pushRuntime?.onOsPermissionResult(granted)
                }
            }
        } else {
            osPermissionLauncher?.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    LaunchedEffect(pushRuntime, sessionState, sessionGeneration) {
        if (sessionState is SessionState.Active) {
            pushRuntime?.onSessionActivated()
        }
    }

    DisposableEffect(inboundLinkRouter, pushRuntime) {
        if (inboundLinkRouter == null || pushRuntime == null) {
            onDispose {}
        } else {
            val registration = inboundLinkRouter.onForeground {
                coroutineScope.launch {
                    pushRuntime.onColdStartOrForeground()
                }
            }
            onDispose {
                registration.close()
            }
        }
    }

    val shellSaveableStateHolder = rememberSaveableStateHolder()
    var savedShellNavState by rememberSaveable(sessionGeneration) { mutableStateOf<Bundle?>(null) }
    val ownedProfileStore = remember(profileStoreOverride, profileGateway, sessionManager, sessionGeneration, sessionCleanup) {
        if (profileStoreOverride == null && profileGateway != null) {
            AccountProfileStore(
                gateway = profileGateway,
                isOnlineProvider = isOnlineProvider,
                sessionCleanup = sessionCleanup,
            )
        } else {
            null
        }
    }
    DisposableEffect(ownedProfileStore) {
        onDispose {
            ownedProfileStore?.close()
        }
    }
    val activeProfileStore = profileStoreOverride ?: ownedProfileStore
    val profileLoadState by (activeProfileStore?.state
        ?: remember { MutableStateFlow<LoadState<UserProfile>>(LoadState.Loading) })
        .collectAsStateWithLifecycle()
    val activeImageLoader = remember(imageLoader, context) {
        imageLoader ?: SingletonImageLoader.get(context)
    }
    val profileDraftStore = rememberSessionProfileDraftStore(sessionGeneration)
    var selectedAccountPane by rememberSaveable(sessionGeneration) {
        mutableStateOf(AccountDetailPane.PROFILE)
    }
    var showSinglePaneChangePassword by rememberSaveable(sessionGeneration) {
        mutableStateOf(false)
    }

    val isSignedOut = sessionState is SessionState.SignedOut
    var lastSeenSessionGeneration by remember(sessionManager) { mutableLongStateOf(sessionGeneration) }
    LaunchedEffect(isSignedOut, sessionGeneration) {
        val prevGeneration = lastSeenSessionGeneration
        val generationChanged = sessionGeneration != prevGeneration
        lastSeenSessionGeneration = sessionGeneration
        if (isSignedOut || generationChanged) {
            shellInAttemptRoute = false
            activeResumeAttemptId = null
            activeResumeAttemptUsername = null
            appUpdateController?.setInAttemptScreen(false)
            shellSaveableStateHolder.removeState("shell_$prevGeneration")
            ChangePasswordDraftViewModel.clearAllActiveDrafts()
            ProfileDraftViewModel.clearAllActiveDrafts()
            profileDraftStore.clear()
            savedShellNavState = null
            activeProfileStore?.wipe()
            activeImageLoader.memoryCache?.clear()
        }
    }

    var previousSessionState by remember { mutableStateOf(sessionState) }
    LaunchedEffect(sessionState) {
        if (previousSessionState is SessionState.MustChangePassword && sessionState is SessionState.Active) {
            biometricController?.onForcedPasswordChangeCompleted()
        }
        previousSessionState = sessionState
    }

    if (showRequiredUpdateFlow) {
        Box(modifier = Modifier.fillMaxSize()) {
            Thi360Theme(
                preferences = preferences,
                brandPalette = brandPalette,
            ) {
                if (isResumeFlowOpen) {
                    ResumeFlowHost(
                        sessionState = sessionState,
                        sessionGeneration = sessionGeneration,
                        sessionManager = sessionManager,
                        recoveryGateway = recoveryGateway,
                        onSelectLocale = { latestSelectLocale(it) },
                        onExitToRequired = {
                            activeResumeAttemptId = null
                            activeResumeAttemptUsername = null
                            isResumeFlowOpen = false
                            appUpdateController?.setInAttemptScreen(inMainShellAttempt)
                        },
                        biometricController = biometricController,
                        biometricAuthenticator = biometricAuthenticator,
                        clockMillis = clockMillis,
                        lockedContent = lockedContent,
                        resumableAttemptsGateway = resumableAttemptsGateway,
                        initialAttemptId = effectiveResumeAttemptId,
                        onActiveAttemptChanged = { attemptId ->
                            activeResumeAttemptId = attemptId
                            activeResumeAttemptUsername = if (attemptId != null) currentSessionUsername else null
                            appUpdateController?.setInAttemptScreen(inMainShellAttempt || attemptId != null)
                        },
                    )
                } else {
                    UpdateRequiredScreen(
                        onUpdateClick = { resolvedStoreLauncher.openStore() },
                        onResumeClick = { isResumeFlowOpen = true },
                    )
                }
            }
            if (isAppBackgrounded && biometricState is BiometricState.On) {
                RecentsPrivacyShieldOverlay(preferences = preferences, brandPalette = brandPalette)
            }
        }
        return
    }

    if (activeResetOverlay != null) {
        Thi360Theme(
            preferences = preferences,
            brandPalette = brandPalette,
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Thi360Theme.colors.bgPage)
                    .windowInsetsPadding(WindowInsets.safeDrawing),
            ) {
                when (activeResetOverlay) {
                    is ActiveResetOverlay.Valid -> {
                        NewPasswordScreen(
                            mode = NewPasswordMode.FromLink(activeResetOverlay.link.token),
                            recoveryGateway = recoveryGateway,
                            sessionManager = sessionManager,
                            onBack = onDismissResetOverlay,
                            onResetCompleted = onDismissResetOverlay,
                            onResetTokenInvalid = onMarkResetLinkInvalid,
                        )
                    }

                    ActiveResetOverlay.InvalidLink -> {
                        InvalidResetLinkScreen(
                            onRequestNewLink = {
                                onDismissResetOverlay()
                                if (sessionState is SessionState.SignedOut) {
                                    pendingSignedOutRoute = RecoveryRoutes.FORGOT_PASSWORD
                                } else {
                                    onOpenForgotPasswordOverlay(true)
                                }
                            },
                            onBackToLogin = onDismissResetOverlay,
                        )
                    }
                }
            }
        }
        return
    }

    if (openForgotPasswordOverlay) {
        Thi360Theme(
            preferences = preferences,
            brandPalette = brandPalette,
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Thi360Theme.colors.bgPage)
                    .windowInsetsPadding(WindowInsets.safeDrawing),
            ) {
                ForgotPasswordScreen(
                    recoveryGateway = recoveryGateway,
                    onBackToLogin = { onOpenForgotPasswordOverlay(false) },
                    clockMillis = clockMillis,
                )
            }
        }
        return
    }

    if (sessionState is SessionState.SignedOut) {
        val authNavController = rememberNavController()
        val authNavigator = remember(authNavController) {
            AppNavigator(navController = authNavController, authLegalOnly = true)
        }
        val initialAuthRoute = remember(sessionManager) {
            routeForSignedOut(sessionState.reason)
        }
        var appliedReason by remember(sessionManager) { mutableStateOf(sessionState.reason) }
        val latestSignedOutState = rememberUpdatedState(sessionState)

        LaunchedEffect(sessionState.reason, authNavController) {
            if (sessionState.reason != appliedReason) {
                appliedReason = sessionState.reason
                val targetRoute = routeForSignedOut(sessionState.reason)
                if (authNavController.currentDestination?.route != targetRoute) {
                    authNavController.navigate(targetRoute) {
                        popUpTo(0) { inclusive = true }
                        launchSingleTop = true
                    }
                }
            }
        }

        LaunchedEffect(pendingSignedOutRoute, authNavController) {
            val pending = pendingSignedOutRoute ?: return@LaunchedEffect
            pendingSignedOutRoute = null
            if (authNavController.currentDestination?.route != pending) {
                authNavController.navigate(pending) {
                    launchSingleTop = true
                }
            }
        }

        Thi360Theme(
            preferences = preferences,
            brandPalette = brandPalette,
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Thi360Theme.colors.bgPage)
                    .windowInsetsPadding(WindowInsets.safeDrawing),
            ) {
                val reducedMotion = Thi360Theme.reducedMotion
                NavHost(
                    navController = authNavController,
                    startDestination = initialAuthRoute,
                    enterTransition = { Thi360Motion.screenEnterTransition(reducedMotion) },
                    exitTransition = { Thi360Motion.screenExitTransition(reducedMotion) },
                    popEnterTransition = { Thi360Motion.screenPopEnterTransition(reducedMotion) },
                    popExitTransition = { Thi360Motion.screenPopExitTransition(reducedMotion) },
                    modifier = Modifier.fillMaxSize(),
                ) {
                    composable(LoginRoutes.LOGIN) {
                        LoginScreen(
                            sessionManager = sessionManager,
                            signOutReason = latestSignedOutState.value.reason,
                            onSelectLocale = { latestSelectLocale(it) },
                            onForgotPasswordClick = {
                                val custom = latestForgotPasswordClick
                                if (custom != null) {
                                    custom()
                                } else {
                                    authNavController.navigate(RecoveryRoutes.FORGOT_PASSWORD) {
                                        launchSingleTop = true
                                    }
                                }
                            },
                            onRegisterClick = {
                                val custom = latestRegisterClick
                                if (custom != null) {
                                    custom()
                                } else {
                                    authNavController.navigate(RecoveryRoutes.REGISTER) {
                                        launchSingleTop = true
                                    }
                                }
                            },
                            onLoginAuthenticated = { mustChangePassword ->
                                coroutineScope.launch {
                                    biometricController?.onPasswordLoginCompleted(mustChangePassword)
                                }
                            },
                        )
                    }
                    composable(LoginRoutes.ROLE_NOTICE) {
                        val studentOnly = latestSignedOutState.value.reason as? SignOutReason.StudentOnly
                        RoleNoticeScreen(
                            username = studentOnly?.username.orEmpty(),
                            onSwitchAccount = { sessionManager.acknowledgeRoleNotice() },
                            onSelectLocale = { latestSelectLocale(it) },
                        )
                    }
                    composable(RecoveryRoutes.REGISTER) {
                        RegistrationFlowScreen(
                            recoveryGateway = recoveryGateway,
                            sessionManager = sessionManager,
                            onBackToLogin = {
                                authNavController.popBackStack(LoginRoutes.LOGIN, inclusive = false)
                            },
                            clockMillis = clockMillis,
                            onOpenLegal = { id -> authNavigator.openLegal(id) },
                            legalRepository = legalRepository,
                        )
                    }
                    composable(RecoveryRoutes.FORGOT_PASSWORD) {
                        ForgotPasswordScreen(
                            recoveryGateway = recoveryGateway,
                            onBackToLogin = {
                                authNavController.popBackStack(LoginRoutes.LOGIN, inclusive = false)
                            },
                            clockMillis = clockMillis,
                        )
                    }
                    authLegalGraph(
                        onBack = { authNavController.popBackStack() },
                        legalRepository = legalRepository,
                    )
                    extraDestinations()
                }
                if (visibleUpdateState is UpdateState.Recommended) {
                    UpdateRecommendedDialog(
                        onUpdateClick = { resolvedStoreLauncher.openStore() },
                        onLaterClick = {
                            coroutineScope.launch {
                                appUpdateController?.dismissRecommended()
                            }
                        },
                    )
                }
            }
        }
        return
    }

    if (sessionState is SessionState.MustChangePassword) {
        val isOffline = sessionState.isOffline
        Box(modifier = Modifier.fillMaxSize()) {
            Column(modifier = Modifier.fillMaxSize()) {
                if (isOffline) {
                    OfflineBannerSlot(
                        preferences = preferences,
                        brandPalette = brandPalette,
                        isRetrying = isRetryingOffline,
                        onRetry = {
                            if (!isRetryingOffline) {
                                isRetryingOffline = true
                                coroutineScope.launch {
                                    try {
                                        sessionManager.retryConnection()
                                    } finally {
                                        isRetryingOffline = false
                                    }
                                }
                            }
                        },
                    )
                }
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .consumeWindowInsets(
                            if (isOffline) WindowInsets.statusBars else WindowInsets(0, 0, 0, 0),
                        ),
                ) {
                    Thi360Theme(
                        preferences = preferences,
                        brandPalette = brandPalette,
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(Thi360Theme.colors.bgPage)
                                .windowInsetsPadding(WindowInsets.safeDrawing),
                        ) {
                            NewPasswordScreen(
                                mode = NewPasswordMode.Forced(username = sessionState.username),
                                recoveryGateway = recoveryGateway,
                                sessionManager = sessionManager,
                            )
                        }
                    }
                }
            }
            if (isAppBackgrounded && biometricState is BiometricState.On) {
                RecentsPrivacyShieldOverlay(preferences = preferences, brandPalette = brandPalette)
            }
        }
        return
    }

    if (sessionState is SessionState.Locked) {
        val loadedProfile = (profileLoadState as? LoadState.Loaded)?.value
        Thi360Theme(
            preferences = preferences,
            brandPalette = brandPalette,
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Thi360Theme.colors.bgPage)
                    .windowInsetsPadding(WindowInsets.safeDrawing)
                    .testTag("session_locked_host"),
            ) {
                if (lockedContent != null) {
                    lockedContent()
                } else {
                    LockHost(
                        username = loadedProfile?.username ?: sessionState.username,
                        displayName = loadedProfile?.fullName,
                        sessionManager = sessionManager,
                        biometricController = biometricController,
                        biometricAuthenticator = biometricAuthenticator,
                        recoveryGateway = recoveryGateway,
                        onSelectLocale = { latestSelectLocale(it) },
                        onPasswordFallbackAuthenticated = { mustChangePassword ->
                            coroutineScope.launch {
                                biometricController?.onPasswordLoginCompleted(mustChangePassword)
                            }
                        },
                        clockMillis = clockMillis,
                    )
                }
            }
        }
        return
    }

    val activeState = sessionState as SessionState.Active
    if (shouldPromptEnable && biometricController != null) {
        Thi360Theme(
            preferences = preferences,
            brandPalette = brandPalette,
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Thi360Theme.colors.bgPage)
                    .windowInsetsPadding(WindowInsets.safeDrawing),
            ) {
                BiometricEnablePromptScreen(
                    biometricController = biometricController,
                    biometricAuthenticator = biometricAuthenticator,
                    sessionManager = sessionManager,
                )
            }
        }
        return
    }

    if (shouldShowPushPrime && pushRuntime != null) {
        Thi360Theme(
            preferences = preferences,
            brandPalette = brandPalette,
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Thi360Theme.colors.bgPage)
                    .windowInsetsPadding(WindowInsets.safeDrawing),
            ) {
                PushPrimeScreen(
                    onEnableClick = {
                        pushRuntime.permissionController.onPrimeEnableClicked(triggerOsNotificationPermission)
                    },
                    onLaterClick = {
                        pushRuntime.permissionController.onPrimeLaterClicked()
                    },
                )
            }
        }
        return
    }

    key(sessionGeneration) {
        shellSaveableStateHolder.SaveableStateProvider("shell_$sessionGeneration") {
        val shellGraphVersion = LocalShellGraphVersion.current
        val shellNavController = navController ?: rememberShellNavController()
        if (navController == null) {
            val bundleToRestore = savedShellNavState
            if (bundleToRestore != null) {
                remember(shellNavController, bundleToRestore) {
                    shellNavController.restoreShellState(bundleToRestore, shellGraphVersion)
                    savedShellNavState = null
                    true
                }
            }
        }
        DisposableEffect(shellNavController, appUpdateController) {
            var previousRoute = shellNavController.currentDestination?.route
            if (previousRoute != null) {
                val initialInAttempt = previousRoute == AppRoute.ATTEMPT_PATTERN
                shellInAttemptRoute = initialInAttempt
                appUpdateController?.setInAttemptScreen(initialInAttempt || inResumeAttempt)
            }
            val profileRoute = AppRoute.tabRoute(Destination.Account, AppRoute.PROFILE_PATH)
            val verifyEmailRoute = AppRoute.tabRoute(Destination.Account, AppRoute.PROFILE_VERIFY_EMAIL_PATH)
            val accountRootRoute = AppRoute.rootRouteFor(Destination.Account)
            val draftCleanupListener = androidx.navigation.NavController.OnDestinationChangedListener { _, destination, _ ->
                val nextRoute = destination.route
                val nextInAttempt = nextRoute == AppRoute.ATTEMPT_PATTERN
                shellInAttemptRoute = nextInAttempt
                appUpdateController?.setInAttemptScreen(nextInAttempt || inResumeAttempt)
                val inProfileFlow = nextRoute == accountRootRoute ||
                    nextRoute == profileRoute ||
                    nextRoute == verifyEmailRoute
                if (!inProfileFlow) {
                    profileDraftStore.clear()
                } else if (previousRoute == profileRoute && nextRoute == accountRootRoute) {
                    if (!profileDraftStore.consumePreserveNextExit()) {
                        profileDraftStore.clear()
                    }
                }
                previousRoute = nextRoute
            }
            shellNavController.addOnDestinationChangedListener(draftCleanupListener)
            onDispose {
                shellNavController.removeOnDestinationChangedListener(draftCleanupListener)
                val nextState = sessionManager.state.value
                val sameGeneration = sessionManager.sessionGeneration.value == sessionGeneration
                if (navController != null) {
                    if (nextState is SessionState.SignedOut || !sameGeneration) {
                        Destination.entries.forEach { destination ->
                            shellNavController.clearBackStack(destination.route)
                        }
                        runCatching {
                            shellNavController.popBackStack(
                                destinationId = shellNavController.graph.id,
                                inclusive = true,
                            )
                        }
                    }
                } else if (nextState !is SessionState.SignedOut && sameGeneration) {
                    savedShellNavState = shellNavController.saveShellState(shellGraphVersion)
                }
            }
        }

        val resolvedProfileDependencies = remember(
            activeProfileStore,
            profileGateway,
            accountDeletionGateway,
            sessionManager,
            activeImageLoader,
            apiBaseUrl,
            clock,
            cameraAccess,
            avatarPreparer,
            profileDraftStore,
            onAnnounceCooldown,
        ) {
            if (activeProfileStore != null && profileGateway != null && accountDeletionGateway != null) {
                ProfileDependencies(
                    profileStore = activeProfileStore,
                    profileGateway = profileGateway,
                    accountDeletionGateway = accountDeletionGateway,
                    sessionManager = sessionManager,
                    imageLoader = activeImageLoader,
                    apiBaseUrl = apiBaseUrl,
                    clock = clock,
                    cameraAccess = cameraAccess,
                    avatarPreparer = avatarPreparer,
                    draftStore = profileDraftStore,
                    onAnnounceCooldown = onAnnounceCooldown,
                    onSelectAccountPane = { selectedAccountPane = it },
                )
            } else {
                null
            }
        }

        val resolvedAccountContent: (@Composable (Boolean) -> Unit)? = accountContent ?: activeProfileStore?.let { store ->
            { isTwoPaneWidth ->
                AccountScreen(
                    isTwoPaneWidth = isTwoPaneWidth,
                    usernameFallback = activeState.username,
                    preferences = preferences,
                    onSelectLocale = onSelectLocale,
                    onSelectThemeMode = onSelectThemeMode,
                    sessionManager = sessionManager,
                    profileStore = store,
                    recoveryGateway = recoveryGateway,
                    biometricController = biometricController,
                    biometricAuthenticator = biometricAuthenticator,
                    selectedPane = selectedAccountPane,
                    onSelectPane = { selectedAccountPane = it },
                    showSinglePaneChangePassword = showSinglePaneChangePassword,
                    onShowSinglePaneChangePassword = { showSinglePaneChangePassword = it },
                    legalRepository = legalRepository,
                    notificationRowState = accountNotificationRowState,
                    onNotificationsRowClick = {
                        pushRuntime?.permissionController?.onAccountRowClicked(triggerOsNotificationPermission)
                    },
                )
            }
        }

        val isOffline = activeState.isOffline
        val activeShellNavigator = remember(shellNavController, navigator) {
            navigator ?: AppNavigator(shellNavController)
        }
        val app = remember(context) { context.applicationContext as? Thi360Application }
        val notificationsOverride = LocalNotificationsViewModelOverride.current
        val pendingNotificationTap by (inboundLinkRouter?.pendingNotificationTap
            ?: remember { MutableStateFlow(null) })
            .collectAsStateWithLifecycle()

        val startTapFetch: (UUID) -> Unit = { targetId ->
            val capturedGeneration = sessionGeneration
            tapErrorNotificationId = null
            val job = coroutineScope.launch {
                if (sessionManager.sessionGeneration.value != capturedGeneration ||
                    sessionManager.state.value !is SessionState.Active
                ) {
                    return@launch
                }

                val stack = AppSessionContainer.get(context)
                val memory = NotificationSessionMemory.forSession(
                    sessionStack = stack,
                    connectivityMonitor = app?.connectivityMonitor ?: MutableConnectivityMonitor(initialOnline = true),
                    sessionCleanup = sessionCleanup,
                )
                val vm = notificationsOverride ?: memory.viewModel
                val result = memory.repository.getById(targetId)

                if (sessionManager.sessionGeneration.value != capturedGeneration ||
                    sessionManager.state.value !is SessionState.Active
                ) {
                    return@launch
                }

                when (result) {
                    is ApiResult.Success -> {
                        tapErrorNotificationId = null
                        val item = result.data
                        vm.markRead(item)
                        when (item) {
                            is NotificationItem.System -> activeShellNavigator.openResult(item.attemptId.toString())
                            is NotificationItem.Announcement -> {
                                memory.cacheAnnouncement(item)
                                activeShellNavigator.openAnnouncementDetail(item.id.toString())
                            }
                            is NotificationItem.Unknown -> activeShellNavigator.openNotifications()
                        }
                    }

                    is ApiResult.HttpFailure -> {
                        if (result.statusCode == 404) {
                            tapErrorNotificationId = null
                            memory.triggerUnavailableBanner()
                            activeShellNavigator.openNotifications()
                        } else {
                            tapErrorNotificationId = targetId
                        }
                    }

                    is ApiResult.NetworkFailure -> {
                        tapErrorNotificationId = targetId
                    }
                }
            }
            tapFetchJobRef.getAndSet(job)?.cancel()
        }

        LaunchedEffect(pushRuntime, sessionGeneration, notificationsOverride) {
            val runtime = pushRuntime ?: return@LaunchedEffect
            runtime.foregroundPushEvents.collect {
                val vm = notificationsOverride ?: NotificationSessionMemory.forSession(
                    sessionStack = AppSessionContainer.get(context),
                    connectivityMonitor = app?.connectivityMonitor ?: MutableConnectivityMonitor(initialOnline = true),
                    sessionCleanup = sessionCleanup,
                ).viewModel
                vm.refreshUnreadCount()
            }
        }

        LaunchedEffect(pendingNotificationTap, sessionGeneration) {
            if (sessionManager.sessionGeneration.value != sessionGeneration) return@LaunchedEffect
            val tap = pendingNotificationTap ?: return@LaunchedEffect
            val router = inboundLinkRouter ?: return@LaunchedEffect
            if (!router.consumePendingNotificationTap(tap.notificationId)) return@LaunchedEffect
            startTapFetch(tap.notificationId)
        }

        CompositionLocalProvider(
            LocalProfileDependencies provides resolvedProfileDependencies,
            LocalExternalBrowserOpenerOverride provides (externalBrowserOpener ?: LocalExternalBrowserOpenerOverride.current),
        ) {
            Box(modifier = Modifier.fillMaxSize()) {
                Column(modifier = Modifier.fillMaxSize()) {
                    if (isOffline) {
                        OfflineBannerSlot(
                            preferences = preferences,
                            brandPalette = brandPalette,
                            isRetrying = isRetryingOffline,
                            onRetry = {
                                if (!isRetryingOffline) {
                                    isRetryingOffline = true
                                    coroutineScope.launch {
                                        try {
                                            sessionManager.retryConnection()
                                        } finally {
                                            isRetryingOffline = false
                                        }
                                    }
                                }
                            },
                        )
                    }
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .consumeWindowInsets(
                                if (isOffline) WindowInsets.statusBars else WindowInsets(0, 0, 0, 0),
                            ),
                    ) {
                        Thi360App(
                            preferences = preferences,
                            brandPalette = brandPalette,
                            onSelectLocale = onSelectLocale,
                            onSelectThemeMode = onSelectThemeMode,
                            navController = shellNavController,
                            startDestination = startDestination ?: Destination.MyExams.route,
                            accountContent = resolvedAccountContent,
                            extraDestinations = extraDestinations,
                            myExamsExtraRoutes = myExamsExtraRoutes,
                            navigator = activeShellNavigator,
                            legalRepository = legalRepository,
                        )
                    }
                }

                tapErrorNotificationId?.let { failedId ->
                    Thi360Theme(
                        preferences = preferences,
                        brandPalette = brandPalette,
                    ) {
                        PushTapErrorDialog(
                            onRetry = {
                                startTapFetch(failedId)
                            },
                            onDismiss = {
                                tapErrorNotificationId = null
                            },
                        )
                    }
                }

                if (visibleUpdateState is UpdateState.Recommended && tapErrorNotificationId == null) {
                    Thi360Theme(
                        preferences = preferences,
                        brandPalette = brandPalette,
                    ) {
                        UpdateRecommendedDialog(
                            onUpdateClick = { resolvedStoreLauncher.openStore() },
                            onLaterClick = {
                                coroutineScope.launch {
                                    appUpdateController?.dismissRecommended()
                                }
                            },
                        )
                    }
                }

                if (isAppBackgrounded && biometricState is BiometricState.On) {
                    RecentsPrivacyShieldOverlay(preferences = preferences, brandPalette = brandPalette)
                }
            }
        }
        }
    }
}

@Composable
private fun PushTapErrorDialog(
    onRetry: () -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = Thi360Theme.colors
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = colors.bgSurface,
        modifier = Modifier.testTag(PushTestTags.TAP_ERROR_DIALOG),
        title = {
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = LoginIcons.AlertCircle,
                    contentDescription = null,
                    tint = colors.dangerText,
                    modifier = Modifier.size(20.dp),
                )
                Text(
                    text = stringResource(R.string.push_tap_error_title),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.text,
                )
            }
        },
        text = {
            Text(
                text = stringResource(R.string.push_tap_error_description),
                style = MaterialTheme.typography.bodyMedium,
                color = colors.textSecondary,
            )
        },
        confirmButton = {
            Thi360OutlinedButton(
                onClick = onRetry,
                shape = RoundedCornerShape(24.dp),
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag(PushTestTags.TAP_ERROR_RETRY_BUTTON),
            ) {
                Text(text = stringResource(R.string.push_tap_error_retry))
            }
        },
        dismissButton = {
            Thi360TextButton(
                onClick = onDismiss,
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag(PushTestTags.TAP_ERROR_CLOSE_BUTTON),
            ) {
                Text(
                    text = stringResource(R.string.push_tap_error_close),
                    color = colors.textSecondary,
                )
            }
        },
    )
}

@Composable
private fun RecentsPrivacyShieldOverlay(
    preferences: AppPreferences,
    brandPalette: BrandPalette,
) {
    Thi360Theme(
        preferences = preferences,
        brandPalette = brandPalette,
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Thi360Theme.colors.bgPage)
                .testTag(LockTestTags.RECENTS_PRIVACY_SHIELD),
            contentAlignment = Alignment.Center,
        ) {
            BrandMark(markSize = 56.dp)
        }
    }
}

@Composable
private fun OfflineBannerSlot(
    preferences: AppPreferences,
    brandPalette: BrandPalette,
    isRetrying: Boolean,
    onRetry: () -> Unit,
) {
    Thi360Theme(
        preferences = preferences,
        brandPalette = brandPalette,
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .background(Thi360Theme.colors.bgPage)
                .windowInsetsPadding(WindowInsets.statusBars)
                .padding(horizontal = 16.dp, vertical = 8.dp),
        ) {
            OfflineSessionBanner(
                isRetrying = isRetrying,
                onRetry = onRetry,
            )
        }
    }
}

private fun routeForSignedOut(reason: SignOutReason): String = when (reason) {
    is SignOutReason.StudentOnly -> LoginRoutes.ROLE_NOTICE
    SignOutReason.None,
    SignOutReason.Expired,
    SignOutReason.PasswordReset,
    SignOutReason.AccountDeleted,
    -> LoginRoutes.LOGIN
}

@Composable
fun AppNavHost(
    navController: NavHostController,
    navLayout: NavLayout,
    isTwoPaneWidth: Boolean,
    preferences: AppPreferences,
    onSelectLocale: (AppLocale) -> Unit,
    onSelectThemeMode: (ThemeMode) -> Unit,
    modifier: Modifier = Modifier,
    startDestination: String = Destination.MyExams.route,
    accountContent: (@Composable (isTwoPaneWidth: Boolean) -> Unit)? = null,
    extraDestinations: NavGraphBuilder.() -> Unit = {},
    myExamsExtraRoutes: NavGraphBuilder.() -> Unit = {},
    navigator: AppNavigator = remember(navController) { AppNavigator(navController) },
    legalRepository: LegalRepository? = null,
) {
    val showCompactBrandHeader = navLayout == NavLayout.BottomBar
    val reducedMotion = Thi360Theme.reducedMotion

    NavHost(
        navController = navController,
        startDestination = startDestination,
        enterTransition = {
            val isCrossTab = initialState.destination.shellDestination() != targetState.destination.shellDestination()
            val involvesAttempt = initialState.destination.shellDestination() == null ||
                targetState.destination.shellDestination() == null
            if (isCrossTab || involvesAttempt) {
                Thi360Motion.calmFadeEnter()
            } else {
                Thi360Motion.screenEnterTransition(reducedMotion)
            }
        },
        exitTransition = {
            val isCrossTab = initialState.destination.shellDestination() != targetState.destination.shellDestination()
            val involvesAttempt = initialState.destination.shellDestination() == null ||
                targetState.destination.shellDestination() == null
            if (isCrossTab || involvesAttempt) {
                Thi360Motion.calmFadeExit()
            } else {
                Thi360Motion.screenExitTransition(reducedMotion)
            }
        },
        popEnterTransition = {
            val isCrossTab = initialState.destination.shellDestination() != targetState.destination.shellDestination()
            val involvesAttempt = initialState.destination.shellDestination() == null ||
                targetState.destination.shellDestination() == null
            if (isCrossTab || involvesAttempt) {
                Thi360Motion.calmFadeEnter()
            } else {
                Thi360Motion.screenPopEnterTransition(reducedMotion)
            }
        },
        popExitTransition = {
            val isCrossTab = initialState.destination.shellDestination() != targetState.destination.shellDestination()
            val involvesAttempt = initialState.destination.shellDestination() == null ||
                targetState.destination.shellDestination() == null
            if (isCrossTab || involvesAttempt) {
                Thi360Motion.calmFadeExit()
            } else {
                Thi360Motion.screenPopExitTransition(reducedMotion)
            }
        },
        modifier = modifier,
    ) {
        navigation(
            route = Destination.MyExams.route,
            startDestination = AppRoute.rootRouteFor(Destination.MyExams),
        ) {
            myExamsGraph(
                tab = Destination.MyExams,
                navigator = navigator,
                showCompactBrandHeader = showCompactBrandHeader,
            )
            paymentGraph(tab = Destination.MyExams, navigator = navigator)
            prepareGraph(tab = Destination.MyExams, navigator = navigator)
            resultGraph(tab = Destination.MyExams, navigator = navigator)
            supportGraph(tab = Destination.MyExams, navigator = navigator)
            myExamsExtraRoutes()
        }

        navigation(
            route = Destination.History.route,
            startDestination = AppRoute.rootRouteFor(Destination.History),
        ) {
            myExamsGraph(
                tab = Destination.History,
                navigator = navigator,
                showCompactBrandHeader = showCompactBrandHeader,
            )
            paymentGraph(tab = Destination.History, navigator = navigator)
            prepareGraph(tab = Destination.History, navigator = navigator)
            resultGraph(tab = Destination.History, navigator = navigator)
            supportGraph(tab = Destination.History, navigator = navigator)
        }

        navigation(
            route = Destination.Analysis.route,
            startDestination = AppRoute.rootRouteFor(Destination.Analysis),
        ) {
            analysisGraph(
                tab = Destination.Analysis,
                navigator = navigator,
                showCompactBrandHeader = showCompactBrandHeader,
            )
            paymentGraph(tab = Destination.Analysis, navigator = navigator)
            prepareGraph(tab = Destination.Analysis, navigator = navigator)
            resultGraph(tab = Destination.Analysis, navigator = navigator)
            supportGraph(tab = Destination.Analysis, navigator = navigator)
        }

        navigation(
            route = Destination.Account.route,
            startDestination = AppRoute.rootRouteFor(Destination.Account),
        ) {
            composable(AppRoute.rootRouteFor(Destination.Account)) {
                if (accountContent != null) {
                    accountContent(isTwoPaneWidth)
                } else {
                    AccountShellPlaceholder(
                        isTwoPaneWidth = isTwoPaneWidth,
                        preferences = preferences,
                        onSelectLocale = onSelectLocale,
                        onSelectThemeMode = onSelectThemeMode,
                    )
                }
            }
            profileGraph(tab = Destination.Account, navigator = navigator)
            paymentGraph(tab = Destination.Account, navigator = navigator)
            prepareGraph(tab = Destination.Account, navigator = navigator)
            resultGraph(tab = Destination.Account, navigator = navigator)
            supportGraph(tab = Destination.Account, navigator = navigator)
            legalGraph(
                tab = Destination.Account,
                navigator = navigator,
                legalRepository = legalRepository,
            )
        }

        attemptGraph(navigator = navigator)
        extraDestinations()
    }
}
