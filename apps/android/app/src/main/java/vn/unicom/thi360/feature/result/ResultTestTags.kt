package vn.unicom.thi360.feature.result

object ResultTestTags {
    const val SCREEN = "result_screen"
    fun screenFor(attemptId: String): String = "result_screen_$attemptId"
    const val CONTENT_LIST = "result_content_list"

    const val BACK_BUTTON = "result_back_button"
    const val LOADING = "result_loading"
    const val NOT_FOUND = "result_not_found"
    const val NOT_FINISHED = "result_not_finished"
    const val CONTINUE_ATTEMPT_BUTTON = "result_continue_attempt_button"

    const val HEADER = "result_header"
    const val EXAM_TITLE = "result_exam_title"
    const val STATUS_CHIP = "result_status_chip"
    const val EXAM_KIND_CHIP = "result_exam_kind_chip"
    const val SCOPE_CHIP = "result_scope_chip"
    const val ATTEMPT_NO_CHIP = "result_attempt_no_chip"

    const val FAULT_BANNER = "result_fault_banner"
    const val FAULT_REASON = "result_fault_reason"

    const val GRADING_CARD = "result_grading_card"
    const val GRADING_TIMEOUT_CARD = "result_grading_timeout_card"
    const val GRADING_RELOAD_BUTTON = "result_grading_reload_button"
    const val GRADING_ERROR_CARD = "result_grading_error_card"

    const val TOTAL_SCORE_CARD = "result_total_score_card"
    const val TOTAL_SCORE_VALUE = "result_total_score_value"
    const val VACT_PRACTICE_BADGE = "result_vact_practice_badge"
    const val VACT_PRACTICE_NOTE = "result_vact_practice_note"
    const val PENDING_TOTAL_BOX = "result_pending_total_box"
    const val PRELIMINARY_TOTAL_BOX = "result_preliminary_total_box"
    const val PRELIMINARY_TOTAL_VALUE = "result_preliminary_total_value"
    const val PRELIMINARY_SECTION = "result_preliminary_section"
    const val PRELIMINARY_AI_BADGE = "result_preliminary_ai_badge"
    fun preliminaryItem(key: String): String = "result_preliminary_item_$key"
    const val REGRADING_NOTE = "result_regrading_note"

    const val APPEAL_CARD = "result_appeal_card"
    const val APPEAL_STATUS = "result_appeal_status"
    const val APPEAL_REMAINING = "result_appeal_remaining"
    const val APPEAL_WINDOW = "result_appeal_window"
    const val APPEAL_BUTTON = "result_appeal_button"
    const val APPEAL_SHEET = "result_appeal_sheet"
    const val APPEAL_SHEET_CLOSE = "result_appeal_sheet_close"
    const val APPEAL_REASON_INPUT = "result_appeal_reason_input"
    const val APPEAL_VALIDATION_ERROR = "result_appeal_validation_error"
    const val APPEAL_SUBMIT_ERROR = "result_appeal_submit_error"
    const val APPEAL_SUBMIT_BUTTON = "result_appeal_submit_button"
    fun appealItemRow(displayNo: Int): String = "result_appeal_item_$displayNo"

    const val EVALUATION_CARD = "result_evaluation_card"
    const val EVALUATION_LEVEL_CHIP = "result_evaluation_level_chip"
    const val EVALUATION_PROVISIONAL_NOTE = "result_evaluation_provisional_note"
    const val EVALUATION_QUESTION_TYPES = "result_evaluation_question_types"
    const val EVALUATION_DIFFICULTIES = "result_evaluation_difficulties"
    fun evaluationQuestionTypeRow(type: String): String = "result_evaluation_qt_$type"
    fun evaluationDifficultyRow(code: String): String = "result_evaluation_diff_$code"

    const val STATS_CARD = "result_stats_card"
    const val STAT_CORRECT = "result_stat_correct"
    const val STAT_PARTIAL = "result_stat_partial"
    const val STAT_WRONG = "result_stat_wrong"
    const val STAT_BLANK = "result_stat_blank"
    const val STAT_PENDING = "result_stat_pending"

    const val REVIEW_BUTTON = "result_review_button"
    const val MY_EXAMS_BUTTON = "result_my_exams_button"
    const val HISTORY_BUTTON = "result_history_button"
    const val PENDING_REVIEW_NOTE = "result_pending_review_note"
    const val UNAVAILABLE_NOTE = "result_unavailable_note"

    const val INFO_CARD = "result_info_card"

    const val PARTS_SECTION = "result_parts_section"
    fun partCard(index: Int): String = "result_part_$index"

    const val SEGMENTS_SECTION = "result_segments_section"
    fun segmentCard(index: Int): String = "result_segment_$index"

    const val SUBJECTS_SECTION = "result_subjects_section"
    fun subjectCard(index: Int): String = "result_subject_$index"

    const val VACT_COMPONENTS_SECTION = "result_vact_components_section"
    fun vactComponentCard(code: String): String = "result_vact_component_$code"
    const val VACT_SUBSECTIONS_TOGGLE = "result_vact_subsections_toggle"
    const val VACT_SUBSECTIONS_LIST = "result_vact_subsections_list"
}
