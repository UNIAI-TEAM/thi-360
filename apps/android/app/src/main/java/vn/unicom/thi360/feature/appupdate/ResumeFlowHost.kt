package vn.unicom.thi360.feature.appupdate

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import vn.unicom.thi360.R
import vn.unicom.thi360.core.biometric.BiometricAuthenticator
import vn.unicom.thi360.core.biometric.BiometricController
import vn.unicom.thi360.core.network.generated.api.MyExamsApi
import vn.unicom.thi360.core.preferences.AppLocale
import vn.unicom.thi360.core.session.AppSessionContainer
import vn.unicom.thi360.core.session.SessionManager
import vn.unicom.thi360.core.session.SessionState
import vn.unicom.thi360.core.session.SignOutReason
import vn.unicom.thi360.core.theme.LocalAppLocale
import vn.unicom.thi360.core.theme.Thi360Theme
import vn.unicom.thi360.core.ui.Thi360Button
import vn.unicom.thi360.core.ui.Thi360OutlinedButton
import vn.unicom.thi360.core.ui.Thi360TextButton
import vn.unicom.thi360.feature.lock.LockHost
import vn.unicom.thi360.feature.login.LoginScreen
import vn.unicom.thi360.feature.login.RoleNoticeScreen
import vn.unicom.thi360.feature.password.NewPasswordMode
import vn.unicom.thi360.feature.password.NewPasswordScreen
import vn.unicom.thi360.feature.recovery.RecoveryGateway
import vn.unicom.thi360.shell.routes.ResumePlayerContent

@Composable
fun ResumeFlowHost(
    sessionState: SessionState,
    sessionGeneration: Long,
    sessionManager: SessionManager,
    recoveryGateway: RecoveryGateway,
    onSelectLocale: (AppLocale) -> Unit,
    onExitToRequired: () -> Unit,
    modifier: Modifier = Modifier,
    biometricController: BiometricController? = null,
    biometricAuthenticator: BiometricAuthenticator? = null,
    clockMillis: () -> Long = System::currentTimeMillis,
    lockedContent: (@Composable () -> Unit)? = null,
    resumableAttemptsGateway: ResumableAttemptsGateway? = null,
    initialAttemptId: String? = null,
    onActiveAttemptChanged: (String?) -> Unit = {},
) {
    val context = LocalContext.current
    val locale = LocalAppLocale.current
    val latestLocale by rememberUpdatedState(locale)
    val latestActiveAttemptChanged by rememberUpdatedState(onActiveAttemptChanged)
    val scope = rememberCoroutineScope()

    val resolvedGateway = remember(resumableAttemptsGateway, context) {
        resumableAttemptsGateway ?: OpenApiResumableAttemptsGateway(
            myExamsApi = AppSessionContainer.get(context).authenticatedService(MyExamsApi::class.java),
        )
    }
    val controller = remember(resolvedGateway, sessionManager) {
        ResumeFlowController(
            gateway = resolvedGateway,
            localeProvider = { latestLocale },
            scope = scope,
            initialSessionState = sessionState,
            initialSessionGeneration = sessionGeneration,
            initialAttemptId = initialAttemptId,
        )
    }

    DisposableEffect(controller) {
        onDispose {
            controller.close()
        }
    }

    LaunchedEffect(controller, sessionState, sessionGeneration) {
        controller.onSessionChanged(sessionState, sessionGeneration)
    }

    val step by controller.step.collectAsStateWithLifecycle()
    val activeAttemptId by controller.activeAttemptId.collectAsStateWithLifecycle()
    val listState by controller.listState.collectAsStateWithLifecycle()
    val closedAttemptNotice by controller.closedAttemptNotice.collectAsStateWithLifecycle()

    LaunchedEffect(activeAttemptId) {
        latestActiveAttemptChanged(activeAttemptId)
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Thi360Theme.colors.bgPage)
            .testTag(AppUpdateTestTags.RESUME_FLOW_HOST),
    ) {
        when (val activeStep = step) {
            ResumeFlowStep.Auth -> {
                ResumeAuthStep(
                    sessionState = sessionState,
                    sessionManager = sessionManager,
                    recoveryGateway = recoveryGateway,
                    biometricController = biometricController,
                    biometricAuthenticator = biometricAuthenticator,
                    onSelectLocale = onSelectLocale,
                    clockMillis = clockMillis,
                    lockedContent = lockedContent,
                    onCancel = onExitToRequired,
                )
            }

            ResumeFlowStep.List -> {
                ResumeAttemptListScreen(
                    listState = listState,
                    showClosedNotice = closedAttemptNotice,
                    onBack = onExitToRequired,
                    onRetry = { controller.retry() },
                    onSelectAttempt = { attemptId -> controller.selectAttempt(attemptId) },
                )
            }

            is ResumeFlowStep.Player -> {
                ResumePlayerContent(
                    attemptId = activeStep.attemptId,
                    onExitToRequired = onExitToRequired,
                    onAttemptAlreadyClosed = { controller.onAttemptAlreadyClosed() },
                )
            }
        }
    }
}

@Composable
private fun ResumeAuthStep(
    sessionState: SessionState,
    sessionManager: SessionManager,
    recoveryGateway: RecoveryGateway,
    biometricController: BiometricController?,
    biometricAuthenticator: BiometricAuthenticator?,
    onSelectLocale: (AppLocale) -> Unit,
    clockMillis: () -> Long,
    lockedContent: (@Composable () -> Unit)?,
    onCancel: () -> Unit,
) {
    BackHandler(enabled = true) { onCancel() }

    val colors = Thi360Theme.colors
    val scope = rememberCoroutineScope()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.bgPage)
            .windowInsetsPadding(WindowInsets.safeDrawing),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Thi360TextButton(
                onClick = onCancel,
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag(AppUpdateTestTags.RESUME_AUTH_CANCEL),
            ) {
                Text(
                    text = stringResource(R.string.app_update_resume_auth_cancel),
                    style = MaterialTheme.typography.labelLarge,
                    color = colors.primaryText,
                )
            }
        }

        HorizontalDivider(color = colors.border)

        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
        ) {
            when (sessionState) {
                is SessionState.Locked -> {
                    if (lockedContent != null) {
                        lockedContent()
                    } else {
                        LockHost(
                            username = sessionState.username,
                            displayName = null,
                            sessionManager = sessionManager,
                            biometricController = biometricController,
                            biometricAuthenticator = biometricAuthenticator,
                            recoveryGateway = recoveryGateway,
                            onSelectLocale = onSelectLocale,
                            onPasswordFallbackAuthenticated = { mustChangePassword ->
                                scope.launch {
                                    biometricController?.onPasswordLoginCompleted(mustChangePassword)
                                }
                            },
                            clockMillis = clockMillis,
                            showForgotPasswordLink = false,
                            onBackOverride = onCancel,
                        )
                    }
                }

                is SessionState.MustChangePassword -> {
                    NewPasswordScreen(
                        mode = NewPasswordMode.Forced(username = sessionState.username),
                        recoveryGateway = recoveryGateway,
                        sessionManager = sessionManager,
                        onForcedBack = onCancel,
                    )
                }

                is SessionState.SignedOut -> {
                    if (sessionState.reason is SignOutReason.StudentOnly) {
                        RoleNoticeScreen(
                            username = sessionState.reason.username,
                            onSwitchAccount = { sessionManager.acknowledgeRoleNotice() },
                            onSelectLocale = onSelectLocale,
                        )
                    } else {
                        LoginScreen(
                            sessionManager = sessionManager,
                            signOutReason = sessionState.reason,
                            onSelectLocale = onSelectLocale,
                            onForgotPasswordClick = {},
                            onRegisterClick = {},
                            onBack = null,
                            showRegisterLink = false,
                            showForgotPasswordLink = false,
                            onLoginAuthenticated = { mustChangePassword ->
                                scope.launch {
                                    biometricController?.onPasswordLoginCompleted(mustChangePassword)
                                }
                            },
                        )
                    }
                }

                is SessionState.Active -> Unit
            }
        }
    }
}

@Composable
fun ResumeAttemptListScreen(
    listState: ResumeListState,
    showClosedNotice: Boolean,
    onBack: () -> Unit,
    onRetry: () -> Unit,
    onSelectAttempt: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    BackHandler(enabled = true) { onBack() }

    val colors = Thi360Theme.colors

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(colors.bgPage)
            .windowInsetsPadding(WindowInsets.safeDrawing)
            .testTag(AppUpdateTestTags.RESUME_LIST_SCREEN),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Thi360TextButton(
                onClick = onBack,
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag(AppUpdateTestTags.RESUME_LIST_BACK),
            ) {
                Text(
                    text = stringResource(R.string.app_update_resume_back),
                    style = MaterialTheme.typography.labelLarge,
                    color = colors.primaryText,
                )
            }

            Text(
                text = stringResource(R.string.app_update_resume_title),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
                color = colors.text,
                modifier = Modifier
                    .weight(1f)
                    .semantics { heading() }
                    .testTag(AppUpdateTestTags.RESUME_LIST_TITLE),
            )
        }

        HorizontalDivider(color = colors.border)

        if (showClosedNotice) {
            Surface(
                color = colors.primaryContainer,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp)
                    .testTag(AppUpdateTestTags.RESUME_LIST_CLOSED_NOTICE),
            ) {
                Text(
                    text = stringResource(R.string.app_update_resume_closed_notice),
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.primaryText,
                    modifier = Modifier.padding(14.dp),
                )
            }
        }

        when (listState) {
            ResumeListState.Loading -> {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .testTag(AppUpdateTestTags.RESUME_LIST_LOADING),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        CircularProgressIndicator(color = colors.primaryFill)
                        Text(
                            text = stringResource(R.string.app_update_resume_loading),
                            style = MaterialTheme.typography.bodyMedium,
                            color = colors.textSecondary,
                        )
                    }
                }
            }

            ResumeListState.Empty -> {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 24.dp, vertical = 20.dp)
                        .testTag(AppUpdateTestTags.RESUME_LIST_EMPTY),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(
                        modifier = Modifier
                            .widthIn(max = 420.dp)
                            .fillMaxWidth(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.app_update_resume_empty),
                            style = MaterialTheme.typography.bodyLarge,
                            color = colors.text,
                            textAlign = TextAlign.Center,
                        )
                        Thi360OutlinedButton(
                            onClick = onBack,
                            shape = RoundedCornerShape(24.dp),
                            modifier = Modifier.heightIn(min = 48.dp),
                        ) {
                            Text(text = stringResource(R.string.app_update_resume_back))
                        }
                    }
                }
            }

            ResumeListState.Error -> {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 24.dp, vertical = 20.dp)
                        .testTag(AppUpdateTestTags.RESUME_LIST_ERROR),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(
                        modifier = Modifier
                            .widthIn(max = 420.dp)
                            .fillMaxWidth(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.app_update_resume_error),
                            style = MaterialTheme.typography.bodyLarge,
                            color = colors.text,
                            textAlign = TextAlign.Center,
                        )
                        Thi360Button(
                            onClick = onRetry,
                            shape = RoundedCornerShape(24.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = colors.primaryFill,
                                contentColor = colors.onPrimary,
                            ),
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag(AppUpdateTestTags.RESUME_LIST_RETRY),
                        ) {
                            Text(text = stringResource(R.string.app_update_resume_retry))
                        }
                    }
                }
            }

            is ResumeListState.Loaded -> {
                LazyColumn(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    items(
                        items = listState.items,
                        key = { it.attemptId },
                    ) { item ->
                        ResumableAttemptCard(
                            item = item,
                            onClick = { onSelectAttempt(item.attemptId) },
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ResumableAttemptCard(
    item: ResumableAttemptItem,
    onClick: () -> Unit,
) {
    val colors = Thi360Theme.colors
    val statusText = if (item.isStarting) {
        stringResource(R.string.app_update_resume_status_starting)
    } else {
        stringResource(R.string.app_update_resume_status_in_progress)
    }
    val subtitle = listOf(item.examCode, item.examKindName)
        .map { it.trim() }
        .filter { it.isNotEmpty() }
        .joinToString(" · ")

    Surface(
        onClick = onClick,
        color = colors.bgSurface,
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, colors.border),
        modifier = Modifier
            .fillMaxWidth()
            .testTag(AppUpdateTestTags.resumeAttemptCard(item.attemptId)),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = item.examName,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = colors.text,
            )

            if (subtitle.isNotEmpty()) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary,
                )
            }

            Spacer(modifier = Modifier.height(2.dp))

            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalArrangement = Arrangement.spacedBy(8.dp),
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                Surface(
                    color = colors.primaryContainer,
                    shape = RoundedCornerShape(999.dp),
                ) {
                    Text(
                        text = statusText,
                        style = MaterialTheme.typography.labelMedium,
                        color = colors.primaryText,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                    )
                }

                Text(
                    text = stringResource(R.string.app_update_resume_continue_action),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.primaryText,
                )
            }
        }
    }
}
