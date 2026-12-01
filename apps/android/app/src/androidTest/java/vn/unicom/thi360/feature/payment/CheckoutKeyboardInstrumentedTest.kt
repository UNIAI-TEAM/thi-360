package vn.unicom.thi360.feature.payment

import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.Density
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.Parameterized
import vn.unicom.thi360.core.config.SupportContact
import vn.unicom.thi360.core.network.generated.infrastructure.Serializer
import vn.unicom.thi360.core.network.generated.model.MeResponse
import vn.unicom.thi360.core.network.generated.model.PriceQuote
import vn.unicom.thi360.core.network.generated.model.ProductDetail
import vn.unicom.thi360.core.preferences.AppLocale
import vn.unicom.thi360.core.preferences.AppPreferences
import vn.unicom.thi360.core.ui.KeyboardInstrumentedTest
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
) : KeyboardInstrumentedTest() {
    @Test
    fun voucherFieldAndApplyStayAboveKeyboard() {
        mountCheckout()
        val field = composeRule.onNodeWithTag(PaymentTestTags.CHECKOUT_VOUCHER_INPUT)
        val apply = composeRule.onNodeWithTag(PaymentTestTags.CHECKOUT_VOUCHER_APPLY)
        focus(field)
        assertAboveKeyboard("focused field", field)

        field.performTextInput("A")
        assertAboveKeyboard("typed field", field)

        apply.performScrollTo()
        assertAboveKeyboard("apply", apply)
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

    companion object {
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
