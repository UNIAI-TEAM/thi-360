package vn.unicom.thi360.feature.account.avatar

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import vn.unicom.thi360.core.network.ApiResult
import vn.unicom.thi360.feature.account.AvatarFocus
import vn.unicom.thi360.feature.account.AvatarFocusUpdateResult
import vn.unicom.thi360.feature.account.PreparedAvatar
import vn.unicom.thi360.feature.account.ProfileGateway
import vn.unicom.thi360.feature.account.ProfileOperationResult
import vn.unicom.thi360.feature.account.UserProfile

class AvatarEditorViewModelTest {

    private fun sampleProfile(
        assetId: String = "00000000-0000-7000-8000-000000000001",
        sourceUrl: String? = "/api/v1/me/avatar/source/00000000-0000-7000-8000-000000000002",
        focus: AvatarFocus? = AvatarFocus(0.5, 0.5),
    ) = UserProfile(
        username = "student.demo",
        fullName = "Nguyễn Minh Anh",
        email = "student.demo@thi360.vn",
        emailVerified = true,
        avatarAssetId = assetId,
        avatarUrl = "/api/v1/avatars/$assetId",
        avatarSourceUrl = sourceUrl,
        avatarFocus = focus,
    )

    private class FakeEditorGateway(
        var fetchHandler: suspend () -> ApiResult<UserProfile>,
        var updateFocusHandler: suspend (String, AvatarFocus) -> AvatarFocusUpdateResult,
    ) : ProfileGateway {
        var fetchCalls: Int = 0
        var updateFocusCalls: Int = 0

        override suspend fun fetch(): ApiResult<UserProfile> {
            fetchCalls++
            return fetchHandler()
        }

        override suspend fun updateAvatarFocus(
            assetId: String,
            focus: AvatarFocus,
        ): AvatarFocusUpdateResult {
            updateFocusCalls++
            return updateFocusHandler(assetId, focus)
        }

        override suspend fun update(fullName: String, phone: String?) = error("unused")
        override suspend fun uploadAvatar(avatar: PreparedAvatar) = error("unused")
        override suspend fun removeAvatar() = error("unused")
        override suspend fun sendVerification() = error("unused")
        override suspend fun verify(code: String) = error("unused")
        override suspend fun requestEmailChange(newEmail: String, currentPassword: String) = error("unused")
        override suspend fun confirmEmailChange(code: String) = error("unused")
    }

    @Test
    fun networkLossReconcilesBeforeReporting() = runTest {
        val initial = sampleProfile(
            assetId = "00000000-0000-7000-8000-000000000001",
            sourceUrl = "/api/v1/me/avatar/source/00000000-0000-7000-8000-000000000002",
            focus = AvatarFocus(0.5, 0.5),
        )
        val replacedOnOtherDeviceSameFocus = sampleProfile(
            assetId = "00000000-0000-7000-8000-000000000099",
            sourceUrl = "/api/v1/me/avatar/source/00000000-0000-7000-8000-000000000088",
            focus = AvatarFocus(0.25, 0.75),
        )
        val gateway = FakeEditorGateway(
            fetchHandler = { ApiResult.Success(replacedOnOtherDeviceSameFocus) },
            updateFocusHandler = { _, _ -> AvatarFocusUpdateResult.Unknown },
        )
        val vm = AvatarEditorViewModel(initialProfile = initial, gateway = gateway)
        vm.setFocusForEdit(AvatarFocus(0.25, 0.75))

        vm.save()

        assertEquals("Must reconcile profile via GET after network loss", 1, gateway.fetchCalls)
        val state = vm.saveState.value
        assertTrue(
            "Expected SaveState.Changed when another device replaced avatarSourceUrl even with same focus, got $state",
            state is SaveState.Changed && state.reason == ChangedReason.ReconciledElsewhere,
        )
        assertEquals(replacedOnOtherDeviceSameFocus, (state as SaveState.Changed).profile)
    }
}
