package vn.unicom.thi360.feature.account.avatar

import android.graphics.Bitmap
import android.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import vn.unicom.thi360.core.network.ApiResult
import vn.unicom.thi360.feature.account.AccountProfileStore
import vn.unicom.thi360.feature.account.AvatarFocus
import vn.unicom.thi360.feature.account.AvatarFocusUpdateResult
import vn.unicom.thi360.feature.account.AvatarSourceFetchResult
import vn.unicom.thi360.feature.account.PreparedAvatar
import vn.unicom.thi360.feature.account.ProfileDraftViewModel
import vn.unicom.thi360.feature.account.ProfileGateway
import vn.unicom.thi360.feature.account.UserProfile

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class AvatarEditorHostViewModelTest {

    private val testDispatcher = StandardTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
    }

    @After
    fun tearDown() {
        AvatarEditorHostViewModel.clearAllActiveHosts()
        Dispatchers.resetMain()
    }

    private fun sampleProfile(
        username: String = "student.a",
        assetId: String = "00000000-0000-7000-8000-000000000001",
        sourceUrl: String = "/api/v1/me/avatar/source/00000000-0000-7000-8000-000000000002",
        focus: AvatarFocus = AvatarFocus(0.25, 0.75),
    ) = UserProfile(
        username = username,
        fullName = "Học viên $username",
        email = "$username@thi360.vn",
        emailVerified = true,
        avatarAssetId = assetId,
        avatarUrl = "/api/v1/avatars/$assetId",
        avatarSourceUrl = sourceUrl,
        avatarFocus = focus,
    )

    private fun fakeBitmap(): Bitmap = Bitmap.createBitmap(64, 128, Bitmap.Config.ARGB_8888).apply {
        eraseColor(Color.BLUE)
    }

    private class FakeHostGateway(
        var fetchHandler: suspend () -> ApiResult<UserProfile> = { ApiResult.NetworkFailure(RuntimeException("offline")) },
        var sourceHandler: suspend (String) -> AvatarSourceFetchResult = { AvatarSourceFetchResult.Success(byteArrayOf(1, 2, 3)) },
        var updateFocusHandler: suspend (String, AvatarFocus) -> AvatarFocusUpdateResult = { _, _ -> AvatarFocusUpdateResult.Unknown },
    ) : ProfileGateway {
        override suspend fun fetch(): ApiResult<UserProfile> = fetchHandler()
        override suspend fun fetchAvatarSource(sourceUrl: String): AvatarSourceFetchResult = sourceHandler(sourceUrl)
        override suspend fun updateAvatarFocus(assetId: String, focus: AvatarFocus): AvatarFocusUpdateResult =
            updateFocusHandler(assetId, focus)
        override suspend fun update(fullName: String, phone: String?) = error("unused")
        override suspend fun uploadAvatar(avatar: PreparedAvatar) = error("unused")
        override suspend fun removeAvatar() = error("unused")
        override suspend fun sendVerification() = error("unused")
        override suspend fun verify(code: String) = error("unused")
        override suspend fun requestEmailChange(newEmail: String, currentPassword: String) = error("unused")
        override suspend fun confirmEmailChange(code: String) = error("unused")
    }

    @Test
    fun closeEditorDropsSessionWithoutRecyclingBitmapAndSetsReconcileUnknownOnlyWhenOutcomeUnknown() = runTest(testDispatcher) {
        val profile = sampleProfile()
        val gateway = FakeHostGateway(
            updateFocusHandler = { _, _ -> AvatarFocusUpdateResult.Unknown },
            fetchHandler = { ApiResult.NetworkFailure(RuntimeException("offline")) },
        )
        val store = AccountProfileStore(gateway).apply { replace(profile) }
        val host = AvatarEditorHostViewModel(
            decodeDispatcher = testDispatcher,
            bitmapDecoder = { fakeBitmap() },
        )
        host.bindAccount(AvatarEditorOwnerKey(1L, "acc-a", profile.username), profile.username, store)

        host.openEditor(profile, gateway)
        advanceUntilIdle()
        val firstSession = host.uiState.value.activeSession
        assertNotNull(firstSession)
        val firstBitmap = firstSession!!.sourceBitmap.asAndroidBitmap()
        assertFalse(firstBitmap.isRecycled)

        host.closeEditor()
        assertNull(host.uiState.value.activeSession)
        assertFalse("Closing editor must not manually recycle Compose bitmap", firstBitmap.isRecycled)
        assertFalse(host.uiState.value.reconcileUnknown)

        host.openEditor(profile, gateway)
        advanceUntilIdle()
        val secondSession = host.uiState.value.activeSession!!
        val secondBitmap = secondSession.sourceBitmap.asAndroidBitmap()
        host.save()
        advanceUntilIdle()
        assertEquals(SaveState.Unknown, secondSession.viewModel.saveState.value)

        host.closeEditor()
        assertNull(host.uiState.value.activeSession)
        assertFalse("Closing editor after Unknown must not manually recycle Compose bitmap", secondBitmap.isRecycled)
        assertTrue("Closing editor in Unknown state must keep reconcileUnknown flag", host.uiState.value.reconcileUnknown)
    }

    @Test
    fun accountSwitchCancelsInFlightSaveAndDoesNotLeakToNewAccount() = runTest(testDispatcher) {
        val profileA = sampleProfile(username = "student.a")
        val updatedA = profileA.copy(avatarFocus = AvatarFocus.Center)
        val profileB = sampleProfile(
            username = "student.b",
            assetId = "00000000-0000-7000-8000-000000000099",
            sourceUrl = "/api/v1/me/avatar/source/00000000-0000-7000-8000-000000000098",
        )
        val saveGate = CompletableDeferred<AvatarFocusUpdateResult>()
        val gatewayA = FakeHostGateway(
            updateFocusHandler = { _, _ -> saveGate.await() },
        )
        val storeA = AccountProfileStore(gatewayA).apply { replace(profileA) }
        val storeB = AccountProfileStore(FakeHostGateway()).apply { replace(profileB) }

        val host = AvatarEditorHostViewModel(
            decodeDispatcher = testDispatcher,
            bitmapDecoder = { fakeBitmap() },
        )
        host.bindAccount(AvatarEditorOwnerKey(1L, "acc-a", profileA.username), profileA.username, storeA)
        host.openEditor(profileA, gatewayA)
        advanceUntilIdle()

        val sessionA = host.uiState.value.activeSession!!
        val bitmapA = sessionA.sourceBitmap.asAndroidBitmap()
        host.save()
        advanceUntilIdle()
        assertEquals(SaveState.Saving, sessionA.viewModel.saveState.value)

        host.bindAccount(AvatarEditorOwnerKey(2L, "acc-b", profileB.username), profileB.username, storeB)

        assertNull("Account switch must close old editor session", host.uiState.value.activeSession)
        assertFalse("Account switch must not manually recycle Compose bitmap", bitmapA.isRecycled)
        assertNull(host.uiState.value.pendingSnackbar)
        assertNull(host.uiState.value.pendingProfileSync)
        assertFalse(host.uiState.value.reconcileUnknown)

        saveGate.complete(AvatarFocusUpdateResult.Success(updatedA))
        advanceUntilIdle()

        assertNull("Old save result must never surface for new account", host.uiState.value.pendingSnackbar)
        assertNull("Old profile must never sync to new account", host.uiState.value.pendingProfileSync)
        assertEquals(profileB, storeB.currentProfileOrNull())
    }

    @Test
    fun profileDraftClearAllActiveDraftsWipesEditorHost() = runTest(testDispatcher) {
        val profile = sampleProfile(username = "student.a")
        val gateway = FakeHostGateway()
        val store = AccountProfileStore(gateway).apply { replace(profile) }
        val host = AvatarEditorHostViewModel(
            decodeDispatcher = testDispatcher,
            bitmapDecoder = { fakeBitmap() },
        )
        host.bindAccount(AvatarEditorOwnerKey(1L, "acc-a", profile.username), profile.username, store)
        host.openEditor(profile, gateway)
        advanceUntilIdle()

        val session = host.uiState.value.activeSession!!
        assertFalse(session.sourceBitmap.asAndroidBitmap().isRecycled)

        ProfileDraftViewModel.clearAllActiveDrafts()

        assertNull(host.uiState.value.activeSession)
        assertFalse(session.sourceBitmap.asAndroidBitmap().isRecycled)
        assertFalse(host.uiState.value.reconcileUnknown)
        assertNull(host.uiState.value.changedNotice)
    }

    @Test
    fun viewModelStoreClearDropsSessionAndClearsState() = runTest(testDispatcher) {
        val profile = sampleProfile(username = "student.a")
        val gateway = FakeHostGateway()
        val store = AccountProfileStore(gateway).apply { replace(profile) }
        val vmStore = ViewModelStore()
        val factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : androidx.lifecycle.ViewModel> create(modelClass: Class<T>): T =
                AvatarEditorHostViewModel(
                    decodeDispatcher = testDispatcher,
                    bitmapDecoder = { fakeBitmap() },
                ) as T
        }
        val host = ViewModelProvider(vmStore, factory)[AvatarEditorHostViewModel::class.java]
        host.bindAccount(AvatarEditorOwnerKey(1L, "acc-a", profile.username), profile.username, store)
        host.openEditor(profile, gateway)
        advanceUntilIdle()

        val session = host.uiState.value.activeSession!!
        assertFalse(session.sourceBitmap.asAndroidBitmap().isRecycled)

        vmStore.clear()

        assertNull(host.uiState.value.activeSession)
        assertFalse(session.sourceBitmap.asAndroidBitmap().isRecycled)
    }

    @Test
    fun consumeOwnedEnforcesAccountAndUsernameOwnershipForAllPendingFieldsAndReconcileUnknown() = runTest(testDispatcher) {
        val profileA = sampleProfile(username = "student.a")
        val updatedA = profileA.copy(avatarFocus = AvatarFocus.Center)
        val ownerA = AvatarEditorOwnerKey(1L, "acc-a", profileA.username)
        val ownerB = AvatarEditorOwnerKey(2L, "acc-b", "student.b")

        var updateHandler: suspend (String, AvatarFocus) -> AvatarFocusUpdateResult = { _, _ ->
            AvatarFocusUpdateResult.Success(updatedA)
        }
        var fetchHandler: suspend () -> ApiResult<UserProfile> = {
            ApiResult.NetworkFailure(RuntimeException("offline"))
        }
        val gateway = FakeHostGateway(
            fetchHandler = { fetchHandler() },
            updateFocusHandler = { assetId, focus -> updateHandler(assetId, focus) },
        )
        val storeA = AccountProfileStore(gateway).apply { replace(profileA) }
        val host = AvatarEditorHostViewModel(
            decodeDispatcher = testDispatcher,
            bitmapDecoder = { fakeBitmap() },
        )
        host.bindAccount(ownerA, profileA.username, storeA)

        host.openEditor(profileA, gateway)
        advanceUntilIdle()
        host.save()
        advanceUntilIdle()

        assertNull(host.consumeOwned(OwnedHostField.PendingProfileSync, ownerB, "student.b"))
        assertNull(host.consumeOwned(OwnedHostField.PendingProfileSync, ownerA, "student.b"))
        assertNull(host.consumeOwned(OwnedHostField.PendingSnackbar, ownerB, "student.b"))
        assertNull(host.consumeOwned(OwnedHostField.PendingSnackbar, null, null))

        assertEquals(updatedA, host.consumeOwned(OwnedHostField.PendingProfileSync, ownerA, profileA.username))
        assertNull("PendingProfileSync must be consumed atomically once", host.consumeOwned(OwnedHostField.PendingProfileSync, ownerA, profileA.username))
        assertEquals(
            AvatarEditorSnackbarKind.FOCUS_SAVED,
            host.consumeOwned(OwnedHostField.PendingSnackbar, ownerA, profileA.username),
        )
        assertNull("PendingSnackbar must be consumed atomically once", host.consumeOwned(OwnedHostField.PendingSnackbar, ownerA, profileA.username))

        updateHandler = { _, _ -> AvatarFocusUpdateResult.Changed }
        fetchHandler = { ApiResult.NetworkFailure(RuntimeException("offline")) }
        host.openEditor(profileA, gateway)
        advanceUntilIdle()
        host.save()
        advanceUntilIdle()

        assertNull(host.consumeOwned(OwnedHostField.PendingRefresh, ownerB, "student.b"))
        assertEquals(true, host.consumeOwned(OwnedHostField.PendingRefresh, ownerA, profileA.username))
        assertNull("PendingRefresh must be consumed atomically once", host.consumeOwned(OwnedHostField.PendingRefresh, ownerA, profileA.username))

        updateHandler = { _, _ -> AvatarFocusUpdateResult.Unknown }
        host.openEditor(profileA, gateway)
        advanceUntilIdle()
        host.save()
        advanceUntilIdle()
        host.closeEditor()

        assertNull(host.consumeOwned(OwnedHostField.ReconcileUnknown, ownerB, "student.b"))
        assertEquals(true, host.consumeOwned(OwnedHostField.ReconcileUnknown, ownerA, profileA.username))
        assertEquals(
            "ReconcileUnknown read must not clear flag",
            true,
            host.consumeOwned(OwnedHostField.ReconcileUnknown, ownerA, profileA.username),
        )
    }
}
