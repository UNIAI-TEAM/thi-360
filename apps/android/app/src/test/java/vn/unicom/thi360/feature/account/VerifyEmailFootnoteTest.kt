package vn.unicom.thi360.feature.account

import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollTo
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import vn.unicom.thi360.core.preferences.AppLocale
import vn.unicom.thi360.shell.Destination
import vn.unicom.thi360.testing.AppRootTestHarness

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w412dp-h2400dp")
class VerifyEmailFootnoteTest {

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var harness: AppRootTestHarness

    @Before
    fun setUp() {
        harness = AppRootTestHarness(composeRule)
        harness.server.respondApiFixture("GET", "/api/v1/me/profile", 200, "me-profile-update-200.json")
        harness.server.respondDynamic("POST", "/api/v1/me/email/verification") {
            okhttp3.mockwebserver.MockResponse().setResponseCode(202)
        }
    }

    @After
    fun tearDown() {
        harness.close()
    }

    private fun assertFootnote(locale: AppLocale, expected: String) {
        harness.mount(locale)
        harness.openTab(Destination.Account)
        composeRule.runOnIdle { harness.navigator.openProfileVerifyEmail() }
        harness.awaitTag(VerifyEmailTestTags.FOOTNOTE)
        composeRule.onNodeWithTag(VerifyEmailTestTags.FOOTNOTE).performScrollTo().assertTextEquals(expected)
    }

    @Test
    fun vietnameseFootnoteDoesNotMentionBuying() = assertFootnote(
        AppLocale.VI,
        "Chưa xác minh bạn vẫn làm bài được, nhưng chưa dùng email này để đặt lại mật khẩu. " +
            "Bạn có thể xác minh lại ở Hồ sơ. Gửi lại mã tối đa 5 lần mỗi ngày.",
    )

    @Test
    fun englishFootnoteDoesNotMentionBuying() = assertFootnote(
        AppLocale.EN,
        "Until verified you can still take exams, but this email cannot be used to reset your password. " +
            "You can verify it again in your Profile. You can resend the code up to 5 times a day.",
    )
}
