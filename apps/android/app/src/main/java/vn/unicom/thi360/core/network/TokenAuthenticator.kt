package vn.unicom.thi360.core.network

import java.io.IOException
import kotlinx.coroutines.runBlocking
import okhttp3.Authenticator
import okhttp3.Request
import okhttp3.Response
import okhttp3.Route
import vn.unicom.thi360.core.realtime.PrincipalStore
import vn.unicom.thi360.core.session.RefreshOutcome
import vn.unicom.thi360.core.session.TokenRefresher

class TransientAuthRefreshException(message: String) : IOException(message)

class TokenAuthenticator(
    private val tokenRefresher: TokenRefresher,
    private val principalStore: PrincipalStore? = null,
    private val sessionIdProvider: (() -> Long)? = null,
) : Authenticator {

    @Throws(IOException::class)
    override fun authenticate(route: Route?, response: Response): Request? {
        if (PublicAuthPaths.isPublic(response.request.url.encodedPath)) {
            return null
        }
        if (responseCount(response) >= MAX_AUTH_RETRIES) {
            return null
        }

        val failedToken = AuthHeaderInterceptor.extractBearerToken(
            response.request.header(AuthHeaderInterceptor.HEADER_AUTHORIZATION),
        ) ?: return null

        val stamp = response.request.tag(SessionRequestStamp::class.java) ?: return null
        if (!stamp.hadBearerToken || isSessionChanged(stamp)) {
            return null
        }

        val outcome = runBlocking {
            tokenRefresher.refreshSession(
                failedAccessToken = failedToken,
                expectedSessionId = stamp.sessionId,
            )
        }
        return when (outcome) {
            is RefreshOutcome.Refreshed -> {
                if (isSessionChanged(stamp)) {
                    null
                } else {
                    response.request.newBuilder()
                        .header(
                            AuthHeaderInterceptor.HEADER_AUTHORIZATION,
                            "${AuthHeaderInterceptor.BEARER_PREFIX}${outcome.tokens.accessToken}",
                        )
                        .build()
                }
            }

            RefreshOutcome.Offline -> throw TransientAuthRefreshException("Session refresh offline")
            RefreshOutcome.TransientFailure ->
                throw TransientAuthRefreshException("Session refresh temporarily unavailable")

            RefreshOutcome.Expired,
            RefreshOutcome.StudentOnly,
            RefreshOutcome.SignedOut,
            -> null
        }
    }

    private fun isSessionChanged(stamp: SessionRequestStamp): Boolean {
        if (principalStore != null && principalStore.epoch() != stamp.principalEpoch) {
            return true
        }
        if (sessionIdProvider != null && sessionIdProvider() != stamp.sessionId) {
            return true
        }
        return false
    }

    private fun responseCount(response: Response): Int {
        var count = 1
        var prior = response.priorResponse
        while (prior != null) {
            count++
            prior = prior.priorResponse
        }
        return count
    }

    companion object {
        private const val MAX_AUTH_RETRIES = 2
    }
}
