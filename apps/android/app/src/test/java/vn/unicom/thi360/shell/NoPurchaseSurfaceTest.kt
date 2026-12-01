package vn.unicom.thi360.shell

import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.view.WindowManager
import androidx.test.core.app.ApplicationProvider
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import vn.unicom.thi360.BuildConfig
import vn.unicom.thi360.MainActivity
import vn.unicom.thi360.Thi360Application

@RunWith(RobolectricTestRunner::class)
class NoPurchaseSurfaceTest {

    private val app: Thi360Application = ApplicationProvider.getApplicationContext()

    private val host: String = when (BuildConfig.FLAVOR) {
        "dev" -> "10.0.2.2"
        "demo" -> "thi360.zone17.click"
        else -> error("Unexpected flavor: ${BuildConfig.FLAVOR}")
    }

    private val moduleDir: File = listOf(File("."), File("app"))
        .first { File(it, "src/main/AndroidManifest.xml").isFile }

    private fun claims(url: String): List<String> {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
            addCategory(Intent.CATEGORY_BROWSABLE)
            setPackage(app.packageName)
        }
        return app.packageManager.queryIntentActivities(intent, 0).map { it.activityInfo.name }
    }

    @Test
    fun ac800ManifestKeepsResetPasswordAndDropsPaymentReturn() {
        assertEquals(
            "AC-800: reset password stays",
            listOf(MainActivity::class.java.name),
            claims("https://$host/reset-password?token=abc"),
        )
        val dropped = listOf(
            "https://$host/checkout/result/app",
            "https://$host/checkout/result/app?orderCode=DH261126000001",
            "https://$host/checkout/result",
            "https://$host/exams/EXAM-DEMO-01",
            "https://$host/",
        )
        assertEquals("AC-800: links the web must open", emptyList<String>(), dropped.filter { claims(it).isNotEmpty() })
    }

    @Test
    fun ac800MainActivityKeepsAdjustResize() {
        val info = app.packageManager.getActivityInfo(
            Intent(app, MainActivity::class.java).component!!,
            PackageManager.GET_META_DATA,
        )
        assertEquals(
            WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE,
            info.softInputMode and WindowManager.LayoutParams.SOFT_INPUT_MASK_ADJUST,
        )
    }

    private fun mainSources(): List<File> = File(moduleDir, "src/main/java").walkTopDown()
        .filter { it.isFile && it.extension == "kt" }
        .filterNot { it.invariantSeparatorsPath.contains("/core/network/generated/") }
        .toList()

    @Test
    fun ac805MainSourcesHaveNoPurchaseCode() {
        val sources = mainSources()
        assertTrue("main sources must be found", sources.size > 100)
        assertTrue("orders stay", sources.any { it.readText().contains("cancelOrder") })
        val forbidden = listOf(
            "androidx.browser",
            "CustomTabsIntent",
            "vnpayReturn",
            "vnpay/return",
            "StorefrontApi",
            "storefrontApi",
            "VnpayReturn",
            "getQuote",
            "createOrder(",
            "payOrder(",
            "PriceQuote",
            "feature.catalog",
            "CheckoutScreen",
            "PaymentResultScreen",
            "OrderPoller",
        )
        val violations = sources.flatMap { file ->
            val text = file.readText(Charsets.UTF_8)
            forbidden.filter { it in text }.map { "${file.name}: $it" }
        }
        assertEquals("AC-805", emptyList<String>(), violations)
    }

    @Test
    fun ac805OrdersAndMyExamsUseNoWebViewOrCookies() {
        val sources = mainSources().filter {
            val path = it.invariantSeparatorsPath
            "/feature/orders/" in path || "/feature/myexams/" in path
        }
        assertTrue(sources.isNotEmpty())
        val violations = sources.flatMap { file ->
            val text = file.readText(Charsets.UTF_8)
            listOf("android.webkit", "WebView", "CookieManager").filter { it in text }.map { "${file.name}: $it" }
        }
        assertEquals("AC-805", emptyList<String>(), violations)
    }

    @Test
    fun ac805BuildHasNoBrowserLibrary() {
        val build = File(moduleDir, "build.gradle.kts").readText()
        assertTrue("build file must be the app module", "androidx.compose" in build || "libs.androidx" in build)
        assertEquals(
            "AC-805: build.gradle.kts",
            emptyList<String>(),
            build.lines().filter { "androidx.browser" in it },
        )
    }

    @Test
    fun ac804StringsHaveNoPurchaseInvitation() {
        val removedPrefixes = listOf("checkout_", "bundle_checkout_", "bundle_detail_", "exam_detail_")
        val removedKeys = setOf(
            "nav_home",
            "home_exploreExams",
            "home_actions_rebuy",
            "home_actions_buyMore",
            "home_notes_discontinuedCanStart",
            "home_notes_discontinuedExhausted",
            "home_notes_discontinuedExhaustedWithHistory",
            "bundle_home_viewBundle",
            "prepare_exhaustedDescription",
            "prepare_exhaustedDescriptionDiscontinued",
            "prepare_buyMoreAttempts",
            "orders_exploreExams",
            "orders_pendingHoldUntil",
            "orders_detail_fields_expiresAt",
            "orders_actions_continuePayment",
            "orders_actions_createNew",
            "orders_actions_toCatalog",
            "orders_errors_ORDER_EXPIRED",
            "orders_errors_PAYMENT_ATTEMPTS_EXCEEDED",
            "orders_errors_PRODUCT_DISCONTINUED",
            "orders_errors_PRODUCT_NOT_FOUND",
            "storefront_units_attempts",
            "storefront_units_attemptsPerExam",
            "storefront_units_minutes",
        )
        for (folder in listOf("values", "values-en")) {
            val keys = File(moduleDir, "src/main/res/$folder").listFiles().orEmpty()
                .filter { it.extension == "xml" }
                .flatMap { file ->
                    Regex("""<(?:string|plurals) name="([^"]+)"""").findAll(file.readText(Charsets.UTF_8))
                        .map { it.groupValues[1] }
                }
            assertTrue("$folder: kept keys", "orders_actions_cancel" in keys && "home_sectionTitle" in keys)
            assertEquals(
                "AC-804 $folder",
                emptyList<String>(),
                keys.filter { key -> key in removedKeys || removedPrefixes.any(key::startsWith) },
            )
        }
    }
}
