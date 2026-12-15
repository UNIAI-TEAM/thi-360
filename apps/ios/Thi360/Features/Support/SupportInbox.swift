import SwiftUI
import UIKit

struct SupportStatusChip: View {
    let label: String
    let tone: SupportStatusTone
    @Environment(\.brandPalette) private var palette
    @Environment(\.statusPalette) private var statusPalette

    private var colors: (bg: Color, fg: Color) {
        switch tone {
        case .success: return (statusPalette.successBgColor, statusPalette.successColor)
        case .info: return (statusPalette.infoBgColor, statusPalette.infoColor)
        case .danger: return (palette.dangerBgColor, palette.dangerTextColor)
        case .neutral: return (palette.bgSubtleColor, palette.textMutedColor)
        }
    }

    var body: some View {
        let pair = colors
        Text(label)
            .font(.caption.weight(.semibold))
            .foregroundStyle(pair.fg)
            .padding(.horizontal, 10)
            .padding(.vertical, 4)
            .background(Capsule().fill(pair.bg))
            .accessibilityElement(children: .combine)
    }
}

struct SupportCodeCopyButton: View {
    let code: String
    let locale: AppLocale
    var codeIdentifier: String? = nil
    @Environment(\.brandPalette) private var palette
    @Environment(\.statusPalette) private var statusPalette
    @State private var copied = false

    private var copyAccessibilityLabel: String {
        SupportStrings.text("support.copyCode", locale).replacingOccurrences(of: "{code}", with: code)
    }

    var body: some View {
        HStack(spacing: 4) {
            if let codeIdentifier {
                Text(verbatim: code)
                    .font(.caption.monospaced())
                    .foregroundStyle(palette.textSecondaryColor)
                    .accessibilityIdentifier(codeIdentifier)
            } else {
                Text(verbatim: code)
                    .font(.caption.monospaced())
                    .foregroundStyle(palette.textSecondaryColor)
            }
            Button {
                UIPasteboard.general.string = code
                copied = true
                AccessibilityNotification.Announcement(SupportStrings.text("support.copiedCode", locale)).post()
                Task {
                    try? await Task.sleep(for: .milliseconds(1500))
                    copied = false
                }
            } label: {
                Image(systemName: copied ? "checkmark" : "doc.on.doc")
                    .font(.caption)
                    .foregroundStyle(copied ? statusPalette.successColor : palette.textMutedColor)
                    .frame(minWidth: 32, minHeight: 32)
                    .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .accessibilityLabel(copied ? SupportStrings.text("support.copiedCode", locale) : copyAccessibilityLabel)
        }
    }
}

struct SupportInbox: View {
    enum Tab: String, CaseIterable, Hashable {
        case tickets
        case receipts
    }

    let gateway: SupportGateway
    let locale: AppLocale
    let open: (SupportScreen) -> Void
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Environment(\.brandPalette) private var palette
    @State private var tab: Tab = .tickets
    @State private var rows: [SupportTicket] = []
    @State private var cursor: String?
    @State private var filter = "ALL"
    @State private var lastRead: Date?
    @State private var loading = false
    @State private var failed = false
    @State private var receipts: [SupportReceipt] = []
    @State private var receiptsCursor: String?
    @State private var receiptsLoaded = false
    @State private var receiptsLoading = false
    @State private var receiptsFailed = false

    private var visibleRows: [SupportTicket] {
        rows.filter { filter == "ALL" || $0.state == filter }
    }

    private var recordedReceipts: [SupportReceipt] {
        receipts.filter { $0.result == "RECORDED" && $0.ticketId != nil }
    }

    var body: some View {
        let visible = visibleRows
        List {
            Section {
                Button { open(.compose(nil, nil)) } label: {
                    HStack(spacing: 8) {
                        Image(systemName: "square.and.pencil")
                            .accessibilityHidden(true)
                        Text(s("support.new"))
                    }
                    .font(.headline)
                    .foregroundStyle(palette.onPrimaryColor)
                    .frame(maxWidth: .infinity, minHeight: 44)
                }
                .buttonStyle(.borderedProminent)
                .tint(palette.primaryFillColor)
                .accessibilityIdentifier("support.new")

                Picker(s("support.tabsLabel"), selection: $tab) {
                    Text(s("support.title")).tag(Tab.tickets)
                    Text(s("support.receipts")).tag(Tab.receipts)
                }
                .pickerStyle(.segmented)
            }
            .listRowBackground(Color.clear)
            .listRowInsets(EdgeInsets(top: 6, leading: 16, bottom: 6, trailing: 16))

            if tab == .tickets {
                Section {
                    ScrollView(.horizontal, showsIndicators: false) {
                        HStack(spacing: 8) {
                            ForEach(["ALL", "NEW", "IN_PROGRESS", "RESOLVED"], id: \.self) { option in
                                let selected = filter == option
                                Button { filter = option } label: {
                                    Text(s("support." + option))
                                        .font(.subheadline.weight(.medium))
                                        .foregroundStyle(selected ? palette.onPrimaryColor : palette.textSecondaryColor)
                                        .padding(.horizontal, 12)
                                        .padding(.vertical, 8)
                                        .background(
                                            Capsule().fill(selected ? palette.primaryFillColor : palette.bgSurfaceColor)
                                        )
                                        .overlay(
                                            Capsule().stroke(selected ? palette.primaryFillColor : palette.borderColor, lineWidth: 1)
                                        )
                                }
                                .buttonStyle(.plain)
                            }
                        }
                        .padding(.vertical, 2)
                    }
                    .accessibilityElement(children: .contain)
                    .accessibilityLabel(s("support.filter"))
                    .listRowBackground(Color.clear)
                    .listRowInsets(EdgeInsets(top: 4, leading: 16, bottom: 4, trailing: 16))
                }

                if failed {
                    Button(s("support.retry")) { Task { await load(reset: true) } }
                }
                if let lastRead {
                    LabeledContent(s("support.lastRead")) {
                        Text(verbatim: Self.time(lastRead)).monospacedDigit()
                    }
                }
                if loading && rows.isEmpty {
                    HStack { Spacer(); ProgressView(); Spacer() }
                }
                if visible.isEmpty && !loading && !failed {
                    VStack(alignment: .leading, spacing: 8) {
                        Text(s(filter == "ALL" ? "support.empty" : "support.noMatch"))
                            .foregroundStyle(palette.textMutedColor)
                            .accessibilityIdentifier("support.empty")
                        if filter != "ALL" {
                            Button(s("support.clearFilter")) { filter = "ALL" }
                                .frame(minHeight: 44)
                        }
                    }
                }
                ForEach(visible) { row in
                    ticketRow(row)
                }
                if cursor != nil {
                    Button(s("support.more")) { Task { await load(reset: false) } }
                        .disabled(loading)
                        .frame(minHeight: 44)
                }
            } else {
                if receiptsFailed {
                    Button(s("support.retry")) { Task { await loadReceipts(reset: true) } }
                }
                if receiptsLoading && recordedReceipts.isEmpty {
                    HStack { Spacer(); ProgressView(); Spacer() }
                }
                if recordedReceipts.isEmpty && !receiptsLoading && !receiptsFailed && receiptsLoaded {
                    Text(s("support.noReceipts"))
                        .foregroundStyle(palette.textMutedColor)
                }
                ForEach(recordedReceipts) { receipt in
                    receiptRow(receipt)
                }
                if receiptsCursor != nil {
                    Button(s("support.more")) { Task { await loadReceipts(reset: false) } }
                        .disabled(receiptsLoading)
                        .frame(minHeight: 44)
                }
            }
        }
        .animation(
            Motion.resolve(Motion.smooth, reduceMotion: reduceMotion, fallback: nil),
            value: visible.map(\.id)
        )
        .task { await load(reset: true) }
        .onChange(of: tab) { _, newTab in
            if newTab == .receipts && !receiptsLoaded {
                Task { await loadReceipts(reset: true) }
            }
        }
        .refreshable {
            if tab == .tickets { await load(reset: true) }
            else { await loadReceipts(reset: true) }
        }
    }

    @ViewBuilder
    private func ticketRow(_ row: SupportTicket) -> some View {
        let code = row.displayCode
        let receivedText = Self.time(row.receivedAt)
        let latestText = row.latestVisibleAt.map(Self.time)
        let heading: String = {
            if let title = row.shortTitle?.trimmingCharacters(in: .whitespacesAndNewlines), !title.isEmpty {
                return title
            }
            if let code {
                return s("support.detailTitle").replacingOccurrences(of: "{code}", with: code)
            }
            return s("support.ticketFallback")
        }()

        VStack(alignment: .leading, spacing: 6) {
            Button { open(.detail(row.id)) } label: {
                VStack(alignment: .leading, spacing: 6) {
                    HStack(alignment: .top, spacing: 8) {
                        Text(verbatim: heading)
                            .font(.headline)
                            .foregroundStyle(palette.textColor)
                            .lineLimit(2)
                            .frame(maxWidth: .infinity, alignment: .leading)
                        SupportStatusChip(
                            label: SupportFormatting.ticketStateLabel(for: row.state, locale: locale),
                            tone: SupportFormatting.ticketStateTone(for: row.state)
                        )
                    }
                    Text(SupportFormatting.categoryLabel(for: row.category.rawValue, locale: locale))
                        .font(.subheadline)
                        .foregroundStyle(palette.textSecondaryColor)
                    HStack(spacing: 8) {
                        Text(s("support.received") + " " + receivedText)
                            .font(.caption)
                            .monospacedDigit()
                            .foregroundStyle(palette.textMutedColor)
                        if let latestText, latestText != receivedText {
                            Text("· " + s("support.latest") + " " + latestText)
                                .font(.caption)
                                .monospacedDigit()
                                .foregroundStyle(palette.textMutedColor)
                        }
                    }
                    if let due = row.publicDeadlineAt {
                        Text(s("support.deadline") + ": " + Self.time(due))
                            .font(.caption)
                            .monospacedDigit()
                            .foregroundStyle(palette.textMutedColor)
                    }
                }
                .frame(maxWidth: .infinity, minHeight: 44, alignment: .leading)
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .accessibilityIdentifier("support.ticket." + row.id.uuidString.lowercased())

            if let code {
                SupportCodeCopyButton(code: code, locale: locale)
            }
        }
        .padding(.vertical, 4)
    }

    @ViewBuilder
    private func receiptRow(_ receipt: SupportReceipt) -> some View {
        if let ticketId = receipt.ticketId {
            let code = receipt.displayCode
            let title = code.map { s("support.receiptTitle").replacingOccurrences(of: "{code}", with: $0) }
                ?? s("support.receiptFallback")
            VStack(alignment: .leading, spacing: 6) {
                Button { open(.detail(ticketId)) } label: {
                    VStack(alignment: .leading, spacing: 6) {
                        HStack(alignment: .top, spacing: 8) {
                            Text(verbatim: title)
                                .font(.headline)
                                .foregroundStyle(palette.textColor)
                                .frame(maxWidth: .infinity, alignment: .leading)
                            SupportStatusChip(label: s("support.recorded"), tone: .success)
                        }
                        if let receivedAt = receipt.receivedAt {
                            Text(s("support.received") + " " + Self.time(receivedAt))
                                .font(.caption)
                                .monospacedDigit()
                                .foregroundStyle(palette.textMutedColor)
                        }
                    }
                    .frame(maxWidth: .infinity, minHeight: 44, alignment: .leading)
                    .contentShape(Rectangle())
                }
                .buttonStyle(.plain)

                if let code {
                    SupportCodeCopyButton(code: code, locale: locale)
                }
            }
            .padding(.vertical, 4)
        }
    }

    private func s(_ key: String) -> String { SupportStrings.text(key, locale) }
    /// Same Vietnam-time format as results and Android support.
    nonisolated static func time(_ date: Date) -> String { ResultFormat.formatAttemptDateTime(date) ?? "" }

    @MainActor private func load(reset: Bool) async {
        guard !loading else { return }
        loading = true; defer { loading = false }
        do {
            let result = try await gateway.tickets(cursor: reset ? nil : cursor)
            try Task.checkCancellation()
            rows = reset ? result.items : rows + result.items.filter { item in !rows.contains { $0.id == item.id } }
            cursor = result.nextCursor; lastRead = Date(); failed = false
        } catch where MobileApiError.classify(error).isOfflineOrConnectivity {
            failed = true // Keep the last successful read time with its account-scoped rows.
        } catch { rows = []; cursor = nil; lastRead = nil; failed = true }
    }

    @MainActor private func loadReceipts(reset: Bool) async {
        guard !receiptsLoading else { return }
        receiptsLoading = true; defer { receiptsLoading = false }
        do {
            let result = try await gateway.receipts(cursor: reset ? nil : receiptsCursor)
            try Task.checkCancellation()
            receipts = reset ? result.items : receipts + result.items.filter { item in !receipts.contains { $0.id == item.id } }
            receiptsCursor = result.nextCursor
            receiptsLoaded = true
            receiptsFailed = false
        } catch {
            receiptsFailed = true
        }
    }
}
