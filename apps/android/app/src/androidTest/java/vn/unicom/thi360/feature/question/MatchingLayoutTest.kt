package vn.unicom.thi360.feature.question

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color as AndroidColor
import android.graphics.Paint
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.ByteArrayOutputStream
import java.io.File
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import vn.unicom.thi360.core.network.generated.model.AnswerValue
import vn.unicom.thi360.core.network.generated.model.MatchingAnswer
import vn.unicom.thi360.core.preferences.AppLocale
import vn.unicom.thi360.core.preferences.AppPreferences
import vn.unicom.thi360.core.preferences.ThemeMode
import vn.unicom.thi360.core.theme.Thi360Theme
import vn.unicom.thi360.feature.question.model.MatchingSideItem
import vn.unicom.thi360.feature.question.model.QuestionItem
import vn.unicom.thi360.feature.question.model.QuestionMode
import vn.unicom.thi360.feature.question.ui.QuestionTestTags
import vn.unicom.thi360.feature.question.ui.QuestionView
import vn.unicom.thi360.feature.richcontent.assets.AttemptAssetSource
import vn.unicom.thi360.feature.richcontent.formula.RaTeXFormulaEngine
import vn.unicom.thi360.feature.richcontent.formula.SourceBoxFormulaEngine
import vn.unicom.thi360.feature.richcontent.ui.LocalFormulaEngine
import vn.unicom.thi360.feature.richcontent.ui.RichContentTestTags

@RunWith(AndroidJUnit4::class)
class MatchingLayoutTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private fun layoutSampleItem(): QuestionItem.Matching = QuestionItem.Matching(
        id = "layout-sample",
        displayNo = 61,
        stem = "<p>Ghép mỗi chất ở cột trái với một ứng dụng phù hợp ở cột phải.</p>",
        left = listOf(
            MatchingSideItem("m1", "<p>Dung dịch H₂SO₄ đặc</p>"),
            MatchingSideItem("m2", "<p>NaHCO₃</p>"),
            MatchingSideItem("m3", "<p>Thạch cao nung CaSO₄·H₂O</p>"),
        ),
        right = listOf(
            MatchingSideItem("o1", "<p>Sản xuất phân supephotphat</p>"),
            MatchingSideItem("o2", "<p>Làm khô một số khí ẩm</p>"),
            MatchingSideItem("o3", "<p>Bó bột khi gãy xương</p>"),
            MatchingSideItem("o4", "<p>Làm thuốc giảm đau dạ dày</p>"),
        ),
        reuseRight = false,
    )

    @Test(timeout = 60_000L)
    fun narrow320dpAt200PercentFontScaleNoHorizontalOverflowAnd48dpTargets() {
        val item = layoutSampleItem()
        val initialAnswer = MatchingAnswer(mapOf("m1" to "o1"))

        composeRule.setContent {
            val base = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(base.density, fontScale = 2.0f),
                LocalFormulaEngine provides SourceBoxFormulaEngine(),
            ) {
                Thi360Theme(preferences = AppPreferences(locale = AppLocale.VI, themeMode = ThemeMode.LIGHT)) {
                    Box(
                        modifier = Modifier
                            .horizontalScroll(rememberScrollState())
                            .verticalScroll(rememberScrollState()),
                    ) {
                        Box(
                            modifier = Modifier
                                .width(320.dp)
                                .background(Thi360Theme.colors.bgPage)
                                .padding(12.dp),
                        ) {
                            QuestionView(
                                item = item,
                                answer = initialAnswer,
                                mode = QuestionMode.Answering,
                            )
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val rootBounds = composeRule.onNodeWithTag(QuestionTestTags.FRAME_ROOT).fetchSemanticsNode().boundsInRoot
        val maxWidthPx = with(composeRule.density) { 320.dp.toPx() } + 1f
        val minTargetPx = with(composeRule.density) { 48.dp.toPx() } - 0.5f

        assertTrue("Expected root width <= 320dp, got ${rootBounds.width}", rootBounds.width <= maxWidthPx)

        val interactiveTags = listOf(
            QuestionTestTags.matchCard("o2"),
            QuestionTestTags.matchCard("o3"),
            QuestionTestTags.matchCard("o4"),
            QuestionTestTags.matchSlot("m1"),
            QuestionTestTags.matchSlot("m2"),
            QuestionTestTags.matchSlot("m3"),
            QuestionTestTags.matchClear("m1"),
        )
        for (tag in interactiveTags) {
            val bounds = composeRule.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot
            assertTrue("$tag overflowed left: ${bounds.left} < ${rootBounds.left}", bounds.left >= rootBounds.left - 1f)
            assertTrue("$tag overflowed right: ${bounds.right} > ${rootBounds.right}", bounds.right <= rootBounds.right + 1f)
            assertTrue("$tag height < 48dp: ${bounds.height} < $minTargetPx", bounds.height >= minTargetPx)
            assertTrue("$tag width < 48dp: ${bounds.width} < $minTargetPx", bounds.width >= minTargetPx)
        }
    }

    @Test(timeout = 60_000L)
    fun tabletWideLayoutPlacesTrayToRightOfSlots() {
        val item = layoutSampleItem()

        composeRule.setContent {
            CompositionLocalProvider(LocalFormulaEngine provides SourceBoxFormulaEngine()) {
                Thi360Theme(preferences = AppPreferences(locale = AppLocale.VI, themeMode = ThemeMode.LIGHT)) {
                    Box(modifier = Modifier.horizontalScroll(rememberScrollState())) {
                        Box(
                            modifier = Modifier
                                .width(960.dp)
                                .background(Thi360Theme.colors.bgPage)
                                .padding(24.dp),
                        ) {
                            QuestionView(
                                item = item,
                                answer = null,
                                mode = QuestionMode.Answering,
                            )
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val slotsBounds = composeRule.onNodeWithTag(QuestionTestTags.MATCH_SLOTS).fetchSemanticsNode().boundsInRoot
        val trayBounds = composeRule.onNodeWithTag(QuestionTestTags.MATCH_TRAY).fetchSemanticsNode().boundsInRoot
        val rootBounds = composeRule.onNodeWithTag(QuestionTestTags.FRAME_ROOT).fetchSemanticsNode().boundsInRoot

        assertTrue(
            "Expected tray to sit to the right of slots on tablet (tray.left=${trayBounds.left}, slots.right=${slotsBounds.right})",
            trayBounds.left >= slotsBounds.right - 2f,
        )
        assertTrue("Expected tray within root right bound", trayBounds.right <= rootBounds.right + 1f)
    }

    @Test(timeout = 60_000L)
    fun formulaAndImageRenderInTrayAndSlotWithoutSourceFallback() {
        val pngBytes = createSyntheticPng()
        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(pngBytes.toResponseBody("image/png".toMediaType()))
                    .build()
            }
            .build()
        val assets = AttemptAssetSource(
            attemptId = "00000000-0000-7000-8000-000000000001",
            baseUrl = "https://mock.thi360.local/",
            client = client,
            cacheDir = composeRule.activity.cacheDir,
        )

        val item = QuestionItem.Matching(
            id = "rich-matching",
            displayNo = 12,
            stem = "<p>Ghép công thức và hình ảnh.</p>",
            left = listOf(
                MatchingSideItem("l1", "<p>Axit sunfuric</p>"),
                MatchingSideItem("l2", "<p>Đồ thị minh họa</p>"),
            ),
            right = listOf(
                MatchingSideItem("r1", """<p><span class="math-inline">\(\ce{H2SO4}\)</span></p>"""),
                MatchingSideItem(
                    "r2",
                    """<figure class="image" data-width="small" data-zoom="false"><img src="/api/v1/me/attempts/00000000-0000-7000-8000-000000000001/assets/00000000-0000-7000-8000-000000000099" alt="Đồ thị mẫu" /></figure>""",
                ),
            ),
        )
        var answer by mutableStateOf<AnswerValue?>(null)
        val engine = RaTeXFormulaEngine(composeRule.activity)

        try {
            composeRule.setContent {
                Thi360Theme(preferences = AppPreferences(locale = AppLocale.VI, themeMode = ThemeMode.LIGHT)) {
                    CompositionLocalProvider(LocalFormulaEngine provides engine) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(Thi360Theme.colors.bgPage)
                                .verticalScroll(rememberScrollState())
                                .padding(16.dp),
                        ) {
                            QuestionView(
                                item = item,
                                answer = answer,
                                mode = QuestionMode.Answering,
                                onAnswer = { answer = it },
                                assets = assets,
                                formulaEngine = engine,
                            )
                        }
                    }
                }
            }

            composeRule.waitUntil(timeoutMillis = 5_000L) {
                composeRule.onAllNodesWithTag(RichContentTestTags.IMAGE_CONTENT, useUnmergedTree = true)
                    .fetchSemanticsNodes().size == 1
            }
            composeRule.waitForIdle()

            assertEquals(
                0,
                composeRule.onAllNodesWithTag(RichContentTestTags.FORMULA_FALLBACK, useUnmergedTree = true)
                    .fetchSemanticsNodes().size,
            )
            composeRule.onNode(
                hasTestTag(QuestionTestTags.matchCard("r1")) and
                    hasContentDescription("""\(\ce{H2SO4}\)""", substring = true),
            ).assertIsDisplayed()

            val formulaCard = composeRule.onNodeWithTag(QuestionTestTags.matchCard("r1"))
            formulaCard.performTouchInput {
                down(center)
                advanceEventTime(180L)
                moveTo(center + Offset(0f, 36f))
            }
            composeRule.waitForIdle()
            composeRule.onNodeWithTag(QuestionTestTags.MATCH_DRAG_OVERLAY).assertIsDisplayed()
            composeRule.onNode(
                hasAnyAncestor(hasTestTag(QuestionTestTags.MATCH_DRAG_OVERLAY)) and
                    hasContentDescription("""\(\ce{H2SO4}\)""", substring = true),
                useUnmergedTree = true,
            ).assertIsDisplayed()
            assertEquals(
                0,
                composeRule.onAllNodesWithTag(RichContentTestTags.FORMULA_FALLBACK, useUnmergedTree = true)
                    .fetchSemanticsNodes().size,
            )
            formulaCard.performTouchInput {
                moveTo(center)
                up()
            }
            composeRule.waitForIdle()
            composeRule.onNodeWithTag(QuestionTestTags.MATCH_DRAG_OVERLAY).assertDoesNotExist()

            val imageCard = composeRule.onNodeWithTag(QuestionTestTags.matchCard("r2"))
            imageCard.performTouchInput {
                down(center)
                advanceEventTime(180L)
                moveTo(center + Offset(0f, 36f))
            }
            composeRule.waitForIdle()
            composeRule.onNodeWithTag(QuestionTestTags.MATCH_DRAG_OVERLAY).assertIsDisplayed()
            composeRule.waitUntil(timeoutMillis = 5_000L) {
                composeRule.onAllNodes(
                    hasTestTag(RichContentTestTags.IMAGE_CONTENT) and
                        hasAnyAncestor(hasTestTag(QuestionTestTags.MATCH_DRAG_OVERLAY)),
                    useUnmergedTree = true,
                ).fetchSemanticsNodes().size == 1
            }
            composeRule.onNode(
                hasTestTag(RichContentTestTags.IMAGE_CONTENT) and
                    hasAnyAncestor(hasTestTag(QuestionTestTags.MATCH_DRAG_OVERLAY)),
                useUnmergedTree = true,
            ).assertIsDisplayed()
            imageCard.performTouchInput {
                moveTo(center)
                up()
            }
            composeRule.waitForIdle()
            composeRule.onNodeWithTag(QuestionTestTags.MATCH_DRAG_OVERLAY).assertDoesNotExist()

            composeRule.onNodeWithTag(QuestionTestTags.matchCard("r1")).performClick()
            composeRule.onNodeWithTag(QuestionTestTags.matchSlot("l1")).performClick()
            composeRule.onNodeWithTag(QuestionTestTags.matchCard("r2")).performClick()
            composeRule.onNodeWithTag(QuestionTestTags.matchSlot("l2")).performClick()

            composeRule.waitUntil(timeoutMillis = 5_000L) {
                composeRule.onAllNodesWithTag(RichContentTestTags.IMAGE_CONTENT, useUnmergedTree = true)
                    .fetchSemanticsNodes().size == 1
            }
            composeRule.waitForIdle()

            assertEquals(
                0,
                composeRule.onAllNodesWithTag(RichContentTestTags.FORMULA_FALLBACK, useUnmergedTree = true)
                    .fetchSemanticsNodes().size,
            )
            composeRule.onNode(
                hasTestTag(QuestionTestTags.matchSlot("l1")) and
                    hasContentDescription("""\(\ce{H2SO4}\)""", substring = true),
            ).assertIsDisplayed()
            assertEquals(
                1,
                composeRule.onAllNodesWithTag(RichContentTestTags.IMAGE_CONTENT, useUnmergedTree = true)
                    .fetchSemanticsNodes().size,
            )
        } finally {
            assets.purgeAll()
        }
    }

    @Test(timeout = 120_000L)
    fun capturesPhoneAndTabletScreenshotsLightAndDarkForIdleHoldingAndLocked() {
        val item = layoutSampleItem()
        val basePairs = MatchingAnswer(linkedMapOf("m1" to "o2", "m2" to "o4"))

        var activeTheme by mutableStateOf(ThemeMode.LIGHT)
        var activeWidth by mutableStateOf(390.dp)
        var activeMode by mutableStateOf<QuestionMode>(QuestionMode.Answering)
        var captureTargetView: ComposeView? = null

        composeRule.setContent {
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { ctx ->
                    val inner = ComposeView(ctx).apply {
                        layoutParams = FrameLayout.LayoutParams(
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                        )
                        setContent {
                            val w: Dp = activeWidth
                            val t: ThemeMode = activeTheme
                            val m: QuestionMode = activeMode
                            Thi360Theme(
                                preferences = AppPreferences(locale = AppLocale.VI, themeMode = t),
                            ) {
                                CompositionLocalProvider(LocalFormulaEngine provides SourceBoxFormulaEngine()) {
                                    Box(
                                        modifier = Modifier
                                            .width(w)
                                            .background(Thi360Theme.colors.bgPage)
                                            .padding(16.dp),
                                    ) {
                                        QuestionView(
                                            item = item,
                                            answer = basePairs,
                                            mode = m,
                                        )
                                    }
                                }
                            }
                        }
                    }
                    captureTargetView = inner
                    HorizontalScrollView(ctx).apply {
                        addView(inner)
                    }
                },
            )
        }
        composeRule.waitForIdle()

        val outDir = QuestionAndroidTestSupport.outputDir("matching")
        val widths = listOf("phone" to 390.dp, "tablet" to 960.dp)
        val themes = listOf("light" to ThemeMode.LIGHT, "dark" to ThemeMode.DARK)
        val states = listOf("idle", "holding", "dragging", "locked")
        var count = 0

        for ((deviceLabel, widthDp) in widths) {
            for ((themeLabel, themeMode) in themes) {
                val bg = if (themeMode == ThemeMode.LIGHT) AndroidColor.WHITE else AndroidColor.parseColor("#0F1418")
                for (stateLabel in states) {
                    composeRule.runOnIdle {
                        activeWidth = widthDp
                        activeTheme = themeMode
                        activeMode = if (stateLabel == "locked") QuestionMode.Locked else QuestionMode.Answering
                    }
                    composeRule.waitForIdle()
                    if (stateLabel == "holding") {
                        composeRule.onNodeWithTag(QuestionTestTags.matchCard("o3")).performClick()
                        composeRule.waitForIdle()
                    } else if (stateLabel == "dragging") {
                        val cardNode = composeRule.onNodeWithTag(QuestionTestTags.matchCard("o3"))
                        val cardBounds = cardNode.fetchSemanticsNode().boundsInRoot
                        val slot3Bounds = composeRule.onNodeWithTag(QuestionTestTags.matchSlot("m3"))
                            .fetchSemanticsNode().boundsInRoot
                        val targetInCard = Offset(
                            slot3Bounds.center.x - cardBounds.left,
                            slot3Bounds.center.y - cardBounds.top,
                        )
                        cardNode.performTouchInput {
                            down(center)
                            advanceEventTime(180L)
                            moveTo(targetInCard)
                        }
                        composeRule.waitForIdle()
                        composeRule.onNodeWithTag(QuestionTestTags.MATCH_DRAG_OVERLAY).assertIsDisplayed()
                    } else if (stateLabel == "idle") {
                        composeRule.runOnIdle {
                            activeMode = QuestionMode.Answering
                        }
                    }
                    Thread.sleep(50)
                    composeRule.waitForIdle()

                    var bmp: Bitmap? = null
                    composeRule.runOnIdle {
                        val view = checkNotNull(captureTargetView)
                        bmp = QuestionAndroidTestSupport.captureViewBitmap(view, bg)
                    }
                    val captured = checkNotNull(bmp)
                    val fileName = "matching_${deviceLabel}_${stateLabel}_${themeLabel}.png"
                    val outFile = File(outDir, fileName)
                    QuestionAndroidTestSupport.savePng(captured, outFile)
                    QuestionAndroidTestSupport.mirrorToHostTmp(outFile, "matching/$fileName")
                    captured.recycle()
                    assertTrue("${outFile.name} must be non-empty", outFile.length() > 100L)
                    count += 1
                    if (stateLabel == "holding") {
                        composeRule.onNodeWithTag(QuestionTestTags.matchCard("o3")).performClick()
                        composeRule.waitForIdle()
                    } else if (stateLabel == "dragging") {
                        composeRule.onNodeWithTag(QuestionTestTags.matchCard("o3")).performTouchInput {
                            moveTo(center)
                            up()
                        }
                        composeRule.waitForIdle()
                        composeRule.onNodeWithTag(QuestionTestTags.MATCH_DRAG_OVERLAY).assertDoesNotExist()
                    }
                }
            }
        }
        assertEquals(16, count)
    }

    private fun createSyntheticPng(): ByteArray {
        val bmp = Bitmap.createBitmap(120, 80, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        canvas.drawColor(AndroidColor.rgb(241, 245, 249))
        val paint = Paint().apply {
            color = AndroidColor.rgb(4, 120, 87)
            strokeWidth = 4f
            style = Paint.Style.STROKE
        }
        canvas.drawRect(8f, 8f, 112f, 72f, paint)
        canvas.drawLine(16f, 60f, 100f, 20f, paint)
        val out = ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
        bmp.recycle()
        return out.toByteArray()
    }
}
