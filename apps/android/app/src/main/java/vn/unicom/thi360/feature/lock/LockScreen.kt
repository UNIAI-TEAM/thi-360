package vn.unicom.thi360.feature.lock

import androidx.activity.compose.BackHandler
import kotlinx.coroutines.flow.first
import kotlin.math.sin
import kotlin.math.PI
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.geometry.Offset
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.clickable
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import vn.unicom.thi360.core.ui.Thi360Button as Button
import vn.unicom.thi360.core.ui.Thi360TextButton as TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.launch
import vn.unicom.thi360.R
import vn.unicom.thi360.core.brand.BrandMark
import vn.unicom.thi360.core.biometric.BiometricAuthFailureReason
import vn.unicom.thi360.core.biometric.BiometricAuthenticator
import vn.unicom.thi360.core.biometric.BiometricController
import vn.unicom.thi360.core.biometric.BiometricUnlockOutcome
import vn.unicom.thi360.core.preferences.AppLocale
import vn.unicom.thi360.core.session.SessionManager
import vn.unicom.thi360.core.session.SignOutReason
import vn.unicom.thi360.core.theme.Thi360Theme
import vn.unicom.thi360.feature.account.AccountIcons
import vn.unicom.thi360.feature.account.formatAvatarInitials
import vn.unicom.thi360.feature.login.LoginScreen
import vn.unicom.thi360.feature.recovery.ForgotPasswordScreen
import vn.unicom.thi360.feature.recovery.RecoveryGateway

enum class LockFeedbackKind {
    FAILED,
    CANCELLED,
    LOCKOUT,
    KEY_INVALIDATED,
}

private enum class LockHostStep {
    LOCKED,
    PASSWORD_FALLBACK,
    FORGOT_PASSWORD,
}

@Composable
fun LockHost(
    username: String?,
    displayName: String?,
    sessionManager: SessionManager,
    biometricController: BiometricController?,
    biometricAuthenticator: BiometricAuthenticator?,
    recoveryGateway: RecoveryGateway,
    onSelectLocale: (AppLocale) -> Unit,
    onPasswordFallbackAuthenticated: (mustChangePassword: Boolean) -> Unit,
    clockMillis: () -> Long,
    modifier: Modifier = Modifier,
    showForgotPasswordLink: Boolean = true,
    onBackOverride: (() -> Unit)? = null,
) {
    var step by rememberSaveable { mutableStateOf(LockHostStep.LOCKED) }
    var feedback by remember { mutableStateOf<LockFeedbackKind?>(null) }
    var isUnlocking by remember { mutableStateOf(false) }
    var isSwitchingAccount by remember { mutableStateOf(false) }
    val unlockInFlight = remember { AtomicBoolean(false) }
    val switchInFlight = remember { AtomicBoolean(false) }
    val scope = rememberCoroutineScope()
    var hasAutoPrompted by rememberSaveable { mutableStateOf(false) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle

    val unlock: () -> Unit = unlock@{
        val controller = biometricController
        val authenticator = biometricAuthenticator
        if (controller == null || authenticator == null) {
            feedback = LockFeedbackKind.FAILED
            return@unlock
        }
        if (!unlockInFlight.compareAndSet(false, true)) return@unlock
        isUnlocking = true
        feedback = null
        scope.launch {
            try {
                when (val outcome = controller.unlock(authenticator)) {
                    is BiometricUnlockOutcome.Unlocked -> {
                        sessionManager.unlockAndRefresh()
                    }

                    BiometricUnlockOutcome.KeyInvalidated -> {
                        feedback = LockFeedbackKind.KEY_INVALIDATED
                    }

                    is BiometricUnlockOutcome.Failed -> {
                        feedback = when (outcome.reason) {
                            BiometricAuthFailureReason.CANCELLED -> LockFeedbackKind.CANCELLED
                            BiometricAuthFailureReason.LOCKOUT,
                            BiometricAuthFailureReason.LOCKOUT_PERMANENT,
                            -> LockFeedbackKind.LOCKOUT
                            BiometricAuthFailureReason.FAILED,
                            BiometricAuthFailureReason.ERROR,
                            -> LockFeedbackKind.FAILED
                        }
                    }
                }
            } finally {
                isUnlocking = false
                unlockInFlight.set(false)
            }
        }
    }

    when (step) {
        LockHostStep.LOCKED -> {
            BackHandler(enabled = true) { onBackOverride?.invoke() }

            LaunchedEffect(Unit) {
                // Mỗi lần khóa tự hỏi một lần, khi app đã ở tiền cảnh; hủy hoặc lỗi thì chờ người dùng chạm.
                if (hasAutoPrompted || biometricAuthenticator?.promptsAutomaticallyOnLock != true) return@LaunchedEffect
                lifecycle.currentStateFlow.first { it.isAtLeast(Lifecycle.State.RESUMED) }
                if (!hasAutoPrompted && feedback == null) {
                    hasAutoPrompted = true
                    unlock()
                }
            }

            LockScreenContent(
                displayName = displayName,
                username = username,
                feedback = feedback,
                isUnlocking = isUnlocking,
                isSwitchingAccount = isSwitchingAccount,
                onUnlockClick = unlock,
                onEnterPasswordClick = {
                    if (!isUnlocking && !isSwitchingAccount) {
                        step = LockHostStep.PASSWORD_FALLBACK
                    }
                },
                onOtherAccountClick = {
                    if (!switchInFlight.compareAndSet(false, true)) return@LockScreenContent
                    isSwitchingAccount = true
                    scope.launch {
                        try {
                            sessionManager.logout()
                        } finally {
                            isSwitchingAccount = false
                            switchInFlight.set(false)
                        }
                    }
                },
                modifier = modifier,
            )
        }

        LockHostStep.PASSWORD_FALLBACK -> {
            LoginScreen(
                sessionManager = sessionManager,
                signOutReason = SignOutReason.None,
                onSelectLocale = onSelectLocale,
                onForgotPasswordClick = {
                    if (showForgotPasswordLink) {
                        step = LockHostStep.FORGOT_PASSWORD
                    }
                },
                onRegisterClick = {},
                initialIdentifier = username.orEmpty(),
                onBack = { step = LockHostStep.LOCKED },
                showRegisterLink = false,
                showForgotPasswordLink = showForgotPasswordLink,
                onSubmitCredentials = sessionManager::replaceSessionFromLock,
                onLoginAuthenticated = { mustChangePassword ->
                    onPasswordFallbackAuthenticated(mustChangePassword)
                },
                modifier = modifier,
            )
        }

        LockHostStep.FORGOT_PASSWORD -> {
            if (showForgotPasswordLink) {
                ForgotPasswordScreen(
                    recoveryGateway = recoveryGateway,
                    onBackToLogin = { step = LockHostStep.PASSWORD_FALLBACK },
                    clockMillis = clockMillis,
                    modifier = modifier,
                )
            } else {
                step = LockHostStep.PASSWORD_FALLBACK
            }
        }
    }
}

@Composable
fun LockScreenContent(
    displayName: String?,
    username: String?,
    feedback: LockFeedbackKind?,
    isUnlocking: Boolean,
    isSwitchingAccount: Boolean,
    onUnlockClick: () -> Unit,
    onEnterPasswordClick: () -> Unit,
    onOtherAccountClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = Thi360Theme.colors
    val busy = isUnlocking || isSwitchingAccount
    val keyInvalidated = feedback == LockFeedbackKind.KEY_INVALIDATED
    // Hủy chỉ là trạng thái chờ chạm lại; các lỗi khác tô đỏ và đưa mật khẩu lên làm nút chính.
    val errorEmphasized = feedback != null && feedback != LockFeedbackKind.CANCELLED
    val passwordIsPrimary = keyInvalidated || errorEmphasized
    val primaryHeading = displayName?.takeIf { it.isNotBlank() } ?: username.orEmpty()
    val secondaryUsername = username?.takeIf { it.isNotBlank() && it != primaryHeading }
    val shake = remember { Animatable(0f) }

    LaunchedEffect(feedback) {
        if (errorEmphasized && !keyInvalidated) {
            shake.snapTo(0f)
            shake.animateTo(1f, animationSpec = tween(durationMillis = 400, easing = LinearEasing))
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(colors.bgSurface)
            .drawBehind {
                drawRect(
                    Brush.radialGradient(
                        colors = listOf(colors.primaryFill.copy(alpha = 0.16f), Color.Transparent),
                        center = Offset(size.width / 2, 0f),
                        radius = 360.dp.toPx(),
                    ),
                )
            }
            .testTag(LockTestTags.LOCK_SCREEN),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 480.dp)
                .fillMaxSize()
                .padding(horizontal = 24.dp, vertical = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            BrandMark(
                markSize = 32.dp,
                modifier = Modifier.padding(top = 16.dp),
            )

            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Spacer(modifier = Modifier.height(40.dp))
                Box(
                    modifier = Modifier
                        .size(72.dp)
                        .clip(CircleShape)
                        .background(colors.primaryContainerStrong),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = formatAvatarInitials(displayName, username),
                        style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.SemiBold),
                        color = colors.primaryText,
                    )
                }
                Text(
                    text = stringResource(R.string.lock_greeting),
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.textMuted,
                    modifier = Modifier.padding(top = 16.dp),
                )
                if (primaryHeading.isNotBlank()) {
                    Text(
                        text = primaryHeading,
                        style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                        color = colors.text,
                        textAlign = TextAlign.Center,
                        modifier = Modifier
                            .padding(top = 2.dp)
                            .semantics { heading() }
                            .testTag(LockTestTags.LOCK_USER_NAME),
                    )
                }
                if (!secondaryUsername.isNullOrBlank()) {
                    Text(
                        text = secondaryUsername,
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textMuted,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(top = 2.dp),
                    )
                }

                Spacer(modifier = Modifier.weight(1f).heightIn(min = 32.dp))

                val unlockLabel = stringResource(
                    if (isUnlocking) R.string.lock_action_unlocking else R.string.lock_action_unlock,
                )
                val tileModifier = Modifier
                    .size(104.dp)
                    .graphicsLayer { translationX = 8.dp.toPx() * sin(shake.value * PI.toFloat() * 4) }
                if (keyInvalidated) {
                    LockGlyphTile(
                        icon = AccountIcons.Lock,
                        tint = colors.textMuted,
                        fill = colors.bgSubtle,
                        showsProgress = false,
                        modifier = tileModifier,
                    )
                } else {
                    LockGlyphTile(
                        icon = AccountIcons.Fingerprint,
                        tint = if (errorEmphasized) colors.dangerText else colors.primaryText,
                        fill = if (errorEmphasized) colors.dangerBg else colors.primaryFill.copy(alpha = 0.12f),
                        showsProgress = isUnlocking,
                        modifier = tileModifier
                            .clip(RoundedCornerShape(36.dp))
                            .clickable(
                                enabled = !busy,
                                role = Role.Button,
                                onClickLabel = unlockLabel,
                                onClick = onUnlockClick,
                            )
                            .semantics { contentDescription = unlockLabel }
                            .testTag(LockTestTags.UNLOCK_BUTTON),
                    )
                }

                val statusRes = when (feedback) {
                    null -> R.string.lock_body
                    LockFeedbackKind.FAILED -> R.string.lock_error_failed
                    LockFeedbackKind.CANCELLED -> R.string.lock_error_cancelled
                    LockFeedbackKind.LOCKOUT -> R.string.lock_error_lockout
                    LockFeedbackKind.KEY_INVALIDATED -> R.string.lock_error_key_invalidated
                }
                Text(
                    text = stringResource(statusRes),
                    style = MaterialTheme.typography.bodyMedium,
                    color = when {
                        errorEmphasized -> colors.dangerText
                        feedback == null -> colors.textSecondary
                        else -> colors.textMuted
                    },
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .padding(top = 16.dp)
                        .widthIn(max = 300.dp)
                        .semantics { liveRegion = LiveRegionMode.Polite }
                        .testTag(if (feedback == null) LockTestTags.LOCK_BODY else LockTestTags.LOCK_ERROR_BANNER),
                )

                Spacer(modifier = Modifier.weight(1f).heightIn(min = 32.dp))
            }

            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                if (passwordIsPrimary) {
                    Button(
                        onClick = onEnterPasswordClick,
                        enabled = !busy,
                        shape = RoundedCornerShape(24.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = colors.primaryFill,
                            contentColor = colors.onPrimary,
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .testTag(LockTestTags.ENTER_PASSWORD_BUTTON),
                    ) {
                        Text(text = stringResource(R.string.lock_action_password))
                    }
                } else {
                    TextButton(
                        onClick = onEnterPasswordClick,
                        enabled = !busy,
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag(LockTestTags.ENTER_PASSWORD_BUTTON),
                    ) {
                        Text(
                            text = stringResource(R.string.lock_action_password),
                            color = colors.primaryText,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = stringResource(R.string.lock_not_you),
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.textMuted,
                    )
                    TextButton(
                        onClick = onOtherAccountClick,
                        enabled = !busy,
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag(LockTestTags.OTHER_ACCOUNT_BUTTON),
                    ) {
                        Text(
                            text = stringResource(R.string.lock_action_other_account),
                            color = colors.primaryText,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun LockGlyphTile(
    icon: ImageVector,
    tint: Color,
    fill: Color,
    showsProgress: Boolean,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(36.dp))
            .background(fill.copy(alpha = fill.alpha * 0.45f)),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .size(88.dp)
                .clip(RoundedCornerShape(28.dp))
                .background(fill),
            contentAlignment = Alignment.Center,
        ) {
            if (showsProgress) {
                CircularProgressIndicator(
                    strokeWidth = 3.dp,
                    color = tint,
                    modifier = Modifier.size(36.dp),
                )
            } else {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = tint,
                    modifier = Modifier.size(44.dp),
                )
            }
        }
    }
}
