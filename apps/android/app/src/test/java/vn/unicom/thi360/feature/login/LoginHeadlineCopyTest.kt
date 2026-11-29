package vn.unicom.thi360.feature.login

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.w3c.dom.Element
import vn.unicom.thi360.core.network.ContractFixtureLoader

/** UNI-2908: tiêu đề màn đăng nhập là câu chung, trùng từng ký tự với web, không ghi riêng HSA và QDA. */
class LoginHeadlineCopyTest {

    private val forbidden = Regex("HSA (và|and|·|&) QDA")

    private fun repoRoot(): File =
        ContractFixtureLoader.openApiSpecFile().canonicalFile.parentFile!!.parentFile!!.parentFile!!

    private fun resDir(): File =
        listOf(File("src/main/res"), File("app/src/main/res")).firstOrNull { it.isDirectory }
            ?: error("Cannot locate src/main/res")

    private fun androidHeadline(valuesDir: String): String {
        val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder()
            .parse(File(resDir(), "$valuesDir/strings_login.xml"))
        val nodes = doc.getElementsByTagName("string")
        return (0 until nodes.length).map { nodes.item(it) as Element }
            .single { it.getAttribute("name") == "login_headline" }.textContent
    }

    private fun webHeadline(locale: String): String =
        Json.parseToJsonElement(File(repoRoot(), "apps/web-student/src/messages/$locale.json").readText())
            .jsonObject["login"]!!.jsonObject["headline"]!!.jsonPrimitive.content

    @Test
    fun headlineIsTheGenericSentenceInBothLanguagesAndMatchesWeb() {
        for ((valuesDir, locale, expected) in listOf(
            Triple("values", "vi", "Luyện thi đánh giá năng lực, tuyển sinh và tốt nghiệp THPT"),
            Triple("values-en", "en", "Practice for aptitude, admission and high school graduation exams"),
        )) {
            val actual = androidHeadline(valuesDir)
            assertEquals(expected, actual)
            assertEquals(webHeadline(locale), actual)
            assertFalse("login_headline ($locale) must not single out HSA and QDA", forbidden.containsMatchIn(actual))
        }
    }
}
