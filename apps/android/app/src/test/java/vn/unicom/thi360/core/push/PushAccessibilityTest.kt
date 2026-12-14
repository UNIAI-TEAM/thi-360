package vn.unicom.thi360.core.push

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import java.time.OffsetDateTime
import java.util.UUID
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import vn.unicom.thi360.core.network.generated.model.AnnouncementNotificationLink
import vn.unicom.thi360.core.preferences.AppLocale
import vn.unicom.thi360.core.preferences.AppPreferences
import vn.unicom.thi360.core.theme.Thi360Theme
import vn.unicom.thi360.feature.account.AccountNotificationSettingRow
import vn.unicom.thi360.feature.account.AccountTestTags
import vn.unicom.thi360.feature.notifications.AnnouncementDetailScreen
import vn.unicom.thi360.feature.notifications.AnnouncementDetailUiState
import vn.unicom.thi360.feature.notifications.NotificationItem
import vn.unicom.thi360.feature.notifications.NotificationTestTags

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w390dp-h844dp")
class PushAccessibilityTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun SemanticsNodeInteraction.assertTouchTargetAtLeast48Dp(label: String) {
        val bounds = getUnclippedBoundsInRoot()
        assertTrue("$label height must be >= 48dp (was ${bounds.height})", bounds.height >= 48.dp)
        assertTrue("$label width must be >= 48dp (was ${bounds.width})", bounds.width >= 48.dp)
    }

    private fun SemanticsNodeInteraction.assertHasContentDescription(label: String) {
        val node = fetchSemanticsNode()
        val descriptions = node.config.getOrElse(SemanticsProperties.ContentDescription) { emptyList() }
        assertTrue(
            "$label must expose a non-blank contentDescription",
            descriptions.any { it.isNotBlank() },
        )
    }

    @Test
    fun pushPrimeScreenControlsMeet48DpAndContentDescription() {
        composeRule.setContent {
            Thi360Theme(preferences = AppPreferences(locale = AppLocale.VI)) {
                PushPrimeScreen(
                    onEnableClick = {},
                    onLaterClick = {},
                )
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(PushTestTags.PRIME_ENABLE_BUTTON)
            .apply {
                assertTouchTargetAtLeast48Dp("PRIME_ENABLE_BUTTON")
                assertHasContentDescription("PRIME_ENABLE_BUTTON")
            }
        composeRule.onNodeWithTag(PushTestTags.PRIME_LATER_BUTTON)
            .apply {
                assertTouchTargetAtLeast48Dp("PRIME_LATER_BUTTON")
                assertHasContentDescription("PRIME_LATER_BUTTON")
            }
    }

    @Test
    fun announcementDetailControlsMeet48DpAndContentDescription() {
        val announcement = NotificationItem.Announcement(
            id = UUID.fromString("00000000-0000-4000-8000-000000000950"),
            title = "Thông báo thi thử",
            body = "Nội dung chi tiết",
            link = AnnouncementNotificationLink(
                type = AnnouncementNotificationLink.Type.EXAM,
                code = "DE-0001",
            ),
            createdAt = OffsetDateTime.parse("2026-12-13T02:05:00Z"),
        )
        composeRule.setContent {
            Thi360Theme(preferences = AppPreferences(locale = AppLocale.VI)) {
                AnnouncementDetailScreen(
                    uiState = AnnouncementDetailUiState.Loaded(announcement),
                    onBack = {},
                    onRetry = {},
                    onViewExamClick = {},
                )
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(NotificationTestTags.DETAIL_BACK_BUTTON)
            .apply {
                assertTouchTargetAtLeast48Dp("DETAIL_BACK_BUTTON")
                assertHasContentDescription("DETAIL_BACK_BUTTON")
            }
        composeRule.onNodeWithTag(NotificationTestTags.DETAIL_VIEW_EXAM_BUTTON)
            .apply {
                assertTouchTargetAtLeast48Dp("DETAIL_VIEW_EXAM_BUTTON")
                assertHasContentDescription("DETAIL_VIEW_EXAM_BUTTON")
            }
    }

    @Test
    fun accountNotificationRowMeets48DpAndContentDescription() {
        composeRule.setContent {
            Thi360Theme(preferences = AppPreferences(locale = AppLocale.VI)) {
                AccountNotificationSettingRow(
                    status = AccountNotificationRowState.Granted,
                    showChevron = true,
                    horizontalPad = 16.dp,
                    onClick = {},
                )
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(AccountTestTags.NOTIFICATIONS_ROW)
            .apply {
                assertTouchTargetAtLeast48Dp("ACCOUNT_NOTIFICATIONS_ROW")
                assertHasContentDescription("ACCOUNT_NOTIFICATIONS_ROW")
            }
    }
}
