import Foundation
import XCTest
@testable import Thi360

final class APSEnvironmentTests: XCTestCase {
    func testReadsDevelopmentAndProductionFromInfoDictionary() {
        let devSink = InMemoryLogSink()
        let devReader = BundleAPSEnvironmentReader(
            infoDictionary: [BundleAPSEnvironmentReader.infoPlistKey: "development"],
            logger: RedactingAppLogger(environment: .dev, sink: devSink)
        )
        XCTAssertEqual(devReader.read(), .development)
        XCTAssertTrue(devSink.recordedEntries.isEmpty)

        let prodSink = InMemoryLogSink()
        let prodReader = BundleAPSEnvironmentReader(
            infoDictionary: [BundleAPSEnvironmentReader.infoPlistKey: "  PRODUCTION \n"],
            logger: RedactingAppLogger(environment: .demo, sink: prodSink)
        )
        XCTAssertEqual(prodReader.read(), .production)
        XCTAssertTrue(prodSink.recordedEntries.isEmpty)
    }

    func testMissingOrUnknownValueReturnsNilAndLogsApsEnvironmentUnknown() {
        for raw in [nil, "", "   ", "staging", "sandbox"] as [String?] {
            let sink = InMemoryLogSink()
            let dict: [String: Any] = raw.map { [BundleAPSEnvironmentReader.infoPlistKey: $0] } ?? [:]
            let reader = BundleAPSEnvironmentReader(
                infoDictionary: dict,
                logger: RedactingAppLogger(environment: .dev, sink: sink)
            )
            XCTAssertNil(reader.read(), "Expected nil for raw=\(String(describing: raw))")
            XCTAssertTrue(
                sink.recordedEntries.contains { $0.category == "push" && $0.message.contains("aps_environment_unknown") },
                "Must log aps_environment_unknown for raw=\(String(describing: raw))"
            )
        }
    }

    func testActiveBundleDeclaresValidThi360APSEnvironment() {
        let reader = BundleAPSEnvironmentReader()
        let env = reader.read()
        #if DEBUG
        XCTAssertEqual(env, .development)
        #else
        XCTAssertEqual(env, .production)
        #endif
    }
}
