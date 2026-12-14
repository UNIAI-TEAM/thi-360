package vn.unicom.thi360.core.push

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import java.time.OffsetDateTime
import java.util.UUID
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import vn.unicom.thi360.core.network.generated.model.AnnouncementNotificationLink
import vn.unicom.thi360.core.preferences.AppLocale
import vn.unicom.thi360.core.preferences.AppPreferences
import vn.unicom.thi360.core.preferences.ThemeMode
import vn.unicom.thi360.core.theme.Thi360Theme
import vn.unicom.thi360.core.ui.LoadState
import vn.unicom.thi360.feature.account.AccountNotificationSettingRow
import vn.unicom.thi360.feature.notifications.AnnouncementDetailScreen
import vn.unicom.thi360.feature.notifications.AnnouncementDetailUiState
import vn.unicom.thi360.feature.notifications.NotificationBellState
import vn.unicom.thi360.feature.notifications.NotificationItem
import vn.unicom.thi360.feature.notifications.NotificationListData
import vn.unicom.thi360.feature.notifications.NotificationsScreen

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PushScreenshotTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val sampleAnnouncement = NotificationItem.Announcement(
        id = UUID.fromString("00000000-0000-4000-8000-000000000001"),
        title = "Lịch mở đề thi thử ĐGNL HSA đợt 2",
        body = "Đề thi thử đợt 2 mở lúc 08:00 ngày 20/12/2026.\nMã đề: DE-0001.",
        link = AnnouncementNotificationLink(
            type = AnnouncementNotificationLink.Type.EXAM,
            code = "DE-0001",
        ),
        createdAt = OffsetDateTime.parse("2026-12-13T02:05:00Z"),
        readAt = null,
    )

    private val sampleReadAnnouncement = NotificationItem.Announcement(
        id = UUID.fromString("00000000-0000-4000-8000-000000000003"),
        title = "Bộ đề luyện thi TSA 2026 đã cập nhật",
        body = "Đã bổ sung thêm 2 đề chuẩn cấu trúc mới nhất trong bộ BD-0002.",
        link = AnnouncementNotificationLink(
            type = AnnouncementNotificationLink.Type.BUNDLE,
            code = "BD-0002",
        ),
        createdAt = OffsetDateTime.parse("2026-12-11T09:40:00Z"),
        readAt = OffsetDateTime.parse("2026-12-11T10:00:00Z"),
    )

    private fun capturePrime(name: String, locale: AppLocale, themeMode: ThemeMode) {
        composeRule.setContent {
            Thi360Theme(preferences = AppPreferences(locale = locale, themeMode = themeMode)) {
                PushPrimeScreen(onEnableClick = {}, onLaterClick = {})
            }
        }
        composeRule.waitForIdle()
        composeRule.onRoot().captureRoboImage("src/test/snapshots/$name.png")
    }

    private fun captureAnnouncementDetail(name: String, locale: AppLocale, themeMode: ThemeMode) {
        composeRule.setContent {
            Thi360Theme(preferences = AppPreferences(locale = locale, themeMode = themeMode)) {
                AnnouncementDetailScreen(
                    uiState = AnnouncementDetailUiState.Loaded(sampleAnnouncement),
                    onBack = {},
                    onRetry = {},
                    onViewExamClick = {},
                )
            }
        }
        composeRule.waitForIdle()
        composeRule.onRoot().captureRoboImage("src/test/snapshots/$name.png")
    }

    private fun captureNotificationsWithAnnouncement(name: String, locale: AppLocale, themeMode: ThemeMode) {
        val unavailable = if (locale == AppLocale.VI) {
            "Thông báo này không còn khả dụng"
        } else {
            "This notification is no longer available"
        }
        composeRule.setContent {
            Thi360Theme(preferences = AppPreferences(locale = locale, themeMode = themeMode)) {
                NotificationsScreen(
                    uiState = NotificationBellState(
                        unreadCount = 1L,
                        listState = LoadState.Loaded(
                            NotificationListData(
                                items = listOf(sampleAnnouncement, sampleReadAnnouncement),
                                page = 0,
                                totalPages = 1,
                                totalItems = 2L,
                            ),
                        ),
                    ),
                    onBack = {},
                    onRetry = {},
                    onLoadMore = {},
                    onMarkAllRead = {},
                    onNotificationClick = {},
                    unavailableMessage = unavailable,
                )
            }
        }
        composeRule.waitForIdle()
        composeRule.onRoot().captureRoboImage("src/test/snapshots/$name.png")
    }

    private fun captureAccountNotificationStates(name: String, locale: AppLocale, themeMode: ThemeMode) {
        composeRule.setContent {
            Thi360Theme(preferences = AppPreferences(locale = locale, themeMode = themeMode)) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Thi360Theme.colors.bgPage)
                        .padding(vertical = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    AccountNotificationRowState.entries.forEach { state ->
                        AccountNotificationSettingRow(
                            status = state,
                            showChevron = true,
                            horizontalPad = 16.dp,
                            onClick = {},
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()
        composeRule.onRoot().captureRoboImage("src/test/snapshots/$name.png")
    }

    @Test
    @Config(qualifiers = "w390dp-h844dp-xhdpi")
    fun push_prime_390x844_light_vi() = capturePrime("push_prime_390x844_light_vi", AppLocale.VI, ThemeMode.LIGHT)

    @Test
    @Config(qualifiers = "w390dp-h844dp-xhdpi")
    fun push_prime_390x844_dark_en() = capturePrime("push_prime_390x844_dark_en", AppLocale.EN, ThemeMode.DARK)

    @Test
    @Config(qualifiers = "w390dp-h844dp-xhdpi")
    fun announcement_detail_390x844_light_vi() =
        captureAnnouncementDetail("announcement_detail_390x844_light_vi", AppLocale.VI, ThemeMode.LIGHT)

    @Test
    @Config(qualifiers = "w390dp-h844dp-xhdpi")
    fun announcement_detail_390x844_dark_en() =
        captureAnnouncementDetail("announcement_detail_390x844_dark_en", AppLocale.EN, ThemeMode.DARK)

    @Test
    @Config(qualifiers = "w390dp-h844dp-xhdpi")
    fun notifications_announcement_list_390x844_light_vi() =
        captureNotificationsWithAnnouncement("notifications_announcement_list_390x844_light_vi", AppLocale.VI, ThemeMode.LIGHT)

    @Test
    @Config(qualifiers = "w390dp-h844dp-xhdpi")
    fun notifications_announcement_list_390x844_dark_en() =
        captureNotificationsWithAnnouncement("notifications_announcement_list_390x844_dark_en", AppLocale.EN, ThemeMode.DARK)

    @Test
    @Config(qualifiers = "w390dp-h844dp-xhdpi")
    fun account_notification_rows_390x844_light_vi() =
        captureAccountNotificationStates("account_notification_rows_390x844_light_vi", AppLocale.VI, ThemeMode.LIGHT)

    @Test
    @Config(qualifiers = "w390dp-h844dp-xhdpi")
    fun account_notification_rows_390x844_dark_en() =
        captureAccountNotificationStates("account_notification_rows_390x844_dark_en", AppLocale.EN, ThemeMode.DARK)
}
