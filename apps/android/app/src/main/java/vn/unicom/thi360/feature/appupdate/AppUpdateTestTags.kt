package vn.unicom.thi360.feature.appupdate

object AppUpdateTestTags {
    const val REQUIRED_SCREEN = "app_update_required_screen"
    const val REQUIRED_TITLE = "app_update_required_title"
    const val REQUIRED_BODY = "app_update_required_body"
    const val REQUIRED_UPDATE_BUTTON = "app_update_required_update_button"
    const val REQUIRED_RESUME_BUTTON = "app_update_required_resume_button"

    const val RECOMMENDED_DIALOG = "app_update_recommended_dialog"
    const val RECOMMENDED_TITLE = "app_update_recommended_title"
    const val RECOMMENDED_BODY = "app_update_recommended_body"
    const val RECOMMENDED_UPDATE_BUTTON = "app_update_recommended_update_button"
    const val RECOMMENDED_LATER_BUTTON = "app_update_recommended_later_button"

    const val RESUME_FLOW_HOST = "app_update_resume_flow_host"
    const val RESUME_AUTH_CANCEL = "app_update_resume_auth_cancel"
    const val RESUME_LIST_SCREEN = "app_update_resume_list_screen"
    const val RESUME_LIST_TITLE = "app_update_resume_list_title"
    const val RESUME_LIST_BACK = "app_update_resume_list_back"
    const val RESUME_LIST_LOADING = "app_update_resume_list_loading"
    const val RESUME_LIST_EMPTY = "app_update_resume_list_empty"
    const val RESUME_LIST_ERROR = "app_update_resume_list_error"
    const val RESUME_LIST_RETRY = "app_update_resume_list_retry"
    const val RESUME_LIST_CLOSED_NOTICE = "app_update_resume_list_closed_notice"

    fun resumeAttemptCard(attemptId: String): String = "app_update_resume_attempt_$attemptId"
}
