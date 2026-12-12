import SwiftUI

struct AppealSheet: View {
    @Bindable var viewModel: AppealSheetViewModel
    let locale: AppLocale
    let onDismiss: () -> Void
    let onSubmitted: () -> Void

    @Environment(\.brandPalette) private var palette
    @Environment(\.statusPalette) private var statusPalette

    var body: some View {
        let title = ResultStrings.text("result.appeal.sheet.title", locale: locale)
        let closeTitle = AppStrings.common("common.close", locale: locale)

        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 16) {
                    noticesBlock
                    itemsSection
                    reasonSection
                    errorBannerIfNeeded
                    submitButton
                }
                .padding(16)
            }
            .background(palette.bgPageColor.ignoresSafeArea())
            .navigationTitle(title)
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button(closeTitle, action: onDismiss)
                        .disabled(viewModel.isSubmitting)
                        .accessibilityIdentifier("appeal.sheet.closeButton")
                }
            }
        }
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier("appeal.sheet")
        .task {
            await viewModel.loadItemsIfNeeded()
        }
    }

    private var noticesBlock: some View {
        let scoreMayChange = ResultStrings.text("result.appeal.notice.scoreMayChange", locale: locale)
        let anonymousGrading = ResultStrings.text("result.appeal.notice.anonymousGrading", locale: locale)

        return VStack(alignment: .leading, spacing: 8) {
            noticeRow(
                id: "appeal.notice.scoreMayChange",
                symbol: "info.circle.fill",
                text: scoreMayChange
            )
            noticeRow(
                id: "appeal.notice.anonymousGrading",
                symbol: "eye.slash.fill",
                text: anonymousGrading
            )
        }
        .padding(12)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(RoundedRectangle(cornerRadius: 12, style: .continuous).fill(statusPalette.warningBgColor))
        .overlay(RoundedRectangle(cornerRadius: 12, style: .continuous).strokeBorder(statusPalette.warningColor.opacity(0.45), lineWidth: 1))
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier("appeal.notices")
    }

    private func noticeRow(id: String, symbol: String, text: String) -> some View {
        HStack(alignment: .top, spacing: 8) {
            Image(systemName: symbol)
                .font(.footnote.weight(.semibold))
                .foregroundStyle(statusPalette.warningColor)
                .padding(.top, 2)
                .accessibilityHidden(true)

            Text(text)
                .font(.footnote.weight(.medium))
                .foregroundStyle(palette.textColor)
                .fixedSize(horizontal: false, vertical: true)
        }
        .accessibilityElement(children: .combine)
        .accessibilityIdentifier(id)
        .resultProbe(id: id, label: text)
    }

    private var itemsSection: some View {
        let sectionTitle = ResultStrings.text("result.appeal.sheet.selectItemsLabel", locale: locale)

        return VStack(alignment: .leading, spacing: 8) {
            Text(sectionTitle)
                .font(.subheadline.weight(.bold))
                .foregroundStyle(palette.textColor)
                .accessibilityAddTraits(.isHeader)
                .resultProbe(id: "appeal.items.label", label: sectionTitle)

            switch viewModel.itemsState {
            case .loading:
                HStack(spacing: 10) {
                    ProgressView()
                        .tint(palette.primaryTextColor)
                    Text(AppStrings.common("common.loading", locale: locale))
                        .font(.subheadline)
                        .foregroundStyle(palette.textMutedColor)
                }
                .padding(14)
                .frame(maxWidth: .infinity, alignment: .leading)
                .background(RoundedRectangle(cornerRadius: 12, style: .continuous).fill(palette.bgSurfaceColor))
                .accessibilityIdentifier("appeal.items.loading")

            case .empty:
                let emptyText = ResultStrings.text("result.appeal.sheet.noEligibleItems", locale: locale)
                Text(emptyText)
                    .font(.subheadline)
                    .foregroundStyle(palette.textMutedColor)
                    .padding(14)
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .background(RoundedRectangle(cornerRadius: 12, style: .continuous).fill(palette.bgSurfaceColor))
                    .accessibilityIdentifier("appeal.items.empty")
                    .resultProbe(id: "appeal.items.empty", label: emptyText)

            case .failed:
                let errorText = ResultStrings.text("result.appeal.sheet.itemsLoadError", locale: locale)
                let retryTitle = AppStrings.common("common.retry", locale: locale)
                VStack(alignment: .leading, spacing: 10) {
                    Text(errorText)
                        .font(.subheadline)
                        .foregroundStyle(palette.dangerTextColor)
                    Button(retryTitle) {
                        Task { await viewModel.loadItems() }
                    }
                    .font(.subheadline.weight(.semibold))
                    .foregroundStyle(palette.primaryTextColor)
                    .frame(minHeight: 44)
                    .accessibilityIdentifier("appeal.items.retryButton")
                    .resultProbe(
                        id: "appeal.items.retryButton",
                        label: retryTitle,
                        isButton: true,
                        isEnabled: true,
                        action: { Task { await viewModel.loadItems() } }
                    )
                }
                .padding(14)
                .frame(maxWidth: .infinity, alignment: .leading)
                .background(RoundedRectangle(cornerRadius: 12, style: .continuous).fill(palette.dangerBgColor))
                .accessibilityIdentifier("appeal.items.error")

            case let .loaded(items, _):
                VStack(spacing: 8) {
                    ForEach(items) { item in
                        selectableItemRow(item)
                    }
                }
            }
        }
    }

    private func selectableItemRow(_ item: AppealSelectableEssayItem) -> some View {
        let isSelected = viewModel.selectedItemIds.contains(item.itemId)
        let questionLabel = ResultStrings.text(
            "review.questionLabel",
            locale: locale,
            replacements: ["no": String(item.displayNo)]
        )
        let scoreLabel: String = {
            let maxStr = ResultFormat.formatScore(item.pointsMax, locale: locale)
            if let earned = item.earnedPoints {
                return ResultStrings.text(
                    "result.preliminary.itemScore",
                    locale: locale,
                    replacements: [
                        "points": ResultFormat.formatScore(earned, locale: locale),
                        "max": maxStr
                    ]
                )
            }
            return "— / \(maxStr)"
        }()
        let rowId = "appeal.item.\(item.itemId)"

        return Button {
            viewModel.toggleItem(item.itemId)
        } label: {
            HStack(spacing: 12) {
                Image(systemName: isSelected ? "checkmark.square.fill" : "square")
                    .font(.title3)
                    .foregroundStyle(isSelected ? palette.primaryFillColor : palette.textMutedColor)
                    .accessibilityHidden(true)

                Text(questionLabel)
                    .font(.body.weight(.semibold))
                    .foregroundStyle(palette.textColor)

                Spacer(minLength: 8)

                Text(scoreLabel)
                    .font(.subheadline.weight(.semibold).monospacedDigit())
                    .foregroundStyle(palette.textSecondaryColor)
            }
            .padding(.horizontal, 14)
            .padding(.vertical, 12)
            .frame(maxWidth: .infinity, minHeight: 48, alignment: .leading)
            .background(
                RoundedRectangle(cornerRadius: 12, style: .continuous)
                    .fill(isSelected ? palette.primaryContainerColor : palette.bgSurfaceColor)
            )
            .overlay(
                RoundedRectangle(cornerRadius: 12, style: .continuous)
                    .strokeBorder(isSelected ? palette.primaryFillColor : palette.borderColor, lineWidth: 1)
            )
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .disabled(viewModel.isSubmitting)
        .accessibilityAddTraits(isSelected ? [.isSelected] : [])
        .accessibilityLabel("\(questionLabel), \(scoreLabel)")
        .accessibilityIdentifier(rowId)
        .resultProbe(
            id: rowId,
            label: "\(questionLabel) · \(scoreLabel)",
            isButton: true,
            isEnabled: !viewModel.isSubmitting,
            isSelected: isSelected,
            action: { viewModel.toggleItem(item.itemId) }
        )
    }

    private var reasonSection: some View {
        let label = ResultStrings.text("result.appeal.sheet.reasonLabel", locale: locale)
        let placeholder = ResultStrings.text("result.appeal.sheet.reasonPlaceholder", locale: locale)
        let counterText = ResultStrings.text(
            "result.appeal.sheet.reasonCounter",
            locale: locale,
            replacements: [
                "count": String(viewModel.trimmedReasonLength),
                "max": String(AppealSheetViewModel.maxReasonLength)
            ]
        )

        return VStack(alignment: .leading, spacing: 8) {
            HStack {
                Text(label)
                    .font(.subheadline.weight(.bold))
                    .foregroundStyle(palette.textColor)
                Spacer()
                Text(counterText)
                    .font(.caption.monospacedDigit())
                    .foregroundStyle(
                        viewModel.trimmedReasonLength > AppealSheetViewModel.maxReasonLength
                            ? palette.dangerTextColor
                            : palette.textMutedColor
                    )
                    .accessibilityIdentifier("appeal.reason.counter")
                    .resultProbe(id: "appeal.reason.counter", label: counterText)
            }

            ZStack(alignment: .topLeading) {
                if viewModel.reason.isEmpty {
                    Text(placeholder)
                        .font(.body)
                        .foregroundStyle(palette.textMutedColor)
                        .padding(.horizontal, 12)
                        .padding(.vertical, 10)
                        .allowsHitTesting(false)
                }

                TextEditor(
                    text: Binding(
                        get: { viewModel.reason },
                        set: { viewModel.updateReason($0) }
                    )
                )
                .font(.body)
                .foregroundStyle(palette.textColor)
                .scrollContentBackground(.hidden)
                .frame(minHeight: 112)
                .padding(.horizontal, 8)
                .padding(.vertical, 4)
                .disabled(viewModel.isSubmitting)
                .accessibilityLabel(label)
                .accessibilityIdentifier("appeal.reason.input")
            }
            .background(RoundedRectangle(cornerRadius: 12, style: .continuous).fill(palette.bgSurfaceColor))
            .overlay(RoundedRectangle(cornerRadius: 12, style: .continuous).strokeBorder(palette.borderStrongColor, lineWidth: 1))
        }
    }

    @ViewBuilder
    private var errorBannerIfNeeded: some View {
        if let key = viewModel.validationErrorKey ?? viewModel.submitErrorKey {
            let message = ResultStrings.text(key, locale: locale)
            HStack(alignment: .top, spacing: 8) {
                Image(systemName: "exclamationmark.triangle.fill")
                    .font(.subheadline.weight(.semibold))
                    .foregroundStyle(palette.dangerTextColor)
                    .padding(.top, 2)
                    .accessibilityHidden(true)
                Text(message)
                    .font(.subheadline)
                    .foregroundStyle(palette.dangerTextColor)
                    .fixedSize(horizontal: false, vertical: true)
            }
            .padding(12)
            .frame(maxWidth: .infinity, alignment: .leading)
            .background(RoundedRectangle(cornerRadius: 12, style: .continuous).fill(palette.dangerBgColor))
            .overlay(RoundedRectangle(cornerRadius: 12, style: .continuous).strokeBorder(palette.dangerTextColor.opacity(0.45), lineWidth: 1))
            .accessibilityElement(children: .combine)
            .accessibilityIdentifier("appeal.error.banner")
            .resultProbe(id: "appeal.error.banner", label: message)
        }
    }

    private var submitButton: some View {
        let submitTitle = ResultStrings.text("result.appeal.sheet.submitButton", locale: locale)

        return Button {
            Task {
                if await viewModel.submit() {
                    onSubmitted()
                }
            }
        } label: {
            HStack(spacing: 8) {
                if viewModel.isSubmitting {
                    ProgressView()
                        .tint(palette.onPrimaryColor)
                }
                Text(submitTitle)
                    .font(.body.weight(.semibold))
                    .foregroundStyle(palette.onPrimaryColor)
            }
            .frame(maxWidth: .infinity, minHeight: 48)
            .padding(.horizontal, 16)
            .background(RoundedRectangle(cornerRadius: 12, style: .continuous).fill(palette.primaryFillColor))
            .opacity(viewModel.isSubmitting ? 0.7 : 1.0)
            .contentShape(Rectangle())
        }
        .buttonStyle(.pressScale)
        .disabled(viewModel.isSubmitting)
        .accessibilityIdentifier("appeal.submit.button")
        .resultProbe(
            id: "appeal.submit.button",
            label: submitTitle,
            isButton: true,
            isEnabled: !viewModel.isSubmitting,
            action: {
                Task {
                    if await viewModel.submit() {
                        onSubmitted()
                    }
                }
            }
        )
    }
}
