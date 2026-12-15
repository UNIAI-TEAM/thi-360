package vn.unicom.thi360

import android.content.Intent
import android.content.res.Configuration
import android.os.Bundle
import android.os.LocaleList
import android.os.SystemClock
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.launch
import vn.unicom.thi360.core.appupdate.UpdateState
import vn.unicom.thi360.core.biometric.AndroidBiometricAuthenticator
import vn.unicom.thi360.core.biometric.RecentsPrivacyPolicy
import vn.unicom.thi360.core.biometric.applyRecentsPrivacy
import vn.unicom.thi360.core.preferences.AppPreferences
import vn.unicom.thi360.core.session.AppSessionContainer
import vn.unicom.thi360.shell.AppRoot
import vn.unicom.thi360.shell.OrientationPolicy

class MainActivity : FragmentActivity() {

    private var isAppBackgrounded by mutableStateOf(false)
    private var isActivityStarted = false
    private var hasCompletedInitialStart = false
    private var hadSavedInstanceState = false
    private var wasStoppedInBackground = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        OrientationPolicy.applyTo(this)
        enableEdgeToEdge()
        hadSavedInstanceState = savedInstanceState != null

        val app = application as Thi360Application
        val preferencesRepository = app.preferencesRepository
        val appearanceRepository = app.appearanceRepository
        val biometricController = app.biometricController
        val sessionStack = AppSessionContainer.get(this)
        AppSessionContainer.onActivityAttached(this, sessionStack.realtimeHub)
        if (app.appUpdateController.visibleState.value == UpdateState.Required) {
            sessionStack.realtimeHub.onBackground()
        }
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                app.appUpdateController.visibleState.collect { visibleState ->
                    syncRealtimeHubForUpdateState(visibleState)
                }
            }
        }

        if (biometricController.shouldLockOnForeground(nowMillis = SystemClock.elapsedRealtime())) {
            sessionStack.sessionManager.lockSession()
        }
        applyRecentsPrivacy(
            RecentsPrivacyPolicy.shouldProtectWindow(
                biometricState = biometricController.state.value,
                sessionState = sessionStack.sessionManager.state.value,
            ),
        )

        app.inboundLinkRouter.onSessionStateChanged(sessionStack.sessionManager.state.value)
        app.pushRuntime.attachToSessionManager(sessionStack.sessionManager)

        if (savedInstanceState == null) {
            lifecycleScope.launch {
                appearanceRepository.refresh(force = true)
            }
            lifecycleScope.launch {
                app.pushRuntime.onColdStartOrForeground()
            }
            lifecycleScope.launch {
                app.appUpdateController.checkForUpdates()
            }
        }

        setContent {
            val preferences by preferencesRepository.preferences.collectAsStateWithLifecycle(
                initialValue = AppPreferences(),
            )
            app.updateLocaleForPush(preferences.effectiveLocale)
            val brandPalette by appearanceRepository.current.collectAsStateWithLifecycle()
            val scope = rememberCoroutineScope()

            val biometricAuthenticator = remember(this@MainActivity, preferences.effectiveLocale) {
                val localizedConfig = Configuration(resources.configuration).apply {
                    setLocales(LocaleList(preferences.effectiveLocale.toJavaLocale()))
                }
                val localizedContext = createConfigurationContext(localizedConfig)
                AndroidBiometricAuthenticator(
                    activity = this@MainActivity,
                    localizedContextProvider = { localizedContext },
                )
            }

            AppRoot(
                preferences = preferences,
                brandPalette = brandPalette,
                onSelectLocale = { locale ->
                    scope.launch { preferencesRepository.setLocale(locale) }
                },
                onSelectThemeMode = { themeMode ->
                    scope.launch { preferencesRepository.setThemeMode(themeMode) }
                },
                sessionManager = sessionStack.sessionManager,
                biometricController = biometricController,
                biometricAuthenticator = biometricAuthenticator,
                isAppBackgrounded = isAppBackgrounded,
                inboundLinkRouter = app.inboundLinkRouter,
                legalRepository = app.legalRepository,
                pushRuntime = app.pushRuntime,
                appUpdateController = app.appUpdateController,
            )
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
    }

    override fun onStart() {
        super.onStart()
        isActivityStarted = true
        isAppBackgrounded = false
        val app = application as Thi360Application
        val sessionStack = AppSessionContainer.get(this)
        val sessionManager = sessionStack.sessionManager
        val biometricController = app.biometricController
        if (biometricController.shouldLockOnForeground(nowMillis = SystemClock.elapsedRealtime())) {
            sessionManager.lockSession()
        }
        syncRealtimeHubForUpdateState(app.appUpdateController.visibleState.value)
        app.inboundLinkRouter.onSessionStateChanged(sessionManager.state.value)
        if (wasStoppedInBackground) {
            wasStoppedInBackground = false
            app.inboundLinkRouter.notifyForegroundReturn()
        }
        biometricController.refreshAvailability()
        if (hasCompletedInitialStart || hadSavedInstanceState) {
            lifecycleScope.launch {
                app.appearanceRepository.refreshOnResume()
            }
            lifecycleScope.launch {
                app.appUpdateController.checkForUpdates()
            }
        }
        hasCompletedInitialStart = true
    }

    override fun onStop() {
        super.onStop()
        isActivityStarted = false
        if (!isChangingConfigurations) {
            isAppBackgrounded = true
            wasStoppedInBackground = true
            AppSessionContainer.onActivityStopped(this)
            val app = application as Thi360Application
            app.biometricController.onAppBackgrounded(SystemClock.elapsedRealtime())
        }
    }

    private fun syncRealtimeHubForUpdateState(visibleState: UpdateState) {
        if (!isActivityStarted) return
        val sessionStack = AppSessionContainer.get(this)
        if (visibleState == UpdateState.Required) {
            AppSessionContainer.onActivityStopped(this)
            sessionStack.realtimeHub.onBackground()
        } else {
            AppSessionContainer.onActivityStarted(this, sessionStack.realtimeHub)
        }
    }

    override fun onDestroy() {
        AppSessionContainer.onActivityDetached(
            owner = this,
            notifyBackground = !isChangingConfigurations,
        )
        super.onDestroy()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        OrientationPolicy.applyTo(this)
    }
}
