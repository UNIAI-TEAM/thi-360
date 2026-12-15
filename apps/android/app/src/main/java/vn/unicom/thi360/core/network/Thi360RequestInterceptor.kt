package vn.unicom.thi360.core.network

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.zip.GZIPInputStream
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Interceptor
import okhttp3.Request
import okhttp3.Response
import okio.Buffer

class Thi360RequestInterceptor(
    allowedBaseUrl: String,
    private val appBuildInfo: AppBuildInfo = AppBuildInfo.fromBuildConfig(),
    private val apiErrorCodes: ApiErrorCodes? = null,
    private val platform: String = PLATFORM_ANDROID,
) : Interceptor {

    private val allowedOrigin: Origin? = allowedBaseUrl.toHttpUrlOrNull()?.let { url ->
        Origin(scheme = url.scheme, host = url.host, port = url.port)
    }

    override fun intercept(chain: Interceptor.Chain): Response {
        val original = chain.request()
        val isAllowedOrigin = allowedOrigin?.matches(original.url) == true
        if (isAllowedOrigin) {
            rejectUnknownPlaceholderPayload(original)
        }
        val builder = original.newBuilder()
        if (isAllowedOrigin) {
            builder
                .header(HEADER_PLATFORM, platform)
                .header(HEADER_APP_BUILD, appBuildInfo.build.toString())
                .header(HEADER_APP_VERSION, appBuildInfo.version)
        } else {
            // Strip headers on cross-origin hops (including HTTP redirects from Thi360 to external hosts).
            builder
                .removeHeader(HEADER_PLATFORM)
                .removeHeader(HEADER_APP_BUILD)
                .removeHeader(HEADER_APP_VERSION)
        }

        val response = chain.proceed(builder.build())
        if (isAllowedOrigin && !response.isSuccessful && apiErrorCodes != null) {
            inspectErrorCode(response)?.let(apiErrorCodes::emit)
        }
        return response
    }

    private fun inspectErrorCode(response: Response): String? = try {
        val peeked = response.peekBody(MAX_ERROR_PEEK_BYTES)
        val rawBody = if (response.header("Content-Encoding").equals("gzip", ignoreCase = true)) {
            decompressGzipBounded(peeked.bytes(), MAX_ERROR_PEEK_BYTES.toInt())
        } else {
            peeked.string()
        }
        ApiErrorParser.parse(rawBody)?.code?.trim()?.takeIf { it.isNotEmpty() }
    } catch (_: Exception) {
        null
    }

    private fun rejectUnknownPlaceholderPayload(request: Request) {
        val url = request.url
        if (url.pathSegments.any { it.equals(UNKNOWN_OPENAPI_SENTINEL, ignoreCase = true) }) {
            throw IOException("Refusing to send unknown OpenAPI placeholder in request path")
        }
        for (i in 0 until url.querySize) {
            val name = url.queryParameterName(i)
            if (name !in ENUM_QUERY_PARAM_NAMES) continue
            val value = url.queryParameterValue(i) ?: continue
            if (value.equals(UNKNOWN_OPENAPI_SENTINEL, ignoreCase = true)) {
                throw IOException("Refusing to send unknown OpenAPI placeholder in query parameter")
            }
        }
        val body = request.body ?: return
        val mediaType = body.contentType()
        val isJson = mediaType != null &&
            mediaType.subtype.contains("json", ignoreCase = true)
        if (!isJson || body.isOneShot()) return
        val contentLength = runCatching { body.contentLength() }.getOrDefault(-1L)
        if (contentLength !in 0L..MAX_REQUEST_INSPECT_BYTES) return
        val buffer = Buffer()
        body.writeTo(buffer)
        val parsed = runCatching { Json.parseToJsonElement(buffer.readUtf8()) }.getOrNull() ?: return
        if (containsUnknownEnumField(parsed)) {
            throw IOException("Refusing to send unknown OpenAPI placeholder in request body")
        }
    }

    private fun containsUnknownEnumField(element: JsonElement): Boolean = when (element) {
        is JsonObject -> element.entries.any { (key, value) ->
            (key in ENUM_BODY_FIELD_NAMES && isUnknownSentinelValue(value)) ||
                containsUnknownEnumField(value)
        }
        is JsonArray -> element.any { containsUnknownEnumField(it) }
        else -> false
    }

    private fun isUnknownSentinelValue(element: JsonElement): Boolean = when (element) {
        is JsonPrimitive -> element.isString && element.content.equals(UNKNOWN_OPENAPI_SENTINEL, ignoreCase = true)
        is JsonArray -> element.any { isUnknownSentinelValue(it) }
        else -> false
    }

    private data class Origin(
        val scheme: String,
        val host: String,
        val port: Int,
    ) {
        fun matches(url: HttpUrl): Boolean =
            scheme.equals(url.scheme, ignoreCase = true) &&
                host.equals(url.host, ignoreCase = true) &&
                port == url.port
    }

    companion object {
        const val HEADER_PLATFORM = "Thi360-Platform"
        const val HEADER_APP_BUILD = "Thi360-App-Build"
        const val HEADER_APP_VERSION = "Thi360-App-Version"
        const val PLATFORM_ANDROID = "ANDROID"
        private const val UNKNOWN_OPENAPI_SENTINEL = "unknown_default_open_api"
        private const val MAX_REQUEST_INSPECT_BYTES = 1024L * 1024L
        private const val MAX_ERROR_PEEK_BYTES = 64L * 1024L

        internal val ENUM_QUERY_PARAM_NAMES = setOf(
            "state",
            "kind",
            "format",
            "sort",
        )

        internal val ENUM_BODY_FIELD_NAMES = setOf(
            "state",
            "category",
            "kind",
            "platform",
            "apnsEnvironment",
            "appLocale",
        )

        private fun decompressGzipBounded(compressed: ByteArray, maxBytes: Int): String? {
            if (compressed.isEmpty()) return null
            GZIPInputStream(ByteArrayInputStream(compressed)).use { gzip ->
                val out = ByteArrayOutputStream()
                val buf = ByteArray(1024)
                var total = 0
                while (total < maxBytes) {
                    val toRead = minOf(buf.size, maxBytes - total)
                    val read = gzip.read(buf, 0, toRead)
                    if (read <= 0) break
                    out.write(buf, 0, read)
                    total += read
                }
                return out.toString(Charsets.UTF_8.name())
            }
        }
    }
}
