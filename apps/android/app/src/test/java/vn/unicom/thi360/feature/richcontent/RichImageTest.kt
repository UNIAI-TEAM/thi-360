package vn.unicom.thi360.feature.richcontent

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color as AndroidColor
import android.graphics.ColorFilter
import android.graphics.Matrix
import android.graphics.PixelFormat
import android.graphics.drawable.Drawable
import android.text.Spanned
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.abs
import okhttp3.mockwebserver.MockResponse
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import vn.unicom.thi360.core.network.generated.model.AnswerValue
import vn.unicom.thi360.core.network.generated.model.ClozeAnswer
import vn.unicom.thi360.core.preferences.AppLocale
import vn.unicom.thi360.core.preferences.AppPreferences
import vn.unicom.thi360.core.preferences.ThemeMode
import vn.unicom.thi360.core.storage.Tokens
import vn.unicom.thi360.core.theme.Thi360Theme
import vn.unicom.thi360.core.ui.TransparentImageContrast
import vn.unicom.thi360.feature.question.QuestionSamplesLoader
import vn.unicom.thi360.feature.question.findAllEditTexts
import vn.unicom.thi360.feature.question.model.QuestionItem
import vn.unicom.thi360.feature.question.model.QuestionMode
import vn.unicom.thi360.feature.question.ui.QuestionTestTags
import vn.unicom.thi360.feature.question.ui.QuestionView
import vn.unicom.thi360.feature.richcontent.assets.AttemptAssetSource
import vn.unicom.thi360.feature.richcontent.formula.FormulaEngine
import vn.unicom.thi360.feature.richcontent.formula.FormulaRenderResult
import vn.unicom.thi360.feature.richcontent.formula.SourceBoxFormulaEngine
import vn.unicom.thi360.feature.richcontent.model.FigureWidth
import vn.unicom.thi360.feature.richcontent.model.RichBlock
import vn.unicom.thi360.feature.richcontent.model.RichInline
import vn.unicom.thi360.feature.richcontent.parser.RichHtmlParser
import vn.unicom.thi360.feature.richcontent.ui.INLINE_IMAGE_PLACEHOLDER_HEIGHT_DP
import vn.unicom.thi360.feature.richcontent.ui.INLINE_IMAGE_PLACEHOLDER_WIDTH_DP
import vn.unicom.thi360.feature.richcontent.ui.InlineImagePlaceholderSpan
import vn.unicom.thi360.feature.richcontent.ui.LocalFormulaEngine
import vn.unicom.thi360.feature.richcontent.ui.ParagraphSegment
import vn.unicom.thi360.feature.richcontent.ui.RaTeXSpan
import vn.unicom.thi360.feature.richcontent.ui.RichContentPalette
import vn.unicom.thi360.feature.richcontent.ui.RichContentTestTags
import vn.unicom.thi360.feature.richcontent.ui.RichContentView
import vn.unicom.thi360.feature.richcontent.ui.RichImageSizing
import vn.unicom.thi360.feature.richcontent.ui.RichInlineLayoutPlanner
import vn.unicom.thi360.feature.richcontent.ui.resolveRichImageSizeDp
import vn.unicom.thi360.testing.ContractFixtureIndex
import vn.unicom.thi360.testing.PortalTestHarness

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class RichImageTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private lateinit var cacheDir: File
    private lateinit var samplePng: ByteArray

    @Before
    fun setUp() {
        TransparentImageContrast.clearCache()
        cacheDir = Files.createTempDirectory("thi360-rich-image-test-").toFile()
        samplePng = requireNotNull(javaClass.classLoader?.getResourceAsStream("richcontent/sample.png"))
            .use { it.readBytes() }
    }

    @After
    fun tearDown() {
        TransparentImageContrast.clearCache()
        cacheDir.deleteRecursively()
    }

    private fun testTokens() = Tokens(
        accessToken = "tok-image-test",
        refreshToken = "ref-image-test",
        accessExpiresIn = 300,
        refreshExpiresIn = 604800,
        mustChangePassword = false,
        accountId = "acc-img",
    )

    @Test
    fun resolveRichImageSizeDpHandlesInlineAndFigureCases() {
        // Small inline image (23×41) in 350dp column renders at 23dp × 41dp (1 px = 1 dp)
        val smallInline = resolveRichImageSizeDp(
            sizing = RichImageSizing.Intrinsic,
            availableWidthDp = 350f,
            intrinsicWidthPx = 23,
            intrinsicHeightPx = 41,
        )
        assertEquals(23f, smallInline.widthDp, 0.01f)
        assertEquals(41f, smallInline.heightDp, 0.01f)

        // Wide inline image (800×400) in 350dp column clamps to 350dp preserving aspect ratio
        val wideInline = resolveRichImageSizeDp(
            sizing = RichImageSizing.Intrinsic,
            availableWidthDp = 350f,
            intrinsicWidthPx = 800,
            intrinsicHeightPx = 400,
        )
        assertEquals(350f, wideInline.widthDp, 0.01f)
        assertEquals(175f, wideInline.heightDp, 0.01f)

        // HTML width/height attributes take precedence and clamp to column width when oversized
        val attrInline = resolveRichImageSizeDp(
            sizing = RichImageSizing.Intrinsic,
            availableWidthDp = 350f,
            attributeWidthPx = 64,
            attributeHeightPx = 32,
            intrinsicWidthPx = 128,
            intrinsicHeightPx = 64,
        )
        assertEquals(64f, attrInline.widthDp, 0.01f)
        assertEquals(32f, attrInline.heightDp, 0.01f)

        val wideAttrInline = resolveRichImageSizeDp(
            sizing = RichImageSizing.Intrinsic,
            availableWidthDp = 350f,
            attributeWidthPx = 700,
            attributeHeightPx = 350,
            intrinsicWidthPx = 700,
            intrinsicHeightPx = 350,
        )
        assertEquals(350f, wideAttrInline.widthDp, 0.01f)
        assertEquals(175f, wideAttrInline.heightDp, 0.01f)

        // Width-only attribute derives height from loaded bitmap aspect ratio
        val widthOnlyAttr = resolveRichImageSizeDp(
            sizing = RichImageSizing.Intrinsic,
            availableWidthDp = 350f,
            attributeWidthPx = 100,
            attributeHeightPx = null,
            intrinsicWidthPx = 400,
            intrinsicHeightPx = 200,
        )
        assertEquals(100f, widthOnlyAttr.widthDp, 0.01f)
        assertEquals(50f, widthOnlyAttr.heightDp, 0.01f)

        // Inline loading placeholder without attributes stays compact instead of filling column
        val inlineLoading = resolveRichImageSizeDp(
            sizing = RichImageSizing.Intrinsic,
            availableWidthDp = 350f,
        )
        assertEquals(INLINE_IMAGE_PLACEHOLDER_WIDTH_DP, inlineLoading.widthDp, 0.01f)
        assertEquals(INLINE_IMAGE_PLACEHOLDER_HEIGHT_DP, inlineLoading.heightDp, 0.01f)
        assertTrue("Inline loading placeholder must be compact", inlineLoading.widthDp < 100f)

        // Figure full still fills the column width even for a small image
        val figureFull = resolveRichImageSizeDp(
            sizing = RichImageSizing.Figure(FigureWidth.Full),
            availableWidthDp = 350f,
            intrinsicWidthPx = 23,
            intrinsicHeightPx = 41,
        )
        assertEquals(350f, figureFull.widthDp, 0.01f)
        assertEquals(350f * 41f / 23f, figureFull.heightDp, 0.5f)

        // Figure medium and small keep their column fractions
        val figureMedium = resolveRichImageSizeDp(
            sizing = RichImageSizing.Figure(FigureWidth.Medium),
            availableWidthDp = 350f,
            intrinsicWidthPx = 160,
            intrinsicHeightPx = 100,
        )
        assertEquals(245f, figureMedium.widthDp, 0.01f)

        val figureSmall = resolveRichImageSizeDp(
            sizing = RichImageSizing.Figure(FigureWidth.Small),
            availableWidthDp = 350f,
            intrinsicWidthPx = 160,
            intrinsicHeightPx = 100,
        )
        assertEquals(140f, figureSmall.widthDp, 0.01f)
    }

    @Test
    @Config(qualifiers = "w390dp-h844dp-xhdpi")
    fun inlineSmallImageRendersAtIntrinsicSizeNotFullColumnWidth() {
        val assetId = "88888888-1111-4111-8111-111111111111"
        val attemptId = "att-inline-small"
        val tinyPng = createSyntheticPng(
            width = 23,
            height = 41,
            backgroundArgb = AndroidColor.TRANSPARENT,
            centerArgb = AndroidColor.BLACK,
        )
        val html = """<p><img src="/api/v1/me/attempts/$attemptId/assets/$assetId" data-asset-id="$assetId" alt="Công thức nhỏ"></p>"""
        val doc = RichHtmlParser.parse(html)

        PortalTestHarness.create(initialTokens = testTokens()) {
            respond("GET", "/api/v1/me/attempts/$attemptId/assets/$assetId") {
                MockResponse()
                    .setResponseCode(200)
                    .addHeader("Content-Type", "image/png")
                    .setBody(Buffer().write(tinyPng))
            }
        }.use { harness ->
            val assetSource = AttemptAssetSource(
                attemptId = attemptId,
                baseUrl = harness.server.url("/"),
                client = harness.stack.authenticatedOkHttpClient,
                cacheDir = cacheDir,
            )

            composeRule.setContent {
                Thi360Theme(preferences = AppPreferences(locale = AppLocale.VI, themeMode = ThemeMode.LIGHT)) {
                    CompositionLocalProvider(LocalFormulaEngine provides SourceBoxFormulaEngine()) {
                        Box(modifier = Modifier.width(350.dp)) {
                            RichContentView(document = doc, assets = assetSource)
                        }
                    }
                }
            }

            composeRule.waitUntil(timeoutMillis = 5_000) {
                runCatching {
                    composeRule.onNodeWithTag(RichContentTestTags.IMAGE_CONTENT).assertIsDisplayed()
                    true
                }.getOrDefault(false)
            }

            val imgBounds = composeRule.onNodeWithTag(RichContentTestTags.IMAGE_CONTENT).getUnclippedBoundsInRoot()
            assertEquals("Inline 23×41 image width must be ~23dp", 23f, (imgBounds.right - imgBounds.left).value, 1.5f)
            assertEquals("Inline 23×41 image height must be ~41dp", 41f, (imgBounds.bottom - imgBounds.top).value, 1.5f)
        }
    }

    @Test
    @Config(qualifiers = "w390dp-h844dp-xhdpi")
    fun inlineWideImageClampsToColumnWidthPreservingAspectRatio() {
        val assetId = "88888888-2222-4111-8111-111111111111"
        val attemptId = "att-inline-wide"
        val widePng = createSyntheticPng(
            width = 800,
            height = 400,
            backgroundArgb = AndroidColor.WHITE,
            centerArgb = AndroidColor.BLACK,
        )
        val html = """<p><img src="/api/v1/me/attempts/$attemptId/assets/$assetId" data-asset-id="$assetId" alt="Ảnh rộng"></p>"""
        val doc = RichHtmlParser.parse(html)

        PortalTestHarness.create(initialTokens = testTokens()) {
            respond("GET", "/api/v1/me/attempts/$attemptId/assets/$assetId") {
                MockResponse()
                    .setResponseCode(200)
                    .addHeader("Content-Type", "image/png")
                    .setBody(Buffer().write(widePng))
            }
        }.use { harness ->
            val assetSource = AttemptAssetSource(
                attemptId = attemptId,
                baseUrl = harness.server.url("/"),
                client = harness.stack.authenticatedOkHttpClient,
                cacheDir = cacheDir,
            )

            composeRule.setContent {
                Thi360Theme(preferences = AppPreferences(locale = AppLocale.VI, themeMode = ThemeMode.LIGHT)) {
                    CompositionLocalProvider(LocalFormulaEngine provides SourceBoxFormulaEngine()) {
                        Box(modifier = Modifier.width(350.dp)) {
                            RichContentView(document = doc, assets = assetSource)
                        }
                    }
                }
            }

            composeRule.waitUntil(timeoutMillis = 5_000) {
                runCatching {
                    composeRule.onNodeWithTag(RichContentTestTags.IMAGE_CONTENT).assertIsDisplayed()
                    true
                }.getOrDefault(false)
            }

            val imgBounds = composeRule.onNodeWithTag(RichContentTestTags.IMAGE_CONTENT).getUnclippedBoundsInRoot()
            assertEquals("Wide inline image must clamp to column width 350dp", 350f, (imgBounds.right - imgBounds.left).value, 1.5f)
            assertEquals("Wide inline image must preserve 2:1 aspect ratio", 175f, (imgBounds.bottom - imgBounds.top).value, 1.5f)
        }
    }

    @Test
    @Config(qualifiers = "w390dp-h844dp-xhdpi")
    fun inlineLoadingPlaceholderIsCompact() {
        val assetId = "88888888-3333-4111-8111-111111111111"
        val attemptId = "att-inline-loading"
        val release = CountDownLatch(1)
        val tinyPng = createSyntheticPng(
            width = 23,
            height = 41,
            backgroundArgb = AndroidColor.TRANSPARENT,
            centerArgb = AndroidColor.BLACK,
        )
        val html = """<p><img src="/api/v1/me/attempts/$attemptId/assets/$assetId" data-asset-id="$assetId" alt="Đang tải công thức"></p>"""
        val doc = RichHtmlParser.parse(html)

        PortalTestHarness.create(initialTokens = testTokens()) {
            respondDynamic("GET", "/api/v1/me/attempts/$attemptId/assets/$assetId") {
                release.await(5, TimeUnit.SECONDS)
                MockResponse()
                    .setResponseCode(200)
                    .addHeader("Content-Type", "image/png")
                    .setBody(Buffer().write(tinyPng))
            }
        }.use { harness ->
            val assetSource = AttemptAssetSource(
                attemptId = attemptId,
                baseUrl = harness.server.url("/"),
                client = harness.stack.authenticatedOkHttpClient,
                cacheDir = cacheDir,
            )

            try {
                composeRule.setContent {
                    Thi360Theme(preferences = AppPreferences(locale = AppLocale.VI, themeMode = ThemeMode.LIGHT)) {
                        CompositionLocalProvider(LocalFormulaEngine provides SourceBoxFormulaEngine()) {
                            Box(modifier = Modifier.width(350.dp)) {
                                RichContentView(document = doc, assets = assetSource)
                            }
                        }
                    }
                }

                composeRule.onNodeWithTag(RichContentTestTags.IMAGE_LOADING).assertIsDisplayed()
                val loadingBounds = composeRule.onNodeWithTag(RichContentTestTags.IMAGE_LOADING).getUnclippedBoundsInRoot()
                assertEquals(
                    "Inline loading placeholder width must stay compact",
                    INLINE_IMAGE_PLACEHOLDER_WIDTH_DP,
                    (loadingBounds.right - loadingBounds.left).value,
                    1.5f,
                )
                assertEquals(
                    "Inline loading placeholder height must stay compact",
                    INLINE_IMAGE_PLACEHOLDER_HEIGHT_DP,
                    (loadingBounds.bottom - loadingBounds.top).value,
                    1.5f,
                )
            } finally {
                release.countDown()
            }
        }
    }

    @Test
    @Config(qualifiers = "w390dp-h844dp-xhdpi")
    fun inlineImageStaysInSingleSpannableAndSameLineWithSurroundingText() {
        val assetId = "88888888-4444-4111-8111-111111111111"
        val attemptId = "att-inline-flow"
        val tinyPng = createSyntheticPng(
            width = 23,
            height = 41,
            backgroundArgb = AndroidColor.TRANSPARENT,
            centerArgb = AndroidColor.BLACK,
        )
        val html = """<p>x = <img src="/api/v1/me/attempts/$attemptId/assets/$assetId" data-asset-id="$assetId" alt="phân số"> .</p>"""
        val doc = RichHtmlParser.parse(html)
        val paragraph = doc.blocks.single() as RichBlock.Paragraph

        // Verify planner keeps paragraph as a single TextRun segment and buildSpannable embeds InlineImagePlaceholderSpan inline.
        lateinit var segments: List<ParagraphSegment>
        lateinit var builtSpannable: vn.unicom.thi360.feature.richcontent.ui.BuiltSpannable
        PortalTestHarness.create(initialTokens = testTokens()) {
            respond("GET", "/api/v1/me/attempts/$attemptId/assets/$assetId") {
                MockResponse()
                    .setResponseCode(200)
                    .addHeader("Content-Type", "image/png")
                    .setBody(Buffer().write(tinyPng))
            }
        }.use { harness ->
            val assetSource = AttemptAssetSource(
                attemptId = attemptId,
                baseUrl = harness.server.url("/"),
                client = harness.stack.authenticatedOkHttpClient,
                cacheDir = cacheDir,
            )

            composeRule.setContent {
                Thi360Theme(preferences = AppPreferences(locale = AppLocale.VI, themeMode = ThemeMode.LIGHT)) {
                    val palette = RichContentPalette.current()
                    segments = RichInlineLayoutPlanner.splitIntoSegments(
                        inlines = paragraph.inlines,
                        availableWidthPx = 700,
                        textSizePx = 32f,
                        palette = palette,
                        density = 2f,
                        formulaEngine = SourceBoxFormulaEngine(),
                    )
                    builtSpannable = RichInlineLayoutPlanner.buildSpannable(
                        inlines = paragraph.inlines,
                        preRenderedFormulas = emptyMap(),
                        palette = palette,
                        density = 2f,
                        effectiveBlankNumbers = emptyList(),
                        slotSizes = emptyMap(),
                        inlineImageSizes = mapOf(1 to (46 to 82)),
                        formulaEngine = SourceBoxFormulaEngine(),
                        textSizePx = 32f,
                    )
                    CompositionLocalProvider(LocalFormulaEngine provides SourceBoxFormulaEngine()) {
                        Box(modifier = Modifier.width(350.dp)) {
                            RichContentView(document = doc, assets = assetSource)
                        }
                    }
                }
            }

            composeRule.waitUntil(timeoutMillis = 5_000) {
                runCatching {
                    composeRule.onNodeWithTag(RichContentTestTags.IMAGE_CONTENT).assertIsDisplayed()
                    true
                }.getOrDefault(false)
            }

            assertEquals("x = \uFFFC .", builtSpannable.spannable.toString())
            assertEquals("x = phân số .", builtSpannable.accessibleText)
            val imageRange = builtSpannable.imageRanges.single()
            assertEquals(4, imageRange.start)
            assertEquals(5, imageRange.end)
            assertEquals(46, imageRange.widthPx)
            assertEquals(82, imageRange.heightPx)
            val placeholderSpans = builtSpannable.spannable.getSpans(4, 5, InlineImagePlaceholderSpan::class.java)
            assertEquals(1, placeholderSpans.size)

            assertEquals("Paragraph 'x = [img] .' must stay 1 segment", 1, segments.size)
            assertTrue(segments.single() is ParagraphSegment.TextRun)
            assertEquals(
                "Rendered tree must have 1 paragraph node containing inline image",
                1,
                composeRule.onAllNodes(hasTestTag(RichContentTestTags.PARAGRAPH)).fetchSemanticsNodes().size,
            )

            val paraBounds = composeRule.onNodeWithTag(RichContentTestTags.PARAGRAPH).getUnclippedBoundsInRoot()
            val imgBounds = composeRule.onNodeWithTag(RichContentTestTags.IMAGE_CONTENT).getUnclippedBoundsInRoot()

            assertEquals("Inline 23×41 image width must be ~23dp", 23f, (imgBounds.right - imgBounds.left).value, 1.5f)
            assertEquals("Inline 23×41 image height must be ~41dp", 41f, (imgBounds.bottom - imgBounds.top).value, 1.5f)
            assertTrue(
                "Inline image must follow 'x = ' on the same line (img.left=${imgBounds.left}, para.left=${paraBounds.left})",
                imgBounds.left > paraBounds.left + 8.dp,
            )
            val paraHeightDp = (paraBounds.bottom - paraBounds.top).value
            assertTrue(
                "Single line 'x = [23x41] .' must not wrap into stacked lines (paraHeightDp=$paraHeightDp)",
                paraHeightDp in 39f..60f,
            )
        }
    }

    @Test
    @Config(qualifiers = "w390dp-h844dp-xhdpi")
    fun inlineImageParagraphWithClozeSlotMeasuresRealSizeAt100And200FontScaleInAnsweringAndReview() {
        val assetId = "88888888-6666-4111-8111-111111111111"
        val attemptId = "att-inline-cloze-slot"
        val tinyPng = createSyntheticPng(
            width = 23,
            height = 41,
            backgroundArgb = AndroidColor.TRANSPARENT,
            centerArgb = AndroidColor.BLACK,
        )
        val sample = QuestionSamplesLoader.loadByKey("cloze")
        val baseCloze = sample.item as QuestionItem.Cloze
        val mixedCloze = baseCloze.copy(
            passage = """<p>Cho <img src="/api/v1/me/attempts/$attemptId/assets/$assetId" data-asset-id="$assetId" alt="công thức ảnh"> bằng [[b1]] và [[b2]].</p>""",
        )

        var fontScale by mutableFloatStateOf(1.0f)
        var mode by mutableStateOf<QuestionMode>(QuestionMode.Answering)
        var currentAnswer by mutableStateOf<AnswerValue?>(null)

        PortalTestHarness.create(initialTokens = testTokens()) {
            respond("GET", "/api/v1/me/attempts/$attemptId/assets/$assetId") {
                MockResponse()
                    .setResponseCode(200)
                    .addHeader("Content-Type", "image/png")
                    .setBody(Buffer().write(tinyPng))
            }
        }.use { harness ->
            val assetSource = AttemptAssetSource(
                attemptId = attemptId,
                baseUrl = harness.server.url("/"),
                client = harness.stack.authenticatedOkHttpClient,
                cacheDir = cacheDir,
            )

            composeRule.setContent {
                val baseDensity = LocalDensity.current
                CompositionLocalProvider(
                    LocalDensity provides Density(baseDensity.density, fontScale = fontScale),
                    LocalFormulaEngine provides SourceBoxFormulaEngine(),
                ) {
                    Thi360Theme(preferences = AppPreferences(locale = AppLocale.VI, themeMode = ThemeMode.LIGHT)) {
                        Box(modifier = Modifier.width(360.dp)) {
                            QuestionView(
                                item = mixedCloze,
                                answer = currentAnswer,
                                mode = mode,
                                assets = assetSource,
                                onAnswer = { currentAnswer = it },
                            )
                        }
                    }
                }
            }

            composeRule.waitUntil(timeoutMillis = 5_000) {
                runCatching {
                    composeRule.onNodeWithTag(RichContentTestTags.IMAGE_CONTENT).assertIsDisplayed()
                    true
                }.getOrDefault(false)
            }
            composeRule.waitForIdle()

            // 1. Answering @ 100% fontScale: inner EditText must keep >=80dp width and >=40dp height (not squeezed to 58x24 inside 80x36).
            val imgBounds = composeRule.onNodeWithTag(RichContentTestTags.IMAGE_CONTENT).getUnclippedBoundsInRoot()
            assertEquals(23f, (imgBounds.right - imgBounds.left).value, 1.5f)
            assertEquals(41f, (imgBounds.bottom - imgBounds.top).value, 1.5f)

            val b1Ans100 = composeRule.onNodeWithTag(QuestionTestTags.clozeBlank("b1")).assertIsDisplayed().getUnclippedBoundsInRoot()
            val b1Ans100W = (b1Ans100.right - b1Ans100.left).value
            val b1Ans100H = (b1Ans100.bottom - b1Ans100.top).value
            assertTrue("Answering 100% Cloze EditText width ($b1Ans100W dp) must be >= 79dp (not squeezed by 80dp cap)", b1Ans100W >= 79f)
            assertTrue("Answering 100% Cloze EditText height ($b1Ans100H dp) must be >= 39dp (not squeezed by 36dp cap)", b1Ans100H >= 39f)

            // Verify typing works inside the inline slot alongside the inline image.
            val editTexts = findAllEditTexts(composeRule.activity.window.decorView)
            assertEquals(2, editTexts.size)
            composeRule.runOnIdle { editTexts[0].setText("100") }
            composeRule.waitForIdle()
            composeRule.onNodeWithTag(QuestionTestTags.CLOZE_COUNTER).assertTextEquals("Đã điền 1/2 ô")

            // 2. Answering @ 200% fontScale: Cloze slot must expand with fontScale (~176dp inner width).
            fontScale = 2.0f
            composeRule.waitForIdle()
            val b1Ans200 = composeRule.onNodeWithTag(QuestionTestTags.clozeBlank("b1")).assertIsDisplayed().getUnclippedBoundsInRoot()
            val b1Ans200W = (b1Ans200.right - b1Ans200.left).value
            val b1Ans200H = (b1Ans200.bottom - b1Ans200.top).value
            assertTrue(
                "Answering 200% Cloze EditText width ($b1Ans200W dp) must scale up with fontScale (>= 160dp)",
                b1Ans200W >= 160f,
            )
            assertTrue("Answering 200% Cloze EditText height ($b1Ans200H dp) must stay >= 39dp", b1Ans200H >= 39f)

            // 3. Review @ 100% fontScale: testTag is applied after padding(horizontal=10dp, vertical=8dp) inside
            // widthIn(min=96dp).heightIn(min=48dp), so inner box is >= 76dp x 32dp (whereas an 80x36 cap squeezes it to 54x16dp).
            currentAnswer = ClozeAnswer(linkedMapOf("b1" to "100", "b2" to "0"))
            fontScale = 1.0f
            mode = QuestionMode.Review(sample.review)
            composeRule.waitForIdle()
            val b1Rev100 = composeRule.onNodeWithTag(QuestionTestTags.clozeBlank("b1")).assertIsDisplayed().getUnclippedBoundsInRoot()
            val b1Rev100W = (b1Rev100.right - b1Rev100.left).value
            val b1Rev100H = (b1Rev100.bottom - b1Rev100.top).value
            assertTrue("Review 100% Cloze inner chip width ($b1Rev100W dp) must be >= 75dp (96dp - 20dp padding)", b1Rev100W >= 75f)
            assertTrue("Review 100% Cloze inner chip height ($b1Rev100H dp) must be >= 31dp (48dp - 16dp padding)", b1Rev100H >= 31f)
            val rev100Host = composeRule.onNodeWithTag(RichContentTestTags.SLOT_HOST).getUnclippedBoundsInRoot()
            assertTrue(
                "Review 100% paragraph host height (${(rev100Host.bottom - rev100Host.top).value} dp) must accommodate >=48dp review chip",
                (rev100Host.bottom - rev100Host.top).value >= 50f,
            )

            // 4. Review @ 200% fontScale: review chip expands with fontScale (192dp - 20dp padding = 172dp inner width).
            fontScale = 2.0f
            composeRule.waitForIdle()
            val b1Rev200 = composeRule.onNodeWithTag(QuestionTestTags.clozeBlank("b1")).assertIsDisplayed().getUnclippedBoundsInRoot()
            val b1Rev200W = (b1Rev200.right - b1Rev200.left).value
            val b1Rev200H = (b1Rev200.bottom - b1Rev200.top).value
            assertTrue("Review 200% Cloze inner chip width ($b1Rev200W dp) must scale with fontScale (>= 170dp)", b1Rev200W >= 170f)
            assertTrue("Review 200% Cloze inner chip height ($b1Rev200H dp) must stay >= 31dp", b1Rev200H >= 31f)
        }
    }

    @Test
    @Config(qualifiers = "w390dp-h844dp-xhdpi")
    fun inlineFormulaInParagraphWithImagePreservesTextBaselineAlignment() {
        val assetId = "88888888-7777-4111-8111-111111111111"
        val attemptId = "att-inline-formula-baseline"
        val tinyPng = createSyntheticPng(
            width = 23,
            height = 41,
            backgroundArgb = AndroidColor.TRANSPARENT,
            centerArgb = AndroidColor.BLACK,
        )
        val html = """<p>Cho <span class="math-inline">\(x_i + \frac{1}{2}\)</span> và <img src="/api/v1/me/attempts/$attemptId/assets/$assetId" data-asset-id="$assetId" alt="ảnh nhỏ"> .</p>"""
        val doc = RichHtmlParser.parse(html)

        // Asymmetric ascent/descent (46px above baseline, 14px below baseline) clearly distinguishes
        // true baseline alignment (drawnTopY + ascent == lineBaseline) from TextCenter centering.
        val formulaWidthPx = 84
        val formulaAscentPx = 46
        val formulaDescentPx = 14
        var capturedDrawTopY: Float? = null
        val recordingDrawable = object : Drawable() {
            override fun draw(canvas: Canvas) {
                val values = FloatArray(9)
                @Suppress("DEPRECATION")
                canvas.matrix.getValues(values)
                capturedDrawTopY = values[Matrix.MTRANS_Y]
            }

            override fun setAlpha(alpha: Int) = Unit
            override fun setColorFilter(colorFilter: ColorFilter?) = Unit

            @Deprecated("Deprecated in Java")
            override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
        }
        val baselineTestEngine = object : FormulaEngine {
            override fun render(formula: RichInline.Formula, textSizePx: Float, color: Int): FormulaRenderResult =
                FormulaRenderResult.Rendered(
                    drawable = recordingDrawable,
                    width = formulaWidthPx,
                    ascent = formulaAscentPx,
                    descent = formulaDescentPx,
                )
        }

        PortalTestHarness.create(initialTokens = testTokens()) {
            respond("GET", "/api/v1/me/attempts/$attemptId/assets/$assetId") {
                MockResponse()
                    .setResponseCode(200)
                    .addHeader("Content-Type", "image/png")
                    .setBody(Buffer().write(tinyPng))
            }
        }.use { harness ->
            val assetSource = AttemptAssetSource(
                attemptId = attemptId,
                baseUrl = harness.server.url("/"),
                client = harness.stack.authenticatedOkHttpClient,
                cacheDir = cacheDir,
            )

            composeRule.setContent {
                Thi360Theme(preferences = AppPreferences(locale = AppLocale.VI, themeMode = ThemeMode.LIGHT)) {
                    CompositionLocalProvider(LocalFormulaEngine provides baselineTestEngine) {
                        Box(modifier = Modifier.width(350.dp)) {
                            RichContentView(document = doc, assets = assetSource)
                        }
                    }
                }
            }

            composeRule.waitUntil(timeoutMillis = 5_000) {
                runCatching {
                    composeRule.onNodeWithTag(RichContentTestTags.IMAGE_CONTENT).assertIsDisplayed()
                    true
                }.getOrDefault(false)
            }
            composeRule.waitForIdle()

            // Verify single TextView hosts both RaTeXSpan and InlineImagePlaceholderSpan together.
            val tvs = collectTextViews(composeRule.activity.window.decorView)
            val mixedTv = tvs.first { it.text is Spanned && (it.text as Spanned).getSpans(0, it.text.length, RaTeXSpan::class.java).isNotEmpty() }
            val spanned = mixedTv.text as Spanned
            val formulaSpans = spanned.getSpans(0, spanned.length, RaTeXSpan::class.java)
            val imageSpans = spanned.getSpans(0, spanned.length, InlineImagePlaceholderSpan::class.java)
            assertEquals("Paragraph with image must still render inline formula with RaTeXSpan", 1, formulaSpans.size)
            assertEquals("Paragraph must keep inline image placeholder in the same Spannable", 1, imageSpans.size)

            val formulaStart = spanned.getSpanStart(formulaSpans.single())
            val tvLayout = requireNotNull(mixedTv.layout)
            val formulaLine = tvLayout.getLineForOffset(formulaStart)
            val expectedBaseline = tvLayout.getLineBaseline(formulaLine)
            val lineTop = tvLayout.getLineTop(formulaLine)
            val lineBottom = tvLayout.getLineBottom(formulaLine)

            // Draw the TextView onto a real Bitmap/Canvas to inspect exact formula baseline draw position.
            val bmp = Bitmap.createBitmap(mixedTv.width.coerceAtLeast(1), mixedTv.height.coerceAtLeast(1), Bitmap.Config.ARGB_8888)
            try {
                capturedDrawTopY = null
                mixedTv.draw(Canvas(bmp))
            } finally {
                bmp.recycle()
            }

            val actualDrawTopY = requireNotNull(capturedDrawTopY) { "Formula drawable must be drawn during TextView.draw" }
            val actualFormulaBaseline = actualDrawTopY + formulaAscentPx
            assertEquals(
                "Formula baseline ($actualFormulaBaseline px) must align with text line baseline ($expectedBaseline px)",
                expectedBaseline.toFloat(),
                actualFormulaBaseline,
                1.0f,
            )
            assertTrue(
                "Formula ascent must fit within line top clearance (baseline=$expectedBaseline, ascent=$formulaAscentPx, lineTop=$lineTop)",
                expectedBaseline - formulaAscentPx >= lineTop - 1,
            )
            assertTrue(
                "Formula descent must fit within line bottom clearance (baseline=$expectedBaseline, descent=$formulaDescentPx, lineBottom=$lineBottom)",
                expectedBaseline + formulaDescentPx <= lineBottom + 1,
            )

            val imgBounds = composeRule.onNodeWithTag(RichContentTestTags.IMAGE_CONTENT).getUnclippedBoundsInRoot()
            assertEquals(23f, (imgBounds.right - imgBounds.left).value, 1.5f)
            assertEquals(41f, (imgBounds.bottom - imgBounds.top).value, 1.5f)
        }
    }

    @Test
    @Config(qualifiers = "w390dp-h844dp-xhdpi")
    fun slowOversizedInlineImageInsideTableCellClampsToCellWidthWithoutCrash() {
        val assetId = "88888888-8888-4111-8111-111111111111"
        val attemptId = "att-table-slow-wide-inline"
        val release = CountDownLatch(1)
        val widePng = createSyntheticPng(
            width = 800,
            height = 400,
            backgroundArgb = AndroidColor.WHITE,
            centerArgb = AndroidColor.BLACK,
        )
        val html = """
            <table>
                <tbody>
                    <tr>
                        <td>Ảnh <img src="/api/v1/me/attempts/$attemptId/assets/$assetId" data-asset-id="$assetId" alt="ảnh lớn trong bảng"></td>
                        <td>123</td>
                    </tr>
                </tbody>
            </table>
        """.trimIndent()
        val doc = RichHtmlParser.parse(html)

        PortalTestHarness.create(initialTokens = testTokens()) {
            respondDynamic("GET", "/api/v1/me/attempts/$attemptId/assets/$assetId") {
                release.await(5, TimeUnit.SECONDS)
                MockResponse()
                    .setResponseCode(200)
                    .addHeader("Content-Type", "image/png")
                    .setBody(Buffer().write(widePng))
            }
        }.use { harness ->
            val assetSource = AttemptAssetSource(
                attemptId = attemptId,
                baseUrl = harness.server.url("/"),
                client = harness.stack.authenticatedOkHttpClient,
                cacheDir = cacheDir,
            )

            try {
                composeRule.setContent {
                    Thi360Theme(preferences = AppPreferences(locale = AppLocale.VI, themeMode = ThemeMode.LIGHT)) {
                        CompositionLocalProvider(LocalFormulaEngine provides SourceBoxFormulaEngine()) {
                            Box(modifier = Modifier.width(350.dp)) {
                                RichContentView(document = doc, assets = assetSource)
                            }
                        }
                    }
                }

                composeRule.onNodeWithTag(RichContentTestTags.IMAGE_LOADING).assertIsDisplayed()
            } finally {
                release.countDown()
            }

            composeRule.waitUntil(timeoutMillis = 5_000) {
                runCatching {
                    composeRule.onNodeWithTag(RichContentTestTags.IMAGE_CONTENT).assertIsDisplayed()
                    true
                }.getOrDefault(false)
            }

            val imgBounds = composeRule.onNodeWithTag(RichContentTestTags.IMAGE_CONTENT).getUnclippedBoundsInRoot()
            val tableBounds = composeRule.onNodeWithTag(RichContentTestTags.TABLE_SCROLL).getUnclippedBoundsInRoot()
            val widthDp = (imgBounds.right - imgBounds.left).value
            val heightDp = (imgBounds.bottom - imgBounds.top).value
            val tableWidthDp = (tableBounds.right - tableBounds.left).value
            assertTrue(
                "Oversized 800px inline image in table cell must clamp inside table width ($tableWidthDp dp), got $widthDp dp",
                widthDp in 100f..tableWidthDp && widthDp < 340f,
            )
            assertEquals("Clamped inline image in table cell must preserve 2:1 aspect ratio", widthDp / 2f, heightDp, 2.0f)
        }
    }

    @Test
    @Config(qualifiers = "w390dp-h844dp-xhdpi")
    fun inlineWideImageInSentenceClampsToColumnWidthInsideSingleParagraph() {
        val assetId = "88888888-5555-4111-8111-111111111111"
        val attemptId = "att-inline-wide-flow"
        val widePng = createSyntheticPng(
            width = 800,
            height = 400,
            backgroundArgb = AndroidColor.WHITE,
            centerArgb = AndroidColor.BLACK,
        )
        val html = """<p>x = <img src="/api/v1/me/attempts/$attemptId/assets/$assetId" data-asset-id="$assetId" alt="hình rộng"> .</p>"""
        val doc = RichHtmlParser.parse(html)

        PortalTestHarness.create(initialTokens = testTokens()) {
            respond("GET", "/api/v1/me/attempts/$attemptId/assets/$assetId") {
                MockResponse()
                    .setResponseCode(200)
                    .addHeader("Content-Type", "image/png")
                    .setBody(Buffer().write(widePng))
            }
        }.use { harness ->
            val assetSource = AttemptAssetSource(
                attemptId = attemptId,
                baseUrl = harness.server.url("/"),
                client = harness.stack.authenticatedOkHttpClient,
                cacheDir = cacheDir,
            )

            composeRule.setContent {
                Thi360Theme(preferences = AppPreferences(locale = AppLocale.VI, themeMode = ThemeMode.LIGHT)) {
                    CompositionLocalProvider(LocalFormulaEngine provides SourceBoxFormulaEngine()) {
                        Box(modifier = Modifier.width(350.dp)) {
                            RichContentView(document = doc, assets = assetSource)
                        }
                    }
                }
            }

            composeRule.waitUntil(timeoutMillis = 5_000) {
                runCatching {
                    composeRule.onNodeWithTag(RichContentTestTags.IMAGE_CONTENT).assertIsDisplayed()
                    true
                }.getOrDefault(false)
            }

            assertEquals(
                1,
                composeRule.onAllNodes(hasTestTag(RichContentTestTags.PARAGRAPH)).fetchSemanticsNodes().size,
            )
            val imgBounds = composeRule.onNodeWithTag(RichContentTestTags.IMAGE_CONTENT).getUnclippedBoundsInRoot()
            assertEquals("Wide inline image must clamp to 350dp", 350f, (imgBounds.right - imgBounds.left).value, 1.5f)
            assertEquals("Wide inline image must preserve 2:1 ratio", 175f, (imgBounds.bottom - imgBounds.top).value, 1.5f)
        }
    }

    @Test
    @Config(qualifiers = "w390dp-h844dp-xhdpi")
    fun inlineFailedImageShowsCompactErrorWithAltInsideParagraph() {
        val html = """<p>x = <img src="https://evil.example/bad.png" alt="ảnh lỗi"> .</p>"""
        val doc = RichHtmlParser.parse(html)

        composeRule.setContent {
            Thi360Theme(preferences = AppPreferences(locale = AppLocale.VI, themeMode = ThemeMode.LIGHT)) {
                CompositionLocalProvider(LocalFormulaEngine provides SourceBoxFormulaEngine()) {
                    Box(modifier = Modifier.width(350.dp)) {
                        RichContentView(document = doc, assets = null)
                    }
                }
            }
        }
        composeRule.waitForIdle()

        assertEquals(
            1,
            composeRule.onAllNodes(hasTestTag(RichContentTestTags.PARAGRAPH)).fetchSemanticsNodes().size,
        )
        composeRule.onNodeWithTag(RichContentTestTags.IMAGE_ERROR).assertIsDisplayed()
        val errBounds = composeRule.onNodeWithTag(RichContentTestTags.IMAGE_ERROR).getUnclippedBoundsInRoot()
        assertTrue("Inline error badge must stay compact", (errBounds.right - errBounds.left).value < 350f)
        composeRule.onNodeWithText("ảnh lỗi").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w390dp-h844dp-xhdpi")
    fun mediumIs70PercentCentered() {
        val assetId = "9b8f8b1f-9b8f-4b8f-9b8f-9b8f8b8f8b8f"
        val attemptId = "att-img-1"
        val html = """<figure class="image" data-width="medium" data-zoom="true"><img src="/api/v1/admin/question-assets/$assetId" alt="Biểu đồ số lượng lợn 2015 - 2021" data-asset-id="$assetId"><figcaption>Biểu đồ số lượng lợn và sản lượng thịt lợn</figcaption><p class="figure-source">Nguồn: GSO</p></figure>"""
        val doc = RichHtmlParser.parse(html)

        PortalTestHarness.create(initialTokens = testTokens()) {
            respond("GET", "/api/v1/me/attempts/$attemptId/assets/$assetId") {
                MockResponse().setResponseCode(200).addHeader("Content-Type", "image/png").setBody(Buffer().write(samplePng))
            }
        }.use { harness ->
            val assetSource = AttemptAssetSource(
                attemptId = attemptId,
                baseUrl = harness.server.url("/"),
                client = harness.stack.authenticatedOkHttpClient,
                cacheDir = cacheDir,
            )

            composeRule.setContent {
                Thi360Theme(preferences = AppPreferences(locale = AppLocale.VI, themeMode = ThemeMode.LIGHT)) {
                    CompositionLocalProvider(LocalFormulaEngine provides SourceBoxFormulaEngine()) {
                        Box(modifier = Modifier.width(390.dp)) {
                            RichContentView(document = doc, assets = assetSource)
                        }
                    }
                }
            }

            composeRule.waitUntil(timeoutMillis = 5_000) {
                runCatching {
                    composeRule.onNodeWithTag(RichContentTestTags.IMAGE_CONTENT).assertIsDisplayed()
                    true
                }.getOrDefault(false)
            }

            val figBounds = composeRule.onNodeWithTag(RichContentTestTags.IMAGE_FIGURE).getUnclippedBoundsInRoot()
            val imgBounds = composeRule.onNodeWithTag(RichContentTestTags.IMAGE_CONTENT).getUnclippedBoundsInRoot()
            val captionBounds = composeRule.onNodeWithContentDescription("Biểu đồ số lượng lợn và sản lượng thịt lợn").getUnclippedBoundsInRoot()

            val innerFigWidth = (figBounds.right - figBounds.left).value - 24f
            val imgWidth = (imgBounds.right - imgBounds.left).value
            val ratio = imgWidth / innerFigWidth
            assertTrue("Medium image must be ~70% of column width, got ratio=$ratio", ratio in 0.65f..0.75f)

            val figCenterX = (figBounds.left.value + figBounds.right.value) / 2f
            val imgCenterX = (imgBounds.left.value + imgBounds.right.value) / 2f
            assertTrue("Medium image must be horizontally centered", abs(figCenterX - imgCenterX) <= 2f)
            assertTrue("Caption must appear below image", captionBounds.top >= imgBounds.bottom - 2.dp)
        }
    }

    @Test
    @Config(qualifiers = "w390dp-h844dp-xhdpi")
    fun errorThenTapRetries() {
        val assetId = "12345678-1234-4234-8234-1234567890ab"
        val attemptId = "att-retry-1"
        val html = """
            <p>Nội dung câu hỏi giữ nguyên</p>
            <figure class="image" data-width="full" data-zoom="false"><img src="" data-asset-id="$assetId" alt="Mạch điện R1 R2"></figure>
        """.trimIndent()
        val doc = RichHtmlParser.parse(html)
        val notFoundFixture = ContractFixtureIndex.find("downloadAttemptAsset", 404)
        val hits = AtomicInteger(0)

        PortalTestHarness.create(initialTokens = testTokens()) {
            respondDynamic("GET", "/api/v1/me/attempts/$attemptId/assets/$assetId") {
                val n = hits.incrementAndGet()
                if (n == 1) {
                    MockResponse()
                        .setResponseCode(404)
                        .addHeader("Content-Type", "application/json")
                        .setBody(notFoundFixture.file.readText(Charsets.UTF_8))
                } else {
                    MockResponse()
                        .setResponseCode(200)
                        .addHeader("Content-Type", "image/png")
                        .setBody(Buffer().write(samplePng))
                }
            }
        }.use { harness ->
            val assetSource = AttemptAssetSource(
                attemptId = attemptId,
                baseUrl = harness.server.url("/"),
                client = harness.stack.authenticatedOkHttpClient,
                cacheDir = cacheDir,
            )

            composeRule.setContent {
                Thi360Theme(preferences = AppPreferences(locale = AppLocale.VI, themeMode = ThemeMode.LIGHT)) {
                    CompositionLocalProvider(LocalFormulaEngine provides SourceBoxFormulaEngine()) {
                        RichContentView(document = doc, assets = assetSource)
                    }
                }
            }

            composeRule.waitUntil(timeoutMillis = 5_000) {
                runCatching {
                    composeRule.onNodeWithTag(RichContentTestTags.IMAGE_ERROR).assertIsDisplayed()
                    true
                }.getOrDefault(false)
            }

            composeRule.onNodeWithContentDescription("Nội dung câu hỏi giữ nguyên").assertIsDisplayed()
            composeRule.onNodeWithText("Mạch điện R1 R2").assertIsDisplayed()
            composeRule.onNodeWithText("Không tải được ảnh. Bấm để tải lại.").assertIsDisplayed()
            assertEquals(1, hits.get())

            composeRule.onNodeWithTag(RichContentTestTags.IMAGE_ERROR).performClick()

            composeRule.waitUntil(timeoutMillis = 5_000) {
                runCatching {
                    composeRule.onNodeWithTag(RichContentTestTags.IMAGE_CONTENT).assertIsDisplayed()
                    true
                }.getOrDefault(false)
            }
            assertEquals(2, hits.get())
            composeRule.onNodeWithContentDescription("Nội dung câu hỏi giữ nguyên").assertIsDisplayed()
        }
    }

    @Test
    @Config(qualifiers = "w390dp-h844dp-xhdpi")
    fun doubleTapOnErrorCardSendsSingleRetryRequest() {
        val assetId = "22345678-1234-4234-8234-1234567890ab"
        val attemptId = "att-retry-double-tap"
        val html = """<figure class="image" data-width="full" data-zoom="false"><img src="" data-asset-id="$assetId" alt="Đồ thị hàm số"></figure>"""
        val doc = RichHtmlParser.parse(html)
        val notFoundFixture = ContractFixtureIndex.find("downloadAttemptAsset", 404)
        val hits = AtomicInteger(0)
        val retryEntered = CountDownLatch(1)
        val releaseRetry = CountDownLatch(1)

        PortalTestHarness.create(initialTokens = testTokens()) {
            respondDynamic("GET", "/api/v1/me/attempts/$attemptId/assets/$assetId") {
                val n = hits.incrementAndGet()
                if (n == 1) {
                    MockResponse()
                        .setResponseCode(404)
                        .addHeader("Content-Type", "application/json")
                        .setBody(notFoundFixture.file.readText(Charsets.UTF_8))
                } else {
                    retryEntered.countDown()
                    releaseRetry.await(5, TimeUnit.SECONDS)
                    MockResponse()
                        .setResponseCode(200)
                        .addHeader("Content-Type", "image/png")
                        .setBody(Buffer().write(samplePng))
                }
            }
        }.use { harness ->
            val assetSource = AttemptAssetSource(
                attemptId = attemptId,
                baseUrl = harness.server.url("/"),
                client = harness.stack.authenticatedOkHttpClient,
                cacheDir = cacheDir,
            )

            composeRule.setContent {
                Thi360Theme(preferences = AppPreferences(locale = AppLocale.VI, themeMode = ThemeMode.LIGHT)) {
                    CompositionLocalProvider(LocalFormulaEngine provides SourceBoxFormulaEngine()) {
                        RichContentView(document = doc, assets = assetSource)
                    }
                }
            }

            composeRule.waitUntil(timeoutMillis = 5_000) {
                runCatching {
                    composeRule.onNodeWithTag(RichContentTestTags.IMAGE_ERROR).assertIsDisplayed()
                    true
                }.getOrDefault(false)
            }
            assertEquals(1, hits.get())

            composeRule.mainClock.autoAdvance = false
            try {
                composeRule.onNodeWithTag(RichContentTestTags.IMAGE_ERROR).performClick()
                composeRule.onNodeWithTag(RichContentTestTags.IMAGE_ERROR).performClick()
                composeRule.mainClock.advanceTimeByFrame()
                composeRule.onNodeWithTag(RichContentTestTags.IMAGE_LOADING).assertIsDisplayed()
                composeRule.onNodeWithTag(RichContentTestTags.IMAGE_ERROR).assertDoesNotExist()
            } finally {
                composeRule.mainClock.autoAdvance = true
            }

            assertTrue("Expected retry request to reach server", retryEntered.await(5, TimeUnit.SECONDS))
            releaseRetry.countDown()

            composeRule.waitUntil(timeoutMillis = 5_000) {
                runCatching {
                    composeRule.onNodeWithTag(RichContentTestTags.IMAGE_CONTENT).assertIsDisplayed()
                    true
                }.getOrDefault(false)
            }
            assertEquals("Double-tapping error card must send strictly 1 retry request (total 2)", 2, hits.get())
        }
    }

    private fun createSyntheticPng(
        width: Int = 80,
        height: Int = 40,
        backgroundArgb: Int,
        centerArgb: Int,
    ): ByteArray {
        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        bmp.eraseColor(backgroundArgb)
        for (y in (height / 3) until (height * 2 / 3)) {
            for (x in (width / 3) until (width * 2 / 3)) {
                bmp.setPixel(x, y, centerArgb)
            }
        }
        val out = ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
        bmp.recycle()
        return out.toByteArray()
    }

    private fun renderRichImageAndCaptureCornerPixel(
        assetId: String,
        attemptId: String,
        pngBytes: ByteArray,
        themeMode: ThemeMode,
    ): Int {
        val html = """<p><img src="/api/v1/me/attempts/$attemptId/assets/$assetId" data-asset-id="$assetId" alt="Test contrast image"></p>"""
        val doc = RichHtmlParser.parse(html)
        var cornerPixel = 0

        PortalTestHarness.create(initialTokens = testTokens()) {
            respond("GET", "/api/v1/me/attempts/$attemptId/assets/$assetId") {
                MockResponse()
                    .setResponseCode(200)
                    .addHeader("Content-Type", "image/png")
                    .setBody(Buffer().write(pngBytes))
            }
        }.use { harness ->
            val assetSource = AttemptAssetSource(
                attemptId = attemptId,
                baseUrl = harness.server.url("/"),
                client = harness.stack.authenticatedOkHttpClient,
                cacheDir = cacheDir,
            )

            composeRule.setContent {
                Thi360Theme(preferences = AppPreferences(locale = AppLocale.VI, themeMode = themeMode)) {
                    CompositionLocalProvider(LocalFormulaEngine provides SourceBoxFormulaEngine()) {
                        Box(
                            modifier = Modifier
                                .width(240.dp)
                                .background(Thi360Theme.colors.bgSurface),
                        ) {
                            RichContentView(document = doc, assets = assetSource)
                        }
                    }
                }
            }

            composeRule.waitUntil(timeoutMillis = 5_000) {
                runCatching {
                    composeRule.onNodeWithTag(RichContentTestTags.IMAGE_CONTENT).assertIsDisplayed()
                    true
                }.getOrDefault(false)
            }
            composeRule.waitForIdle()
            Thread.sleep(200)
            composeRule.waitForIdle()

            val rendered = composeRule.onNodeWithTag(RichContentTestTags.IMAGE_CONTENT)
                .captureToImage()
                .asAndroidBitmap()
            cornerPixel = rendered.getPixel(rendered.width / 8, rendered.height / 2)
        }
        return cornerPixel
    }

    @Test
    @Config(qualifiers = "w390dp-h844dp-xhdpi")
    fun transparentDarkInkGetsWhitePlateInDarkMode() {
        val darkInkPng = createSyntheticPng(
            backgroundArgb = AndroidColor.TRANSPARENT,
            centerArgb = AndroidColor.BLACK,
        )
        val darkModePixel = renderRichImageAndCaptureCornerPixel(
            assetId = "33333333-1111-4111-8111-111111111111",
            attemptId = "att-plate-dark-ink-dark",
            pngBytes = darkInkPng,
            themeMode = ThemeMode.DARK,
        )
        assertEquals(
            "Transparent dark-ink image must render on white plate in dark mode",
            0xFFFFFFFF.toInt(),
            darkModePixel,
        )
    }

    @Test
    @Config(qualifiers = "w390dp-h844dp-xhdpi")
    fun transparentDarkInkKeepsLightSurfaceInLightMode() {
        val darkInkPng = createSyntheticPng(
            backgroundArgb = AndroidColor.TRANSPARENT,
            centerArgb = AndroidColor.BLACK,
        )
        val lightModePixel = renderRichImageAndCaptureCornerPixel(
            assetId = "33333333-2222-4111-8111-111111111111",
            attemptId = "att-plate-dark-ink-light",
            pngBytes = darkInkPng,
            themeMode = ThemeMode.LIGHT,
        )
        assertEquals(
            "Transparent dark-ink image must keep light surface in light mode",
            0xFFFFFFFF.toInt(),
            lightModePixel,
        )
    }

    @Test
    @Config(qualifiers = "w390dp-h844dp-xhdpi")
    fun transparentLightInkGetsDarkPlateInLightMode() {
        val lightInkPng = createSyntheticPng(
            backgroundArgb = AndroidColor.TRANSPARENT,
            centerArgb = AndroidColor.WHITE,
        )
        val lightModePixel = renderRichImageAndCaptureCornerPixel(
            assetId = "44444444-1111-4111-8111-111111111111",
            attemptId = "att-plate-light-ink-light",
            pngBytes = lightInkPng,
            themeMode = ThemeMode.LIGHT,
        )
        assertEquals(
            "Transparent light-ink image must render on dark plate (#1F2328) in light mode",
            0xFF1F2328.toInt(),
            lightModePixel,
        )
    }

    @Test
    @Config(qualifiers = "w390dp-h844dp-xhdpi")
    fun transparentLightInkKeepsDarkSurfaceInDarkMode() {
        val lightInkPng = createSyntheticPng(
            backgroundArgb = AndroidColor.TRANSPARENT,
            centerArgb = AndroidColor.WHITE,
        )
        val darkModePixel = renderRichImageAndCaptureCornerPixel(
            assetId = "44444444-2222-4111-8111-111111111111",
            attemptId = "att-plate-light-ink-dark",
            pngBytes = lightInkPng,
            themeMode = ThemeMode.DARK,
        )
        assertEquals(
            "Transparent light-ink image must keep dark surface (#171D22) in dark mode",
            0xFF171D22.toInt(),
            darkModePixel,
        )
    }

    @Test
    @Config(qualifiers = "w390dp-h844dp-xhdpi")
    fun opaqueImageKeepsOriginalPixelsInDarkMode() {
        val opaqueGreen = 0xFF228833.toInt()
        val opaquePng = createSyntheticPng(
            backgroundArgb = opaqueGreen,
            centerArgb = AndroidColor.BLACK,
        )
        val darkModePixel = renderRichImageAndCaptureCornerPixel(
            assetId = "55555555-1111-4111-8111-111111111111",
            attemptId = "att-plate-opaque-dark",
            pngBytes = opaquePng,
            themeMode = ThemeMode.DARK,
        )
        assertEquals("Opaque image must remain unchanged in dark mode", opaqueGreen, darkModePixel)
    }

    @Test
    @Config(qualifiers = "w390dp-h844dp-xhdpi")
    fun opaqueImageKeepsOriginalPixelsInLightMode() {
        val opaqueGreen = 0xFF228833.toInt()
        val opaquePng = createSyntheticPng(
            backgroundArgb = opaqueGreen,
            centerArgb = AndroidColor.BLACK,
        )
        val lightModePixel = renderRichImageAndCaptureCornerPixel(
            assetId = "55555555-2222-4111-8111-111111111111",
            attemptId = "att-plate-opaque-light",
            pngBytes = opaquePng,
            themeMode = ThemeMode.LIGHT,
        )
        assertEquals("Opaque image must remain unchanged in light mode", opaqueGreen, lightModePixel)
    }

    @Test
    @Config(qualifiers = "w390dp-h844dp-xhdpi")
    fun transparentMixedInkGetsWhitePlateInDarkMode() {
        val bmp = Bitmap.createBitmap(80, 40, Bitmap.Config.ARGB_8888)
        bmp.eraseColor(AndroidColor.TRANSPARENT)
        for (y in 12 until 28) {
            for (x in 24 until 40) bmp.setPixel(x, y, AndroidColor.BLACK)
            for (x in 40 until 56) bmp.setPixel(x, y, AndroidColor.WHITE)
        }
        val out = ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
        bmp.recycle()

        val darkModePixel = renderRichImageAndCaptureCornerPixel(
            assetId = "66666666-1111-4111-8111-111111111111",
            attemptId = "att-plate-mixed-ink-dark",
            pngBytes = out.toByteArray(),
            themeMode = ThemeMode.DARK,
        )
        assertEquals(
            "Transparent mixed-ink image must render on white plate in dark mode",
            0xFFFFFFFF.toInt(),
            darkModePixel,
        )
    }

    @Test
    @Config(qualifiers = "w390dp-h844dp-xhdpi")
    fun transparentDarkInkZoomDialogRendersWhitePlateEvenInLightMode() {
        val assetId = "77777777-1111-4111-8111-111111111111"
        val attemptId = "att-plate-zoom-dark-ink"
        val darkInkPng = createSyntheticPng(
            backgroundArgb = AndroidColor.TRANSPARENT,
            centerArgb = AndroidColor.BLACK,
        )
        val html = """<figure class="image" data-width="medium" data-zoom="true"><img src="/api/v1/me/attempts/$attemptId/assets/$assetId" data-asset-id="$assetId" alt="Zoom formula"></figure>"""
        val doc = RichHtmlParser.parse(html)

        PortalTestHarness.create(initialTokens = testTokens()) {
            respond("GET", "/api/v1/me/attempts/$attemptId/assets/$assetId") {
                MockResponse().setResponseCode(200).addHeader("Content-Type", "image/png").setBody(Buffer().write(darkInkPng))
            }
        }.use { harness ->
            val assetSource = AttemptAssetSource(
                attemptId = attemptId,
                baseUrl = harness.server.url("/"),
                client = harness.stack.authenticatedOkHttpClient,
                cacheDir = cacheDir,
            )

            composeRule.setContent {
                Thi360Theme(preferences = AppPreferences(locale = AppLocale.VI, themeMode = ThemeMode.LIGHT)) {
                    CompositionLocalProvider(LocalFormulaEngine provides SourceBoxFormulaEngine()) {
                        RichContentView(document = doc, assets = assetSource)
                    }
                }
            }

            composeRule.waitUntil(timeoutMillis = 5_000) {
                runCatching {
                    composeRule.onNodeWithTag(RichContentTestTags.IMAGE_CONTENT).assertIsDisplayed()
                    true
                }.getOrDefault(false)
            }
            composeRule.waitForIdle()
            Thread.sleep(200)
            composeRule.onNodeWithTag(RichContentTestTags.IMAGE_CONTENT).performClick()
            composeRule.waitForIdle()
            composeRule.onNodeWithTag(RichContentTestTags.IMAGE_ZOOM_DIALOG).assertIsDisplayed()

            val zoomBitmap = composeRule.onNodeWithTag(RichContentTestTags.IMAGE_ZOOM_SURFACE)
                .captureToImage()
                .asAndroidBitmap()
            val platePixel = zoomBitmap.getPixel(zoomBitmap.width / 8, zoomBitmap.height / 2)
            assertEquals(
                "Zoom dialog (dark backdrop) must show white plate behind dark-ink transparent image",
                0xFFFFFFFF.toInt(),
                platePixel,
            )
        }
    }
}
