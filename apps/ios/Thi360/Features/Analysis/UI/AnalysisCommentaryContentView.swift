import SwiftUI

struct AnalysisCommentaryContentView: View {
    let content: AnalysisCommentaryContent
    let locale: AppLocale
    var fixedWidth: CGFloat? = nil
    var formulaEngine: any FormulaEngine = SwaTexFormulaEngine.shared

    @Environment(\.brandPalette) private var palette

    var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            if content.preliminary {
                let subtitle = AnalysisStrings.text("analysis.commentary.preliminarySubtitle", locale: locale)
                Text(subtitle)
                    .font(.caption)
                    .foregroundStyle(palette.textSecondaryColor)
                    .fixedSize(horizontal: false, vertical: true)
                    .accessibilityIdentifier("analysis.commentary.preliminarySubtitle")
                    .resultProbe(id: "analysis.commentary.preliminarySubtitle", label: subtitle)
            }

            if !content.summary.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
                AiText(
                    text: content.summary,
                    locale: locale,
                    fixedWidth: fixedWidth,
                    formulaEngine: formulaEngine
                )
                .resultProbe(id: "analysis.commentary.summary", label: content.summary)
            }

            if !content.priorities.isEmpty {
                VStack(alignment: .leading, spacing: 10) {
                    ForEach(Array(content.priorities.enumerated()), id: \.element.id) { idx, item in
                        priorityCard(item, index: idx)
                    }
                }
            }

            if !content.strengths.isEmpty {
                let heading = AnalysisStrings.text("analysis.commentary.strengthsHeading", locale: locale)
                VStack(alignment: .leading, spacing: 8) {
                    Text(heading)
                        .font(.footnote.weight(.bold))
                        .foregroundStyle(palette.textColor)
                        .accessibilityAddTraits(.isHeader)

                    ForEach(Array(content.strengths.enumerated()), id: \.element.id) { idx, item in
                        strengthCard(item, index: idx)
                    }
                }
            }

            if !content.preliminaryNotes.isEmpty {
                let heading = AnalysisStrings.text("analysis.commentary.preliminaryNotesHeading", locale: locale)
                VStack(alignment: .leading, spacing: 8) {
                    Text(heading)
                        .font(.footnote.weight(.bold))
                        .foregroundStyle(palette.textColor)
                        .accessibilityAddTraits(.isHeader)
                        .accessibilityIdentifier("analysis.commentary.preliminaryNotesHeading")
                        .resultProbe(id: "analysis.commentary.preliminaryNotesHeading", label: heading)

                    ForEach(Array(content.preliminaryNotes.enumerated()), id: \.element.id) { idx, item in
                        preliminaryNoteCard(item, index: idx)
                    }
                }
            }

            if let note = content.notEnoughData {
                VStack(alignment: .leading, spacing: 6) {
                    labeledField(
                        labelKey: "analysis.commentary.whatIsMissing",
                        value: note.whatIsMissing,
                        probeId: "analysis.commentary.whatIsMissing"
                    )
                    labeledField(
                        labelKey: "analysis.commentary.recommendedNextStep",
                        value: note.recommendedNextStep,
                        probeId: "analysis.commentary.recommendedNextStep"
                    )
                }
                .padding(12)
                .frame(maxWidth: .infinity, alignment: .leading)
                .background(
                    RoundedRectangle(cornerRadius: 10, style: .continuous)
                        .fill(palette.bgSubtleColor)
                )
            }

            if let trend = content.trend?.trimmingCharacters(in: .whitespacesAndNewlines), !trend.isEmpty {
                VStack(alignment: .leading, spacing: 4) {
                    labeledField(
                        labelKey: "analysis.commentary.trendHeading",
                        value: trend,
                        probeId: "analysis.commentary.trend"
                    )
                }
                .padding(10)
                .frame(maxWidth: .infinity, alignment: .leading)
                .background(
                    RoundedRectangle(cornerRadius: 10, style: .continuous)
                        .fill(palette.bgSubtleColor)
                )
                .accessibilityElement(children: .contain)
                .accessibilityIdentifier("analysis.commentary.trendCard")
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
    }

    private func preliminaryNoteCard(_ item: AnalysisCommentaryPreliminaryNote, index: Int) -> some View {
        let prefix = "analysis.commentary.preliminaryNote.\(index)"
        return VStack(alignment: .leading, spacing: 8) {
            if !item.targetName.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
                Text(verbatim: item.targetName)
                    .font(.footnote.weight(.bold))
                    .foregroundStyle(palette.textColor)
                    .fixedSize(horizontal: false, vertical: true)
                    .accessibilityAddTraits(.isHeader)
                    .resultProbe(id: "\(prefix).targetName", label: item.targetName)
            }

            if !item.focus.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
                AiText(
                    text: item.focus,
                    locale: locale,
                    fixedWidth: fixedWidth,
                    formulaEngine: formulaEngine
                )
                .resultProbe(id: "\(prefix).focus", label: item.focus)
            }

            labeledField(
                labelKey: "analysis.commentary.preliminary.result",
                value: item.evidence,
                probeId: "\(prefix).evidence"
            )
            labeledField(
                labelKey: "analysis.commentary.field.observation",
                value: item.observation,
                probeId: "\(prefix).observation"
            )
            labeledField(
                labelKey: "analysis.commentary.preliminary.nextAction",
                value: item.nextAction,
                probeId: "\(prefix).nextAction"
            )
        }
        .padding(12)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(
            RoundedRectangle(cornerRadius: 10, style: .continuous)
                .fill(palette.bgSubtleColor)
        )
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier(prefix)
    }

    private func priorityCard(_ item: AnalysisCommentaryPriority, index: Int) -> some View {
        let prefix = "analysis.commentary.priority.\(index)"
        return VStack(alignment: .leading, spacing: 8) {
            labeledField(labelKey: "analysis.commentary.field.focus", value: item.focus, probeId: "\(prefix).focus")
            labeledField(labelKey: "analysis.commentary.field.evidence", value: item.evidence, probeId: "\(prefix).evidence")
            labeledField(labelKey: "analysis.commentary.field.observation", value: item.observation, probeId: "\(prefix).observation")
            labeledField(labelKey: "analysis.commentary.field.whyPriority", value: item.whyPriority, probeId: "\(prefix).whyPriority")
            labeledField(labelKey: "analysis.commentary.field.nextAction", value: item.nextAction, probeId: "\(prefix).nextAction")
            labeledField(labelKey: "analysis.commentary.field.selfCheck", value: item.selfCheck, probeId: "\(prefix).selfCheck")
            if let practicePlan = item.practicePlan?.trimmingCharacters(in: .whitespacesAndNewlines), !practicePlan.isEmpty {
                labeledField(
                    labelKey: "analysis.commentary.field.practicePlan",
                    value: practicePlan,
                    probeId: "\(prefix).practicePlan"
                )
            }
        }
        .padding(12)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(
            RoundedRectangle(cornerRadius: 10, style: .continuous)
                .fill(palette.bgSubtleColor)
        )
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier(prefix)
    }

    private func strengthCard(_ item: AnalysisCommentaryStrength, index: Int) -> some View {
        let prefix = "analysis.commentary.strength.\(index)"
        return VStack(alignment: .leading, spacing: 6) {
            Text(verbatim: item.focus)
                .font(.footnote.weight(.bold))
                .foregroundStyle(palette.textColor)
                .fixedSize(horizontal: false, vertical: true)
                .resultProbe(id: "\(prefix).focus", label: item.focus)

            AiText(
                text: item.evidence,
                locale: locale,
                fixedWidth: fixedWidth,
                formulaEngine: formulaEngine
            )

            AiText(
                text: item.keepUpAction,
                locale: locale,
                fixedWidth: fixedWidth,
                formulaEngine: formulaEngine
            )
        }
        .padding(10)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(
            RoundedRectangle(cornerRadius: 10, style: .continuous)
                .fill(palette.bgSubtleColor)
        )
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier(prefix)
    }

    private func labeledField(labelKey: String, value: String, probeId: String) -> some View {
        let label = AnalysisStrings.text(labelKey, locale: locale)
        return VStack(alignment: .leading, spacing: 2) {
            Text(label)
                .font(.caption.weight(.bold))
                .foregroundStyle(palette.textSecondaryColor)
                .fixedSize(horizontal: false, vertical: true)

            AiText(
                text: value,
                locale: locale,
                fixedWidth: fixedWidth,
                formulaEngine: formulaEngine
            )
            .resultProbe(id: probeId, label: "\(label): \(value)")
        }
        .frame(maxWidth: .infinity, alignment: .leading)
    }
}
