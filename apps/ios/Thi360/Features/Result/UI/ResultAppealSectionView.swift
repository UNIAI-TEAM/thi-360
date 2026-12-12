import SwiftUI

struct ResultAppealSectionView: View {
    let appeal: AttemptAppealStatus
    let canOpenSheet: Bool
    let locale: AppLocale
    let onOpenAppeal: () -> Void

    @Environment(\.brandPalette) private var palette
    @Environment(\.statusPalette) private var statusPalette

    private struct StatusPresentation {
        let text: String
        let tone: ResultStatusTone
        let symbol: String
        let id: String
    }

    private var statusPresentation: StatusPresentation? {
        if let openCase = appeal.openCase {
            switch openCase.state {
            case .submitted:
                return StatusPresentation(
                    text: ResultStrings.text("result.appeal.status.submitted", locale: locale),
                    tone: .info,
                    symbol: "clock.fill",
                    id: "result.appeal.status.submitted"
                )
            case .approved:
                return StatusPresentation(
                    text: ResultStrings.text("result.appeal.status.approved", locale: locale),
                    tone: .warning,
                    symbol: "arrow.triangle.2.circlepath",
                    id: "result.appeal.status.approved"
                )
            default:
                return StatusPresentation(
                    text: ResultStrings.text("result.appeal.status.submitted", locale: locale),
                    tone: .info,
                    symbol: "clock.fill",
                    id: "result.appeal.status.submitted"
                )
            }
        }

        if let last = appeal.last {
            switch last.state {
            case .resolved:
                let text: String = {
                    if let before = last.before, let after = last.after {
                        return ResultStrings.text(
                            "result.appeal.status.resolvedWithScores",
                            locale: locale,
                            replacements: [
                                "before": ResultFormat.formatScore(before, locale: locale),
                                "after": ResultFormat.formatScore(after, locale: locale)
                            ]
                        )
                    }
                    return ResultStrings.text("result.appeal.status.resolved", locale: locale)
                }()
                return StatusPresentation(
                    text: text,
                    tone: .success,
                    symbol: "checkmark.circle.fill",
                    id: "result.appeal.status.resolved"
                )
            case .rejected:
                let text: String = {
                    if let reason = last.rejectReason, !reason.isEmpty {
                        return ResultStrings.text(
                            "result.appeal.status.rejectedWithReason",
                            locale: locale,
                            replacements: ["reason": reason]
                        )
                    }
                    return ResultStrings.text("result.appeal.status.rejected", locale: locale)
                }()
                return StatusPresentation(
                    text: text,
                    tone: .danger,
                    symbol: "xmark.circle.fill",
                    id: "result.appeal.status.rejected"
                )
            default:
                return nil
            }
        }

        return nil
    }

    var body: some View {
        let remainingText: String = {
            if appeal.remaining > 0 {
                return ResultStrings.text(
                    "result.appeal.remaining",
                    locale: locale,
                    replacements: ["count": String(appeal.remaining)]
                )
            }
            return ResultStrings.text("result.appeal.noRemaining", locale: locale)
        }()
        let windowDeadlineText: String? = {
            guard appeal.canSubmit, let formatted = ResultFormat.formatAttemptDateTime(appeal.windowEndsAt) else {
                return nil
            }
            return ResultStrings.text(
                "result.appeal.windowEndsAt",
                locale: locale,
                replacements: ["date": formatted]
            )
        }()
        let buttonTitle = ResultStrings.text("result.appeal.openButton", locale: locale)

        VStack(alignment: .leading, spacing: 10) {
            if let status = statusPresentation {
                statusBanner(status)
            }

            HStack(spacing: 8) {
                Text(remainingText)
                    .font(.footnote.weight(.medium))
                    .foregroundStyle(palette.textSecondaryColor)
                    .fixedSize(horizontal: false, vertical: true)
                    .accessibilityIdentifier("result.appeal.remaining")
                    .resultProbe(id: "result.appeal.remaining", label: remainingText)
            }

            if let windowDeadlineText {
                Text(windowDeadlineText)
                    .font(.footnote)
                    .foregroundStyle(palette.textMutedColor)
                    .fixedSize(horizontal: false, vertical: true)
                    .accessibilityIdentifier("result.appeal.windowEndsAt")
                    .resultProbe(id: "result.appeal.windowEndsAt", label: windowDeadlineText)
            }

            if appeal.canSubmit && canOpenSheet {
                Button(action: onOpenAppeal) {
                    HStack(spacing: 8) {
                        Image(systemName: "doc.text.magnifyingglass")
                            .font(.subheadline.weight(.semibold))
                            .accessibilityHidden(true)
                        Text(buttonTitle)
                            .font(.body.weight(.semibold))
                            .multilineTextAlignment(.center)
                            .fixedSize(horizontal: false, vertical: true)
                    }
                    .foregroundStyle(palette.primaryTextColor)
                    .padding(.horizontal, 16)
                    .padding(.vertical, 10)
                    .frame(maxWidth: .infinity, minHeight: 44)
                    .background(RoundedRectangle(cornerRadius: 12, style: .continuous).fill(palette.primaryContainerColor))
                    .overlay(RoundedRectangle(cornerRadius: 12, style: .continuous).strokeBorder(palette.primaryTextColor.opacity(0.35), lineWidth: 1))
                    .contentShape(Rectangle())
                }
                .buttonStyle(.pressScale)
                .accessibilityIdentifier("result.appeal.openButton")
                .resultProbe(
                    id: "result.appeal.openButton",
                    label: buttonTitle,
                    isButton: true,
                    isEnabled: true,
                    action: onOpenAppeal
                )
            }
        }
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier("result.appeal.section")
    }

    private func statusBanner(_ status: StatusPresentation) -> some View {
        let fg: Color
        let bg: Color
        switch status.tone {
        case .success:
            fg = statusPalette.successColor
            bg = statusPalette.successBgColor
        case .warning:
            fg = statusPalette.warningColor
            bg = statusPalette.warningBgColor
        case .info:
            fg = statusPalette.infoColor
            bg = statusPalette.infoBgColor
        case .danger:
            fg = palette.dangerTextColor
            bg = palette.dangerBgColor
        case .neutral:
            fg = palette.textSecondaryColor
            bg = palette.bgSubtleColor
        }

        return HStack(alignment: .top, spacing: 8) {
            Image(systemName: status.symbol)
                .font(.subheadline.weight(.semibold))
                .foregroundStyle(fg)
                .padding(.top, 2)
                .accessibilityHidden(true)

            Text(status.text)
                .font(.subheadline.weight(.semibold))
                .foregroundStyle(fg)
                .fixedSize(horizontal: false, vertical: true)
        }
        .padding(12)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(RoundedRectangle(cornerRadius: 12, style: .continuous).fill(bg))
        .overlay(RoundedRectangle(cornerRadius: 12, style: .continuous).strokeBorder(fg.opacity(0.45), lineWidth: 1))
        .accessibilityElement(children: .combine)
        .accessibilityIdentifier(status.id)
        .resultProbe(id: status.id, label: status.text)
    }
}
