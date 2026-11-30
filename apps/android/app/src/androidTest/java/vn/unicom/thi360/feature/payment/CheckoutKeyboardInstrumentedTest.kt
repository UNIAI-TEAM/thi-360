package vn.unicom.thi360.feature.payment

import android.content.ComponentName
import android.graphics.Rect
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.Density
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleCallback
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import org.junit.After
import org.junit.AfterClass
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.BeforeClass
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.Parameterized
import vn.unicom.thi360.MainActivity
import vn.unicom.thi360.core.config.SupportContact
import vn.unicom.thi360.core.network.generated.infrastructure.Serializer
import vn.unicom.thi360.core.network.generated.model.MeResponse
import vn.unicom.thi360.core.network.generated.model.PriceQuote
import vn.unicom.thi360.core.network.generated.model.ProductDetail
import vn.unicom.thi360.core.preferences.AppLocale
import vn.unicom.thi360.core.preferences.AppPreferences
import vn.unicom.thi360.core.ui.LoadState
import vn.unicom.thi360.feature.payment.domain.SeenPrice
import vn.unicom.thi360.feature.payment.ui.CheckoutScreenContent
import vn.unicom.thi360.feature.payment.ui.PaymentTestTags
import vn.unicom.thi360.feature.payment.viewmodel.CheckoutUiState
import vn.unicom.thi360.feature.payment.viewmodel.VoucherBoxState
import vn.unicom.thi360.shell.Destination
import vn.unicom.thi360.shell.Thi360App

@RunWith(Parameterized::class)
class CheckoutKeyboardInstrumentedTest(
    private val widthDp: Int,
    private val fontScale: Float,
) {
    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private var previousShowImeWithHardKeyboard = ""

    @Before
    fun enableSoftImeWithHardKeyboard() {
        previousShowImeWithHardKeyboard = shell("settings get secure show_ime_with_hard_keyboard").trim()
        shell("settings put secure show_ime_with_hard_keyboard 1")
    }

    @After
    fun restoreSoftImeWithHardKeyboard() {
        if (previousShowImeWithHardKeyboard.isEmpty() || previousShowImeWithHardKeyboard == "null") {
            shell("settings delete secure show_ime_with_hard_keyboard")
        } else {
            shell("settings put secure show_ime_with_hard_keyboard $previousShowImeWithHardKeyboard")
        }
    }

    @Test
    fun voucherFieldAndApplyStayAboveKeyboard() {
        mountCheckout()
        val field = composeRule.onNodeWithTag(PaymentTestTags.CHECKOUT_VOUCHER_INPUT)
        val apply = composeRule.onNodeWithTag(PaymentTestTags.CHECKOUT_VOUCHER_APPLY)
        field.performScrollTo()
        composeRule.waitUntil(timeoutMillis = 15_000L) { composeRule.activity.hasWindowFocus() }
        field.performClick()
        composeRule.waitUntil(timeoutMillis = 15_000L) { imeBottom() > 0 }
        awaitStable { listOf(imeBottom(), field.boundsInWindow()) }
        assertAboveKeyboard("focused field", field)

        field.performTextInput("A")
        awaitStable { listOf(imeBottom(), field.boundsInWindow()) }
        assertAboveKeyboard("typed field", field)

        apply.performScrollTo()
        awaitStable { listOf(imeBottom(), apply.boundsInWindow()) }
        assertAboveKeyboard("apply", apply)
    }

    private fun assertAboveKeyboard(what: String, node: SemanticsNodeInteraction) {
        val pan = composeRoot().locationInWindowY()
        val statusBarBottom = insets(WindowInsetsCompat.Type.statusBars()).top
        val keyboardTop = composeRule.activity.window.decorView.height - imeBottom()
        val bounds = node.boundsInWindow()
        val state = "$what=$bounds statusBarBottom=$statusBarBottom keyboardTop=$keyboardTop pan=$pan"
        assertTrue("Window panned: $state", pan == 0)
        assertTrue("Covered: $state", bounds.top >= statusBarBottom && bounds.bottom <= keyboardTop)
    }

    private fun mountCheckout() {
        composeRule.activityRule.scenario.onActivity { activity ->
            activity.enableEdgeToEdge()
            val density = activity.resources.displayMetrics.widthPixels.toFloat() / widthDp
            activity.setContent {
                var voucher by remember { mutableStateOf("") }
                CompositionLocalProvider(LocalDensity provides Density(density, fontScale)) {
                    Thi360App(
                        preferences = AppPreferences(locale = AppLocale.VI),
                        startDestination = Destination.Account.route,
                        accountContent = {
                            CheckoutScreenContent(
                                state = STATE.copy(voucher = VoucherBoxState(input = voucher)),
                                supportContact = SupportContact(),
                                onBack = {},
                                onRetryInitial = {},
                                onRetryAccess = {},
                                onRetryQuote = {},
                                onVoucherInputChange = { voucher = it },
                                onApplyVoucher = {},
                                onRemoveVoucher = {},
                                onSubmitOrder = {},
                                onAcknowledgeNewAccount = {},
                                onOpenCatalog = {},
                                onOpenProduct = {},
                                onOpenPaymentResult = {},
                                onOpenOrders = {},
                                onOpenMyExams = {},
                                onOpenPrepare = {},
                                onOpenAttempt = {},
                                onSwitchAccount = {},
                            )
                        },
                    )
                }
            }
        }
    }

    private fun awaitStable(read: () -> Any) {
        var last: Any? = null
        var changedAt = SystemClock.uptimeMillis()
        composeRule.waitUntil(timeoutMillis = 20_000L) {
            val current = read()
            if (current != last) {
                last = current
                changedAt = SystemClock.uptimeMillis()
            }
            SystemClock.uptimeMillis() - changedAt >= 1_000L
        }
    }

    private fun SemanticsNodeInteraction.boundsInWindow(): Rect {
        val node = fetchSemanticsNode()
        val left = node.positionInRoot.x.toInt()
        val top = node.positionInRoot.y.toInt() + composeRoot().locationInWindowY()
        return Rect(left, top, left + node.size.width, top + node.size.height)
    }

    private fun composeRoot(): View = findComposeRoot(composeRule.activity.window.decorView)!!

    private fun findComposeRoot(view: View): View? = when (view) {
        is ViewRootForTest -> view
        is ViewGroup -> (0 until view.childCount).firstNotNullOfOrNull { findComposeRoot(view.getChildAt(it)) }
        else -> null
    }

    // getLocationInWindow() includes the pan the window manager applies when it scrolls the whole window.
    private fun View.locationInWindowY(): Int = IntArray(2).also(::getLocationInWindow)[1]

    private fun insets(type: Int) =
        ViewCompat.getRootWindowInsets(composeRule.activity.window.decorView)!!.getInsets(type)

    private fun imeBottom(): Int = insets(WindowInsetsCompat.Type.ime()).bottom

    private fun shell(command: String): String =
        InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand(command).use { pfd ->
            ParcelFileDescriptor.AutoCloseInputStream(pfd).bufferedReader().use { it.readText() }
        }

    companion object {
        // ViewRootImpl fixes the soft input mode when the window is attached, so the mode the app declares for
        // MainActivity has to reach the host activity before that.
        private val applyMainActivitySoftInputMode = ActivityLifecycleCallback { activity, stage ->
            if (stage == Stage.PRE_ON_CREATE) {
                val main = ComponentName(activity, MainActivity::class.java)
                activity.window.setSoftInputMode(activity.packageManager.getActivityInfo(main, 0).softInputMode)
            }
        }

        @JvmStatic
        @BeforeClass
        fun hostLikeMainActivity() {
            ActivityLifecycleMonitorRegistry.getInstance().addLifecycleCallback(applyMainActivitySoftInputMode)
        }

        @JvmStatic
        @AfterClass
        fun stopHostingLikeMainActivity() {
            ActivityLifecycleMonitorRegistry.getInstance().removeLifecycleCallback(applyMainActivitySoftInputMode)
        }

        @JvmStatic
        @Parameterized.Parameters(name = "{0}dp-{1}")
        fun cases(): List<Array<Any>> = listOf(411, 360).flatMap { width ->
            listOf(1.0f, 2.0f).map { scale -> arrayOf<Any>(width, scale) }
        }

        private val json = Serializer.kotlinxSerializationJson
        private val STATE: CheckoutUiState by lazy {
            val me = json.decodeFromString(MeResponse.serializer(), ME)
            CheckoutUiState(
                code = "EXAM-DEMO-01",
                seenPrice = SeenPrice(versionNo = 1, price = 200_000L),
                user = LoadState.Loaded(me),
                acknowledgedUser = me,
                product = LoadState.Loaded(json.decodeFromString(ProductDetail.serializer(), PRODUCT)),
                access = LoadState.Loaded(null),
                baseQuote = LoadState.Loaded(json.decodeFromString(PriceQuote.serializer(), QUOTE)),
            )
        }

        // Copies of me-200, storefront-products-detail-200-exam and price-quote-200 in contracts/mobile/api.
        private const val ME = """
            {
              "id": "019320a0-0000-7000-8000-000000000001",
              "username": "student.demo",
              "fullName": "Nguyễn Văn An",
              "realm": "APP",
              "access": "EXAM",
              "permissions": [],
              "homeUrl": "http://localhost:3000/home"
            }
        """
        private const val PRODUCT = """
            {
              "code": "EXAM-DEMO-01",
              "name": "Đề thi HSA tổng hợp DEMO",
              "summary": "Tóm tắt EXAM-DEMO",
              "coverUrl": null,
              "examKind": {
                "code": "HSA",
                "nameVi": "Đánh giá năng lực ĐHQGHN",
                "nameEn": "HSA"
              },
              "format": "FULL",
              "scopeLabel": null,
              "buildMode": "STANDARD",
              "questionCount": {
                "min": 50,
                "max": 50
              },
              "durationMinutes": {
                "min": 75,
                "max": 75
              },
              "maxPoints": {
                "min": 100,
                "max": 100
              },
              "attemptsGranted": 3,
              "listPrice": 250000,
              "price": 200000,
              "promotion": {
                "name": "Ưu đãi khai giảng",
                "endsAt": "2026-11-20T10:00:00Z"
              },
              "versionNo": 1,
              "description": "Mô tả chi tiết EXAM-DEMO",
              "objectives": "Ôn luyện chuẩn cấu trúc",
              "audience": "Học sinh lớp 12",
              "parts": [
                {
                  "order": 1,
                  "name": "Tư duy định lượng",
                  "questionCount": {
                    "min": 50,
                    "max": 50
                  },
                  "durationMinutes": {
                    "min": 75,
                    "max": 75
                  },
                  "maxPoints": {
                    "min": 100,
                    "max": 100
                  },
                  "required": true,
                  "answerTypes": [
                    {
                      "questionType": "SINGLE_CHOICE",
                      "questionCount": 50,
                      "childAnswerType": null
                    }
                  ]
                }
              ],
              "choices": [
                {
                  "partName": "Phần tự chọn",
                  "options": [
                    {
                      "kind": "BRANCH",
                      "code": "ANH",
                      "name": "Tiếng Anh",
                      "branch": null,
                      "chooseSubjects": null,
                      "countsByPick": null,
                      "subjects": [],
                      "answerTypes": [],
                      "subjectAnswerTypes": []
                    }
                  ]
                }
              ],
              "scoring": {
                "timing": "PER_PART",
                "maxScore": 100,
                "referenceMax": null,
                "practiceScoring": "RAW"
              },
              "omittedEssayGroups": [],
              "benefits": {
                "aiExplanation": true,
                "strengthWeakness": true,
                "practice": false,
                "note": "Kèm giải thích chi tiết"
              },
              "resultView": "FULL_SOLUTION",
              "productType": "EXAM",
              "items": []
            }
        """
        private const val QUOTE = """
            {
              "productCode": "EXAM-DEMO-01",
              "productName": "Exam DEMO",
              "versionNo": 1,
              "attemptsGranted": 3,
              "listPrice": 200000,
              "promotion": null,
              "voucher": null,
              "discountApplied": "NONE",
              "voucherNotBetter": false,
              "finalPrice": 200000,
              "changed": false
            }
        """
    }
}
