package vn.unicom.thi360.core.network

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.GZIPInputStream
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Interceptor
import okhttp3.Response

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
        private const val MAX_ERROR_PEEK_BYTES = 64L * 1024L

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
