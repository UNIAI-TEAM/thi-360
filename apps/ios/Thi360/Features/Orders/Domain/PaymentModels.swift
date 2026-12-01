import Foundation

enum OrderActionErrorKey: String, Equatable, Hashable, Sendable, CaseIterable {
    case orderNotFound = "ORDER_NOT_FOUND"
    case orderNotPending = "ORDER_NOT_PENDING"
    case rateLimited = "RATE_LIMITED"
    case generic = "generic"

    var messageKey: String {
        "orders.errors.\(rawValue)"
    }
}
