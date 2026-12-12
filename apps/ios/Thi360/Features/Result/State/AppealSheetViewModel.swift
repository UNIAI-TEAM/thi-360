import Foundation
import Observation

@Observable
@MainActor
final class AppealSheetViewModel {
    static let minReasonLength = 20
    static let maxReasonLength = 1000

    let attemptId: String
    let idempotencyKey: String

    private(set) var itemsState: LoadState<[AppealSelectableEssayItem]> = .loading
    var selectedItemIds: Set<String> = []
    var reason: String = ""
    private(set) var validationErrorKey: String?
    private(set) var submitErrorKey: String?
    private(set) var isSubmitting: Bool = false
    private(set) var submittedResult: SubmittedAppealResult?

    @ObservationIgnored private let repository: ResultRepository
    @ObservationIgnored private let preloadedItems: [AppealSelectableEssayItem]?

    init(
        attemptId: String,
        repository: ResultRepository,
        idempotencyKey: String = UUID().uuidString,
        preloadedItems: [AppealSelectableEssayItem]? = nil
    ) {
        self.attemptId = attemptId
        self.repository = repository
        self.idempotencyKey = idempotencyKey
        self.preloadedItems = preloadedItems
        if let preloadedItems {
            self.itemsState = preloadedItems.isEmpty ? .empty : .loaded(value: preloadedItems, stale: false)
        }
    }

    var selectableItems: [AppealSelectableEssayItem] {
        guard case let .loaded(items, _) = itemsState else { return [] }
        return items
    }

    var trimmedReason: String {
        reason.trimmingCharacters(in: .whitespacesAndNewlines)
    }

    var trimmedReasonLength: Int {
        trimmedReason.utf16.count
    }

    var canSubmitNow: Bool {
        !isSubmitting
            && !selectedItemIds.isEmpty
            && trimmedReasonLength >= Self.minReasonLength
            && trimmedReasonLength <= Self.maxReasonLength
    }

    func loadItemsIfNeeded() async {
        if preloadedItems != nil { return }
        if case .loaded = itemsState { return }
        await loadItems()
    }

    func loadItems() async {
        itemsState = .loading
        do {
            let items = try await repository.selectableAppealEssayItems(attemptId: attemptId)
            itemsState = items.isEmpty ? .empty : .loaded(value: items, stale: false)
        } catch {
            let classified = LoadFailureKind.classify(MobileApiError.classify(error))
            itemsState = .failed(kind: classified.kind, canRetry: classified.canRetry, retryAfter: classified.retryAfter)
        }
    }

    func toggleItem(_ itemId: String) {
        if selectedItemIds.contains(itemId) {
            selectedItemIds.remove(itemId)
        } else {
            selectedItemIds.insert(itemId)
        }
        if validationErrorKey == "result.appeal.validation.selectItem", !selectedItemIds.isEmpty {
            validationErrorKey = nil
        }
    }

    func updateReason(_ newValue: String) {
        reason = newValue
        if validationErrorKey == "result.appeal.validation.reasonTooShort",
           trimmedReasonLength >= Self.minReasonLength
        {
            validationErrorKey = nil
        } else if validationErrorKey == "result.appeal.validation.reasonTooLong",
                  trimmedReasonLength <= Self.maxReasonLength
        {
            validationErrorKey = nil
        }
    }

    @discardableResult
    func submit() async -> Bool {
        guard !isSubmitting else { return false }
        submitErrorKey = nil

        if selectedItemIds.isEmpty {
            validationErrorKey = "result.appeal.validation.selectItem"
            return false
        }
        if trimmedReasonLength < Self.minReasonLength {
            validationErrorKey = "result.appeal.validation.reasonTooShort"
            return false
        }
        if trimmedReasonLength > Self.maxReasonLength {
            validationErrorKey = "result.appeal.validation.reasonTooLong"
            return false
        }
        validationErrorKey = nil

        let orderedIds = selectableItems
            .filter { selectedItemIds.contains($0.itemId) }
            .map(\.itemId)
        if orderedIds.isEmpty {
            validationErrorKey = "result.appeal.validation.selectItem"
            return false
        }

        isSubmitting = true
        defer { isSubmitting = false }

        do {
            let submitted = try await repository.submitAppeal(
                attemptId: attemptId,
                itemIds: orderedIds,
                reason: trimmedReason,
                idempotencyKey: idempotencyKey
            )
            submittedResult = submitted
            return true
        } catch {
            submitErrorKey = Self.friendlyErrorKey(for: MobileApiError.classify(error))
            return false
        }
    }

    static func friendlyErrorKey(for error: MobileApiError) -> String {
        if error.isOfflineOrConnectivity {
            return "result.appeal.error.network"
        }
        switch error.apiCode {
        case "APPEAL_WINDOW_CLOSED":
            return "result.appeal.error.windowClosed"
        case "APPEAL_LIMIT_REACHED":
            return "result.appeal.error.limitReached"
        case "REGRADE_ALREADY_OPEN":
            return "result.appeal.error.alreadyOpen"
        case "REGRADE_NOT_ALLOWED":
            return "result.appeal.error.notAllowed"
        case "APPEAL_ITEM_INVALID":
            return "result.appeal.error.itemInvalid"
        case "APPEAL_REASON_INVALID":
            return "result.appeal.error.reasonInvalid"
        default:
            return "result.appeal.error.generic"
        }
    }
}
