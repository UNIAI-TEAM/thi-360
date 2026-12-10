package vn.unicom.thi360.feature.question

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color as AndroidColor
import android.graphics.Paint
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import com.github.takahirom.roborazzi.captureRoboImage
import java.io.ByteArrayOutputStream
import java.math.BigDecimal
import java.nio.file.Files
import okhttp3.mockwebserver.MockResponse
import okio.Buffer
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import vn.unicom.thi360.core.network.generated.model.SingleChoiceAnswer
import vn.unicom.thi360.core.preferences.ThemeMode
import vn.unicom.thi360.core.storage.Tokens
import vn.unicom.thi360.feature.question.model.AnswerFormat
import vn.unicom.thi360.feature.question.model.ChoiceOptionItem
import vn.unicom.thi360.feature.question.model.ItemOutcome
import vn.unicom.thi360.feature.question.model.ItemReview
import vn.unicom.thi360.feature.question.model.ItemReviewKey
import vn.unicom.thi360.feature.question.model.QuestionItem
import vn.unicom.thi360.feature.question.model.QuestionMode
import vn.unicom.thi360.feature.question.ui.QuestionView
import vn.unicom.thi360.feature.richcontent.assets.AttemptAssetSource
import vn.unicom.thi360.feature.richcontent.ui.RichContentTestTags
import vn.unicom.thi360.testing.PortalTestHarness

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class QuestionSamplesScreenshotTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    @Config(qualifiers = "w360dp-h640dp-xhdpi")
    fun question_review_choice_light() {
        val sample = QuestionSamplesLoader.loadByKey("single")
        composeRule.setContent {
            QuestionTestHost(themeMode = ThemeMode.LIGHT) {
                QuestionView(
                    item = sample.item,
                    answer = sample.submitted,
                    mode = QuestionMode.Review(sample.review),
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                )
            }
        }
        composeRule.waitForIdle()
        composeRule.onRoot().captureRoboImage("src/test/snapshots/question_review_choice_light.png")
    }

    @Test
    @Config(qualifiers = "w360dp-h640dp-xhdpi")
    fun question_review_choice_dark() {
        val sample = QuestionSamplesLoader.loadByKey("single")
        composeRule.setContent {
            QuestionTestHost(themeMode = ThemeMode.DARK) {
                QuestionView(
                    item = sample.item,
                    answer = sample.submitted,
                    mode = QuestionMode.Review(sample.review),
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                )
            }
        }
        composeRule.waitForIdle()
        composeRule.onRoot().captureRoboImage("src/test/snapshots/question_review_choice_dark.png")
    }

    @Test
    @Config(qualifiers = "w360dp-h640dp-xhdpi")
    fun question_short_symbol_light() {
        val item = QuestionItem.ShortAnswer(
            id = "snap-chem",
            displayNo = 15,
            stem = "<p>Viết công thức ion đồng(II) trong dung dịch.</p>",
            answerFormat = AnswerFormat.CHEM_FORMULA,
            inputHint = "Viết công thức ion, ví dụ Fe2+",
        )
        composeRule.setContent {
            QuestionTestHost(themeMode = ThemeMode.LIGHT) {
                QuestionView(
                    item = item,
                    answer = null,
                    mode = QuestionMode.Answering,
                )
            }
        }
        composeRule.waitForIdle()
        composeRule.onRoot().captureRoboImage("src/test/snapshots/question_short_symbol_light.png")
    }

    @Test
    @Config(qualifiers = "w360dp-h640dp-xhdpi")
    fun question_cloze_light() {
        val sample = QuestionSamplesLoader.loadByKey("cloze")
        composeRule.setContent {
            QuestionTestHost(themeMode = ThemeMode.LIGHT) {
                QuestionView(
                    item = sample.item,
                    answer = sample.submitted,
                    mode = QuestionMode.Answering,
                )
            }
        }
        composeRule.waitForIdle()
        composeRule.onRoot().captureRoboImage("src/test/snapshots/question_cloze_light.png")
    }

    @Test
    @Config(qualifiers = "w360dp-h640dp-xhdpi")
    fun question_essay_dark() {
        val sample = QuestionSamplesLoader.loadByKey("essay")
        composeRule.setContent {
            QuestionTestHost(themeMode = ThemeMode.DARK) {
                QuestionView(
                    item = sample.item,
                    answer = sample.submitted,
                    mode = QuestionMode.Answering,
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                )
            }
        }
        composeRule.waitForIdle()
        composeRule.onRoot().captureRoboImage("src/test/snapshots/question_essay_dark.png")
    }

    private fun createInkPng(inkColor: Int, bgColor: Int = AndroidColor.TRANSPARENT): ByteArray {
        val bmp = Bitmap.createBitmap(160, 44, Bitmap.Config.ARGB_8888)
        bmp.eraseColor(bgColor)
        val canvas = Canvas(bmp)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = inkColor
            strokeWidth = 4f
            style = Paint.Style.STROKE
        }
        canvas.drawLine(14f, 22f, 146f, 22f, paint)
        canvas.drawRect(30f, 8f, 64f, 18f, paint)
        canvas.drawRect(88f, 26f, 128f, 36f, paint)
        val out = ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
        bmp.recycle()
        return out.toByteArray()
    }

    private fun captureTransparentImagesQuestion(name: String, themeMode: ThemeMode) {
        val cacheDir = Files.createTempDirectory("thi360-q-transparent-").toFile()
        val attemptId = "att-q-snap-${themeMode.name}"
        val darkInkId = "10000000-0000-4000-8000-000000000001"
        val lightInkId = "10000000-0000-4000-8000-000000000002"
        val darkInkPng = createInkPng(AndroidColor.BLACK)
        val lightInkPng = createInkPng(AndroidColor.WHITE)
        val tokens = Tokens("tok", "ref", 300, 604800, false, "acc")

        try {
            PortalTestHarness.create(initialTokens = tokens) {
                respond("GET", "/api/v1/me/attempts/$attemptId/assets/$darkInkId") {
                    MockResponse().setResponseCode(200).addHeader("Content-Type", "image/png").setBody(Buffer().write(darkInkPng))
                }
                respond("GET", "/api/v1/me/attempts/$attemptId/assets/$lightInkId") {
                    MockResponse().setResponseCode(200).addHeader("Content-Type", "image/png").setBody(Buffer().write(lightInkPng))
                }
            }.use { harness ->
                val assets = AttemptAssetSource(
                    attemptId = attemptId,
                    baseUrl = harness.server.url("/"),
                    client = harness.stack.authenticatedOkHttpClient,
                    cacheDir = cacheDir,
                )
                val item = QuestionItem.SingleChoice(
                    id = "snap-transparent",
                    displayNo = 1,
                    stem = """<p>Biểu thức nền trong suốt:</p><p><img src="/api/v1/me/attempts/$attemptId/assets/$darkInkId" data-asset-id="$darkInkId" alt="Dark ink formula" /></p>""",
                    options = listOf(
                        ChoiceOptionItem("a", """<p><img src="/api/v1/me/attempts/$attemptId/assets/$darkInkId" data-asset-id="$darkInkId" alt="Option A" /></p>"""),
                        ChoiceOptionItem("b", """<p><img src="/api/v1/me/attempts/$attemptId/assets/$lightInkId" data-asset-id="$lightInkId" alt="Option B" /></p>"""),
                    ),
                )
                val review = ItemReview(
                    outcome = ItemOutcome.CORRECT,
                    earned = BigDecimal.ONE,
                    max = BigDecimal.ONE,
                    key = ItemReviewKey.Choice(setOf("a")),
                )

                composeRule.setContent {
                    QuestionTestHost(themeMode = themeMode) {
                        QuestionView(
                            item = item,
                            answer = SingleChoiceAnswer(optionId = "a"),
                            mode = QuestionMode.Review(review),
                            assets = assets,
                            modifier = Modifier.verticalScroll(rememberScrollState()),
                        )
                    }
                }
                composeRule.waitUntil(timeoutMillis = 5_000) {
                    composeRule.onAllNodes(hasTestTag(RichContentTestTags.IMAGE_CONTENT))
                        .fetchSemanticsNodes().size >= 3
                }
                composeRule.waitForIdle()
                Thread.sleep(200)
                composeRule.waitForIdle()
                composeRule.onRoot().captureRoboImage("src/test/snapshots/$name.png")
            }
        } finally {
            cacheDir.deleteRecursively()
        }
    }

    @Test
    @Config(qualifiers = "w360dp-h640dp-xhdpi")
    fun question_transparent_images_light() =
        captureTransparentImagesQuestion("question_transparent_images_light", ThemeMode.LIGHT)

    @Test
    @Config(qualifiers = "w360dp-h640dp-xhdpi")
    fun question_transparent_images_dark() =
        captureTransparentImagesQuestion("question_transparent_images_dark", ThemeMode.DARK)
}
