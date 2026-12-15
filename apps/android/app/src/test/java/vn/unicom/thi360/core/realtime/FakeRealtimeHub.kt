package vn.unicom.thi360.core.realtime

import java.io.Closeable
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

internal class FakeRealtimeHub(
    initialHealth: Health = Health.Idle,
) : RealtimeHub {

    private data class Sub(
        val topic: RealtimeTopic,
        val key: String?,
        val onSync: (List<SyncReason>) -> Unit,
    )

    private val _health = MutableStateFlow(initialHealth)
    override val health: StateFlow<Health> = _health.asStateFlow()

    private val _sessionStopped = MutableStateFlow(false)
    override val sessionStopped: StateFlow<Boolean> = _sessionStopped.asStateFlow()

    private val subs = CopyOnWriteArrayList<Sub>()

    val subscriberCount: Int
        get() = subs.size

    override fun subscribe(
        topic: RealtimeTopic,
        key: String?,
        onSync: (List<SyncReason>) -> Unit,
    ): Closeable {
        val sub = Sub(topic, key, onSync)
        subs.add(sub)
        return Closeable { subs.remove(sub) }
    }

    fun setHealth(next: Health) {
        _health.value = next
    }

    fun emitSignal(topic: RealtimeTopic, key: String? = null, reason: SyncReason = SyncReason.SIGNAL) {
        for (sub in subs) {
            if (sub.topic != topic) continue
            if (key == null || sub.key == null || key == sub.key) {
                sub.onSync(listOf(reason))
            }
        }
    }

    fun emitReady(atMillis: Long = 0L) {
        _health.value = Health.Healthy(atMillis)
        for (sub in subs) {
            sub.onSync(listOf(SyncReason.READY))
        }
    }

    fun emitResync() {
        for (sub in subs) {
            sub.onSync(listOf(SyncReason.RESYNC))
        }
    }

    override fun onForeground() = Unit

    override fun onBackground() = Unit

    override fun notifyPush() {
        emitSignal(RealtimeTopic.LEARNER_BELL, key = null, reason = SyncReason.PUSH)
    }

    override fun notifySessionLost() {
        _sessionStopped.value = true
        _health.value = Health.Unhealthy(UnhealthyReason.CLOSED)
    }

    override fun close() {
        subs.clear()
    }
}
