import Foundation

final class RealtimeHubRegistry: @unchecked Sendable {
    static let shared = RealtimeHubRegistry()

    private let lock = NSLock()
    private weak var liveHub: RealtimeHub?

    private static var isRunningTests: Bool {
        ProcessInfo.processInfo.environment["XCTestConfigurationFilePath"] != nil
    }

    var defaultHub: RealtimeHub? {
        guard !Self.isRunningTests else { return nil }
        return lock.withLock { liveHub }
    }

    func registerLiveHub(_ hub: RealtimeHub?) {
        guard !Self.isRunningTests else { return }
        lock.withLock { liveHub = hub }
    }
}
