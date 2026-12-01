import Foundation
import HTTPTypes
import OpenAPIRuntime
import SwiftUI
import UIKit
import XCTest
@testable import Thi360

final class SequenceKeyGenerator: @unchecked Sendable {
    private let lock = NSLock()
    private var counter = 0
    private let prefix: String

    init(prefix: String = "00000000-0000-4000-8000-") {
        self.prefix = prefix
    }

    func next() -> String {
        lock.lock()
        defer { lock.unlock() }
        counter += 1
        return String(format: "%@%012d", prefix, counter)
    }

    var generatedCount: Int {
        lock.lock()
        defer { lock.unlock() }
        return counter
    }
}

enum PaymentFixtureHelper {
    static func loadJSONObject(apiFixture: String) throws -> [String: Any] {
        let data = try ContractFixtureLoader.loadApiFixture(apiFixture)
        return try XCTUnwrap(JSONSerialization.jsonObject(with: data) as? [String: Any])
    }

    static func mutatingFixture(
        _ apiFixture: String,
        mutate: (inout [String: Any]) -> Void
    ) throws -> Data {
        var obj = try loadJSONObject(apiFixture: apiFixture)
        mutate(&obj)
        return try JSONSerialization.data(withJSONObject: obj, options: [.sortedKeys])
    }

    static func decodeFixture<T: Decodable>(_ type: T.Type, apiFixture: String) throws -> T {
        let data = try ContractFixtureLoader.loadApiFixture(apiFixture)
        return try MobileAPIClient.makeJSONDecoder().decode(type, from: data)
    }

    static func decodeJSON<T: Decodable>(_ type: T.Type, data: Data) throws -> T {
        try MobileAPIClient.makeJSONDecoder().decode(type, from: data)
    }

    static func requestBodyJSON(_ request: RecordedHTTPRequest) throws -> [String: Any] {
        let data = try XCTUnwrap(request.bodyData)
        return try XCTUnwrap(JSONSerialization.jsonObject(with: data) as? [String: Any])
    }
}

@MainActor
enum PaymentTestFactory {
    struct Harness {
        let sessionStore: SessionStore
        let tokenStore: InMemoryTokenStore
        let transport: ContractFakeTransport
        let preferences: AppPreferences
        let storeProvider: AccountScopedStoreProvider
        let gateway: OpenApiPaymentGateway
        let clock: ManualClock
        let logSink: InMemoryLogSink
        let storeDirURL: URL
    }

    static func makeHarness(
        accountId: String = "019320a0-0000-7000-8000-000000000001",
        username: String = "student.demo",
        locale: AppLocale = .vi,
        environment: BuildEnvironment = .dev,
        configure: (ContractFakeTransport) throws -> Void = { _ in }
    ) throws -> Harness {
        let storeDir = FileManager.default.temporaryDirectory
            .appendingPathComponent("thi360-payment-test-\(UUID().uuidString)", isDirectory: true)
        let storeProvider = AccountScopedStoreProvider(rootDirectoryURL: storeDir)
        let logSink = InMemoryLogSink()
        let tokens = AccountTestFactory.sampleTokens(username: username, accountId: accountId)
        let (sessionStore, tokenStore, transport, preferences) = try SessionTestFactory.makeContractStack(
            initialTokens: tokens,
            locale: locale,
            environment: environment,
            logSink: logSink,
            storeProvider: storeProvider,
            configure: { transport in
                try transport.registerAuthDefaults()
                try configure(transport)
            }
        )
        let gateway = OpenApiPaymentGateway(apiClient: sessionStore.apiClient)
        let clock = ManualClock()

        return Harness(
            sessionStore: sessionStore,
            tokenStore: tokenStore,
            transport: transport,
            preferences: preferences,
            storeProvider: storeProvider,
            gateway: gateway,
            clock: clock,
            logSink: logSink,
            storeDirURL: storeDir
        )
    }
}
