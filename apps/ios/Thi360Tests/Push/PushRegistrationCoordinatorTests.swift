import Foundation
import XCTest
@testable import Thi360

private final class RecordingPushDeviceAPI: PushDeviceAPIClient, @unchecked Sendable {
    struct RecordedPut: Equatable, Sendable {
        let installationId: String
        let payload: PushRegisterPayload
    }

    struct RecordedDelete: Equatable, Sendable {
        let installationId: String
        let registrationVersion: Int32
        let sequence: Int64
    }

    private let lock = NSLock()
    private var _puts: [RecordedPut] = []
    private var _deletes: [RecordedDelete] = []
    private var putHandler: (@Sendable (String, PushRegisterPayload) async throws -> PushRegisterResult)?
    private var deleteHandler: (@Sendable (String, Int32, Int64) async throws -> PushUnregisterResult)?

    var puts: [RecordedPut] {
        lock.lock()
        defer { lock.unlock() }
        return _puts
    }

    var deletes: [RecordedDelete] {
        lock.lock()
        defer { lock.unlock() }
        return _deletes
    }

    func setPutHandler(_ handler: @escaping @Sendable (String, PushRegisterPayload) async throws -> PushRegisterResult) {
        lock.lock()
        putHandler = handler
        lock.unlock()
    }

    func setDeleteHandler(_ handler: @escaping @Sendable (String, Int32, Int64) async throws -> PushUnregisterResult) {
        lock.lock()
        deleteHandler = handler
        lock.unlock()
    }

    func register(installationId: String, payload: PushRegisterPayload) async throws -> PushRegisterResult {
        let handler: (@Sendable (String, PushRegisterPayload) async throws -> PushRegisterResult)? = {
            lock.lock()
            defer { lock.unlock() }
            _puts.append(RecordedPut(installationId: installationId, payload: payload))
            return putHandler
        }()
        if let handler {
            return try await handler(installationId, payload)
        }
        return .registered(version: 1)
    }

    func unregister(installationId: String, registrationVersion: Int32, sequence: Int64) async throws -> PushUnregisterResult {
        let handler: (@Sendable (String, Int32, Int64) async throws -> PushUnregisterResult)? = {
            lock.lock()
            defer { lock.unlock() }
            _deletes.append(RecordedDelete(installationId: installationId, registrationVersion: registrationVersion, sequence: sequence))
            return deleteHandler
        }()
        if let handler {
            return try await handler(installationId, registrationVersion, sequence)
        }
        return .unregistered
    }
}

private actor StatefulFakePushServer {
    struct StoredRow {
        var sessionId: String
        var token: String
        var version: Int32
        var sequence: Int64
        var active: Bool
        var lastPayload: PushRegisterPayload
    }

    private var row: StoredRow?
    var inactiveCount: Int = 0

    func handlePut(sessionId: String, payload: PushRegisterPayload, ageSeconds: TimeInterval = 0) -> PushRegisterResult {
        if let existing = row {
            if existing.sequence > payload.sequence {
                return .stale
            }
            if existing.sequence == payload.sequence {
                if existing.active && existing.sessionId == sessionId && existing.lastPayload == payload {
                    return .registered(version: existing.version)
                }
                return .stale
            }
        }
        if ageSeconds > 10 {
            return .stale
        }
        let nextVersion: Int32
        if let existing = row, existing.active, existing.sessionId == sessionId, existing.token == payload.token {
            nextVersion = existing.version
        } else {
            nextVersion = (row?.version ?? 0) + 1
        }
        row = StoredRow(
            sessionId: sessionId,
            token: payload.token,
            version: nextVersion,
            sequence: payload.sequence,
            active: true,
            lastPayload: payload
        )
        return .registered(version: nextVersion)
    }

    func handleDelete(registrationVersion: Int32, sequence: Int64) -> PushUnregisterResult {
        if var existing = row,
           existing.active,
           existing.version == registrationVersion,
           existing.sequence < sequence
        {
            existing.active = false
            existing.sequence = sequence
            row = existing
            inactiveCount += 1
        }
        return .unregistered
    }

    var isActive: Bool {
        row?.active ?? false
    }

    var currentVersion: Int32? {
        row?.version
    }
}

final class PushRegistrationCoordinatorTests: XCTestCase {
    private func makeTempDir() -> URL {
        FileManager.default.temporaryDirectory
            .appendingPathComponent("thi360-push-coord-\(UUID().uuidString)", isDirectory: true)
    }

    func testRegistersWithValidEnvSkipsWhenEnvUnknownAndSkipsOnDidFailToRegister() async {
        let dir = makeTempDir()
        defer { try? FileManager.default.removeItem(at: dir) }

        let api = RecordingPushDeviceAPI()
        let install = InstallationIdStore(directoryURL: dir)
        let state = InMemoryPushStateStore()
        let sink = InMemoryLogSink()

        let badCoord = PushRegistrationCoordinator(
            installationStore: install,
            stateStore: state,
            api: api,
            apsEnvironmentReader: BundleAPSEnvironmentReader(infoDictionary: [:], logger: RedactingAppLogger(environment: .dev, sink: sink)),
            logger: RedactingAppLogger(environment: .dev, sink: sink)
        )
        await badCoord.setPermissionGranted(true)
        await badCoord.updateSession(PushSessionContext(sessionId: "sid:1", accountId: "acc-1"))
        await badCoord.onDeviceToken("test-token-44444444-4444-4444-8444-444444444444")
        await badCoord.onFailedToRegister(errorDescription: "apns unavailable")
        XCTAssertTrue(api.puts.isEmpty, "Unknown APNs environment must never PUT")
        XCTAssertTrue(sink.recordedEntries.contains { $0.message.contains("aps_environment_unknown") })

        let prodCoord = PushRegistrationCoordinator(
            installationStore: install,
            stateStore: state,
            api: api,
            apsEnvironmentReader: BundleAPSEnvironmentReader(infoDictionary: [BundleAPSEnvironmentReader.infoPlistKey: "production"])
        )
        await prodCoord.setPermissionGranted(true)
        await prodCoord.updateSession(PushSessionContext(sessionId: "sid:1", accountId: "acc-1"))
        await prodCoord.onDeviceToken("test-token-44444444-4444-4444-8444-444444444444")

        XCTAssertEqual(api.puts.count, 1)
        XCTAssertEqual(api.puts[0].installationId, install.installationId)
        XCTAssertEqual(api.puts[0].payload.apnsEnvironment, .production)
        XCTAssertEqual(api.puts[0].payload.sequence, 1)
        let active = await prodCoord.activeRegistration
        XCTAssertEqual(active?.registrationVersion, 1)
    }

    func testColdStartSkipWhenSameSessionAndTokenAndRegistersWhenMissingOrNewSessionOrTokenChange() async {
        let dir = makeTempDir()
        defer { try? FileManager.default.removeItem(at: dir) }

        let install = InstallationIdStore(directoryURL: dir)
        let state = InMemoryPushStateStore()
        let api = RecordingPushDeviceAPI()
        let token1 = "test-token-55555555-5555-4555-8555-555555555551"
        let token2 = "test-token-55555555-5555-4555-8555-555555555552"
        var versionCounter: Int32 = 0
        api.setPutHandler { _, _ in
            versionCounter += 1
            return .registered(version: versionCounter)
        }

        let envReader = BundleAPSEnvironmentReader(infoDictionary: [BundleAPSEnvironmentReader.infoPlistKey: "development"])

        let coord1 = PushRegistrationCoordinator(installationStore: install, stateStore: state, api: api, apsEnvironmentReader: envReader)
        await coord1.setPermissionGranted(true)
        await coord1.onDeviceToken(token1)
        XCTAssertEqual(api.puts.count, 0)

        await coord1.updateSession(PushSessionContext(sessionId: "sid:A1", accountId: "acc-A"))
        XCTAssertEqual(api.puts.count, 1)

        let coord2 = PushRegistrationCoordinator(installationStore: install, stateStore: state, api: api, apsEnvironmentReader: envReader)
        await coord2.setPermissionGranted(true)
        await coord2.updateSession(PushSessionContext(sessionId: "sid:A1", accountId: "acc-A"))
        await coord2.onDeviceToken(token1)
        XCTAssertEqual(api.puts.count, 1, "Cold start with same session+token must not PUT again")

        await coord2.onDeviceToken(token2)
        XCTAssertEqual(api.puts.count, 2)
        XCTAssertEqual(api.puts[1].payload.token, token2)
        XCTAssertEqual(api.puts[1].payload.sequence, 2)

        await coord2.updateSession(PushSessionContext(sessionId: "sid:A2", accountId: "acc-A"))
        XCTAssertEqual(api.puts.count, 3)
        XCTAssertEqual(api.puts[2].payload.token, token2)
        XCTAssertEqual(api.puts[2].payload.sequence, 3)

        await coord2.updateSession(PushSessionContext(sessionId: "sid:B1", accountId: "acc-B"))
        XCTAssertEqual(api.puts.count, 4)
        XCTAssertEqual(api.puts[3].installationId, install.installationId)
        XCTAssertEqual(api.puts[3].payload.sequence, 4)
    }

    func testLostPutReplaysSameSequenceAnd409StaleDoesNotRetryUntilNextTrigger() async {
        let dir = makeTempDir()
        defer { try? FileManager.default.removeItem(at: dir) }

        let install = InstallationIdStore(directoryURL: dir)
        let state = InMemoryPushStateStore()
        let api = RecordingPushDeviceAPI()
        let token = "test-token-66666666-6666-4666-8666-666666666666"
        var attempt = 0
        api.setPutHandler { _, _ in
            attempt += 1
            if attempt == 1 {
                throw URLError(.timedOut)
            }
            if attempt == 2 {
                return .stale
            }
            return .registered(version: 3)
        }

        let coord = PushRegistrationCoordinator(
            installationStore: install,
            stateStore: state,
            api: api,
            apsEnvironmentReader: BundleAPSEnvironmentReader(infoDictionary: [BundleAPSEnvironmentReader.infoPlistKey: "development"])
        )
        await coord.setPermissionGranted(true)
        await coord.updateSession(PushSessionContext(sessionId: "sid:1", accountId: "acc-1"))
        await coord.onDeviceToken(token)

        XCTAssertEqual(api.puts.count, 1)
        XCTAssertEqual(api.puts[0].payload.sequence, 1)
        let pendingAfterLoss = await coord.pendingPut
        XCTAssertEqual(pendingAfterLoss?.sequence, 1)

        await coord.reconcile()
        XCTAssertEqual(api.puts.count, 2)
        XCTAssertEqual(api.puts[1].payload.sequence, 1)
        let pendingAfterStale = await coord.pendingPut
        XCTAssertNil(pendingAfterStale)

        await coord.reconcile()
        XCTAssertEqual(api.puts.count, 3)
        XCTAssertEqual(api.puts[2].payload.sequence, 2)
        let active = await coord.activeRegistration
        XCTAssertEqual(active?.registrationVersion, 3)
    }

    func testDeleteTimeoutThenReEnableAllocatesNewSequenceNeverReusingDeleteSequence() async {
        let dir = makeTempDir()
        defer { try? FileManager.default.removeItem(at: dir) }

        let install = InstallationIdStore(directoryURL: dir)
        let state = InMemoryPushStateStore()
        let api = RecordingPushDeviceAPI()
        let token = "test-token-77777777-7777-4777-8777-777777777777"
        api.setPutHandler { _, _ in .registered(version: 1) }
        api.setDeleteHandler { _, _, _ in throw URLError(.timedOut) }

        let coord = PushRegistrationCoordinator(
            installationStore: install,
            stateStore: state,
            api: api,
            apsEnvironmentReader: BundleAPSEnvironmentReader(infoDictionary: [BundleAPSEnvironmentReader.infoPlistKey: "development"])
        )
        await coord.setPermissionGranted(true)
        await coord.updateSession(PushSessionContext(sessionId: "sid:1", accountId: "acc-1"))
        await coord.onDeviceToken(token)
        XCTAssertEqual(api.puts.last?.payload.sequence, 1)

        await coord.setPermissionGranted(false)
        XCTAssertEqual(api.deletes.count, 1)
        XCTAssertEqual(api.deletes[0].sequence, 2)

        await coord.onDeviceToken("test-token-77777777-7777-4777-8777-777777777778")
        await coord.setPermissionGranted(true)
        XCTAssertEqual(api.puts.last?.payload.sequence, 3)
    }

    func testInFlightPutFromADiscardedOnSwitchToBAndSerialQueueOrdersB() async {
        let dir = makeTempDir()
        defer { try? FileManager.default.removeItem(at: dir) }

        let install = InstallationIdStore(directoryURL: dir)
        let state = InMemoryPushStateStore()
        let api = RecordingPushDeviceAPI()
        let gate = TestAsyncGate()
        let token = "test-token-88888888-8888-4888-8888-888888888888"

        let callLock = NSLock()
        var callNum = 0
        api.setPutHandler { _, _ in
            let n: Int = {
                callLock.lock()
                defer { callLock.unlock() }
                callNum += 1
                return callNum
            }()
            if n == 1 {
                await gate.enterAndWait()
                return .registered(version: 1)
            }
            return .registered(version: 2)
        }

        let coord = PushRegistrationCoordinator(
            installationStore: install,
            stateStore: state,
            api: api,
            apsEnvironmentReader: BundleAPSEnvironmentReader(infoDictionary: [BundleAPSEnvironmentReader.infoPlistKey: "development"])
        )
        await coord.setPermissionGranted(true)
        await coord.onDeviceToken(token)

        let taskA = Task {
            await coord.updateSession(PushSessionContext(sessionId: "sid:A", accountId: "acc-A"))
        }
        await gate.waitUntilEntered()

        let taskB = Task {
            await coord.updateSession(PushSessionContext(sessionId: "sid:B", accountId: "acc-B"))
        }
        await gate.release()
        await taskA.value
        await taskB.value

        XCTAssertEqual(api.puts.count, 2)
        let active = await coord.activeRegistration
        XCTAssertEqual(active?.sessionId, "sid:B")
        XCTAssertEqual(active?.registrationVersion, 2)
    }

    func testLostFirstPutAndLostTokenChangePutReplayBeforeDeleteEvenAfterAgeLimitAndAcrossRelaunch() async {
        do {
            let dir = makeTempDir()
            defer { try? FileManager.default.removeItem(at: dir) }
            let install = InstallationIdStore(directoryURL: dir)
            let state = InMemoryPushStateStore()
            let server = StatefulFakePushServer()
            let api = RecordingPushDeviceAPI()
            let token = "test-token-99999999-9999-4999-8999-999999999991"

            let lock = NSLock()
            var putCall = 0
            api.setPutHandler { _, payload in
                let idx: Int = { lock.lock(); defer { lock.unlock() }; putCall += 1; return putCall }()
                if idx == 1 {
                    _ = await server.handlePut(sessionId: "sid:1", payload: payload)
                    throw URLError(.networkConnectionLost)
                }
                return await server.handlePut(sessionId: "sid:1", payload: payload, ageSeconds: 25)
            }
            api.setDeleteHandler { _, version, seq in
                await server.handleDelete(registrationVersion: version, sequence: seq)
            }

            let coord = PushRegistrationCoordinator(
                installationStore: install,
                stateStore: state,
                api: api,
                apsEnvironmentReader: BundleAPSEnvironmentReader(infoDictionary: [BundleAPSEnvironmentReader.infoPlistKey: "development"])
            )
            await coord.setPermissionGranted(true)
            await coord.updateSession(PushSessionContext(sessionId: "sid:1", accountId: "acc-1"))
            await coord.onDeviceToken(token)
            XCTAssertEqual(api.puts.count, 1)

            let relaunched = PushRegistrationCoordinator(
                installationStore: InstallationIdStore(directoryURL: dir),
                stateStore: state,
                api: api,
                apsEnvironmentReader: BundleAPSEnvironmentReader(infoDictionary: [BundleAPSEnvironmentReader.infoPlistKey: "development"])
            )
            await relaunched.setPermissionGranted(false)
            await relaunched.updateSession(PushSessionContext(sessionId: "sid:1", accountId: "acc-1"))

            XCTAssertEqual(api.puts.count, 2)
            XCTAssertEqual(api.puts[1].payload.sequence, 1, "Must replay exact first PUT with seq 1")
            XCTAssertEqual(api.deletes.count, 1)
            XCTAssertEqual(api.deletes[0].registrationVersion, 1)
            XCTAssertEqual(api.deletes[0].sequence, 2)
            let serverActive = await server.isActive
            XCTAssertFalse(serverActive)
        }

        do {
            let dir = makeTempDir()
            defer { try? FileManager.default.removeItem(at: dir) }
            let install = InstallationIdStore(directoryURL: dir)
            let state = InMemoryPushStateStore()
            let server = StatefulFakePushServer()
            let api = RecordingPushDeviceAPI()
            let token1 = "test-token-99999999-9999-4999-8999-999999999992"
            let token2 = "test-token-99999999-9999-4999-8999-999999999993"

            let lock = NSLock()
            var putCall = 0
            api.setPutHandler { _, payload in
                let idx: Int = { lock.lock(); defer { lock.unlock() }; putCall += 1; return putCall }()
                if idx == 2 {
                    _ = await server.handlePut(sessionId: "sid:1", payload: payload)
                    throw URLError(.networkConnectionLost)
                }
                let age: TimeInterval = (idx == 3) ? 25 : 0
                return await server.handlePut(sessionId: "sid:1", payload: payload, ageSeconds: age)
            }
            api.setDeleteHandler { _, version, seq in
                await server.handleDelete(registrationVersion: version, sequence: seq)
            }

            let coord = PushRegistrationCoordinator(
                installationStore: install,
                stateStore: state,
                api: api,
                apsEnvironmentReader: BundleAPSEnvironmentReader(infoDictionary: [BundleAPSEnvironmentReader.infoPlistKey: "development"])
            )
            await coord.setPermissionGranted(true)
            await coord.updateSession(PushSessionContext(sessionId: "sid:1", accountId: "acc-1"))
            await coord.onDeviceToken(token1)
            let reg1 = await coord.activeRegistration
            XCTAssertEqual(reg1?.registrationVersion, 1)

            await coord.onDeviceToken(token2)
            XCTAssertEqual(api.puts.count, 2)
            XCTAssertEqual(api.puts[1].payload.sequence, 2)

            await coord.setPermissionGranted(false)
            XCTAssertEqual(api.puts.count, 3)
            XCTAssertEqual(api.puts[2].payload.sequence, 2, "Replay must reuse seq 2")
            XCTAssertEqual(api.puts[2].payload.token, token2)
            XCTAssertEqual(api.deletes.count, 1)
            XCTAssertEqual(api.deletes[0].registrationVersion, 2)
            XCTAssertEqual(api.deletes[0].sequence, 3)
            let serverActive = await server.isActive
            XCTAssertFalse(serverActive)
        }

        do {
            let dir = makeTempDir()
            defer { try? FileManager.default.removeItem(at: dir) }
            let install = InstallationIdStore(directoryURL: dir)
            let seqA = install.nextSequence()
            let state = InMemoryPushStateStore(
                initialState: PushPersistedState(
                    installationId: install.installationId,
                    pendingPut: PendingPushPut(
                        sessionId: "sid:A",
                        accountId: "acc-A",
                        sequence: seqA,
                        token: "test-token-aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa",
                        apnsEnvironment: .development,
                        appVersion: "1.0.0",
                        appLocale: "vi"
                    )
                )
            )
            let api = RecordingPushDeviceAPI()
            let coordB = PushRegistrationCoordinator(
                installationStore: install,
                stateStore: state,
                api: api,
                apsEnvironmentReader: BundleAPSEnvironmentReader(infoDictionary: [BundleAPSEnvironmentReader.infoPlistKey: "development"])
            )
            await coordB.setPermissionGranted(true)
            await coordB.onDeviceToken("test-token-bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb")
            await coordB.updateSession(PushSessionContext(sessionId: "sid:B", accountId: "acc-B"))

            XCTAssertEqual(api.puts.count, 1)
            XCTAssertEqual(api.puts[0].payload.token, "test-token-bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb")
            XCTAssertEqual(api.puts[0].payload.sequence, 2, "Must allocate new sequence for B, never replay A")
        }
    }

    func testColdStartAppOrderSessionBeforePermissionPreservesV1AndDeletesWhenRevoked() async {
        let dir = makeTempDir()
        defer { try? FileManager.default.removeItem(at: dir) }

        let install = InstallationIdStore(directoryURL: dir)
        let seq1 = install.nextSequence()
        let token1 = "test-token-10101010-1010-4010-8010-101010101010"
        let state = InMemoryPushStateStore(
            initialState: PushPersistedState(
                installationId: install.installationId,
                activeRegistration: ActivePushRegistration(
                    sessionId: "sid:A1",
                    accountId: "acc-A",
                    token: token1,
                    apnsEnvironment: .development,
                    registrationVersion: 1,
                    appVersion: "1.0.0",
                    appLocale: "vi",
                    sequence: seq1
                )
            )
        )
        let api = RecordingPushDeviceAPI()
        let envReader = BundleAPSEnvironmentReader(infoDictionary: [BundleAPSEnvironmentReader.infoPlistKey: "development"])

        let coord = PushRegistrationCoordinator(
            installationStore: install,
            stateStore: state,
            api: api,
            apsEnvironmentReader: envReader
        )

        await coord.updateSession(PushSessionContext(sessionId: "sid:A1", accountId: "acc-A"))
        await coord.setPermissionGranted(true)
        await coord.onDeviceToken(token1)

        XCTAssertEqual(api.deletes.count, 0, "Cold start with session before permission must not DELETE active v1")
        XCTAssertEqual(api.puts.count, 0, "Cold start with same session+token must not PUT again")
        let activeAfterLaunch = await coord.activeRegistration
        XCTAssertEqual(activeAfterLaunch?.registrationVersion, 1)

        await coord.setPermissionGranted(false)
        XCTAssertEqual(api.deletes.count, 1, "Explicitly revoked permission must send 1 DELETE")
        XCTAssertEqual(api.deletes.first?.registrationVersion, 1)
    }

    func testLogoutWhileInitialOrTokenChangePutInFlightDeletesResolvedVersion() async {
        do {
            let dir = makeTempDir()
            defer { try? FileManager.default.removeItem(at: dir) }

            let install = InstallationIdStore(directoryURL: dir)
            let state = InMemoryPushStateStore()
            let api = RecordingPushDeviceAPI()
            let gate = TestAsyncGate()
            let session = PushSessionContext(sessionId: "sid:logout-initial", accountId: "acc-1")

            api.setPutHandler { _, _ in
                await gate.enterAndWait()
                return .registered(version: 1)
            }

            let coord = PushRegistrationCoordinator(
                installationStore: install,
                stateStore: state,
                api: api,
                apsEnvironmentReader: BundleAPSEnvironmentReader(infoDictionary: [BundleAPSEnvironmentReader.infoPlistKey: "development"])
            )
            await coord.setPermissionGranted(true)
            await coord.updateSession(session)

            let putTask = Task {
                await coord.onDeviceToken("test-token-20202020-2020-4020-8020-202020202021")
            }
            await gate.waitUntilEntered()

            let logoutTask = Task {
                await coord.unregisterForLogout(session: session, timeout: .seconds(5))
            }
            try? await Task.sleep(for: .milliseconds(30))
            await gate.release()

            await putTask.value
            await logoutTask.value

            XCTAssertEqual(api.deletes.count, 1, "Logout during in-flight initial PUT must DELETE resolved v1")
            XCTAssertEqual(api.deletes.first?.registrationVersion, 1)
            let active = await coord.activeRegistration
            XCTAssertNil(active)
        }

        do {
            let dir = makeTempDir()
            defer { try? FileManager.default.removeItem(at: dir) }

            let install = InstallationIdStore(directoryURL: dir)
            let state = InMemoryPushStateStore()
            let api = RecordingPushDeviceAPI()
            let gate = TestAsyncGate()
            let session = PushSessionContext(sessionId: "sid:logout-rotate", accountId: "acc-1")
            let callLock = NSLock()
            var callCount = 0

            api.setPutHandler { _, _ in
                let idx: Int = {
                    callLock.lock()
                    defer { callLock.unlock() }
                    callCount += 1
                    return callCount
                }()
                if idx == 1 {
                    return .registered(version: 1)
                }
                await gate.enterAndWait()
                return .registered(version: 2)
            }

            let coord = PushRegistrationCoordinator(
                installationStore: install,
                stateStore: state,
                api: api,
                apsEnvironmentReader: BundleAPSEnvironmentReader(infoDictionary: [BundleAPSEnvironmentReader.infoPlistKey: "development"])
            )
            await coord.setPermissionGranted(true)
            await coord.updateSession(session)
            await coord.onDeviceToken("test-token-20202020-2020-4020-8020-202020202022")
            let v1 = await coord.activeRegistration
            XCTAssertEqual(v1?.registrationVersion, 1)

            let rotateTask = Task {
                await coord.onDeviceToken("test-token-20202020-2020-4020-8020-202020202023")
            }
            await gate.waitUntilEntered()

            let logoutTask = Task {
                await coord.unregisterForLogout(session: session, timeout: .seconds(5))
            }
            try? await Task.sleep(for: .milliseconds(30))
            await gate.release()

            await rotateTask.value
            await logoutTask.value

            XCTAssertEqual(api.deletes.count, 1, "Logout during token-change PUT must DELETE resolved v2")
            XCTAssertEqual(api.deletes.first?.registrationVersion, 2, "Must DELETE v2 returned by in-flight PUT, not stale v1")
            let active = await coord.activeRegistration
            XCTAssertNil(active)
        }
    }

    func testKeychainStateStoreRoundTripReplaysLostPutAcrossRelaunchDeletesOnRevokeAndDropsWrongInstallation() async {
        let dir1 = makeTempDir()
        let dir2 = makeTempDir()
        defer {
            try? FileManager.default.removeItem(at: dir1)
            try? FileManager.default.removeItem(at: dir2)
        }

        let service = "vn.unicom.thi360.tests.push.state.\(UUID().uuidString)"
        let account = "state-\(UUID().uuidString)"
        let cleanupStore = KeychainPushStateStore(service: service, account: account)
        cleanupStore.clear()
        defer { cleanupStore.clear() }

        let envReader = BundleAPSEnvironmentReader(infoDictionary: [BundleAPSEnvironmentReader.infoPlistKey: "development"])
        let token1 = "test-token-30303030-3030-4030-8030-303030303031"
        let server = StatefulFakePushServer()
        let api = RecordingPushDeviceAPI()

        let callLock = NSLock()
        var putCall = 0
        api.setPutHandler { _, payload in
            let idx: Int = {
                callLock.lock()
                defer { callLock.unlock() }
                putCall += 1
                return putCall
            }()
            if idx == 1 {
                _ = await server.handlePut(sessionId: "sid:kc-1", payload: payload)
                throw URLError(.networkConnectionLost)
            }
            return await server.handlePut(sessionId: "sid:kc-1", payload: payload, ageSeconds: 25)
        }
        api.setDeleteHandler { _, version, seq in
            await server.handleDelete(registrationVersion: version, sequence: seq)
        }

        let install1 = InstallationIdStore(directoryURL: dir1)
        let coord1 = PushRegistrationCoordinator(
            installationStore: install1,
            stateStore: KeychainPushStateStore(service: service, account: account),
            api: api,
            apsEnvironmentReader: envReader,
            appVersionProvider: { "1.0.1" },
            localeProvider: { .vi }
        )
        await coord1.setPermissionGranted(true)
        await coord1.updateSession(PushSessionContext(sessionId: "sid:kc-1", accountId: "acc-kc"))
        await coord1.onDeviceToken(token1)
        XCTAssertEqual(api.puts.count, 1)
        let firstPutPayload = api.puts[0].payload

        let coord2 = PushRegistrationCoordinator(
            installationStore: InstallationIdStore(directoryURL: dir1),
            stateStore: KeychainPushStateStore(service: service, account: account),
            api: api,
            apsEnvironmentReader: envReader,
            appVersionProvider: { "1.0.1" },
            localeProvider: { .vi }
        )
        let decodedPending = await coord2.pendingPut
        XCTAssertEqual(decodedPending?.sequence, firstPutPayload.sequence)
        XCTAssertEqual(decodedPending?.token, token1)
        XCTAssertEqual(decodedPending?.apnsEnvironment, .development)
        XCTAssertEqual(decodedPending?.appVersion, "1.0.1")
        XCTAssertEqual(decodedPending?.appLocale, "vi")

        await coord2.updateSession(PushSessionContext(sessionId: "sid:kc-1", accountId: "acc-kc"))
        await coord2.setPermissionGranted(true)
        await coord2.onDeviceToken(token1)

        XCTAssertEqual(api.puts.count, 2)
        XCTAssertEqual(api.puts[1].payload, firstPutPayload, "Relaunched coordinator must replay identical sequence and payload from Keychain")
        let activeAfterReplay = await coord2.activeRegistration
        XCTAssertEqual(activeAfterReplay?.registrationVersion, 1)
        let pendingAfterReplay = await coord2.pendingPut
        XCTAssertNil(pendingAfterReplay)

        let coord3 = PushRegistrationCoordinator(
            installationStore: InstallationIdStore(directoryURL: dir1),
            stateStore: KeychainPushStateStore(service: service, account: account),
            api: api,
            apsEnvironmentReader: envReader
        )
        let restoredActive = await coord3.activeRegistration
        XCTAssertEqual(restoredActive?.registrationVersion, 1)
        await coord3.updateSession(PushSessionContext(sessionId: "sid:kc-1", accountId: "acc-kc"))
        await coord3.setPermissionGranted(false)

        XCTAssertEqual(api.deletes.count, 1)
        XCTAssertEqual(api.deletes[0].registrationVersion, 1)
        XCTAssertEqual(api.deletes[0].sequence, 2)
        let serverActive = await server.isActive
        XCTAssertFalse(serverActive)

        let writerStore = KeychainPushStateStore(service: service, account: account)
        writerStore.write(
            PushPersistedState(
                installationId: install1.installationId,
                pendingPut: PendingPushPut(
                    sessionId: "sid:kc-1",
                    accountId: "acc-kc",
                    sequence: 3,
                    token: token1,
                    apnsEnvironment: .development,
                    appVersion: "1.0.1",
                    appLocale: "vi"
                )
            )
        )
        let install2 = InstallationIdStore(directoryURL: dir2)
        let readerStore = KeychainPushStateStore(service: service, account: account)
        XCTAssertNil(
            readerStore.read(expectedInstallationId: install2.installationId),
            "Keychain state belonging to another installationId must be discarded"
        )
        XCTAssertNil(
            KeychainPushStateStore(service: service, account: account).read(expectedInstallationId: install1.installationId),
            "Discarded mismatched state must be deleted from Keychain"
        )
    }
}
