package vn.unicom.thi360.feature.richcontent

import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import vn.unicom.thi360.core.preferences.AppLocale
import vn.unicom.thi360.core.preferences.AppPreferences
import vn.unicom.thi360.core.preferences.ThemeMode
import vn.unicom.thi360.core.theme.Thi360Theme
import vn.unicom.thi360.feature.richcontent.formula.FormulaEngine
import vn.unicom.thi360.feature.richcontent.formula.FormulaRenderResult
import vn.unicom.thi360.feature.richcontent.formula.SourceBoxFormulaEngine
import vn.unicom.thi360.feature.richcontent.model.RichDocument
import vn.unicom.thi360.feature.richcontent.model.RichInline
import vn.unicom.thi360.feature.richcontent.parser.RichHtmlParser
import vn.unicom.thi360.feature.richcontent.ui.LocalFormulaEngine
import vn.unicom.thi360.feature.richcontent.ui.RichContentView
import vn.unicom.thi360.feature.richcontent.ui.rememberDefaultFormulaEngine

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class RichContentPerformanceTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    @Test
    @Config(qualifiers = "w360dp-h640dp-xhdpi")
    fun lazyColumnScrollingReusesTextViewsViaOnReset() {
        val docs = (1..25).map { idx ->
            RichHtmlParser.parse("""<p>Câu $idx: Tính <span class="math-inline">\(x^2 + $idx\)</span>.</p>""")
        }
        val engine = SourceBoxFormulaEngine()
        lateinit var listStateRef: androidx.compose.foundation.lazy.LazyListState

        composeRule.setContent {
            val listState = rememberLazyListState()
            listStateRef = listState
            Thi360Theme(preferences = AppPreferences(locale = AppLocale.VI, themeMode = ThemeMode.LIGHT)) {
                CompositionLocalProvider(LocalFormulaEngine provides engine) {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(220.dp),
                    ) {
                        itemsIndexed(
                            items = docs,
                            key = { idx, _ -> "q_$idx" },
                            contentType = { _, _ -> "rich_math" },
                        ) { _, doc ->
                            RichContentView(
                                document = doc,
                                assets = null,
                                formulaEngine = engine,
                            )
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val seenIdentities = LinkedHashSet<Int>()
        fun recordVisibleTextViews(): List<String> {
            val texts = mutableListOf<String>()
            composeRule.runOnIdle {
                val tvs = collectTextViews(composeRule.activity.window.decorView)
                tvs.forEach { tv ->
                    seenIdentities += System.identityHashCode(tv)
                    texts += tv.text.toString()
                }
            }
            return texts
        }

        val initialTexts = recordVisibleTextViews()
        val initialUniqueCount = seenIdentities.size
        assertTrue("Expected initial TextViews on screen, got $initialTexts", initialUniqueCount > 0)

        var uniqueAfterFirstJump = 0
        for (targetIndex in listOf(5, 10, 15, 20)) {
            composeRule.runOnIdle {
                runBlocking { listStateRef.scrollToItem(targetIndex) }
            }
            composeRule.waitForIdle()
            recordVisibleTextViews()
            if (targetIndex == 5) {
                uniqueAfterFirstJump = seenIdentities.size
            }
        }

        val finalTexts = recordVisibleTextViews()
        assertTrue(
            "Expected scrolled viewport to display item 21+, got $finalTexts",
            finalTexts.any { it.contains("Câu 21:") },
        )
        assertTrue(
            "AndroidView TextViews must be recycled via onReset across LazyColumn items " +
                "(initial=$initialUniqueCount, afterFirstJump=$uniqueAfterFirstJump, totalUnique=${seenIdentities.size})",
            seenIdentities.size <= initialUniqueCount + 5,
        )
        assertEquals(
            "Once the LazyColumn reuse pool fills on the first jump, subsequent scroll jumps must reuse existing TextViews without allocating new ones",
            uniqueAfterFirstJump,
            seenIdentities.size,
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h640dp-xhdpi")
    fun defaultFormulaEngineIsSharedAcrossRichContentViews() {
        var firstEngine: FormulaEngine? = null
        var secondEngine: FormulaEngine? = null

        composeRule.setContent {
            Thi360Theme(preferences = AppPreferences(locale = AppLocale.VI, themeMode = ThemeMode.LIGHT)) {
                Column {
                    firstEngine = rememberDefaultFormulaEngine()
                    secondEngine = rememberDefaultFormulaEngine()
                }
            }
        }
        composeRule.waitForIdle()

        assertSame(
            "rememberDefaultFormulaEngine() must return a process-shared instance instead of creating a new engine per RichContentView",
            firstEngine,
            secondEngine,
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h640dp-xhdpi")
    fun cachedHtmlAndFormulasAvoidMainThreadReparseAndRerender() {
        val html = """<p>Biểu thức cache <span class="math-inline">\(a^2 + b^2 = c^2\)</span></p>"""
        val bgDocRef = AtomicReference<RichDocument?>()
        val bgThread = Thread {
            bgDocRef.set(RichHtmlParser.parse(html))
        }
        bgThread.start()
        bgThread.join(5_000L)

        val bgDoc = requireNotNull(bgDocRef.get()) { "Background HTML parse must succeed" }
        val mainDoc = RichHtmlParser.parse(html)
        assertSame(
            "Main-thread RichHtmlParser.parse must hit cache populated off the main thread",
            bgDoc,
            mainDoc,
        )

        val delegate = SourceBoxFormulaEngine()
        val mainThreadRenderCalls = AtomicInteger(0)
        val countingEngine = object : FormulaEngine {
            override fun render(
                formula: RichInline.Formula,
                textSizePx: Float,
                color: Int,
            ): FormulaRenderResult {
                if (Looper.myLooper() == Looper.getMainLooper()) {
                    mainThreadRenderCalls.incrementAndGet()
                }
                return delegate.render(formula, textSizePx, color)
            }
        }

        var visible by mutableStateOf(true)
        composeRule.setContent {
            Thi360Theme(preferences = AppPreferences(locale = AppLocale.VI, themeMode = ThemeMode.LIGHT)) {
                CompositionLocalProvider(LocalFormulaEngine provides countingEngine) {
                    if (visible) {
                        RichContentView(
                            document = mainDoc,
                            assets = null,
                            formulaEngine = countingEngine,
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        composeRule.runOnIdle { visible = false }
        composeRule.waitForIdle()
        mainThreadRenderCalls.set(0)

        composeRule.runOnIdle { visible = true }
        composeRule.waitForIdle()

        assertEquals(
            "Re-entering composition for already-cached formula must not invoke FormulaEngine.render again on the main thread",
            0,
            mainThreadRenderCalls.get(),
        )
    }
}
