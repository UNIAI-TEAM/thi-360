import SwiftUI

struct AnalysisStatsSectionView: View {
    let model: PracticeAnalysisModel
    let locale: AppLocale
    let onSelectSubject: (String) -> Void
    let onOpenReviewItem: (_ attemptId: String, _ itemId: String) -> Void

    @Environment(\.brandPalette) private var palette

    var body: some View {
        let heading = AnalysisStrings.text("analysis.section.stats", locale: locale)

        VStack(alignment: .leading, spacing: 18) {
            if !model.isWholeExamScope, !model.questionTypeStats.isEmpty {
                questionTypeStatsSection
            }

            if !model.isWholeExamScope, !model.difficultyStats.isEmpty {
                difficultyStatsSection
            }

            VStack(alignment: .leading, spacing: 12) {
                sectionHeading(heading, probeId: "analysis.stats.heading")

                if model.isWholeExamScope {
                    subjectStatsContent
                } else {
                    topicStatsContent
                }
            }
            .accessibilityElement(children: .contain)
            .accessibilityIdentifier("analysis.stats.section")
        }
    }

    private func sectionHeading(_ title: String, probeId: String) -> some View {
        HStack(alignment: .firstTextBaseline, spacing: 8) {
            Rectangle()
                .fill(palette.primaryFillColor)
                .frame(width: 4, height: 18)
                .clipShape(Capsule())
                .accessibilityHidden(true)

            Text(title)
                .font(.headline.weight(.bold))
                .foregroundStyle(palette.textColor)
                .accessibilityAddTraits(.isHeader)
                .resultProbe(id: probeId, label: title)
        }
    }

    private var questionTypeStatsSection: some View {
        let heading = AnalysisStrings.text("analysis.section.questionTypes", locale: locale)

        return VStack(alignment: .leading, spacing: 12) {
            sectionHeading(heading, probeId: "analysis.questionTypes.heading")

            VStack(alignment: .leading, spacing: 10) {
                ForEach(model.questionTypeStats) { row in
                    questionTypeStatCard(row)
                }
            }
        }
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier("analysis.questionTypes.section")
    }

    private func questionTypeStatCard(_ row: AnalysisQuestionTypeStat) -> some View {
        let name = AnalysisFormat.questionTypeTitle(row.questionType, locale: locale)
        let rateText = AnalysisFormat.formatRoundedPercent(row.rate) ?? "—"
        let needMoreText: String? = row.missingQuestions > 0
            ? AnalysisStrings.text(
                "analysis.questionType.needMore",
                locale: locale,
                replacements: ["count": String(row.missingQuestions)]
            )
            : nil

        return VStack(alignment: .leading, spacing: 10) {
            WrappingHStackLayout(horizontalSpacing: 8, verticalSpacing: 6) {
                Text(name)
                    .font(.subheadline.weight(.bold))
                    .foregroundStyle(palette.textColor)
                    .fixedSize(horizontal: false, vertical: true)

                if row.level.code != .notEnough {
                    AnalysisLevelChipView(
                        level: row.level,
                        includeInterval: true,
                        locale: locale,
                        probeId: "analysis.questionType.\(row.questionType).level"
                    )
                }

                if let label = row.label {
                    AnalysisLabelBadge(code: label.code, locale: locale)
                } else if row.level.code == .notEnough {
                    AnalysisLabelBadge(code: .notEnough, locale: locale)
                }
            }
            .frame(maxWidth: .infinity, alignment: .leading)

            WrappingHStackLayout(horizontalSpacing: 14, verticalSpacing: 6) {
                statPair(
                    label: AnalysisStrings.text("analysis.stats.sample", locale: locale),
                    value: String(row.sampleQuestions)
                )
                statPair(
                    label: AnalysisStrings.text("analysis.stats.correct", locale: locale),
                    value: String(row.correct)
                )
                statPair(
                    label: AnalysisStrings.text("analysis.stats.partial", locale: locale),
                    value: String(row.partial)
                )
                statPair(
                    label: AnalysisStrings.text("analysis.stats.wrong", locale: locale),
                    value: String(row.wrong)
                )
                statPair(
                    label: AnalysisStrings.text("analysis.stats.rate", locale: locale),
                    value: rateText
                )
            }
            .frame(maxWidth: .infinity, alignment: .leading)

            if let needMoreText {
                Text(needMoreText)
                    .font(.caption)
                    .foregroundStyle(palette.textMutedColor)
                    .fixedSize(horizontal: false, vertical: true)
                    .resultProbe(id: "analysis.questionType.\(row.questionType).needMore", label: needMoreText)
            }
        }
        .padding(14)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(
            RoundedRectangle(cornerRadius: 14, style: .continuous)
                .fill(palette.bgSurfaceColor)
        )
        .overlay(
            RoundedRectangle(cornerRadius: 14, style: .continuous)
                .strokeBorder(palette.borderColor, lineWidth: 1)
        )
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier("analysis.questionType.\(row.questionType)")
        .resultProbe(
            id: "analysis.questionType.\(row.questionType)",
            label: [name, rateText, needMoreText].compactMap { $0 }.joined(separator: " · "),
            value: rateText
        )
    }

    private var difficultyStatsSection: some View {
        let heading = AnalysisStrings.text("analysis.section.difficulty", locale: locale)

        return VStack(alignment: .leading, spacing: 12) {
            sectionHeading(heading, probeId: "analysis.difficulty.heading")

            VStack(alignment: .leading, spacing: 10) {
                ForEach(model.difficultyStats) { row in
                    difficultyStatCard(row)
                }
            }
        }
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier("analysis.difficulty.section")
    }

    private func difficultyStatCard(_ row: AnalysisDifficultyStat) -> some View {
        let name = row.displayName(locale: locale)
        let rateText = AnalysisFormat.formatRoundedPercent(row.rate) ?? "—"
        let showsLevel = row.level.code != .notEnough

        return VStack(alignment: .leading, spacing: 10) {
            WrappingHStackLayout(horizontalSpacing: 8, verticalSpacing: 6) {
                Text(name)
                    .font(.subheadline.weight(.bold))
                    .foregroundStyle(palette.textColor)
                    .fixedSize(horizontal: false, vertical: true)

                if showsLevel {
                    AnalysisLevelChipView(
                        level: row.level,
                        includeInterval: true,
                        locale: locale,
                        probeId: "analysis.difficulty.\(row.levelCode).level"
                    )
                }
            }
            .frame(maxWidth: .infinity, alignment: .leading)

            WrappingHStackLayout(horizontalSpacing: 14, verticalSpacing: 6) {
                statPair(
                    label: AnalysisStrings.text("analysis.stats.sample", locale: locale),
                    value: String(row.sampleQuestions)
                )
                statPair(
                    label: AnalysisStrings.text("analysis.stats.correct", locale: locale),
                    value: String(row.correct)
                )
                statPair(
                    label: AnalysisStrings.text("analysis.stats.rate", locale: locale),
                    value: rateText
                )
            }
            .frame(maxWidth: .infinity, alignment: .leading)
        }
        .padding(14)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(
            RoundedRectangle(cornerRadius: 14, style: .continuous)
                .fill(palette.bgSurfaceColor)
        )
        .overlay(
            RoundedRectangle(cornerRadius: 14, style: .continuous)
                .strokeBorder(palette.borderColor, lineWidth: 1)
        )
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier("analysis.difficulty.\(row.levelCode)")
        .resultProbe(
            id: "analysis.difficulty.\(row.levelCode)",
            label: "\(name) · \(row.sampleQuestions) · \(rateText)",
            value: rateText
        )
    }

    private var subjectStatsContent: some View {
        VStack(alignment: .leading, spacing: 10) {
            ForEach(model.subjectStats) { row in
                subjectStatCard(row)
            }

            if !model.fullExamScores.isEmpty {
                let footnote = AnalysisStrings.text(
                    "analysis.stats.fullAttemptFootnote",
                    locale: locale,
                    replacements: ["count": String(model.fullExamScores.count)]
                )
                Text(footnote)
                    .font(.caption)
                    .foregroundStyle(palette.textMutedColor)
                    .fixedSize(horizontal: false, vertical: true)
                    .resultProbe(id: "analysis.stats.fullAttemptFootnote", label: footnote)
            }
        }
    }

    private func subjectStatCard(_ row: AnalysisSubjectRow) -> some View {
        let name = row.displayName(locale: locale)
        let accuracyText = AnalysisFormat.formatPercent(row.accuracyRate, locale: locale)
        let missingSummary = AnalysisFormat.missingSummary(for: row.label, locale: locale)

        return VStack(alignment: .leading, spacing: 10) {
            WrappingHStackLayout(horizontalSpacing: 8, verticalSpacing: 6) {
                Text(name)
                    .font(.subheadline.weight(.bold))
                    .foregroundStyle(palette.textColor)
                    .fixedSize(horizontal: false, vertical: true)

                if row.practiceStatus != .practiced {
                    Text(AnalysisFormat.practiceStatusTitle(row.practiceStatus, locale: locale))
                        .font(.caption2.weight(.semibold))
                        .foregroundStyle(palette.textMutedColor)
                        .padding(.horizontal, 8)
                        .padding(.vertical, 3)
                        .background(Capsule().fill(palette.bgSubtleColor))
                }

                AnalysisLabelBadge(code: row.label.code, locale: locale)

                if let rowLevel = row.level, row.attemptCount > 0 {
                    AnalysisLevelChipView(
                        level: rowLevel,
                        includeInterval: true,
                        locale: locale,
                        probeId: "analysis.stats.subject.\(row.subjectCode).level"
                    )
                }
            }
            .frame(maxWidth: .infinity, alignment: .leading)

            WrappingHStackLayout(horizontalSpacing: 14, verticalSpacing: 6) {
                statPair(
                    label: AnalysisStrings.text("analysis.stats.attempts", locale: locale),
                    value: String(row.attemptCount)
                )
                statPair(
                    label: AnalysisStrings.text("analysis.stats.answered", locale: locale),
                    value: String(row.answeredCount)
                )
                statPair(
                    label: AnalysisStrings.text("analysis.stats.blank", locale: locale),
                    value: String(row.blankCount)
                )
                statPair(
                    label: AnalysisStrings.text("analysis.stats.partial", locale: locale),
                    value: String(row.partialCount)
                )
                statPair(
                    label: AnalysisStrings.text("analysis.stats.accuracy", locale: locale),
                    value: accuracyText
                )
            }
            .frame(maxWidth: .infinity, alignment: .leading)

            if let missingSummary {
                AnalysisMissingSummaryView(
                    summary: missingSummary,
                    locale: locale,
                    probePrefix: "analysis.stats.subject.\(row.subjectCode).missing"
                )
            }

            if let plan = row.practicePlan, plan.kind == .practice {
                AnalysisPracticePlanRow(
                    plan: plan,
                    locale: locale,
                    probeId: "analysis.stats.subject.\(row.subjectCode).practicePlan"
                )
            }

            if row.attemptCount > 0 {
                let openLabel = AnalysisStrings.text(
                    "analysis.focus.viewSubjectAnalysis",
                    locale: locale,
                    replacements: ["subject": name]
                )
                Button {
                    onSelectSubject(row.subjectItemId)
                } label: {
                    HStack(spacing: 4) {
                        Text(openLabel)
                            .font(.caption.weight(.semibold))
                        Image(systemName: "arrow.right")
                            .font(.caption2.weight(.semibold))
                            .accessibilityHidden(true)
                    }
                    .foregroundStyle(palette.primaryTextColor)
                    .frame(minHeight: 44, alignment: .leading)
                    .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .accessibilityIdentifier("analysis.stats.openSubject.\(row.subjectItemId)")
            }
        }
        .padding(14)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(
            RoundedRectangle(cornerRadius: 14, style: .continuous)
                .fill(palette.bgSurfaceColor)
        )
        .overlay(
            RoundedRectangle(cornerRadius: 14, style: .continuous)
                .strokeBorder(palette.borderColor, lineWidth: 1)
        )
        .resultProbe(
            id: "analysis.stats.subject.\(row.subjectCode)",
            label: "\(name) · \(accuracyText) · \(AnalysisFormat.labelTitle(row.label.code, locale: locale))"
        )
    }

    private var topicStatsContent: some View {
        VStack(alignment: .leading, spacing: 10) {
            if model.topicStats.isEmpty {
                let emptyText = AnalysisStrings.text("analysis.stats.noTopics", locale: locale)
                Text(emptyText)
                    .font(.subheadline)
                    .foregroundStyle(palette.textMutedColor)
                    .padding(14)
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .background(
                        RoundedRectangle(cornerRadius: 14, style: .continuous)
                            .fill(palette.bgSurfaceColor)
                    )
                    .overlay(
                        RoundedRectangle(cornerRadius: 14, style: .continuous)
                            .strokeBorder(palette.borderColor, lineWidth: 1)
                    )
            } else {
                ForEach(model.topicStats) { topic in
                    topicStatCard(topic)
                }
            }
        }
    }

    private func topicStatCard(_ topic: AnalysisTopicRow) -> some View {
        let name = topic.displayName(locale: locale)
        let accuracyText = AnalysisFormat.formatPercent(topic.accuracyRate, locale: locale)
        let missingSummary = AnalysisFormat.missingSummary(for: topic.label, locale: locale)

        return VStack(alignment: .leading, spacing: 10) {
            WrappingHStackLayout(horizontalSpacing: 8, verticalSpacing: 6) {
                VStack(alignment: .leading, spacing: 2) {
                    Text(name)
                        .font(.subheadline.weight(.bold))
                        .foregroundStyle(palette.textColor)
                        .fixedSize(horizontal: false, vertical: true)

                    if let chapter = topic.chapterDisplayName(locale: locale) {
                        Text(chapter)
                            .font(.caption)
                            .foregroundStyle(palette.textMutedColor)
                    }
                }

                AnalysisLabelBadge(code: topic.label.code, locale: locale)

                if let topicLevel = topic.level {
                    AnalysisLevelChipView(
                        level: topicLevel,
                        includeInterval: true,
                        locale: locale,
                        probeId: "analysis.stats.topic.\(topic.topicCode).level"
                    )
                }
            }
            .frame(maxWidth: .infinity, alignment: .leading)

            WrappingHStackLayout(horizontalSpacing: 14, verticalSpacing: 6) {
                statPair(
                    label: AnalysisStrings.text("analysis.stats.sample", locale: locale),
                    value: "\(topic.sampleQuestionCount)"
                )
                statPair(
                    label: AnalysisStrings.text("analysis.stats.correct", locale: locale),
                    value: String(topic.correctCount)
                )
                statPair(
                    label: AnalysisStrings.text("analysis.stats.partial", locale: locale),
                    value: String(topic.partialCount)
                )
                statPair(
                    label: AnalysisStrings.text("analysis.stats.blank", locale: locale),
                    value: String(topic.blankCount)
                )
                statPair(
                    label: AnalysisStrings.text("analysis.stats.accuracy", locale: locale),
                    value: accuracyText
                )
            }
            .frame(maxWidth: .infinity, alignment: .leading)

            if let missingSummary {
                AnalysisMissingSummaryView(
                    summary: missingSummary,
                    locale: locale,
                    probePrefix: "analysis.stats.topic.\(topic.topicCode).missing"
                )
            }

            if let plan = topic.practicePlan, plan.kind == .practice {
                AnalysisPracticePlanRow(
                    plan: plan,
                    locale: locale,
                    probeId: "analysis.stats.topic.\(topic.topicCode).practicePlan"
                )
            }

            if let firstBasis = topic.basisItems.first {
                let basisLabel = AnalysisStrings.text("analysis.focus.viewRelatedQuestions", locale: locale)
                Button {
                    onOpenReviewItem(firstBasis.attemptId, firstBasis.itemId)
                } label: {
                    HStack(spacing: 4) {
                        Text(basisLabel)
                            .font(.caption.weight(.semibold))
                        Image(systemName: "arrow.right")
                            .font(.caption2.weight(.semibold))
                            .accessibilityHidden(true)
                    }
                    .foregroundStyle(palette.primaryTextColor)
                    .frame(minHeight: 44, alignment: .leading)
                    .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .accessibilityIdentifier("analysis.stats.topicBasis.\(topic.topicItemId)")
            }
        }
        .padding(14)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(
            RoundedRectangle(cornerRadius: 14, style: .continuous)
                .fill(palette.bgSurfaceColor)
        )
        .overlay(
            RoundedRectangle(cornerRadius: 14, style: .continuous)
                .strokeBorder(palette.borderColor, lineWidth: 1)
        )
        .resultProbe(
            id: "analysis.stats.topic.\(topic.topicCode)",
            label: "\(name) · \(accuracyText) · \(AnalysisFormat.labelTitle(topic.label.code, locale: locale))"
        )
    }

    private func statPair(label: String, value: String) -> some View {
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
