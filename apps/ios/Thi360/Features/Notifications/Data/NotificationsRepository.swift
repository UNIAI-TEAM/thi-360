import Foundation

actor NotificationsRepository {
    static let defaultPageSize = 20

    private let api: any NotificationsAPIClient

    init(api: any NotificationsAPIClient) {
        self.api = api
    }

    init(apiClient: MobileAPIClient) {
        self.init(api: OpenAPINotificationsAPI(apiClient: apiClient))
    }

    func list(page: Int = 0, size: Int = NotificationsRepository.defaultPageSize) async throws -> NotificationPage {
        try await api.listNotifications(page: page, size: size)
    }

    func getNotification(id: String) async throws -> StudentNotification {
        try await api.getNotification(id: id)
    }

    func unreadCount() async throws -> Int {
        try await api.unreadCount()
    }

    func markRead(id: String) async throws {
        try await api.markRead(id: id)
    }

    func markAllRead() async throws {
        try await api.markAllRead()
    }
}
