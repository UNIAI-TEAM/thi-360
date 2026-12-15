import SwiftUI
import UIKit

struct PlayerClosedView: View {
    let ui: PlayerUI
    let locale: AppLocale
    let onViewResult: () -> Void
    let onBackToMyExams: () -> Void
    var onReloadGrading: () -> Void = {}

    @Environment(\.brandPalette) private var palette
    @Environment(\.statusPalette) private var statusPalette
    @Environment(\.horizontalSizeClass) private var horizontalSizeClass
    @Environment(\.shellWidth) private var shellWidth
    @Environment(\.dynamicTypeSize) private var dynamicTypeSize

    private var isWideLayout: Bool {
        (horizontalSizeClass == .regular || shellWidth == .twoColumn) && !dynamicTypeSize.isAccessibilitySize
    }

    private var horizontalPadding: CGFloat {
        ScreenSpacing.horizontalPadding(horizontalSizeClass: horizontalSizeClass, shellWidth: shellWidth)
    }

    private var headingText: String {
        let headingKey: String
        switch ui.closedReason {
        case .timeUp:
            headingKey = "attempt.closed.headingTimeUp"
        case .choiceTimeout:
            headingKey = "attempt.closed.headingChoiceTimeout"
        case .notOpen:
            headingKey = "attempt.closed.headingClosed"
        default:
            headingKey = "attempt.closed.heading"
        }
        return PlayerStrings.text(headingKey, locale: locale)
    }

    private var descriptionText: String {
        let summary = ui.closedSummary
        if summary?.attemptState == .GRADING {
            if summary?.isGradingTimedOut == true {
                return ResultStrings.text("result.grading.timeoutDescription", locale: locale)
            }
            return ResultStrings.text("result.grading.description", locale: locale)
        }
        if summary?.attemptState == .SCORED {
            return PlayerStrings.text("attempt.closed.descriptionGraded", locale: locale)
        }
        switch ui.closedReason {
        case .timeUp, .choiceTimeout, .notOpen:
            return PlayerStrings.text("attempt.closed.descriptionEnded", locale: locale)
        default:
            return PlayerStrings.text("attempt.closed.description", locale: locale)
        }
    }

    private var formattedScoreDisplay: (label: String, value: String, maxSuffix: String?)? {
        guard let summary = ui.closedSummary,
              let resolved = summary.resolvedScore
        else {
            return nil
        }
        let labelKey = summary.isVact ? "result.vact.scoreLabel" : "result.total.title"
        let label = ResultStrings.text(labelKey, locale: locale)
        let scoreStr = ResultFormat.formatScore(resolved.score, locale: locale)
        let maxSuffix = resolved.max.map { "/\(ResultFormat.formatScore($0, locale: locale))" }
        return (label, scoreStr, maxSuffix)
    }

    private var subtitleMetaLine: String? {
        guard let summary = ui.closedSummary else { return nil }
        var segments: [String] = []
        if let kind = summary.examKindCode, !kind.isEmpty {
            segments.append(kind)
        }
        if let subjectOrScope = resolveSubjectOrScope(summary), !subjectOrScope.isEmpty {
            segments.append(subjectOrScope)
        }
        if let attemptNo = summary.attemptNo, attemptNo > 0 {
            segments.append(
                ResultStrings.text(
                    "result.attemptNo",
                    locale: locale,
                    replacements: ["count": String(attemptNo)]
                )
            )
        }
        return segments.isEmpty ? nil : segments.joined(separator: " · ")
    }

    private func resolveSubjectOrScope(_ summary: ClosedSummaryUI) -> String? {
        if let singleComponent = summary.singleComponentCode,
           let resolved = SubjectNames.resolveIfKnown(
               code: singleComponent,
               prepareSubjects: ui.subjectsByCode,
               locale: locale
           )
        {
            return resolved
        }
        if let partCode = summary.partCode, !partCode.isEmpty {
            if let resolved = SubjectNames.resolveIfKnown(
                code: partCode,
                prepareSubjects: ui.subjectsByCode,
                locale: locale
            ) {
                return resolved
            }
            if let partName = summary.singlePartName, !partName.isEmpty {
                return partName
            }
        }
        let upperScope = summary.scope?.uppercased()
        switch upperScope {
        case "FULL":
            return PlayerStrings.closedScopeLabel(for: "FULL", locale: locale)
        case "PART":
            return summary.singlePartName ?? PlayerStrings.closedScopeLabel(for: "PART", locale: locale)
        case "SUBJECT":
            return summary.singlePartName ?? PlayerStrings.closedScopeLabel(for: "SUBJECT", locale: locale)
        default:
            return nil
        }
    }

    private var submittedAtText: String {
        PlayerStrings.formatClosedDateTime(ui.closedSummary?.finishedAt) ?? "—"
    }

    private var durationText: String {
        ResultFormat.formatDuration(
            startedAt: ui.closedSummary?.startedAt,
            finishedAt: ui.closedSummary?.finishedAt,
            locale: locale
        )
    }

    private var answeredText: String {
        guard let summary = ui.closedSummary, summary.totalCount > 0 else { return "—" }
        return PlayerStrings.text(
            "attempt.closed.meta.answeredValue",
            locale: locale,
            replacements: [
                "answered": String(summary.answeredCount),
                "total": String(summary.totalCount)
            ]
        )
    }

    private var statusBadge: (label: String, foreground: Color, background: Color)? {
        guard let state = ui.closedSummary?.attemptState,
              let label = PlayerStrings.closedStatusLabel(for: state, locale: locale)
        else {
            return nil
        }
        switch state {
        case .SCORED:
            return (label, statusPalette.successColor, statusPalette.successBgColor)
        case .GRADING:
            return (label, statusPalette.infoColor, statusPalette.infoBgColor)
        case .PENDING_REVIEW:
            return (label, statusPalette.warningColor, statusPalette.warningBgColor)
        case .GRADING_ERROR:
            return (label, palette.dangerTextColor, palette.dangerBgColor)
        case .STARTING, .IN_PROGRESS, .ABORTED, .UNKNOWN_DEFAULT:
            return nil
        }
    }

    var body: some View {
        let backLinkText = PlayerStrings.text("attempt.closed.backLink", locale: locale)

        ScrollView {
            VStack(alignment: .leading, spacing: 14) {
                Button(action: onBackToMyExams) {
                    HStack(spacing: 6) {
                        Image(systemName: "arrow.left")
                            .font(.subheadline.weight(.semibold))
                            .accessibilityHidden(true)
                        Text(backLinkText)
                            .font(.subheadline.weight(.semibold))
                            .fixedSize(horizontal: false, vertical: true)
                    }
                    .foregroundStyle(palette.primaryTextColor)
                    .frame(minHeight: 44, alignment: .leading)
                    .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .accessibilityLabel(backLinkText)
                .playerProbe("player.closed.backLink", label: backLinkText, isButton: true)

                VStack(alignment: .leading, spacing: 0) {
                    heroBanner
                    detailsSection
                }
                .background(palette.bgSurfaceColor)
                .clipShape(RoundedRectangle(cornerRadius: 18, style: .continuous))
                .overlay(
                    RoundedRectangle(cornerRadius: 18, style: .continuous)
                        .strokeBorder(palette.borderColor, lineWidth: 1)
                )
            }
            .frame(maxWidth: 760, alignment: .leading)
            .frame(maxWidth: .infinity, alignment: .center)
            .padding(.horizontal, horizontalPadding)
            .padding(.vertical, 16)
        }
        .accessibilityElement(children: .contain)
        .playerProbe("player.closed")
        .onChange(of: ui.closedSummary?.attemptState) { oldState, newState in
            guard oldState == .GRADING, let newState, newState != .GRADING else { return }
            let statusLabel = PlayerStrings.closedStatusLabel(for: newState, locale: locale)
            let announcement = [statusLabel, descriptionText]
                .compactMap { $0 }
                .filter { !$0.isEmpty }
                .joined(separator: ". ")
            if !announcement.isEmpty {
                UIAccessibility.post(notification: .announcement, argument: announcement)
            }
        }
        .onChange(of: ui.closedSummary?.isGradingTimedOut) { oldValue, newValue in
            guard oldValue != true, newValue == true else { return }
            UIAccessibility.post(notification: .announcement, argument: descriptionText)
        }
    }

    private var heroBanner: some View {
        let viewResultText = PlayerStrings.text("attempt.closed.viewResult", locale: locale)
        let backText = PlayerStrings.text("attempt.closed.backToMyExams", locale: locale)

        return HStack(alignment: .center, spacing: 24) {
            VStack(alignment: .leading, spacing: 14) {
                HStack(alignment: .center, spacing: 12) {
                    ZStack {
                        Circle()
                            .fill(statusPalette.successColor.opacity(0.16))
                            .frame(width: 40, height: 40)
                        Image(systemName: "checkmark")
                            .font(.system(size: 18, weight: .bold))
                            .foregroundStyle(statusPalette.successColor)
                    }
                    .accessibilityHidden(true)

                    Text(headingText)
                        .font(.title2.weight(.bold))
                        .foregroundStyle(palette.textColor)
                        .fixedSize(horizontal: false, vertical: true)
                        .accessibilityAddTraits(.isHeader)
                        .playerProbe("player.closed.heading", label: headingText)
                }

                Text(descriptionText)
                    .font(.body)
                    .foregroundStyle(palette.textSecondaryColor)
                    .fixedSize(horizontal: false, vertical: true)
                    .playerProbe("player.closed.description", label: descriptionText)

                if ui.closedSummary?.isGradingTimedOut == true {
                    reloadGradingButton(
                        title: ResultStrings.text("result.grading.reload", locale: locale),
                        isReloading: ui.closedSummary?.isReloadingGrading == true
                    )
                }

                ViewThatFits(in: .horizontal) {
                    HStack(spacing: 10) {
                        viewResultButton(title: viewResultText, expandWidth: false)
                        backToMyExamsButton(title: backText, expandWidth: false)
                    }
                    VStack(spacing: 10) {
                        viewResultButton(title: viewResultText, expandWidth: true)
                        backToMyExamsButton(title: backText, expandWidth: true)
                    }
                }
                .padding(.top, 4)
            }
            .frame(maxWidth: .infinity, alignment: .leading)

            if isWideLayout {
                ClosedAnswerSheetIllustration()
                    .accessibilityHidden(true)
            }
        }
        .padding(isWideLayout ? 24 : 20)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(statusPalette.successBgColor)
    }

    private func viewResultButton(title: String, expandWidth: Bool) -> some View {
        Button(action: onViewResult) {
            HStack(spacing: 8) {
                Text(title)
                    .font(.body.weight(.semibold))
                    .multilineTextAlignment(.center)
                    .fixedSize(horizontal: false, vertical: true)
                Image(systemName: "arrow.right")
                    .font(.subheadline.weight(.bold))
                    .accessibilityHidden(true)
            }
            .foregroundStyle(palette.onPrimaryColor)
            .padding(.horizontal, 20)
            .padding(.vertical, 10)
            .frame(maxWidth: expandWidth ? .infinity : nil, minHeight: 48)
            .background(
                RoundedRectangle(cornerRadius: 12, style: .continuous)
                    .fill(palette.primaryFillColor)
            )
            .contentShape(RoundedRectangle(cornerRadius: 12, style: .continuous))
        }
        .buttonStyle(.plain)
        .accessibilityLabel(title)
        .playerProbe("player.closed.viewResultButton", label: title, isButton: true)
    }

    private func backToMyExamsButton(title: String, expandWidth: Bool) -> some View {
        Button(action: onBackToMyExams) {
            Text(title)
                .font(.body.weight(.semibold))
                .foregroundStyle(palette.textColor)
                .multilineTextAlignment(.center)
                .fixedSize(horizontal: false, vertical: true)
                .padding(.horizontal, 18)
                .padding(.vertical, 10)
                .frame(maxWidth: expandWidth ? .infinity : nil, minHeight: 48)
                .background(
                    RoundedRectangle(cornerRadius: 12, style: .continuous)
                        .fill(palette.bgSurfaceColor)
                )
                .overlay(
                    RoundedRectangle(cornerRadius: 12, style: .continuous)
                        .strokeBorder(palette.borderStrongColor, lineWidth: 1)
                )
                .contentShape(RoundedRectangle(cornerRadius: 12, style: .continuous))
        }
        .buttonStyle(.plain)
        .accessibilityLabel(title)
        .playerProbe("player.closed.backToMyExamsButton", label: title, isButton: true)
    }

    private func reloadGradingButton(title: String, isReloading: Bool) -> some View {
        Button(action: onReloadGrading) {
            HStack(spacing: 8) {
                if isReloading {
                    ProgressView()
                        .controlSize(.small)
                        .tint(palette.primaryTextColor)
                } else {
                    Image(systemName: "arrow.clockwise")
                        .font(.subheadline.weight(.semibold))
                        .accessibilityHidden(true)
                }
                Text(title)
                    .font(.subheadline.weight(.semibold))
                    .fixedSize(horizontal: false, vertical: true)
            }
            .foregroundStyle(palette.primaryTextColor)
            .padding(.horizontal, 16)
            .padding(.vertical, 10)
            .frame(minHeight: 44)
            .background(
                RoundedRectangle(cornerRadius: 12, style: .continuous)
                    .fill(palette.bgSurfaceColor)
            )
            .overlay(
                RoundedRectangle(cornerRadius: 12, style: .continuous)
                    .strokeBorder(palette.primaryFillColor.opacity(0.45), lineWidth: 1)
            )
            .contentShape(RoundedRectangle(cornerRadius: 12, style: .continuous))
        }
        .buttonStyle(.plain)
        .disabled(isReloading)
        .accessibilityLabel(title)
        .playerProbe("player.closed.reloadButton", label: title, isButton: true, isEnabled: !isReloading)
    }

    private var detailsSection: some View {
        let hasExamHeader = !ui.examTitle.isEmpty || subtitleMetaLine != nil || statusBadge != nil
        return VStack(alignment: .leading, spacing: 16) {
            if hasExamHeader {
                examHeaderRow

                Rectangle()
                    .fill(palette.borderColor)
                    .frame(height: 1)
            }

            if let scoreDisplay = formattedScoreDisplay {
                scoreHighlightRow(scoreDisplay)

                Rectangle()
                    .fill(palette.borderColor)
                    .frame(height: 1)
            }

            if isWideLayout {
                HStack(alignment: .top, spacing: 16) {
                    metaCell(
                        id: "player.closed.submittedAt",
                        symbolName: "calendar",
                        label: PlayerStrings.text("attempt.closed.meta.submittedAt", locale: locale),
                        value: submittedAtText
                    )
                    metaCell(
                        id: "player.closed.duration",
                        symbolName: "clock",
                        label: PlayerStrings.text("attempt.closed.meta.duration", locale: locale),
                        value: durationText
                    )
                    metaCell(
                        id: "player.closed.answered",
                        symbolName: "checkmark.square",
                        label: PlayerStrings.text("attempt.closed.meta.answered", locale: locale),
                        value: answeredText
                    )
                }
            } else {
                VStack(alignment: .leading, spacing: 12) {
                    metaCell(
                        id: "player.closed.submittedAt",
                        symbolName: "calendar",
                        label: PlayerStrings.text("attempt.closed.meta.submittedAt", locale: locale),
                        value: submittedAtText
                    )
                    metaCell(
                        id: "player.closed.duration",
                        symbolName: "clock",
                        label: PlayerStrings.text("attempt.closed.meta.duration", locale: locale),
                        value: durationText
                    )
                    metaCell(
                        id: "player.closed.answered",
                        symbolName: "checkmark.square",
                        label: PlayerStrings.text("attempt.closed.meta.answered", locale: locale),
                        value: answeredText
                    )
                }
            }
        }
        .padding(isWideLayout ? 24 : 20)
        .frame(maxWidth: .infinity, alignment: .leading)
    }

    @ViewBuilder
    private var examHeaderRow: some View {
        if dynamicTypeSize.isAccessibilitySize {
            VStack(alignment: .leading, spacing: 10) {
                examTitleGroup
                statusPillView
            }
        } else {
            HStack(alignment: .top, spacing: 12) {
                examTitleGroup
                statusPillView
                    .fixedSize()
            }
        }
    }

    private var examTitleGroup: some View {
        HStack(alignment: .top, spacing: 12) {
            ZStack {
                RoundedRectangle(cornerRadius: 10, style: .continuous)
                    .fill(statusPalette.successBgColor)
                    .frame(width: 40, height: 40)
                RoundedRectangle(cornerRadius: 10, style: .continuous)
                    .strokeBorder(statusPalette.successColor.opacity(0.4), lineWidth: 1.5)
                    .frame(width: 40, height: 40)
                Image(systemName: "list.bullet.rectangle")
                    .font(.system(size: 18, weight: .semibold))
                    .foregroundStyle(statusPalette.successColor)
            }
            .accessibilityHidden(true)

            VStack(alignment: .leading, spacing: 4) {
                if !ui.examTitle.isEmpty {
                    Text(ui.examTitle)
                        .font(.headline.weight(.bold))
                        .foregroundStyle(palette.textColor)
                        .fixedSize(horizontal: false, vertical: true)
                        .playerProbe("player.closed.examTitle", label: ui.examTitle)
                }
                if let subtitleMetaLine {
                    Text(subtitleMetaLine)
                        .font(.subheadline)
                        .foregroundStyle(palette.textMutedColor)
                        .fixedSize(horizontal: false, vertical: true)
                        .playerProbe("player.closed.metaLine", label: subtitleMetaLine)
                }
            }
            .frame(maxWidth: .infinity, alignment: .leading)
        }
    }

    @ViewBuilder
    private var statusPillView: some View {
        if let badge = statusBadge {
            HStack(spacing: 6) {
                Circle()
                    .fill(badge.foreground)
                    .frame(width: 7, height: 7)
                    .accessibilityHidden(true)
                Text(badge.label)
                    .font(.footnote.weight(.semibold))
                    .foregroundStyle(badge.foreground)
                    .fixedSize(horizontal: false, vertical: true)
            }
            .padding(.horizontal, 12)
            .padding(.vertical, 6)
            .background(
                Capsule(style: .continuous)
                    .fill(badge.background)
            )
            .accessibilityElement(children: .combine)
            .playerProbe("player.closed.statusBadge", label: badge.label)
        }
    }

    private func metaCell(
        id: String,
        symbolName: String,
        label: String,
        value: String
    ) -> some View {
        HStack(alignment: .top, spacing: 10) {
            Image(systemName: symbolName)
                .font(.body.weight(.medium))
                .foregroundStyle(palette.textMutedColor)
                .frame(width: 20, alignment: .center)
                .padding(.top, 2)
                .accessibilityHidden(true)

            VStack(alignment: .leading, spacing: 2) {
                Text(label)
                    .font(.footnote)
                    .foregroundStyle(palette.textMutedColor)
                    .fixedSize(horizontal: false, vertical: true)
                Text(value)
                    .font(.subheadline.weight(.bold).monospacedDigit())
                    .foregroundStyle(palette.textColor)
                    .fixedSize(horizontal: false, vertical: true)
            }
            .frame(maxWidth: .infinity, alignment: .leading)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .accessibilityElement(children: .combine)
        .playerProbe(id, label: "\(label): \(value)")
    }

    private func scoreHighlightRow(
        _ display: (label: String, value: String, maxSuffix: String?)
    ) -> some View {
        let combinedValue = display.value + (display.maxSuffix ?? "")
        return HStack(alignment: .firstTextBaseline, spacing: 12) {
            Text(display.label)
                .font(.subheadline.weight(.semibold))
                .foregroundStyle(palette.textMutedColor)
                .fixedSize(horizontal: false, vertical: true)
            Spacer(minLength: 8)
            HStack(alignment: .firstTextBaseline, spacing: 2) {
                Text(display.value)
                    .font(.title2.weight(.bold).monospacedDigit())
                    .foregroundStyle(palette.primaryTextColor)
                if let maxSuffix = display.maxSuffix {
                    Text(maxSuffix)
                        .font(.subheadline.weight(.semibold).monospacedDigit())
                        .foregroundStyle(palette.textMutedColor)
                }
            }
        }
        .padding(.horizontal, 14)
        .padding(.vertical, 12)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(
            RoundedRectangle(cornerRadius: 12, style: .continuous)
                .fill(palette.bgSubtleColor)
        )
        .accessibilityElement(children: .combine)
        .playerProbe("player.closed.score", label: "\(display.label): \(combinedValue)")
    }
}

private struct ClosedAnswerSheetIllustration: View {
    @Environment(\.brandPalette) private var palette
    @Environment(\.statusPalette) private var statusPalette

    private let filledColumns = [0, 2, 1, 3, 0]

    var body: some View {
        ZStack(alignment: .bottomTrailing) {
            RoundedRectangle(cornerRadius: 14, style: .continuous)
                .fill(palette.bgSurfaceColor.opacity(0.7))
                .overlay(
                    RoundedRectangle(cornerRadius: 14, style: .continuous)
                        .strokeBorder(palette.borderColor, lineWidth: 1)
                )
                .frame(width: 112, height: 132)
                .offset(x: 10, y: 8)
                .rotationEffect(.degrees(7))

            VStack(alignment: .leading, spacing: 10) {
                ForEach(0..<filledColumns.count, id: \.self) { row in
                    HStack(spacing: 7) {
                        RoundedRectangle(cornerRadius: 2, style: .continuous)
                            .fill(palette.borderStrongColor)
                            .frame(width: 12, height: 4)
                        ForEach(0..<4, id: \.self) { col in
                            let isFilled = filledColumns[row] == col
                            Circle()
                                .fill(isFilled ? statusPalette.successColor : Color.clear)
                                .overlay(
                                    Circle()
                                        .strokeBorder(
                                            isFilled ? statusPalette.successColor : palette.borderStrongColor,
                                            lineWidth: 1
                                        )
                                )
                                .frame(width: 11, height: 11)
                        }
                    }
                }
            }
            .padding(14)
            .frame(width: 116, height: 132)
            .background(
                RoundedRectangle(cornerRadius: 14, style: .continuous)
                    .fill(palette.bgSurfaceColor)
            )
            .overlay(
                RoundedRectangle(cornerRadius: 14, style: .continuous)
                    .strokeBorder(palette.borderColor, lineWidth: 1)
            )
            .rotationEffect(.degrees(-4))

            ZStack {
                Circle()
                    .fill(statusPalette.successColor)
                    .frame(width: 44, height: 44)
                Image(systemName: "checkmark")
                    .font(.system(size: 20, weight: .bold))
                    .foregroundStyle(palette.onPrimaryColor)
            }
            .offset(x: 12, y: 12)
        }
        .frame(width: 150, height: 156)
        .padding(.trailing, 8)
    }
}
