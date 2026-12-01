package vn.unicom.thi360.feature.orders.ui

object PaymentTestTags {
    const val ORDERS_SCREEN = "payment_orders_screen"
    const val ORDERS_LIST = "payment_orders_list"
    const val ORDERS_SKELETON = "payment_orders_skeleton"
    const val ORDERS_EMPTY_STATE = "payment_orders_empty_state"
    const val ORDERS_ERROR_STATE = "payment_orders_error_state"
    const val ORDERS_SNACKBAR_HOST = "payment_orders_snackbar_host"

    const val ORDER_DETAIL_SCREEN = "payment_order_detail_screen"
    const val ORDER_DETAIL_BACK_BUTTON = "payment_order_detail_back_button"
    const val ORDER_DETAIL_HEADING = "payment_order_detail_heading"
    const val ORDER_DETAIL_STATE_CHIP = "payment_order_detail_state_chip"
    const val ORDER_DETAIL_CANCEL_BUTTON = "payment_order_detail_cancel_button"
    const val ORDER_DETAIL_GO_MY_EXAMS_BUTTON = "payment_order_detail_go_my_exams_button"
    const val ORDER_DETAIL_REPLACEMENT_BUTTON = "payment_order_detail_replacement_button"
    const val ORDER_DETAIL_SNAPSHOT_CARD = "payment_order_detail_snapshot_card"
    const val ORDER_DETAIL_PAYMENTS_CARD = "payment_order_detail_payments_card"
    const val ORDER_DETAIL_HISTORY_CARD = "payment_order_detail_history_card"
    const val ORDER_DETAIL_NOT_FOUND = "payment_order_detail_not_found"
    const val ORDER_DETAIL_ERROR = "payment_order_detail_error"
    const val ORDER_DETAIL_SWITCH_ACCOUNT = "payment_order_detail_switch_account"
    const val ORDER_DETAIL_BACK_TO_ORDERS = "payment_order_detail_back_to_orders"

    const val CANCEL_DIALOG = "payment_cancel_dialog"
    const val CANCEL_DIALOG_CONFIRM = "payment_cancel_dialog_confirm"
    const val CANCEL_DIALOG_KEEP = "payment_cancel_dialog_keep"
    const val CANCEL_DIALOG_ERROR = "payment_cancel_dialog_error"

    fun orderRow(orderCode: String): String = "payment_order_row_$orderCode"
    fun orderCancelButton(orderCode: String): String = "payment_order_cancel_$orderCode"
    fun orderGoMyExamsButton(orderCode: String): String = "payment_order_my_exams_$orderCode"
}
