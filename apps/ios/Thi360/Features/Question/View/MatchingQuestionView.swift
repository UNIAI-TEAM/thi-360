import SwiftUI

struct MatchingQuestionView<Attachments: View>: View {
    let item: QuestionItem
    let optionOrder: [String]?
    let left: [MatchingSideItem]
    let right: [MatchingSideItem]
    let reuseRight: Bool
    let pairs: [MatchingPairKey]?
    let currentPairs: [String: String]
    let mode: QuestionMode
    let flagged: Bool
    let onAnswer: (AnswerValue) -> Void
    let onFlag: (Bool) -> Void
    let assets: AttemptAssetSource?
    let formulaEngine: any FormulaEngine
    let locale: AppLocale
    let fixedWidth: CGFloat?
    @ViewBuilder let attachments: () -> Attachments

    @Environment(\.brandPalette) private var brandPalette
    @Environment(\.horizontalSizeClass) private var horizontalSizeClass

    private var orderedRight: [MatchingSideItem] {
        OptionOrder.order(right, by: optionOrder)
    }

    private var rightLookup: [String: (letter: String, item: MatchingSideItem)] {
        var map: [String: (letter: String, item: MatchingSideItem)] = [:]
        for (idx, rightItem) in orderedRight.enumerated() {
            map[rightItem.id] = (OptionOrder.matchLetter(at: idx), rightItem)
        }
        return map
    }

    var body: some View {
        QuestionFrame(
            item: item,
            mode: mode,
            flagged: flagged,
            onFlag: onFlag,
            assets: assets,
            formulaEngine: formulaEngine,
            locale: locale,
            fixedWidth: fixedWidth,
            attachments: attachments
        ) {
            if let review = mode.reviewData {
                reviewContent(review: review)
            } else {
                MatchingBoard(item: item, left: left, right: orderedRight, reuseRight: reuseRight,
                              pairs: currentPairs, mode: mode, onAnswer: onAnswer, assets: assets,
                              formulaEngine: formulaEngine, locale: locale)
                    .id(item.id)
            }
        }
    }

    @ViewBuilder
    private func reviewContent(review: ItemReview) -> some View {
        let keyByLeft: [String: MatchingPairKey] = Dictionary(
            uniqueKeysWithValues: (pairs ?? []).map { ($0.leftId, $0) }
        )
        let showAnswerCol = review.showAnswers && !keyByLeft.isEmpty
        let useTable = horizontalSizeClass == .regular && (fixedWidth ?? 1000) >= 600

        let reviewSummaryText: String = {
            var parts: [String] = [
                QuestionStrings.text("question.itemCol", locale: locale),
                QuestionStrings.text("question.youChoseCol", locale: locale)
            ]
            if showAnswerCol {
                parts.append(QuestionStrings.text("question.answerCol", locale: locale))
            }
            parts.append(QuestionStrings.text("question.pointsCol", locale: locale))
            for leftItem in left {
                if currentPairs[leftItem.id].flatMap({ rightLookup[$0] }) == nil {
                    parts.append(QuestionStrings.text("question.notMatched", locale: locale))
                }
                parts.append(pointsLabel(part: review.detail[leftItem.id], fallbackMax: keyByLeft[leftItem.id]?.points ?? 1))
            }
            return parts.joined(separator: " | ")
        }()

        VStack(alignment: .leading, spacing: 8) {
            if useTable {
                reviewTableHeader(showAnswerCol: showAnswerCol)
            }

            ForEach(Array(left.enumerated()), id: \.element.id) { index, leftItem in
                let leftNo = index + 1
                let part = review.detail[leftItem.id]
                let chosen = currentPairs[leftItem.id].flatMap { rightLookup[$0] }
                let expectedKey = keyByLeft[leftItem.id]
                let expected = expectedKey.flatMap { rightLookup[$0.rightId] }

                if useTable {
                    reviewTableRow(
                        leftNo: leftNo,
                        leftItem: leftItem,
                        chosen: chosen,
                        expected: expected,
                        expectedPoints: expectedKey?.points,
                        part: part,
                        showAnswerCol: showAnswerCol
                    )
                } else {
                    reviewStackedCard(
                        leftNo: leftNo,
                        leftItem: leftItem,
                        chosen: chosen,
                        expected: expected,
                        expectedPoints: expectedKey?.points,
                        part: part,
                        showAnswerCol: showAnswerCol
                    )
                }
            }
        }
        .padding(10)
        .background(RoundedRectangle(cornerRadius: 10, style: .continuous).fill(brandPalette.bgSurfaceColor))
        .overlay(RoundedRectangle(cornerRadius: 10, style: .continuous).strokeBorder(brandPalette.borderColor, lineWidth: 1))
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier("question.\(item.id).matchReviewList")
        .questionProbe(id: "question.\(item.id).matchReviewList", label: reviewSummaryText)
    }

    @ViewBuilder
    private func reviewTableHeader(showAnswerCol: Bool) -> some View {
        HStack(alignment: .center, spacing: 8) {
            Text(QuestionStrings.text("question.itemCol", locale: locale))
                .frame(maxWidth: .infinity, alignment: .leading)
            Text(QuestionStrings.text("question.youChoseCol", locale: locale))
                .frame(maxWidth: .infinity, alignment: .leading)
            if showAnswerCol {
                Text(QuestionStrings.text("question.answerCol", locale: locale))
                    .frame(maxWidth: .infinity, alignment: .leading)
            }
            Text(QuestionStrings.text("question.pointsCol", locale: locale))
                .frame(width: 96, alignment: .trailing)
        }
        .font(.caption.weight(.semibold))
        .foregroundStyle(brandPalette.textMutedColor)
        .padding(.bottom, 4)
        Divider()
    }

    @ViewBuilder
    private func reviewTableRow(
        leftNo: Int,
        leftItem: MatchingSideItem,
        chosen: (letter: String, item: MatchingSideItem)?,
        expected: (letter: String, item: MatchingSideItem)?,
        expectedPoints: Double?,
        part: PartResult?,
        showAnswerCol: Bool
    ) -> some View {
        let colWidth = fixedWidth.map { max(($0 - 140) / (showAnswerCol ? 3 : 2) - 24, 80) }

        HStack(alignment: .top, spacing: 8) {
            HStack(alignment: .top, spacing: 6) {
                Text("\(OptionOrder.formatInteger(leftNo, locale: locale)).")
                    .font(.subheadline.weight(.bold).monospacedDigit())
                    .foregroundStyle(brandPalette.primaryTextColor)
                    .fixedSize()
                QuestionRichText(
                    document: RichHTMLParser.parse(leftItem.content),
                    assets: assets,
                    mode: .review,
                    formulaEngine: formulaEngine,
                    locale: locale,
                    fixedWidth: colWidth
                )
            }
            .frame(maxWidth: .infinity, alignment: .leading)

            HStack(alignment: .top, spacing: 6) {
                if let part {
                    PartOutcomeBadge(outcome: part.outcome, locale: locale)
                        .padding(.top, 2)
                }
                if let chosen {
                    rightChoiceLabel(chosen, fixedWidth: colWidth)
                } else {
                    Text(QuestionStrings.text("question.notMatched", locale: locale))
                        .font(.subheadline)
                        .foregroundStyle(brandPalette.textMutedColor)
                }
            }
            .frame(maxWidth: .infinity, alignment: .leading)

            if showAnswerCol {
                Group {
                    if let expected {
                        rightChoiceLabel(expected, fixedWidth: colWidth)
                    } else {
                        Text("—")
                            .font(.subheadline)
                            .foregroundStyle(brandPalette.textMutedColor)
                    }
                }
                .frame(maxWidth: .infinity, alignment: .leading)
            }

            Text(pointsLabel(part: part, fallbackMax: expectedPoints ?? 1))
                .font(.subheadline.monospacedDigit())
                .foregroundStyle(brandPalette.textColor)
                .frame(width: 96, alignment: .trailing)
        }
        .padding(.vertical, 6)
        Divider()
    }

    @ViewBuilder
    private func reviewStackedCard(
        leftNo: Int,
        leftItem: MatchingSideItem,
        chosen: (letter: String, item: MatchingSideItem)?,
        expected: (letter: String, item: MatchingSideItem)?,
        expectedPoints: Double?,
        part: PartResult?,
        showAnswerCol: Bool
    ) -> some View {
        let contentWidth = fixedWidth.map { max($0 - 72, 80) }

        VStack(alignment: .leading, spacing: 8) {
            HStack(alignment: .top, spacing: 6) {
                Text("\(OptionOrder.formatInteger(leftNo, locale: locale)).")
                    .font(.subheadline.weight(.bold).monospacedDigit())
                    .foregroundStyle(brandPalette.primaryTextColor)
                    .fixedSize()
                QuestionRichText(
                    document: RichHTMLParser.parse(leftItem.content),
                    assets: assets,
                    mode: .review,
                    formulaEngine: formulaEngine,
                    locale: locale,
                    fixedWidth: contentWidth
                )
            }

            HStack(alignment: .top, spacing: 6) {
                Text("\(QuestionStrings.text("question.youChoseCol", locale: locale)):")
                    .font(.caption.weight(.semibold))
                    .foregroundStyle(brandPalette.textMutedColor)
                    .padding(.top, 2)
                if let part {
                    PartOutcomeBadge(outcome: part.outcome, locale: locale)
                        .padding(.top, 2)
                }
                if let chosen {
                    rightChoiceLabel(chosen, fixedWidth: contentWidth)
                } else {
                    Text(QuestionStrings.text("question.notMatched", locale: locale))
                        .font(.subheadline)
                        .foregroundStyle(brandPalette.textMutedColor)
                }
            }

            if showAnswerCol {
                HStack(alignment: .top, spacing: 6) {
                    Text("\(QuestionStrings.text("question.answerCol", locale: locale)):")
                        .font(.caption.weight(.semibold))
                        .foregroundStyle(brandPalette.textMutedColor)
                        .padding(.top, 2)
                    if let expected {
                        rightChoiceLabel(expected, fixedWidth: contentWidth)
                    } else {
                        Text("—")
                            .font(.subheadline)
                            .foregroundStyle(brandPalette.textMutedColor)
                    }
                }
            }

            HStack(spacing: 6) {
                Text("\(QuestionStrings.text("question.pointsCol", locale: locale)):")
                    .font(.caption.weight(.semibold))
                    .foregroundStyle(brandPalette.textMutedColor)
                Text(pointsLabel(part: part, fallbackMax: expectedPoints ?? 1))
                    .font(.subheadline.monospacedDigit())
                    .foregroundStyle(brandPalette.textColor)
            }
        }
        .padding(.vertical, 6)
        .frame(maxWidth: .infinity, alignment: .leading)
        Divider()
    }

    private func rightChoiceLabel(
        _ choice: (letter: String, item: MatchingSideItem),
        fixedWidth: CGFloat?
    ) -> some View {
        HStack(alignment: .top, spacing: 6) {
            Text("\(choice.letter).")
                .font(.subheadline.weight(.bold))
                .foregroundStyle(brandPalette.primaryTextColor)
                .fixedSize()
            QuestionRichText(
                document: RichHTMLParser.parse(choice.item.content),
                assets: assets,
                mode: .review,
                formulaEngine: formulaEngine,
                locale: locale,
                fixedWidth: fixedWidth
            )
        }
    }

    private func pointsLabel(part: PartResult?, fallbackMax: Double) -> String {
        guard let earned = part?.earned else { return "—" }
        return QuestionStrings.pointsText(earned: earned, max: part?.max ?? fallbackMax, locale: locale)
    }
}
