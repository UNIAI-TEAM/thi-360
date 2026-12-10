import SwiftUI

struct AnalysisLabelBadge: View {
    let code: AnalysisLabelCode
    let locale: AppLocale

    @Environment(\.brandPalette) private var palette
    @Environment(\.statusPalette) private var statusPalette

    private var colors: (fg: Color, bg: Color) {
        switch code {
        case .strength:
            (statusPalette.successColor, statusPalette.successBgColor)
        case .needsWork:
            (statusPalette.warningColor, statusPalette.warningBgColor)
        case .neutral:
            (statusPalette.infoColor, statusPalette.infoBgColor)
        case .notEnough, .noData:
            (palette.textMutedColor, palette.bgSubtleColor)
        }
    }

    var body: some View {
        let title = AnalysisFormat.labelTitle(code, locale: locale)
        Text(title)
            .font(.caption.weight(.semibold))
            .foregroundStyle(colors.fg)
            .padding(.horizontal, 10)
            .padding(.vertical, 4)
            .background(Capsule().fill(colors.bg))
            .fixedSize(horizontal: false, vertical: true)
    }
}

struct AnalysisFocusSectionView: View {
    let model: PracticeAnalysisModel
    let locale: AppLocale
    let onSelectSubject: (String) -> Void
    let onOpenReviewItem: (_ attemptId: String, _ itemId: String) -> Void
    let onOpenPrepare: (_ entitlementId: String) -> Void
    let onOpenStorefront: (_ kindCode: String) -> Void

    @Environment(\.brandPalette) private var palette
    @Environment(\.statusPalette) private var statusPalette
    @State private var expandedBasisFocusIds: Set<String> = []
    @State private var expandedMissingStrandScopeIds: Set<String> = []

    var body: some View {
        VStack(alignment: .leading, spacing: 20) {
            focusSection
            strengthsSection
        }
    }

    private var focusSection: some View {
        let heading = AnalysisStrings.text("analysis.section.focus", locale: locale)
        let entries = AnalysisFocusDisplayBuilder.build(
            focusItems: model.focusItems,
            isWholeExamScope: model.isWholeExamScope,
            locale: locale
        )
        let subjectMissingSummary: AnalysisMissingSummary? = (!model.isWholeExamScope)
            ? model.scopeLabel.flatMap { AnalysisFormat.missingSummary(for: $0, locale: locale) }
            : nil

        return VStack(alignment: .leading, spacing: 12) {
            sectionHeading(heading, probeId: "analysis.focus.heading")

            if let subjectMissingSummary {
                missingSubjectScopeCard(summary: subjectMissingSummary)
            }

            if entries.isEmpty {
                if subjectMissingSummary == nil {
                    emptyFocusCard
                }
            } else {
                ForEach(entries) { entry in
                    switch entry {
                    case let .standalone(item):
                        focusItemCard(
                            item,
                            showSubjectLink: model.isWholeExamScope && item.kind == .subject
                        )

                    case let .subjectTopicGroup(subjectItemId, subjectName, items):
                        subjectTopicGroupCard(
                            subjectItemId: subjectItemId,
                            subjectName: subjectName,
                            items: items
                        )
                    }
                }
            }
        }
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier("analysis.focus.section")
    }

    private var emptyFocusCard: some View {
        let hasNotEnoughNotice = model.notices.contains(where: { $0.code == .notEnoughData })
        let missingSubjects = model.isWholeExamScope
            ? model.subjectStats.filter { $0.label.code == .notEnough && $0.attemptCount > 0 }
            : []

        return VStack(alignment: .leading, spacing: 10) {
            if hasNotEnoughNotice {
                AnalysisLabelBadge(code: .notEnough, locale: locale)

                if !missingSubjects.isEmpty {
                    let leadText = AnalysisStrings.text("analysis.missing.lead", locale: locale)
                    Text(leadText)
                        .font(.subheadline)
                        .foregroundStyle(palette.textSecondaryColor)
                        .fixedSize(horizontal: false, vertical: true)
                        .resultProbe(id: "analysis.focus.notEnoughLead", label: leadText)

                    VStack(alignment: .leading, spacing: 8) {
                        ForEach(missingSubjects) { row in
                            if let summary = AnalysisFormat.missingSummary(for: row.label, locale: locale) {
                                missingSubjectRowButton(row: row, summary: summary)
                            }
                        }
                    }
                } else {
                    let fallback = AnalysisStrings.text("analysis.notice.notEnoughData", locale: locale)
                    Text(fallback)
                        .font(.subheadline)
                        .foregroundStyle(palette.textSecondaryColor)
                        .fixedSize(horizontal: false, vertical: true)
                        .resultProbe(id: "analysis.focus.empty", label: fallback)
                }
            } else {
                let message = AnalysisStrings.text("analysis.notice.noHighlightNeedsWork", locale: locale)
                Text(message)
                    .font(.subheadline)
                    .foregroundStyle(palette.textSecondaryColor)
                    .fixedSize(horizontal: false, vertical: true)
                    .resultProbe(id: "analysis.focus.empty", label: message)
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

    private func missingSubjectRowButton(
        row: AnalysisSubjectRow,
        summary: AnalysisMissingSummary
    ) -> some View {
        let name = row.displayName(locale: locale)
        let probeId = "analysis.focus.missingSubject.\(row.subjectItemId)"
        let probeLabel = [name, summary.haveText, summary.needText]
            .compactMap { $0 }
            .joined(separator: " · ")

        return Button {
            onSelectSubject(row.subjectItemId)
        } label: {
            VStack(alignment: .leading, spacing: 6) {
                HStack(alignment: .center, spacing: 8) {
                    Text(name)
                        .font(.subheadline.weight(.bold))
                        .foregroundStyle(palette.textColor)
                        .fixedSize(horizontal: false, vertical: true)

                    Spacer(minLength: 4)

                    Image(systemName: "chevron.right")
                        .font(.caption.weight(.semibold))
                        .foregroundStyle(palette.textMutedColor)
                        .accessibilityHidden(true)
                }

                AnalysisMissingSummaryView(
                    summary: summary,
                    locale: locale,
                    probePrefix: probeId
                )
            }
            .padding(12)
            .frame(maxWidth: .infinity, minHeight: 44, alignment: .leading)
            .background(
                RoundedRectangle(cornerRadius: 10, style: .continuous)
                    .fill(palette.bgSubtleColor)
            )
            .overlay(
                RoundedRectangle(cornerRadius: 10, style: .continuous)
                    .strokeBorder(palette.borderColor, lineWidth: 1)
            )
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityIdentifier(probeId)
        .resultProbe(
            id: probeId,
            label: probeLabel,
            value: row.subjectItemId,
            isButton: true,
            isEnabled: true,
            action: { onSelectSubject(row.subjectItemId) }
        )
    }

    private func missingSubjectScopeCard(summary: AnalysisMissingSummary) -> some View {
        let scopeKey = model.filters.selectedSubjectItemId ?? "scope"
        let isStrandsExpanded = summary.expandsStrandsByDefault
            || expandedMissingStrandScopeIds.contains(scopeKey)

        return VStack(alignment: .leading, spacing: 10) {
            AnalysisLabelBadge(code: .notEnough, locale: locale)

            AnalysisMissingSummaryView(
                summary: summary,
                locale: locale,
                probePrefix: "analysis.focus.missingScope"
            )

            if !summary.strands.isEmpty {
                if !summary.expandsStrandsByDefault {
                    let toggleLabel = AnalysisFormat.toggleStrandsTitle(
                        count: summary.strands.count,
                        expanded: isStrandsExpanded,
                        locale: locale
                    )
                    Button {
                        toggleMissingStrands(scopeKey: scopeKey)
                    } label: {
                        HStack(spacing: 6) {
                            Text(toggleLabel)
                                .font(.subheadline.weight(.semibold))
                            Image(systemName: isStrandsExpanded ? "chevron.up" : "chevron.down")
                                .font(.caption.weight(.semibold))
                                .accessibilityHidden(true)
                        }
                        .foregroundStyle(palette.primaryTextColor)
                        .frame(minHeight: 44, alignment: .leading)
                        .contentShape(Rectangle())
                    }
                    .buttonStyle(.plain)
                    .accessibilityIdentifier("analysis.focus.missingStrands.toggle")
                    .resultProbe(
                        id: "analysis.focus.missingStrands.toggle",
                        label: toggleLabel,
                        value: isStrandsExpanded ? "expanded" : "collapsed",
                        isButton: true,
                        isEnabled: true,
                        action: { toggleMissingStrands(scopeKey: scopeKey) }
                    )
                }

                if isStrandsExpanded {
                    VStack(alignment: .leading, spacing: 6) {
                        ForEach(Array(summary.strands.enumerated()), id: \.element.id) { idx, strand in
                            HStack(alignment: .firstTextBaseline, spacing: 6) {
                                Text("•")
                                    .font(.caption.weight(.bold))
                                    .foregroundStyle(palette.textMutedColor)
                                    .accessibilityHidden(true)

                                Text(strand.lineText)
                                    .font(.caption.monospacedDigit())
                                    .foregroundStyle(palette.textSecondaryColor)
                                    .fixedSize(horizontal: false, vertical: true)
                            }
                            .frame(maxWidth: .infinity, alignment: .leading)
                            .accessibilityIdentifier("analysis.focus.missingStrands.item.\(idx)")
                            .resultProbe(
                                id: "analysis.focus.missingStrands.item.\(idx)",
                                label: strand.lineText,
                                value: strand.strandKey
                            )
                        }
                    }
                    .padding(.top, 2)
                }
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

    private func toggleMissingStrands(scopeKey: String) {
        if expandedMissingStrandScopeIds.contains(scopeKey) {
            expandedMissingStrandScopeIds.remove(scopeKey)
        } else {
            expandedMissingStrandScopeIds.insert(scopeKey)
        }
    }

    private func subjectTopicGroupCard(
        subjectItemId: String,
        subjectName: String,
        items: [AnalysisFocusItem]
    ) -> some View {
        let viewSubjectLabel = AnalysisStrings.text(
            "analysis.focus.viewSubjectAnalysis",
            locale: locale,
            replacements: ["subject": subjectName]
        )

        return VStack(alignment: .leading, spacing: 12) {
            WrappingHStackLayout(horizontalSpacing: 10, verticalSpacing: 6) {
                Text(subjectName)
                    .font(.subheadline.weight(.bold))
                    .foregroundStyle(palette.textColor)
                    .fixedSize(horizontal: false, vertical: true)
                    .accessibilityAddTraits(.isHeader)
                    .accessibilityIdentifier("analysis.focus.groupHeader.\(subjectItemId)")
                    .resultProbe(
                        id: "analysis.focus.groupHeader.\(subjectItemId)",
                        label: subjectName,
                        value: "noLabel"
                    )

                Button {
                    onSelectSubject(subjectItemId)
                } label: {
                    HStack(spacing: 4) {
                        Text(viewSubjectLabel)
                            .font(.caption.weight(.semibold))
                        Image(systemName: "arrow.right")
                            .font(.caption2.weight(.semibold))
                            .accessibilityHidden(true)
                    }
                    .foregroundStyle(palette.primaryTextColor)
                    .frame(minHeight: 44)
                    .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .accessibilityIdentifier("analysis.focus.viewSubject.\(subjectItemId)")
                .resultProbe(
                    id: "analysis.focus.viewSubject.\(subjectItemId)",
                    label: viewSubjectLabel,
                    isButton: true,
                    isEnabled: true,
                    action: { onSelectSubject(subjectItemId) }
                )
            }
            .frame(maxWidth: .infinity, alignment: .leading)

            ForEach(items) { item in
                focusItemCard(item, showSubjectLink: false)
            }
        }
        .padding(14)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(
            RoundedRectangle(cornerRadius: 14, style: .continuous)
                .fill(palette.bgSubtleColor)
        )
        .overlay(
            RoundedRectangle(cornerRadius: 14, style: .continuous)
                .strokeBorder(palette.borderColor, lineWidth: 1)
        )
    }

    private func focusItemCard(_ item: AnalysisFocusItem, showSubjectLink: Bool) -> some View {
        let title = item.primaryTitle(locale: locale)
        let evidence = focusEvidenceText(item)
        let itemProbe = "analysis.focus.item.\(item.targetId)"

        return VStack(alignment: .leading, spacing: 12) {
            WrappingHStackLayout(horizontalSpacing: 8, verticalSpacing: 6) {
                Text(title)
                    .font(.body.weight(.bold))
                    .foregroundStyle(palette.textColor)
                    .fixedSize(horizontal: false, vertical: true)
                    .accessibilityAddTraits(.isHeader)
                    .resultProbe(id: "\(itemProbe).title", label: title)

                AnalysisLabelBadge(code: item.label.code, locale: locale)
                    .resultProbe(
                        id: "\(itemProbe).label",
                        label: AnalysisFormat.labelTitle(item.label.code, locale: locale)
                    )

                if let itemLevel = item.level {
                    AnalysisLevelChipView(
                        level: itemLevel,
                        includeInterval: true,
                        locale: locale,
                        probeId: "\(itemProbe).level"
                    )
                }
            }
            .frame(maxWidth: .infinity, alignment: .leading)

            Text(evidence)
                .font(.subheadline.monospacedDigit())
                .foregroundStyle(palette.textSecondaryColor)
                .fixedSize(horizontal: false, vertical: true)
                .resultProbe(id: "\(itemProbe).evidence", label: evidence)

            if let plan = item.practicePlan {
                AnalysisPracticePlanRow(
                    plan: plan,
                    locale: locale,
                    probeId: "\(itemProbe).practicePlan"
                )
            }

            if !item.basisItems.isEmpty {
                basisItemsBlock(for: item, itemProbe: itemProbe)
            }

            if let suggestions = item.suggestions {
                suggestionsBlock(
                    suggestions: suggestions,
                    fallbackKindCode: model.filters.selectedKindCode ?? "",
                    itemProbe: itemProbe
                )
            }

            if showSubjectLink {
                let subjectName = item.subjectDisplayName(locale: locale)
                let viewSubjectLabel = AnalysisStrings.text(
                    "analysis.focus.viewSubjectAnalysis",
                    locale: locale,
                    replacements: ["subject": subjectName]
                )
                Button {
                    onSelectSubject(item.subjectItemId)
                } label: {
                    HStack(spacing: 6) {
                        Text(viewSubjectLabel)
                            .font(.subheadline.weight(.semibold))
                        Image(systemName: "arrow.right")
                            .font(.caption.weight(.semibold))
                            .accessibilityHidden(true)
                    }
                    .foregroundStyle(palette.primaryTextColor)
                    .frame(minHeight: 44, alignment: .leading)
                    .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .accessibilityIdentifier("analysis.focus.viewSubject.\(item.subjectItemId)")
                .resultProbe(
                    id: "analysis.focus.viewSubject.\(item.subjectItemId)",
                    label: viewSubjectLabel,
                    isButton: true,
                    isEnabled: true,
                    action: { onSelectSubject(item.subjectItemId) }
                )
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
        .accessibilityIdentifier(itemProbe)
    }

    private func basisItemsBlock(for item: AnalysisFocusItem, itemProbe: String) -> some View {
        let firstItem = item.basisItems[0]
        let isExpanded = expandedBasisFocusIds.contains(item.id)
        let viewRelatedLabel = AnalysisStrings.text("analysis.focus.viewRelatedQuestions", locale: locale)

        return VStack(alignment: .leading, spacing: 8) {
            WrappingHStackLayout(horizontalSpacing: 12, verticalSpacing: 4) {
                Button {
                    onOpenReviewItem(firstItem.attemptId, firstItem.itemId)
                } label: {
                    HStack(spacing: 6) {
                        Text(viewRelatedLabel)
                            .font(.subheadline.weight(.semibold))
                        Image(systemName: "arrow.right")
                            .font(.caption.weight(.semibold))
                            .accessibilityHidden(true)
                    }
                    .foregroundStyle(palette.primaryTextColor)
                    .frame(minHeight: 44, alignment: .leading)
                    .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .accessibilityIdentifier("\(itemProbe).basisPrimary")
                .resultProbe(
                    id: "\(itemProbe).basisPrimary",
                    label: viewRelatedLabel,
                    value: "\(firstItem.attemptId):\(firstItem.itemId)",
                    isButton: true,
                    isEnabled: true,
                    action: { onOpenReviewItem(firstItem.attemptId, firstItem.itemId) }
                )

                if item.basisItems.count > 1 {
                    let toggleLabel = AnalysisStrings.text(
                        isExpanded ? "analysis.focus.hideBasisList" : "analysis.focus.showBasisList",
                        locale: locale,
                        replacements: ["count": String(item.basisItems.count)]
                    )
                    Button {
                        if isExpanded {
                            expandedBasisFocusIds.remove(item.id)
                        } else {
                            expandedBasisFocusIds.insert(item.id)
                        }
                    } label: {
                        Text(toggleLabel)
                            .font(.caption.weight(.semibold))
                            .foregroundStyle(palette.textSecondaryColor)
                            .frame(minHeight: 44)
                            .contentShape(Rectangle())
                    }
                    .buttonStyle(.plain)
                    .accessibilityIdentifier("\(itemProbe).basisToggle")
                }
            }

            if isExpanded {
                VStack(alignment: .leading, spacing: 6) {
                    ForEach(Array(item.basisItems.prefix(10).enumerated()), id: \.element.id) { idx, basis in
                        Button {
                            onOpenReviewItem(basis.attemptId, basis.itemId)
                        } label: {
                            HStack(spacing: 8) {
                                Text(AnalysisFormat.formatShortDate(basis.answeredAt))
                                    .font(.caption2.weight(.semibold).monospacedDigit())
                                    .foregroundStyle(palette.textMutedColor)

                                Text(AnalysisFormat.outcomeTitle(basis.outcome, locale: locale))
                                    .font(.caption2.weight(.semibold))
                                    .foregroundStyle(outcomeColor(basis.outcome))

                                if let leaf = basis.leafSummary(locale: locale) {
                                    Text(leaf)
                                        .font(.caption)
                                        .foregroundStyle(palette.textColor)
                                        .lineLimit(1)
                                }

                                Spacer(minLength: 4)

                                Image(systemName: "chevron.right")
                                    .font(.caption2.weight(.semibold))
                                    .foregroundStyle(palette.textMutedColor)
                                    .accessibilityHidden(true)
                            }
                            .padding(.horizontal, 10)
                            .frame(minHeight: 44)
                            .background(
                                RoundedRectangle(cornerRadius: 8, style: .continuous)
                                    .fill(palette.bgSubtleColor)
                            )
                        }
                        .buttonStyle(.plain)
                        .accessibilityIdentifier("\(itemProbe).basis.\(idx)")
                    }
                }
            }
        }
    }

    private func suggestionsBlock(
        suggestions: AnalysisSuggestions,
        fallbackKindCode: String,
        itemProbe: String
    ) -> some View {
        let title = AnalysisStrings.text("analysis.suggestions.title", locale: locale)

        return VStack(alignment: .leading, spacing: 8) {
            Divider()
                .overlay(palette.borderColor)

            Text(title)
                .font(.footnote.weight(.bold))
                .foregroundStyle(palette.textColor)
                .accessibilityAddTraits(.isHeader)

            switch suggestions {
            case let .exams(items):
                VStack(alignment: .leading, spacing: 8) {
                    ForEach(Array(items.prefix(3).enumerated()), id: \.element.id) { idx, suggestion in
                        suggestionRow(suggestion, probeId: "\(itemProbe).suggestion.\(idx)")
                    }
                }

            case let .storefront(kindCode):
                let resolvedKind = kindCode.isEmpty ? fallbackKindCode : kindCode
                let emptyCopy = AnalysisStrings.text("analysis.suggestions.noEligibleExams", locale: locale)
                let linkCopy = AnalysisStrings.text("analysis.suggestions.browseStorefront", locale: locale)

                VStack(alignment: .leading, spacing: 8) {
                    Text(emptyCopy)
                        .font(.caption)
                        .foregroundStyle(palette.textSecondaryColor)
                        .fixedSize(horizontal: false, vertical: true)
                        .resultProbe(id: "\(itemProbe).storefrontEmpty", label: emptyCopy)

                    Button {
                        onOpenStorefront(resolvedKind)
                    } label: {
                        HStack(spacing: 6) {
                            Text(linkCopy)
                                .font(.subheadline.weight(.semibold))
                            Image(systemName: "arrow.up.right")
                                .font(.caption.weight(.semibold))
                                .accessibilityHidden(true)
                        }
                        .foregroundStyle(palette.primaryTextColor)
                        .padding(.horizontal, 12)
                        .frame(minHeight: 44)
                        .background(
                            RoundedRectangle(cornerRadius: 10, style: .continuous)
                                .fill(palette.primaryContainerColor)
                        )
                    }
                    .buttonStyle(.pressScale)
                    .accessibilityIdentifier("\(itemProbe).storefrontLink")
                    .resultProbe(
                        id: "\(itemProbe).storefrontLink",
                        label: linkCopy,
                        value: resolvedKind,
                        isButton: true,
                        isEnabled: true,
                        action: { onOpenStorefront(resolvedKind) }
                    )
                }
            }
        }
    }

    private func suggestionRow(_ suggestion: AnalysisSuggestion, probeId: String) -> some View {
        let scopeLabel = AnalysisFormat.scopeTitle(suggestion.scope, locale: locale)
        let remainingLabel = AnalysisStrings.text(
            "analysis.suggestions.remainingAttempts",
            locale: locale,
            replacements: ["count": String(suggestion.remainingAttempts)]
        )
        let expiryLabel = suggestion.expiresAt.map { date in
            AnalysisStrings.text(
                "analysis.suggestions.expiresAt",
                locale: locale,
                replacements: ["date": AnalysisFormat.formatFullDate(date)]
            )
        }
        let metaLine = [remainingLabel, expiryLabel].compactMap { $0 }.joined(separator: " · ")
        let actionLabel = AnalysisStrings.text("analysis.suggestions.startPractice", locale: locale)

        return HStack(alignment: .center, spacing: 10) {
            VStack(alignment: .leading, spacing: 4) {
                Text(scopeLabel)
                    .font(.caption2.weight(.semibold))
                    .foregroundStyle(palette.primaryTextColor)
                    .padding(.horizontal, 8)
                    .padding(.vertical, 2)
                    .background(Capsule().fill(palette.primaryContainerColor))

                Text(suggestion.title)
                    .font(.subheadline.weight(.semibold))
                    .foregroundStyle(palette.textColor)
                    .fixedSize(horizontal: false, vertical: true)

                Text(metaLine)
                    .font(.caption.monospacedDigit())
                    .foregroundStyle(palette.textMutedColor)
                    .fixedSize(horizontal: false, vertical: true)
            }
            .frame(maxWidth: .infinity, alignment: .leading)

            Button {
                onOpenPrepare(suggestion.entitlementId)
            } label: {
                Text(actionLabel)
                    .font(.subheadline.weight(.semibold))
                    .foregroundStyle(palette.onPrimaryColor)
                    .padding(.horizontal, 14)
                    .frame(minHeight: 44)
                    .background(
                        RoundedRectangle(cornerRadius: 10, style: .continuous)
                            .fill(palette.primaryFillColor)
                    )
            }
            .buttonStyle(.pressScale)
            .accessibilityIdentifier(probeId)
            .resultProbe(
                id: probeId,
                label: "\(suggestion.title) — \(actionLabel)",
                value: suggestion.entitlementId,
                isButton: true,
                isEnabled: true,
                action: { onOpenPrepare(suggestion.entitlementId) }
            )
        }
        .padding(10)
        .background(
            RoundedRectangle(cornerRadius: 10, style: .continuous)
                .fill(palette.bgSubtleColor)
        )
    }

    private var strengthsSection: some View {
        let heading = AnalysisStrings.text("analysis.section.strengths", locale: locale)

        return VStack(alignment: .leading, spacing: 12) {
            sectionHeading(heading, probeId: "analysis.strengths.heading")

            if model.strengthItems.isEmpty {
                let emptyText = AnalysisStrings.text("analysis.strengths.empty", locale: locale)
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
                    .resultProbe(id: "analysis.strengths.empty", label: emptyText)
            } else {
                ForEach(model.strengthItems) { item in
                    let title = item.displayTitle(isWholeExamScope: model.isWholeExamScope, locale: locale)
                    let evidence = AnalysisStrings.text(
                        "analysis.evidence.correctAcrossAttempts",
                        locale: locale,
                        replacements: [
                            "correct": String(item.correctCount),
                            "sample": String(item.sampleQuestionCount),
                            "attempts": String(item.sampleAttemptCount)
                        ]
                    )

                    VStack(alignment: .leading, spacing: 6) {
                        WrappingHStackLayout(horizontalSpacing: 8, verticalSpacing: 6) {
                            Text(title)
                                .font(.subheadline.weight(.bold))
                                .foregroundStyle(palette.textColor)
                                .fixedSize(horizontal: false, vertical: true)

                            AnalysisLabelBadge(code: item.label.code, locale: locale)

                            if let itemLevel = item.level {
                                AnalysisLevelChipView(
                                    level: itemLevel,
                                    includeInterval: true,
                                    locale: locale,
                                    probeId: "analysis.strength.\(item.id).level"
                                )
                            }
                        }
                        .frame(maxWidth: .infinity, alignment: .leading)

                        Text(evidence)
                            .font(.caption.monospacedDigit())
                            .foregroundStyle(palette.textSecondaryColor)
                            .fixedSize(horizontal: false, vertical: true)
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
                        id: "analysis.strength.\(item.id)",
                        label: "\(title) · \(evidence)"
                    )
                }
            }
        }
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier("analysis.strengths.section")
    }

    private func focusEvidenceText(_ item: AnalysisFocusItem) -> String {
        var base = AnalysisStrings.text(
            "analysis.evidence.correctAcrossAttempts",
            locale: locale,
            replacements: [
                "correct": String(item.correctCount),
                "sample": String(item.sampleQuestionCount),
                "attempts": String(item.sampleAttemptCount)
            ]
        )
        if item.partialCount > 0 {
            let partial = AnalysisStrings.text(
                "analysis.evidence.partialSuffix",
                locale: locale,
                replacements: ["partial": String(item.partialCount)]
            )
            base += " · \(partial)"
        }
        return base
    }

    private func outcomeColor(_ outcome: AnalysisBasisOutcome) -> Color {
        switch outcome {
        case .correct:
            statusPalette.successColor
        case .partial:
            statusPalette.warningColor
        case .wrong:
            palette.dangerTextColor
        case .blank:
            palette.textMutedColor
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
}
