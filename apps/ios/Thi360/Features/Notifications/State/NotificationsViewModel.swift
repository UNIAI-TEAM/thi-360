import Foundation
import Observation

@Observable
@MainActor
final class NotificationsViewModel {
    private(set) var loadState: LoadState<[StudentNotificationItem]> = .loading
    private(set) var hasMorePages: Bool = false
    private(set) var isLoadingMore: Bool = false
    private(set) var isMarkingAllRead: Bool = false
    private(set) var actionErrorKey: String?

    @ObservationIgnored private let repository: NotificationsRepository
    @ObservationIgnored private let bellModel: NotificationBellModel?
    @ObservationIgnored private let clock: any AppClock
    @ObservationIgnored private var currentPage: Int = 0
    @ObservationIgnored private var items: [StudentNotificationItem] = []
    @ObservationIgnored private var inFlightReadIds: Set<String> = []
    @ObservationIgnored private var confirmedReadIds: Set<String> = []

    init(
        repository: NotificationsRepository,
        bellModel: NotificationBellModel? = nil,
        clock: any AppClock = SystemClock()
    ) {
        self.repository = repository
        self.bellModel = bellModel
        self.clock = clock
    }

    var hasUnreadItems: Bool {
        items.contains(where: \.isUnread) || (bellModel?.unreadCount ?? 0) > 0
    }

    func loadInitial() async {
        actionErrorKey = nil
        loadState = .loading
        do {
            let page = try await repository.list(page: 0, size: NotificationsRepository.defaultPageSize)
            currentPage = page.page
            hasMorePages = page.hasMorePages
            items = page.items
            confirmedReadIds.removeAll()
            loadState = items.isEmpty ? .empty : .loaded(value: items, stale: false)
        } catch {
            let classified = LoadFailureKind.classify(MobileApiError.classify(error))
            loadState = .failed(kind: classified.kind, canRetry: classified.canRetry, retryAfter: classified.retryAfter)
        }
    }

    func loadMore() async {
        guard hasMorePages, !isLoadingMore else { return }
        isLoadingMore = true
        actionErrorKey = nil
        defer { isLoadingMore = false }

        do {
            let next = try await repository.list(page: currentPage + 1, size: NotificationsRepository.defaultPageSize)
            currentPage = next.page
            hasMorePages = next.hasMorePages
            let existingIds = Set(items.map(\.id))
            let appended = next.items.filter { !existingIds.contains($0.id) }
            items.append(contentsOf: appended)
            loadState = items.isEmpty ? .empty : .loaded(value: items, stale: false)
        } catch {
            actionErrorKey = "notifications.error.loadMore"
        }
    }

    func openNotification(
        _ item: StudentNotification,
        onOpenAttemptResult: (String) -> Void,
        onOpenAnnouncement: (AnnouncementNotificationData) -> Void = { _ in }
    ) async {
        actionErrorKey = nil
        let currentItem = items.first(where: { $0.id == item.id }) ?? item
        var resolvedItem = currentItem
        if currentItem.isUnread && !confirmedReadIds.contains(item.id) && !inFlightReadIds.contains(item.id) {
            inFlightReadIds.insert(item.id)
            defer { inFlightReadIds.remove(item.id) }
            let badgeToken = bellModel?.beginMarkRead()
            do {
                try await repository.markRead(id: item.id)
                confirmedReadIds.insert(item.id)
                let now = clock.now
                resolvedItem = currentItem.markedRead(at: now)
                items = items.map { existing in
                    existing.id == item.id ? existing.markedRead(at: now) : existing
                }
                if !items.isEmpty {
                    loadState = .loaded(value: items, stale: false)
                }
                if let bellModel, let badgeToken {
                    await bellModel.completeMarkRead(notificationId: item.id, token: badgeToken)
                }
            } catch {
                await bellModel?.refreshUnreadCountNow()
            }
        }
        switch resolvedItem {
        case let .system(system):
            onOpenAttemptResult(system.attemptId)
        case let .announcement(announcement):
            onOpenAnnouncement(announcement)
        }
    }

    func markAllRead() async {
        guard !isMarkingAllRead, hasUnreadItems else { return }
        isMarkingAllRead = true
        actionErrorKey = nil
        defer { isMarkingAllRead = false }

        do {
            try await repository.markAllRead()
            let now = clock.now
            confirmedReadIds.formUnion(items.map(\.id))
            items = items.map { $0.markedRead(at: now) }
            if !items.isEmpty {
                loadState = .loaded(value: items, stale: false)
            }
            bellModel?.clearUnread()
        } catch {
            actionErrorKey = "notifications.error.markAllRead"
        }
    }

    func setStateForTesting(
        loadState: LoadState<[StudentNotificationItem]>,
        hasMorePages: Bool = false
    ) {
        self.loadState = loadState
        self.hasMorePages = hasMorePages
        if case let .loaded(loadedItems, _) = loadState {
            self.items = loadedItems
        } else {
            self.items = []
        }
    }
}
