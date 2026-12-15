package vn.unicom.thi360.core.network

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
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
import vn.unicom.thi360.core.network.generated.infrastructure.Serializer
import vn.unicom.thi360.core.network.generated.model.AnnouncementNotificationLink
import vn.unicom.thi360.core.network.generated.model.AttemptStateResponse
import vn.unicom.thi360.core.network.generated.model.UnsupportedAnswerValue
import vn.unicom.thi360.core.preferences.AppLocale
import vn.unicom.thi360.core.preferences.AppPreferences
import vn.unicom.thi360.core.preferences.ThemeMode
import vn.unicom.thi360.core.theme.Thi360Theme
import vn.unicom.thi360.core.ui.LoadState
import vn.unicom.thi360.feature.attemptengine.CommandState
import vn.unicom.thi360.feature.attemptengine.EditSessionState
import vn.unicom.thi360.feature.attemptengine.EngineState
import vn.unicom.thi360.feature.attemptengine.NetworkStatus
import vn.unicom.thi360.feature.attemptengine.ReadOnlyReason
import vn.unicom.thi360.feature.attemptengine.SaveStatus
import vn.unicom.thi360.feature.notifications.NotificationBellState
import vn.unicom.thi360.feature.notifications.NotificationItem
import vn.unicom.thi360.feature.notifications.NotificationListData
import vn.unicom.thi360.feature.notifications.NotificationsScreen
import vn.unicom.thi360.feature.player.PlayerLocalUi
import vn.unicom.thi360.feature.player.PlayerScreen
import vn.unicom.thi360.feature.question.model.QuestionItem
import vn.unicom.thi360.feature.question.model.QuestionMode
import vn.unicom.thi360.feature.question.ui.QuestionView

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class UnknownDataScreenshotTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun captureUnknownNotificationList(name: String, locale: AppLocale, themeMode: ThemeMode) {
        val known = NotificationItem.Announcement(
            id = UUID.fromString("11111111-1111-4000-8000-000000000001"),
            title = "Lịch thi thử ĐGNL HSA đợt 2",
            body = "Đề thi thử đợt 2 mở lúc 08:00 ngày 20/12/2026.",
            link = AnnouncementNotificationLink(
                type = AnnouncementNotificationLink.Type.EXAM,
                code = "DE-0001",
            ),
            createdAt = OffsetDateTime.parse("2026-12-15T08:00:00Z"),
            readAt = null,
        )
        val unknown = NotificationItem.Unknown(
            id = UUID.fromString("22222222-2222-4000-8000-000000000002"),
            createdAt = OffsetDateTime.parse("2026-12-15T09:00:00Z"),
            readAt = null,
            rawKind = "FUTURE_BADGE_UNLOCKED",
        )
        composeRule.setContent {
            Thi360Theme(preferences = AppPreferences(locale = locale, themeMode = themeMode)) {
                NotificationsScreen(
                    uiState = NotificationBellState(
                        unreadCount = 2L,
                        listState = LoadState.Loaded(
                            NotificationListData(
                                items = listOf(known, unknown),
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
                )
            }
        }
        composeRule.waitForIdle()
        composeRule.onRoot().captureRoboImage("src/test/snapshots/$name.png")
    }

    private fun captureUnsupportedQuestionCard(name: String, locale: AppLocale, themeMode: ThemeMode) {
        val item = QuestionItem.Unsupported(
            id = "33333333-3333-4000-8000-000000000003",
            displayNo = 7,
            stem = "",
            optionOrder = emptyList(),
            points = null,
            rawType = "AUDIO_SPEAKING",
        )
        composeRule.setContent {
            Thi360Theme(preferences = AppPreferences(locale = locale, themeMode = themeMode)) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(Thi360Theme.colors.bgPage)
                        .padding(16.dp),
                ) {
                    QuestionView(
                        item = item,
                        answer = UnsupportedAnswerValue("AUDIO_RECORDING"),
                        mode = QuestionMode.Answering,
                    )
                }
            }
        }
        composeRule.waitForIdle()
        composeRule.onRoot().captureRoboImage("src/test/snapshots/$name.png")
    }

    private fun captureUnknownAttemptState(name: String, locale: AppLocale, themeMode: ThemeMode) {
        val base = ContractFixtureLoader.readApiFixture("attempts-detail-200-in-progress-shared.json")
        val unknownAttempt = Serializer.kotlinxSerializationJson.decodeFromString(
            AttemptStateResponse.serializer(),
            base,
        ).copy(state = AttemptStateResponse.State.UNKNOWN_DEFAULT_OPEN_API)
        val state = EngineState(
            load = LoadState.Loaded(Unit),
            attempt = unknownAttempt,
            session = EditSessionState.ReadOnly(ReadOnlyReason.UnsupportedAttemptState),
            network = NetworkStatus.Online,
            save = SaveStatus.Saved,
            command = CommandState.Idle,
            closed = null,
        )
        composeRule.setContent {
            Thi360Theme(preferences = AppPreferences(locale = locale, themeMode = themeMode)) {
                PlayerScreen(
                    attemptId = unknownAttempt.attemptId.toString(),
                    engineState = state,
                    localUi = PlayerLocalUi(),
                )
            }
        }
        composeRule.waitForIdle()
        composeRule.onRoot().captureRoboImage("src/test/snapshots/$name.png")
    }

    @Test
    @Config(qualifiers = "w412dp-h915dp-xhdpi")
    fun unknownNotificationsViLight() =
        captureUnknownNotificationList("unknown_notifications_vi_light", AppLocale.VI, ThemeMode.LIGHT)

    @Test
    @Config(qualifiers = "w412dp-h915dp-xhdpi")
    fun unknownNotificationsEnDark() =
        captureUnknownNotificationList("unknown_notifications_en_dark", AppLocale.EN, ThemeMode.DARK)

    @Test
    @Config(qualifiers = "w412dp-h915dp-xhdpi")
    fun unsupportedQuestionViLight() =
        captureUnsupportedQuestionCard("unknown_question_vi_light", AppLocale.VI, ThemeMode.LIGHT)

    @Test
    @Config(qualifiers = "w412dp-h915dp-xhdpi")
    fun unsupportedQuestionEnDark() =
        captureUnsupportedQuestionCard("unknown_question_en_dark", AppLocale.EN, ThemeMode.DARK)

    @Test
    @Config(qualifiers = "w412dp-h915dp-xhdpi")
    fun unknownAttemptStateViLight() =
        captureUnknownAttemptState("unknown_attempt_state_vi_light", AppLocale.VI, ThemeMode.LIGHT)

    @Test
    @Config(qualifiers = "w412dp-h915dp-xhdpi")
    fun unknownAttemptStateEnDark() =
        captureUnknownAttemptState("unknown_attempt_state_en_dark", AppLocale.EN, ThemeMode.DARK)
}
