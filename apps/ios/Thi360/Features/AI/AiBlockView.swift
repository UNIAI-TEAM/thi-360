import SwiftUI

struct AiBlockView<Content: Equatable & Sendable, BodyContent: View, HeaderAction: View>: View {
    let state: AiBlockState<Content>
    let title: String
    var titleBadge: String? = nil
    var titleBadgeProbeId: String? = nil
    let locale: AppLocale
    var isOpen: Bool = true
    var showNoBenefitCard: Bool = false
    var probePrefix: String = "ai.block"
    var onCreate: (() -> Void)? = nil
    var onRetry: (() -> Void)? = nil
    var onOpen: ((String) -> Void)? = nil
    var onReport: ((UUID) -> Void)? = nil
    @ViewBuilder let headerAction: () -> HeaderAction
    @ViewBuilder let content: (AiOutput<Content>) -> BodyContent

    @Environment(\.brandPalette) private var palette
    @Environment(\.statusPalette) private var statusPalette
    @State private var recordedOutputIds: Set<String> = []

    init(
        state: AiBlockState<Content>,
        title: String,
        titleBadge: String? = nil,
        titleBadgeProbeId: String? = nil,
        locale: AppLocale,
        isOpen: Bool = true,
        showNoBenefitCard: Bool = false,
        probePrefix: String = "ai.block",
        onCreate: (() -> Void)? = nil,
        onRetry: (() -> Void)? = nil,
        onOpen: ((String) -> Void)? = nil,
        onReport: ((UUID) -> Void)? = nil,
        @ViewBuilder headerAction: @escaping () -> HeaderAction = { EmptyView() },
        @ViewBuilder content: @escaping (AiOutput<Content>) -> BodyContent
    ) {
        self.state = state
        self.title = title
        self.titleBadge = titleBadge
        self.titleBadgeProbeId = titleBadgeProbeId
        self.locale = locale
        self.isOpen = isOpen
        self.showNoBenefitCard = showNoBenefitCard
        self.probePrefix = probePrefix
        self.onCreate = onCreate
        self.onRetry = onRetry
        self.onOpen = onOpen
        self.onReport = onReport
        self.headerAction = headerAction
        self.content = content
    }

    private var shouldRender: Bool {
        guard isOpen else { return false }
        switch state {
        case .hidden, .mediaUnsupported:
            return false
        case .noBenefit:
            return showNoBenefitCard
        case .creatable, .generating, .failed, .ready, .outdated, .paused, .notEnoughData, .unknown:
            return true
        }
    }

    var body: some View {
        if shouldRender {
            VStack(alignment: .leading, spacing: 12) {
                headerRow
                stateBody
            }
            .padding(14)
            .frame(maxWidth: .infinity, alignment: .leading)
            .background(
                RoundedRectangle(cornerRadius: 12, style: .continuous)
                    .fill(palette.bgSurfaceColor)
            )
            .overlay(
                RoundedRectangle(cornerRadius: 12, style: .continuous)
                    .strokeBorder(palette.borderStrongColor, lineWidth: 1)
            )
            .accessibilityElement(children: .contain)
            .accessibilityValue(accessibilityStatusLabel)
            .accessibilityIdentifier(probePrefix)
            .resultProbe(id: probePrefix, label: title, value: stateProbeValue)
            .onAppear {
                notifyOpenIfNeeded()
            }
            .onChange(of: state.displayedOutput?.id) { _, _ in
                notifyOpenIfNeeded()
            }
            .onChange(of: isOpen) { _, _ in
                notifyOpenIfNeeded()
            }
        }
    }

    private var headerRow: some View {
        HStack(alignment: .center, spacing: 8) {
            WrappingHStackLayout(horizontalSpacing: 8, verticalSpacing: 6) {
                HStack(spacing: 6) {
                    Image(systemName: "sparkles")
                        .font(.subheadline.weight(.semibold))
                        .foregroundStyle(palette.primaryTextColor)
                        .accessibilityHidden(true)

                    Text(title)
                        .font(.subheadline.weight(.bold))
                        .foregroundStyle(palette.primaryTextColor)
                        .fixedSize(horizontal: false, vertical: true)
                        .accessibilityAddTraits(.isHeader)
                        .resultProbe(id: "\(probePrefix).title", label: title)
                }

                if let titleBadge, !titleBadge.isEmpty {
                    let badgeId = titleBadgeProbeId ?? "\(probePrefix).titleBadge"
                    Text(titleBadge)
                        .font(.caption.weight(.semibold))
                        .foregroundStyle(palette.textSecondaryColor)
                        .padding(.horizontal, 8)
                        .padding(.vertical, 3)
                        .background(Capsule().fill(palette.bgSubtleColor))
                        .overlay(Capsule().strokeBorder(palette.borderColor, lineWidth: 1))
                        .fixedSize(horizontal: false, vertical: true)
                        .accessibilityIdentifier(badgeId)
                        .resultProbe(id: badgeId, label: titleBadge, value: "neutral")
                }

                if state.isUpdatingPrevious {
                    let updatingLabel = AiStrings.text("ai.status.updating", locale: locale)
                    HStack(spacing: 5) {
                        ProgressView()
                            .controlSize(.mini)
                            .tint(statusPalette.infoColor)
                        Text(updatingLabel)
                            .font(.caption.weight(.semibold))
                            .foregroundStyle(statusPalette.infoColor)
                    }
                    .padding(.horizontal, 8)
                    .padding(.vertical, 3)
                    .background(Capsule().fill(statusPalette.infoBgColor))
                    .accessibilityIdentifier("\(probePrefix).updatingBadge")
                    .resultProbe(id: "\(probePrefix).updatingBadge", label: updatingLabel)
                }

                if state.isFailedWithPrevious {
                    let failedLabel = AiStrings.text("ai.status.updateFailed", locale: locale)
                    HStack(spacing: 5) {
                        Image(systemName: "exclamationmark.circle")
                            .font(.caption2.weight(.semibold))
                            .accessibilityHidden(true)
                        Text(failedLabel)
                            .font(.caption.weight(.semibold))
                    }
                    .foregroundStyle(palette.dangerTextColor)
                    .padding(.horizontal, 8)
                    .padding(.vertical, 3)
                    .background(Capsule().fill(palette.dangerBgColor))
                    .accessibilityIdentifier("\(probePrefix).updateFailedBadge")
                    .resultProbe(id: "\(probePrefix).updateFailedBadge", label: failedLabel)
                }
            }
            .frame(maxWidth: .infinity, alignment: .leading)

            headerAction()
        }
    }

    @ViewBuilder
    private var stateBody: some View {
        switch state {
        case .hidden, .mediaUnsupported:
            EmptyView()

        case .creatable:
            let emptyLabel = AiStrings.text("ai.empty.creatable", locale: locale)
            let createLabel = AiStrings.text("ai.actions.create", locale: locale)
            VStack(alignment: .leading, spacing: 10) {
                Text(emptyLabel)
                    .font(.subheadline)
                    .foregroundStyle(palette.textSecondaryColor)
                    .fixedSize(horizontal: false, vertical: true)
                    .resultProbe(id: "\(probePrefix).creatableText", label: emptyLabel)

                if let onCreate {
                    Button(action: onCreate) {
                        HStack(spacing: 6) {
                            Image(systemName: "sparkles")
                                .font(.footnote.weight(.semibold))
                                .accessibilityHidden(true)
                            Text(createLabel)
                                .font(.subheadline.weight(.semibold))
                        }
                        .foregroundStyle(palette.primaryTextColor)
                        .padding(.horizontal, 14)
                        .frame(minHeight: 44)
                        .background(
                            RoundedRectangle(cornerRadius: 10, style: .continuous)
                                .fill(palette.primaryContainerStrongColor)
                        )
                        .contentShape(Rectangle())
                    }
                    .buttonStyle(.pressScale)
                    .accessibilityIdentifier("\(probePrefix).createButton")
                    .resultProbe(
                        id: "\(probePrefix).createButton",
                        label: createLabel,
                        isButton: true,
                        isEnabled: true,
                        action: onCreate
                    )
                }
            }

        case .generating(previous: .none):
            let generatingLabel = AiStrings.text("ai.status.generating", locale: locale)
            VStack(alignment: .leading, spacing: 10) {
                HStack(spacing: 8) {
                    ProgressView()
                        .tint(palette.primaryTextColor)
                    Text(generatingLabel)
                        .font(.subheadline.weight(.semibold))
                        .foregroundStyle(palette.textColor)
                        .resultProbe(id: "\(probePrefix).generatingLabel", label: generatingLabel)
                }

                VStack(alignment: .leading, spacing: 8) {
                    RoundedRectangle(cornerRadius: 6, style: .continuous)
                        .fill(palette.bgSubtleColor)
                        .frame(maxWidth: .infinity)
                        .frame(height: 14)
                    RoundedRectangle(cornerRadius: 6, style: .continuous)
                        .fill(palette.bgSubtleColor)
                        .frame(maxWidth: 260)
                        .frame(height: 14)
                    RoundedRectangle(cornerRadius: 6, style: .continuous)
                        .fill(palette.bgSubtleColor)
                        .frame(maxWidth: 200)
                        .frame(height: 14)
                }
                .accessibilityHidden(true)
            }
            .accessibilityIdentifier("\(probePrefix).generating")

        case .failed(_, previous: .none):
            let errorLabel = AiStrings.text("ai.status.serviceError", locale: locale)
            VStack(alignment: .leading, spacing: 10) {
                HStack(alignment: .top, spacing: 8) {
                    Image(systemName: "exclamationmark.circle")
                        .font(.subheadline.weight(.semibold))
                        .foregroundStyle(palette.dangerTextColor)
                        .padding(.top, 1)
                        .accessibilityHidden(true)
                    Text(errorLabel)
                        .font(.subheadline.weight(.semibold))
                        .foregroundStyle(palette.dangerTextColor)
                        .fixedSize(horizontal: false, vertical: true)
                        .resultProbe(id: "\(probePrefix).serviceErrorLabel", label: errorLabel)
                }
                .padding(.horizontal, 12)
                .padding(.vertical, 10)
                .frame(maxWidth: .infinity, alignment: .leading)
                .background(
                    RoundedRectangle(cornerRadius: 10, style: .continuous)
                        .fill(palette.dangerBgColor)
                )
                .overlay(
                    RoundedRectangle(cornerRadius: 10, style: .continuous)
                        .strokeBorder(palette.dangerTextColor.opacity(0.35), lineWidth: 1)
                )

                if let onRetry {
                    retryButton(action: onRetry)
                }
            }
            .accessibilityIdentifier("\(probePrefix).failed")

        case .paused:
            let pausedTitle = AiStrings.text("ai.status.paused", locale: locale)
            let pausedEmpty = AiStrings.text("ai.empty.paused", locale: locale)
            VStack(alignment: .leading, spacing: 4) {
                Text(pausedTitle)
                    .font(.subheadline.weight(.semibold))
                    .foregroundStyle(palette.textColor)
                    .fixedSize(horizontal: false, vertical: true)
                    .resultProbe(id: "\(probePrefix).pausedTitle", label: pausedTitle)
                Text(pausedEmpty)
                    .font(.caption)
                    .foregroundStyle(palette.textMutedColor)
                    .fixedSize(horizontal: false, vertical: true)
                    .resultProbe(id: "\(probePrefix).pausedSubtitle", label: pausedEmpty)
            }
            .accessibilityIdentifier("\(probePrefix).paused")

        case .noBenefit:
            let noBenefitTitle = AiStrings.text("ai.appStatus.noBenefit", locale: locale)
            let noBenefitSubtitle = AiStrings.text("ai.appStatus.noBenefitSubtitle", locale: locale)
            VStack(alignment: .leading, spacing: 4) {
                Text(noBenefitTitle)
                    .font(.subheadline.weight(.semibold))
                    .foregroundStyle(palette.textColor)
                    .fixedSize(horizontal: false, vertical: true)
                    .resultProbe(id: "\(probePrefix).noBenefitTitle", label: noBenefitTitle)
                Text(noBenefitSubtitle)
                    .font(.caption)
                    .foregroundStyle(palette.textMutedColor)
                    .fixedSize(horizontal: false, vertical: true)
                    .resultProbe(id: "\(probePrefix).noBenefitSubtitle", label: noBenefitSubtitle)
            }
            .accessibilityIdentifier("\(probePrefix).noBenefit")

        case .unknown:
            let message = UnknownDataStrings.updateToView(locale: locale)
            Text(message)
                .font(.subheadline)
                .foregroundStyle(palette.textSecondaryColor)
                .fixedSize(horizontal: false, vertical: true)
                .accessibilityIdentifier("\(probePrefix).unknown")
                .resultProbe(id: "\(probePrefix).unknown", label: message)

        case let .notEnoughData(reasons):
            let titleText = AiStrings.text("ai.status.notEnoughData", locale: locale)
            VStack(alignment: .leading, spacing: 6) {
                Text(titleText)
                    .font(.subheadline.weight(.semibold))
                    .foregroundStyle(palette.textColor)
                    .fixedSize(horizontal: false, vertical: true)
                    .resultProbe(id: "\(probePrefix).notEnoughDataTitle", label: titleText)

                ForEach(Array(reasons.enumerated()), id: \.offset) { idx, reason in
                    HStack(alignment: .top, spacing: 6) {
                        Text("•")
                            .font(.subheadline)
                            .foregroundStyle(palette.textSecondaryColor)
                        Text(verbatim: reason)
                            .font(.subheadline)
                            .foregroundStyle(palette.textSecondaryColor)
                            .fixedSize(horizontal: false, vertical: true)
                            .resultProbe(id: "\(probePrefix).notEnoughDataReason.\(idx)", label: reason)
                    }
                }
            }
            .accessibilityIdentifier("\(probePrefix).notEnoughData")

        case let .ready(output),
             let .generating(previous: .some(output)),
             let .failed(_, previous: .some(output)),
             let .outdated(previous: output, _):
            outputBody(output)
        }
    }

    private func outputBody(_ output: AiOutput<Content>) -> some View {
        let formattedTime = AiTimestampFormatter.format(date: output.createdAt, raw: output.createdAtRaw)
        let generatedAtText = AiStrings.text(
            "ai.generatedAt",
            locale: locale,
            replacements: ["timestamp": formattedTime]
        )

        return VStack(alignment: .leading, spacing: 12) {
            content(output)

            if output.underReview {
                let underReviewText = AiStrings.text("ai.underReview", locale: locale)
                HStack(alignment: .top, spacing: 8) {
                    Image(systemName: "info.circle")
                        .font(.footnote.weight(.semibold))
                        .foregroundStyle(statusPalette.warningColor)
                        .padding(.top, 1)
                        .accessibilityHidden(true)
                    Text(underReviewText)
                        .font(.caption.weight(.semibold))
                        .foregroundStyle(statusPalette.warningColor)
                        .fixedSize(horizontal: false, vertical: true)
                        .resultProbe(id: "\(probePrefix).underReview", label: underReviewText)
                }
                .padding(.horizontal, 12)
                .padding(.vertical, 8)
                .frame(maxWidth: .infinity, alignment: .leading)
                .background(
                    RoundedRectangle(cornerRadius: 10, style: .continuous)
                        .fill(statusPalette.warningBgColor)
                )
                .overlay(
                    RoundedRectangle(cornerRadius: 10, style: .continuous)
                        .strokeBorder(statusPalette.warningColor.opacity(0.45), lineWidth: 1)
                )
                .accessibilityIdentifier("\(probePrefix).underReview")
            }

            if state.isFailedWithPrevious, let onRetry {
                retryButton(action: onRetry)
            }

            Divider()
                .overlay(palette.borderColor)

            WrappingHStackLayout(horizontalSpacing: 12, verticalSpacing: 6) {
                Text(generatedAtText)
                    .font(.caption.monospacedDigit())
                    .foregroundStyle(palette.textMutedColor)
                    .fixedSize(horizontal: false, vertical: true)
                    .accessibilityIdentifier("\(probePrefix).generatedAt")
                    .resultProbe(id: "\(probePrefix).generatedAt", label: generatedAtText)

                AiFeedbackLink(
                    outputId: output.id,
                    locale: locale,
                    onReport: onReport
                )
            }
            .frame(maxWidth: .infinity, alignment: .leading)
        }
        .accessibilityIdentifier("\(probePrefix).output")
    }

    private func retryButton(action: @escaping () -> Void) -> some View {
        let retryLabel = AiStrings.text("ai.actions.retry", locale: locale)
        return Button(action: action) {
            HStack(spacing: 6) {
                Image(systemName: "arrow.clockwise")
                    .font(.footnote.weight(.semibold))
                    .accessibilityHidden(true)
                Text(retryLabel)
                    .font(.subheadline.weight(.semibold))
            }
            .foregroundStyle(palette.textColor)
            .padding(.horizontal, 14)
            .frame(minHeight: 44)
            .background(
                RoundedRectangle(cornerRadius: 10, style: .continuous)
                    .fill(palette.bgSubtleColor)
            )
            .overlay(
                RoundedRectangle(cornerRadius: 10, style: .continuous)
                    .strokeBorder(palette.borderStrongColor, lineWidth: 1)
            )
            .contentShape(Rectangle())
        }
        .buttonStyle(.pressScale)
        .accessibilityIdentifier("\(probePrefix).retryButton")
        .resultProbe(
            id: "\(probePrefix).retryButton",
            label: retryLabel,
            isButton: true,
            isEnabled: true,
            action: action
        )
    }

    private func notifyOpenIfNeeded() {
        guard shouldRender, let outputId = state.displayedOutput?.id, let onOpen else { return }
        guard !recordedOutputIds.contains(outputId) else { return }
        recordedOutputIds.insert(outputId)
        onOpen(outputId)
    }

    private var accessibilityStatusLabel: String {
        switch state {
        case .hidden, .creatable, .mediaUnsupported:
            ""
        case let .generating(previous):
            AiStrings.text(previous == nil ? "ai.status.generating" : "ai.status.updating", locale: locale)
        case let .failed(_, previous):
            AiStrings.text(previous == nil ? "ai.status.serviceError" : "ai.status.updateFailed", locale: locale)
        case .ready:
            AiStrings.text("ai.status.ready", locale: locale)
        case let .outdated(_, refresh):
            refresh == .create ? AiStrings.text("ai.status.updating", locale: locale) : ""
        case .paused:
            AiStrings.text("ai.status.paused", locale: locale)
        case .noBenefit:
            AiStrings.text("ai.appStatus.noBenefit", locale: locale)
        case .notEnoughData:
            AiStrings.text("ai.status.notEnoughData", locale: locale)
        case .unknown:
            UnknownDataStrings.updateToView(locale: locale)
        }
    }

    private var stateProbeValue: String {
        switch state {
        case .hidden: "Hidden"
        case .creatable: "Creatable"
        case .generating(previous: .none): "Generating"
        case .generating(previous: .some): "GeneratingWithPrevious"
        case .failed(_, previous: .none): "Failed"
        case .failed(_, previous: .some): "FailedWithPrevious"
        case .ready: "Ready"
        case let .outdated(_, refresh): "Outdated:\(refresh.rawValue)"
        case .paused: "Paused"
        case .noBenefit: "NoBenefit"
        case .mediaUnsupported: "MediaUnsupported"
        case .notEnoughData: "NotEnoughData"
        case .unknown: "Unknown"
        }
    }
}

struct AiAppStatusCardView: View {
    let status: AiAppStatus
    let locale: AppLocale
    var detail: String? = nil
    var onRetry: (() -> Void)? = nil

    @Environment(\.brandPalette) private var palette
    @Environment(\.statusPalette) private var statusPalette

    var body: some View {
        let titleText = status.title(locale: locale)
        let subtitleText = detail ?? status.defaultSubtitle(locale: locale)
        let cardId = "ai.appStatus.\(status.rawValue)"

        VStack(alignment: .leading, spacing: 8) {
            HStack(spacing: 8) {
                statusIcon
                Text(titleText)
                    .font(.subheadline.weight(.bold))
                    .foregroundStyle(titleColor)
                    .fixedSize(horizontal: false, vertical: true)
                    .accessibilityAddTraits(.isHeader)
                    .resultProbe(id: "\(cardId).title", label: titleText)
            }

            if let subtitleText, !subtitleText.isEmpty {
                Text(verbatim: subtitleText)
                    .font(.footnote)
                    .foregroundStyle(palette.textSecondaryColor)
                    .fixedSize(horizontal: false, vertical: true)
                    .resultProbe(id: "\(cardId).subtitle", label: subtitleText)
            }

            if status == .serviceError, let onRetry {
                let retryLabel = AiStrings.text("ai.actions.retry", locale: locale)
                Button(action: onRetry) {
                    HStack(spacing: 6) {
                        Image(systemName: "arrow.clockwise")
                            .font(.footnote.weight(.semibold))
                            .accessibilityHidden(true)
                        Text(retryLabel)
                            .font(.subheadline.weight(.semibold))
                    }
                    .foregroundStyle(palette.textColor)
                    .padding(.horizontal, 14)
                    .frame(minHeight: 44)
                    .background(
                        RoundedRectangle(cornerRadius: 10, style: .continuous)
                            .fill(palette.bgSurfaceColor)
                    )
                    .overlay(
                        RoundedRectangle(cornerRadius: 10, style: .continuous)
                            .strokeBorder(palette.borderStrongColor, lineWidth: 1)
                    )
                    .contentShape(Rectangle())
                }
                .buttonStyle(.pressScale)
                .accessibilityIdentifier("\(cardId).retryButton")
                .resultProbe(
                    id: "\(cardId).retryButton",
                    label: retryLabel,
                    isButton: true,
                    isEnabled: true,
                    action: onRetry
                )
            }
        }
        .padding(14)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(
            RoundedRectangle(cornerRadius: 12, style: .continuous)
                .fill(backgroundColor)
        )
        .overlay(
            RoundedRectangle(cornerRadius: 12, style: .continuous)
                .strokeBorder(borderColor, lineWidth: 1)
        )
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier(cardId)
        .resultProbe(id: cardId, label: titleText, value: status.rawValue)
    }

    @ViewBuilder
    private var statusIcon: some View {
        switch status {
        case .grading, .analyzing:
            ProgressView()
                .controlSize(.small)
                .tint(palette.primaryTextColor)
        case .notEnoughData:
            Image(systemName: "info.circle")
                .font(.subheadline.weight(.semibold))
                .foregroundStyle(statusPalette.infoColor)
                .accessibilityHidden(true)
        case .noBenefit:
            Image(systemName: "lock")
                .font(.subheadline.weight(.semibold))
                .foregroundStyle(palette.textSecondaryColor)
                .accessibilityHidden(true)
        case .paused:
            Image(systemName: "pause.circle")
                .font(.subheadline.weight(.semibold))
                .foregroundStyle(statusPalette.warningColor)
                .accessibilityHidden(true)
        case .serviceError:
            Image(systemName: "exclamationmark.circle")
                .font(.subheadline.weight(.semibold))
                .foregroundStyle(palette.dangerTextColor)
                .accessibilityHidden(true)
        }
    }

    private var titleColor: Color {
        switch status {
        case .serviceError:
            palette.dangerTextColor
        case .paused:
            statusPalette.warningColor
        case .notEnoughData:
            statusPalette.infoColor
        case .grading, .analyzing, .noBenefit:
            palette.textColor
        }
    }

    private var backgroundColor: Color {
        switch status {
        case .serviceError:
            palette.dangerBgColor
        case .paused:
            statusPalette.warningBgColor
        case .notEnoughData:
            statusPalette.infoBgColor
        case .grading, .analyzing, .noBenefit:
            palette.bgSubtleColor
        }
    }

    private var borderColor: Color {
        switch status {
        case .serviceError:
            palette.dangerTextColor.opacity(0.35)
        case .paused:
            statusPalette.warningColor.opacity(0.45)
        case .notEnoughData:
            statusPalette.infoColor.opacity(0.45)
        case .grading, .analyzing, .noBenefit:
            palette.borderColor
        }
    }
}

struct AiExplanationContentView: View {
    let content: AiExplanationContent
    let locale: AppLocale
    var fixedWidth: CGFloat? = nil
    var formulaEngine: any FormulaEngine = SwaTexFormulaEngine.shared

    @Environment(\.brandPalette) private var palette

    var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            switch content.outcome {
            case .wrong:
                if let whyCorrect = content.whyCorrect {
                    textSection(headingKey: "ai.explanation.sections.whyCorrect", body: whyCorrect)
                }
                if let whyChosenWrong = content.whyChosenWrong {
                    textSection(headingKey: "ai.explanation.sections.whyChosenWrong", body: whyChosenWrong)
                }
                partsBreakdown

            case .partial:
                partsBreakdown
                if let whyCorrect = content.whyCorrect {
                    textSection(headingKey: "ai.explanation.sections.whyCorrect", body: whyCorrect)
                }
                if let whyChosenWrong = content.whyChosenWrong {
                    textSection(headingKey: "ai.explanation.sections.whyChosenWrong", body: whyChosenWrong)
                }
                if let basis = content.basis {
                    textSection(headingKey: "ai.explanation.sections.basis", body: basis)
                }
                if let howToStart = content.howToStart {
                    textSection(headingKey: "ai.explanation.sections.howToStart", body: howToStart)
                }
                if let howToSolve = content.howToSolve {
                    textSection(headingKey: "ai.explanation.sections.howToSolve", body: howToSolve)
                }

            case .correct:
                if let basis = content.basis {
                    textSection(headingKey: "ai.explanation.sections.basis", body: basis)
                }
                partsBreakdown

            case .blank:
                if let howToStart = content.howToStart {
                    textSection(headingKey: "ai.explanation.sections.howToStart", body: howToStart)
                }
                if let howToSolve = content.howToSolve {
                    textSection(headingKey: "ai.explanation.sections.howToSolve", body: howToSolve)
                }
                partsBreakdown

            case .unknown:
                Text(UnknownDataStrings.updateToView(locale: locale))
                    .font(.subheadline)
                    .foregroundStyle(palette.textSecondaryColor)
                    .fixedSize(horizontal: false, vertical: true)
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
    }

    private func textSection(headingKey: String, body: String) -> some View {
        let heading = AiStrings.text(headingKey, locale: locale)
        return VStack(alignment: .leading, spacing: 4) {
            Text(heading)
                .font(.footnote.weight(.bold))
                .foregroundStyle(palette.textColor)
                .fixedSize(horizontal: false, vertical: true)
                .accessibilityAddTraits(.isHeader)

            AiText(
                text: body,
                locale: locale,
                fixedWidth: fixedWidth,
                formulaEngine: formulaEngine
            )
        }
        .frame(maxWidth: .infinity, alignment: .leading)
    }

    @ViewBuilder
    private var partsBreakdown: some View {
        if !content.parts.isEmpty {
            ForEach(AiExplanationContent.PartStatus.knownCases, id: \.self) { status in
                let group = content.parts.filter { $0.status == status }
                if !group.isEmpty {
                    let headingKey: String = {
                        switch status {
                        case .correct: "ai.explanation.sections.partsCorrect"
                        case .wrong: "ai.explanation.sections.partsWrong"
                        case .missing: "ai.explanation.sections.partsMissing"
                        case .unknown: "ai.explanation.sections.partsMissing"
                        }
                    }()
                    VStack(alignment: .leading, spacing: 6) {
                        Text(AiStrings.text(headingKey, locale: locale))
                            .font(.footnote.weight(.bold))
                            .foregroundStyle(palette.textColor)
                            .accessibilityAddTraits(.isHeader)

                        ForEach(group) { part in
                            VStack(alignment: .leading, spacing: 2) {
                                Text(verbatim: part.formattedLabel)
                                    .font(.footnote.weight(.semibold))
                                    .foregroundStyle(palette.textColor)
                                AiText(
                                    text: part.note,
                                    locale: locale,
                                    fixedWidth: fixedWidth,
                                    formulaEngine: formulaEngine
                                )
                            }
                        }
                    }
                    .frame(maxWidth: .infinity, alignment: .leading)
                }
            }
        }
    }
}
