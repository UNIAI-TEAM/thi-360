import SwiftUI
import UIKit
import XCTest
@testable import Thi360

@MainActor
final class MatchingQuestionTests: XCTestCase {
    private func makeMatchingItem(reuseRight: Bool) -> QuestionItem {
        .matching(
            id: "match-ac11",
            displayNo: 25,
            points: 1,
            stem: "<p>Ghép công thức hóa học tương ứng.</p>",
            optionOrder: ["r2", "r1", "r4", "r3"],
            left: [
                MatchingSideItem(id: "l1", content: "<p>Axit sunfuric</p>"),
                MatchingSideItem(id: "l2", content: "<p>Axit clohiđric</p>"),
                MatchingSideItem(id: "l3", content: "<p>Nước</p>")
            ],
            right: [
                MatchingSideItem(id: "r1", content: "<p><span class=\"math-inline\">\\(\\ce{H2SO4}\\)</span></p>"),
                MatchingSideItem(id: "r2", content: "<p><span class=\"math-inline\">\\(\\ce{HCl}\\)</span></p>"),
                MatchingSideItem(id: "r3", content: "<p><span class=\"math-inline\">\\(\\ce{H2O}\\)</span></p>"),
                MatchingSideItem(id: "r4", content: "<p><span class=\"math-inline\">\\(\\ce{NaCl}\\)</span></p>")
            ],
            reuseRight: reuseRight,
            pairs: [
                MatchingPairKey(leftId: "l1", rightId: "r1", points: 0.33),
                MatchingPairKey(leftId: "l2", rightId: "r2", points: 0.33),
                MatchingPairKey(leftId: "l3", rightId: "r3", points: 0.34)
            ]
        )
    }

    @Observable fileprivate final class Answers {
        var mode: QuestionMode = .answering
        var value: AnswerValue?
        var emitted: [AnswerValue] = []
    }

    private struct Surface: View {
        let item: QuestionItem
        let answers: Answers
        var body: some View {
            ScrollView {
                QuestionView(item: item, answer: answers.value, mode: answers.mode, onAnswer: { value in
                    answers.emitted.append(value)
                    answers.value = value
                }, locale: .vi)
                .padding(16)
            }
        }
    }

    private func button(_ suffix: String, in window: UIWindow) -> MatchingCardButton? {
        QuestionViewTestHelper.findViews(ofType: MatchingCardButton.self, in: window)
            .first { $0.accessibilityIdentifier?.hasSuffix(suffix) == true }
    }

    private func activate(_ suffix: String, in window: UIWindow) throws {
        let control = try XCTUnwrap(button(suffix, in: window))
        XCTAssertTrue(control.accessibilityActivate())
        QuestionViewTestHelper.pumpRunLoop()
    }

    private func unpair(_ row: Int, in window: UIWindow) throws {
        let slot = try XCTUnwrap(button(".slot.l\(row)", in: window))
        let action = try XCTUnwrap(slot.accessibilityCustomActions?.first { $0.name == "Bỏ ghép mục \(row)" })
        XCTAssertTrue(action.actionHandler?(action) == true)
        QuestionViewTestHelper.pumpRunLoop()
    }

    func testExclusiveModeDisablesUsedRightChoiceAndClearReenablesIt() throws {
        let item = makeMatchingItem(reuseRight: false)
        let answers = Answers()
        let (window, _) = QuestionViewTestHelper.host(Surface(item: item, answers: answers))
        defer { window.isHidden = true }
        try activate(".tray.r1", in: window)
        try activate(".slot.l1", in: window)
        XCTAssertEqual(answers.value?.matchingPairs, ["l1": "r1"])
        XCTAssertNil(button(".tray.r1", in: window), "A second item cannot pick the used choice from the tray")
        let originalSlot = try XCTUnwrap(button(".slot.l1", in: window))
        XCTAssertTrue(originalSlot.isEnabled)
        XCTAssertTrue(originalSlot.accessibilityLabel?.contains("b.") == true, "The first row still holds its own choice")
        let duplicateAttempt = AnswerValues.matching(item: item, pairs: ["l1": "r1", "l2": "r1"])
        XCTAssertEqual(duplicateAttempt.matchingPairs, ["l1": "r1"])
        try unpair(1, in: window)
        XCTAssertEqual(answers.value?.matchingPairs, [:])
        XCTAssertTrue(try XCTUnwrap(button(".tray.r1", in: window)).isEnabled)
        XCTAssertEqual(answers.emitted.count, 2)
    }

    func testReusableModeAllowsMultipleLeftItemsToShareRightChoice() throws {
        let answers = Answers()
        let (window, _) = QuestionViewTestHelper.host(Surface(item: makeMatchingItem(reuseRight: true), answers: answers))
        defer { window.isHidden = true }
        for slot in ["l1", "l2"] {
            try activate(".tray.r1", in: window)
            try activate(".slot." + slot, in: window)
        }
        XCTAssertEqual(answers.value?.matchingPairs, ["l1": "r1", "l2": "r1"])
        XCTAssertTrue(try XCTUnwrap(button(".tray.r1", in: window)).isEnabled)
        XCTAssertEqual(answers.emitted.count, 2)
    }

    func testMatchingRowAndTrayRenderFormulaNativelyAndShowClearLabel() throws {
        let item = makeMatchingItem(reuseRight: false)
        let answers = Answers()
        answers.value = AnswerValues.matching(item: item, pairs: ["l1": "r1"])
        let (window, _) = QuestionViewTestHelper.host(Surface(item: item, answers: answers))
        defer { window.isHidden = true }
        let strings = QuestionViewTestHelper.allAccessibilityStrings(in: window).joined(separator: "\n")
        XCTAssertTrue(strings.contains("Đã ghép 1/3 mục"))
        let clear = try XCTUnwrap(QuestionViewTestHelper.accessibilityElement(withIdentifier: "question.match-ac11.match.l1.clear", in: window))
        XCTAssertEqual(clear.accessibilityLabel, "Bỏ ghép mục 1")
        XCTAssertGreaterThanOrEqual(clear.accessibilityFrame.width, 44)
        XCTAssertGreaterThanOrEqual(clear.accessibilityFrame.height, 44)
        XCTAssertNil(button(".tray.r1", in: window), "An assigned exclusive choice is unavailable in the tray")
        var formulas: [String] = []
        for view in QuestionViewTestHelper.findViews(ofType: RichTextKitTextView.self, in: window) {
            view.textStorage.enumerateAttribute(.attachment, in: NSRange(location: 0, length: view.textStorage.length)) { value, _, _ in
                if let rendered = value as? FormulaTextAttachment, rendered.image != nil { formulas.append(rendered.formulaSource) }
            }
        }
        XCTAssertTrue(formulas.contains { $0.contains(#"\ce{H2SO4}"#) }, "The assigned slot must contain a rendered formula")
        XCTAssertTrue(formulas.contains { $0.contains(#"\ce{HCl}"#) }, "The available choice must contain a rendered formula")
    }

    func testMatchingWirePayloadAndReloadAgreeWithLegacyPicker() async throws {
        let server = try FakeAttemptServer(initialStateVariant: "tsa")
        let api = server.makeAttemptAPI()
        let data = try ContractFixtureLoader.loadApiFixture("attempts-detail-200-tsa.json")
        let item = try XCTUnwrap(try QuestionItemMapper.mapAllUnits(fromAttemptStateData: data).first { $0.questionType == .matching })
        let answers = Answers()
        let (window, _) = QuestionViewTestHelper.host(Surface(item: item, answers: answers))
        defer { window.isHidden = true }
        for (choice, slot) in [("r3", "l1"), ("r2", "l2")] {
            try activate(".tray." + choice, in: window)
            try activate(".slot." + slot, in: window)
        }
        try unpair(1, in: window)
        try unpair(2, in: window)
        let pickerPairs = [["l1": "r3"], ["l1": "r3", "l2": "r2"], ["l2": "r2"], [:]]
        XCTAssertEqual(answers.emitted.count, pickerPairs.count)
        let claim = try await api.claimSession(attemptId: server.attemptId, sessionId: UUID().uuidString, takeover: false)
        for (index, answer) in answers.emitted.enumerated() {
            let seq = Int64(index + 2)
            _ = try await api.saveAnswers(attemptId: server.attemptId, sessionId: claim.sessionId,
                                          changes: [.init(itemId: item.id, seq: seq, answer: answer)], flags: [], position: nil)
            let body = try XCTUnwrap(server.calls(for: .saveAnswers).last?.decodedJSON())
            let changes = try XCTUnwrap(body["changes"] as? [[String: Any]])
            XCTAssertEqual(changes.count, 1)
            XCTAssertEqual(changes.first?["itemId"] as? String, item.id)
            let wire = try XCTUnwrap(changes.first?["answer"] as? NSDictionary)
            XCTAssertEqual(wire, ["type": "MATCHING", "pairs": pickerPairs[index]] as NSDictionary)
            let reloaded = try await api.getState(attemptId: server.attemptId)
            XCTAssertEqual(reloaded.decodedAnswers[item.id]?.matchingPairs, pickerPairs[index])
        }
    }

    func testVoiceOverActionsAndAnnouncementsUseTheLatestAnswer() throws {
        let answers = Answers()
        var messages: [String] = []
        let (window, _) = QuestionViewTestHelper.host(Surface(item: makeMatchingItem(reuseRight: false), answers: answers)
            .environment(\.announceMatch, { messages.append($0) }))
        defer { window.isHidden = true }
        func perform(_ name: String, on suffix: String) throws {
            let control = try XCTUnwrap(button(suffix, in: window))
            let action = try XCTUnwrap(control.accessibilityCustomActions?.first { $0.name == name })
            XCTAssertTrue(action.actionHandler?(action) == true)
            QuestionViewTestHelper.pumpRunLoop()
        }
        try perform("Cầm thẻ", on: ".tray.r2")
        XCTAssertEqual(messages.last, "Đang cầm a. Đã ghép 0/3 mục")
        try perform("Bỏ cầm", on: ".tray.r2")
        XCTAssertEqual(messages.last, "Đã bỏ cầm. Đã ghép 0/3 mục")
        XCTAssertTrue(answers.emitted.isEmpty)
        try perform("Cầm thẻ", on: ".tray.r2")
        try perform("Đặt vào ô", on: ".slot.l2")
        XCTAssertEqual(messages.last, "Đã đặt a vào mục 2. Đã ghép 1/3 mục")
        XCTAssertEqual(answers.value?.matchingPairs, ["l2": "r2"])
        try perform("Bỏ ghép mục 2", on: ".slot.l2")
        XCTAssertEqual(messages.last, "Đã bỏ ghép mục 2. Đã ghép 0/3 mục")
        XCTAssertEqual(answers.emitted.count, 2)

        try perform("Cầm thẻ", on: ".tray.r1")
        answers.value = .matching(pairs: ["l1": "r1", "l3": "r3"])
        QuestionViewTestHelper.pumpRunLoop()
        XCTAssertNil(button(".tray.r1", in: window))
        try activate(".slot.l2", in: window)
        XCTAssertEqual(answers.emitted.count, 2, "A late placement must not overwrite a newer answer from the caller")
        XCTAssertEqual(answers.value?.matchingPairs, ["l1": "r1", "l3": "r3"])
    }

    func testSecondFingerAndReleaseFromBeforeLockCannotFinishANewerDrag() throws {
        let item = makeMatchingItem(reuseRight: false)
        let answers = Answers()
        let (window, _) = QuestionViewTestHelper.host(Surface(item: item, answers: answers))
        defer { window.isHidden = true }
        let card = try XCTUnwrap(button(".tray.r2", in: window))
        let other = try XCTUnwrap(button(".tray.r1", in: window))
        let slot = try XCTUnwrap(button(".slot.l1", in: window))
        let target = slot.convert(CGPoint(x: slot.bounds.midX, y: slot.bounds.midY), to: window)
        let first = UUID(), second = UUID(), fresh = UUID()
        let start = try XCTUnwrap(card.input?.drag)
        XCTAssertEqual(try XCTUnwrap(card.gestureRecognizers?.compactMap { $0 as? UILongPressGestureRecognizer }.first).minimumPressDuration, 0.15)
        XCTAssertTrue(card.isExclusiveTouch)
        XCTAssertTrue(start(first, .began, target))
        XCTAssertFalse(try XCTUnwrap(other.input?.drag)(second, .began, target))
        XCTAssertFalse(try XCTUnwrap(other.input?.drag)(second, .ended, target))
        XCTAssertTrue(answers.emitted.isEmpty)
        answers.mode = .locked
        QuestionViewTestHelper.pumpRunLoop()
        XCTAssertFalse(slot.isEnabled)
        answers.mode = .answering
        QuestionViewTestHelper.pumpRunLoop()
        let next = try XCTUnwrap(card.input?.drag)
        XCTAssertTrue(next(fresh, .began, target))
        XCTAssertFalse(start(first, .ended, target))
        XCTAssertTrue(answers.emitted.isEmpty)
        XCTAssertTrue(next(fresh, .ended, target))
        XCTAssertEqual(answers.emitted.map(\.matchingPairs), [["l1": "r2"]])
    }
}
