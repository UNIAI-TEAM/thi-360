package vn.unicom.thi360.shell

import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import vn.unicom.thi360.core.session.SessionState
import vn.unicom.thi360.core.session.SignOutReason
import vn.unicom.thi360.shell.routes.InboundLinkRouter

@RunWith(RobolectricTestRunner::class)
class AppLifecycleHooksTest {

    @Test
    fun foregroundRunsOnEveryReturnOnlyWhenActiveAndUnlocked() {
        val router = InboundLinkRouter { "thi360.zone17.click" }
        var foregroundRuns = 0
        router.onForeground { foregroundRuns++ }

        // 1. SignedOut: the hook does not run.
        router.onSessionStateChanged(SessionState.SignedOut(SignOutReason.None))
        router.notifyForegroundReturn()
        assertEquals(0, foregroundRuns)

        // 2. Locked: foreground defers until unlocked.
        router.onSessionStateChanged(SessionState.Locked("student.demo"))
        router.notifyForegroundReturn()
        assertEquals(0, foregroundRuns)

        // 3. Unlocks to Active -> deferred foreground runs immediately.
        router.onSessionStateChanged(SessionState.Active("student.demo", isOffline = false))
        assertEquals(1, foregroundRuns)

        // 4. Each subsequent foreground return while Active runs foreground hook again.
        router.notifyForegroundReturn()
        router.notifyForegroundReturn()
        assertEquals(3, foregroundRuns)

        // 5. Returning to foreground while Locked defers until unlock, then runs once.
        router.onSessionStateChanged(SessionState.Locked("student.demo"))
        router.notifyForegroundReturn()
        assertEquals(3, foregroundRuns)
        router.onSessionStateChanged(SessionState.Active("student.demo", isOffline = false))
        assertEquals(4, foregroundRuns)
    }
}
