package vn.unicom.thi360.core.realtime

import java.io.EOFException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.isActive
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okio.BufferedSource

class SseReader(
    private val source: BufferedSource,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : Flow<SseFrame> {

    private val delegate: Flow<SseFrame> = flow {
        val lineReader = LineReader(source)
        var firstLine = true
        var eventName = ""
        val dataLines = mutableListOf<String>()

        while (currentCoroutineContext().isActive) {
            val rawLine = lineReader.readLine() ?: break
            val line = if (firstLine) {
                firstLine = false
                rawLine.removePrefix("\uFEFF")
            } else {
                rawLine
            }

            if (line.isEmpty()) {
                if (dataLines.isNotEmpty()) {
                    val event = eventName.ifEmpty { DEFAULT_EVENT_NAME }
                    val payload = dataLines.joinToString("\n")
                    eventName = ""
                    dataLines.clear()
                    parseFrame(event, payload)?.let { emit(it) }
                } else {
                    eventName = ""
                }
                continue
            }

            if (line.startsWith(":")) continue

            val colon = line.indexOf(':')
            val field = if (colon == -1) line else line.substring(0, colon)
            var value = if (colon == -1) "" else line.substring(colon + 1)
            if (value.startsWith(" ")) {
                value = value.substring(1)
            }
            when (field) {
                "event" -> eventName = value
                "data" -> dataLines += value
            }
        }
    }.flowOn(ioDispatcher)

    override suspend fun collect(collector: FlowCollector<SseFrame>) {
        delegate.collect(collector)
    }

    private class LineReader(private val source: BufferedSource) {
        private var pendingCr = false

        fun readLine(): String? {
            val bytes = ByteArrayBuilder()
            var sawAnyByte = false
            while (true) {
                val b = try {
                    source.readByte().toInt() and 0xFF
                } catch (_: EOFException) {
                    return if (!sawAnyByte) null else bytes.toUtf8String()
                }
                if (pendingCr) {
                    pendingCr = false
                    if (b == '\n'.code) {
                        continue
                    }
                }
                sawAnyByte = true
                when (b) {
                    '\n'.code -> return bytes.toUtf8String()
                    '\r'.code -> {
                        pendingCr = true
                        return bytes.toUtf8String()
                    }
                    else -> bytes.append(b.toByte())
                }
            }
        }
    }

    private class ByteArrayBuilder {
        private var buf = ByteArray(64)
        private var size = 0

        fun append(value: Byte) {
            if (size == buf.size) {
                buf = buf.copyOf(buf.size * 2)
            }
            buf[size++] = value
        }

        fun toUtf8String(): String = String(buf, 0, size, Charsets.UTF_8)
    }

    companion object {
        private const val DEFAULT_EVENT_NAME = "message"
        private val json = Json { ignoreUnknownKeys = true }

        internal fun parseFrame(event: String, rawData: String): SseFrame? {
            val element = runCatching { json.parseToJsonElement(rawData) }.getOrNull() as? JsonObject
                ?: return null
            val keyElement = element["key"] ?: return SseFrame(event = event, key = null)
            if (keyElement is JsonNull) {
                return SseFrame(event = event, key = null)
            }
            val primitive = keyElement as? JsonPrimitive ?: return null
            if (!primitive.isString) return null
            return SseFrame(event = event, key = primitive.content)
        }
    }
}
