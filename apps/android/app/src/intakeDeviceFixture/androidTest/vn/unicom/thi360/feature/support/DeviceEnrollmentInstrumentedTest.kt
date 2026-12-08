package vn.unicom.thi360.feature.support

import android.os.Bundle
import android.util.Base64
import androidx.test.platform.app.InstrumentationRegistry
import java.security.KeyStore
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import kotlinx.coroutines.runBlocking
import org.junit.Test
import vn.unicom.thi360.core.config.AppEnvironment
import vn.unicom.thi360.core.session.AppSessionContainer

/** Only in the test APK of the opted-in local fixture build. */
class DeviceEnrollmentInstrumentedTest {
    private fun app() = ReceiptJourney.app.also {
        check(AppEnvironment.apiBaseUrl.trimEnd('/')=="http://10.0.2.2:8080")
    }
    @Test fun reportPublicCertificate() {
        val app=app()
        AppSessionContainer.get(app)
        val pin=app.assets.open("intake-server.der").use { CertificateFactory.getInstance("X.509").generateCertificate(it) as X509Certificate }
        val store=KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val certificate=checkNotNull(store.getCertificate("intake-lease-"+pin.serialNumber.toString(16)))
        InstrumentationRegistry.getInstrumentation().sendStatus(2,Bundle().apply {
            putString("publicCertificate",Base64.encodeToString(certificate.encoded,Base64.NO_WRAP))
        })
    }
    @Test fun signInToLeasedRealm() = runBlocking {
        val session=AppSessionContainer.get(app()).sessionManager
        if(session.currentAccessToken()!=null) session.logout()
        check(session.login(ReceiptJourney.arg("fixtureUser"),ReceiptJourney.arg("fixturePassword")) ==
            vn.unicom.thi360.core.session.LoginOutcome.Authenticated) { "Ordinary test learner login did not succeed" }
        val owner=ReceiptJourney.id("expectedOwner")
        check(session.currentAccountIdOrNull()==owner.toString())
        ReceiptJourney.session(owner)
        val payload=checkNotNull(session.currentAccessToken()).split('.')[1]
        val sid=org.json.JSONObject(String(Base64.decode(payload,Base64.URL_SAFE),Charsets.UTF_8)).getString("sid")
        val digest=java.security.MessageDigest.getInstance("SHA-256").digest(sid.toByteArray())
        InstrumentationRegistry.getInstrumentation().sendStatus(2,Bundle().apply {
            putString("sessionFingerprint",digest.joinToString("") { "%02x".format(it) })
        })
        Unit
    }
}
