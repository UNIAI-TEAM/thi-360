import SwiftUI

struct UpdateRequiredView: View {
    let locale: AppLocale
    let onUpdate: () -> Void
    let onResumeUnfinishedExam: () -> Void

    @Environment(\.brandPalette) private var palette

    var body: some View {
        let title = AppUpdateStrings.text("appUpdate.required.title", locale: locale)
        let updateTitle = AppUpdateStrings.text("appUpdate.action.update", locale: locale)
        let resumeTitle = AppUpdateStrings.text("appUpdate.required.resumeButton", locale: locale)

        VStack(spacing: 16) {
            Text(title)
                .accessibilityAddTraits(.isHeader)
                .accessibilityIdentifier("appUpdate.required.title")
                .resultProbe(id: "appUpdate.required.title", label: title)
            Button(updateTitle, action: onUpdate)
                .accessibilityIdentifier("appUpdate.required.updateButton")
                .resultProbe(id: "appUpdate.required.updateButton", label: updateTitle, isButton: true, action: onUpdate)
            Button(resumeTitle, action: onResumeUnfinishedExam)
                .accessibilityIdentifier("appUpdate.required.resumeButton")
                .resultProbe(id: "appUpdate.required.resumeButton", label: resumeTitle, isButton: true, action: onResumeUnfinishedExam)
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .background(palette.bgSurfaceColor.ignoresSafeArea())
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier("appUpdate.required.screen")
    }
}
