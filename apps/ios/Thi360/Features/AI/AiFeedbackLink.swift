import SwiftUI

enum AiFeedbackTarget {
    static func supportSource(for outputId: String) -> SupportSource? {
        guard let uuid = UUID(uuidString: outputId) else { return nil }
        return SupportSource(kind: .ai, id: uuid)
    }

    static func supportScreen(for outputId: String) -> SupportScreen? {
        guard let uuid = UUID(uuidString: outputId) else { return nil }
        return .aiFeedback(outputId: uuid)
    }
}

struct AiFeedbackLink: View {
    let outputId: String
    let locale: AppLocale
    var onReport: ((UUID) -> Void)? = nil

    @Environment(\.brandPalette) private var palette
    @Environment(\.appRouter) private var router

    var body: some View {
        if let uuid = UUID(uuidString: outputId) {
            let label = AiStrings.text("ai.reportLink", locale: locale)
            let identifier = "ai.feedbackLink.\(outputId)"

            Button {
                triggerReport(uuid: uuid)
            } label: {
                HStack(spacing: 6) {
                    Image(systemName: "flag")
                        .font(.caption.weight(.semibold))
                        .accessibilityHidden(true)
                    Text(label)
                        .font(.caption.weight(.semibold))
                        .underline()
                        .fixedSize(horizontal: false, vertical: true)
                }
                .foregroundStyle(palette.primaryTextColor)
                .frame(minHeight: 44, alignment: .leading)
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .accessibilityLabel(label)
            .accessibilityIdentifier(identifier)
            .resultProbe(
                id: identifier,
                label: label,
                value: outputId,
                isButton: true,
                isEnabled: true,
                action: { triggerReport(uuid: uuid) }
            )
        }
    }

    private func triggerReport(uuid: UUID) {
        if let onReport {
            onReport(uuid)
        } else {
            router?.openSupport(.aiFeedback(outputId: uuid))
        }
    }
}
