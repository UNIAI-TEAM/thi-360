package vn.unicom.thi360.core.push

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

interface PushPermissionOsAdapter {
    val sdkInt: Int
    fun hasPostNotificationsPermission(): Boolean
    fun areNotificationsEnabled(): Boolean
    fun openNotificationSettings(): Boolean
}

class AndroidPushPermissionOsAdapter(
    private val context: Context,
) : PushPermissionOsAdapter {
    override val sdkInt: Int
        get() = Build.VERSION.SDK_INT

    override fun hasPostNotificationsPermission(): Boolean {
        if (sdkInt < Build.VERSION_CODES.TIRAMISU) {
            return true
        }
        return ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.POST_NOTIFICATIONS,
        ) == PackageManager.PERMISSION_GRANTED
    }

    override fun areNotificationsEnabled(): Boolean =
        NotificationManagerCompat.from(context).areNotificationsEnabled()

    override fun openNotificationSettings(): Boolean {
        val notificationIntent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
            putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        val fallbackIntent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
            data = Uri.fromParts("package", context.packageName, null)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return try {
            context.startActivity(notificationIntent)
            true
        } catch (_: ActivityNotFoundException) {
            try {
                context.startActivity(fallbackIntent)
                true
            } catch (_: ActivityNotFoundException) {
                false
            }
        }
    }
}

data class PushPermissionRefreshResult(
    val state: PushPermissionState,
    val wasGranted: Boolean,
    val isGranted: Boolean,
)

class PushPermissionController(
    private val pushEnabled: () -> Boolean,
    private val store: InstallationIdStore,
    private val osAdapter: PushPermissionOsAdapter,
) {
    private val _state = MutableStateFlow(computePermissionState())
    val state: StateFlow<PushPermissionState> = _state.asStateFlow()

    private val _shouldShowPrimePrompt = MutableStateFlow(computeShouldShowPrime(_state.value))
    val shouldShowPrimePrompt: StateFlow<Boolean> = _shouldShowPrimePrompt.asStateFlow()

    private val _accountRowState = MutableStateFlow(computeAccountRowState(_state.value))
    val accountRowState: StateFlow<AccountNotificationRowState> = _accountRowState.asStateFlow()

    fun isGranted(): Boolean = _state.value == PushPermissionState.Granted

    fun refresh(): PushPermissionRefreshResult {
        val previous = _state.value
        val next = computePermissionState()
        applyState(next)
        return PushPermissionRefreshResult(
            state = next,
            wasGranted = previous == PushPermissionState.Granted,
            isGranted = next == PushPermissionState.Granted,
        )
    }

    fun onPrimeEnableClicked(requestOsPermission: () -> Unit) {
        if (!pushEnabled()) return
        store.markPromptedPermission()
        store.setPermissionDeferred(false)
        store.markRequestedOsPermission()
        _shouldShowPrimePrompt.value = false
        requestOsPermission()
    }

    fun onPrimeLaterClicked() {
        store.markPromptedPermission()
        store.setPermissionDeferred(true)
        applyState(PushPermissionState.Deferred)
    }

    fun onOsPermissionResult(granted: Boolean): PushPermissionRefreshResult {
        store.markPromptedPermission()
        store.markRequestedOsPermission()
        store.setPermissionDeferred(false)
        val previous = _state.value
        val next = if (granted && osAdapter.areNotificationsEnabled()) {
            PushPermissionState.Granted
        } else {
            PushPermissionState.Denied
        }
        applyState(next)
        return PushPermissionRefreshResult(
            state = next,
            wasGranted = previous == PushPermissionState.Granted,
            isGranted = next == PushPermissionState.Granted,
        )
    }

    fun onAccountRowClicked(requestOsPermission: () -> Unit): AccountNotificationAction {
        if (!pushEnabled()) {
            return AccountNotificationAction.Unavailable
        }
        val current = computePermissionState()
        applyState(current)
        return when (current) {
            PushPermissionState.Deferred,
            PushPermissionState.NotDetermined,
            -> {
                if (osAdapter.sdkInt >= Build.VERSION_CODES.TIRAMISU) {
                    store.markPromptedPermission()
                    store.markRequestedOsPermission()
                    store.setPermissionDeferred(false)
                    _shouldShowPrimePrompt.value = false
                    requestOsPermission()
                    AccountNotificationAction.RequestedOsPermission
                } else {
                    osAdapter.openNotificationSettings()
                    AccountNotificationAction.OpenedSettings
                }
            }

            PushPermissionState.Granted,
            PushPermissionState.Denied,
            -> {
                osAdapter.openNotificationSettings()
                AccountNotificationAction.OpenedSettings
            }
        }
    }

    private fun applyState(next: PushPermissionState) {
        _state.value = next
        _shouldShowPrimePrompt.value = computeShouldShowPrime(next)
        _accountRowState.value = computeAccountRowState(next)
    }

    private fun computePermissionState(): PushPermissionState {
        if (osAdapter.sdkInt < Build.VERSION_CODES.TIRAMISU) {
            return if (osAdapter.areNotificationsEnabled()) {
                PushPermissionState.Granted
            } else {
                PushPermissionState.Denied
            }
        }
        if (osAdapter.hasPostNotificationsPermission() && osAdapter.areNotificationsEnabled()) {
            return PushPermissionState.Granted
        }
        if (store.isPermissionDeferred() && !store.hasRequestedOsPermission()) {
            return PushPermissionState.Deferred
        }
        if (!store.hasPromptedPermission() && !store.hasRequestedOsPermission()) {
            return PushPermissionState.NotDetermined
        }
        return PushPermissionState.Denied
    }

    private fun computeShouldShowPrime(permissionState: PushPermissionState): Boolean =
        pushEnabled() &&
            osAdapter.sdkInt >= Build.VERSION_CODES.TIRAMISU &&
            permissionState == PushPermissionState.NotDetermined &&
            !store.hasPromptedPermission()

    private fun computeAccountRowState(permissionState: PushPermissionState): AccountNotificationRowState {
        if (!pushEnabled()) {
            return AccountNotificationRowState.Unavailable
        }
        return when (permissionState) {
            PushPermissionState.Granted -> AccountNotificationRowState.Granted
            PushPermissionState.Deferred,
            PushPermissionState.NotDetermined,
            -> AccountNotificationRowState.Deferred
            PushPermissionState.Denied -> AccountNotificationRowState.Denied
        }
    }
}
