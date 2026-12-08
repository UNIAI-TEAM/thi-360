package vn.unicom.thi360.intakefixture

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import okhttp3.HttpUrl
import okhttp3.Request
import org.json.JSONObject
import retrofit2.Invocation
import java.io.IOException
import java.net.URL
import java.net.Socket
import java.security.*
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.security.spec.ECGenParameterSpec
import javax.net.ssl.*
import vn.unicom.thi360.core.network.NativeClientEnrollment
import vn.unicom.thi360.core.network.NativeClientPresentation
import vn.unicom.thi360.core.network.generated.model.MobileLoginRequest
import vn.unicom.thi360.core.network.generated.model.MobileRefreshRequest

/** Compiled only into the opted-in emulator APK. The issuer receives no password or bearer token. */
class DeviceEnrollment : NativeClientEnrollment {
    override fun forOrigin(application: Context, origin: HttpUrl): NativeClientPresentation? {
        if (application.packageName != "vn.unicom.thi360" || origin.toString() != "http://10.0.2.2:8080/") return null
        val server = application.assets.open("intake-server.der").use {
            CertificateFactory.getInstance("X.509").generateCertificate(it) as X509Certificate
        }
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val alias = "intake-lease-" + server.serialNumber.toString(16)
        if (!ks.containsAlias(alias)) {
            val spec = KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_SIGN or KeyProperties.PURPOSE_VERIFY)
                .setAlgorithmParameterSpec(ECGenParameterSpec("secp256r1"))
                // Conscrypt signs an already-hashed TLS CertificateVerify with the Keystore
                // key. Application JWS still uses SHA256withECDSA; the key cannot be exported.
                .setDigests(KeyProperties.DIGEST_NONE, KeyProperties.DIGEST_SHA256,
                    KeyProperties.DIGEST_SHA384, KeyProperties.DIGEST_SHA512).build()
            KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC,"AndroidKeyStore").run { initialize(spec); generateKeyPair() }
        }
        val key = ks.getKey(alias,null) as PrivateKey
        val cert = ks.getCertificate(alias) as X509Certificate
        val client = object : X509ExtendedKeyManager() {
            override fun getPrivateKey(a: String?) = if (a == alias) key else null
            override fun getCertificateChain(a: String?) = if (a == alias) arrayOf(cert) else null
            override fun getClientAliases(type: String?, issuers: Array<out Principal>?) = if (type == "EC") arrayOf(alias) else null
            override fun chooseClientAlias(types: Array<out String>?, issuers: Array<out Principal>?, socket: Socket?) =
                select(types)
            override fun chooseEngineClientAlias(types:Array<out String>?,issuers:Array<out Principal>?,engine:SSLEngine?) = select(types)
            private fun select(types:Array<out String>?):String? = alias.takeIf { types?.contains("EC") == true }
            override fun getServerAliases(type: String?, issuers: Array<out Principal>?): Array<String>? = null
            override fun chooseServerAlias(type: String?, issuers: Array<out Principal>?, socket: Socket?): String? = null
        }
        val trusted = KeyStore.getInstance(KeyStore.getDefaultType()).apply { load(null); setCertificateEntry("fixture",server) }
        val tm = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).apply { init(trusted) }
        val tls = SSLContext.getInstance("TLS").apply { init(arrayOf(client),tm.trustManagers,null) }
        return NativeClientPresentation { request -> present(request,key,tls) }
    }

    private fun present(request: Request, key: PrivateKey, tls: SSLContext): String? {
        val path = request.url.encodedPath
        val fields = JSONObject().put("method",request.method).put("path",path)
        val argument = request.tag(Invocation::class.java)?.arguments()?.firstOrNull()
        if (argument is MobileLoginRequest) {
            fields.put("identifier",argument.identifier)
        } else {
            val token = if (argument is MobileRefreshRequest) argument.refreshToken else
                request.header("Authorization")?.removePrefix("Bearer ") ?: return null
            val part = token.split('.').getOrNull(1) ?: return null
            val sid = JSONObject(String(Base64.decode(part,Base64.URL_SAFE), Charsets.UTF_8)).optString("sid")
            if (sid.isBlank()) return null
            fields.put("sid",sid)
        }
        val c = URL("https://10.0.2.2:23841/presentation").openConnection() as HttpsURLConnection
        try {
            c.sslSocketFactory=tls.socketFactory
            c.instanceFollowRedirects=false; c.connectTimeout=5000; c.readTimeout=5000
            c.requestMethod="POST"; c.doOutput=true
            c.setRequestProperty("Content-Type","application/json")
            c.outputStream.use { it.write(fields.toString().toByteArray(Charsets.UTF_8)) }
            if (c.responseCode!=200) throw IOException("Test enrollment unavailable ("+c.responseCode+")")
            val assertion=c.inputStream.bufferedReader().use { it.readText() }
            require(assertion.length in 64..4096 && assertion.split('.').size==3)
            val content=encode("""{"alg":"ES256"}""".toByteArray())+"."+encode(assertion.toByteArray(Charsets.US_ASCII))
            val der=Signature.getInstance("SHA256withECDSA").run { initSign(key);update(content.toByteArray(Charsets.US_ASCII));sign() }
            return content+"."+encode(rawSignature(der))
        } finally { c.disconnect() }
    }

    private fun encode(b:ByteArray)=Base64.encodeToString(b,Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
    private fun rawSignature(d:ByteArray):ByteArray {
        var i=0
        fun next()=d[i++].toInt() and 255
        require(next()==48 && next()==d.size-2)
        val raw=ByteArray(64)
        for (offset in listOf(0,32)) {
            require(next()==2)
            var size=next(); require(size in 1..33)
            if(size==33){require(next()==0);size--}
            d.copyInto(raw,offset+32-size,i,i+size);i+=size
        }
        require(i==d.size)
        return raw
    }
}
