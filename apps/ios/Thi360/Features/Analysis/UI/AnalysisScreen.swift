import SwiftUI

struct AnalysisScreen: View {
    @Bindable var viewModel: AnalysisViewModel
    let locale: AppLocale
    var showsNavigationTitle: Bool = true
    var showsPageHeader: Bool = false
    var showsBrandHeader: Bool = false
    var autoLoadOnAppear: Bool = true
    var fixedContentWidth: CGFloat? = nil
    var formulaEngine: any FormulaEngine = SwaTexFormulaEngine.shared
    let onOpenPrepare: (_ entitlementId: String) -> Void
    let onOpenReviewItem: (_ attemptId: String, _ itemId: String) -> Void
    let onOpenStorefront: (_ kindCode: String) -> Void
    var onGoMyExams: (() -> Void)? = nil
    var onReportAi: ((UUID) -> Void)? = nil

    @Environment(\.brandPalette) private var palette
    @Environment(\.statusPalette) private var statusPalette
    @Environment(\.horizontalSizeClass) private var horizontalSizeClass
    @Environment(\.shellWidth) private var shellWidth

    private var horizontalPadding: CGFloat {
        ScreenSpacing.horizontalPadding(horizontalSizeClass: horizontalSizeClass, shellWidth: shellWidth)
    }

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 16) {
                if showsBrandHeader {
                    BrandWordmarkHeader(locale: locale)
                }

                if showsPageHeader {
                    VStack(alignment: .leading, spacing: 6) {
                        Text(AnalysisStrings.text("analysis.pageTitle", locale: locale))
                            .font(.largeTitle.weight(.bold))
                            .foregroundStyle(palette.textColor)
                            .fixedSize(horizontal: false, vertical: true)
                            .accessibilityAddTraits(.isHeader)
                            .accessibilityIdentifier("analysis.heading")

                        Text(AnalysisStrings.text("analysis.subtitle", locale: locale))
                            .font(.subheadline)
                            .foregroundStyle(palette.textMutedColor)
                            .fixedSize(horizontal: false, vertical: true)
                            .accessibilityIdentifier("analysis.subtitle")
                    }
                }

                stateContent
            }
            .frame(maxWidth: 920, alignment: .leading)
            .padding(.horizontal, horizontalPadding)
            .padding(.vertical, 16)
            .frame(maxWidth: .infinity, alignment: .center)
        }
        .accessibilityIdentifier("analysis.scrollView")
        .background(palette.bgPageColor.ignoresSafeArea())
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier("analysis.screen")
        .modifier(AnalysisNavTitleModifier(
            enabled: showsNavigationTitle,
            title: AnalysisStrings.text("analysis.pageTitle", locale: locale)
        ))
        .onAppear {
            if autoLoadOnAppear {
                viewModel.onAppear()
            }
        }
        .onDisappear {
            if autoLoadOnAppear {
                viewModel.onDisappear()
            }
        }
        .onChange(of: locale) { _, _ in
            if autoLoadOnAppear {
                viewModel.handleLocaleChanged()
            }
        }
    }

    @ViewBuilder
    private var stateContent: some View {
        switch viewModel.state.loadState {
        case .loading:
            loadingSkeleton
                .transition(Motion.contentReplaceTransition)

        case .empty:
            emptyCard(model: nil)
                .transition(Motion.contentReplaceTransition)

        case let .failed(kind, canRetry, retryAfter):
            if kind == .offline {
                LoadStateView(
                    state: LoadState<Void>.failed(kind: .offline, canRetry: canRetry, retryAfter: retryAfter),
                    locale: locale,
                    onRetry: { viewModel.retry() }
                ) { _ in
                    EmptyView()
                }
                .accessibilityIdentifier("analysis.state.offline")
            } else {
                errorCard(canRetry: canRetry)
            }

        case let .loaded(model, _):
            if model.isEmpty {
                VStack(alignment: .leading, spacing: 16) {
                    if !model.filters.availableKinds.isEmpty {
                        filterBar(model.filters)
                    }
                    emptyCard(model: model)
                }
            } else {
                loadedContent(model)
            }
        }
    }

    private var loadingSkeleton: some View {
        let label = AnalysisStrings.text("analysis.loading", locale: locale)
        return VStack(alignment: .leading, spacing: 14) {
            HStack(spacing: 10) {
                ForEach(0..<3, id: \.self) { _ in
                    RoundedRectangle(cornerRadius: 10, style: .continuous)
                        .fill(palette.bgSurfaceColor)
                        .frame(height: 44)
                }
            }
            RoundedRectangle(cornerRadius: 14, style: .continuous)
                .fill(palette.bgSurfaceColor)
                .frame(height: 84)
            RoundedRectangle(cornerRadius: 14, style: .continuous)
                .fill(palette.bgSurfaceColor)
                .frame(height: 160)
            RoundedRectangle(cornerRadius: 14, style: .continuous)
                .fill(palette.bgSurfaceColor)
                .frame(height: 200)
        }
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(label)
        .accessibilityIdentifier("analysis.loading")
        .resultProbe(id: "analysis.loading", label: label)
    }

    private func emptyCard(model: PracticeAnalysisModel?) -> some View {
        let title = AnalysisStrings.text("analysis.empty.title", locale: locale)
        let desc = AnalysisStrings.text("analysis.empty.description", locale: locale)
        let ctaLabel = AnalysisStrings.text("analysis.empty.toMyExams", locale: locale)

        return VStack(spacing: 14) {
            ZStack {
                RoundedRectangle(cornerRadius: 16, style: .continuous)
                    .fill(palette.bgSubtleColor)
                    .frame(width: 56, height: 56)

                Image(systemName: "chart.line.uptrend.xyaxis")
                    .font(.system(size: 24, weight: .semibold))
                    .foregroundStyle(palette.textMutedColor)
            }
            .accessibilityHidden(true)

            Text(title)
                .font(.headline.weight(.bold))
                .foregroundStyle(palette.textColor)
                .multilineTextAlignment(.center)
                .fixedSize(horizontal: false, vertical: true)
                .accessibilityAddTraits(.isHeader)
                .resultProbe(id: "analysis.empty.title", label: title)

            Text(desc)
                .font(.subheadline)
                .foregroundStyle(palette.textMutedColor)
                .multilineTextAlignment(.center)
                .fixedSize(horizontal: false, vertical: true)
                .resultProbe(id: "analysis.empty.description", label: desc)

            if (model?.filters.availableKinds.isEmpty ?? true), let onGoMyExams {
                Button(action: onGoMyExams) {
                    Text(ctaLabel)
                        .font(.body.weight(.semibold))
                        .foregroundStyle(palette.onPrimaryColor)
                        .padding(.horizontal, 24)
                        .frame(minHeight: 44)
                        .background(
                            RoundedRectangle(cornerRadius: 12, style: .continuous)
                                .fill(palette.primaryFillColor)
                        )
                }
                .buttonStyle(.pressScale)
                .accessibilityIdentifier("analysis.empty.toMyExams")
                .resultProbe(
                    id: "analysis.empty.toMyExams",
                    label: ctaLabel,
                    isButton: true,
                    isEnabled: true,
                    action: onGoMyExams
                )
            }
        }
        .frame(maxWidth: .infinity)
        .padding(24)
        .background(
            RoundedRectangle(cornerRadius: 18, style: .continuous)
                .fill(palette.bgSurfaceColor)
        )
        .overlay(
            RoundedRectangle(cornerRadius: 18, style: .continuous)
                .strokeBorder(palette.borderColor, lineWidth: 1)
        )
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier("analysis.state.empty")
    }

    private func errorCard(canRetry: Bool) -> some View {
        let title = AnalysisStrings.text("analysis.error.title", locale: locale)
        let desc = AnalysisStrings.text("analysis.error.description", locale: locale)
        let retryLabel = AppStrings.common("common.retry", locale: locale)

        return VStack(spacing: 14) {
            Image(systemName: "exclamationmark.triangle")
                .font(.system(size: 30, weight: .semibold))
                .foregroundStyle(palette.dangerTextColor)
                .accessibilityHidden(true)

            Text(title)
                .font(.headline.weight(.bold))
                .foregroundStyle(palette.textColor)
                .multilineTextAlignment(.center)
                .fixedSize(horizontal: false, vertical: true)
                .accessibilityAddTraits(.isHeader)
                .resultProbe(id: "analysis.error.title", label: title)

            Text(desc)
                .font(.subheadline)
                .foregroundStyle(palette.textMutedColor)
                .multilineTextAlignment(.center)
                .fixedSize(horizontal: false, vertical: true)
                .resultProbe(id: "analysis.error.description", label: desc)

            if canRetry {
                Button {
                    viewModel.retry()
                } label: {
                    Text(retryLabel)
                        .font(.body.weight(.semibold))
                        .foregroundStyle(palette.onPrimaryColor)
                        .padding(.horizontal, 24)
                        .frame(minWidth: 120, minHeight: 44)
                        .background(
                            Capsule(style: .continuous)
                                .fill(palette.primaryFillColor)
                        )
                }
                .buttonStyle(.pressScale)
                .accessibilityIdentifier("analysis.error.retryButton")
                .resultProbe(
                    id: "analysis.error.retryButton",
                    label: retryLabel,
                    isButton: true,
                    isEnabled: true,
                    action: { viewModel.retry() }
                )
            }
        }
        .frame(maxWidth: .infinity)
        .padding(24)
        .background(
            RoundedRectangle(cornerRadius: 18, style: .continuous)
                .fill(palette.bgSurfaceColor)
        )
        .overlay(
            RoundedRectangle(cornerRadius: 18, style: .continuous)
                .strokeBorder(palette.borderColor, lineWidth: 1)
        )
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier("analysis.state.error")
    }

    private func loadedContent(_ model: PracticeAnalysisModel) -> some View {
        let isPreliminaryCommentary = viewModel.state.commentaryState.displayedOutput?.content.preliminary == true

        return VStack(alignment: .leading, spacing: 18) {
            filterBar(model.filters)

            summaryBanner(model)

            noticesSection(model.notices, focusItemsEmpty: model.focusItems.isEmpty)

            AiBlockView(
                state: viewModel.state.commentaryState,
                title: AnalysisStrings.text("analysis.commentary.title", locale: locale),
                titleBadge: isPreliminaryCommentary
                    ? AnalysisStrings.text("analysis.commentary.preliminaryBadge", locale: locale)
                    : nil,
                titleBadgeProbeId: isPreliminaryCommentary ? "analysis.commentary.preliminaryBadge" : nil,
                locale: locale,
                isOpen: true,
                showNoBenefitCard: true,
                probePrefix: "analysis.commentary",
                onCreate: { viewModel.retryCommentary() },
                onRetry: { viewModel.retryCommentary() },
                onOpen: { outputId in
                    viewModel.recordCommentaryViewIfNeeded(outputId: outputId)
                },
                onReport: onReportAi
            ) { output in
                AnalysisCommentaryContentView(
                    content: output.content,
                    locale: locale,
                    fixedWidth: fixedContentWidth,
                    formulaEngine: formulaEngine
                )
            }

            AnalysisFocusSectionView(
                model: model,
                locale: locale,
                onSelectSubject: { subjectId in
                    viewModel.selectSubject(subjectId)
                },
                onOpenReviewItem: onOpenReviewItem,
                onOpenPrepare: onOpenPrepare,
                onOpenStorefront: onOpenStorefront
            )

            AnalysisProgressChartView(
                points: model.progress,
                isWholeExamScope: model.isWholeExamScope,
                topicStats: model.topicStats,
                selectedTopicId: viewModel.state.selectedProgressTopicId,
                stability: model.stability,
                trend: model.trend,
                locale: locale,
                onSelectTopic: { topicId in
                    viewModel.selectProgressTopic(topicId)
                }
            )

            AnalysisStatsSectionView(
                model: model,
                locale: locale,
                onSelectSubject: { subjectId in
                    viewModel.selectSubject(subjectId)
                },
                onOpenReviewItem: onOpenReviewItem
            )
        }
        .opacity(viewModel.state.isRefreshingFilter ? 0.65 : 1.0)
        .animation(Motion.fast, value: viewModel.state.isRefreshingFilter)
        .accessibilityIdentifier("analysis.state.loaded")
    }

    private func filterBar(_ filters: AnalysisFilters) -> some View {
        let kindLabel = AnalysisStrings.text("analysis.filter.examKind", locale: locale)
        let scopeLabel = AnalysisStrings.text("analysis.filter.scope", locale: locale)
        let rangeLabel = AnalysisStrings.text("analysis.filter.range", locale: locale)
        let wholeExamLabel = AnalysisStrings.text("analysis.filter.wholeExam", locale: locale)

        let selectedKindTitle: String = {
            if let current = filters.availableKinds.first(where: { $0.code == filters.selectedKindCode }) {
                return current.code
            }
            return filters.selectedKindCode ?? "—"
        }()

        let selectedScopeTitle: String = {
            if let subjectId = filters.selectedSubjectItemId,
               let current = filters.availableSubjects.first(where: { $0.subjectItemId == subjectId })
            {
                return current.displayName(locale: locale)
            }
            return wholeExamLabel
        }()

        let selectedRangeTitle = filters.selectedRange.title(locale: locale)

        return WrappingHStackLayout(horizontalSpacing: 8, verticalSpacing: 8) {
            Menu {
                ForEach(filters.availableKinds) { kind in
                    Button {
                        viewModel.selectKind(kind.code)
                    } label: {
                        HStack {
                            Text(kind.displayName(locale: locale))
                            if kind.code == filters.selectedKindCode {
                                Image(systemName: "checkmark")
                            }
                        }
                    }
                }
            } label: {
                filterPillLabel(
                    field: kindLabel,
                    value: selectedKindTitle,
                    identifier: "analysis.filter.kind"
                )
            }
            .disabled(filters.availableKinds.isEmpty)

            Menu {
                Button {
                    viewModel.selectSubject(nil)
                } label: {
                    HStack {
                        Text(wholeExamLabel)
                        if filters.selectedSubjectItemId == nil {
                            Image(systemName: "checkmark")
                        }
                    }
                }
                ForEach(filters.availableSubjects) { subject in
                    Button {
                        viewModel.selectSubject(subject.subjectItemId)
                    } label: {
                        HStack {
                            Text(subject.displayName(locale: locale))
                            if subject.subjectItemId == filters.selectedSubjectItemId {
                                Image(systemName: "checkmark")
                            }
                        }
                    }
                }
            } label: {
                filterPillLabel(
                    field: scopeLabel,
                    value: selectedScopeTitle,
                    identifier: "analysis.filter.scope"
                )
            }

            Menu {
                ForEach(AnalysisRange.allCases) { range in
                    Button {
                        viewModel.selectRange(range)
                    } label: {
                        HStack {
                            Text(range.title(locale: locale))
                            if range == filters.selectedRange {
                                Image(systemName: "checkmark")
                            }
                        }
                    }
                }
            } label: {
                filterPillLabel(
                    field: rangeLabel,
                    value: selectedRangeTitle,
                    identifier: "analysis.filter.range"
                )
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier("analysis.filterBar")
    }

    private func filterPillLabel(field: String, value: String, identifier: String) -> some View {
        HStack(spacing: 6) {
            VStack(alignment: .leading, spacing: 1) {
                Text(field)
                    .font(.caption2)
                    .foregroundStyle(palette.textMutedColor)
                Text(value)
                    .font(.subheadline.weight(.semibold))
                    .foregroundStyle(palette.textColor)
                    .lineLimit(1)
            }
            Image(systemName: "chevron.down")
                .font(.caption2.weight(.semibold))
                .foregroundStyle(palette.textMutedColor)
                .accessibilityHidden(true)
        }
        .padding(.horizontal, 12)
        .padding(.vertical, 6)
        .frame(minHeight: 44)
        .background(
            RoundedRectangle(cornerRadius: 12, style: .continuous)
                .fill(palette.bgSurfaceColor)
        )
        .overlay(
            RoundedRectangle(cornerRadius: 12, style: .continuous)
                .strokeBorder(palette.borderColor, lineWidth: 1)
        )
        .accessibilityElement(children: .combine)
        .accessibilityLabel("\(field): \(value)")
        .accessibilityIdentifier(identifier)
        .resultProbe(id: identifier, label: "\(field): \(value)", value: value)
    }

    private func summaryBanner(_ model: PracticeAnalysisModel) -> some View {
        let headline = AnalysisFormat.summaryHeadline(model: model, locale: locale)

        return VStack(alignment: .leading, spacing: 8) {
            Text(headline)
                .font(.subheadline.weight(.semibold).monospacedDigit())
                .foregroundStyle(palette.textColor)
                .fixedSize(horizontal: false, vertical: true)
                .resultProbe(id: "analysis.summary.headline", label: headline)

            if let scopeLabel = model.scopeLabel {
                WrappingHStackLayout(horizontalSpacing: 8, verticalSpacing: 6) {
                    AnalysisLabelBadge(code: scopeLabel.code, locale: locale)
                    if let scopeLevel = model.level {
                        AnalysisLevelChipView(
                            level: scopeLevel,
                            includeInterval: true,
                            locale: locale,
                            probeId: "analysis.summary.level"
                        )
                    }
                }
                if let summary = AnalysisFormat.missingSummary(for: scopeLabel, locale: locale) {
                    AnalysisMissingSummaryView(
                        summary: summary,
                        locale: locale,
                        probePrefix: "analysis.summary.missing"
                    )
                }
            } else if !model.isWholeExamScope, let scopeLevel = model.level {
                AnalysisLevelChipView(
                    level: scopeLevel,
                    includeInterval: true,
                    locale: locale,
                    probeId: "analysis.summary.level"
                )
            }

            if model.isWholeExamScope, let examLevel = model.examLevel {
                examLevelSummaryRow(examLevel)
            }

            if let scopePlan = model.practicePlan,
               scopePlan.kind == .practice,
               !model.focusItems.isEmpty
            {
                AnalysisPracticePlanRow(
                    plan: scopePlan,
                    locale: locale,
                    probeId: "analysis.summary.practicePlan"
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
        .accessibilityIdentifier("analysis.summary.card")
    }

    @ViewBuilder
    private func examLevelSummaryRow(_ examLevel: AnalysisExamLevel) -> some View {
        if examLevel.level.code == .notEnough {
            let title = AnalysisStrings.text("analysis.examLevel.notEnough", locale: locale)
            let subjectNames = examLevel.missingSubjects.map { $0.displayName(locale: locale) }
            let missingSuffix: String? = subjectNames.isEmpty
                ? nil
                : AnalysisStrings.text(
                    "analysis.examLevel.missingSubjects",
                    locale: locale,
                    replacements: ["subjects": subjectNames.joined(separator: ", ")]
                )
            let fullLine = [title, missingSuffix].compactMap { $0 }.joined(separator: " · ")

            WrappingHStackLayout(horizontalSpacing: 6, verticalSpacing: 4) {
                Text(title)
                    .font(.caption.weight(.semibold))
                    .foregroundStyle(palette.textColor)
                    .fixedSize(horizontal: false, vertical: true)

                if let missingSuffix {
                    Text("· \(missingSuffix)")
                        .font(.caption)
                        .foregroundStyle(palette.textSecondaryColor)
                        .fixedSize(horizontal: false, vertical: true)
                }
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            .accessibilityIdentifier("analysis.summary.examLevel")
            .resultProbe(id: "analysis.summary.examLevel", label: fullLine, value: "NOT_ENOUGH")
        } else {
            let label = AnalysisStrings.text("analysis.examLevel.label", locale: locale)
            WrappingHStackLayout(horizontalSpacing: 8, verticalSpacing: 6) {
                Text("\(label):")
                    .font(.caption.weight(.semibold))
                    .foregroundStyle(palette.textColor)
                AnalysisLevelChipView(
                    level: examLevel.level,
                    includeInterval: true,
                    locale: locale,
                    probeId: "analysis.summary.examLevel"
                )
            }
            .frame(maxWidth: .infinity, alignment: .leading)
        }
    }

    @ViewBuilder
    private func noticesSection(_ notices: [AnalysisNotice], focusItemsEmpty: Bool) -> some View {
        let messages = notices.compactMap { notice -> (id: String, text: String)? in
            guard notice.code != .noScoredAttempts, notice.code != .noHighlightNeedsWork else {
                return nil
            }
            if notice.code == .notEnoughData && focusItemsEmpty {
                return nil
            }
            guard let text = AnalysisFormat.noticeText(notice, locale: locale) else { return nil }
            return (notice.rawCode, text)
        }

        if !messages.isEmpty {
            VStack(alignment: .leading, spacing: 8) {
                ForEach(messages, id: \.id) { entry in
                    HStack(alignment: .top, spacing: 8) {
                        Image(systemName: "info.circle.fill")
                            .font(.subheadline)
                            .foregroundStyle(statusPalette.infoColor)
                            .padding(.top, 1)
                            .accessibilityHidden(true)

                        Text(entry.text)
                            .font(.footnote.weight(.medium))
                            .foregroundStyle(palette.textColor)
                            .fixedSize(horizontal: false, vertical: true)
                            .resultProbe(id: "analysis.notice.\(entry.id)", label: entry.text)
                    }
                    .padding(12)
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .background(
                        RoundedRectangle(cornerRadius: 12, style: .continuous)
                            .fill(statusPalette.infoBgColor)
                    )
                    .overlay(
                        RoundedRectangle(cornerRadius: 12, style: .continuous)
                            .strokeBorder(statusPalette.infoColor.opacity(0.4), lineWidth: 1)
                    )
                }
            }
        }
    }
}

private struct AnalysisNavTitleModifier: ViewModifier {
    let enabled: Bool
    let title: String

    func body(content: Content) -> some View {
        if enabled {
            content
                .navigationTitle(title)
                .navigationBarTitleDisplayMode(.inline)
        } else {
            content
        }
    }
}
