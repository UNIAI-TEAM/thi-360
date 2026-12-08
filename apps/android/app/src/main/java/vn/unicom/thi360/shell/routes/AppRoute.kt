package vn.unicom.thi360.shell.routes

import java.net.URLDecoder
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import vn.unicom.thi360.core.legal.LegalId
import vn.unicom.thi360.shell.Destination

sealed interface AppRoute {
    data object Support : AppRoute
    data class SupportForm(val category: String = "OTHER", val source: java.util.UUID? = null, val related: java.util.UUID? = null) : AppRoute
    data class SupportTicket(val id: java.util.UUID) : AppRoute

    data object Orders : AppRoute

    data class Order(val orderCode: String) : AppRoute {
        init {
            require(orderCode.isNotBlank()) { "Order code must not be blank" }
        }
    }

    data object MyExams : AppRoute

    data class History(val resetFilters: Boolean = false) : AppRoute

    data class Prepare(val entitlementId: String) : AppRoute {
        init {
            require(entitlementId.isNotBlank()) { "Entitlement ID must not be blank" }
        }
    }

    data class Attempt(val attemptId: String) : AppRoute {
        init {
            require(attemptId.isNotBlank()) { "Attempt ID must not be blank" }
        }
    }

    data class Result(val attemptId: String) : AppRoute {
        init {
            require(attemptId.isNotBlank()) { "Attempt ID must not be blank" }
        }
    }

    data class Review(val attemptId: String) : AppRoute {
        init {
            require(attemptId.isNotBlank()) { "Attempt ID must not be blank" }
        }
    }

    data object Profile : AppRoute

    data object ProfileVerifyEmail : AppRoute

    data object DeleteAccount : AppRoute

    data class Legal(val id: LegalId) : AppRoute

    companion object {
        const val ARG_ORDER_CODE = "orderCode"
        const val ARG_RESET_FILTERS = "resetFilters"
        const val ARG_ENTITLEMENT_ID = "entitlementId"
        const val ARG_ATTEMPT_ID = "attemptId"
        const val ARG_LEGAL_ID = "id"

        const val SUPPORT_FORM = "support/new?category={category}&source={source}&related={related}"
        const val SUPPORT_TICKET = "support/{ticket}"
        const val ORDERS_PATH = "orders"
        const val ORDER_PATTERN = "order/{$ARG_ORDER_CODE}"
        const val MY_EXAMS_PATH = "my-exams"
        const val HISTORY_PATTERN = "history?$ARG_RESET_FILTERS={$ARG_RESET_FILTERS}"
        const val PREPARE_PATTERN = "prepare/{$ARG_ENTITLEMENT_ID}"
        const val ATTEMPT_PATTERN = "attempt/{$ARG_ATTEMPT_ID}"
        const val RESULT_PATTERN = "result/{$ARG_ATTEMPT_ID}"
        const val REVIEW_PATTERN = "review/{$ARG_ATTEMPT_ID}"
        const val ACCOUNT_ROOT_PATH = "root"
        const val PROFILE_PATH = "profile"
        const val PROFILE_VERIFY_EMAIL_PATH = "profile/verify-email"
        const val DELETE_ACCOUNT_PATH = "account/delete"
        const val LEGAL_PATTERN = "legal/{$ARG_LEGAL_ID}"

        fun tabRoute(tab: Destination, subPath: String): String = "${tab.route}/$subPath"

        fun rootRouteFor(tab: Destination): String = when (tab) {
            Destination.MyExams -> tabRoute(tab, MY_EXAMS_PATH)
            Destination.History -> tabRoute(tab, HISTORY_PATTERN)
            Destination.Account -> tabRoute(tab, ACCOUNT_ROOT_PATH)
        }

        fun encodeSegment(raw: String): String =
            URLEncoder.encode(raw, StandardCharsets.UTF_8.name()).replace("+", "%20")

        fun decodeSegment(encoded: String): String? = runCatching {
            URLDecoder.decode(encoded, StandardCharsets.UTF_8.name())
        }.getOrNull()

        fun buildSubPath(route: AppRoute): String = when (route) {
            Support -> "support"
            is SupportTicket -> "support/${route.id}"
            is SupportForm -> buildString {
                append("support/new?category=").append(encodeSegment(route.category))
                route.source?.let { append("&source=").append(it) }
                route.related?.let { append("&related=").append(it) }
            }
            Orders -> ORDERS_PATH
            is Order -> "order/${encodeSegment(route.orderCode)}"
            MyExams -> MY_EXAMS_PATH
            is History -> "history?$ARG_RESET_FILTERS=${route.resetFilters}"
            is Prepare -> "prepare/${encodeSegment(route.entitlementId)}"
            is Attempt -> "attempt/${encodeSegment(route.attemptId)}"
            is Result -> "result/${encodeSegment(route.attemptId)}"
            is Review -> "review/${encodeSegment(route.attemptId)}"
            Profile -> PROFILE_PATH
            ProfileVerifyEmail -> PROFILE_VERIFY_EMAIL_PATH
            DeleteAccount -> DELETE_ACCOUNT_PATH
            is Legal -> "legal/${route.id.routeValue}"
        }

        fun parseOrNull(rawRoute: String): AppRoute? = AppRouteParser.parse(rawRoute)
    }
}

object AppRouteParser {
    private val tabPrefixes = Destination.entries.map { "${it.route}/" }

    fun parse(rawRoute: String): AppRoute? {
        val trimmed = rawRoute.trim()
        if (trimmed.isEmpty()) return null

        val queryIdx = trimmed.indexOf('?')
        val rawPath = if (queryIdx >= 0) trimmed.substring(0, queryIdx) else trimmed
        val rawQuery = if (queryIdx >= 0) trimmed.substring(queryIdx + 1) else ""
        val query = parseQuery(rawQuery) ?: return null

        val strippedPath = stripTabPrefix(rawPath.trimStart('/'))
        val segments = strippedPath.split('/')

        return when (segments.firstOrNull()) {
            "support" -> when {
                segments.size == 1 && query.isEmpty() -> AppRoute.Support
                segments == listOf("support", "new") && query.keys.all { it in setOf("category", "source", "related") } ->
                    runCatching {
                        val category = query["category"] ?: "OTHER"
                        require(category in setOf("ORDER", "ATTEMPT", "RESULT", "AI", "OTHER"))
                        AppRoute.SupportForm(category, query["source"]?.let(java.util.UUID::fromString),
                            query["related"]?.let(java.util.UUID::fromString))
                    }.getOrNull()
                segments.size == 2 && query.isEmpty() -> runCatching {
                    AppRoute.SupportTicket(java.util.UUID.fromString(segments[1]))
                }.getOrNull()
                else -> null
            }

            "orders" -> if (segments.size == 1 && query.isEmpty()) AppRoute.Orders else null

            "order" -> {
                if (segments.size != 2 || query.isNotEmpty()) return null
                val orderCode = AppRoute.decodeSegment(segments[1])?.takeIf { it.isNotBlank() } ?: return null
                AppRoute.Order(orderCode)
            }

            "my-exams" -> if (segments.size == 1 && query.isEmpty()) AppRoute.MyExams else null

            "history" -> {
                if (segments.size != 1) return null
                if (query.keys.any { it != AppRoute.ARG_RESET_FILTERS }) return null
                val resetRaw = query[AppRoute.ARG_RESET_FILTERS]
                val resetFilters = when (resetRaw) {
                    null, "false" -> false
                    "true" -> true
                    else -> return null
                }
                AppRoute.History(resetFilters = resetFilters)
            }

            "prepare" -> {
                if (segments.size != 2 || query.isNotEmpty()) return null
                val entitlementId = AppRoute.decodeSegment(segments[1])?.takeIf { it.isNotBlank() } ?: return null
                AppRoute.Prepare(entitlementId)
            }

            "attempt" -> {
                if (segments.size != 2 || query.isNotEmpty()) return null
                val attemptId = AppRoute.decodeSegment(segments[1])?.takeIf { it.isNotBlank() } ?: return null
                AppRoute.Attempt(attemptId)
            }

            "result" -> {
                if (segments.size != 2 || query.isNotEmpty()) return null
                val attemptId = AppRoute.decodeSegment(segments[1])?.takeIf { it.isNotBlank() } ?: return null
                AppRoute.Result(attemptId)
            }

            "review" -> {
                if (segments.size != 2 || query.isNotEmpty()) return null
                val attemptId = AppRoute.decodeSegment(segments[1])?.takeIf { it.isNotBlank() } ?: return null
                AppRoute.Review(attemptId)
            }

            "profile" -> when {
                segments.size == 1 && query.isEmpty() -> AppRoute.Profile
                segments.size == 2 && segments[1] == "verify-email" && query.isEmpty() -> AppRoute.ProfileVerifyEmail
                else -> null
            }

            "account" -> when {
                segments.size == 2 && segments[1] == "delete" && query.isEmpty() -> AppRoute.DeleteAccount
                else -> null
            }

            "legal" -> {
                if (segments.size != 2 || query.isNotEmpty()) return null
                val legalId = LegalId.fromRouteValue(segments[1]) ?: return null
                AppRoute.Legal(legalId)
            }

            else -> null
        }
    }

    private fun stripTabPrefix(path: String): String {
        for (prefix in tabPrefixes) {
            if (path.startsWith(prefix)) {
                val remainder = path.removePrefix(prefix)
                // Keep "account/delete" intact when it is the unprefixed logical route itself.
                if (prefix == "account/" && remainder == "delete") {
                    return path
                }
                return remainder
            }
        }
        return path
    }

    private fun parseQuery(rawQuery: String): Map<String, String>? {
        if (rawQuery.isEmpty()) return emptyMap()
        val result = linkedMapOf<String, String>()
        for (pair in rawQuery.split('&')) {
            if (pair.isEmpty()) continue
            val eqIdx = pair.indexOf('=')
            if (eqIdx <= 0) return null
            val key = AppRoute.decodeSegment(pair.substring(0, eqIdx)) ?: return null
            val value = AppRoute.decodeSegment(pair.substring(eqIdx + 1)) ?: return null
            if (value.isNotEmpty()) {
                result[key] = value
            }
        }
        return result
    }
}
