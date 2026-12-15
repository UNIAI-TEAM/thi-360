import SwiftUI
import UIKit

struct AnnouncementDetailView: View {
    let announcement: AnnouncementNotificationData
    let locale: AppLocale
    var webBaseURL: URL = AppEnvironment.current.webBaseURL
    var openExternalURL: @MainActor (URL) async -> Bool = { url in
        await UIApplication.shared.open(url)
    }

    @Environment(\.brandPalette) private var palette
    @Environment(\.statusPalette) private var statusPalette
    @State private var showBrowserError = false

    private var navTitle: String {
        NotificationsStrings.text("notifications.announcement.detailTitle", locale: locale)
    }

    private var badgeText: String {
        NotificationsStrings.text("notifications.announcement.badge", locale: locale)
    }

    private var timeText: String {
        ResultFormat.formatAttemptDateTime(announcement.createdAt) ?? ""
    }

    var body: some View {
        VStack(spacing: 0) {
            ScrollView {
                VStack(alignment: .leading, spacing: 14) {
                    VStack(alignment: .leading, spacing: 12) {
                        Text(badgeText)
                            .font(.caption.weight(.semibold))
                            .foregroundStyle(palette.primaryTextColor)
                            .padding(.horizontal, 10)
                            .padding(.vertical, 4)
                            .background(Capsule().fill(palette.primaryContainerColor))
                            .accessibilityIdentifier("announcement.detail.badge")
                            .resultProbe(id: "announcement.detail.badge", label: badgeText)

                        Text(verbatim: announcement.title)
                            .font(.title3.weight(.bold))
                            .foregroundStyle(palette.textColor)
                            .fixedSize(horizontal: false, vertical: true)
                            .accessibilityAddTraits(.isHeader)
                            .accessibilityIdentifier("announcement.detail.title")
                            .resultProbe(id: "announcement.detail.title", label: announcement.title)

                        if !timeText.isEmpty {
                            Text(timeText)
                                .font(.caption.monospacedDigit())
                                .foregroundStyle(palette.textMutedColor)
                                .accessibilityIdentifier("announcement.detail.time")
                                .resultProbe(id: "announcement.detail.time", label: timeText)
                        }

                        Divider()
                            .overlay(palette.borderColor)

                        Text(verbatim: announcement.body)
                            .font(.body)
                            .foregroundStyle(palette.textColor)
                            .fixedSize(horizontal: false, vertical: true)
                            .multilineTextAlignment(.leading)
                            .accessibilityIdentifier("announcement.detail.body")
                            .resultProbe(id: "announcement.detail.body", label: announcement.body)

                        if let link = announcement.link {
                            linkedProductCard(link)
                        }
                    }
                    .padding(18)
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .background(
                        RoundedRectangle(cornerRadius: 16, style: .continuous)
                            .fill(palette.bgSurfaceColor)
                    )
                    .overlay(
                        RoundedRectangle(cornerRadius: 16, style: .continuous)
                            .strokeBorder(palette.borderColor, lineWidth: 1)
                    )

                    if showBrowserError {
                        let errorMessage = NotificationsStrings.text("notifications.announcement.browserError", locale: locale)
                        HStack(alignment: .top, spacing: 10) {
                            Image(systemName: "exclamationmark.triangle.fill")
                                .font(.body.weight(.semibold))
                                .foregroundStyle(statusPalette.warningColor)
                                .accessibilityHidden(true)

                            Text(errorMessage)
                                .font(.footnote.weight(.medium))
                                .foregroundStyle(statusPalette.warningColor)
                                .fixedSize(horizontal: false, vertical: true)
                        }
                        .padding(12)
                        .frame(maxWidth: .infinity, alignment: .leading)
                        .background(
                            RoundedRectangle(cornerRadius: 12, style: .continuous)
                                .fill(statusPalette.warningBgColor)
                        )
                        .accessibilityElement(children: .combine)
                        .accessibilityIdentifier("announcement.detail.browserError")
                        .resultProbe(id: "announcement.detail.browserError", label: errorMessage)
                    }
                }
                .padding(16)
            }

            if let link = announcement.link {
                let buttonTitle = NotificationsStrings.text("notifications.announcement.viewExam", locale: locale)
                VStack(spacing: 0) {
                    Divider().overlay(palette.borderColor)
                    Button {
                        Task {
                            await openLink(link)
                        }
                    } label: {
                        HStack(spacing: 8) {
                            Text(buttonTitle)
                                .font(.body.weight(.semibold))
                            Image(systemName: "arrow.up.right.square")
                                .font(.subheadline.weight(.semibold))
                                .accessibilityHidden(true)
                        }
                        .foregroundStyle(palette.onPrimaryColor)
                        .frame(maxWidth: .infinity, minHeight: 48)
                        .background(
                            Capsule(style: .continuous)
                                .fill(palette.primaryFillColor)
                        )
                        .contentShape(Rectangle())
                    }
                    .buttonStyle(.pressScale)
                    .padding(.horizontal, 16)
                    .padding(.vertical, 12)
                    .accessibilityLabel(buttonTitle)
                    .accessibilityIdentifier("announcement.detail.viewExamButton")
                    .resultProbe(
                        id: "announcement.detail.viewExamButton",
                        label: buttonTitle,
                        isButton: true,
                        isEnabled: true,
                        action: {
                            Task {
                                await openLink(link)
                            }
                        }
                    )
                }
                .background(palette.bgSurfaceColor)
            }
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .background(palette.bgPageColor.ignoresSafeArea())
        .navigationTitle(navTitle)
        .navigationBarTitleDisplayMode(.inline)
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier("route.announcement.detail")
    }

    private func linkedProductCard(_ link: AnnouncementLink) -> some View {
        let label = NotificationsStrings.text("notifications.announcement.linkLabel", locale: locale)
        let key = link.type == .bundle
            ? "notifications.announcement.linkBundle"
            : "notifications.announcement.linkExam"
        let value = NotificationsStrings.text(key, locale: locale, replacements: ["code": link.code])

        return HStack(spacing: 10) {
            ZStack {
                RoundedRectangle(cornerRadius: 10, style: .continuous)
                    .fill(palette.primaryContainerColor)
                    .frame(width: 36, height: 36)
                Image(systemName: "book.closed.fill")
                    .font(.subheadline.weight(.semibold))
                    .foregroundStyle(palette.primaryTextColor)
            }
            .accessibilityHidden(true)

            VStack(alignment: .leading, spacing: 2) {
                Text(label)
                    .font(.caption)
                    .foregroundStyle(palette.textMutedColor)
                Text(verbatim: value)
                    .font(.subheadline.weight(.semibold).monospacedDigit())
                    .foregroundStyle(palette.textColor)
                    .fixedSize(horizontal: false, vertical: true)
            }
            Spacer(minLength: 0)
        }
        .padding(12)
        .background(
            RoundedRectangle(cornerRadius: 12, style: .continuous)
                .fill(palette.bgSubtleColor)
        )
        .overlay(
            RoundedRectangle(cornerRadius: 12, style: .continuous)
                .strokeBorder(palette.borderColor, lineWidth: 1)
        )
        .accessibilityElement(children: .combine)
        .accessibilityIdentifier("announcement.detail.linkCard")
        .resultProbe(id: "announcement.detail.linkCard", label: value)
    }

    private func openLink(_ link: AnnouncementLink) async {
        guard let url = link.webURL(baseURL: webBaseURL) else {
            showBrowserError = true
            return
        }
        let opened = await openExternalURL(url)
        showBrowserError = !opened
    }
}
