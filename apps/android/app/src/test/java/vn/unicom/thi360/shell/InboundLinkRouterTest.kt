package vn.unicom.thi360.shell

import android.content.Intent
import android.net.Uri
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import vn.unicom.thi360.core.session.SessionState
import vn.unicom.thi360.core.session.SignOutReason
import vn.unicom.thi360.shell.routes.InboundLinkParser
import vn.unicom.thi360.shell.routes.InboundLinkRouter

@RunWith(RobolectricTestRunner::class)
class InboundLinkRouterTest {

    @Test
    fun registeredParserDefaultsToRequiresUnlockedSessionAndQueuesUntilActive() {
        val router = InboundLinkRouter { "thi360.zone17.click" }
        val delivered = mutableListOf<String>()
        router.register(
            InboundLinkParser { uri ->
                if (uri.path == "/payment/return") {
                    { delivered += uri.getQueryParameter("order").orEmpty() }
                } else {
                    null
                }
            },
        )

        val paymentUri = Uri.parse("https://thi360.zone17.click/payment/return?order=ORD-1")

        // 1. Arrives while SignedOut -> queued in memory, not delivered yet.
        router.onSessionStateChanged(SessionState.SignedOut(SignOutReason.None))
        assertTrue(router.handleUri(paymentUri))
        assertTrue("Link must wait while SignedOut", delivered.isEmpty())

        // 2. Arrives while Locked -> still queued, not delivered yet.
        router.onSessionStateChanged(SessionState.Locked("student.demo"))
        assertTrue(router.handleUri(Uri.parse("https://thi360.zone17.click/payment/return?order=ORD-2")))
        assertTrue("Link must wait while Locked", delivered.isEmpty())

        // 3. Session unlocks -> Active -> queued actions delivered in order.
        router.onSessionStateChanged(SessionState.Active("student.demo", isOffline = false))
        assertEquals(listOf("ORD-1", "ORD-2"), delivered)

        // 4. Subsequent link while Active runs immediately.
        assertTrue(router.handleUri(Uri.parse("https://thi360.zone17.click/payment/return?order=ORD-3")))
        assertEquals(listOf("ORD-1", "ORD-2", "ORD-3"), delivered)
    }

    @Test
    fun builtInResetPasswordParserBypassesLockAndSignedOutAndClearsConsumedIntent() {
        val router = InboundLinkRouter { "thi360.zone17.click" }
        router.onSessionStateChanged(SessionState.Locked("student.locked"))

        val resetIntent = Intent(
            Intent.ACTION_VIEW,
            Uri.parse("https://thi360.zone17.click/reset-password?token=secret-tok"),
        )
        assertTrue(router.handleIntent(resetIntent))
        assertNotNull(router.activeResetOverlay.value)
        assertTrue(router.activeResetOverlay.value is vn.unicom.thi360.shell.ActiveResetOverlay.Valid)
        assertEquals(Intent.ACTION_MAIN, resetIntent.action)
        assertEquals(null, resetIntent.data)

        // Untrusted host is ignored.
        val evilIntent = Intent(
            Intent.ACTION_VIEW,
            Uri.parse("https://evil.example/reset-password?token=bad"),
        )
        assertFalse(router.handleIntent(evilIntent))
    }

    @Test
    fun notificationTapIntentQueuesLastTapWinsAndClearsOnUserLogout() {
        val router = InboundLinkRouter { "thi360.zone17.click" }
        val id1 = java.util.UUID.randomUUID()
        val id2 = java.util.UUID.randomUUID()
        val id3 = java.util.UUID.randomUUID()

        router.onSessionStateChanged(SessionState.Locked("student.locked"))
        val intent1 = Intent(Intent.ACTION_MAIN).putExtra(
            vn.unicom.thi360.core.push.PushNotificationChannel.EXTRA_NOTIFICATION_ID,
            id1.toString(),
        )
        val intent2 = Intent(Intent.ACTION_MAIN).putExtra(
            vn.unicom.thi360.core.push.PushNotificationChannel.EXTRA_NOTIFICATION_ID,
            id2.toString(),
        )
        val intent3 = Intent(Intent.ACTION_MAIN).putExtra(
            vn.unicom.thi360.core.push.PushNotificationChannel.EXTRA_NOTIFICATION_ID,
            id3.toString(),
        )

        assertTrue(router.handleIntent(intent1))
        assertTrue(router.handleIntent(intent2))
        assertTrue(router.handleIntent(intent3))
        assertEquals(id3, router.pendingNotificationTap.value?.notificationId)
        assertFalse(intent3.hasExtra(vn.unicom.thi360.core.push.PushNotificationChannel.EXTRA_NOTIFICATION_ID))

        router.onSessionStateChanged(SessionState.MustChangePassword("student.locked", isOffline = false))
        assertEquals(id3, router.pendingNotificationTap.value?.notificationId)

        router.onSessionStateChanged(SessionState.SignedOut(SignOutReason.Expired))
        assertEquals(id3, router.pendingNotificationTap.value?.notificationId)

        router.onSessionStateChanged(SessionState.SignedOut(SignOutReason.UserInitiated))
        assertEquals(null, router.pendingNotificationTap.value)
    }

    @Test
    fun consumingNotificationTapClearsExtrasAndResetsPrefixActionWithoutAffectingUriHandling() {
        val router = InboundLinkRouter { "thi360.zone17.click" }
        val id = java.util.UUID.randomUUID()
        val tapIntent = Intent(vn.unicom.thi360.core.push.PushNotificationChannel.notificationTapAction(id.toString()))
            .putExtra(vn.unicom.thi360.core.push.PushNotificationChannel.EXTRA_NOTIFICATION_ID, id.toString())
            .putExtra(vn.unicom.thi360.core.push.PushNotificationChannel.EXTRA_NOTIFICATION_KIND, "ANNOUNCEMENT")

        assertTrue(router.handleIntent(tapIntent))
        assertEquals(id, router.pendingNotificationTap.value?.notificationId)
        assertFalse(tapIntent.hasExtra(vn.unicom.thi360.core.push.PushNotificationChannel.EXTRA_NOTIFICATION_ID))
        assertFalse(tapIntent.hasExtra(vn.unicom.thi360.core.push.PushNotificationChannel.EXTRA_NOTIFICATION_KIND))
        assertEquals(Intent.ACTION_MAIN, tapIntent.action)
        assertFalse(router.handleIntent(tapIntent))

        val resetIntent = Intent(
            Intent.ACTION_VIEW,
            Uri.parse("https://thi360.zone17.click/reset-password?token=valid-tok"),
        )
        assertTrue(router.handleIntent(resetIntent))
        assertEquals(Intent.ACTION_MAIN, resetIntent.action)
        assertEquals(null, resetIntent.data)
    }
}
