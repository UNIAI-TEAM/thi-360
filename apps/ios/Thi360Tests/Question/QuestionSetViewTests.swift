import SwiftUI
import UIKit
import XCTest
@testable import Thi360

@MainActor
final class QuestionSetViewTests: XCTestCase {
    func testDemoSetCompactVsRegularLayoutAndChildIdRoutingAndDraftPreservation() throws {
        let sample = try QuestionTestFixtures.sample(key: "set")
        var answers: [String: AnswerValue] = [:]
        var emittedIds: [String] = []

        let (compactWindow, _) = QuestionViewTestHelper.host(
            ScrollView {
                QuestionView(
                    item: sample.item,
                    answers: answers,
                    mode: .answering,
                    onAnswer: { itemId, value in
                        emittedIds.append(itemId)
                        answers[itemId] = value
                    },
                    locale: .vi,
                    fixedWidth: 358
                )
                .padding(16)
            },
            size: CGSize(width: 390, height: 844),
            sizeClass: .compact
        )
        defer { compactWindow.isHidden = true }

        let compactIds = QuestionViewTestHelper.allAccessibilityIdentifiers(in: compactWindow)
        XCTAssertTrue(compactIds.contains("question.demo-set.setCompact"))
        XCTAssertFalse(compactIds.contains("question.demo-set.setRegularSplit"))

        let compactStrings = QuestionViewTestHelper.allAccessibilityStrings(in: compactWindow).joined(separator: "\n")
        XCTAssertTrue(compactStrings.contains("Ngữ liệu chung cho câu 31–32"))

        let child2Field = try XCTUnwrap(
            QuestionViewTestHelper.findViews(ofType: ExamUITextField.self, in: compactWindow)
                .first { $0.accessibilityIdentifier == "question.demo-set-b.shortAnswerField" }
        )
        child2Field.text = "2148,6"
        child2Field.sendActions(for: .editingChanged)
        QuestionViewTestHelper.pumpRunLoop()

        XCTAssertEqual(emittedIds.last, "demo-set-b", "Child answer must emit child ID, never question set ID")
        XCTAssertFalse(emittedIds.contains("demo-set"))
        XCTAssertEqual(answers["demo-set-b"]?.shortAnswerText, "2148,6")

        let (regularWindow, _) = QuestionViewTestHelper.host(
            QuestionView(
                item: sample.item,
                answers: answers,
                mode: .answering,
                onAnswer: { itemId, value in
                    emittedIds.append(itemId)
                    answers[itemId] = value
                },
                locale: .vi,
                fixedWidth: 992
            )
            .padding(16),
            size: CGSize(width: 1024, height: 768),
            sizeClass: .regular
        )
        defer { regularWindow.isHidden = true }

        let regularIds = QuestionViewTestHelper.allAccessibilityIdentifiers(in: regularWindow)
        XCTAssertTrue(regularIds.contains("question.demo-set.setRegularSplit"))
        XCTAssertTrue(regularIds.contains("question.demo-set.passageScroll"))
        XCTAssertTrue(regularIds.contains("question.demo-set.childrenScroll"))

        let regularChild2Field = try XCTUnwrap(
            QuestionViewTestHelper.findViews(ofType: ExamUITextField.self, in: regularWindow)
                .first { $0.accessibilityIdentifier == "question.demo-set-b.shortAnswerField" }
        )
        XCTAssertEqual(regularChild2Field.text, "2148,6", "Child draft must survive compact -> regular transition")
    }

    func testReadingClozeSetForwardsChildDisplayNosToPassageBlanks() throws {
        let child31 = QuestionItem.singleChoice(
            id: "set-cloze-31",
            displayNo: 31,
            points: 1,
            stem: "<p>Chọn từ cho ô 31.</p>",
            optionOrder: nil,
            options: [
                ChoiceOption(id: "a", content: "<p>because</p>"),
                ChoiceOption(id: "b", content: "<p>although</p>")
            ]
        )
        let child32 = QuestionItem.singleChoice(
            id: "set-cloze-35",
            displayNo: 35,
            points: 1,
            stem: "<p>Chọn từ cho ô 35.</p>",
            optionOrder: nil,
            options: [
                ChoiceOption(id: "a", content: "<p>however</p>"),
                ChoiceOption(id: "b", content: "<p>therefore</p>")
            ]
        )
        let readingClozeSet = QuestionItem.questionSet(
            id: "set-reading-cloze",
            displayNo: 31,
            points: 2,
            stem: nil,
            passage: #"<p>First <span class="blank" data-blank="1"></span> second <span class="blank" data-blank="2"></span> third <span class="blank" data-blank="3"></span>.</p>"#,
            children: [child31, child32]
        )

        let (window, _) = QuestionViewTestHelper.host(
            ScrollView {
                QuestionView(
                    item: readingClozeSet,
                    answers: [:],
                    mode: .answering,
                    onAnswer: { _, _ in },
                    locale: .vi,
                    fixedWidth: 358
                )
                .padding(16)
            },
            size: CGSize(width: 390, height: 844),
            sizeClass: .compact
        )
        defer { window.isHidden = true }

        let renderedStrings = QuestionViewTestHelper.allAccessibilityStrings(in: window).joined(separator: "\n")
        XCTAssertTrue(renderedStrings.contains("(31)"), "Expected blank chip (31) in passage, got:\n\(renderedStrings)")
        XCTAssertTrue(renderedStrings.contains("(35)"), "Expected blank chip (35) in passage, got:\n\(renderedStrings)")
        XCTAssertTrue(renderedStrings.contains("(33)"), "Expected fallback blank chip (33) in passage, got:\n\(renderedStrings)")
        XCTAssertFalse(renderedStrings.contains("(1)"), "Reading-cloze passage must not misnumber blank 1 as (1)")
        XCTAssertFalse(renderedStrings.contains("(2)"), "Reading-cloze passage must not misnumber blank 2 as (2)")
    }

    func testReadingClozeSetHonorsExplicitBlankNumbersWhenChildrenSliced() throws {
        let child32 = QuestionItem.singleChoice(
            id: "set-cloze-slice-32",
            displayNo: 32,
            points: 1,
            stem: "<p>Chọn từ cho ô 32.</p>",
            optionOrder: nil,
            options: [
                ChoiceOption(id: "a", content: "<p>however</p>")
            ]
        )
        let slicedSet = QuestionItem.questionSet(
            id: "set-cloze-sliced",
            displayNo: 31,
            points: 1,
            stem: nil,
            passage: #"<p>First <span class="blank" data-blank="1"></span> second <span class="blank" data-blank="2"></span>.</p>"#,
            children: [child32]
        )

        let (window, _) = QuestionViewTestHelper.host(
            ScrollView {
                QuestionView(
                    item: slicedSet,
                    answers: [:],
                    mode: .answering,
                    onAnswer: { _, _ in },
                    locale: .vi,
                    fixedWidth: 358,
                    blankNumbers: [31, 32]
                )
                .padding(16)
            },
            size: CGSize(width: 390, height: 844),
            sizeClass: .compact
        )
        defer { window.isHidden = true }

        let renderedStrings = QuestionViewTestHelper.allAccessibilityStrings(in: window).joined(separator: "\n")
        XCTAssertTrue(renderedStrings.contains("(31)"), "Expected blank chip (31) from explicit blankNumbers, got:\n\(renderedStrings)")
        XCTAssertTrue(renderedStrings.contains("(32)"), "Expected blank chip (32) from explicit blankNumbers, got:\n\(renderedStrings)")
    }

    func testStickyPassageExcerptExtractsFormulasBlanksAndMediaFallback() {
        let richHtml = #"<p>Phản ứng <span class="math-inline">\ce{H2O}</span> có tỉ lệ <span class="math-inline">\frac{1}{2}</span> và ô trống <span class="blank" data-blank="1"></span>.</p>"#
        let excerpt = QuestionSetPassageSummary.extractPlainExcerpt(
            stemHtml: "<p>Đọc ngữ liệu:</p>",
            passageHtml: richHtml,
            blankNumbers: [41],
            fallbackLabel: "FALLBACK"
        )
        XCTAssertTrue(excerpt.contains("Đọc ngữ liệu:"), "Got: \(excerpt)")
        XCTAssertTrue(excerpt.contains("H2O"), "Expected cleaned chemical formula, got: \(excerpt)")
        XCTAssertTrue(excerpt.contains("1/2"), "Expected cleaned fraction, got: \(excerpt)")
        XCTAssertTrue(excerpt.contains("(41) ____"), "Expected resolved blank number, got: \(excerpt)")
        XCTAssertFalse(excerpt.contains("\\ce"), "Raw LaTeX command must be cleaned: \(excerpt)")

        let mediaOnlyFallback = QuestionSetPassageSummary.extractPlainExcerpt(
            stemHtml: nil,
            passageHtml: #"<figure><img src="asset:img-1" alt="" /></figure>"#,
            blankNumbers: [],
            fallbackLabel: QuestionStrings.stickyPassageMediaFallback(locale: .vi)
        )
        XCTAssertEqual(mediaOnlyFallback, QuestionStrings.stickyPassageMediaFallback(locale: .vi))
    }

    func testStickyPassageBarLifecycleKeyboardCollapseAndSingleAudioMount() throws {
        let longParagraphs = (1...12).map { idx in
            "<p>Đoạn \(idx): Hệ thống giao thông đô thị hiện đại tích hợp dữ liệu cảm biến thời gian thực nhằm tối ưu lưu lượng xe và giảm thiểu ùn tắc kéo dài.</p>"
        }.joined()
        let children: [QuestionItem] = (1...6).map { idx in
            .singleChoice(
                id: "sticky-child-\(idx)",
                displayNo: 10 + idx,
                points: 1,
                stem: "<p>Câu hỏi số \(10 + idx): Dựa vào đoạn dẫn chung, lựa chọn nào phù hợp nhất?</p>",
                optionOrder: nil,
                options: [
                    ChoiceOption(id: "a", content: "<p>Phương án A cho câu \(10 + idx)</p>"),
                    ChoiceOption(id: "b", content: "<p>Phương án B cho câu \(10 + idx)</p>"),
                    ChoiceOption(id: "c", content: "<p>Phương án C cho câu \(10 + idx)</p>")
                ]
            )
        }
        let setItem = QuestionItem.questionSet(
            id: "sticky-set-1",
            displayNo: 11,
            points: 6,
            stem: nil,
            passage: longParagraphs,
            children: children
        )

        final class AudioMountCounter {
            var count = 0
        }
        let audioCounter = AudioMountCounter()

        let view = QuestionSetStickyHost(assets: nil, locale: .vi) {
            ScrollView {
                QuestionSetView(
                    item: setItem,
                    passage: longParagraphs,
                    children: children,
                    answers: [:],
                    mode: .answering,
                    flaggedIds: [],
                    onAnswer: { _, _ in },
                    onFlag: { _, _ in },
                    assets: nil,
                    formulaEngine: SwaTexFormulaEngine.shared,
                    locale: .vi,
                    fixedWidth: 358,
                    attachments: {
                        Text("Audio player stub")
                            .accessibilityIdentifier("test.set.audioPlayer")
                            .questionProbe(id: "test.set.audioPlayer", label: "Audio player stub")
                            .onAppear { audioCounter.count += 1 }
                    }
                )
                .padding(16)
            }
        }

        let (window, host) = QuestionViewTestHelper.host(
            view,
            size: CGSize(width: 390, height: 640),
            sizeClass: .compact
        )
        defer { window.isHidden = true }

        let sink = try XCTUnwrap(QuestionViewTestHelper.sink(for: host.view))
        XCTAssertNil(sink.nodes["question.set.stickyBar"], "Sticky bar must be hidden while inline passage is visible")
        XCTAssertEqual(audioCounter.count, 1, "Inline audio attachment must mount exactly once")

        let scrollView = try XCTUnwrap(
            QuestionViewTestHelper.findViews(ofType: UIScrollView.self, in: window).first
        )
        let passageCardFrame = try XCTUnwrap(sink.nodes["question.sticky-set-1.passageCard"]?.frame)
        let maxOffsetY = max(0, scrollView.contentSize.height - 640)
        let scrollY = min(maxOffsetY, passageCardFrame.maxY + 48)
        scrollView.setContentOffset(CGPoint(x: 0, y: scrollY), animated: false)
        scrollView.layoutIfNeeded()
        window.layoutIfNeeded()
        QuestionViewTestHelper.pumpRunLoop(0.35)

        XCTAssertNotNil(sink.nodes["question.set.stickyBar"], "Sticky bar must appear once inline passage scrolls off-screen")
        XCTAssertNotNil(sink.nodes["question.set.stickyExcerpt"], "Collapsed sticky bar must display plain excerpt")
        XCTAssertNil(sink.nodes["question.set.stickyExpandedBody"], "Sticky bar must start collapsed")

        // Expand sticky bar and verify height cap & single audio attachment invariant.
        XCTAssertTrue(QuestionViewTestHelper.triggerAction(identifier: "question.set.stickyToggle", in: host.view))
        QuestionViewTestHelper.pumpRunLoop(0.35)
        let expandedNode = try XCTUnwrap(sink.nodes["question.set.stickyExpandedBody"])
        XCTAssertLessThanOrEqual(expandedNode.frame.height, 640 * 0.55, "Expanded sticky passage must be capped around 50% viewport height")
        XCTAssertEqual(audioCounter.count, 1, "Expanding sticky passage must NOT mount a second audio player")

        // Opening keyboard auto-collapses expanded passage and hides excerpt for compact bar.
        NotificationCenter.default.post(name: UIResponder.keyboardWillShowNotification, object: nil)
        QuestionViewTestHelper.pumpRunLoop(0.35)
        XCTAssertNil(sink.nodes["question.set.stickyExpandedBody"], "Opening keyboard must auto-collapse sticky passage")
        XCTAssertNil(sink.nodes["question.set.stickyExcerpt"], "Keyboard-visible sticky bar must stay single-row compact")

        // Closing keyboard restores collapsed excerpt, and scrolling back to top hides sticky bar.
        NotificationCenter.default.post(name: UIResponder.keyboardWillHideNotification, object: nil)
        QuestionViewTestHelper.pumpRunLoop(0.35)
        XCTAssertNotNil(sink.nodes["question.set.stickyExcerpt"])

        scrollView.setContentOffset(.zero, animated: false)
        scrollView.layoutIfNeeded()
        window.layoutIfNeeded()
        QuestionViewTestHelper.pumpRunLoop(0.35)
        XCTAssertNil(sink.nodes["question.set.stickyBar"], "Sticky bar must disappear when scrolling back to inline passage")
    }

    func testInlineSplitLayoutPinsPassageOnWideScroll() throws {
        let passage = "<p>Đoạn dẫn chung cho bảng hai cột trên iPad với nội dung ngắn gọn để kiểm tra neo dọc.</p>"
        let children: [QuestionItem] = (1...8).map { idx in
            .singleChoice(
                id: "wide-child-\(idx)",
                displayNo: idx,
                points: 1,
                stem: "<p>Câu \(idx): Nội dung câu hỏi dài để tạo chiều cao cuộn rõ rệt trong cột bên phải.</p>",
                optionOrder: nil,
                options: [
                    ChoiceOption(id: "a", content: "<p>Đáp án A câu \(idx)</p>"),
                    ChoiceOption(id: "b", content: "<p>Đáp án B câu \(idx)</p>"),
                    ChoiceOption(id: "c", content: "<p>Đáp án C câu \(idx)</p>"),
                    ChoiceOption(id: "d", content: "<p>Đáp án D câu \(idx)</p>")
                ]
            )
        }
        let setItem = QuestionItem.questionSet(
            id: "wide-set-1",
            displayNo: 1,
            points: 8,
            stem: nil,
            passage: passage,
            children: children
        )

        let view = QuestionSetStickyHost(assets: nil, locale: .vi) {
            ScrollView {
                QuestionSetView(
                    item: setItem,
                    passage: passage,
                    children: children,
                    answers: [:],
                    mode: .answering,
                    flaggedIds: [],
                    onAnswer: { _, _ in },
                    onFlag: { _, _ in },
                    assets: nil,
                    formulaEngine: SwaTexFormulaEngine.shared,
                    locale: .vi,
                    fixedWidth: 960,
                    forceTwoColumn: true,
                    attachments: { EmptyView() }
                )
                .padding(16)
            }
        }

        let (window, host) = QuestionViewTestHelper.host(
            view,
            size: CGSize(width: 1024, height: 768),
            sizeClass: .regular
        )
        defer { window.isHidden = true }

        let sink = try XCTUnwrap(QuestionViewTestHelper.sink(for: host.view))
        XCTAssertNotNil(sink.nodes["question.wide-set-1.setRegularSplit"])

        let outerScroll = try XCTUnwrap(
            QuestionViewTestHelper.findViews(ofType: UIScrollView.self, in: window)
                .max(by: { $0.contentSize.height < $1.contentSize.height })
        )
        outerScroll.setContentOffset(CGPoint(x: 0, y: 420), animated: false)
        outerScroll.layoutIfNeeded()
        window.layoutIfNeeded()
        QuestionViewTestHelper.pumpRunLoop(0.25)

        let passageNode = try XCTUnwrap(sink.nodes["question.wide-set-1.passageScroll"])
        let childrenNode = try XCTUnwrap(sink.nodes["question.wide-set-1.childrenScroll"])
        XCTAssertLessThan(passageNode.frame.maxX, childrenNode.frame.minX + 4, "Passage must stay in left column")
        XCTAssertGreaterThanOrEqual(passageNode.frame.minY, -8, "Pinned left passage must remain visible at top of viewport after scrolling")
        XCTAssertLessThanOrEqual(passageNode.frame.minY, 80, "Pinned left passage must track top of viewport")
        XCTAssertNil(sink.nodes["question.set.stickyBar"], "Wide two-column layout must not show phone sticky strip")
    }
}
