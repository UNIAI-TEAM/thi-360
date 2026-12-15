package vn.unicom.thi360.core.network

import java.io.IOException
import okhttp3.Interceptor
import okhttp3.Response
import vn.unicom.thi360.core.realtime.PRINCIPAL_HEADER_NAME
import vn.unicom.thi360.core.realtime.PrincipalMismatchException
import vn.unicom.thi360.core.realtime.PrincipalStore

internal data class SessionRequestStamp(
    val sessionGeneration: Long,
    val principalEpoch: Long,
)

class PrincipalInterceptor(
    private val principalStore: PrincipalStore,
    private val sessionGenerationProvider: () -> Long = { 0L },
) : Interceptor {

    @Throws(IOException::class)
    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val encodedPath = request.url.encodedPath
        if (PublicAuthPaths.isPublic(encodedPath) || isPublicCacheableRead(request.method, encodedPath)) {
            return chain.proceed(request)
        }

        val sentEpoch = principalStore.epoch()
        val sentGeneration = sessionGenerationProvider()
        val taggedRequest = request.newBuilder()
            .tag(SessionRequestStamp::class.java, SessionRequestStamp(sentGeneration, sentEpoch))
            .build()
        val response = chain.proceed(taggedRequest)

        if (principalStore.epoch() != sentEpoch || sessionGenerationProvider() != sentGeneration) {
            if (response.code == HTTP_UNAUTHORIZED && principalStore.current() == null) {
                return response
            }
            response.close()
            throw PrincipalMismatchException(staleEpoch = true)
        }

        val received = response.header(PRINCIPAL_HEADER_NAME)?.trim()?.takeIf { it.isNotEmpty() }
        val expected = principalStore.current()
        if (received != null && expected != null && received != expected) {
            response.close()
            principalStore.reportMismatch()
            throw PrincipalMismatchException(staleEpoch = false)
        }

        return response
    }

    companion object {
        private const val HTTP_UNAUTHORIZED = 401

        internal fun isPublicCacheableRead(method: String, encodedPath: String): Boolean {
            if (!method.equals("GET", ignoreCase = true) && !method.equals("HEAD", ignoreCase = true)) {
                return false
            }
            val segments = encodedPath.trimEnd('/').split('/').filter { it.isNotEmpty() }
            if (segments.size == 3 && segments[0] == "api" && segments[1] == "v1" && segments[2] == "appearance") {
                return true
            }
            return segments.size >= 4 &&
                segments[0] == "api" &&
                segments[1] == "v1" &&
                segments[2] == "public" &&
                segments[3] == "storefront"
        }
    }
}
