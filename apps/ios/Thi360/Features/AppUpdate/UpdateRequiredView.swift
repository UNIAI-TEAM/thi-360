import SwiftUI

struct UpdateRequiredView: View {
    let locale: AppLocale
    let onUpdate: () -> Void
    let onResumeUnfinishedExam: () -> Void
    var isResumeDisabled: Bool = false

    @Environment(\.brandPalette) private var palette
    @Environment(\.horizontalSizeClass) private var horizontalSizeClass

    var body: some View {
        let title = AppUpdateStrings.text("appUpdate.required.title", locale: locale)
        let description = AppUpdateStrings.text("appUpdate.required.description", locale: locale)
        let updateTitle = AppUpdateStrings.text("appUpdate.action.update", locale: locale)
        let resumeTitle = AppUpdateStrings.text("appUpdate.required.resumeButton", locale: locale)

        GeometryReader { proxy in
            ScrollView {
                VStack(spacing: 0) {
                    Spacer(minLength: 28)

                    VStack(spacing: 14) {
                        BrandMark(markSize: 40, locale: locale)
                            .padding(.bottom, 8)
                            .accessibilityHidden(true)

                        Text(title)
                            .font(.title2.weight(.bold))
                            .foregroundStyle(palette.textColor)
                            .multilineTextAlignment(.center)
                            .fixedSize(horizontal: false, vertical: true)
                            .accessibilityAddTraits(.isHeader)
                            .accessibilitySortPriority(3)
                            .accessibilityIdentifier("appUpdate.required.title")
                            .resultProbe(id: "appUpdate.required.title", label: title)

                        Text(description)
                            .font(.body)
                            .foregroundStyle(palette.textSecondaryColor)
                            .multilineTextAlignment(.center)
                            .fixedSize(horizontal: false, vertical: true)
                            .accessibilitySortPriority(2)
                            .accessibilityIdentifier("appUpdate.required.description")
                            .resultProbe(id: "appUpdate.required.description", label: description)
                    }

                    Spacer(minLength: 28)

                    VStack(spacing: 10) {
                        Button(action: onUpdate) {
                            Text(updateTitle)
                                .font(.body.weight(.semibold))
                                .foregroundStyle(palette.onPrimaryColor)
                                .multilineTextAlignment(.center)
                                .fixedSize(horizontal: false, vertical: true)
                                .padding(.horizontal, 20)
                                .padding(.vertical, 12)
                                .frame(maxWidth: .infinity, minHeight: 50)
                                .background(
                                    RoundedRectangle(cornerRadius: 14, style: .continuous)
                                        .fill(palette.primaryFillColor)
                                )
                                .contentShape(RoundedRectangle(cornerRadius: 14, style: .continuous))
                        }
                        .buttonStyle(.pressScale)
                        .accessibilityLabel(updateTitle)
                        .accessibilitySortPriority(1)
                        .accessibilityIdentifier("appUpdate.required.updateButton")
                        .resultProbe(
                            id: "appUpdate.required.updateButton",
                            label: updateTitle,
                            isButton: true,
                            action: onUpdate
                        )

                        Button(action: onResumeUnfinishedExam) {
                            Text(resumeTitle)
                                .font(.body.weight(.semibold))
                                .foregroundStyle(palette.primaryTextColor)
                                .multilineTextAlignment(.center)
                                .fixedSize(horizontal: false, vertical: true)
                                .padding(.horizontal, 16)
                                .padding(.vertical, 12)
                                .frame(maxWidth: .infinity, minHeight: 48)
                                .contentShape(Rectangle())
                        }
                        .buttonStyle(.pressScale)
                        .disabled(isResumeDisabled)
                        .accessibilityLabel(resumeTitle)
                        .accessibilitySortPriority(0)
                        .accessibilityIdentifier("appUpdate.required.resumeButton")
                        .resultProbe(
                            id: "appUpdate.required.resumeButton",
                            label: resumeTitle,
                            isButton: true,
                            action: onResumeUnfinishedExam
                        )
                    }
                    .padding(.bottom, 16)
                }
                .padding(.horizontal, 24)
                .frame(maxWidth: 440)
                .frame(maxWidth: .infinity, minHeight: proxy.size.height)
            }
            .scrollBounceBehavior(.basedOnSize)
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .background(palette.bgSurfaceColor.ignoresSafeArea())
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier("appUpdate.required.screen")
        .onAppear {
            Thi360AppDelegate.refreshSupportedOrientations(for: horizontalSizeClass)
        }
        .onChange(of: horizontalSizeClass) { _, newValue in
            Thi360AppDelegate.refreshSupportedOrientations(for: newValue)
        }
    }
}
