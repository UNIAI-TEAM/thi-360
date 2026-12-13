import SwiftUI

struct NotificationBellButton: View {
    @Bindable var model: NotificationBellModel
    let locale: AppLocale
    let action: () -> Void

    @Environment(\.brandPalette) private var palette
    @Environment(\.statusPalette) private var statusPalette

    private var accessibilityLabelText: String {
        if let badge = model.badgeText {
            return NotificationsStrings.text(
                "notifications.bell.accessibilityWithCount",
                locale: locale,
                replacements: ["count": badge]
            )
        }
        return NotificationsStrings.text("notifications.bell.accessibility", locale: locale)
    }

    var body: some View {
        Button(action: action) {
            ZStack(alignment: .topTrailing) {
                Image(systemName: model.unreadCount > 0 ? "bell.badge.fill" : "bell")
                    .font(.system(size: 20, weight: .semibold))
                    .foregroundStyle(palette.textColor)
                    .frame(width: 44, height: 44)
                    .background(Circle().fill(palette.bgSurfaceColor))
                    .overlay(Circle().strokeBorder(palette.borderColor, lineWidth: 1))

                if let badge = model.badgeText {
                    Text(badge)
                        .font(.caption2.weight(.bold).monospacedDigit())
                        .foregroundStyle(statusPalette.onDangerColor)
                        .padding(.horizontal, 5)
                        .frame(minWidth: 18, minHeight: 18)
                        .background(Capsule().fill(statusPalette.dangerSolidColor))
                        .offset(x: 4, y: -3)
                        .accessibilityIdentifier("notifications.bell.badge")
                        .resultProbe(id: "notifications.bell.badge", label: badge)
                }
            }
            .contentShape(Rectangle())
        }
        .buttonStyle(.pressScaleIcon)
        .accessibilityLabel(accessibilityLabelText)
        .accessibilityIdentifier("notifications.bell.button")
        .resultProbe(
            id: "notifications.bell.button",
            label: accessibilityLabelText,
            value: model.badgeText ?? "0",
            isButton: true,
            isEnabled: true,
            action: action
        )
    }
}
