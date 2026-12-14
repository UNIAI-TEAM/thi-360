package vn.unicom.thi360.feature.notifications

object NotificationTestTags {
    const val BELL_BUTTON = "notifications_bell_button"
    const val BELL_BADGE = "notifications_bell_badge"

    const val SCREEN = "notifications_screen"
    const val BACK_BUTTON = "notifications_back_button"
    const val MARK_ALL_READ_BUTTON = "notifications_mark_all_read_button"
    const val UNAVAILABLE_BANNER = "notifications_unavailable_banner"
    const val LOADING = "notifications_loading"
    const val EMPTY = "notifications_empty"
    const val LIST = "notifications_list"
    const val LOAD_MORE_BUTTON = "notifications_load_more_button"
    fun itemCard(id: String): String = "notifications_item_$id"
    fun unreadDot(id: String): String = "notifications_unread_dot_$id"
    fun announcementBadge(id: String): String = "notifications_announcement_badge_$id"

    const val DETAIL_SCREEN = "announcement_detail_screen"
    const val DETAIL_BACK_BUTTON = "announcement_detail_back_button"
    const val DETAIL_LOADING = "announcement_detail_loading"
    const val DETAIL_ERROR = "announcement_detail_error"
    const val DETAIL_RETRY_BUTTON = "announcement_detail_retry_button"
    const val DETAIL_BADGE = "announcement_detail_badge"
    const val DETAIL_TITLE = "announcement_detail_title"
    const val DETAIL_TIMESTAMP = "announcement_detail_timestamp"
    const val DETAIL_BODY = "announcement_detail_body"
    const val DETAIL_LINK_CARD = "announcement_detail_link_card"
    const val DETAIL_VIEW_EXAM_BUTTON = "announcement_detail_view_exam_button"
    const val DETAIL_BROWSER_ERROR = "announcement_detail_browser_error"
}
