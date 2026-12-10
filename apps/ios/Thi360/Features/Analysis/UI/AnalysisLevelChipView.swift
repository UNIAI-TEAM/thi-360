import SwiftUI

struct AnalysisLevelChipView: View {
    let level: AnalysisLevelView
    let includeInterval: Bool
    let locale: AppLocale
    var probeId: String? = nil

    @Environment(\.brandPalette) private var palette

    var body: some View {
        let text = AnalysisFormat.formatLevelChipText(
            level,
            includeInterval: includeInterval,
            locale: locale
        )
        Text(text)
            .font(.caption.weight(.medium).monospacedDigit())
            .foregroundStyle(palette.textSecondaryColor)
            .padding(.horizontal, 10)
            .padding(.vertical, 4)
            .background(Capsule().fill(palette.bgSubtleColor))
            .overlay(Capsule().strokeBorder(palette.borderColor, lineWidth: 1))
            .fixedSize(horizontal: false, vertical: true)
            .modifier(OptionalProbeModifier(probeId: probeId, label: text, value: "neutral:\(level.code.rawValue)"))
    }
}

struct AnalysisPracticePlanRow: View {
    let plan: AnalysisPracticePlan
    let locale: AppLocale
    var probeId: String? = nil

    @Environment(\.brandPalette) private var palette

    var body: some View {
        if let formatted = AnalysisFormat.formatPracticePlan(plan, locale: locale) {
            let label = AnalysisStrings.text("analysis.practicePlan.label", locale: locale)
            let fullLine = "\(label): \(formatted)"
            HStack(alignment: .firstTextBaseline, spacing: 4) {
                Text("\(label):")
                    .font(.caption.weight(.semibold))
                    .foregroundStyle(palette.textColor)
                Text(formatted)
                    .font(.caption.monospacedDigit())
                    .foregroundStyle(palette.textSecondaryColor)
            }
            .fixedSize(horizontal: false, vertical: true)
            .frame(maxWidth: .infinity, alignment: .leading)
            .modifier(OptionalProbeModifier(probeId: probeId, label: fullLine, value: plan.kind.rawValue))
        }
    }
}

struct AnalysisMissingSummaryView: View {
    let summary: AnalysisMissingSummary
    let locale: AppLocale
    var probePrefix: String? = nil

    @Environment(\.brandPalette) private var palette

    var body: some View {
        let haveLabel = AnalysisStrings.text("analysis.missing.haveLabel", locale: locale)
        let needLabel = AnalysisStrings.text("analysis.missing.needLabel", locale: locale)

        VStack(alignment: .leading, spacing: 3) {
            (
                Text("\(haveLabel): ")
                    .font(.caption.weight(.semibold))
                    .foregroundStyle(palette.textSecondaryColor)
                + Text(summary.haveText)
                    .font(.caption.monospacedDigit())
                    .foregroundStyle(palette.textSecondaryColor)
            )
            .fixedSize(horizontal: false, vertical: true)
            .modifier(OptionalProbeModifier(
                probeId: probePrefix.map { "\($0).have" },
                label: summary.haveText,
                value: nil
            ))

            if let needText = summary.needText {
                (
                    Text("\(needLabel): ")
                        .font(.caption.weight(.semibold))
                        .foregroundStyle(palette.textColor)
                    + Text(needText)
                        .font(.caption.monospacedDigit())
                        .foregroundStyle(palette.textSecondaryColor)
                )
                .fixedSize(horizontal: false, vertical: true)
                .modifier(OptionalProbeModifier(
                    probeId: probePrefix.map { "\($0).need" },
                    label: needText,
                    value: nil
                ))
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
    }
}

private struct OptionalProbeModifier: ViewModifier {
    let probeId: String?
    let label: String
    let value: String?

    func body(content: Content) -> some View {
        if let probeId {
            content
                .accessibilityIdentifier(probeId)
                .resultProbe(id: probeId, label: label, value: value)
        } else {
            content
        }
    }
}
