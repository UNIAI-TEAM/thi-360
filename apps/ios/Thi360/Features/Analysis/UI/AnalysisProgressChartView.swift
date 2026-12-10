import Charts
import SwiftUI

struct AnalysisProgressChartView: View {
    let points: [AnalysisProgressPoint]
    let isWholeExamScope: Bool
    let topicStats: [AnalysisTopicRow]
    let selectedTopicId: String?
    var stability: AnalysisStability? = nil
    var trend: AnalysisTrend? = nil
    let locale: AppLocale
    let onSelectTopic: (String?) -> Void

    @Environment(\.brandPalette) private var palette
    @Environment(\.statusPalette) private var statusPalette

    private struct IndexedPlotPoint: Identifiable {
        let index: Int
        let point: AnalysisProgressPoint
        let percentValue: Double
        let hasMilestone: Bool

        var id: String { point.attemptId }
    }

    private var indexedPlottablePoints: [IndexedPlotPoint] {
        points.enumerated().compactMap { index, point in
            guard point.isPlottable, let rate = point.accuracyRate else { return nil }
            let active = point.activeMilestones(selectedTopicId: selectedTopicId)
            return IndexedPlotPoint(
                index: index,
                point: point,
                percentValue: rate * 100.0,
                hasMilestone: !active.isEmpty
            )
        }
    }

    private var milestoneEntries: [(dateText: String, milestones: [AnalysisMilestone])] {
        points.compactMap { point in
            let active = point.activeMilestones(selectedTopicId: selectedTopicId)
            guard !active.isEmpty else { return nil }
            return (AnalysisFormat.formatShortDate(point.finishedAt), active)
        }
    }

    private var unplottedPoints: [AnalysisProgressPoint] {
        points.filter { !$0.isPlottable }
    }

    var body: some View {
        let heading = AnalysisStrings.text("analysis.section.progress", locale: locale)
        let subtitle = AnalysisStrings.text("analysis.progress.chartSubtitle", locale: locale)

        VStack(alignment: .leading, spacing: 12) {
            HStack(alignment: .firstTextBaseline, spacing: 8) {
                Rectangle()
                    .fill(palette.primaryFillColor)
                    .frame(width: 4, height: 18)
                    .clipShape(Capsule())
                    .accessibilityHidden(true)

                Text(heading)
                    .font(.headline.weight(.bold))
                    .foregroundStyle(palette.textColor)
                    .accessibilityAddTraits(.isHeader)
                    .resultProbe(id: "analysis.progress.heading", label: heading)
            }

            if stability != nil || trend != nil {
                stabilityAndTrendCard
            }

            if !isWholeExamScope && !topicStats.isEmpty {
                topicMilestonePicker
            }

            VStack(alignment: .leading, spacing: 12) {
                Text(subtitle)
                    .font(.caption.weight(.semibold))
                    .foregroundStyle(palette.textMutedColor)

                if indexedPlottablePoints.isEmpty {
                    let emptyText = AnalysisStrings.text("analysis.progress.noPlottablePoints", locale: locale)
                    Text(emptyText)
                        .font(.subheadline)
                        .foregroundStyle(palette.textMutedColor)
                        .padding(.vertical, 12)
                        .resultProbe(id: "analysis.progress.emptyChart", label: emptyText)
                } else {
                    chartCanvas
                }

                if !milestoneEntries.isEmpty {
                    milestoneList
                }

                if !unplottedPoints.isEmpty {
                    ForEach(unplottedPoints) { point in
                        let note = AnalysisStrings.text(
                            "analysis.progress.noAnsweredFootnote",
                            locale: locale,
                            replacements: ["date": AnalysisFormat.formatShortDate(point.finishedAt)]
                        )
                        Text(note)
                            .font(.caption)
                            .foregroundStyle(palette.textMutedColor)
                            .fixedSize(horizontal: false, vertical: true)
                            .resultProbe(id: "analysis.progress.unplotted.\(point.attemptId)", label: note)
                    }
                }

                if !points.isEmpty {
                    Divider()
                        .overlay(palette.borderColor)

                    attemptRowsTable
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
        }
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier("analysis.progress.section")
    }

    private var stabilityAndTrendCard: some View {
        VStack(alignment: .leading, spacing: 6) {
            if let stability {
                let line = AnalysisFormat.formatStabilityLine(stability, locale: locale)
                Text(line)
                    .font(.footnote.weight(.medium).monospacedDigit())
                    .foregroundStyle(palette.textColor)
                    .fixedSize(horizontal: false, vertical: true)
                    .accessibilityIdentifier("analysis.progress.stability")
                    .resultProbe(id: "analysis.progress.stability", label: line, value: stability.code.rawValue)
            }
            if let trend {
                let line = AnalysisFormat.formatTrendLine(trend, locale: locale)
                Text(line)
                    .font(.footnote.weight(.medium).monospacedDigit())
                    .foregroundStyle(palette.textColor)
                    .fixedSize(horizontal: false, vertical: true)
                    .accessibilityIdentifier("analysis.progress.trend")
                    .resultProbe(id: "analysis.progress.trend", label: line, value: trend.code.rawValue)
            }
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
        .accessibilityIdentifier("analysis.progress.stabilityTrendCard")
    }

    private var topicMilestonePicker: some View {
        let allLabel = AnalysisStrings.text("analysis.progress.milestoneBySubject", locale: locale)
        return WrappingHStackLayout(horizontalSpacing: 8, verticalSpacing: 6) {
            milestoneChip(
                title: allLabel,
                isSelected: selectedTopicId == nil,
                id: "analysis.progress.topicFilter.subject",
                action: { onSelectTopic(nil) }
            )

            ForEach(topicStats) { topic in
                milestoneChip(
                    title: topic.displayName(locale: locale),
                    isSelected: selectedTopicId == topic.topicItemId,
                    id: "analysis.progress.topicFilter.\(topic.topicItemId)",
                    action: { onSelectTopic(topic.topicItemId) }
                )
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
    }

    private func milestoneChip(
        title: String,
        isSelected: Bool,
        id: String,
        action: @escaping () -> Void
    ) -> some View {
        Button(action: action) {
            Text(title)
                .font(.caption.weight(.semibold))
                .foregroundStyle(isSelected ? palette.onPrimaryColor : palette.textSecondaryColor)
                .padding(.horizontal, 12)
                .frame(minHeight: 36)
                .background(
                    Capsule().fill(isSelected ? palette.primaryFillColor : palette.bgSurfaceColor)
                )
                .overlay(
                    Capsule().strokeBorder(isSelected ? palette.primaryFillColor : palette.borderColor, lineWidth: 1)
                )
        }
        .buttonStyle(.pressScale)
        .accessibilityIdentifier(id)
        .resultProbe(id: id, label: title, isButton: true, isEnabled: true, isSelected: isSelected, action: action)
    }

    private var xAxisIndices: [Int] {
        guard !points.isEmpty else { return [] }
        if points.count <= 6 {
            return Array(0..<points.count)
        }
        let step = max(1, Int(ceil(Double(points.count - 1) / 5.0)))
        var indices = Array(stride(from: 0, to: points.count, by: step))
        if indices.last != points.count - 1 {
            indices.append(points.count - 1)
        }
        return indices
    }

    private var chartCanvas: some View {
        let domainLower: Double = points.count <= 1 ? -0.5 : -0.45
        let domainUpper: Double = points.count <= 1 ? 0.5 : Double(points.count - 1) + 0.45
        return Chart {
            ForEach(indexedPlottablePoints.filter(\.hasMilestone)) { item in
                RuleMark(x: .value("Attempt", item.index))
                    .foregroundStyle(statusPalette.warningColor.opacity(0.45))
                    .lineStyle(StrokeStyle(lineWidth: 1, dash: [4, 3]))
            }

            ForEach(indexedPlottablePoints) { item in
                LineMark(
                    x: .value("Attempt", item.index),
                    y: .value("Accuracy", item.percentValue)
                )
                .foregroundStyle(palette.primaryFillColor)
                .lineStyle(StrokeStyle(lineWidth: 2.5, lineCap: .round, lineJoin: .round))

                PointMark(
                    x: .value("Attempt", item.index),
                    y: .value("Accuracy", item.percentValue)
                )
                .foregroundStyle(item.hasMilestone ? statusPalette.warningColor : palette.primaryFillColor)
                .symbolSize(item.hasMilestone ? 90 : 50)
            }
        }
        .chartYScale(domain: 0...100)
        .chartXScale(domain: domainLower...domainUpper)
        .chartYAxis {
            AxisMarks(position: .leading, values: [0, 25, 50, 75, 100]) { value in
                AxisGridLine(stroke: StrokeStyle(lineWidth: 0.75, dash: [3, 3]))
                    .foregroundStyle(palette.borderColor)
                AxisValueLabel {
                    if let intVal = value.as(Int.self) {
                        Text("\(intVal)%")
                            .font(.caption2.monospacedDigit())
                            .foregroundStyle(palette.textMutedColor)
                    }
                }
            }
        }
        .chartXAxis {
            AxisMarks(values: xAxisIndices) { value in
                AxisValueLabel(centered: false, anchor: .top) {
                    if let idx = value.as(Int.self), idx >= 0, idx < points.count {
                        Text(AnalysisFormat.formatShortDate(points[idx].finishedAt))
                            .font(.caption2.monospacedDigit())
                            .foregroundStyle(palette.textMutedColor)
                            .fixedSize()
                    }
                }
            }
        }
        .frame(height: 190)
        .padding(.trailing, 10)
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(chartAccessibilitySummary)
        .accessibilityIdentifier("analysis.progress.chart")
        .resultProbe(
            id: "analysis.progress.chart",
            label: chartAccessibilitySummary,
            value: "\(indexedPlottablePoints.count)/\(points.count)"
        )
    }

    private var chartAccessibilitySummary: String {
        let plottedDesc = indexedPlottablePoints.map { item in
            "\(AnalysisFormat.formatShortDate(item.point.finishedAt)): \(AnalysisFormat.formatPercent(item.point.accuracyRate, locale: locale))"
        }.joined(separator: ", ")
        return AnalysisStrings.text(
            "analysis.progress.chartAccessibility",
            locale: locale,
            replacements: [
                "count": String(indexedPlottablePoints.count),
                "details": plottedDesc
            ]
        )
    }

    private var milestoneList: some View {
        VStack(alignment: .leading, spacing: 6) {
            ForEach(Array(milestoneEntries.enumerated()), id: \.offset) { idx, entry in
                let detail = entry.milestones.map { milestone in
                    let target = milestone.targetDisplayName(locale: locale)
                    let fromText = AnalysisFormat.labelTitle(milestone.fromLabel, locale: locale)
                    let toText = AnalysisFormat.labelTitle(milestone.toLabel, locale: locale)
                    return "\(target): \(fromText) → \(toText)"
                }.joined(separator: ". ")
                let line = "\(entry.dateText) · \(detail)"

                HStack(alignment: .top, spacing: 6) {
                    Image(systemName: "flag.fill")
                        .font(.caption2)
                        .foregroundStyle(statusPalette.warningColor)
                        .padding(.top, 3)
                        .accessibilityHidden(true)

                    Text(line)
                        .font(.caption.weight(.medium))
                        .foregroundStyle(palette.textColor)
                        .fixedSize(horizontal: false, vertical: true)
                        .resultProbe(id: "analysis.progress.milestone.\(idx)", label: line)
                }
                .padding(.horizontal, 10)
                .padding(.vertical, 6)
                .frame(maxWidth: .infinity, alignment: .leading)
                .background(
                    RoundedRectangle(cornerRadius: 8, style: .continuous)
                        .fill(statusPalette.warningBgColor)
                )
            }
        }
    }

    private var attemptRowsTable: some View {
        VStack(alignment: .leading, spacing: 8) {
            ForEach(points) { point in
                let dateText = AnalysisFormat.formatShortDate(point.finishedAt)
                let scopeText = AnalysisFormat.scopeTitle(point.attemptScope, locale: locale)
                let accuracyText = point.isPlottable
                    ? AnalysisFormat.formatPercent(point.accuracyRate, locale: locale)
                    : "—"

                HStack(alignment: .top, spacing: 10) {
                    Text(dateText)
                        .font(.caption.weight(.semibold).monospacedDigit())
                        .foregroundStyle(palette.textSecondaryColor)
                        .frame(width: 44, alignment: .leading)

                    VStack(alignment: .leading, spacing: 2) {
                        Text(point.examName)
                            .font(.caption.weight(.semibold))
                            .foregroundStyle(palette.textColor)
                            .fixedSize(horizontal: false, vertical: true)

                        HStack(spacing: 6) {
                            Text(scopeText)
                                .font(.caption2)
                                .foregroundStyle(palette.textMutedColor)

                            if isWholeExamScope, let score = point.fullExamScore {
                                let formattedScore = AnalysisFormat.formatScore(score, locale: locale)
                                let maxPart = point.fullExamScaleMax.map { "/\(AnalysisFormat.formatScore($0, locale: locale))" } ?? ""
                                Text("· \(formattedScore)\(maxPart)")
                                    .font(.caption2.weight(.semibold).monospacedDigit())
                                    .foregroundStyle(palette.primaryTextColor)
                            }
                        }
                    }
                    .frame(maxWidth: .infinity, alignment: .leading)

                    Text(accuracyText)
                        .font(.subheadline.weight(.bold).monospacedDigit())
                        .foregroundStyle(point.isPlottable ? palette.textColor : palette.textMutedColor)
                        .resultProbe(
                            id: "analysis.progress.row.\(point.attemptId)",
                            label: "\(dateText) \(scopeText) \(accuracyText)",
                            value: accuracyText
                        )
                }
                .padding(.vertical, 4)
            }
        }
    }
}
