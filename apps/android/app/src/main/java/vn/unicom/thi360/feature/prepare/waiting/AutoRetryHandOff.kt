package vn.unicom.thi360.feature.prepare.waiting

import android.app.Activity
import androidx.activity.compose.LocalActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStoreOwner

/**
 * Holds the chain handed to the next attempt's route until its waiting screen takes it over.
 * It lives in memory on the route's back stack entry: it survives rotation and dies with the process.
 * It is cleared when the app goes to the background (AC-19), even before that screen mounts. The
 * activity, not the entry, decides "background": the entry also stops while a route transition runs.
 */
class AutoRetryHandOff : ViewModel() {
    var chain: AutoRetryChain? by mutableStateOf(null)

    private var watched: Activity? = null

    /** Clears [chain] on the next `ON_STOP` of [activity] that is not a configuration change. */
    fun watch(activity: Activity?) {
        val owner = activity as? LifecycleOwner ?: return
        if (activity === watched) return
        watched = activity
        owner.lifecycle.addObserver(
            object : LifecycleEventObserver {
                override fun onStateChanged(source: LifecycleOwner, event: Lifecycle.Event) {
                    when (event) {
                        Lifecycle.Event.ON_STOP -> if (!activity.isChangingConfigurations) chain = null
                        Lifecycle.Event.ON_DESTROY -> {
                            source.lifecycle.removeObserver(this)
                            if (watched === activity) watched = null
                        }
                        else -> Unit
                    }
                }
            },
        )
    }
}

private fun ViewModelStoreOwner.autoRetryHandOff(): AutoRetryHandOff =
    ViewModelProvider(this)[AutoRetryHandOff::class.java]

/** Gives [chain] to the route that owns [entry] and starts watching [activity] for the background. */
fun handOffAutoRetry(entry: ViewModelStoreOwner, chain: AutoRetryChain?, activity: Activity?) {
    val handOff = entry.autoRetryHandOff()
    handOff.chain = chain
    if (chain != null) handOff.watch(activity)
}

/** The chain handed to the route that owns [entry], or null once the app went to the background. */
@Composable
fun rememberHandedOffAutoRetry(entry: ViewModelStoreOwner): AutoRetryChain? {
    val handOff = remember(entry) { entry.autoRetryHandOff() }
    val activity = LocalActivity.current
    // After a rotation the new activity must be watched too.
    LaunchedEffect(handOff, activity) { if (handOff.chain != null) handOff.watch(activity) }
    return handOff.chain
}
