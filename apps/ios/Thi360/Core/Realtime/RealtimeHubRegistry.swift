import Foundation

@MainActor
final class RealtimeHubRegistry {
    static let shared = RealtimeHubRegistry()

    private weak var liveHub: RealtimeHub?

    private static var isRunningTests: Bool {
        ProcessInfo.processInfo.environment["XCTestConfigurationFilePath"] != nil
    }

    var defaultHub: RealtimeHub? {
        guard !Self.isRunningTests else { return nil }
        return liveHub
    }

    func registerLiveHub(_ hub: RealtimeHub?) {
        guard !Self.isRunningTests else { return }
        liveHub = hub
    }
}
