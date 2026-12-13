package vn.unicom.thi360.feature.notifications

object NotificationTestTags {
    const val BELL_BUTTON = "notifications_bell_button"
    const val BELL_BADGE = "notifications_bell_badge"

    const val SCREEN = "notifications_screen"
    const val BACK_BUTTON = "notifications_back_button"
    const val MARK_ALL_READ_BUTTON = "notifications_mark_all_read_button"
    const val LOADING = "notifications_loading"
    const val EMPTY = "notifications_empty"
    const val LIST = "notifications_list"
    const val LOAD_MORE_BUTTON = "notifications_load_more_button"
    fun itemCard(id: String): String = "notifications_item_$id"
    fun unreadDot(id: String): String = "notifications_unread_dot_$id"
}
