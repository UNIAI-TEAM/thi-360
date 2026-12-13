package vn.unicom.thi360.feature.result.review

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color as AndroidColor
import android.graphics.Paint
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import com.github.takahirom.roborazzi.captureRoboImage
import java.io.ByteArrayOutputStream
import java.math.BigDecimal
import java.nio.file.Files
import java.util.UUID
import okhttp3.mockwebserver.MockResponse
import okio.Buffer
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import vn.unicom.thi360.core.network.generated.model.AttemptPreliminaryCriterion
import vn.unicom.thi360.core.network.generated.model.AttemptPreliminaryItem
import vn.unicom.thi360.core.network.generated.model.AttemptResultResponse
import vn.unicom.thi360.core.network.generated.model.AttemptReviewItem
import vn.unicom.thi360.core.network.generated.model.AttemptReviewOption
import vn.unicom.thi360.core.network.generated.model.AttemptReviewPart
import vn.unicom.thi360.core.network.generated.model.AttemptReviewQuestionBody
import vn.unicom.thi360.core.network.generated.model.AttemptReviewResponse
import vn.unicom.thi360.core.network.generated.model.EssayAnswer
import vn.unicom.thi360.core.preferences.AppLocale
import vn.unicom.thi360.core.preferences.AppPreferences
import vn.unicom.thi360.core.preferences.ThemeMode
import vn.unicom.thi360.core.storage.Tokens
import vn.unicom.thi360.core.theme.Thi360Theme
import vn.unicom.thi360.core.ui.LoadState
import vn.unicom.thi360.feature.result.ResultTestFixtures
import vn.unicom.thi360.feature.richcontent.assets.AttemptAssetSource
import vn.unicom.thi360.feature.richcontent.formula.SourceBoxFormulaEngine
import vn.unicom.thi360.feature.richcontent.ui.RichContentTestTags
import vn.unicom.thi360.testing.PortalTestHarness

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ReviewScreenshotTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun capture(
        name: String,
        themeMode: ThemeMode,
        model: ReviewModel,
        headerResult: AttemptResultResponse?,
        selectedPartIndex: Int = 0,
    ) {
        composeRule.setContent {
            Thi360Theme(
                preferences = AppPreferences(locale = AppLocale.VI, themeMode = themeMode),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Thi360Theme.colors.bgPage),
                ) {
                    ReviewScreen(
                        uiState = ReviewUiState(
                            attemptId = ResultTestFixtures.ATTEMPT_UUID_1,
                            loadState = LoadState.Loaded(model),
                            headerResult = headerResult,
                            selectedPartIndex = selectedPartIndex,
                        ),
                        onBack = {},
                        onRetry = {},
                        onSelectPart = {},
                        onSelectGroup = {},
                        onPreviousGroup = { null },
                        onNextGroup = { null },
                        onGoToMyExams = {},
                        onGoToHistory = {},
                        formulaEngine = SourceBoxFormulaEngine(),
                    )
                }
            }
        }
        composeRule.waitForIdle()
        composeRule.onRoot().captureRoboImage("src/test/snapshots/$name.png")
    }

    private fun fullSolutionModel() = ReviewMapper.map(ResultTestFixtures.loadReview("full-solution"))
    private fun pendingReviewModel() = ReviewMapper.map(ResultTestFixtures.loadReview("pending-review"))
    private fun pendingEssayPreliminaryModel(): ReviewModel {
        val partId = UUID.fromString("11111111-1111-4111-8111-111111111111")
        val itemId = UUID.fromString("22222222-2222-4222-8222-222222222222")
        return ReviewMapper.map(
            AttemptReviewResponse(
                attemptId = UUID.fromString(ResultTestFixtures.ATTEMPT_UUID_1),
                state = AttemptReviewResponse.State.PENDING_REVIEW,
                parts = listOf(
                    AttemptReviewPart(
                        partId = partId,
                        partCode = "VAN",
                        partName = "Tự luận Ngữ văn",
                        ord = 0,
                        state = "CLOSED",
                        pendingReview = true,
                    ),
                ),
                items = listOf(
                    AttemptReviewItem(
                        itemId = itemId,
                        partId = partId,
                        partCode = "VAN",
                        displayNo = 1,
                        ord = 1,
                        questionType = AttemptReviewItem.QuestionType.ESSAY,
                        content = "<p>Viết đoạn văn nghị luận xã hội trình bày suy nghĩ về tinh thần tự học.</p>",
                        studentAnswer = EssayAnswer(
                            html = "<p>Tự học giúp mỗi người chủ động mở rộng tri thức và rèn luyện tư duy độc lập.</p>",
                            wordCount = 17,
                        ),
                        pointsMax = BigDecimal("10"),
                        outcome = AttemptReviewItem.Outcome.PENDING_REVIEW,
                        preliminary = AttemptPreliminaryItem(
                            itemId = itemId,
                            number = 1,
                            points = BigDecimal("7.5"),
                            max = BigDecimal("10"),
                            criteria = listOf(
                                AttemptPreliminaryCriterion(
                                    id = "c1",
                                    name = "Nội dung và lập luận",
                                    points = BigDecimal("4.5"),
                                    max = BigDecimal("6"),
                                    reason = "Nêu rõ vai trò của tự học và có ví dụ phù hợp.",
                                ),
                                AttemptPreliminaryCriterion(
                                    id = "c2",
                                    name = "Bố cục và diễn đạt",
                                    points = BigDecimal("3"),
                                    max = BigDecimal("4"),
                                    reason = "Mạch lạc, ít lỗi chính tả.",
                                ),
                            ),
                            summary = "Bài viết bám sát yêu cầu, có thể bổ sung thêm dẫn chứng thực tế.",
                        ),
                    ),
                ),
            ),
        )
    }

    private fun scoredHeader() = ResultTestFixtures.loadResult("scored")
    private fun pendingHeader() = ResultTestFixtures.loadResult("pending-review")
    private fun preliminaryHeader() = ResultTestFixtures.loadResult("preliminary")

    @Test
    @Config(qualifiers = "w360dp-h640dp-xhdpi")
    fun review_full_360x640_light() =
        capture("review_full_360x640_light", ThemeMode.LIGHT, fullSolutionModel(), scoredHeader())

    @Test
    @Config(qualifiers = "w360dp-h640dp-xhdpi")
    fun review_full_360x640_dark() =
        capture("review_full_360x640_dark", ThemeMode.DARK, fullSolutionModel(), scoredHeader())

    @Test
    @Config(qualifiers = "w412dp-h915dp-xhdpi")
    fun review_full_412x915_light() =
        capture("review_full_412x915_light", ThemeMode.LIGHT, fullSolutionModel(), scoredHeader())

    @Test
    @Config(qualifiers = "w412dp-h915dp-xhdpi")
    fun review_full_412x915_dark() =
        capture("review_full_412x915_dark", ThemeMode.DARK, fullSolutionModel(), scoredHeader())

    @Test
    @Config(qualifiers = "w412dp-h915dp-xhdpi")
    fun review_pending_412x915_light() =
        capture("review_pending_412x915_light", ThemeMode.LIGHT, pendingReviewModel(), pendingHeader(), selectedPartIndex = 1)

    @Test
    @Config(qualifiers = "w412dp-h1200dp-xhdpi")
    fun review_essay_preliminary_412x1200_light() =
        capture("review_essay_preliminary_412x1200_light", ThemeMode.LIGHT, pendingEssayPreliminaryModel(), preliminaryHeader())

    @Test
    @Config(qualifiers = "w412dp-h1200dp-xhdpi")
    fun review_essay_preliminary_412x1200_dark() =
        capture("review_essay_preliminary_412x1200_dark", ThemeMode.DARK, pendingEssayPreliminaryModel(), preliminaryHeader())

    @Test
    @Config(qualifiers = "w840dp-h720dp-xhdpi")
    fun review_full_840x720_light() =
        capture("review_full_840x720_light", ThemeMode.LIGHT, fullSolutionModel(), scoredHeader())

    @Test
    @Config(qualifiers = "w840dp-h720dp-xhdpi")
    fun review_full_840x720_dark() =
        capture("review_full_840x720_dark", ThemeMode.DARK, fullSolutionModel(), scoredHeader())

    @Test
    @Config(qualifiers = "w1280dp-h800dp-xhdpi")
    fun review_full_1280x800_light() =
        capture("review_full_1280x800_light", ThemeMode.LIGHT, fullSolutionModel(), scoredHeader())

    @Test
    @Config(qualifiers = "w1280dp-h800dp-xhdpi")
    fun review_full_1280x800_dark() =
        capture("review_full_1280x800_dark", ThemeMode.DARK, fullSolutionModel(), scoredHeader())

    private fun createInkPng(inkColor: Int): ByteArray {
        val bmp = Bitmap.createBitmap(160, 44, Bitmap.Config.ARGB_8888)
        bmp.eraseColor(AndroidColor.TRANSPARENT)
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

    private fun captureTransparentReview(name: String, themeMode: ThemeMode) {
        val cacheDir = Files.createTempDirectory("thi360-rev-transparent-").toFile()
        val attemptId = ResultTestFixtures.ATTEMPT_UUID_1
        val darkInkId = "20000000-0000-4000-8000-000000000001"
        val lightInkId = "20000000-0000-4000-8000-000000000002"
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
                val partId = UUID.fromString("11111111-1111-4111-8111-111111111111")
                val response = AttemptReviewResponse(
                    attemptId = UUID.fromString(attemptId),
                    state = AttemptReviewResponse.State.SCORED,
                    parts = listOf(AttemptReviewPart(partId = partId, partCode = "P1", ord = 0, state = "CLOSED")),
                    items = listOf(
                        AttemptReviewItem(
                            itemId = UUID.fromString("22222222-2222-4222-8222-222222222222"),
                            partId = partId,
                            partCode = "P1",
                            displayNo = 1,
                            ord = 1,
                            questionType = AttemptReviewItem.QuestionType.SINGLE_CHOICE,
                            content = """<p>Câu có ảnh công thức trong suốt:</p><p><img src="/api/v1/me/attempts/$attemptId/assets/$darkInkId" data-asset-id="$darkInkId" alt="Dark ink formula" /></p>""",
                            body = AttemptReviewQuestionBody(
                                options = listOf(
                                    AttemptReviewOption(id = "a", content = """<p><img src="/api/v1/me/attempts/$attemptId/assets/$darkInkId" data-asset-id="$darkInkId" alt="Option A" /></p>"""),
                                    AttemptReviewOption(id = "b", content = """<p><img src="/api/v1/me/attempts/$attemptId/assets/$lightInkId" data-asset-id="$lightInkId" alt="Option B" /></p>"""),
                                ),
                            ),
                            pointsMax = BigDecimal.ONE,
                            earnedPoints = BigDecimal.ONE,
                            outcome = AttemptReviewItem.Outcome.CORRECT,
                        ),
                    ),
                )
                val model = ReviewMapper.map(response)
                composeRule.setContent {
                    Thi360Theme(
                        preferences = AppPreferences(locale = AppLocale.VI, themeMode = themeMode),
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(Thi360Theme.colors.bgPage),
                        ) {
                            ReviewScreen(
                                uiState = ReviewUiState(
                                    attemptId = attemptId,
                                    loadState = LoadState.Loaded(model),
                                    headerResult = scoredHeader(),
                                    selectedPartIndex = 0,
                                ),
                                onBack = {},
                                onRetry = {},
                                onSelectPart = {},
                                onSelectGroup = {},
                                onPreviousGroup = { null },
                                onNextGroup = { null },
                                onGoToMyExams = {},
                                onGoToHistory = {},
                                assets = assets,
                                formulaEngine = SourceBoxFormulaEngine(),
                            )
                        }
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
    fun review_transparent_images_360x640_light() =
        captureTransparentReview("review_transparent_images_360x640_light", ThemeMode.LIGHT)

    @Test
    @Config(qualifiers = "w360dp-h640dp-xhdpi")
    fun review_transparent_images_360x640_dark() =
        captureTransparentReview("review_transparent_images_360x640_dark", ThemeMode.DARK)
}
