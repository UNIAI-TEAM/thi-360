package vn.unicom.thi360.feature.notifications

import androidx.compose.runtime.Immutable
import java.math.BigDecimal
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import vn.unicom.thi360.core.network.generated.model.StudentNotificationView

@Immutable
data class ParsedNotificationPayload(
    val examName: String?,
    val score: BigDecimal?,
    val scaleMax: BigDecimal?,
    val before: BigDecimal?,
    val after: BigDecimal?,
    val isAppeal: Boolean,
    val itemNumbers: List<Int>,
    val rejectReason: String?,
)

object NotificationFormat {
    fun formatUnreadBadge(count: Long): String? = when {
        count <= 0L -> null
        count > 99L -> "99+"
        else -> count.toString()
    }

    fun parsePayload(notification: StudentNotificationView): ParsedNotificationPayload {
        val map = notification.payload.orEmpty()
        return ParsedNotificationPayload(
            examName = map.stringValue("examName"),
            score = map.decimalValue("score"),
            scaleMax = map.decimalValue("scaleMax"),
            before = map.decimalValue("before"),
            after = map.decimalValue("after"),
            isAppeal = map.booleanValue("isAppeal") == true,
            itemNumbers = map.intListValue("itemNumbers"),
            rejectReason = map.stringValue("rejectReason"),
        )
    }

    private fun Map<String, JsonElement>.stringValue(key: String): String? =
        (this[key] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }

    private fun Map<String, JsonElement>.booleanValue(key: String): Boolean? =
        (this[key] as? JsonPrimitive)?.booleanOrNull

    private fun Map<String, JsonElement>.decimalValue(key: String): BigDecimal? {
        val raw = (this[key] as? JsonPrimitive)?.contentOrNull?.trim() ?: return null
        if (raw.isEmpty()) return null
        return runCatching { BigDecimal(raw) }.getOrNull()
    }

    private fun Map<String, JsonElement>.intListValue(key: String): List<Int> {
        val array = this[key] as? JsonArray ?: return emptyList()
        return array.mapNotNull { el -> (el as? JsonPrimitive)?.intOrNull }
    }
}
