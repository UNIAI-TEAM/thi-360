import SwiftUI

struct PushPrimeView: View {
    let locale: AppLocale
    let onEnable: () -> Void
    let onLater: () -> Void

    @Environment(\.brandPalette) private var palette

    var body: some View {
        let headline = PushStrings.text("push.prime.headline", locale: locale)
        let benefitPrivacy = PushStrings.text("push.prime.benefitPrivacy", locale: locale)
        let benefitSettings = PushStrings.text("push.prime.benefitSettings", locale: locale)
        let enableTitle = PushStrings.text("push.prime.enable", locale: locale)
        let laterTitle = PushStrings.text("push.prime.later", locale: locale)

        VStack(spacing: 0) {
            ScrollView {
                VStack(spacing: 20) {
                    Spacer(minLength: 32)

                    ZStack {
                        Circle()
                            .fill(palette.primaryContainerColor)
                            .frame(width: 88, height: 88)
                            .overlay(
                                Circle()
                                    .strokeBorder(palette.primaryTextColor.opacity(0.25), lineWidth: 1)
                            )

                        Image(systemName: "bell.badge.fill")
                            .font(.system(size: 36, weight: .semibold))
                            .foregroundStyle(palette.primaryTextColor)
                    }
                    .accessibilityHidden(true)

                    Text(headline)
                        .font(.title2.weight(.bold))
                        .foregroundStyle(palette.textColor)
                        .multilineTextAlignment(.center)
                        .fixedSize(horizontal: false, vertical: true)
                        .accessibilityAddTraits(.isHeader)
                        .accessibilityIdentifier("push.prime.headline")
                        .resultProbe(id: "push.prime.headline", label: headline)

                    VStack(alignment: .leading, spacing: 12) {
                        benefitRow(icon: "checkmark.shield", text: benefitPrivacy)
                        benefitRow(icon: "gearshape", text: benefitSettings)
                    }
                    .padding(16)
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .background(
                        RoundedRectangle(cornerRadius: 16, style: .continuous)
                            .fill(palette.bgSurfaceColor)
                    )
                    .overlay(
                        RoundedRectangle(cornerRadius: 16, style: .continuous)
                            .strokeBorder(palette.borderColor, lineWidth: 1)
                    )
                }
                .padding(.horizontal, 24)
                .padding(.bottom, 24)
                .frame(maxWidth: 460)
                .frame(maxWidth: .infinity)
            }

            VStack(spacing: 10) {
                Button(action: onEnable) {
                    Text(enableTitle)
                        .font(.body.weight(.semibold))
                        .foregroundStyle(palette.onPrimaryColor)
                        .frame(maxWidth: .infinity, minHeight: 48)
                        .background(
                            Capsule(style: .continuous)
                                .fill(palette.primaryFillColor)
                        )
                        .contentShape(Rectangle())
                }
                .buttonStyle(.pressScale)
                .accessibilityLabel(enableTitle)
                .accessibilityIdentifier("push.prime.enableButton")
                .resultProbe(id: "push.prime.enableButton", label: enableTitle, isButton: true, action: onEnable)

                Button(action: onLater) {
                    Text(laterTitle)
                        .font(.body.weight(.semibold))
                        .foregroundStyle(palette.primaryTextColor)
                        .frame(maxWidth: .infinity, minHeight: 48)
                        .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .accessibilityLabel(laterTitle)
                .accessibilityIdentifier("push.prime.laterButton")
                .resultProbe(id: "push.prime.laterButton", label: laterTitle, isButton: true, action: onLater)
            }
            .padding(.horizontal, 24)
            .padding(.vertical, 16)
            .frame(maxWidth: 460)
            .frame(maxWidth: .infinity)
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .background(palette.bgPageColor.ignoresSafeArea())
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier("push.prime.screen")
    }

    private func benefitRow(icon: String, text: String) -> some View {
        HStack(alignment: .top, spacing: 10) {
            Image(systemName: icon)
                .font(.body.weight(.semibold))
                .foregroundStyle(palette.primaryTextColor)
                .frame(width: 22, height: 22)
                .accessibilityHidden(true)

            Text(text)
                .font(.subheadline)
                .foregroundStyle(palette.textColor)
                .fixedSize(horizontal: false, vertical: true)
                .frame(maxWidth: .infinity, alignment: .leading)
        }
    }
}
