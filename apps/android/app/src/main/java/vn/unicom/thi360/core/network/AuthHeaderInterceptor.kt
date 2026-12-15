package vn.unicom.thi360.core.network

import okhttp3.Interceptor
import okhttp3.Response
import vn.unicom.thi360.core.session.SessionRequestSnapshot

object PublicAuthPaths {
    private val paths = setOf(
        "/api/v1/auth/mobile/login",
        "/api/v1/auth/mobile/refresh",
        "/api/v1/auth/mobile/logout",
        "/api/v1/auth/mobile/register/verify",
        "/api/v1/auth/register",
        "/api/v1/auth/register/resend",
        "/api/v1/auth/password/forgot",
        "/api/v1/auth/password/reset",
    )

    fun isPublic(encodedPath: String): Boolean = encodedPath in paths
}

class AuthHeaderInterceptor private constructor(
    private val snapshotHolder: SnapshotProviderHolder,
) : Interceptor {

    private class SnapshotProviderHolder(
        val provide: () -> SessionRequestSnapshot,
    )

    constructor(accessTokenProvider: () -> String?) : this(
        SnapshotProviderHolder {
            SessionRequestSnapshot(
                sessionId = 0L,
                principalEpoch = 0L,
                accessToken = accessTokenProvider()?.takeIf { it.isNotBlank() },
            )
        },
    )

    override fun intercept(chain: Interceptor.Chain): Response {
        val original = chain.request()
        if (PublicAuthPaths.isPublic(original.url.encodedPath)) {
            return chain.proceed(original)
        }
        val existingAuth = original.header(HEADER_AUTHORIZATION)
        val snapshot = snapshotHolder.provide()
        val builder = original.newBuilder()
        val hadBearerToken: Boolean
        if (existingAuth != null) {
            hadBearerToken = hasValidBearerHeader(existingAuth)
        } else {
            val token = snapshot.accessToken?.takeIf { it.isNotBlank() }
            if (token != null) {
                builder.header(HEADER_AUTHORIZATION, "$BEARER_PREFIX$token")
                hadBearerToken = true
            } else {
                hadBearerToken = false
            }
        }
        builder.tag(
            SessionRequestStamp::class.java,
            SessionRequestStamp(
                sessionId = snapshot.sessionId,
                principalEpoch = snapshot.principalEpoch,
                hadBearerToken = hadBearerToken,
            ),
        )
        return chain.proceed(builder.build())
    }

    companion object {
        const val HEADER_AUTHORIZATION = "Authorization"
        const val BEARER_PREFIX = "Bearer "

        fun fromSessionSnapshot(
            sessionSnapshotProvider: () -> SessionRequestSnapshot,
        ): AuthHeaderInterceptor = AuthHeaderInterceptor(
            SnapshotProviderHolder(sessionSnapshotProvider),
        )

        internal fun extractBearerToken(headerValue: String?): String? {
            if (headerValue == null || !headerValue.startsWith(BEARER_PREFIX)) return null
            return headerValue.removePrefix(BEARER_PREFIX).takeIf { it.isNotBlank() }
        }

        internal fun hasValidBearerHeader(headerValue: String?): Boolean =
            extractBearerToken(headerValue) != null
    }
}
