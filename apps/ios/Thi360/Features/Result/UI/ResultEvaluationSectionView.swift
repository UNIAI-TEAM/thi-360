import SwiftUI

struct ResultEvaluationSectionView: View {
    let evaluation: AttemptEvaluation
    let locale: AppLocale

    @Environment(\.brandPalette) private var palette
    @Environment(\.statusPalette) private var statusPalette
    @Environment(\.dynamicTypeSize) private var dynamicTypeSize
    @Environment(\.shellWidth) private var shellWidth

    private var countColumns: [GridItem] {
        let count = (dynamicTypeSize.isAccessibilitySize || shellWidth == .narrow) ? 2 : 4
        return Array(repeating: GridItem(.flexible(), spacing: 8), count: count)
    }

    var body: some View {
        ResultSectionCard(
            title: ResultStrings.text("result.evaluation.title", locale: locale),
            identifier: "result.evaluation.section"
        ) {
            VStack(alignment: .leading, spacing: 14) {
                WrappingHStackLayout(horizontalSpacing: 8, verticalSpacing: 6) {
                    AnalysisLevelChipView(
                        level: evaluation.level.asLevelView,
                        includeInterval: false,
                        locale: locale,
                        probeId: "result.evaluation.level"
                    )

                    if evaluation.pendingReview > 0 {
                        let key = evaluation.pendingReview == 1
                            ? "result.evaluation.provisionalOne"
                            : "result.evaluation.provisional"
                        let provisionalText = ResultStrings.text(
                            key,
                            locale: locale,
                            replacements: ["count": String(evaluation.pendingReview)]
                        )
                        ResultStatusChip(title: provisionalText, tone: .warning, symbolName: "clock")
                            .accessibilityIdentifier("result.evaluation.provisional")
                            .resultProbe(id: "result.evaluation.provisional", label: provisionalText)
                    }
                }
                .frame(maxWidth: .infinity, alignment: .leading)

                LazyVGrid(columns: countColumns, spacing: 8) {
                    countPill(
                        id: "result.evaluation.correct",
                        label: ResultStrings.text("result.stats.correct", locale: locale),
                        value: evaluation.correct,
                        dotColor: statusPalette.successColor
                    )
                    countPill(
                        id: "result.evaluation.partial",
                        label: ResultStrings.text("result.stats.partial", locale: locale),
                        value: evaluation.partial,
                        dotColor: statusPalette.warningColor
                    )
                    countPill(
                        id: "result.evaluation.wrong",
                        label: ResultStrings.text("result.stats.wrong", locale: locale),
                        value: evaluation.wrong,
                        dotColor: palette.dangerTextColor
                    )
                    countPill(
                        id: "result.evaluation.blank",
                        label: ResultStrings.text("result.stats.blank", locale: locale),
                        value: evaluation.blank,
                        dotColor: palette.textMutedColor
                    )
                }

                if !evaluation.questionTypeStats.isEmpty {
                    VStack(alignment: .leading, spacing: 8) {
                        let heading = ResultStrings.text("result.evaluation.byQuestionType", locale: locale)
                        Text(heading)
                            .font(.subheadline.weight(.bold))
                            .foregroundStyle(palette.textColor)
                            .accessibilityAddTraits(.isHeader)
                            .resultProbe(id: "result.evaluation.questionTypes.heading", label: heading)

                        ForEach(evaluation.questionTypeStats) { row in
                            evaluationBreakdownRow(
                                id: "result.evaluation.questionType.\(row.id)",
                                title: AnalysisFormat.questionTypeTitle(row.questionType, locale: locale),
                                total: row.total,
                                correct: row.correct,
                                partial: row.partial,
                                wrong: row.wrong,
                                blank: row.blank,
                                rate: row.rate,
                                level: row.level
                            )
                        }
                    }
                }

                if !evaluation.difficultyStats.isEmpty {
                    VStack(alignment: .leading, spacing: 8) {
                        let heading = ResultStrings.text("result.evaluation.byDifficulty", locale: locale)
                        Text(heading)
                            .font(.subheadline.weight(.bold))
                            .foregroundStyle(palette.textColor)
                            .accessibilityAddTraits(.isHeader)
                            .resultProbe(id: "result.evaluation.difficulty.heading", label: heading)

                        ForEach(evaluation.difficultyStats) { row in
                            evaluationBreakdownRow(
                                id: "result.evaluation.difficulty.\(row.levelCode == "UNKNOWN_DEFAULT" ? row.id : row.levelCode)",
                                title: row.displayName(locale: locale),
                                total: row.total,
                                correct: row.correct,
                                partial: row.partial,
                                wrong: row.wrong,
                                blank: row.blank,
                                rate: row.rate,
                                level: row.level
                            )
                        }
                    }
                }
            }
        }
    }

    private func countPill(id: String, label: String, value: Int, dotColor: Color) -> some View {
        let countText = String(value)
        return HStack(spacing: 6) {
            Circle()
                .fill(dotColor)
                .frame(width: 7, height: 7)
                .accessibilityHidden(true)

            Text(label)
                .font(.caption.weight(.medium))
                .foregroundStyle(palette.textSecondaryColor)
                .lineLimit(1)

            Spacer(minLength: 4)

            Text(countText)
                .font(.subheadline.weight(.bold).monospacedDigit())
                .foregroundStyle(palette.textColor)
        }
        .padding(.horizontal, 10)
        .padding(.vertical, 8)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(
            RoundedRectangle(cornerRadius: 10, style: .continuous)
                .fill(palette.bgSubtleColor)
        )
        .overlay(
            RoundedRectangle(cornerRadius: 10, style: .continuous)
                .strokeBorder(palette.borderColor, lineWidth: 1)
        )
        .accessibilityElement(children: .combine)
        .accessibilityLabel("\(label): \(countText)")
        .accessibilityIdentifier(id)
        .resultProbe(id: id, label: "\(label): \(countText)", value: countText)
    }

    private func evaluationBreakdownRow(
        id: String,
        title: String,
        total: Int,
        correct: Int,
        partial: Int,
        wrong: Int,
        blank: Int,
        rate: Double?,
        level: AttemptEvaluationLevel
    ) -> some View {
        let rateText = AnalysisFormat.formatRoundedPercent(rate) ?? "—"
        let showsLevel = level.code != .notEnough
        let levelProbeText = showsLevel
            ? AnalysisFormat.formatLevelChipText(level.asLevelView, includeInterval: false, locale: locale)
            : "—"

        return VStack(alignment: .leading, spacing: 8) {
            WrappingHStackLayout(horizontalSpacing: 8, verticalSpacing: 6) {
                Text(title)
                    .font(.subheadline.weight(.bold))
                    .foregroundStyle(palette.textColor)
                    .fixedSize(horizontal: false, vertical: true)

                if showsLevel {
                    AnalysisLevelChipView(
                        level: level.asLevelView,
                        includeInterval: false,
                        locale: locale,
                        probeId: "\(id).level"
                    )
                }
            }
            .frame(maxWidth: .infinity, alignment: .leading)

            WrappingHStackLayout(horizontalSpacing: 14, verticalSpacing: 6) {
                metricPair(label: ResultStrings.text("result.evaluation.total", locale: locale), value: String(total))
                metricPair(label: ResultStrings.text("result.stats.correct", locale: locale), value: String(correct))
                metricPair(label: ResultStrings.text("result.stats.partial", locale: locale), value: String(partial))
                metricPair(label: ResultStrings.text("result.stats.wrong", locale: locale), value: String(wrong))
                metricPair(label: ResultStrings.text("result.stats.blank", locale: locale), value: String(blank))
                metricPair(label: ResultStrings.text("result.evaluation.rate", locale: locale), value: rateText)
            }
            .frame(maxWidth: .infinity, alignment: .leading)
        }
        .padding(12)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(
            RoundedRectangle(cornerRadius: 12, style: .continuous)
                .fill(palette.bgSubtleColor)
        )
        .overlay(
            RoundedRectangle(cornerRadius: 12, style: .continuous)
                .strokeBorder(palette.borderColor, lineWidth: 1)
        )
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier(id)
        .resultProbe(id: id, label: "\(title) · \(total) · \(rateText) · \(levelProbeText)", value: rateText)
    }

    private func metricPair(label: String, value: String) -> some View {
        VStack(alignment: .leading, spacing: 2) {
            Text(label)
                .font(.caption2)
                .foregroundStyle(palette.textMutedColor)
            Text(value)
                .font(.subheadline.weight(.semibold).monospacedDigit())
                .foregroundStyle(palette.textColor)
        }
    }
}
