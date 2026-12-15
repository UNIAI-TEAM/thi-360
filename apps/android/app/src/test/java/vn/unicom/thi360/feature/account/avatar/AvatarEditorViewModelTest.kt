package vn.unicom.thi360.feature.account.avatar

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import vn.unicom.thi360.core.config.Environment
import vn.unicom.thi360.core.network.ApiResult
import vn.unicom.thi360.core.network.AppLogger
import vn.unicom.thi360.core.network.InMemoryTokenStore
import vn.unicom.thi360.core.network.Thi360ApiFactory
import vn.unicom.thi360.core.preferences.AppLocale
import vn.unicom.thi360.feature.account.AvatarFocus
import vn.unicom.thi360.feature.account.AvatarFocusUpdateResult
import vn.unicom.thi360.feature.account.AvatarSourceFetchResult
import vn.unicom.thi360.feature.account.OpenApiProfileGateway
import vn.unicom.thi360.feature.account.PreparedAvatar
import vn.unicom.thi360.feature.account.ProfileGateway
import vn.unicom.thi360.feature.account.UserProfile
import vn.unicom.thi360.feature.account.testSignedInTokens
import vn.unicom.thi360.testing.ContractFakeServer

class AvatarEditorViewModelTest {

    private fun sampleProfile(
        assetId: String = "00000000-0000-7000-8000-000000000001",
        sourceUrl: String? = "/api/v1/me/avatar/source/00000000-0000-7000-8000-000000000002",
        focus: AvatarFocus? = AvatarFocus(0.5, 0.5),
        avatarUrl: String? = "/api/v1/avatars/$assetId",
    ) = UserProfile(
        username = "student.demo",
        fullName = "Nguyễn Minh Anh",
        email = "student.demo@thi360.vn",
        emailVerified = true,
        avatarAssetId = assetId,
        avatarUrl = avatarUrl,
        avatarSourceUrl = sourceUrl,
        avatarFocus = focus,
    )

    private class FakeEditorGateway(
        var fetchHandler: suspend () -> ApiResult<UserProfile> = { ApiResult.NetworkFailure(RuntimeException("offline")) },
        var updateFocusHandler: suspend (String, AvatarFocus) -> AvatarFocusUpdateResult = { _, _ ->
            AvatarFocusUpdateResult.Unknown
        },
    ) : ProfileGateway {
        var fetchCalls: Int = 0
        var updateFocusCalls: Int = 0
        val submittedRequests = mutableListOf<Pair<String, AvatarFocus>>()

        override suspend fun fetch(): ApiResult<UserProfile> {
            fetchCalls++
            return fetchHandler()
        }

        override suspend fun updateAvatarFocus(
            assetId: String,
            focus: AvatarFocus,
        ): AvatarFocusUpdateResult {
            updateFocusCalls++
            submittedRequests += assetId to focus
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

    @Test
    fun networkLossReconciliationCoversAllSpecBranchesAndUnknownRetry() = runTest {
        val initial = sampleProfile(focus = AvatarFocus(0.5, 0.5))

        val savedProfile = sampleProfile(
            assetId = "00000000-0000-7000-8000-000000000003",
            sourceUrl = initial.avatarSourceUrl,
            focus = AvatarFocus(0.2, 0.8),
        )
        val savedVm = AvatarEditorViewModel(
            initialProfile = initial,
            gateway = FakeEditorGateway(
                fetchHandler = { ApiResult.Success(savedProfile) },
                updateFocusHandler = { _, _ -> AvatarFocusUpdateResult.Unknown },
            ),
        )
        savedVm.setFocusForEdit(AvatarFocus(0.2, 0.8))
        savedVm.save()
        assertEquals(SaveState.Saved(savedProfile), savedVm.saveState.value)

        val unchangedVm = AvatarEditorViewModel(
            initialProfile = initial,
            gateway = FakeEditorGateway(
                fetchHandler = { ApiResult.Success(initial) },
                updateFocusHandler = { _, _ -> AvatarFocusUpdateResult.Unknown },
            ),
        )
        unchangedVm.setFocusForEdit(AvatarFocus(0.2, 0.8))
        unchangedVm.save()
        assertEquals(SaveState.Idle(EditorInlineError.SaveFailedRetryable), unchangedVm.saveState.value)
        assertEquals(AvatarFocus(0.2, 0.8), unchangedVm.focus.value)

        val thirdFocusProfile = sampleProfile(
            assetId = "00000000-0000-7000-8000-000000000004",
            sourceUrl = initial.avatarSourceUrl,
            focus = AvatarFocus(0.9, 0.1),
        )
        val thirdVm = AvatarEditorViewModel(
            initialProfile = initial,
            gateway = FakeEditorGateway(
                fetchHandler = { ApiResult.Success(thirdFocusProfile) },
                updateFocusHandler = { _, _ -> AvatarFocusUpdateResult.Unknown },
            ),
        )
        thirdVm.setFocusForEdit(AvatarFocus(0.2, 0.8))
        thirdVm.save()
        assertEquals(
            SaveState.Changed(thirdFocusProfile, ChangedReason.ReconciledElsewhere),
            thirdVm.saveState.value,
        )

        val deletedProfile = initial.copy(
            avatarAssetId = null,
            avatarUrl = null,
            avatarSourceUrl = null,
            avatarFocus = null,
        )
        val deletedVm = AvatarEditorViewModel(
            initialProfile = initial,
            gateway = FakeEditorGateway(
                fetchHandler = { ApiResult.Success(deletedProfile) },
                updateFocusHandler = { _, _ -> AvatarFocusUpdateResult.Unknown },
            ),
        )
        deletedVm.setFocusForEdit(AvatarFocus(0.2, 0.8))
        deletedVm.save()
        assertEquals(
            SaveState.Changed(deletedProfile, ChangedReason.AvatarRemovedElsewhere),
            deletedVm.saveState.value,
        )

        val missingSourceProfile = initial.copy(avatarSourceUrl = null, avatarFocus = null)
        val missingVm = AvatarEditorViewModel(
            initialProfile = initial,
            gateway = FakeEditorGateway(
                fetchHandler = { ApiResult.Success(missingSourceProfile) },
                updateFocusHandler = { _, _ -> AvatarFocusUpdateResult.Unknown },
            ),
        )
        missingVm.setFocusForEdit(AvatarFocus(0.2, 0.8))
        missingVm.save()
        assertEquals(SaveState.SourceMissing(missingSourceProfile), missingVm.saveState.value)

        var fetchAttempt = 0
        val unknownGateway = FakeEditorGateway(
            fetchHandler = {
                fetchAttempt++
                if (fetchAttempt == 1) {
                    ApiResult.NetworkFailure(RuntimeException("still offline"))
                } else {
                    ApiResult.Success(savedProfile)
                }
            },
            updateFocusHandler = { _, _ -> AvatarFocusUpdateResult.Unknown },
        )
        val unknownVm = AvatarEditorViewModel(initialProfile = initial, gateway = unknownGateway)
        unknownVm.setFocusForEdit(AvatarFocus(0.2, 0.8))
        unknownVm.save()
        assertEquals(SaveState.Unknown, unknownVm.saveState.value)

        unknownVm.retryReconcile()
        assertEquals(2, unknownGateway.fetchCalls)
        assertEquals(SaveState.Saved(savedProfile), unknownVm.saveState.value)
    }

    @Test
    fun server409ChangedSourceMissingAnd422AreHandled() = runTest {
        val initial = sampleProfile()
        val freshAfterChange = sampleProfile(
            assetId = "00000000-0000-7000-8000-000000000009",
            sourceUrl = "/api/v1/me/avatar/source/00000000-0000-7000-8000-000000000010",
            focus = AvatarFocus(0.1, 0.9),
        )
        val changedGateway = FakeEditorGateway(
            fetchHandler = { ApiResult.Success(freshAfterChange) },
            updateFocusHandler = { _, _ -> AvatarFocusUpdateResult.Changed },
        )
        val changedVm = AvatarEditorViewModel(initial, changedGateway)
        changedVm.save()
        assertEquals(1, changedGateway.fetchCalls)
        assertEquals(
            SaveState.Changed(freshAfterChange, ChangedReason.ServerAvatarChanged),
            changedVm.saveState.value,
        )

        val missingProfile = initial.copy(avatarSourceUrl = null, avatarFocus = null)
        val missingGateway = FakeEditorGateway(
            fetchHandler = { ApiResult.Success(missingProfile) },
            updateFocusHandler = { _, _ -> AvatarFocusUpdateResult.SourceMissing },
        )
        val missingVm = AvatarEditorViewModel(initial, missingGateway)
        missingVm.save()
        assertEquals(1, missingGateway.fetchCalls)
        assertEquals(SaveState.SourceMissing(missingProfile), missingVm.saveState.value)

        val invalidGateway = FakeEditorGateway(
            updateFocusHandler = { _, _ -> AvatarFocusUpdateResult.Invalid },
        )
        val invalidVm = AvatarEditorViewModel(initial, invalidGateway)
        invalidVm.setFocusForEdit(AvatarFocus(0.3, 0.7))
        invalidVm.save()
        assertEquals(SaveState.Idle(EditorInlineError.SaveRejected), invalidVm.saveState.value)
        assertEquals(AvatarFocus(0.3, 0.7), invalidVm.focus.value)
    }

    @Test
    fun server409ChangedWhenAvatarRemovedOrSourceMissingMatchesProfileState() = runTest {
        val initial = sampleProfile()
        val deletedProfile = initial.copy(
            avatarAssetId = null,
            avatarUrl = null,
            avatarSourceUrl = null,
            avatarFocus = null,
        )
        val removedGateway = FakeEditorGateway(
            fetchHandler = { ApiResult.Success(deletedProfile) },
            updateFocusHandler = { _, _ -> AvatarFocusUpdateResult.Changed },
        )
        val removedVm = AvatarEditorViewModel(initial, removedGateway)
        removedVm.save()
        assertEquals(
            SaveState.Changed(deletedProfile, ChangedReason.AvatarRemovedElsewhere),
            removedVm.saveState.value,
        )

        val missingSourceProfile = initial.copy(avatarSourceUrl = null, avatarFocus = null)
        val missingSourceGateway = FakeEditorGateway(
            fetchHandler = { ApiResult.Success(missingSourceProfile) },
            updateFocusHandler = { _, _ -> AvatarFocusUpdateResult.Changed },
        )
        val missingSourceVm = AvatarEditorViewModel(initial, missingSourceGateway)
        missingSourceVm.save()
        assertEquals(
            SaveState.SourceMissing(missingSourceProfile),
            missingSourceVm.saveState.value,
        )
    }

    @Test
    fun networkLossDoesNotReportSavedForAdjacentThousandthFocus() = runTest {
        val initial = sampleProfile(focus = AvatarFocus(0.0, 0.5))
        val gateway = FakeEditorGateway(
            fetchHandler = { ApiResult.Success(initial) },
            updateFocusHandler = { _, _ -> AvatarFocusUpdateResult.Unknown },
        )
        val vm = AvatarEditorViewModel(initial, gateway)
        vm.setFocusForEdit(AvatarFocus(0.001, 0.5))

        vm.save()

        assertEquals(
            SaveState.Idle(EditorInlineError.SaveFailedRetryable),
            vm.saveState.value,
        )
    }

    @Test
    fun singleFlightSaveBlocksDuplicateRequestsAndEditsWhileSaving() = runTest {
        val initial = sampleProfile()
        val gate = CompletableDeferred<AvatarFocusUpdateResult>()
        val gateway = FakeEditorGateway(
            updateFocusHandler = { _, _ -> gate.await() },
        )
        val vm = AvatarEditorViewModel(initial, gateway)
        val vertical = Overflow(dx = 0f, dy = 200f)
        vm.onDrag(deltaX = 0f, deltaY = -50f, overflow = vertical)
        assertEquals(0.75, vm.focus.value.y, 0.0001)

        val firstSave = async { vm.save() }
        testScheduler.advanceUntilIdle()
        assertEquals(SaveState.Saving, vm.saveState.value)

        vm.save()
        vm.center()
        vm.onDrag(deltaX = 0f, deltaY = 100f, overflow = vertical)
        assertEquals(0.75, vm.focus.value.y, 0.0001)
        assertEquals(1, gateway.updateFocusCalls)

        val updated = sampleProfile(
            assetId = "00000000-0000-7000-8000-000000000005",
            focus = AvatarFocus(0.5, 0.75),
        )
        gate.complete(AvatarFocusUpdateResult.Success(updated))
        firstSave.await()
        assertEquals(SaveState.Saved(updated), vm.saveState.value)
    }

    @Test
    fun openApiGatewayCallsFocusEndpointAndBearerSourceEndpoint() = runTest {
        val server = ContractFakeServer().start()
        try {
            val sourcePath = "/api/v1/me/avatar/source/00000000-0000-7000-8000-000000000002"
            val sampleBytes = byteArrayOf(
                0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A,
                0x00, 0x00, 0x00, 0x0D, 0x49, 0x48, 0x44, 0x52,
            )
            server.respondSequence(
                "GET",
                sourcePath,
                {
                    MockResponse()
                        .setResponseCode(200)
                        .addHeader("Content-Type", "image/png")
                        .setBody(okio.Buffer().write(sampleBytes))
                },
                { ContractFakeServer.apiFixtureResponse(404, "me-avatar-source-404.json") },
                { MockResponse().setResponseCode(500) },
            )
            server.respondSequence(
                "PUT",
                "/api/v1/me/avatar/focus",
                { ContractFakeServer.apiFixtureResponse(200, "me-avatar-focus-200.json") },
                { ContractFakeServer.apiFixtureResponse(409, "me-avatar-focus-409-changed.json") },
                { ContractFakeServer.apiFixtureResponse(409, "me-avatar-focus-409-missing.json") },
                { ContractFakeServer.apiFixtureResponse(422, "me-avatar-focus-422.json") },
                { MockResponse().setResponseCode(503) },
            )

            val stack = Thi360ApiFactory.createSessionStack(
                baseUrl = server.url("/"),
                environment = Environment.DEV,
                tokenStore = InMemoryTokenStore(testSignedInTokens(accessToken = "avatar-bearer-token")),
                localeProvider = { AppLocale.VI },
                logger = object : AppLogger {
                    override fun debug(tag: String, message: String) = Unit
                    override fun warn(tag: String, message: String) = Unit
                },
            )
            val gateway = OpenApiProfileGateway.fromSessionStack(stack, server.url("/"))

            val okSource = gateway.fetchAvatarSource(sourcePath)
            assertTrue(okSource is AvatarSourceFetchResult.Success)
            assertTrue((okSource as AvatarSourceFetchResult.Success).bytes.contentEquals(sampleBytes))
            val sourceReq = server.requests("GET", sourcePath).first()
            assertEquals("Bearer avatar-bearer-token", sourceReq.getHeader("Authorization"))

            assertEquals(AvatarSourceFetchResult.NotFound, gateway.fetchAvatarSource(sourcePath))
            assertEquals(AvatarSourceFetchResult.Failed, gateway.fetchAvatarSource(sourcePath))

            val assetId = "00000000-0000-7000-8000-000000000001"
            val okFocus = gateway.updateAvatarFocus(assetId, AvatarFocus(0.25, 0.75))
            assertTrue(okFocus is AvatarFocusUpdateResult.Success)
            val updated = (okFocus as AvatarFocusUpdateResult.Success).profile
            assertEquals("00000000-0000-7000-8000-000000000003", updated.avatarAssetId)
            assertEquals(sourcePath, updated.avatarSourceUrl)
            assertEquals(AvatarFocus(0.25, 0.75), updated.avatarFocus)
            val focusReq = server.requests("PUT", "/api/v1/me/avatar/focus").first()
            assertEquals("Bearer avatar-bearer-token", focusReq.getHeader("Authorization"))
            val bodyText = focusReq.body.clone().readUtf8()
            assertTrue(bodyText.contains(assetId))
            assertTrue(bodyText.contains("0.25"))
            assertTrue(bodyText.contains("0.75"))

            assertEquals(AvatarFocusUpdateResult.Changed, gateway.updateAvatarFocus(assetId, AvatarFocus.Center))
            assertEquals(AvatarFocusUpdateResult.SourceMissing, gateway.updateAvatarFocus(assetId, AvatarFocus.Center))
            assertEquals(AvatarFocusUpdateResult.Invalid, gateway.updateAvatarFocus(assetId, AvatarFocus.Center))
            assertEquals(AvatarFocusUpdateResult.Unknown, gateway.updateAvatarFocus(assetId, AvatarFocus.Center))

            val emptyBaseGateway = OpenApiProfileGateway(
                profileApi = stack.profileApi,
                patchProfileApi = stack.profileApi,
                avatarApi = stack.authenticatedService(vn.unicom.thi360.core.network.generated.api.AvatarApi::class.java),
                meApi = stack.authenticatedService(vn.unicom.thi360.core.network.generated.api.MeApi::class.java),
                authenticatedOkHttpClient = stack.authenticatedOkHttpClient,
                baseUrl = "",
            )
            assertEquals(AvatarSourceFetchResult.Failed, emptyBaseGateway.fetchAvatarSource(sourcePath))
            assertEquals(AvatarSourceFetchResult.Failed, gateway.fetchAvatarSource("http://[::invalid"))
        } finally {
            server.shutdown()
        }
    }
}
