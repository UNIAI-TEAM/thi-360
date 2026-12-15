import SwiftUI

struct NotificationsView: View {
    @Bindable var viewModel: NotificationsViewModel
    let locale: AppLocale
    let onOpenAttemptResult: (String) -> Void
    var onOpenAnnouncement: (AnnouncementNotificationData) -> Void = { _ in }
    var unavailableBannerMessage: String? = nil
    var autoLoadOnAppear: Bool = true

    @Environment(\.brandPalette) private var palette
    @Environment(\.statusPalette) private var statusPalette

    var body: some View {
        let title = NotificationsStrings.text("notifications.title", locale: locale)

        VStack(spacing: 0) {
            if let unavailableBannerMessage, !unavailableBannerMessage.isEmpty {
                HStack(alignment: .top, spacing: 10) {
                    Image(systemName: "info.circle.fill")
                        .font(.body.weight(.semibold))
                        .foregroundStyle(statusPalette.warningColor)
                        .accessibilityHidden(true)

                    Text(unavailableBannerMessage)
                        .font(.subheadline.weight(.semibold))
                        .foregroundStyle(statusPalette.warningColor)
                        .fixedSize(horizontal: false, vertical: true)
                        .frame(maxWidth: .infinity, alignment: .leading)
                }
                .padding(12)
                .background(
                    RoundedRectangle(cornerRadius: 12, style: .continuous)
                        .fill(statusPalette.warningBgColor)
                )
                .padding(.horizontal, 16)
                .padding(.top, 12)
                .accessibilityElement(children: .combine)
                .accessibilityIdentifier("notifications.unavailableBanner")
                .resultProbe(id: "notifications.unavailableBanner", label: unavailableBannerMessage)
            }

            Group {
                switch viewModel.loadState {
                case .loading:
                    loadingView
                case .empty:
                    emptyView
                case let .failed(kind, canRetry, _):
                    errorView(kind: kind, canRetry: canRetry)
                case let .loaded(items, _):
                    loadedListView(items: items)
                }
            }
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .background(palette.bgPageColor.ignoresSafeArea())
        .navigationTitle(title)
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            if viewModel.hasUnreadItems {
                ToolbarItem(placement: .topBarTrailing) {
                    let markAllTitle = NotificationsStrings.text("notifications.markAllRead", locale: locale)
                    Button {
                        Task { await viewModel.markAllRead() }
                    } label: {
                        Text(markAllTitle)
                            .font(.subheadline.weight(.semibold))
                    }
                    .disabled(viewModel.isMarkingAllRead)
                    .accessibilityIdentifier("notifications.markAllReadButton")
                }
            }
        }
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier("route.notifications")
        .task {
            if autoLoadOnAppear {
                await viewModel.loadInitial()
            }
        }
    }

    private var loadingView: some View {
        let label = NotificationsStrings.text("notifications.loading", locale: locale)
        return ScrollView {
            VStack(spacing: 12) {
                ForEach(0..<4, id: \.self) { _ in
                    RoundedRectangle(cornerRadius: 14, style: .continuous)
                        .fill(palette.bgSurfaceColor)
                        .frame(height: 82)
                }
            }
            .padding(16)
        }
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(label)
        .accessibilityIdentifier("notifications.state.loading")
        .resultProbe(id: "notifications.state.loading", label: label)
    }

    private var emptyView: some View {
        let title = NotificationsStrings.text("notifications.empty.title", locale: locale)
        let desc = NotificationsStrings.text("notifications.empty.description", locale: locale)

        return ScrollView {
            VStack(spacing: 12) {
                Image(systemName: "bell.slash")
                    .font(.system(size: 32, weight: .semibold))
                    .foregroundStyle(palette.textMutedColor)
                    .accessibilityHidden(true)

                Text(title)
                    .font(.headline.weight(.bold))
                    .foregroundStyle(palette.textColor)
                    .multilineTextAlignment(.center)
                    .accessibilityAddTraits(.isHeader)
                    .resultProbe(id: "notifications.empty.title", label: title)

                Text(desc)
                    .font(.subheadline)
                    .foregroundStyle(palette.textMutedColor)
                    .multilineTextAlignment(.center)
                    .fixedSize(horizontal: false, vertical: true)
                    .resultProbe(id: "notifications.empty.description", label: desc)
            }
            .frame(maxWidth: .infinity)
            .padding(24)
            .background(RoundedRectangle(cornerRadius: 18, style: .continuous).fill(palette.bgSurfaceColor))
            .overlay(RoundedRectangle(cornerRadius: 18, style: .continuous).strokeBorder(palette.borderColor, lineWidth: 1))
            .padding(20)
        }
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier("notifications.state.empty")
    }

    private func errorView(kind: LoadFailureKind, canRetry: Bool) -> some View {
        let title = kind == .offline
            ? AppStrings.common("common.offline.title", locale: locale)
            : NotificationsStrings.text("notifications.error.title", locale: locale)
        let desc = kind == .offline
            ? AppStrings.common("common.offline.description", locale: locale)
            : NotificationsStrings.text("notifications.error.description", locale: locale)
        let retryTitle = AppStrings.common("common.retry", locale: locale)

        return ScrollView {
            VStack(spacing: 14) {
                Image(systemName: "exclamationmark.triangle")
                    .font(.system(size: 32, weight: .semibold))
                    .foregroundStyle(palette.dangerTextColor)
                    .accessibilityHidden(true)

                Text(title)
                    .font(.headline.weight(.bold))
                    .foregroundStyle(palette.textColor)
                    .multilineTextAlignment(.center)
                    .accessibilityAddTraits(.isHeader)
                    .resultProbe(id: "notifications.error.title", label: title)

                Text(desc)
                    .font(.subheadline)
                    .foregroundStyle(palette.textMutedColor)
                    .multilineTextAlignment(.center)
                    .fixedSize(horizontal: false, vertical: true)
                    .resultProbe(id: "notifications.error.description", label: desc)

                if canRetry {
                    Button {
                        Task { await viewModel.loadInitial() }
                    } label: {
                        Text(retryTitle)
                            .font(.body.weight(.semibold))
                            .foregroundStyle(palette.onPrimaryColor)
                            .frame(maxWidth: .infinity, minHeight: 44)
                            .background(RoundedRectangle(cornerRadius: 12, style: .continuous).fill(palette.primaryFillColor))
                    }
                    .buttonStyle(.pressScale)
                    .accessibilityIdentifier("notifications.error.retryButton")
                    .resultProbe(
                        id: "notifications.error.retryButton",
                        label: retryTitle,
                        isButton: true,
                        isEnabled: true,
                        action: { Task { await viewModel.loadInitial() } }
                    )
                }
            }
            .frame(maxWidth: .infinity)
            .padding(24)
            .background(RoundedRectangle(cornerRadius: 18, style: .continuous).fill(palette.bgSurfaceColor))
            .overlay(RoundedRectangle(cornerRadius: 18, style: .continuous).strokeBorder(palette.borderColor, lineWidth: 1))
            .padding(20)
        }
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier("notifications.state.error")
    }

    private func loadedListView(items: [StudentNotificationItem]) -> some View {
        let markAllTitle = NotificationsStrings.text("notifications.markAllRead", locale: locale)
        let loadMoreTitle = NotificationsStrings.text("notifications.loadMore", locale: locale)

        return ScrollView {
            VStack(alignment: .leading, spacing: 12) {
                if viewModel.hasUnreadItems {
                    Button {
                        Task { await viewModel.markAllRead() }
                    } label: {
                        HStack(spacing: 6) {
                            Image(systemName: "checkmark.circle")
                                .font(.subheadline.weight(.semibold))
                                .accessibilityHidden(true)
                            Text(markAllTitle)
                                .font(.subheadline.weight(.semibold))
                        }
                        .foregroundStyle(palette.primaryTextColor)
                        .frame(maxWidth: .infinity, minHeight: 44)
                        .background(RoundedRectangle(cornerRadius: 12, style: .continuous).fill(palette.primaryContainerColor))
                    }
                    .buttonStyle(.pressScale)
                    .disabled(viewModel.isMarkingAllRead)
                    .accessibilityIdentifier("notifications.markAllReadInlineButton")
                    .resultProbe(
                        id: "notifications.markAllReadInlineButton",
                        label: markAllTitle,
                        isButton: true,
                        isEnabled: !viewModel.isMarkingAllRead,
                        action: { Task { await viewModel.markAllRead() } }
                    )
                }

                if let errorKey = viewModel.actionErrorKey {
                    let errorMsg = NotificationsStrings.text(errorKey, locale: locale)
                    Text(errorMsg)
                        .font(.footnote)
                        .foregroundStyle(palette.dangerTextColor)
                        .padding(10)
                        .frame(maxWidth: .infinity, alignment: .leading)
                        .background(RoundedRectangle(cornerRadius: 10, style: .continuous).fill(palette.dangerBgColor))
                        .resultProbe(id: "notifications.actionError", label: errorMsg)
                }

                LazyVStack(spacing: 10) {
                    ForEach(items) { item in
                        notificationRow(item)
                    }
                }

                if viewModel.hasMorePages {
                    Button {
                        Task { await viewModel.loadMore() }
                    } label: {
                        HStack(spacing: 8) {
                            if viewModel.isLoadingMore {
                                ProgressView()
                                    .tint(palette.textColor)
                            }
                            Text(loadMoreTitle)
                                .font(.subheadline.weight(.semibold))
                                .foregroundStyle(palette.textColor)
                        }
                        .frame(maxWidth: .infinity, minHeight: 44)
                        .background(RoundedRectangle(cornerRadius: 12, style: .continuous).fill(palette.bgSubtleColor))
                        .overlay(RoundedRectangle(cornerRadius: 12, style: .continuous).strokeBorder(palette.borderStrongColor, lineWidth: 1))
                    }
                    .buttonStyle(.pressScale)
                    .disabled(viewModel.isLoadingMore)
                    .accessibilityIdentifier("notifications.loadMoreButton")
                    .resultProbe(
                        id: "notifications.loadMoreButton",
                        label: loadMoreTitle,
                        isButton: true,
                        isEnabled: !viewModel.isLoadingMore,
                        action: { Task { await viewModel.loadMore() } }
                    )
                }
            }
            .padding(16)
        }
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier("notifications.state.loaded")
    }

    private func notificationRow(_ item: StudentNotification) -> some View {
        let title = NotificationFormat.title(for: item, locale: locale)
        let bodyText = NotificationFormat.body(for: item, locale: locale)
        let timeText = ResultFormat.formatAttemptDateTime(item.createdAt) ?? ""
        let iconColor = iconColor(for: item.kind)
        let rowId = "notifications.item.\(item.id)"
        let isAnnouncement = item.kind == .announcement
        let announcementBadge = NotificationsStrings.text("notifications.announcement.badge", locale: locale)

        return Button {
            Task {
                await viewModel.openNotification(
                    item,
                    onOpenAttemptResult: onOpenAttemptResult,
                    onOpenAnnouncement: onOpenAnnouncement
                )
            }
        } label: {
            HStack(alignment: .top, spacing: 12) {
                Image(systemName: NotificationFormat.symbolName(for: item.kind))
                    .font(.body.weight(.semibold))
                    .foregroundStyle(iconColor)
                    .frame(width: 36, height: 36)
                    .background(Circle().fill(iconBackground(for: item.kind)))
                    .accessibilityHidden(true)

                VStack(alignment: .leading, spacing: 4) {
                    if isAnnouncement {
                        HStack(alignment: .center, spacing: 6) {
                            Text(announcementBadge)
                                .font(.caption2.weight(.semibold))
                                .foregroundStyle(palette.primaryTextColor)
                                .padding(.horizontal, 8)
                                .padding(.vertical, 2)
                                .background(Capsule().fill(palette.primaryContainerStrongColor))
                                .accessibilityIdentifier("\(rowId).announcementBadge")
                            Spacer(minLength: 0)
                            if item.isUnread {
                                Circle()
                                    .fill(palette.primaryFillColor)
                                    .frame(width: 8, height: 8)
                                    .accessibilityIdentifier("\(rowId).unreadDot")
                            }
                        }
                    }

                    HStack(alignment: .center, spacing: 6) {
                        Text(verbatim: title)
                            .font(.subheadline.weight(item.isUnread ? .bold : .semibold))
                            .foregroundStyle(palette.textColor)
                            .fixedSize(horizontal: false, vertical: true)
                            .frame(maxWidth: .infinity, alignment: .leading)

                        if !isAnnouncement && item.isUnread {
                            Circle()
                                .fill(palette.primaryFillColor)
                                .frame(width: 8, height: 8)
                                .accessibilityIdentifier("\(rowId).unreadDot")
                        }
                    }

                    if !bodyText.isEmpty {
                        Text(verbatim: bodyText)
                            .font(.footnote)
                            .foregroundStyle(palette.textSecondaryColor)
                            .lineLimit(isAnnouncement ? 2 : nil)
                            .fixedSize(horizontal: false, vertical: true)
                            .multilineTextAlignment(.leading)
                    }

                    if !timeText.isEmpty {
                        Text(timeText)
                            .font(.caption.monospacedDigit())
                            .foregroundStyle(palette.textMutedColor)
                    }
                }
            }
            .padding(14)
            .frame(maxWidth: .infinity, minHeight: 56, alignment: .leading)
            .background(
                RoundedRectangle(cornerRadius: 14, style: .continuous)
                    .fill(item.isUnread ? palette.primaryContainerColor : palette.bgSurfaceColor)
            )
            .overlay(
                RoundedRectangle(cornerRadius: 14, style: .continuous)
                    .strokeBorder(item.isUnread ? palette.primaryTextColor.opacity(0.35) : palette.borderColor, lineWidth: 1)
            )
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityElement(children: .combine)
        .accessibilityLabel(
            [isAnnouncement ? announcementBadge : "", title, bodyText, timeText]
                .filter { !$0.isEmpty }
                .joined(separator: ", ")
        )
        .accessibilityIdentifier(rowId)
        .resultProbe(
            id: rowId,
            label: [isAnnouncement ? announcementBadge : "", title, bodyText]
                .filter { !$0.isEmpty }
                .joined(separator: " | "),
            value: item.isUnread ? "unread" : "read",
            isButton: true,
            isEnabled: true,
            action: {
                Task {
                    await viewModel.openNotification(
                        item,
                        onOpenAttemptResult: onOpenAttemptResult,
                        onOpenAnnouncement: onOpenAnnouncement
                    )
                }
            }
        )
    }

    private func iconColor(for kind: StudentNotificationKind) -> Color {
        switch kind {
        case .essayGraded: statusPalette.successColor
        case .essayRegraded: statusPalette.infoColor
        case .appealApproved: statusPalette.warningColor
        case .appealRejected: palette.dangerTextColor
        case .announcement: palette.primaryTextColor
        case .unknown: palette.textSecondaryColor
        }
    }

    private func iconBackground(for kind: StudentNotificationKind) -> Color {
        switch kind {
        case .essayGraded: statusPalette.successBgColor
        case .essayRegraded: statusPalette.infoBgColor
        case .appealApproved: statusPalette.warningBgColor
        case .appealRejected: palette.dangerBgColor
        case .announcement: palette.primaryContainerColor
        case .unknown: palette.bgSubtleColor
        }
    }
}
