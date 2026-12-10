import Foundation
import XCTest
@testable import Thi360

final class PrepareMetricsTests: XCTestCase {
    func testFallbackSumsPartsAndPrefersTopLevelDurationMinutes() throws {
        let shared = try PrepareTestFixtures.loadPrepareResponse(variant: "shared")
        let sharedMetrics = PrepareMetrics.of(shared)
        XCTAssertEqual(sharedMetrics.partCount, 3)
        XCTAssertEqual(sharedMetrics.questionCount, 40)
        XCTAssertEqual(sharedMetrics.durationMinutes, 90)
        XCTAssertEqual(sharedMetrics.maxPoints, Decimal(10))

        let perPart = try PrepareTestFixtures.loadPrepareResponse(variant: "per-part")
        let perPartMetrics = PrepareMetrics.of(perPart)
        XCTAssertEqual(perPartMetrics.partCount, 3)
        XCTAssertEqual(perPartMetrics.questionCount, 37)
        XCTAssertEqual(perPartMetrics.durationMinutes, 15)
        XCTAssertEqual(perPartMetrics.maxPoints, Decimal(37))
    }

    func testTopLevelDurationPriorityOverPartSumAndPartSumWhenTopLevelNull() throws {
        // Plan A6 derivation: mutates only `durationMinutes` on certified `per-part` fixture to verify priority and fallback rules.
        let (_, withTopLevel) = try PrepareTestFixtures.mutatePrepare(variant: "per-part") { root in
            root["durationMinutes"] = 120
        }
        XCTAssertEqual(PrepareMetrics.of(withTopLevel).durationMinutes, 120)

        let (_, withoutTopLevel) = try PrepareTestFixtures.mutatePrepare(variant: "per-part") { root in
            root["durationMinutes"] = NSNull()
        }
        XCTAssertEqual(PrepareMetrics.of(withoutTopLevel).durationMinutes, 15)

        let (_, noDurationsAnywhere) = try PrepareTestFixtures.mutatePrepare(variant: "shared") { root in
            root["durationMinutes"] = NSNull()
        }
        XCTAssertNil(PrepareMetrics.of(noDurationsAnywhere).durationMinutes)
    }

    func testFloatingPointRoundingToFourDecimalsAndFormatting() throws {
        // Plan A6 derivation: sets `parts[*].maxPoints` on certified `shared` fixture to floating-point values (0.1 + 0.2 + 0.3336) matching web metrics.ts rounding tests.
        let (_, resp) = try PrepareTestFixtures.mutatePrepare(variant: "shared") { root in
            var parts = (root["parts"] as? [[String: Any]]) ?? []
            parts[0]["maxPoints"] = 0.1
            parts[1]["maxPoints"] = 0.2
            parts[2]["maxPoints"] = 0.3336
            root["parts"] = parts
        }
        let metrics = PrepareMetrics.of(resp)
        XCTAssertEqual(metrics.maxPoints, Decimal(string: "0.6336"))
        XCTAssertEqual(PrepareFormatting.formatPoints(metrics.maxPoints!, locale: .vi), "0,6336")
        XCTAssertEqual(PrepareFormatting.formatPoints(metrics.maxPoints!, locale: .en), "0.6336")
        XCTAssertEqual(PrepareFormatting.formatPoints(Decimal(string: "2.6666666667")!, locale: .vi), "2,6667")
        XCTAssertEqual(PrepareFormatting.formatPoints(Decimal(string: "2.6666666667")!, locale: .en), "2.6667")
        XCTAssertEqual(PrepareFormatting.formatPoints(Decimal(10), locale: .vi), "10")
        XCTAssertEqual(PrepareFormatting.formatPoints(Decimal(string: "2.50")!, locale: .vi), "2,5")
        XCTAssertEqual(PrepareFormatting.formatPoints(Decimal(1200), locale: .vi), "1.200")
        XCTAssertEqual(PrepareFormatting.formatPoints(Decimal(1200), locale: .en), "1,200")
    }

    func testAllNilPartMetricsProduceNilTotals() throws {
        // Plan A6 derivation: nulls metric fields on certified `class` fixture to verify empty/nil handling.
        let (_, resp) = try PrepareTestFixtures.mutatePrepare(variant: "class") { root in
            root["durationMinutes"] = NSNull()
            var parts = (root["parts"] as? [[String: Any]]) ?? []
            for idx in parts.indices {
                parts[idx]["questionCount"] = NSNull()
                parts[idx]["durationMinutes"] = NSNull()
                parts[idx]["maxPoints"] = NSNull()
            }
            root["parts"] = parts
        }
        let metrics = PrepareMetrics.of(resp)
        XCTAssertEqual(metrics.partCount, 1)
        XCTAssertNil(metrics.questionCount)
        XCTAssertNil(metrics.durationMinutes)
        XCTAssertNil(metrics.maxPoints)

        let summary = PrepareFormatting.summaryLine(metrics: metrics, locale: .vi)
        XCTAssertEqual(summary, "1 phần")
    }
}
