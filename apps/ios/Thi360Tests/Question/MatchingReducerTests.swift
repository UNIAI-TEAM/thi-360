import XCTest
@testable import Thi360

final class MatchingReducerTests: XCTestCase {
    func testSharedDragCases() throws {
        let url = try XCTUnwrap(Bundle(for: Self.self).url(
            forResource: "matching-drag-cases", withExtension: "json", subdirectory: "question"
        ))
        let contract = try JSONDecoder().decode(Contract.self, from: Data(contentsOf: url))
        XCTAssertFalse(contract.cases.isEmpty)
        for scenario in contract.cases {
            XCTContext.runActivity(named: scenario.id) { _ in
                var state = scenario.initial.value
                var emissions = 0
                for step in scenario.events {
                    let result = MatchingReducer.reduce(state, step.event)
                    if let change = result.change {
                        XCTAssertNotEqual(change, state.pairs, scenario.id)
                        XCTAssertEqual(change, result.state.pairs, scenario.id)
                        if !state.reuseRight {
                            let placed = change.values.compactMap { $0 }
                            XCTAssertEqual(Set(placed).count, placed.count, scenario.id)
                        }
                        emissions += 1
                    } else {
                        XCTAssertEqual(result.state.pairs, state.pairs, scenario.id)
                    }
                    state = result.state
                }
                XCTAssertEqual(state, scenario.expected.value, scenario.id)
                XCTAssertEqual(emissions, scenario.changes, scenario.id)
            }
        }
    }
}

private struct Contract: Decodable {
    let cases: [Scenario]

    struct Scenario: Decodable {
        let id: String
        let initial, expected: State
        let events: [Step]
        let changes: Int
    }

    struct State: Decodable {
        let pairs: [String: String?]
        let lifted: Source?
        let locked, reuseRight: Bool

        var value: MatchingDragState {
            MatchingDragState(pairs: pairs, lifted: lifted?.value, locked: locked, reuseRight: reuseRight)
        }
    }

    struct Source: Decodable {
        enum Kind: String, Decodable { case tray, slot }
        let source: Kind
        let id: String

        var value: MatchingSource {
            switch source {
            case .tray: .tray(id)
            case .slot: .slot(id)
            }
        }
    }

    struct Step: Decodable {
        enum Kind: String, Decodable {
            case lift = "LIFT", dropOnSlot = "DROP_ON_SLOT", dropOnTray = "DROP_ON_TRAY"
            case dropOutside = "DROP_OUTSIDE", unpair = "UNPAIR", cancel = "CANCEL", lock = "LOCK"
        }
        enum Keys: String, CodingKey { case type, leftId }
        let event: MatchingEvent

        init(from decoder: Decoder) throws {
            let fields = try decoder.container(keyedBy: Keys.self)
            switch try fields.decode(Kind.self, forKey: .type) {
            case .lift:       event = .lift(try Source(from: decoder).value)
            case .dropOnSlot: event = .dropOnSlot(try fields.decode(String.self, forKey: .leftId))
            case .unpair:     event = .unpair(try fields.decode(String.self, forKey: .leftId))
            case .dropOnTray: event = .dropOnTray
            case .dropOutside: event = .dropOutside
            case .cancel:     event = .cancel
            case .lock:       event = .lock
            }
        }
    }
}
