package vn.unicom.thi360.core.network

import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow

class ApiErrorCodes(
    extraBufferCapacity: Int = DEFAULT_BUFFER_CAPACITY,
) {
    private val _events = MutableSharedFlow<String>(
        replay = 0,
        extraBufferCapacity = extraBufferCapacity,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    val events: SharedFlow<String> = _events.asSharedFlow()

    fun emit(code: String) {
        val normalized = code.trim()
        if (normalized.isNotEmpty()) {
            _events.tryEmit(normalized)
        }
    }

    companion object {
        const val APP_UPDATE_REQUIRED = "APP_UPDATE_REQUIRED"
        private const val DEFAULT_BUFFER_CAPACITY = 64
    }
}
