package vn.unicom.thi360.core.push

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import vn.unicom.thi360.Thi360Application

@RunWith(RobolectricTestRunner::class)
class FirebaseInitializerTest {

    @Test
    fun disabledConfigNeverCallsSdk() {
        val context = ApplicationProvider.getApplicationContext<Thi360Application>()
        val calls = AtomicInteger(0)
        val sdk = object : FirebaseSdkAdapter {
            override fun hasInitializedApp(context: Context): Boolean {
                calls.incrementAndGet()
                return false
            }

            override fun initializeApp(context: Context, config: FirebaseConfig) {
                calls.incrementAndGet()
            }
        }
        val initializer = FirebaseInitializer(
            config = FirebaseConfig(
                pushEnabled = false,
                projectId = "",
                applicationId = "",
                apiKey = "",
                gcmSenderId = "",
            ),
            sdkAdapter = sdk,
        )

        assertFalse(initializer.isPushEnabled)
        assertFalse(initializer.initializeIfEnabled(context))
        assertEquals(0, calls.get())
    }

    @Test
    fun incompleteEnabledConfigNeverCallsSdk() {
        val context = ApplicationProvider.getApplicationContext<Thi360Application>()
        val calls = AtomicInteger(0)
        val sdk = object : FirebaseSdkAdapter {
            override fun hasInitializedApp(context: Context): Boolean = false
            override fun initializeApp(context: Context, config: FirebaseConfig) {
                calls.incrementAndGet()
            }
        }
        val initializer = FirebaseInitializer(
            config = FirebaseConfig(
                pushEnabled = true,
                projectId = "thi360-gia",
                applicationId = "",
                apiKey = "gia-khong-phai-khoa",
                gcmSenderId = "",
            ),
            sdkAdapter = sdk,
        )

        assertFalse(initializer.isPushEnabled)
        assertFalse(initializer.initializeIfEnabled(context))
        assertEquals(0, calls.get())
    }

    @Test
    fun validConfigInitializesExactlyOnceAndPassesOptions() {
        val context = ApplicationProvider.getApplicationContext<Thi360Application>()
        val initCalls = AtomicInteger(0)
        val capturedConfig = AtomicReference<FirebaseConfig?>(null)
        val sdk = object : FirebaseSdkAdapter {
            private var already = false
            override fun hasInitializedApp(context: Context): Boolean = already
            override fun initializeApp(context: Context, config: FirebaseConfig) {
                initCalls.incrementAndGet()
                capturedConfig.set(config)
                already = true
            }
        }
        val expected = FirebaseConfig(
            pushEnabled = true,
            projectId = "thi360-gia",
            applicationId = "1:000000000000:android:0000000000000000",
            apiKey = "gia-khong-phai-khoa",
            gcmSenderId = "000000000000",
        )
        val initializer = FirebaseInitializer(config = expected, sdkAdapter = sdk)

        assertTrue(initializer.isPushEnabled)
        assertTrue(initializer.initializeIfEnabled(context))
        assertTrue(initializer.initializeIfEnabled(context))
        assertEquals(1, initCalls.get())
        assertEquals(expected, capturedConfig.get())
        assertFalse(expected.toString().contains("gia-khong-phai-khoa"))
    }

    @Test
    fun alreadyInitializedAppIsNotInitializedAgain() {
        val context = ApplicationProvider.getApplicationContext<Thi360Application>()
        val initCalls = AtomicInteger(0)
        val captured = AtomicReference<FirebaseConfig?>(null)
        val sdk = object : FirebaseSdkAdapter {
            override fun hasInitializedApp(context: Context): Boolean = true
            override fun initializeApp(context: Context, config: FirebaseConfig) {
                initCalls.incrementAndGet()
                captured.set(config)
            }
        }
        val initializer = FirebaseInitializer(
            config = FirebaseConfig(
                pushEnabled = true,
                projectId = "thi360-gia",
                applicationId = "1:000000000000:android:0000000000000000",
                apiKey = "gia-khong-phai-khoa",
                gcmSenderId = "000000000000",
            ),
            sdkAdapter = sdk,
        )

        assertTrue(initializer.initializeIfEnabled(context))
        assertEquals(0, initCalls.get())
        assertNull(captured.get())
    }
}
