package vn.unicom.thi360.core.push

import android.content.Context
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import java.util.concurrent.atomic.AtomicBoolean

interface FirebaseSdkAdapter {
    fun hasInitializedApp(context: Context): Boolean
    fun initializeApp(context: Context, config: FirebaseConfig)
}

object AndroidFirebaseSdkAdapter : FirebaseSdkAdapter {
    override fun hasInitializedApp(context: Context): Boolean =
        FirebaseApp.getApps(context.applicationContext).isNotEmpty()

    override fun initializeApp(context: Context, config: FirebaseConfig) {
        val builder = FirebaseOptions.Builder()
            .setProjectId(config.projectId)
            .setApplicationId(config.applicationId)
            .setApiKey(config.apiKey)
        if (config.gcmSenderId.isNotBlank()) {
            builder.setGcmSenderId(config.gcmSenderId)
        }
        FirebaseApp.initializeApp(context.applicationContext, builder.build())
    }
}

class FirebaseInitializer(
    private val config: FirebaseConfig = FirebaseConfig.fromBuildConfig(),
    private val sdkAdapter: FirebaseSdkAdapter = AndroidFirebaseSdkAdapter,
) {
    private val initialized = AtomicBoolean(false)
    private val lock = Any()

    val isPushEnabled: Boolean
        get() = config.isComplete

    fun initializeIfEnabled(context: Context): Boolean {
        if (!config.isComplete) {
            return false
        }
        if (initialized.get()) {
            return true
        }
        synchronized(lock) {
            if (initialized.get()) {
                return true
            }
            if (!sdkAdapter.hasInitializedApp(context)) {
                sdkAdapter.initializeApp(context, config)
            }
            initialized.set(true)
            return true
        }
    }
}
