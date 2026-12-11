package vn.unicom.thi360.feature.analysis

object AnalysisTestTags {
    const val SCREEN = "analysis_screen"
    const val LIST = "analysis_list"

    const val FILTER_SECTION = "analysis_filter_section"
    const val KIND_DROPDOWN = "analysis_kind_dropdown"
    const val SCOPE_DROPDOWN = "analysis_scope_dropdown"
    const val RANGE_DROPDOWN = "analysis_range_dropdown"
    fun kindOption(code: String): String = "analysis_kind_option_$code"
    fun scopeOption(subjectItemId: String?): String = "analysis_scope_option_${subjectItemId ?: "ALL"}"
    fun rangeOption(range: AnalysisRange): String = "analysis_range_option_${range.wireValue}"

    const val LOADING = "analysis_loading"
    const val EMPTY = "analysis_empty"
    const val EMPTY_TO_MY_EXAMS = "analysis_empty_to_my_exams"
    const val ERROR = "analysis_error"
    const val STALE_BANNER = "analysis_stale_banner"

    const val SUMMARY_TEXT = "analysis_summary_text"
    const val SCOPE_LEVEL_CHIP = "analysis_scope_level_chip"
    const val EXAM_LEVEL_ROW = "analysis_exam_level_row"
    const val NOTICE_CARD = "analysis_notice_card"
    const val COMMENTARY_SECTION = "analysis_commentary_section"
    const val COMMENTARY_TOGGLE = "analysis_commentary_toggle"
    const val COMMENTARY_CONTENT = "analysis_commentary_content"
    const val COMMENTARY_TREND = "analysis_commentary_trend"
    const val COMMENTARY_PRELIMINARY_BADGE = "analysis_commentary_preliminary_badge"
    const val COMMENTARY_PRELIMINARY_SUBTITLE = "analysis_commentary_preliminary_subtitle"
    const val COMMENTARY_PRELIMINARY_NOTES = "analysis_commentary_preliminary_notes"
    fun commentaryPreliminaryNote(index: Int): String = "analysis_commentary_preliminary_note_$index"

    const val FOCUS_SECTION = "analysis_focus_section"
    fun focusMissingSubjectRow(subjectItemId: String): String = "analysis_focus_missing_subject_$subjectItemId"
    const val FOCUS_MISSING_STRANDS_TOGGLE = "analysis_focus_missing_strands_toggle"
    const val FOCUS_MISSING_STRANDS_LIST = "analysis_focus_missing_strands_list"
    fun focusMissingStrandItem(strandKey: String): String = "analysis_focus_missing_strand_$strandKey"
    fun focusCard(key: String): String = "analysis_focus_card_$key"
    fun focusPracticePlan(key: String): String = "analysis_focus_practice_plan_$key"
    fun focusRelatedButton(key: String): String = "analysis_focus_related_$key"
    fun focusBasisItem(itemId: String): String = "analysis_basis_item_$itemId"
    fun focusSubjectLink(subjectItemId: String): String = "analysis_focus_subject_$subjectItemId"
    fun suggestionExamButton(entitlementId: String): String = "analysis_suggestion_start_$entitlementId"
    fun suggestionStorefrontLink(key: String): String = "analysis_suggestion_storefront_$key"

    const val STRENGTH_SECTION = "analysis_strength_section"
    const val PROGRESS_SECTION = "analysis_progress_section"
    const val PROGRESS_STABILITY = "analysis_progress_stability"
    const val PROGRESS_TREND = "analysis_progress_trend"
    const val PROGRESS_CHART = "analysis_progress_chart"
    fun progressTopicChip(topicItemId: String?): String = "analysis_progress_topic_${topicItemId ?: "ALL"}"

    const val QUESTION_TYPE_STATS_SECTION = "analysis_question_type_stats_section"
    fun questionTypeRow(type: String): String = "analysis_question_type_row_$type"
    const val DIFFICULTY_STATS_SECTION = "analysis_difficulty_stats_section"
    fun difficultyRow(code: String): String = "analysis_difficulty_row_$code"

    const val STATS_SECTION = "analysis_stats_section"
    fun subjectStatRow(subjectItemId: String): String = "analysis_subject_row_$subjectItemId"
    fun topicStatRow(topicItemId: String): String = "analysis_topic_row_$topicItemId"

    const val RESULT_ANALYSIS_LINK = "result_analysis_link"
}
