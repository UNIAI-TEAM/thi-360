import Foundation

struct PushSessionContext: Equatable, Sendable {
    let sessionId: String
    let accountId: String?
}

actor PushRegistrationCoordinator {
    let installationStore: any InstallationIdStoring
    let stateStore: any PushStateStoring
    let api: any PushDeviceAPIClient
    let apsEnvironmentReader: any APSEnvironmentReading
    let appVersionProvider: @Sendable () -> String?
    let localeProvider: @Sendable () async -> AppLocale
    let logger: RedactingAppLogger

    init(
        installationStore: any InstallationIdStoring,
        stateStore: any PushStateStoring,
        api: any PushDeviceAPIClient,
        apsEnvironmentReader: any APSEnvironmentReading = BundleAPSEnvironmentReader(),
        appVersionProvider: @escaping @Sendable () -> String? = {
            Bundle.main.object(forInfoDictionaryKey: "CFBundleShortVersionString") as? String
        },
        localeProvider: @escaping @Sendable () async -> AppLocale = { .vi },
        logger: RedactingAppLogger = RedactingAppLogger()
    ) {
        self.installationStore = installationStore
        self.stateStore = stateStore
        self.api = api
        self.apsEnvironmentReader = apsEnvironmentReader
        self.appVersionProvider = appVersionProvider
        self.localeProvider = localeProvider
        self.logger = logger
    }

    func unregisterForLogout(session: PushSessionContext?, timeout: Duration = .seconds(5)) async {
        _ = session
        _ = timeout
    }
}
