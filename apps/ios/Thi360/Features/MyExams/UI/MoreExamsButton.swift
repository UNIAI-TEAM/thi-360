import SwiftUI
import UIKit

struct MoreExamsButton: View {
    let link: MoreExamsLink
    let locale: AppLocale
    let identifier: String

    @State private var noticeKey: String?
    @Environment(\.brandPalette) private var palette

    var body: some View {
        VStack(spacing: 8) {
            Button {
                Task { await handleTap() }
            } label: {
                HStack(spacing: 8) {
                    Text(MyExamsStrings.text("home.moreExams.action", locale: locale))
                        .font(.body.weight(.semibold))
                    Image(systemName: "arrow.up.right.square")
                        .font(.body.weight(.semibold))
                        .accessibilityHidden(true)
                }
                .foregroundStyle(palette.primaryTextColor)
                .padding(.horizontal, 20)
                .frame(minWidth: 140, minHeight: 44)
                .overlay(
                    RoundedRectangle(cornerRadius: 12, style: .continuous)
                        .strokeBorder(palette.borderColor, lineWidth: 1)
                )
                .contentShape(RoundedRectangle(cornerRadius: 12, style: .continuous))
            }
            .buttonStyle(.plain)
            .accessibilityLabel(MyExamsStrings.text("home.moreExams.accessibilityLabel", locale: locale))
            .accessibilityAddTraits(.isLink)
            .accessibilityIdentifier(identifier)
            .reportMyExamsFrame(identifier)

            if let noticeKey {
                Text(MyExamsStrings.text(noticeKey, locale: locale))
                    .font(.footnote)
                    .foregroundStyle(palette.dangerTextColor)
                    .multilineTextAlignment(.center)
                    .fixedSize(horizontal: false, vertical: true)
                    .accessibilityIdentifier("\(identifier).notice")
            }
        }
        .frame(maxWidth: .infinity)
    }

    private func handleTap() async {
        let result = await link.tap()
        guard result != .ignored else { return }
        noticeKey = result.noticeKey
        if let key = result.noticeKey {
            UIAccessibility.post(notification: .announcement, argument: MyExamsStrings.text(key, locale: locale))
        }
    }
}
