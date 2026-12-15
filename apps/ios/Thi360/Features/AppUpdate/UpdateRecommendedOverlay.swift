import SwiftUI

struct UpdateRecommendedOverlay: View {
    let locale: AppLocale
    let onUpdate: () -> Void
    let onLater: () -> Void

    @Environment(\.brandPalette) private var palette

    var body: some View {
        let title = AppUpdateStrings.text("appUpdate.recommended.title", locale: locale)
        let description = AppUpdateStrings.text("appUpdate.recommended.description", locale: locale)
        let laterTitle = AppUpdateStrings.text("appUpdate.recommended.later", locale: locale)
        let updateTitle = AppUpdateStrings.text("appUpdate.action.update", locale: locale)

        GeometryReader { proxy in
            ZStack {
                Color.black.opacity(0.35)
                    .ignoresSafeArea()
                    .accessibilityHidden(true)

                ScrollView {
                    VStack(alignment: .leading, spacing: 14) {
                        Text(title)
                            .font(.title3.weight(.bold))
                            .foregroundStyle(palette.textColor)
                            .fixedSize(horizontal: false, vertical: true)
                            .accessibilityAddTraits(.isHeader)
                            .accessibilitySortPriority(3)
                            .accessibilityIdentifier("appUpdate.recommended.title")
                            .resultProbe(id: "appUpdate.recommended.title", label: title)

                        Text(description)
                            .font(.body)
                            .foregroundStyle(palette.textSecondaryColor)
                            .fixedSize(horizontal: false, vertical: true)
                            .accessibilitySortPriority(2)
                            .accessibilityIdentifier("appUpdate.recommended.description")
                            .resultProbe(id: "appUpdate.recommended.description", label: description)

                        ViewThatFits(in: .horizontal) {
                            HStack(spacing: 8) {
                                Spacer(minLength: 0)
                                laterButton(title: laterTitle, fullWidth: false)
                                updateButton(title: updateTitle, fullWidth: false)
                            }
                            .padding(.top, 6)

                            VStack(spacing: 8) {
                                updateButton(title: updateTitle, fullWidth: true)
                                laterButton(title: laterTitle, fullWidth: true)
                            }
                            .padding(.top, 6)
                        }
                    }
                    .padding(24)
                    .frame(maxWidth: 400, alignment: .leading)
                    .background(
                        RoundedRectangle(cornerRadius: 24, style: .continuous)
                            .fill(palette.bgSurfaceColor)
                    )
                    .overlay(
                        RoundedRectangle(cornerRadius: 24, style: .continuous)
                            .strokeBorder(palette.borderStrongColor, lineWidth: 1)
                    )
                    .shadow(color: Color.black.opacity(0.18), radius: 20, x: 0, y: 8)
                    .padding(.horizontal, 20)
                    .padding(.vertical, 24)
                    .frame(maxWidth: .infinity, minHeight: proxy.size.height)
                }
                .scrollBounceBehavior(.basedOnSize)
            }
        }
        .accessibilityElement(children: .contain)
        .accessibilityAddTraits(.isModal)
        .accessibilityIdentifier("appUpdate.recommended.dialog")
    }

    private func updateButton(title: String, fullWidth: Bool) -> some View {
        Button(action: onUpdate) {
            Text(title)
                .font(.body.weight(.semibold))
                .foregroundStyle(palette.onPrimaryColor)
                .multilineTextAlignment(.center)
                .fixedSize(horizontal: !fullWidth, vertical: true)
                .padding(.horizontal, 18)
                .padding(.vertical, 10)
                .frame(maxWidth: fullWidth ? .infinity : nil, minHeight: 44)
                .background(
                    RoundedRectangle(cornerRadius: 12, style: .continuous)
                        .fill(palette.primaryFillColor)
                )
                .contentShape(RoundedRectangle(cornerRadius: 12, style: .continuous))
        }
        .buttonStyle(.pressScale)
        .accessibilityLabel(title)
        .accessibilitySortPriority(1)
        .accessibilityIdentifier("appUpdate.recommended.updateButton")
        .resultProbe(id: "appUpdate.recommended.updateButton", label: title, isButton: true, action: onUpdate)
    }

    private func laterButton(title: String, fullWidth: Bool) -> some View {
        Button(action: onLater) {
            Text(title)
                .font(.body.weight(.semibold))
                .foregroundStyle(palette.primaryTextColor)
                .multilineTextAlignment(.center)
                .fixedSize(horizontal: !fullWidth, vertical: true)
                .padding(.horizontal, 14)
                .padding(.vertical, 10)
                .frame(maxWidth: fullWidth ? .infinity : nil, minHeight: 44)
                .contentShape(Rectangle())
        }
        .buttonStyle(.pressScale)
        .accessibilityLabel(title)
        .accessibilitySortPriority(0)
        .accessibilityIdentifier("appUpdate.recommended.laterButton")
        .resultProbe(id: "appUpdate.recommended.laterButton", label: title, isButton: true, action: onLater)
    }
}
