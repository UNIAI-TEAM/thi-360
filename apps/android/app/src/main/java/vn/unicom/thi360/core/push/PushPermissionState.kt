package vn.unicom.thi360.core.push

enum class PushPermissionState {
    NotDetermined,
    Granted,
    Deferred,
    Denied,
}

enum class AccountNotificationRowState {
    Granted,
    Deferred,
    Denied,
    Unavailable,
}

enum class AccountNotificationAction {
    RequestedOsPermission,
    OpenedSettings,
    Unavailable,
}
