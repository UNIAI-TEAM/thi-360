package vn.unicom.thi360.feature.analysis

object AnalysisTestTags {
    const val SCREEN = "analysis_screen"
    const val LIST = "analysis_list"
    const val TABS_BAR = "analysis_tabs_bar"
    const val TAB_HISTORY = "analysis_tab_history"
    const val TAB_ANALYSIS = "analysis_tab_analysis"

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
    const val NOTICE_CARD = "analysis_notice_card"
    const val COMMENTARY_SECTION = "analysis_commentary_section"
    const val COMMENTARY_TOGGLE = "analysis_commentary_toggle"
    const val COMMENTARY_CONTENT = "analysis_commentary_content"

    const val FOCUS_SECTION = "analysis_focus_section"
    fun focusCard(key: String): String = "analysis_focus_card_$key"
    fun focusRelatedButton(key: String): String = "analysis_focus_related_$key"
    fun focusBasisItem(itemId: String): String = "analysis_basis_item_$itemId"
    fun focusSubjectLink(subjectItemId: String): String = "analysis_focus_subject_$subjectItemId"
    fun suggestionExamButton(entitlementId: String): String = "analysis_suggestion_start_$entitlementId"
    fun suggestionStorefrontLink(key: String): String = "analysis_suggestion_storefront_$key"

    const val STRENGTH_SECTION = "analysis_strength_section"
    const val PROGRESS_SECTION = "analysis_progress_section"
    const val PROGRESS_CHART = "analysis_progress_chart"
    fun progressTopicChip(topicItemId: String?): String = "analysis_progress_topic_${topicItemId ?: "ALL"}"

    const val STATS_SECTION = "analysis_stats_section"
    fun subjectStatRow(subjectItemId: String): String = "analysis_subject_row_$subjectItemId"
    fun topicStatRow(topicItemId: String): String = "analysis_topic_row_$topicItemId"

    const val RESULT_ANALYSIS_LINK = "result_analysis_link"
}
