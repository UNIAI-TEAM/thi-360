package vn.unicom.thi360.shell

object ShellTestTags {
    const val BOTTOM_BAR = "shell_bottom_bar"
    const val NAV_RAIL = "shell_nav_rail"
    const val ACCOUNT_SINGLE_PANE = "account_single_pane"
    const val ACCOUNT_TWO_PANE = "account_two_pane"
    const val LOCALE_OPTION_VI = "locale_option_vi"
    const val LOCALE_OPTION_EN = "locale_option_en"
    const val THEME_OPTION_LIGHT = "theme_option_light"
    const val THEME_OPTION_DARK = "theme_option_dark"

    fun navItem(destination: Destination): String = "nav_item_${destination.route}"
    fun screenTitle(destination: Destination): String = "screen_title_${destination.route}"
}
