package vn.unicom.thi360.feature.notifications

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import java.time.OffsetDateTime
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import vn.unicom.thi360.core.network.generated.model.AnnouncementNotificationLink
import vn.unicom.thi360.core.preferences.AppLocale
import vn.unicom.thi360.core.preferences.AppPreferences
import vn.unicom.thi360.core.theme.Thi360Theme

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w390dp-h844dp")
class AnnouncementDetailScreenTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun announcementExamLinkEncodesTrickyCodesForExamAndBundle() {
        assertEquals(
            "https://thi360.zone17.click/exams/DE%2001%2FA%3Fx%3D1%232%253",
            AnnouncementExamLink.buildUrl("https://thi360.zone17.click/", "DE 01/A?x=1#2%3"),
        )
        assertEquals(
            "http://10.0.2.2:3000/exams/BD-%C4%90GNL%202026",
            AnnouncementExamLink.buildUrl("http://10.0.2.2:3000", "BD-ĐGNL 2026"),
        )
    }

    @Test
    fun rendersBadgeTitleTimestampMultilineLiteralMarkupAndExamAndBundleLinks() {
        val literalBody = "Dòng 1: <script>alert('xss')</script>\nDòng 2: <b>Không chạy HTML</b>"
        val examAnnouncement = NotificationItem.Announcement(
            id = UUID.fromString("00000000-0000-4000-8000-000000000901"),
            title = "Lịch mở đề thi thử ĐGNL HSA đợt 2",
            body = literalBody,
            link = AnnouncementNotificationLink(
                type = AnnouncementNotificationLink.Type.EXAM,
                code = "DE 01/A?x=1#2",
            ),
            createdAt = OffsetDateTime.parse("2026-12-13T02:05:00Z"),
        )
        val bundleAnnouncement = examAnnouncement.copy(
            id = UUID.fromString("00000000-0000-4000-8000-000000000902"),
            link = AnnouncementNotificationLink(
                type = AnnouncementNotificationLink.Type.BUNDLE,
                code = "BD-0002/A#1",
            ),
        )
        val noLinkAnnouncement = examAnnouncement.copy(
            id = UUID.fromString("00000000-0000-4000-8000-000000000903"),
            link = null,
        )

        var uiState by mutableStateOf<AnnouncementDetailUiState>(
            AnnouncementDetailUiState.Loaded(examAnnouncement),
        )
        val openedUrls = mutableListOf<String>()
        var browserSucceeds = true

        composeRule.setContent {
            Thi360Theme(preferences = AppPreferences(locale = AppLocale.VI)) {
                AnnouncementDetailScreen(
                    uiState = uiState,
                    onBack = {},
                    onRetry = {},
                    onViewExamClick = { link ->
                        val url = AnnouncementExamLink.buildUrl("https://thi360.zone17.click", link.code)
                        openedUrls += url
                        if (!browserSucceeds) {
                            val current = uiState
                            if (current is AnnouncementDetailUiState.Loaded) {
                                uiState = current.copy(browserOpenFailed = true)
                            }
                        }
                    },
                )
            }
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithTag(NotificationTestTags.DETAIL_BADGE).assertIsDisplayed()
        composeRule.onNodeWithText("Thông báo").assertIsDisplayed()
        composeRule.onNodeWithText("Lịch mở đề thi thử ĐGNL HSA đợt 2").assertIsDisplayed()
        composeRule.onNodeWithTag(NotificationTestTags.DETAIL_TIMESTAMP).assertIsDisplayed()
        composeRule.onNodeWithText(literalBody).assertIsDisplayed()
        composeRule.onNodeWithText("Đề thi · DE 01/A?x=1#2").assertIsDisplayed()

        composeRule.onNodeWithTag(NotificationTestTags.DETAIL_VIEW_EXAM_BUTTON).performClick()
        assertEquals(
            listOf("https://thi360.zone17.click/exams/DE%2001%2FA%3Fx%3D1%232"),
            openedUrls,
        )

        browserSucceeds = false
        uiState = AnnouncementDetailUiState.Loaded(bundleAnnouncement)
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Bộ đề · BD-0002/A#1").assertIsDisplayed()
        composeRule.onNodeWithTag(NotificationTestTags.DETAIL_VIEW_EXAM_BUTTON).performClick()
        composeRule.waitForIdle()
        assertEquals(
            "https://thi360.zone17.click/exams/BD-0002%2FA%231",
            openedUrls.last(),
        )
        composeRule.onNodeWithTag(NotificationTestTags.DETAIL_BROWSER_ERROR).assertIsDisplayed()
        composeRule.onNodeWithText("Không mở được liên kết. Hãy kiểm tra trình duyệt mặc định.").assertIsDisplayed()

        uiState = AnnouncementDetailUiState.Loaded(noLinkAnnouncement)
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(NotificationTestTags.DETAIL_LINK_CARD).assertDoesNotExist()
        composeRule.onNodeWithTag(NotificationTestTags.DETAIL_VIEW_EXAM_BUTTON).assertDoesNotExist()
    }
}
