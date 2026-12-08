package vn.unicom.thi360.core.network

import java.io.IOException
import java.util.ServiceConfigurationError
import java.util.ServiceLoader
import android.content.Context
import okhttp3.HttpUrl
import okhttp3.Interceptor
import okhttp3.Response
import retrofit2.Invocation
import vn.unicom.thi360.core.network.generated.api.AuthApi
import vn.unicom.thi360.core.network.generated.api.EvidenceControllerApi
import vn.unicom.thi360.core.network.generated.api.MySupportControllerApi

/** Supplied by a provisioned authority/holder integration. Each presentation is single use. */
fun interface NativeClientPresentation {
    fun forRequest(request: okhttp3.Request): String?
}

/** Implemented by the enrollment integration bundled in a signed application variant, if any. */
fun interface NativeClientEnrollment {
    fun forOrigin(application: Context, origin: HttpUrl): NativeClientPresentation?
}

internal fun packagedPresentation(application: Context, origin: HttpUrl): NativeClientPresentation? =
    try {
        // Only APK classpath providers are eligible. No class or issuer is selected by a URL,
        // intent, account input, or instrumentation argument. Ambiguous configuration stays closed.
        ServiceLoader.load(NativeClientEnrollment::class.java, NativeClientEnrollment::class.java.classLoader)
            .singleOrNull()?.forOrigin(application, origin)
    } catch (_: ServiceConfigurationError) {
        null
    } catch (_: Exception) {
        null
    }

/**
 * A support call stopped before sending because no presentation was available. It is a
 * [java.net.ProtocolException] so OkHttp never treats it as recoverable and never asks the
 * single-use presenter again on the same call.
 */
internal sealed class SupportPresentationFailure(message: String, cause: Throwable?) : java.net.ProtocolException(message) {
    init { initCause(cause) }
}

/** The support channel cannot present this client; unlike lost connectivity, support stays closed. */
internal class SupportPresentationUnavailable(cause: Throwable? = null) :
    SupportPresentationFailure("Support presentation unavailable", cause)

/** The presenter could not reach its issuer: the device is offline like for any other call. */
internal class SupportIssuerUnreachable(cause: Throwable) : SupportPresentationFailure("Support issuer unreachable", cause)

internal class PresentationInterceptor(
    private val origin: HttpUrl,
    private val presenter: NativeClientPresentation?,
) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val url = request.url
        val method = request.tag(Invocation::class.java)?.method()
        val support = method?.declaringClass == MySupportControllerApi::class.java ||
            method?.declaringClass == EvidenceControllerApi::class.java
        val auth = method?.declaringClass == AuthApi::class.java &&
            method.name in setOf(AuthApi::mobileLogin.name, AuthApi::mobileRefresh.name)
        if (!support && !auth) return chain.proceed(request)
        if (url != chain.call().request().url || url.scheme != origin.scheme || url.host != origin.host || url.port != origin.port) throw IOException("Origin changed")
        val proof = try {
            presenter?.forRequest(request)
        } catch (unavailable: Exception) {
            // A failing provider must not crash the dispatcher. A provider that cannot reach its issuer
            // is offline like any other call; every other failure means the channel is unavailable.
            if (support) throw if (unavailable.isConnectivity()) SupportIssuerUnreachable(unavailable) else SupportPresentationUnavailable(unavailable)
            null // Login and refresh also serve users whose intake channel is unavailable.
        }
        if (support && proof.isNullOrBlank()) throw SupportPresentationUnavailable()
        val builder = request.newBuilder().removeHeader("Thi360-Client-Proof")
        if (!proof.isNullOrBlank()) builder.header("Thi360-Client-Proof", proof)
        return chain.proceed(builder.build())
    }
}

private fun Exception.isConnectivity() =
    this is java.net.SocketException || this is java.net.UnknownHostException || this is java.io.InterruptedIOException
