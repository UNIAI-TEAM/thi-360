package vn.unicom.thi360.core.realtime

import java.util.concurrent.atomic.AtomicReference

object RealtimeRuntime {
    private val activeHub = AtomicReference<RealtimeHub?>(null)

    fun currentHub(): RealtimeHub? = activeHub.get()

    fun attach(hub: RealtimeHub) {
        activeHub.set(hub)
    }

    fun detach(hub: RealtimeHub) {
        activeHub.compareAndSet(hub, null)
    }
}
