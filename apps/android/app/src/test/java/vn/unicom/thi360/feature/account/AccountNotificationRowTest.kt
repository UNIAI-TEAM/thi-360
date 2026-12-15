package vn.unicom.thi360.feature.account

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import vn.unicom.thi360.core.preferences.AppLocale
import vn.unicom.thi360.core.preferences.AppPreferences
import vn.unicom.thi360.core.push.AccountNotificationRowState
import vn.unicom.thi360.core.theme.Thi360Theme

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w390dp-h844dp")
class AccountNotificationRowTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun rendersAllFourStatesInVietnameseAndEnglishAndOnlyClicksWhenAvailable() {
        var status by mutableStateOf(AccountNotificationRowState.Granted)
        var locale by mutableStateOf(AppLocale.VI)
        var clicks = 0

        composeRule.setContent {
            Thi360Theme(preferences = AppPreferences(locale = locale)) {
                AccountNotificationSettingRow(
                    status = status,
                    showChevron = true,
                    horizontalPad = 16.dp,
                    onClick = { clicks++ },
                )
            }
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithText("Thông báo").assertIsDisplayed()
        composeRule.onNodeWithText("Đang bật").assertIsDisplayed()
        composeRule.onNodeWithText("Mở cài đặt thông báo").assertIsDisplayed()
        composeRule.onNodeWithTag(AccountTestTags.NOTIFICATIONS_ROW).performClick()
        assertEquals(1, clicks)

        status = AccountNotificationRowState.Deferred
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Chưa bật").assertIsDisplayed()
        composeRule.onNodeWithText("Bật thông báo").assertIsDisplayed()
        composeRule.onNodeWithTag(AccountTestTags.NOTIFICATIONS_ROW).performClick()
        assertEquals(2, clicks)

        status = AccountNotificationRowState.Denied
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Đang tắt").assertIsDisplayed()
        composeRule.onNodeWithText("Bật lại trong Cài đặt").assertIsDisplayed()
        composeRule.onNodeWithTag(AccountTestTags.NOTIFICATIONS_ROW).performClick()
        assertEquals(3, clicks)

        status = AccountNotificationRowState.Unavailable
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Không khả dụng").assertIsDisplayed()
        composeRule.onNodeWithText("Không khả dụng trên bản dựng này").assertIsDisplayed()
        composeRule.onNodeWithTag(AccountTestTags.NOTIFICATIONS_ROW).performClick()
        assertEquals(3, clicks)

        locale = AppLocale.EN
        status = AccountNotificationRowState.Granted
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Notifications").assertIsDisplayed()
        composeRule.onNodeWithText("On").assertIsDisplayed()

        status = AccountNotificationRowState.Deferred
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Not enabled").assertIsDisplayed()

        status = AccountNotificationRowState.Denied
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Turned off").assertIsDisplayed()

        status = AccountNotificationRowState.Unavailable
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Unavailable").assertIsDisplayed()
    }
}
