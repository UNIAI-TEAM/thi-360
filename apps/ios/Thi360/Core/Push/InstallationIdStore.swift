import Foundation

struct InstallationState: Codable, Equatable, Sendable {
    let installationId: String
    var hasPromptedPushPermission: Bool
    var permissionDeferred: Bool
    var clientSequence: Int64

    init(
        installationId: String,
        hasPromptedPushPermission: Bool = false,
        permissionDeferred: Bool = false,
        clientSequence: Int64 = 0
    ) {
        self.installationId = installationId
        self.hasPromptedPushPermission = hasPromptedPushPermission
        self.permissionDeferred = permissionDeferred
        self.clientSequence = clientSequence
    }
}

protocol InstallationIdStoring: Sendable {
    var installationId: String { get }
    var hasPromptedPushPermission: Bool { get }
    var permissionDeferred: Bool { get }
    var currentSequence: Int64 { get }
    var fileURL: URL { get }
    @discardableResult
    func nextSequence() -> Int64
    func markPermissionPrompted(deferred: Bool)
    func clearDeferred()
}

final class InstallationIdStore: InstallationIdStoring, @unchecked Sendable {
    static let defaultFilename = "installation.json"

    let fileURL: URL
    private let lock = NSLock()
    private var cached: InstallationState

    init(directoryURL: URL = InstallationIdStore.defaultDirectoryURL()) {
        let resolvedDir = directoryURL
        let resolvedFile = resolvedDir.appendingPathComponent(Self.defaultFilename, isDirectory: false)
        self.fileURL = resolvedFile
        self.cached = Self.loadOrCreate(directoryURL: resolvedDir, fileURL: resolvedFile)
    }

    static func defaultDirectoryURL() -> URL {
        let appSupport = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask).first
            ?? FileManager.default.temporaryDirectory
        return appSupport.appendingPathComponent("Thi360Push", isDirectory: true)
    }

    var installationId: String {
        lock.lock()
        defer { lock.unlock() }
        return cached.installationId
    }

    var hasPromptedPushPermission: Bool {
        lock.lock()
        defer { lock.unlock() }
        return cached.hasPromptedPushPermission
    }

    var permissionDeferred: Bool {
        lock.lock()
        defer { lock.unlock() }
        return cached.permissionDeferred
    }

    var currentSequence: Int64 {
        lock.lock()
        defer { lock.unlock() }
        return cached.clientSequence
    }

    @discardableResult
    func nextSequence() -> Int64 {
        lock.lock()
        defer { lock.unlock() }
        cached.clientSequence += 1
        Self.persist(cached, directoryURL: fileURL.deletingLastPathComponent(), fileURL: fileURL)
        return cached.clientSequence
    }

    func markPermissionPrompted(deferred: Bool) {
        lock.lock()
        defer { lock.unlock() }
        cached.hasPromptedPushPermission = true
        cached.permissionDeferred = deferred
        Self.persist(cached, directoryURL: fileURL.deletingLastPathComponent(), fileURL: fileURL)
    }

    func clearDeferred() {
        lock.lock()
        defer { lock.unlock() }
        if cached.permissionDeferred {
            cached.permissionDeferred = false
            Self.persist(cached, directoryURL: fileURL.deletingLastPathComponent(), fileURL: fileURL)
        }
    }

    private static func loadOrCreate(directoryURL: URL, fileURL: URL) -> InstallationState {
        if let data = try? Data(contentsOf: fileURL),
           let decoded = try? JSONDecoder().decode(InstallationState.self, from: data),
           UUID(uuidString: decoded.installationId) != nil
        {
            try? AccountScopedStore.excludeFromBackup(directoryURL)
            try? AccountScopedStore.excludeFromBackup(fileURL)
            return decoded
        }

        let created = InstallationState(installationId: UUID().uuidString.lowercased())
        persist(created, directoryURL: directoryURL, fileURL: fileURL)
        return created
    }

    private static func persist(_ state: InstallationState, directoryURL: URL, fileURL: URL) {
        let fm = FileManager.default
        try? fm.createDirectory(at: directoryURL, withIntermediateDirectories: true)
        try? AccountScopedStore.excludeFromBackup(directoryURL)
        if let data = try? JSONEncoder().encode(state) {
            try? data.write(to: fileURL, options: [.atomic, .completeFileProtectionUntilFirstUserAuthentication])
            try? AccountScopedStore.excludeFromBackup(fileURL)
        }
    }
}
