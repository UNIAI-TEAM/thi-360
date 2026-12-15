import Foundation

enum UpdateState: Equatable, Sendable {
    case none
    case recommended(build: Int64)
    case required
}
