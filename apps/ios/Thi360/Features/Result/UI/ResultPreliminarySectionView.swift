import SwiftUI

struct ResultPreliminaryTotalBoxView: View {
    let total: AttemptPreliminaryTotal
    let fallbackMax: Double?
    let showsDisclaimer: Bool
    let locale: AppLocale

    @Environment(\.brandPalette) private var palette
    @Environment(\.statusPalette) private var statusPalette

    var body: some View {
        let badgeText = ResultStrings.text("result.preliminary.aiBadge", locale: locale)
        let scoreText = ResultFormat.formatScore(total.displayScore, locale: locale)
        let resolvedMax = total.scaleMax ?? fallbackMax
        let formattedScore: String = {
            if let resolvedMax {
                return "\(scoreText)/\(ResultFormat.formatScore(resolvedMax, locale: locale))"
            }
            return scoreText
        }()
        let totalLine = ResultStrings.text(
            "result.preliminary.totalScore",
            locale: locale,
            replacements: ["score": formattedScore]
        )

        VStack(alignment: .leading, spacing: 8) {
            ResultStatusChip(title: badgeText, tone: .info, symbolName: "sparkles")
                .accessibilityIdentifier("result.preliminary.aiBadge")
                .resultProbe(id: "result.preliminary.aiBadge", label: badgeText)

            Text(totalLine)
                .font(.title3.weight(.bold).monospacedDigit())
                .foregroundStyle(statusPalette.infoColor)
                .fixedSize(horizontal: false, vertical: true)
                .accessibilityIdentifier("result.preliminary.totalValue")
                .resultProbe(id: "result.preliminary.totalValue", label: totalLine)

            if showsDisclaimer {
                let disclaimer = ResultStrings.text("result.preliminary.officialPendingNote", locale: locale)
                Text(disclaimer)
                    .font(.footnote)
                    .foregroundStyle(palette.textSecondaryColor)
                    .fixedSize(horizontal: false, vertical: true)
                    .accessibilityIdentifier("result.preliminary.officialPendingNote")
                    .resultProbe(id: "result.preliminary.officialPendingNote", label: disclaimer)
            }
        }
        .padding(14)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(RoundedRectangle(cornerRadius: 12, style: .continuous).fill(statusPalette.infoBgColor))
        .overlay(RoundedRectangle(cornerRadius: 12, style: .continuous).strokeBorder(statusPalette.infoColor.opacity(0.45), lineWidth: 1))
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier("result.preliminary.totalCard")
        .resultProbe(id: "result.preliminary.totalCard", label: "\(badgeText) | \(totalLine)")
    }
}

struct ResultPreliminarySectionView: View {
    let items: [AttemptPreliminaryItem]
    let locale: AppLocale

    var body: some View {
        let title = ResultStrings.text("result.preliminary.sectionTitle", locale: locale)
        let subtitle = ResultStrings.text("result.preliminary.officialPendingNote", locale: locale)

        ResultSectionCard(
            title: title,
            subtitle: subtitle,
            identifier: "result.preliminary.section"
        ) {
            VStack(alignment: .leading, spacing: 12) {
                ForEach(items) { item in
                    PreliminaryEssayItemCardView(
                        item: item,
                        idPrefix: "result.preliminary.item.\(item.itemId)",
                        showsQuestionHeader: true,
                        childDisplayNo: nil,
                        showsDisclaimer: false,
                        locale: locale
                    )
                }
            }
        }
    }
}

struct PreliminaryEssayItemCardView: View {
    let item: AttemptPreliminaryItem
    let idPrefix: String
    let showsQuestionHeader: Bool
    let childDisplayNo: Int?
    var showsDisclaimer: Bool = true
    let locale: AppLocale

    @Environment(\.brandPalette) private var palette
    @Environment(\.statusPalette) private var statusPalette

    private var formattedScore: String? {
        guard item.points != nil else { return nil }
        return ResultFormat.formatPointsWithMax(
            points: item.points,
            max: item.max,
            includeUnit: true,
            locale: locale
        )
    }

    var body: some View {
        let badgeText = ResultStrings.text("result.preliminary.aiBadge", locale: locale)
        let summaryTitle = ResultStrings.text("result.preliminary.summaryLabel", locale: locale)
        let questionTitle: String = {
            let no = childDisplayNo ?? item.number
            return ResultStrings.text(
                "review.questionLabel",
                locale: locale,
                replacements: ["no": String(no)]
            )
        }()

        VStack(alignment: .leading, spacing: 10) {
            HStack(alignment: .center, spacing: 8) {
                if showsQuestionHeader || childDisplayNo != nil {
                    Text(questionTitle)
                        .font(.subheadline.weight(.bold))
                        .foregroundStyle(palette.textColor)
                        .resultProbe(id: "\(idPrefix).questionTitle", label: questionTitle)
                }

                ResultStatusChip(title: badgeText, tone: .info, symbolName: "sparkles")
                    .accessibilityIdentifier("\(idPrefix).aiBadge")
                    .resultProbe(id: "\(idPrefix).aiBadge", label: badgeText)

                Spacer(minLength: 4)

                if let scoreLabel = formattedScore {
                    Text(scoreLabel)
                        .font(.subheadline.weight(.bold).monospacedDigit())
                        .foregroundStyle(statusPalette.infoColor)
                        .accessibilityIdentifier("\(idPrefix).score")
                        .resultProbe(id: "\(idPrefix).score", label: scoreLabel)
                }
            }

            if showsDisclaimer {
                let disclaimer = ResultStrings.text("result.preliminary.officialPendingNote", locale: locale)
                Text(disclaimer)
                    .font(.caption)
                    .foregroundStyle(palette.textMutedColor)
                    .fixedSize(horizontal: false, vertical: true)
                    .resultProbe(id: "\(idPrefix).disclaimer", label: disclaimer)
            }

            if !item.criteria.isEmpty {
                VStack(alignment: .leading, spacing: 8) {
                    ForEach(Array(item.criteria.enumerated()), id: \.element.id) { idx, criterion in
                        let criterionScore = ResultFormat.formatPointsWithMax(
                            points: criterion.points,
                            max: criterion.max,
                            includeUnit: false,
                            locale: locale
                        )
                        let rowId = "\(idPrefix).criterion.\(idx + 1)"

                        VStack(alignment: .leading, spacing: 4) {
                            HStack(alignment: .top, spacing: 8) {
                                Text(criterion.name)
                                    .font(.subheadline.weight(.semibold))
                                    .foregroundStyle(palette.textColor)
                                    .fixedSize(horizontal: false, vertical: true)
                                    .frame(maxWidth: .infinity, alignment: .leading)

                                Text(criterionScore)
                                    .font(.subheadline.weight(.bold).monospacedDigit())
                                    .foregroundStyle(palette.textColor)
                            }

                            if let reason = criterion.reason {
                                Text(reason)
                                    .font(.footnote)
                                    .foregroundStyle(palette.textSecondaryColor)
                                    .fixedSize(horizontal: false, vertical: true)
                            }
                        }
                        .padding(10)
                        .frame(maxWidth: .infinity, alignment: .leading)
                        .background(RoundedRectangle(cornerRadius: 10, style: .continuous).fill(palette.bgSurfaceColor))
                        .overlay(RoundedRectangle(cornerRadius: 10, style: .continuous).strokeBorder(palette.borderColor, lineWidth: 1))
                        .accessibilityElement(children: .combine)
                        .accessibilityIdentifier(rowId)
                        .resultProbe(
                            id: rowId,
                            label: [criterion.name, criterionScore, criterion.reason]
                                .compactMap { $0 }
                                .joined(separator: " | ")
                        )
                    }
                }
            }

            if let summary = item.summary {
                VStack(alignment: .leading, spacing: 4) {
                    Text(summaryTitle)
                        .font(.caption.weight(.semibold))
                        .foregroundStyle(palette.textMutedColor)
                    Text(summary)
                        .font(.footnote)
                        .foregroundStyle(palette.textSecondaryColor)
                        .fixedSize(horizontal: false, vertical: true)
                }
                .accessibilityElement(children: .combine)
                .accessibilityIdentifier("\(idPrefix).summary")
                .resultProbe(id: "\(idPrefix).summary", label: "\(summaryTitle): \(summary)")
            }
        }
        .padding(14)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(RoundedRectangle(cornerRadius: 12, style: .continuous).fill(statusPalette.infoBgColor))
        .overlay(RoundedRectangle(cornerRadius: 12, style: .continuous).strokeBorder(statusPalette.infoColor.opacity(0.4), lineWidth: 1))
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier(idPrefix)
    }
}
