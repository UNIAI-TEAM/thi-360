package vn.unicom.thi360.core.image

import android.content.Context
import coil3.ImageLoader
import coil3.memory.MemoryCache
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.request.CachePolicy
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Authenticator
import okhttp3.CacheControl
import okhttp3.Dispatcher
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.Route
import vn.unicom.thi360.core.network.ApiErrorCodes
import vn.unicom.thi360.core.network.AppBuildInfo
import vn.unicom.thi360.core.network.AuthHeaderInterceptor
import vn.unicom.thi360.core.network.PrincipalInterceptor
import vn.unicom.thi360.core.network.SessionRequestStamp
import vn.unicom.thi360.core.network.Thi360RequestInterceptor
import vn.unicom.thi360.core.network.Thi360SessionStack
import vn.unicom.thi360.core.network.TokenAuthenticator
import vn.unicom.thi360.core.realtime.PrincipalStore
import vn.unicom.thi360.core.session.SessionCleanup
import vn.unicom.thi360.core.session.SessionRequestSnapshot
import vn.unicom.thi360.core.session.TokenRefresher

internal class HostScopedBearerInterceptor(
    private val apiHost: String,
    private val sessionSnapshotProvider: () -> SessionRequestSnapshot,
) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val original = chain.request()
        val builder = original.newBuilder().removeHeader(AuthHeaderInterceptor.HEADER_AUTHORIZATION)
        if (isAuthenticatedApiHostRequest(apiHost, original.url.host, original.url.encodedPath)) {
            val snapshot = sessionSnapshotProvider()
            val token = snapshot.accessToken?.takeIf { it.isNotBlank() }
            if (token != null) {
                builder.header(
                    AuthHeaderInterceptor.HEADER_AUTHORIZATION,
                    "${AuthHeaderInterceptor.BEARER_PREFIX}$token",
                )
            }
            builder.tag(
                SessionRequestStamp::class.java,
                SessionRequestStamp(
                    sessionId = snapshot.sessionId,
                    principalEpoch = snapshot.principalEpoch,
                    hadBearerToken = token != null,
                ),
            )
        }
        return chain.proceed(builder.build())
    }

    companion object {
        internal const val PUBLIC_API_PATH_PREFIX = "/api/v1/public/"

        internal fun isAuthenticatedApiHostRequest(
            apiHost: String,
            host: String,
            encodedPath: String,
        ): Boolean = host.equals(apiHost, ignoreCase = true) &&
            !encodedPath.startsWith(PUBLIC_API_PATH_PREFIX)
    }
}

internal class HostScopedPrincipalInterceptor(
    private val apiHost: String,
    private val delegate: PrincipalInterceptor,
) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val url = chain.request().url
        if (!HostScopedBearerInterceptor.isAuthenticatedApiHostRequest(apiHost, url.host, url.encodedPath)) {
            return chain.proceed(chain.request())
        }
        return delegate.intercept(chain)
    }
}

internal class HostScopedTokenAuthenticator(
    private val apiHost: String,
    private val delegate: TokenAuthenticator,
) : Authenticator {
    override fun authenticate(route: Route?, response: Response): Request? {
        val url = response.request.url
        if (!HostScopedBearerInterceptor.isAuthenticatedApiHostRequest(apiHost, url.host, url.encodedPath)) {
            return null
        }
        return delegate.authenticate(route, response)
    }
}

sealed interface BinaryImageFetchResult {
    data class Success(val bytes: ByteArray) : BinaryImageFetchResult {
        override fun equals(other: Any?): Boolean =
            this === other || (other is Success && bytes.contentEquals(other.bytes))

        override fun hashCode(): Int = bytes.contentHashCode()
    }

    data object NotFound : BinaryImageFetchResult
    data object Failed : BinaryImageFetchResult
}

class Thi360ImageLoader(
    val imageLoader: ImageLoader,
    val okHttpClient: OkHttpClient,
    private val cleanupRegistration: AutoCloseable? = null,
) : AutoCloseable {

    fun clearMemoryCache() {
        imageLoader.memoryCache?.clear()
    }

    override fun close() {
        cleanupRegistration?.close()
        imageLoader.shutdown()
    }

    companion object {
        private const val HTTP_NOT_FOUND = 404

        suspend fun fetchBinaryBytes(
            client: OkHttpClient,
            url: HttpUrl,
        ): BinaryImageFetchResult {
            val request = Request.Builder()
                .url(url)
                .cacheControl(CacheControl.FORCE_NETWORK)
                .get()
                .build()
            return withContext(Dispatchers.IO) {
                try {
                    client.newCall(request).execute().use { response ->
                        when {
                            response.isSuccessful -> {
                                val bytes = response.body.bytes()
                                if (bytes.isNotEmpty()) {
                                    BinaryImageFetchResult.Success(bytes)
                                } else {
                                    BinaryImageFetchResult.Failed
                                }
                            }

                            response.code == HTTP_NOT_FOUND -> BinaryImageFetchResult.NotFound
                            else -> BinaryImageFetchResult.Failed
                        }
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: IOException) {
                    BinaryImageFetchResult.Failed
                } catch (_: Throwable) {
                    BinaryImageFetchResult.Failed
                }
            }
        }

        fun create(
            context: Context,
            apiBaseUrl: String,
            sessionStack: Thi360SessionStack,
            sessionCleanup: SessionCleanup? = null,
        ): Thi360ImageLoader = createInternal(
            context = context,
            apiBaseUrl = apiBaseUrl,
            baseOkHttpClient = sessionStack.publicOkHttpClient,
            sessionSnapshotProvider = { sessionStack.sessionManager.captureRequestSnapshot() },
            tokenRefresher = sessionStack.sessionManager,
            principalStore = sessionStack.principalStore,
            sessionIdProvider = { sessionStack.sessionManager.currentSessionId() },
            onPrincipalMismatch = { sessionId, epoch ->
                sessionStack.sessionManager.reportPrincipalMismatch(sessionId, epoch)
            },
            sessionCleanup = sessionCleanup,
        )

        fun create(
            context: Context,
            apiBaseUrl: String,
            baseOkHttpClient: OkHttpClient,
            accessTokenProvider: () -> String?,
            tokenRefresher: TokenRefresher? = null,
            sessionCleanup: SessionCleanup? = null,
            appBuildInfo: AppBuildInfo = AppBuildInfo.fromBuildConfig(),
            apiErrorCodes: ApiErrorCodes? = null,
        ): Thi360ImageLoader = createInternal(
            context = context,
            apiBaseUrl = apiBaseUrl,
            baseOkHttpClient = baseOkHttpClient,
            sessionSnapshotProvider = {
                SessionRequestSnapshot(
                    sessionId = 0L,
                    principalEpoch = 0L,
                    accessToken = accessTokenProvider()?.takeIf { it.isNotBlank() },
                )
            },
            tokenRefresher = tokenRefresher,
            principalStore = null,
            sessionIdProvider = null,
            onPrincipalMismatch = null,
            sessionCleanup = sessionCleanup,
            appBuildInfo = appBuildInfo,
            apiErrorCodes = apiErrorCodes,
        )

        private fun createInternal(
            context: Context,
            apiBaseUrl: String,
            baseOkHttpClient: OkHttpClient,
            sessionSnapshotProvider: () -> SessionRequestSnapshot,
            tokenRefresher: TokenRefresher?,
            principalStore: PrincipalStore?,
            sessionIdProvider: (() -> Long)?,
            onPrincipalMismatch: ((Long, Long) -> Boolean)?,
            sessionCleanup: SessionCleanup?,
            appBuildInfo: AppBuildInfo = AppBuildInfo.fromBuildConfig(),
            apiErrorCodes: ApiErrorCodes? = null,
        ): Thi360ImageLoader {
            val apiHost = apiBaseUrl.toHttpUrlOrNull()?.host
                ?: error("Invalid apiBaseUrl for ImageLoader: $apiBaseUrl")
            val clientBuilder = baseOkHttpClient.newBuilder()
                .dispatcher(Dispatcher())
                .cache(null)
                .addInterceptor(HostScopedBearerInterceptor(apiHost, sessionSnapshotProvider))
            if (baseOkHttpClient.networkInterceptors.none { it is Thi360RequestInterceptor } &&
                baseOkHttpClient.interceptors.none { it is Thi360RequestInterceptor }
            ) {
                clientBuilder.addNetworkInterceptor(
                    Thi360RequestInterceptor(
                        allowedBaseUrl = apiBaseUrl,
                        appBuildInfo = appBuildInfo,
                        apiErrorCodes = apiErrorCodes,
                    ),
                )
            }
            if (principalStore != null) {
                clientBuilder.addInterceptor(
                    HostScopedPrincipalInterceptor(
                        apiHost = apiHost,
                        delegate = PrincipalInterceptor(
                            principalStore = principalStore,
                            sessionIdProvider = sessionIdProvider ?: { 0L },
                            onPrincipalMismatch = onPrincipalMismatch,
                        ),
                    ),
                )
            }
            if (tokenRefresher != null) {
                clientBuilder.authenticator(
                    HostScopedTokenAuthenticator(
                        apiHost = apiHost,
                        delegate = TokenAuthenticator(
                            tokenRefresher = tokenRefresher,
                            principalStore = principalStore,
                            sessionIdProvider = sessionIdProvider,
                        ),
                    ),
                )
            }
            val imageOkHttpClient = clientBuilder.build()

            val coilLoader = ImageLoader.Builder(context.applicationContext)
                .components {
                    add(OkHttpNetworkFetcherFactory(callFactory = { imageOkHttpClient }))
                }
                .memoryCache {
                    MemoryCache.Builder()
                        .maxSizePercent(context.applicationContext, 0.20)
                        .build()
                }
                .diskCache(null)
                .diskCachePolicy(CachePolicy.DISABLED)
                .build()

            val registration = sessionCleanup?.register {
                coilLoader.memoryCache?.clear()
            }

            return Thi360ImageLoader(
                imageLoader = coilLoader,
                okHttpClient = imageOkHttpClient,
                cleanupRegistration = registration,
            )
        }
    }
}
