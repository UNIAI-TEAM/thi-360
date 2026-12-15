import SwiftUI

struct ScrollToItemRequest: Equatable, Sendable {
    let itemId: ItemID
    let nonce: UInt64
}

struct VisibleContentAnchor: Equatable {
    let partId: PartID
    let itemId: ItemID?
    let minY: CGFloat
    let maxY: CGFloat
}

private struct VisibleUnitPreferenceKey: PreferenceKey {
    static var defaultValue: [VisibleContentAnchor] = []
    static func reduce(value: inout [VisibleContentAnchor], nextValue: () -> [VisibleContentAnchor]) {
        value.append(contentsOf: nextValue())
    }
}

enum PlayerContentRow: Identifiable {
    case header(id: String, header: UnitGroupHeader)
    case unit(QuestionDisplayUnit)
    case inlineChoice(partId: PartID)
    case inlineGeneration(partId: PartID)

    var id: String {
        switch self {
        case let .header(id, header):
            if case let .part(key, _, _, _, _, _, _) = header {
                return "header::\(key)"
            }
            return "header::\(id)"
        case let .unit(unit):
            return unit.key
        case let .inlineChoice(partId), let .inlineGeneration(partId):
            return "panel::\(partId)"
        }
    }
}

struct PlayerRestoreTarget: Equatable, Sendable {
    let rowId: String
    let leafItemId: ItemID?
}

struct PlayerContent: View {
    let attemptId: String
    let ui: PlayerUI
    let answers: [ItemID: LocalAnswer]
    let locale: AppLocale
    let scrollRequest: ScrollToItemRequest?
    let assets: AttemptAssetSource?
    let formulaEngine: any FormulaEngine
    let busyNoticeDelay: Duration
    let contentWidth: CGFloat?
    let duoRightPaneQuestionsOnly: Bool
    let onAnswer: (ItemID, AnswerValue) -> Void
    let onFlag: (ItemID, Bool) -> Void
    let onVisibleItemChanged: (PartID, ItemID?) -> Void
    let onSelectChoiceOption: (PartID, String) -> Void
    let onToggleChoiceSubject: (PartID, String, Int) -> Void
    let onConfirmPartChoice: (PartID, String, [String]) -> Void
    let onRetryLoadChoiceOptions: () -> Void
    let onBackToMyExams: () -> Void
    let onRetryGeneration: (PartID) -> Void
    let onUnitMaterialized: ((String) -> Void)?

    @Environment(\.brandPalette) private var palette
    @Environment(\.playerAttachmentHost) private var attachmentHost
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    @State private var lastInitialScrolledScopeKey: String?
    @State private var suppressTrackingUntil: Date = .distantPast
    @State private var isUserScrollTracking: Bool = false
    @State private var latestAnchors: [VisibleContentAnchor] = []
    @State private var scrollViewportHeight: CGFloat = 0

    init(
        attemptId: String,
        ui: PlayerUI,
        answers: [ItemID: LocalAnswer],
        locale: AppLocale,
        scrollRequest: ScrollToItemRequest?,
        assets: AttemptAssetSource?,
        formulaEngine: any FormulaEngine = SwaTexFormulaEngine.shared,
        busyNoticeDelay: Duration = GenerationPanel.defaultBusyNoticeDelay,
        contentWidth: CGFloat? = nil,
        duoRightPaneQuestionsOnly: Bool = false,
        onAnswer: @escaping (ItemID, AnswerValue) -> Void,
        onFlag: @escaping (ItemID, Bool) -> Void,
        onVisibleItemChanged: @escaping (PartID, ItemID?) -> Void,
        onSelectChoiceOption: @escaping (PartID, String) -> Void = { _, _ in },
        onToggleChoiceSubject: @escaping (PartID, String, Int) -> Void = { _, _, _ in },
        onConfirmPartChoice: @escaping (PartID, String, [String]) -> Void = { _, _, _ in },
        onRetryLoadChoiceOptions: @escaping () -> Void = {},
        onBackToMyExams: @escaping () -> Void = {},
        onRetryGeneration: @escaping (PartID) -> Void = { _ in },
        onUnitMaterialized: ((String) -> Void)? = nil
    ) {
        self.attemptId = attemptId
        self.ui = ui
        self.answers = answers
        self.locale = locale
        self.scrollRequest = scrollRequest
        self.assets = assets
        self.formulaEngine = formulaEngine
        self.busyNoticeDelay = busyNoticeDelay
        self.contentWidth = contentWidth
        self.duoRightPaneQuestionsOnly = duoRightPaneQuestionsOnly
        self.onAnswer = onAnswer
        self.onFlag = onFlag
        self.onVisibleItemChanged = onVisibleItemChanged
        self.onSelectChoiceOption = onSelectChoiceOption
        self.onToggleChoiceSubject = onToggleChoiceSubject
        self.onConfirmPartChoice = onConfirmPartChoice
        self.onRetryLoadChoiceOptions = onRetryLoadChoiceOptions
        self.onBackToMyExams = onBackToMyExams
        self.onRetryGeneration = onRetryGeneration
        self.onUnitMaterialized = onUnitMaterialized
    }

    private var answerValuesMap: [String: AnswerValue] {
        var result: [String: AnswerValue] = [:]
        result.reserveCapacity(answers.count)
        for (itemId, local) in answers {
            if let value = local.value {
                result[itemId] = value
            }
        }
        return result
    }

    private var flaggedIds: Set<String> {
        var ids = Set<String>()
        for (itemId, local) in answers where local.flagged {
            ids.insert(itemId)
        }
        return ids
    }

    private var useTwoColumnForQuestionSet: Bool {
        guard !duoRightPaneQuestionsOnly else { return false }
        if ui.layout == .wide, let width = contentWidth {
            return width >= 620
        }
        return false
    }

    static func buildContentRows(from unitGroups: [UnitGroup]) -> [PlayerContentRow] {
        var rows: [PlayerContentRow] = []
        for group in unitGroups {
            if case .none = group.header {
            } else {
                rows.append(.header(id: group.id, header: group.header))
            }
            for unit in group.units {
                rows.append(.unit(unit))
            }
            if let partId = group.partId, !partId.isEmpty, let panelKind = group.inlinePanelKind {
                switch panelKind {
                case .choice:
                    rows.append(.inlineChoice(partId: partId))
                case .generation:
                    rows.append(.inlineGeneration(partId: partId))
                }
            }
        }
        return rows
    }

    private var contentRows: [PlayerContentRow] {
        Self.buildContentRows(from: ui.unitGroups)
    }

    private var trackedPosition: Position? {
        if let saved = ui.savedPosition {
            return saved
        }
        if let activePartId = ui.activePart?.partId, !activePartId.isEmpty {
            return Position(partId: activePartId, itemId: ui.currentItemId)
        }
        return nil
    }

    var body: some View {
        let mappedAnswers = answerValuesMap
        let flagged = flaggedIds
        let activePartId = ui.activePart?.partId ?? ""
        let contentScopeKey = ui.isFreeMultiPart ? "\(attemptId)::free" : "\(attemptId)::\(activePartId)"
        let rows = contentRows

        QuestionSetStickyHost(
            assets: assets,
            formulaEngine: formulaEngine,
            locale: locale,
            enabled: !duoRightPaneQuestionsOnly
        ) {
            ScrollViewReader { proxy in
            ScrollView {
                if rows.isEmpty {
                    if ui.isActivePartUnsupported {
                        let title = UnknownDataStrings.updateToView(locale: locale)
                        let message = UnknownDataStrings.attemptStateMessage(locale: locale)
                        VStack(spacing: 12) {
                            Image(systemName: "arrow.down.app")
                                .font(.title2.weight(.semibold))
                                .foregroundStyle(palette.textSecondaryColor)
                                .accessibilityHidden(true)

                            Text(title)
                                .font(.headline.weight(.bold))
                                .foregroundStyle(palette.textColor)
                                .multilineTextAlignment(.center)
                                .accessibilityAddTraits(.isHeader)

                            Text(message)
                                .font(.subheadline)
                                .foregroundStyle(palette.textSecondaryColor)
                                .multilineTextAlignment(.center)
                                .fixedSize(horizontal: false, vertical: true)
                        }
                        .frame(maxWidth: .infinity, minHeight: 200)
                        .padding(24)
                        .accessibilityElement(children: .combine)
                        .playerProbe("player.content.unsupportedPart", label: "\(title) · \(message)")
                    } else {
                        Text(PlayerStrings.text("attempt.player.noActiveQuestion", locale: locale))
                            .font(.body)
                            .foregroundStyle(palette.textMutedColor)
                            .frame(maxWidth: .infinity, minHeight: 200)
                            .padding(24)
                            .accessibilityIdentifier("player.content.empty")
                    }
                } else {
                    LazyVStack(alignment: .leading, spacing: 20) {
                        ForEach(rows) { row in
                            switch row {
                            case let .header(_, header):
                                groupHeader(header)
                                    .id(row.id)

                            case let .unit(unit):
                                let unitPartId = unit.partId ?? activePartId
                                unitCard(
                                    unit: unit,
                                    partId: unitPartId,
                                    mappedAnswers: mappedAnswers,
                                    flagged: flagged
                                )
                                .id(unit.key)
                                .onAppear {
                                    onUnitMaterialized?(unit.key)
                                }

                            case let .inlineChoice(partId):
                                if let panel = ui.inlineChoicePanels[partId] {
                                    PartChoicePanel(
                                        panel: panel,
                                        locale: locale,
                                        isEmbedded: true,
                                        onSelectOption: { code in
                                            if !panel.isLocked {
                                                onSelectChoiceOption(panel.partId, code)
                                            }
                                        },
                                        onToggleSubject: { code in
                                            if !panel.isLocked {
                                                onToggleChoiceSubject(panel.partId, code, panel.requiredSubjectCount)
                                            }
                                        },
                                        onConfirm: {
                                            if let code = panel.selectedOptionCode, !code.isEmpty {
                                                onConfirmPartChoice(panel.partId, code, panel.selectedSubjectCodes)
                                            }
                                        },
                                        onRetryLoadOptions: onRetryLoadChoiceOptions,
                                        onBackToMyExams: onBackToMyExams
                                    )
                                    .id(row.id)
                                    .background(anchorReader(partId: partId, itemId: nil))
                                    .accessibilityIdentifier("player.inlineChoice.\(partId)")
                                }

                            case let .inlineGeneration(partId):
                                if let panel = ui.inlineGenerationPanels[partId] {
                                    GenerationPanel(
                                        panel: panel,
                                        locale: locale,
                                        busyNoticeDelay: busyNoticeDelay,
                                        isEmbedded: true,
                                        onRetry: { onRetryGeneration(panel.partId) }
                                    )
                                    .id(row.id)
                                    .background(anchorReader(partId: partId, itemId: nil))
                                    .accessibilityIdentifier("player.inlineGeneration.\(partId)")
                                }
                            }
                        }
                    }
                    .padding(.horizontal, 16)
                    .padding(.vertical, 16)
                }
            }
            .coordinateSpace(name: "player.content.scroll")
            .onGeometryChange(for: CGFloat.self) { $0.size.height } action: { scrollViewportHeight = $0 }
            .scrollDismissesKeyboard(.interactively)
            .onScrollPhaseChange { oldPhase, newPhase in
                switch newPhase {
                case .interacting, .decelerating:
                    isUserScrollTracking = true
                case .idle:
                    if (oldPhase == .interacting || oldPhase == .decelerating),
                       Date() >= suppressTrackingUntil,
                       let top = Self.pickTopVisiblePosition(
                           from: latestAnchors,
                           viewportHeight: scrollViewportHeight > 0 ? scrollViewportHeight : nil
                       ),
                       !top.partId.isEmpty,
                       trackedPosition != top
                    {
                        onVisibleItemChanged(top.partId, top.itemId)
                    }
                    isUserScrollTracking = false
                default:
                    isUserScrollTracking = false
                }
            }
            .onPreferenceChange(VisibleUnitPreferenceKey.self) { anchors in
                latestAnchors = anchors
                guard isUserScrollTracking,
                      Date() >= suppressTrackingUntil,
                      let top = Self.pickTopVisiblePosition(
                          from: anchors,
                          viewportHeight: scrollViewportHeight > 0 ? scrollViewportHeight : nil
                      ),
                      !top.partId.isEmpty
                else {
                    return
                }
                if trackedPosition != top {
                    onVisibleItemChanged(top.partId, top.itemId)
                }
            }
            .onAppear {
                scrollToInitialPositionIfNeeded(rows: rows, proxy: proxy, scopeKey: contentScopeKey)
            }
            .onChange(of: contentScopeKey) { _, newScopeKey in
                scrollToInitialPositionIfNeeded(rows: rows, proxy: proxy, scopeKey: newScopeKey)
            }
            .onChange(of: scrollRequest) { _, request in
                guard let request else { return }
                performScroll(to: request.itemId, proxy: proxy, animated: true)
            }
            }
        }
        .accessibilityElement(children: .contain)
        .playerProbe("player.content")
    }

    private func scrollToInitialPositionIfNeeded(
        rows: [PlayerContentRow],
        proxy: ScrollViewProxy,
        scopeKey: String
    ) {
        guard !scopeKey.hasSuffix("::"), !rows.isEmpty else { return }
        guard lastInitialScrolledScopeKey != scopeKey else { return }
        guard let target = Self.resolveRestoreTarget(
            rows: rows,
            position: ui.savedPosition,
            fallbackItemId: ui.currentItemId,
            firstGridItemId: ui.allGridCells.first?.itemId
        ) else {
            lastInitialScrolledScopeKey = scopeKey
            return
        }
        lastInitialScrolledScopeKey = scopeKey
        performScroll(
            toRowId: target.rowId,
            leafItemId: target.leafItemId,
            proxy: proxy,
            animated: false
        )
    }

    static func resolveRestoreTarget(
        rows: [PlayerContentRow],
        position: Position?,
        fallbackItemId: ItemID?,
        firstGridItemId: ItemID? = nil
    ) -> PlayerRestoreTarget? {
        guard !rows.isEmpty else { return nil }

        func includePrecedingHeaders(for index: Int) -> Int {
            var scrollIdx = index
            while scrollIdx > 0 {
                if case .header = rows[scrollIdx - 1] {
                    scrollIdx -= 1
                } else {
                    break
                }
            }
            return scrollIdx
        }

        if let preferredItemId = position?.itemId, !preferredItemId.isEmpty {
            if let unitIdx = rows.firstIndex(where: { row in
                if case let .unit(unit) = row {
                    return unit.leafIdSet.contains(preferredItemId)
                }
                return false
            }) {
                let unitKey = rows[unitIdx].id
                let scrollIdx = includePrecedingHeaders(for: unitIdx)
                // Row 0 is a real target: SEQUENTIAL keeps this scroll view when the next part opens.
                if scrollIdx == 0 && unitKey == preferredItemId {
                    return PlayerRestoreTarget(rowId: rows[0].id, leafItemId: nil)
                }
                return PlayerRestoreTarget(
                    rowId: unitKey,
                    leafItemId: unitKey == preferredItemId ? nil : preferredItemId
                )
            }
        }

        if let preferredPartId = position?.partId, !preferredPartId.isEmpty {
            if let panelIdx = rows.firstIndex(where: { row in
                switch row {
                case let .inlineChoice(pid), let .inlineGeneration(pid):
                    return pid == preferredPartId
                default:
                    return false
                }
            }) {
                let scrollIdx = includePrecedingHeaders(for: panelIdx)
                return PlayerRestoreTarget(rowId: rows[scrollIdx].id, leafItemId: nil)
            }
            if let firstUnitIdx = rows.firstIndex(where: { row in
                if case let .unit(unit) = row {
                    return unit.partId == preferredPartId
                }
                return false
            }) {
                let scrollIdx = includePrecedingHeaders(for: firstUnitIdx)
                return PlayerRestoreTarget(rowId: rows[scrollIdx].id, leafItemId: nil)
            }
            if let headerIdx = rows.firstIndex(where: { row in
                if case let .header(_, .part(_, pid, _, _, _, _, _)) = row {
                    return pid == preferredPartId
                }
                return false
            }) {
                return PlayerRestoreTarget(rowId: rows[headerIdx].id, leafItemId: nil)
            }
        }

        if let fallbackItemId, !fallbackItemId.isEmpty, fallbackItemId != firstGridItemId {
            if let unitIdx = rows.firstIndex(where: { row in
                if case let .unit(unit) = row {
                    return unit.leafIdSet.contains(fallbackItemId)
                }
                return false
            }) {
                let unitKey = rows[unitIdx].id
                return PlayerRestoreTarget(
                    rowId: unitKey,
                    leafItemId: unitKey == fallbackItemId ? nil : fallbackItemId
                )
            }
        }

        return nil
    }

    private func unitKey(containing itemId: ItemID) -> String? {
        for group in ui.unitGroups {
            for unit in group.units where unit.leafIdSet.contains(itemId) {
                return unit.key
            }
        }
        return nil
    }

    private func performScroll(to itemId: ItemID, proxy: ScrollViewProxy, animated: Bool) {
        let outerTarget = unitKey(containing: itemId) ?? itemId
        performScroll(
            toRowId: outerTarget,
            leafItemId: outerTarget == itemId ? nil : itemId,
            proxy: proxy,
            animated: animated
        )
    }

    private func performScroll(
        toRowId outerTarget: String,
        leafItemId: ItemID?,
        proxy: ScrollViewProxy,
        animated: Bool
    ) {
        suppressTrackingUntil = Date().addingTimeInterval(0.6)
        isUserScrollTracking = false

        let scrollToOuter = {
            if animated {
                Motion.withAnimation(reduceMotion: reduceMotion, Motion.fast) {
                    proxy.scrollTo(outerTarget, anchor: .top)
                }
            } else {
                proxy.scrollTo(outerTarget, anchor: .top)
            }
        }
        let scrollToLeaf = {
            guard let leafItemId else { return }
            if animated {
                Motion.withAnimation(reduceMotion: reduceMotion, Motion.fast) {
                    proxy.scrollTo(leafItemId, anchor: .top)
                }
            } else {
                proxy.scrollTo(leafItemId, anchor: .top)
            }
        }

        scrollToOuter()
        DispatchQueue.main.async {
            scrollToOuter()
            if leafItemId != nil {
                DispatchQueue.main.async {
                    scrollToLeaf()
                }
            }
        }
        Task { @MainActor in
            try? await Task.sleep(for: .milliseconds(80))
            scrollToOuter()
            if leafItemId != nil {
                try? await Task.sleep(for: .milliseconds(40))
                scrollToLeaf()
            }
        }
    }

    @ViewBuilder
    private func groupHeader(_ header: UnitGroupHeader) -> some View {
        switch header {
        case .none:
            EmptyView()

        case let .part(_, partId, _, name, fromNo, toNo, questionCount):
            VStack(alignment: .leading, spacing: 4) {
                Text(name)
                    .font(.headline.weight(.bold))
                    .foregroundStyle(palette.primaryTextColor)
                    .fixedSize(horizontal: false, vertical: true)
                    .accessibilityAddTraits(.isHeader)
                if let fromNo, let toNo, questionCount > 0 {
                    let range = PlayerStrings.text(
                        "attempt.subjects.range",
                        locale: locale,
                        replacements: ["from": String(fromNo), "to": String(toNo)]
                    )
                    let countText = PlayerStrings.plural("attempt.subjects.questionCount", count: questionCount, locale: locale)
                    Text("\(range) · \(countText)")
                        .font(.caption.weight(.medium))
                        .foregroundStyle(palette.textMutedColor)
                        .fixedSize(horizontal: false, vertical: true)
                }
            }
            .padding(.horizontal, 14)
            .padding(.vertical, 10)
            .frame(maxWidth: .infinity, alignment: .leading)
            .background(
                RoundedRectangle(cornerRadius: 12, style: .continuous)
                    .fill(palette.primaryContainerColor)
            )
            .overlay(
                RoundedRectangle(cornerRadius: 12, style: .continuous)
                    .strokeBorder(palette.primaryFillColor.opacity(0.35), lineWidth: 1)
            )
            .accessibilityElement(children: .combine)
            .playerProbe("player.group.part.\(partId)", label: name)

        case let .segment(key, code, name, fromNo, toNo, commandCount, maxPoints, isUngrouped):
            let title: String = {
                if isUngrouped {
                    return PlayerStrings.text("attempt.segments.ungrouped", locale: locale)
                }
                if let name, !name.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
                    return name
                }
                if let code, !code.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
                    return code
                }
                return PlayerStrings.text(
                    "attempt.segments.range",
                    locale: locale,
                    replacements: ["from": String(fromNo), "to": String(toNo)]
                )
            }()
            var metaParts: [String] = [
                PlayerStrings.text(
                    "attempt.segments.range",
                    locale: locale,
                    replacements: ["from": String(fromNo), "to": String(toNo)]
                )
            ]
            let _ = {
                if let commandCount, commandCount > 0 {
                    metaParts.append(PlayerStrings.plural("attempt.segments.commands", count: commandCount, locale: locale))
                }
                if let maxPoints, maxPoints > 0 {
                    metaParts.append(
                        PlayerStrings.text(
                            "attempt.segments.maxPoints",
                            locale: locale,
                            replacements: ["points": PlayerStrings.formatPoints(maxPoints, locale: locale)]
                        )
                    )
                }
            }()

            VStack(alignment: .leading, spacing: 4) {
                Text(title)
                    .font(.headline.weight(.bold))
                    .foregroundStyle(palette.textColor)
                    .fixedSize(horizontal: false, vertical: true)
                    .accessibilityAddTraits(.isHeader)
                Text(metaParts.joined(separator: " · "))
                    .font(.caption.weight(.medium))
                    .foregroundStyle(palette.textMutedColor)
                    .fixedSize(horizontal: false, vertical: true)
            }
            .padding(.horizontal, 14)
            .padding(.vertical, 10)
            .frame(maxWidth: .infinity, alignment: .leading)
            .background(
                RoundedRectangle(cornerRadius: 12, style: .continuous)
                    .fill(palette.bgSubtleColor)
            )
            .overlay(
                RoundedRectangle(cornerRadius: 12, style: .continuous)
                    .strokeBorder(palette.borderColor, lineWidth: 1)
            )
            .accessibilityElement(children: .combine)
            .playerProbe("player.group.segment.\(key)", label: title)

        case let .subject(key, subjectCode, fromNo, toNo, questionCount):
            let resolvedName = SubjectNames.resolve(
                code: subjectCode,
                prepareSubjects: ui.subjectsByCode,
                locale: locale
            )
            let heading = PlayerStrings.text(
                "attempt.subjects.heading",
                locale: locale,
                replacements: ["name": resolvedName]
            )
            let range = PlayerStrings.text(
                "attempt.subjects.range",
                locale: locale,
                replacements: ["from": String(fromNo), "to": String(toNo)]
            )
            let countText = PlayerStrings.plural("attempt.subjects.questionCount", count: questionCount, locale: locale)

            VStack(alignment: .leading, spacing: 4) {
                Text(heading)
                    .font(.headline.weight(.bold))
                    .foregroundStyle(palette.primaryTextColor)
                    .fixedSize(horizontal: false, vertical: true)
                    .accessibilityAddTraits(.isHeader)
                Text("\(range) · \(countText)")
                    .font(.caption.weight(.medium))
                    .foregroundStyle(palette.textMutedColor)
                    .fixedSize(horizontal: false, vertical: true)
            }
            .padding(.horizontal, 14)
            .padding(.vertical, 10)
            .frame(maxWidth: .infinity, alignment: .leading)
            .background(
                RoundedRectangle(cornerRadius: 12, style: .continuous)
                    .fill(palette.primaryContainerColor)
            )
            .overlay(
                RoundedRectangle(cornerRadius: 12, style: .continuous)
                    .strokeBorder(palette.primaryFillColor.opacity(0.35), lineWidth: 1)
            )
            .accessibilityElement(children: .combine)
            .accessibilityIdentifier("player.group.subject.\(key)")
        }
    }

    @ViewBuilder
    private func unitCard(
        unit: QuestionDisplayUnit,
        partId: PartID,
        mappedAnswers: [String: AnswerValue],
        flagged: Set<String>
    ) -> some View {
        let cardWidth = contentWidth.map { max($0 - 60, 220) }

        if duoRightPaneQuestionsOnly,
           case let .questionSet(_, _, _, _, _, children) = unit.questionItem
        {
            VStack(alignment: .leading, spacing: 16) {
                ForEach(Array(zip(unit.childItems, children)), id: \.1.id) { rawChild, mappedChild in
                    let childId = mappedChild.id
                    let childMode = ui.questionMode(for: childId, partId: partId, answers: answers)
                    singleQuestionCard(
                        item: mappedChild,
                        rawItem: rawChild,
                        partId: partId,
                        mode: childMode,
                        mappedAnswers: mappedAnswers,
                        flagged: flagged,
                        cardWidth: cardWidth,
                        showsAttachments: false
                    )
                    .id(childId)
                    .background(anchorReader(partId: partId, itemId: childId))
                }
            }
        } else if unit.kind == .questionSet {
            let anyChildEditable = unit.leafIds.contains {
                ui.questionMode(for: $0, partId: partId, answers: answers).isAnswering
            }
            let setMode: QuestionMode = anyChildEditable ? .answering : .locked
            let firstLeafId = unit.leafIds.first ?? unit.key

            VStack(alignment: .leading, spacing: 12) {
                QuestionView(
                    item: unit.questionItem,
                    answers: mappedAnswers,
                    mode: setMode,
                    flaggedIds: flagged,
                    onAnswer: { itemId, value in
                        guard ui.questionMode(for: itemId, partId: partId, answers: answers).isAnswering else { return }
                        onAnswer(itemId, value)
                    },
                    onFlag: { itemId, nextFlag in
                        guard ui.questionMode(for: itemId, partId: partId, answers: answers).isAnswering else { return }
                        onFlag(itemId, nextFlag)
                    },
                    assets: assets,
                    formulaEngine: formulaEngine,
                    locale: locale,
                    fixedWidth: cardWidth,
                    forceTwoColumn: useTwoColumnForQuestionSet,
                    blankNumbers: unit.blankNumbers
                ) {
                    questionSetAttachmentsSlot(unit: unit, partId: partId, mode: setMode)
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
            .background(anchorReader(partId: partId, itemId: firstLeafId))
            .accessibilityElement(children: .contain)
            .accessibilityIdentifier("player.unit.\(unit.key)")
        } else {
            let itemId = unit.questionItem.id
            let mode = ui.questionMode(for: itemId, partId: partId, answers: answers)
            singleQuestionCard(
                item: unit.questionItem,
                rawItem: unit.parentItem,
                partId: partId,
                mode: mode,
                mappedAnswers: mappedAnswers,
                flagged: flagged,
                cardWidth: cardWidth
            )
            .background(anchorReader(partId: partId, itemId: itemId))
        }
    }

    private func singleQuestionCard(
        item: QuestionItem,
        rawItem: Components.Schemas.AttemptItemView,
        partId: PartID,
        mode: QuestionMode,
        mappedAnswers: [String: AnswerValue],
        flagged: Set<String>,
        cardWidth: CGFloat?,
        showsAttachments: Bool = true
    ) -> some View {
        QuestionView(
            item: item,
            answer: mappedAnswers[item.id],
            answers: mappedAnswers,
            mode: mode,
            flagged: flagged.contains(item.id),
            flaggedIds: flagged,
            onAnswer: { itemId, value in
                guard mode.isAnswering else { return }
                onAnswer(itemId, value)
            },
            onFlag: { itemId, nextFlag in
                guard mode.isAnswering else { return }
                onFlag(itemId, nextFlag)
            },
            assets: assets,
            formulaEngine: formulaEngine,
            locale: locale,
            fixedWidth: cardWidth
        ) {
            if showsAttachments {
                attachmentsSlot(item: rawItem, partId: partId, mode: mode)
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
        .accessibilityIdentifier("player.unit.\(item.id)")
    }

    @ViewBuilder
    private func attachmentsSlot(
        item: Components.Schemas.AttemptItemView,
        partId: PartID,
        mode: QuestionMode
    ) -> some View {
        if let attachmentHost, let list = item.attachments, !list.isEmpty {
            attachmentHost.attachmentsView(
                for: PlayerAttachmentContext(
                    attemptId: attemptId,
                    partId: partId,
                    item: item,
                    canInteract: ui.canUseAttachments && mode.isAnswering,
                    isLocked: !mode.isAnswering,
                    locale: locale
                )
            )
        }
    }

    @ViewBuilder
    private func questionSetAttachmentsSlot(
        unit: QuestionDisplayUnit,
        partId: PartID,
        mode: QuestionMode
    ) -> some View {
        if let attachmentHost,
           PlayerAttachmentContext.hasQuestionSetAttachments(parent: unit.parentItem, children: unit.childItems)
        {
            attachmentHost.attachmentsView(
                for: PlayerAttachmentContext(
                    attemptId: attemptId,
                    partId: partId,
                    item: unit.parentItem,
                    childItems: unit.childItems,
                    canInteract: ui.canUseAttachments && mode.isAnswering,
                    isLocked: !mode.isAnswering,
                    locale: locale
                )
            )
        }
    }

    private func anchorReader(partId: PartID, itemId: ItemID?) -> some View {
        GeometryReader { geo in
            let frame = geo.frame(in: .named("player.content.scroll"))
            Color.clear.preference(
                key: VisibleUnitPreferenceKey.self,
                value: [
                    VisibleContentAnchor(
                        partId: partId,
                        itemId: itemId,
                        minY: frame.minY,
                        maxY: frame.maxY
                    )
                ]
            )
        }
    }

    static func pickTopVisiblePosition(
        from anchors: [VisibleContentAnchor],
        viewportHeight: CGFloat? = nil
    ) -> Position? {
        guard !anchors.isEmpty else { return nil }
        let inViewport: [VisibleContentAnchor]
        if let viewportHeight, viewportHeight > 0 {
            inViewport = anchors.filter { $0.maxY > 0 && $0.minY < viewportHeight }
        } else {
            inViewport = anchors.filter { $0.maxY > 0 }
        }
        guard !inViewport.isEmpty else { return nil }
        let sorted = inViewport.sorted { $0.minY < $1.minY }
        if let firstVisible = sorted.first(where: { $0.minY >= -40 || $0.maxY > 40 }) {
            return Position(partId: firstVisible.partId, itemId: firstVisible.itemId)
        }
        guard let first = sorted.first else { return nil }
        return Position(partId: first.partId, itemId: first.itemId)
    }
}

struct DuoPassagePane: View {
    let attemptId: String
    let ui: PlayerUI
    let answers: [ItemID: LocalAnswer]
    let locale: AppLocale
    let assets: AttemptAssetSource?
    let formulaEngine: any FormulaEngine
    let paneWidth: CGFloat?

    @Environment(\.brandPalette) private var palette
    @Environment(\.playerAttachmentHost) private var attachmentHost

    private var activeQuestionSetUnit: QuestionDisplayUnit? {
        guard let currentId = ui.currentItemId else { return nil }
        for group in ui.unitGroups {
            for unit in group.units where unit.kind == .questionSet {
                if unit.leafIdSet.contains(currentId) {
                    return unit
                }
            }
        }
        return nil
    }

    var body: some View {
        if let unit = activeQuestionSetUnit,
           case let .questionSet(_, _, _, stem, passage, children) = unit.questionItem
        {
            let blankNumbers: [Int] = {
                if let unitBlanks = unit.blankNumbers, !unitBlanks.isEmpty {
                    return unitBlanks
                }
                return children.map(\.displayNo)
            }()
            let range = unit.questionItem.displayRange
            let rangeText = QuestionStrings.questionRangeLabel(from: range.from, to: range.to, locale: locale)
            let caption = QuestionStrings.setPassageCaption(from: range.from, to: range.to, locale: locale)
            let richWidth = paneWidth.map { max($0 - 32, 160) }
            let unitPartId = unit.partId ?? ui.activePart?.partId
            let anyChildEditable = unit.leafIds.contains {
                ui.questionMode(for: $0, partId: unitPartId, answers: answers).isAnswering
            }
            let setMode: QuestionMode = anyChildEditable ? .answering : .locked

            ScrollView {
                VStack(alignment: .leading, spacing: 12) {
                    HStack(spacing: 8) {
                        Text(rangeText)
                            .font(.caption.weight(.bold))
                            .foregroundStyle(palette.primaryTextColor)
                            .padding(.horizontal, 10)
                            .padding(.vertical, 4)
                            .background(Capsule().fill(palette.primaryContainerColor))
                        Text(caption)
                            .font(.caption.weight(.semibold))
                            .foregroundStyle(palette.textSecondaryColor)
                            .fixedSize(horizontal: false, vertical: true)
                    }

                    if let attachmentHost,
                       PlayerAttachmentContext.hasQuestionSetAttachments(parent: unit.parentItem, children: unit.childItems),
                       let partId = unitPartId
                    {
                        attachmentHost.attachmentsView(
                            for: PlayerAttachmentContext(
                                attemptId: attemptId,
                                partId: partId,
                                item: unit.parentItem,
                                childItems: unit.childItems,
                                canInteract: ui.canUseAttachments && setMode.isAnswering,
                                isLocked: !setMode.isAnswering,
                                locale: locale
                            )
                        )
                    }

                    if let stem, !stem.isEmpty {
                        QuestionRichText(
                            document: RichHTMLParser.parse(stem),
                            assets: assets,
                            mode: setMode.richContentMode,
                            formulaEngine: formulaEngine,
                            locale: locale,
                            fixedWidth: richWidth
                        )
                    }

                    if !passage.isEmpty {
                        QuestionRichText(
                            document: RichHTMLParser.parse(passage),
                            assets: assets,
                            mode: setMode.richContentMode,
                            blankNumbers: blankNumbers,
                            formulaEngine: formulaEngine,
                            locale: locale,
                            fixedWidth: richWidth
                        )
                    }
                }
                .padding(14)
                .frame(maxWidth: .infinity, alignment: .leading)
            }
            .background(palette.bgSubtleColor)
            .overlay(alignment: .leading) {
                Rectangle()
                    .fill(palette.borderColor)
                    .frame(width: 1)
            }
            .accessibilityElement(children: .contain)
            .playerProbe("player.duo.passagePane", label: rangeText)
        }
    }
}
