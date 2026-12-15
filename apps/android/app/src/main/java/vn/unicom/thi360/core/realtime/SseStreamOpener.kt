package vn.unicom.thi360.core.realtime

import java.io.IOException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Response
import vn.unicom.thi360.core.network.ApiErrorParser
import vn.unicom.thi360.core.network.SessionRequestStamp

sealed interface StreamOpen {
    data class Open(
        val principal: String,
        val frames: Flow<SseFrame>,
        val close: () -> Unit,
    ) : StreamOpen

    data class Rejected(
        val statusCode: Int,
        val errorCode: String?,
    ) : StreamOpen

    data object Mismatch : StreamOpen
}

fun interface SseStreamOpener {
    suspend fun open(): StreamOpen
}

class OkHttpSseStreamOpener(
    private val callFactory: () -> Call,
    private val principalStore: PrincipalStore,
    private val sessionIdProvider: (() -> Long)? = null,
    private val onPrincipalMismatch: ((expectedSessionId: Long, expectedEpoch: Long) -> Boolean)? = null,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : SseStreamOpener {

    override suspend fun open(): StreamOpen {
        val openEpoch = principalStore.epoch()
        val openSessionId = sessionIdProvider?.invoke()
        val call = callFactory()
        val response = try {
            awaitCall(call)
        } catch (_: PrincipalMismatchException) {
            return StreamOpen.Mismatch
        }

        val stamp = response.request.tag(SessionRequestStamp::class.java)
        val expectedEpoch = stamp?.principalEpoch ?: openEpoch
        val expectedSessionId = stamp?.sessionId ?: openSessionId

        if (principalStore.epoch() != expectedEpoch ||
            (expectedSessionId != null && sessionIdProvider != null && sessionIdProvider() != expectedSessionId)
        ) {
            response.close()
            return StreamOpen.Mismatch
        }

        val receivedPrincipal = response.header(PRINCIPAL_HEADER_NAME)?.trim()?.takeIf { it.isNotEmpty() }
        val expectedPrincipal = principalStore.current()
        if (receivedPrincipal != null && expectedPrincipal != null && receivedPrincipal != expectedPrincipal) {
            response.close()
            if (onPrincipalMismatch != null && expectedSessionId != null) {
                onPrincipalMismatch(expectedSessionId, expectedEpoch)
            } else {
                principalStore.reportMismatch(expectedEpoch = expectedEpoch)
            }
            return StreamOpen.Mismatch
        }

        if (response.code != HTTP_OK) {
            val errorCode = runCatching {
                ApiErrorParser.parse(response.body.string())?.code
            }.getOrNull()
            response.close()
            return StreamOpen.Rejected(statusCode = response.code, errorCode = errorCode)
        }

        if (receivedPrincipal == null || !isEventStreamContentType(response.header("Content-Type"))) {
            response.close()
            return StreamOpen.Rejected(statusCode = response.code, errorCode = null)
        }

        val body = response.body
        val closeStream: () -> Unit = {
            call.cancel()
            runCatching { body.close() }
        }
        return StreamOpen.Open(
            principal = receivedPrincipal,
            frames = SseReader(source = body.source(), ioDispatcher = ioDispatcher),
            close = closeStream,
        )
    }

    private suspend fun awaitCall(call: Call): Response = suspendCancellableCoroutine { cont ->
        cont.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (cont.isActive) {
                    cont.resumeWithException(e)
                }
            }

            override fun onResponse(call: Call, response: Response) {
                if (cont.isActive) {
                    cont.resume(response)
                } else {
                    response.close()
                }
            }
        })
    }

    companion object {
        private const val HTTP_OK = 200
        private const val EVENT_STREAM_MIME = "text/event-stream"

        private fun isEventStreamContentType(rawHeader: String?): Boolean {
            val mediaType = rawHeader?.substringBefore(';')?.trim() ?: return false
            return mediaType.equals(EVENT_STREAM_MIME, ignoreCase = true)
        }
    }
}
