import Foundation
import SwiftUI
import UIKit
import XCTest
@testable import Thi360

@MainActor
final class AnalysisSnapshotTests: XCTestCase {
    private let iphoneSize = CGSize(width: 390, height: 844)

    private struct StubAnalysisAPI: AnalysisAPIClient {
        func getPracticeAnalysis(kind: String?, subjectItemId: String?, range: AnalysisRange) async throws -> PracticeAnalysisModel {
            let data = try ContractFixtureLoader.loadApiFixture("practice-analysis-200-exam.json")
            return try JSONDecoder().decode(PracticeAnalysisModel.self, from: data)
        }
        func getCommentary(kind: String, subjectItemId: String?, range: AnalysisRange) async throws -> AnalysisCommentaryPayload {
            let data = try ContractFixtureLoader.loadApiFixture("practice-commentary-200-ready.json")
            return try JSONDecoder().decode(AnalysisCommentaryPayload.self, from: data)
        }
        func requestCommentary(kind: String, subjectItemId: String?, range: AnalysisRange) async throws -> AnalysisCommentaryPayload {
            try await getCommentary(kind: kind, subjectItemId: subjectItemId, range: range)
        }
        func recordOutputView(outputId: String) async throws {}
    }

    private func decodeAnalysisFixture(_ file: String) throws -> PracticeAnalysisModel {
        let data = try ContractFixtureLoader.loadApiFixture(file)
        return try JSONDecoder().decode(PracticeAnalysisModel.self, from: data)
    }

    private func sampleCommentaryOutput(locale: AppLocale, underReview: Bool = false) -> AiOutput<AnalysisCommentaryContent> {
        let content: AnalysisCommentaryContent = locale == .en
            ? AnalysisCommentaryContent(
                summary: "Over the past 90 days, your Function results are steady while Arithmetic Progression needs work.",
                priorities: [
                    AnalysisCommentaryPriority(
                        targetKind: .topic,
                        targetId: "00000000-0000-7000-8300-000000000102",
                        focus: "Arithmetic Progression",
                        evidence: "10/25 correct across 3 attempts in the last 90 days.",
                        observation: "Frequently miscounts the steps between \\(u_1\\) and \\(u_n\\).",
                        whyPriority: "Marked Needs work in Mathematics.",
                        nextAction: "Write \\(u_n = u_1 + (n - 1)d\\) before substituting values.",
                        selfCheck: "With \\(d = 3\\), how much does \\(u_1\\) increase to \\(u_5\\)? Compare with 12."
                    )
                ],
                strengths: [
                    AnalysisCommentaryStrength(
                        targetKind: .topic,
                        targetId: "00000000-0000-7000-8300-000000000202",
                        focus: "Functions",
                        evidence: "22/25 correct across 3 attempts.",
                        keepUpAction: "Keep sharp with one graph-reading set each week."
                    )
                ]
            )
            : AnalysisCommentaryContent(
                summary: "Trong 90 ngày qua, bạn làm ổn định ở Hàm số nhưng cần củng cố Cấp số cộng.",
                priorities: [
                    AnalysisCommentaryPriority(
                        targetKind: .topic,
                        targetId: "00000000-0000-7000-8300-000000000102",
                        focus: "Cấp số cộng",
                        evidence: "Đúng 10/25 câu qua 3 lượt trong 90 ngày gần đây.",
                        observation: "Thường nhầm số khoảng giữa \\(u_1\\) và \\(u_n\\) khi thay công sai.",
                        whyPriority: "Chủ đề đang ở nhãn Cần củng cố của môn Toán học.",
                        nextAction: "Viết rõ công thức \\(u_n = u_1 + (n - 1)d\\) trước khi thay số.",
                        selfCheck: "Với \\(d = 3\\), từ \\(u_1\\) đến \\(u_5\\) tăng bao nhiêu? Đối chiếu với 12."
                    )
                ],
                strengths: [
                    AnalysisCommentaryStrength(
                        targetKind: .topic,
                        targetId: "00000000-0000-7000-8300-000000000202",
                        focus: "Hàm số",
                        evidence: "Đúng 22/25 câu qua 3 lượt.",
                        keepUpAction: "Duy trì bằng một bài đọc đồ thị mỗi tuần."
                    )
                ]
            )

        return AiOutput(
            id: "f7b3712e-02d1-4799-bde1-2ec51858490f",
            createdAt: FlexibleISO8601DateTranscoder.parse("2026-12-09T08:00:00Z"),
            createdAtRaw: "2026-12-09T08:00:00Z",
            content: content,
            underReview: underReview
        )
    }

    func testFourScreenStatesInLightDarkViAndEn() throws {
        let examModel = try decodeAnalysisFixture("practice-analysis-200-exam.json")
        let emptyModel = try decodeAnalysisFixture("practice-analysis-200-no-attempts.json")

        for locale in [AppLocale.vi, AppLocale.en] {
            let states: [(name: String, state: AnalysisViewState, probeId: String)] = [
                ("loading", AnalysisViewState(loadState: .loading), "analysis.loading"),
                ("empty", AnalysisViewState(loadState: .loaded(value: emptyModel, stale: false)), "analysis.empty.title"),
                ("error", AnalysisViewState(loadState: .failed(kind: .server, canRetry: true, retryAfter: nil)), "analysis.error.title"),
                (
                    "loaded",
                    AnalysisViewState(
                        loadState: .loaded(value: examModel, stale: false),
                        selectedKindCode: "HSA",
                        selectedRange: .d90,
                        commentaryState: .ready(output: sampleCommentaryOutput(locale: locale))
                    ),
                    "analysis.summary.headline"
                )
            ]

            for entry in states {
                let vm = AnalysisViewModel(api: StubAnalysisAPI())
                vm.setStateForTesting(entry.state)

                let screen = AnalysisScreen(
                    viewModel: vm,
                    locale: locale,
                    showsNavigationTitle: false,
                    autoLoadOnAppear: false,
                    fixedContentWidth: 320,
                    onOpenPrepare: { _ in },
                    onOpenReviewItem: { _, _ in },
                    onOpenStorefront: { _ in },
                    onGoMyExams: {},
                    onReportAi: { _ in }
                )

                let light = try captureSnapshot(
                    name: "analysis-\(entry.name)-\(locale.rawValue)-light",
                    view: screen,
                    style: .light,
                    palette: .defaultLight,
                    statusPalette: .light
                )
                let dark = try captureSnapshot(
                    name: "analysis-\(entry.name)-\(locale.rawValue)-dark",
                    view: screen,
                    style: .dark,
                    palette: .defaultDark,
                    statusPalette: .dark
                )

                XCTAssertNotEqual(light.png, dark.png, "Light and dark PNG must differ for \(entry.name) (\(locale.rawValue))")
                XCTAssertNotNil(light.sink.nodes[entry.probeId], "Missing expected probe \(entry.probeId) for \(entry.name)")

                if locale == .en && entry.name != "loaded" {
                    let combined = light.sink.allRecordedStrings.joined(separator: " ")
                    XCTAssertFalse(
                        Self.containsVietnameseDiacritics(combined),
                        "English state \(entry.name) leaked Vietnamese UI text: \(combined)"
                    )
                }
            }
        }
    }

    func testAllR2CommentaryStatesIncludingOutdatedInLightDarkViAndEn() throws {
        for locale in [AppLocale.vi, AppLocale.en] {
            let readyOut = sampleCommentaryOutput(locale: locale, underReview: false)
            let underReviewOut = sampleCommentaryOutput(locale: locale, underReview: true)

            let states: [(name: String, state: AiBlockState<AnalysisCommentaryContent>)] = [
                ("creatable", .creatable),
                ("generating", .generating(previous: nil)),
                ("updating", .generating(previous: readyOut)),
                ("failed", .failed(failure: .providerUnavailable, previous: nil)),
                ("failed-with-previous", .failed(failure: .timeout, previous: readyOut)),
                ("ready", .ready(output: readyOut)),
                ("ready-under-review", .ready(output: underReviewOut)),
                ("outdated-create", .outdated(previous: readyOut, refresh: .create)),
                ("outdated-none", .outdated(previous: readyOut, refresh: .none)),
                ("paused", .paused),
                ("no-benefit", .noBenefit),
                ("not-enough-data", .notEnoughData(reasons: [locale == .vi ? "Cần thêm 7 câu mới." : "Need 7 more new questions."]))
            ]

            let gallery = ScrollView {
                VStack(alignment: .leading, spacing: 14) {
                    ForEach(Array(states.enumerated()), id: \.offset) { _, entry in
                        AiBlockView(
                            state: entry.state,
                            title: AnalysisStrings.text("analysis.commentary.title", locale: locale),
                            locale: locale,
                            isOpen: true,
                            showNoBenefitCard: true,
                            probePrefix: "commentary.\(entry.name)",
                            onCreate: {},
                            onRetry: {},
                            onReport: { _ in }
                        ) { output in
                            AnalysisCommentaryContentView(
                                content: output.content,
                                locale: locale,
                                fixedWidth: 310
                            )
                        }
                    }
                }
                .padding(16)
            }

            let light = try captureSnapshot(
                name: "analysis-commentary-states-\(locale.rawValue)-light",
                view: gallery,
                style: .light,
                palette: .defaultLight,
                statusPalette: .light
            )
            let dark = try captureSnapshot(
                name: "analysis-commentary-states-\(locale.rawValue)-dark",
                view: gallery,
                style: .dark,
                palette: .defaultDark,
                statusPalette: .dark
            )
            XCTAssertNotEqual(light.png, dark.png)

            let sink = light.sink
            if locale == .vi {
                XCTAssertEqual(sink.nodes["commentary.generating.generatingLabel"]?.label, "AI đang soạn nội dung, chờ trong giây lát…")
                XCTAssertEqual(sink.nodes["commentary.updating.updatingBadge"]?.label, "Đang cập nhật")
                XCTAssertEqual(sink.nodes["commentary.failed.serviceErrorLabel"]?.label, "Lỗi dịch vụ")
                XCTAssertEqual(sink.nodes["commentary.failed-with-previous.updateFailedBadge"]?.label, "Không cập nhật được")
                XCTAssertEqual(sink.nodes["commentary.outdated-create.updatingBadge"]?.label, "Đang cập nhật")
                XCTAssertNil(sink.nodes["commentary.outdated-none.updatingBadge"])
                XCTAssertEqual(sink.nodes["commentary.paused.pausedTitle"]?.label, "Tính năng AI tạm ngưng")
                XCTAssertEqual(sink.nodes["commentary.no-benefit.noBenefitTitle"]?.label, "Chưa có quyền dùng AI")
                XCTAssertEqual(sink.nodes["commentary.not-enough-data.notEnoughDataTitle"]?.label, "Chưa đủ dữ liệu")
            } else {
                XCTAssertEqual(sink.nodes["commentary.generating.generatingLabel"]?.label, "AI is writing this, just a moment…")
                XCTAssertEqual(sink.nodes["commentary.updating.updatingBadge"]?.label, "Updating")
                XCTAssertEqual(sink.nodes["commentary.failed.serviceErrorLabel"]?.label, "Service error")
                XCTAssertEqual(sink.nodes["commentary.failed-with-previous.updateFailedBadge"]?.label, "Could not update")
                XCTAssertEqual(sink.nodes["commentary.outdated-create.updatingBadge"]?.label, "Updating")
                XCTAssertNil(sink.nodes["commentary.outdated-none.updatingBadge"])
                XCTAssertEqual(sink.nodes["commentary.paused.pausedTitle"]?.label, "AI features are temporarily paused")
                XCTAssertEqual(sink.nodes["commentary.no-benefit.noBenefitTitle"]?.label, "No AI access")
                XCTAssertEqual(sink.nodes["commentary.not-enough-data.notEnoughDataTitle"]?.label, "Not enough data")
                let combined = sink.allRecordedStrings.joined(separator: " ")
                XCTAssertFalse(
                    Self.containsVietnameseDiacritics(combined),
                    "English commentary states leaked Vietnamese text: \(combined)"
                )
            }
        }
    }

    func testSubjectScopeAndSmallPhoneWidthDoNotOverflow() throws {
        let subjectModel = try decodeAnalysisFixture("practice-analysis-200-subject.json")
        let smallPhone = CGSize(width: 320, height: 844)

        for locale in [AppLocale.vi, AppLocale.en] {
            let vm = AnalysisViewModel(api: StubAnalysisAPI())
            vm.setStateForTesting(
                AnalysisViewState(
                    loadState: .loaded(value: subjectModel, stale: false),
                    selectedKindCode: "HSA",
                    selectedSubjectItemId: "00000000-0000-7000-8200-000000000201",
                    selectedRange: .d90,
                    commentaryState: .outdated(previous: sampleCommentaryOutput(locale: locale), refresh: .none)
                )
            )

            let screen = AnalysisScreen(
                viewModel: vm,
                locale: locale,
                showsNavigationTitle: false,
                autoLoadOnAppear: false,
                fixedContentWidth: 260,
                onOpenPrepare: { _ in },
                onOpenReviewItem: { _, _ in },
                onOpenStorefront: { _ in }
            )

            let light = try captureSnapshot(
                name: "analysis-subject-\(locale.rawValue)-light",
                view: screen,
                size: smallPhone,
                style: .light,
                palette: .defaultLight,
                statusPalette: .light
            )
            let dark = try captureSnapshot(
                name: "analysis-subject-\(locale.rawValue)-dark",
                view: screen,
                size: smallPhone,
                style: .dark,
                palette: .defaultDark,
                statusPalette: .dark
            )
            XCTAssertNotEqual(light.png, dark.png)
            XCTAssertNotNil(light.sink.nodes["analysis.progress.chart"])
            XCTAssertNotNil(light.sink.nodes["analysis.stats.topic.BAI-CSC"])
            XCTAssertNotNil(light.sink.nodes["analysis.stats.topic.BAI-HS"])

            let chartCard = ScrollView {
                AnalysisProgressChartView(
                    points: subjectModel.progress,
                    isWholeExamScope: false,
                    topicStats: subjectModel.topicStats,
                    selectedTopicId: "00000000-0000-7000-8300-000000000102",
                    locale: locale,
                    onSelectTopic: { _ in }
                )
                .padding(16)
            }
            let chartShot = try captureSnapshot(
                name: "analysis-chart-\(locale.rawValue)-light",
                view: chartCard,
                size: iphoneSize,
                style: .light,
                palette: .defaultLight,
                statusPalette: .light
            )
            XCTAssertNotNil(chartShot.sink.nodes["analysis.progress.chart"])
            XCTAssertNotNil(chartShot.sink.nodes["analysis.progress.milestone.0"])
        }
    }

    private func decodeCr1Analysis(_ filename: String) throws -> PracticeAnalysisModel {
        let url = ContractFixtureLoader.repoRootURL
            .appendingPathComponent("contracts/fixtures/cr1/\(filename)")
        return try JSONDecoder().decode(PracticeAnalysisModel.self, from: Data(contentsOf: url))
    }

    private func decodeCr1Commentary(_ filename: String) throws -> AiOutput<AnalysisCommentaryContent> {
        let url = ContractFixtureLoader.repoRootURL
            .appendingPathComponent("contracts/fixtures/cr1/\(filename)")
        let content = try JSONDecoder().decode(AnalysisCommentaryContent.self, from: Data(contentsOf: url))
        return AiOutput(
            id: "f7b3712e-02d1-4799-bde1-2ec51858490f",
            createdAt: FlexibleISO8601DateTranscoder.parse("2026-12-10T03:05:00Z"),
            createdAtRaw: "2026-12-10T03:05:00Z",
            content: content,
            underReview: false
        )
    }

    func testCr1StatesAndLegacyCompatibilityInLightDarkViAndEn() throws {
        let subjectEnough = try decodeCr1Analysis("subject-enough.json")
        let examEnough = try decodeCr1Analysis("exam-enough.json")
        let examMissing = try decodeCr1Analysis("exam-missing-subject.json")
        let missingStrand = try decodeCr1Analysis("subject-missing-strand.json")
        let coverageUnknown = try decodeCr1Analysis("subject-coverage-unknown.json")
        let decliningExtreme = try decodeCr1Analysis("trend-declining-extreme.json")
        let legacy = try decodeCr1Analysis("legacy-without-cr1-fields.json")
        let commentaryV2 = try decodeCr1Commentary("commentary-v2.json")
        let commentaryV1 = try decodeCr1Commentary("commentary-v1-legacy.json")

        let tallPhone = CGSize(width: 390, height: 2200)
        let mediumPhone = CGSize(width: 390, height: 1500)

        for locale in [AppLocale.vi, AppLocale.en] {
            let vmSubject = AnalysisViewModel(api: StubAnalysisAPI())
            vmSubject.setStateForTesting(
                AnalysisViewState(
                    loadState: .loaded(value: subjectEnough, stale: false),
                    selectedKindCode: "HSA",
                    selectedSubjectItemId: "00000000-0000-7000-8200-000000000201",
                    selectedRange: .d90,
                    commentaryState: .ready(output: commentaryV2)
                )
            )
            let subjectScreen = AnalysisScreen(
                viewModel: vmSubject,
                locale: locale,
                showsNavigationTitle: false,
                autoLoadOnAppear: false,
                fixedContentWidth: 310,
                onOpenPrepare: { _ in },
                onOpenReviewItem: { _, _ in },
                onOpenStorefront: { _ in }
            )
            let subjectLight = try captureSnapshot(
                name: "cr1-analysis-subject-enough-\(locale.rawValue)-light",
                view: subjectScreen,
                size: tallPhone,
                style: .light,
                palette: .defaultLight,
                statusPalette: .light
            )
            let subjectDark = try captureSnapshot(
                name: "cr1-analysis-subject-enough-\(locale.rawValue)-dark",
                view: subjectScreen,
                size: tallPhone,
                style: .dark,
                palette: .defaultDark,
                statusPalette: .dark
            )
            XCTAssertNotEqual(subjectLight.png, subjectDark.png)

            let sSink = subjectLight.sink
            XCTAssertEqual(sSink.nodes["analysis.summary.level"]?.value, "neutral:AVERAGE")
            XCTAssertEqual(sSink.nodes["analysis.stats.topic.BAI-HS.level"]?.value, "neutral:FAIR")
            XCTAssertEqual(sSink.nodes["analysis.focus.item.00000000-0000-7000-8300-000000000102.level"]?.value, "neutral:VERY_WEAK")
            XCTAssertEqual(sSink.nodes["analysis.strength.strength:topic:00000000-0000-7000-8300-000000000103.level"]?.value, "neutral:GOOD")
            XCTAssertNotNil(sSink.nodes["analysis.questionTypes.heading"])
            XCTAssertNotNil(sSink.nodes["analysis.questionType.TRUE_FALSE.needMore"])
            XCTAssertNotNil(sSink.nodes["analysis.difficulty.heading"])
            XCTAssertNotNil(sSink.nodes["analysis.difficulty.TH.level"])
            XCTAssertNil(sSink.nodes["analysis.difficulty.VD.level"])
            XCTAssertNil(sSink.nodes["analysis.difficulty.UNASSIGNED.level"])
            XCTAssertNotNil(sSink.nodes["analysis.progress.stability"])
            XCTAssertNotNil(sSink.nodes["analysis.progress.trend"])
            XCTAssertNotNil(sSink.nodes["analysis.commentary.trend"])
            XCTAssertNotNil(sSink.nodes["analysis.commentary.priority.0.practicePlan"])
            XCTAssertNil(sSink.nodes["analysis.commentary.preliminaryBadge"])
            XCTAssertNil(sSink.nodes["analysis.commentary.preliminarySubtitle"])
            XCTAssertNil(sSink.nodes["analysis.commentary.preliminaryNotesHeading"])
            if locale == .vi {
                XCTAssertEqual(sSink.nodes["analysis.stats.topic.BAI-HS.level"]?.label, "Khá · 72% (khoảng 52–86%)")
                XCTAssertEqual(
                    sSink.nodes["analysis.focus.item.00000000-0000-7000-8300-000000000102.practicePlan"]?.label,
                    "Luyện tiếp: 10 câu · Thông hiểu · Trả lời ngắn"
                )
                XCTAssertEqual(sSink.nodes["analysis.questionType.TRUE_FALSE.needMore"]?.label, "cần thêm 4 câu")
                XCTAssertEqual(sSink.nodes["analysis.progress.stability"]?.label, "Ổn định: Dao động · lệch 11,2 điểm %")
                XCTAssertEqual(sSink.nodes["analysis.progress.trend"]?.label, "Xu hướng: Tiến bộ · +20 điểm % so với nửa đầu")
            } else {
                XCTAssertEqual(sSink.nodes["analysis.stats.topic.BAI-HS.level"]?.label, "Fair · 72% (range 52–86%)")
                XCTAssertEqual(
                    sSink.nodes["analysis.focus.item.00000000-0000-7000-8300-000000000102.practicePlan"]?.label,
                    "Next practice: 10 questions · Comprehension · Short answer"
                )
                XCTAssertEqual(sSink.nodes["analysis.questionType.TRUE_FALSE.needMore"]?.label, "4 more questions needed")
                XCTAssertEqual(sSink.nodes["analysis.progress.stability"]?.label, "Stability: Variable · deviation 11.2 percentage points")
                XCTAssertEqual(sSink.nodes["analysis.progress.trend"]?.label, "Trend: Improving · +20 percentage points vs. first half")
            }

            let vmExam = AnalysisViewModel(api: StubAnalysisAPI())
            vmExam.setStateForTesting(
                AnalysisViewState(
                    loadState: .loaded(value: examEnough, stale: false),
                    selectedKindCode: "HSA",
                    selectedRange: .d90,
                    commentaryState: .hidden
                )
            )
            let examScreen = AnalysisScreen(
                viewModel: vmExam,
                locale: locale,
                showsNavigationTitle: false,
                autoLoadOnAppear: false,
                onOpenPrepare: { _ in },
                onOpenReviewItem: { _, _ in },
                onOpenStorefront: { _ in }
            )
            let examLight = try captureSnapshot(
                name: "cr1-analysis-exam-enough-\(locale.rawValue)-light",
                view: examScreen,
                size: mediumPhone,
                style: .light,
                palette: .defaultLight,
                statusPalette: .light
            )
            let examDark = try captureSnapshot(
                name: "cr1-analysis-exam-enough-\(locale.rawValue)-dark",
                view: examScreen,
                size: mediumPhone,
                style: .dark,
                palette: .defaultDark,
                statusPalette: .dark
            )
            XCTAssertNotEqual(examLight.png, examDark.png)
            if locale == .vi {
                XCTAssertEqual(examLight.sink.nodes["analysis.summary.examLevel"]?.label, "Khá · 69% (khoảng 60–78%)")
                XCTAssertEqual(examLight.sink.nodes["analysis.progress.trend"]?.label, "Xu hướng: Giữ mức · −1 điểm % so với nửa đầu")
            } else {
                XCTAssertEqual(examLight.sink.nodes["analysis.summary.examLevel"]?.label, "Fair · 69% (range 60–78%)")
            }

            let vmMissing = AnalysisViewModel(api: StubAnalysisAPI())
            vmMissing.setStateForTesting(
                AnalysisViewState(
                    loadState: .loaded(value: examMissing, stale: false),
                    selectedKindCode: "HSA",
                    selectedRange: .d90,
                    commentaryState: .hidden
                )
            )
            let examMissingLight = try captureSnapshot(
                name: "cr1-analysis-exam-missing-\(locale.rawValue)-light",
                view: AnalysisScreen(
                    viewModel: vmMissing,
                    locale: locale,
                    showsNavigationTitle: false,
                    autoLoadOnAppear: false,
                    onOpenPrepare: { _ in },
                    onOpenReviewItem: { _, _ in },
                    onOpenStorefront: { _ in }
                ),
                size: mediumPhone,
                style: .light,
                palette: .defaultLight,
                statusPalette: .light
            )
            let missingExamLabel = try XCTUnwrap(examMissingLight.sink.nodes["analysis.summary.examLevel"]?.label)
            if locale == .vi {
                XCTAssertTrue(missingExamLabel.contains("Chưa đủ dữ liệu đánh giá kỳ thi"))
                XCTAssertTrue(missingExamLabel.contains("Ngữ văn"))
            } else {
                XCTAssertTrue(missingExamLabel.contains("Not enough data to evaluate the exam"))
                XCTAssertTrue(missingExamLabel.contains("Literature"))
            }
            XCTAssertEqual(examMissingLight.sink.nodes["analysis.progress.trend"]?.value, "NOT_ENOUGH")
        }

        let vmStrand = AnalysisViewModel(api: StubAnalysisAPI())
        vmStrand.setStateForTesting(
            AnalysisViewState(
                loadState: .loaded(value: missingStrand, stale: false),
                selectedKindCode: "HSA",
                selectedSubjectItemId: "00000000-0000-7000-8200-000000000201",
                selectedRange: .d90,
                commentaryState: .hidden
            )
        )
        let strandShot = try captureSnapshot(
            name: "cr1-analysis-missing-strand-vi-light",
            view: AnalysisScreen(
                viewModel: vmStrand,
                locale: .vi,
                showsNavigationTitle: false,
                autoLoadOnAppear: false,
                onOpenPrepare: { _ in },
                onOpenReviewItem: { _, _ in },
                onOpenStorefront: { _ in }
            ),
            size: mediumPhone,
            style: .light,
            palette: .defaultLight,
            statusPalette: .light
        )
        XCTAssertNil(strandShot.sink.nodes["analysis.focus.empty.practicePlan"])
        XCTAssertEqual(strandShot.sink.nodes["analysis.focus.missingScope.have"]?.label, "45/45 câu · 3 lượt làm")
        XCTAssertEqual(strandShot.sink.nodes["analysis.focus.missingScope.need"]?.label, "1 mạch chưa đủ")
        XCTAssertNil(strandShot.sink.nodes["analysis.focus.missingStrands.toggle"])
        XCTAssertEqual(strandShot.sink.nodes["analysis.focus.missingStrands.item.0"]?.label, "Hình học: 3/5 câu, cần thêm 2")

        let vmCoverage = AnalysisViewModel(api: StubAnalysisAPI())
        vmCoverage.setStateForTesting(
            AnalysisViewState(
                loadState: .loaded(value: coverageUnknown, stale: false),
                selectedKindCode: "HSA",
                selectedSubjectItemId: "00000000-0000-7000-8200-000000000201",
                selectedRange: .d90,
                commentaryState: .hidden
            )
        )
        let coverageShot = try captureSnapshot(
            name: "cr1-analysis-coverage-unknown-vi-light",
            view: AnalysisScreen(
                viewModel: vmCoverage,
                locale: .vi,
                showsNavigationTitle: false,
                autoLoadOnAppear: false,
                onOpenPrepare: { _ in },
                onOpenReviewItem: { _, _ in },
                onOpenStorefront: { _ in }
            ),
            size: mediumPhone,
            style: .light,
            palette: .defaultLight,
            statusPalette: .light
        )
        XCTAssertNil(coverageShot.sink.nodes["analysis.focus.empty.practicePlan"])
        XCTAssertEqual(coverageShot.sink.nodes["analysis.focus.missingScope.have"]?.label, "45/45 câu · 3 lượt làm")
        XCTAssertEqual(coverageShot.sink.nodes["analysis.focus.missingScope.need"]?.label, "chưa xác định được độ phủ")

        let vmDeclining = AnalysisViewModel(api: StubAnalysisAPI())
        vmDeclining.setStateForTesting(
            AnalysisViewState(
                loadState: .loaded(value: decliningExtreme, stale: false),
                selectedKindCode: "HSA",
                selectedSubjectItemId: "00000000-0000-7000-8200-000000000201",
                selectedRange: .d90,
                commentaryState: .hidden
            )
        )
        let decliningShot = try captureSnapshot(
            name: "cr1-analysis-declining-extreme-vi-light",
            view: AnalysisScreen(
                viewModel: vmDeclining,
                locale: .vi,
                showsNavigationTitle: false,
                autoLoadOnAppear: false,
                onOpenPrepare: { _ in },
                onOpenReviewItem: { _, _ in },
                onOpenStorefront: { _ in }
            ),
            size: mediumPhone,
            style: .light,
            palette: .defaultLight,
            statusPalette: .light
        )
        XCTAssertEqual(decliningShot.sink.nodes["analysis.progress.trend"]?.label, "Xu hướng: Đi xuống · −100 điểm % so với nửa đầu")
        XCTAssertEqual(decliningShot.sink.nodes["analysis.progress.stability"]?.label, "Ổn định: Thất thường · lệch 50 điểm %")

        let vmLegacy = AnalysisViewModel(api: StubAnalysisAPI())
        vmLegacy.setStateForTesting(
            AnalysisViewState(
                loadState: .loaded(value: legacy, stale: false),
                selectedKindCode: "HSA",
                selectedSubjectItemId: "00000000-0000-7000-8200-000000000201",
                selectedRange: .d90,
                commentaryState: .ready(output: commentaryV1)
            )
        )
        let legacyShot = try captureSnapshot(
            name: "cr1-analysis-legacy-vi-light",
            view: AnalysisScreen(
                viewModel: vmLegacy,
                locale: .vi,
                showsNavigationTitle: false,
                autoLoadOnAppear: false,
                fixedContentWidth: 310,
                onOpenPrepare: { _ in },
                onOpenReviewItem: { _, _ in },
                onOpenStorefront: { _ in }
            ),
            size: mediumPhone,
            style: .light,
            palette: .defaultLight,
            statusPalette: .light
        )
        XCTAssertNil(legacyShot.sink.nodes["analysis.summary.level"])
        XCTAssertNil(legacyShot.sink.nodes["analysis.summary.examLevel"])
        XCTAssertNil(legacyShot.sink.nodes["analysis.questionTypes.heading"])
        XCTAssertNil(legacyShot.sink.nodes["analysis.difficulty.heading"])
        XCTAssertNil(legacyShot.sink.nodes["analysis.progress.stability"])
        XCTAssertNil(legacyShot.sink.nodes["analysis.progress.trend"])
        XCTAssertNil(legacyShot.sink.nodes["analysis.commentary.trend"])
        XCTAssertNil(legacyShot.sink.nodes["analysis.commentary.priority.0.practicePlan"])
        XCTAssertNil(legacyShot.sink.nodes["analysis.commentary.preliminaryBadge"])
        XCTAssertNil(legacyShot.sink.nodes["analysis.commentary.preliminarySubtitle"])
        XCTAssertNil(legacyShot.sink.nodes["analysis.commentary.preliminaryNotesHeading"])
        XCTAssertFalse(
            legacyShot.sink.allRecordedStrings.contains {
                $0.range(of: #"(?<![0-9])0%"#, options: .regularExpression) != nil
            },
            "Legacy fixture without CR-1 fields must never synthesize standalone 0%"
        )
    }

    func testR23CompactMissingDataSnapshotsLightDarkViAndEn() throws {
        let examFiveSubjects = try AnalysisR23Fixtures.wholeExamFiveSubjectsModel()
        let mathSixteenStrands = try AnalysisR23Fixtures.mathSubjectSixteenStrandsModel()
        let strandOnly = try decodeCr1Analysis("subject-missing-strand.json")
        let tallPhone = CGSize(width: 390, height: 1800)

        for locale in [AppLocale.vi, AppLocale.en] {
            let vmExam = AnalysisViewModel(api: StubAnalysisAPI())
            vmExam.setStateForTesting(
                AnalysisViewState(
                    loadState: .loaded(value: examFiveSubjects, stale: false),
                    selectedKindCode: "HSA",
                    selectedSubjectItemId: nil,
                    selectedRange: .d90,
                    commentaryState: .hidden
                )
            )
            let examScreen = AnalysisScreen(
                viewModel: vmExam,
                locale: locale,
                showsNavigationTitle: false,
                autoLoadOnAppear: false,
                onOpenPrepare: { _ in },
                onOpenReviewItem: { _, _ in },
                onOpenStorefront: { _ in }
            )
            let examLight = try captureSnapshot(
                name: "r23-exam-5subjects-\(locale.rawValue)-light",
                view: examScreen,
                size: tallPhone,
                style: .light,
                palette: .defaultLight,
                statusPalette: .light
            )
            let examDark = try captureSnapshot(
                name: "r23-exam-5subjects-\(locale.rawValue)-dark",
                view: examScreen,
                size: tallPhone,
                style: .dark,
                palette: .defaultDark,
                statusPalette: .dark
            )
            XCTAssertNotEqual(examLight.png, examDark.png)

            let vmMath = AnalysisViewModel(api: StubAnalysisAPI())
            vmMath.setStateForTesting(
                AnalysisViewState(
                    loadState: .loaded(value: mathSixteenStrands, stale: false),
                    selectedKindCode: "HSA",
                    selectedSubjectItemId: AnalysisR23Fixtures.mathSubjectId,
                    selectedRange: .d90,
                    commentaryState: .hidden
                )
            )
            let mathScreen = AnalysisScreen(
                viewModel: vmMath,
                locale: locale,
                showsNavigationTitle: false,
                autoLoadOnAppear: false,
                onOpenPrepare: { _ in },
                onOpenReviewItem: { _, _ in },
                onOpenStorefront: { _ in }
            )
            let mathLight = try captureSnapshot(
                name: "r23-subject-math-16strands-\(locale.rawValue)-light",
                view: mathScreen,
                size: tallPhone,
                style: .light,
                palette: .defaultLight,
                statusPalette: .light
            )
            let mathDark = try captureSnapshot(
                name: "r23-subject-math-16strands-\(locale.rawValue)-dark",
                view: mathScreen,
                size: tallPhone,
                style: .dark,
                palette: .defaultDark,
                statusPalette: .dark
            )
            XCTAssertNotEqual(mathLight.png, mathDark.png)

            let vmStrandOnly = AnalysisViewModel(api: StubAnalysisAPI())
            vmStrandOnly.setStateForTesting(
                AnalysisViewState(
                    loadState: .loaded(value: strandOnly, stale: false),
                    selectedKindCode: "HSA",
                    selectedSubjectItemId: AnalysisR23Fixtures.mathSubjectId,
                    selectedRange: .d90,
                    commentaryState: .hidden
                )
            )
            let strandOnlyScreen = AnalysisScreen(
                viewModel: vmStrandOnly,
                locale: locale,
                showsNavigationTitle: false,
                autoLoadOnAppear: false,
                onOpenPrepare: { _ in },
                onOpenReviewItem: { _, _ in },
                onOpenStorefront: { _ in }
            )
            let strandOnlyLight = try captureSnapshot(
                name: "r23-subject-strand-only-\(locale.rawValue)-light",
                view: strandOnlyScreen,
                size: tallPhone,
                style: .light,
                palette: .defaultLight,
                statusPalette: .light
            )
            let strandOnlyDark = try captureSnapshot(
                name: "r23-subject-strand-only-\(locale.rawValue)-dark",
                view: strandOnlyScreen,
                size: tallPhone,
                style: .dark,
                palette: .defaultDark,
                statusPalette: .dark
            )
            XCTAssertNotEqual(strandOnlyLight.png, strandOnlyDark.png)

            let examSink = examLight.sink
            let mathRowId = "analysis.focus.missingSubject.\(AnalysisR23Fixtures.mathSubjectId)"
            let litRowId = "analysis.focus.missingSubject.\(AnalysisR23Fixtures.litSubjectId)"
            XCTAssertNotNil(examSink.nodes[mathRowId])
            XCTAssertNotNil(examSink.nodes[litRowId])
            XCTAssertNotNil(examSink.nodes["analysis.focus.missingSubject.\(AnalysisR23Fixtures.physSubjectId)"])
            XCTAssertNotNil(examSink.nodes["analysis.focus.missingSubject.\(AnalysisR23Fixtures.chemSubjectId)"])
            XCTAssertNotNil(examSink.nodes["analysis.focus.missingSubject.\(AnalysisR23Fixtures.bioSubjectId)"])
            XCTAssertNil(examSink.nodes["analysis.stats.subject.TOAN.practicePlan"])

            let examStrings = examSink.allRecordedStrings.joined(separator: " ")
            XCTAssertFalse(examStrings.contains("Hàm số bậc hai"))
            XCTAssertFalse(examStrings.contains("Chưa đủ độ phủ để đánh giá cả môn"))

            let mathSink = mathLight.sink
            XCTAssertNil(mathSink.nodes["analysis.focus.missingStrands.item.0"])
            XCTAssertNil(mathSink.nodes["analysis.focus.empty.practicePlan"])
            XCTAssertNil(mathSink.nodes["analysis.stats.topic.BAI-XS.practicePlan"])

            let strandSink = strandOnlyLight.sink
            XCTAssertNil(strandSink.nodes["analysis.focus.missingStrands.toggle"])
            XCTAssertNil(strandSink.nodes["analysis.focus.empty.practicePlan"])

            if locale == .vi {
                XCTAssertEqual(examSink.nodes["analysis.focus.notEnoughLead"]?.label, "Cần làm thêm trước khi hệ thống chọn được phần cần ôn")
                XCTAssertEqual(examSink.nodes["\(mathRowId).have"]?.label, "40/45 câu · 1 lượt làm")
                XCTAssertEqual(examSink.nodes["\(mathRowId).need"]?.label, "5 câu mới · 2 lượt làm · 16 mạch chưa đủ")
                XCTAssertEqual(examSink.nodes["analysis.stats.subject.TOAN.missing.need"]?.label, "5 câu mới · 2 lượt làm · 16 mạch chưa đủ")
                XCTAssertEqual(mathSink.nodes["analysis.focus.missingStrands.toggle"]?.label, "Xem 16 mạch chưa đủ")
                XCTAssertEqual(strandSink.nodes["analysis.focus.missingStrands.item.0"]?.label, "Hình học: 3/5 câu, cần thêm 2")
            } else {
                XCTAssertEqual(examSink.nodes["analysis.focus.notEnoughLead"]?.label, "Complete more practice before priorities can be selected")
                XCTAssertEqual(examSink.nodes["\(mathRowId).have"]?.label, "40/45 questions · 1 attempt")
                XCTAssertEqual(examSink.nodes["\(mathRowId).need"]?.label, "5 new questions · 2 attempts · 16 strands short")
                XCTAssertEqual(examSink.nodes["\(litRowId).need"]?.label, "25 new questions · 2 attempts · 1 strand short")
                XCTAssertEqual(mathSink.nodes["analysis.focus.missingStrands.toggle"]?.label, "Show 16 short strands")
                XCTAssertEqual(strandSink.nodes["analysis.focus.missingStrands.item.0"]?.label, "Hình học: 3/5 questions, 2 more")
                XCTAssertFalse(
                    Self.containsVietnameseDiacritics(examStrings),
                    "English R-23 whole-exam view leaked Vietnamese text: \(examStrings)"
                )
            }
        }
    }

    private func englishPreliminaryCommentaryOutput() -> AiOutput<AnalysisCommentaryContent> {
        let content = AnalysisCommentaryContent(
            summary: "Preliminary commentary based on 1 attempt: you answered 9/17 questions correctly (53%), completed 15/17, and left 2 blank. Limits went well while Arithmetic Progression had more mistakes.",
            priorities: [],
            strengths: [],
            notEnoughData: AnalysisCommentaryNotEnoughData(
                whatIsMissing: "28 more new questions and 2 more attempts are needed for an official Mathematics evaluation.",
                recommendedNextStep: "Complete 2 more full Mathematics attempts."
            ),
            trend: nil,
            preliminary: true,
            preliminaryNotes: [
                AnalysisCommentaryPreliminaryNote(
                    targetKind: .topic,
                    targetId: "00000000-0000-7000-8300-000000000102",
                    targetName: "Arithmetic Progression",
                    group: .lower,
                    focus: "Arithmetic Progression had the lowest early result in this attempt.",
                    evidence: "2/6 correct (33%), 4 wrong, across 1 attempt",
                    observation: #"Mistakes occurred when finding the general term \(u_n = u_1 + (n - 1)d\)."#,
                    nextAction: "Review the 4 incorrect questions from this attempt, then complete another Mathematics test."
                ),
                AnalysisCommentaryPreliminaryNote(
                    targetKind: .topic,
                    targetId: "00000000-0000-7000-8300-000000000103",
                    targetName: "Limits",
                    group: .higher,
                    focus: "Limits had the highest early accuracy in this attempt.",
                    evidence: "5/6 correct (83%), 1 wrong, across 1 attempt",
                    observation: "Sequence limit questions were all correct; the single mistake was on a one-sided function limit.",
                    nextAction: "Keep practicing steadily and pay attention to one-sided limits."
                )
            ]
        )
        return AiOutput(
            id: "a3b2c1d0-0000-4000-8000-000000000301",
            createdAt: FlexibleISO8601DateTranscoder.parse("2026-12-11T03:15:00Z"),
            createdAtRaw: "2026-12-11T03:15:00Z",
            content: content,
            underReview: false
        )
    }

    private func mixedStandardCommentaryOutput(locale: AppLocale) -> AiOutput<AnalysisCommentaryContent> {
        let content: AnalysisCommentaryContent = locale == .en
            ? AnalysisCommentaryContent(
                summary: "Mathematics has enough data for an official review, while English has early results.",
                priorities: [
                    AnalysisCommentaryPriority(
                        targetKind: .topic,
                        targetId: "00000000-0000-7000-8300-000000000102",
                        focus: "Arithmetic Progression",
                        evidence: "10/25 correct across 3 attempts.",
                        observation: "Miscounts the step index.",
                        whyPriority: "Marked Needs work in Mathematics.",
                        nextAction: "Write out the formula before substituting.",
                        selfCheck: "Verify the 5th term with d = 3."
                    )
                ],
                strengths: [],
                notEnoughData: nil,
                trend: "Across 4 attempts, accuracy moved up by +12 percentage points.",
                preliminary: false,
                preliminaryNotes: [
                    AnalysisCommentaryPreliminaryNote(
                        targetKind: .subject,
                        targetId: "00000000-0000-7000-8200-000000000203",
                        targetName: "English",
                        group: .lower,
                        focus: "Early results for English.",
                        evidence: "4/10 correct (40%), 6 wrong, across 1 attempt",
                        observation: "Most mistakes were in reading comprehension.",
                        nextAction: "Complete 2 more attempts including English."
                    )
                ]
            )
            : AnalysisCommentaryContent(
                summary: "Môn Toán học đã đủ dữ liệu đánh giá chính thức, còn môn Tiếng Anh mới có kết quả bước đầu.",
                priorities: [
                    AnalysisCommentaryPriority(
                        targetKind: .topic,
                        targetId: "00000000-0000-7000-8300-000000000102",
                        focus: "Cấp số cộng",
                        evidence: "Đúng 10/25 câu qua 3 lượt làm.",
                        observation: "Hay nhầm chỉ số số hạng.",
                        whyPriority: "Thuộc nhãn Cần củng cố ở môn Toán học.",
                        nextAction: "Viết rõ công thức trước khi thay số.",
                        selfCheck: "Kiểm lại số hạng thứ 5 với d = 3."
                    )
                ],
                strengths: [],
                notEnoughData: nil,
                trend: "Qua 4 lượt làm, tỷ lệ đúng tăng +12 điểm %.",
                preliminary: false,
                preliminaryNotes: [
                    AnalysisCommentaryPreliminaryNote(
                        targetKind: .subject,
                        targetId: "00000000-0000-7000-8200-000000000203",
                        targetName: "Tiếng Anh",
                        group: .lower,
                        focus: "Kết quả bước đầu môn Tiếng Anh.",
                        evidence: "Đúng 4/10 câu (40%), sai 6 câu, qua 1 lượt làm",
                        observation: "Sai chủ yếu ở phần đọc hiểu.",
                        nextAction: "Làm thêm 2 lượt có môn Tiếng Anh."
                    )
                ]
            )

        return AiOutput(
            id: "a3b2c1d0-0000-4000-8000-000000000302",
            createdAt: FlexibleISO8601DateTranscoder.parse("2026-12-11T03:20:00Z"),
            createdAtRaw: "2026-12-11T03:20:00Z",
            content: content,
            underReview: false
        )
    }

    func testCr3PreliminaryAndMixedCommentarySnapshotsInLightDarkViAndEn() throws {
        let notEnoughModel = try decodeAnalysisFixture("practice-analysis-200-not-enough.json")
        let subjectEnoughModel = try decodeCr1Analysis("subject-enough.json")
        let viPreliminaryOutput = try decodeCr1Commentary("commentary-v3-preliminary.json")
        let commentaryV2 = try decodeCr1Commentary("commentary-v2.json")
        let commentarySize = CGSize(width: 390, height: 1500)

        for locale in [AppLocale.vi, AppLocale.en] {
            let preliminaryOutput = locale == .vi ? viPreliminaryOutput : englishPreliminaryCommentaryOutput()
            let vmPreliminary = AnalysisViewModel(api: StubAnalysisAPI())
            vmPreliminary.setStateForTesting(
                AnalysisViewState(
                    loadState: .loaded(value: notEnoughModel, stale: false),
                    selectedKindCode: "HSA",
                    selectedSubjectItemId: nil,
                    selectedRange: .d90,
                    commentaryState: .ready(output: preliminaryOutput)
                )
            )
            let preliminaryScreen = AnalysisScreen(
                viewModel: vmPreliminary,
                locale: locale,
                showsNavigationTitle: false,
                autoLoadOnAppear: false,
                fixedContentWidth: 310,
                onOpenPrepare: { _ in },
                onOpenReviewItem: { _, _ in },
                onOpenStorefront: { _ in }
            )

            let prelimLight = try captureSnapshot(
                name: "cr3-commentary-preliminary-\(locale.rawValue)-light",
                view: preliminaryScreen,
                size: commentarySize,
                style: .light,
                palette: .defaultLight,
                statusPalette: .light
            )
            let prelimDark = try captureSnapshot(
                name: "cr3-commentary-preliminary-\(locale.rawValue)-dark",
                view: preliminaryScreen,
                size: commentarySize,
                style: .dark,
                palette: .defaultDark,
                statusPalette: .dark
            )
            XCTAssertNotEqual(prelimLight.png, prelimDark.png)

            let pSink = prelimLight.sink
            let badgeNode = try XCTUnwrap(pSink.nodes["analysis.commentary.preliminaryBadge"])
            XCTAssertEqual(badgeNode.value, "neutral")
            let subtitleNode = try XCTUnwrap(pSink.nodes["analysis.commentary.preliminarySubtitle"])
            let summaryNode = try XCTUnwrap(pSink.nodes["analysis.commentary.summary"])
            let headingNode = try XCTUnwrap(pSink.nodes["analysis.commentary.preliminaryNotesHeading"])
            let note0Title = try XCTUnwrap(pSink.nodes["analysis.commentary.preliminaryNote.0.targetName"])
            let note0Focus = try XCTUnwrap(pSink.nodes["analysis.commentary.preliminaryNote.0.focus"])
            let note0Evidence = try XCTUnwrap(pSink.nodes["analysis.commentary.preliminaryNote.0.evidence"])
            let note0Observation = try XCTUnwrap(pSink.nodes["analysis.commentary.preliminaryNote.0.observation"])
            let note0NextAction = try XCTUnwrap(pSink.nodes["analysis.commentary.preliminaryNote.0.nextAction"])
            let note1Title = try XCTUnwrap(pSink.nodes["analysis.commentary.preliminaryNote.1.targetName"])
            let note1Evidence = try XCTUnwrap(pSink.nodes["analysis.commentary.preliminaryNote.1.evidence"])
            let missingNode = try XCTUnwrap(pSink.nodes["analysis.commentary.whatIsMissing"])

            XCTAssertFalse(note0Focus.label.isEmpty)
            XCTAssertLessThan(subtitleNode.frame.minY, summaryNode.frame.minY)
            XCTAssertLessThan(summaryNode.frame.minY, headingNode.frame.minY)
            XCTAssertLessThan(headingNode.frame.minY, note0Title.frame.minY)
            XCTAssertLessThan(note0Title.frame.minY, note1Title.frame.minY)
            XCTAssertLessThan(note1Title.frame.minY, missingNode.frame.minY)

            if locale == .vi {
                XCTAssertEqual(badgeNode.label, "Sơ bộ")
                XCTAssertEqual(subtitleNode.label, "Dựa trên kết quả đã làm, chưa đủ dữ liệu để đánh giá chính thức.")
                XCTAssertEqual(headingNode.label, "Nhận xét sơ bộ")
                XCTAssertEqual(note0Title.label, "Cấp số cộng")
                XCTAssertEqual(note0Evidence.label, "Kết quả: Đúng 2/6 câu (33%), sai 4 câu, qua 1 lượt làm")
                XCTAssertTrue(note0Observation.label.hasPrefix("Quan sát: "))
                XCTAssertTrue(note0NextAction.label.hasPrefix("Nên làm: "))
                XCTAssertEqual(note1Title.label, "Giới hạn")
                XCTAssertEqual(note1Evidence.label, "Kết quả: Đúng 5/6 câu (83%), sai 1 câu, qua 1 lượt làm")
            } else {
                XCTAssertEqual(badgeNode.label, "Preliminary")
                XCTAssertEqual(subtitleNode.label, "Based on your results so far; not enough data for a full evaluation yet.")
                XCTAssertEqual(headingNode.label, "Preliminary notes")
                XCTAssertEqual(note0Title.label, "Arithmetic Progression")
                XCTAssertEqual(note0Evidence.label, "Result: 2/6 correct (33%), 4 wrong, across 1 attempt")
                XCTAssertTrue(note0Observation.label.hasPrefix("Observation: "))
                XCTAssertTrue(note0NextAction.label.hasPrefix("Next step: "))
                XCTAssertEqual(note1Title.label, "Limits")
                let commentaryStrings = pSink.nodes
                    .filter { $0.key.hasPrefix("analysis.commentary.") }
                    .map(\.value.label)
                    .joined(separator: " ")
                XCTAssertFalse(
                    Self.containsVietnameseDiacritics(commentaryStrings),
                    "English preliminary commentary leaked Vietnamese text: \(commentaryStrings)"
                )
            }

            let vmMixed = AnalysisViewModel(api: StubAnalysisAPI())
            vmMixed.setStateForTesting(
                AnalysisViewState(
                    loadState: .loaded(value: subjectEnoughModel, stale: false),
                    selectedKindCode: "HSA",
                    selectedSubjectItemId: "00000000-0000-7000-8200-000000000201",
                    selectedRange: .d90,
                    commentaryState: .ready(output: mixedStandardCommentaryOutput(locale: locale))
                )
            )
            let mixedScreen = AnalysisScreen(
                viewModel: vmMixed,
                locale: locale,
                showsNavigationTitle: false,
                autoLoadOnAppear: false,
                fixedContentWidth: 310,
                onOpenPrepare: { _ in },
                onOpenReviewItem: { _, _ in },
                onOpenStorefront: { _ in }
            )

            let mixedLight = try captureSnapshot(
                name: "cr3-commentary-mixed-\(locale.rawValue)-light",
                view: mixedScreen,
                size: CGSize(width: 390, height: 1800),
                style: .light,
                palette: .defaultLight,
                statusPalette: .light
            )
            let mixedDark = try captureSnapshot(
                name: "cr3-commentary-mixed-\(locale.rawValue)-dark",
                view: mixedScreen,
                size: CGSize(width: 390, height: 1800),
                style: .dark,
                palette: .defaultDark,
                statusPalette: .dark
            )
            XCTAssertNotEqual(mixedLight.png, mixedDark.png)

            let mSink = mixedLight.sink
            XCTAssertNil(mSink.nodes["analysis.commentary.preliminaryBadge"])
            XCTAssertNil(mSink.nodes["analysis.commentary.preliminarySubtitle"])
            let mixedSummary = try XCTUnwrap(mSink.nodes["analysis.commentary.summary"])
            let mixedPriority = try XCTUnwrap(mSink.nodes["analysis.commentary.priority.0.focus"])
            let mixedNotesHeading = try XCTUnwrap(mSink.nodes["analysis.commentary.preliminaryNotesHeading"])
            let mixedNoteTitle = try XCTUnwrap(mSink.nodes["analysis.commentary.preliminaryNote.0.targetName"])
            let mixedTrend = try XCTUnwrap(mSink.nodes["analysis.commentary.trend"])

            XCTAssertLessThan(mixedSummary.frame.minY, mixedPriority.frame.minY)
            XCTAssertLessThan(mixedPriority.frame.minY, mixedNotesHeading.frame.minY)
            XCTAssertLessThan(mixedNotesHeading.frame.minY, mixedNoteTitle.frame.minY)
            XCTAssertLessThan(mixedNoteTitle.frame.minY, mixedTrend.frame.minY)
        }

        let vmUpdatingOld = AnalysisViewModel(api: StubAnalysisAPI())
        vmUpdatingOld.setStateForTesting(
            AnalysisViewState(
                loadState: .loaded(value: subjectEnoughModel, stale: false),
                selectedKindCode: "HSA",
                selectedSubjectItemId: "00000000-0000-7000-8200-000000000201",
                selectedRange: .d90,
                commentaryState: .generating(previous: commentaryV2)
            )
        )
        let updatingOldShot = try captureSnapshot(
            name: "cr3-commentary-updating-previous-vi-light",
            view: AnalysisScreen(
                viewModel: vmUpdatingOld,
                locale: .vi,
                showsNavigationTitle: false,
                autoLoadOnAppear: false,
                fixedContentWidth: 310,
                onOpenPrepare: { _ in },
                onOpenReviewItem: { _, _ in },
                onOpenStorefront: { _ in }
            ),
            size: commentarySize,
            style: .light,
            palette: .defaultLight,
            statusPalette: .light
        )
        XCTAssertNil(updatingOldShot.sink.nodes["analysis.commentary.preliminaryBadge"])
        XCTAssertNil(updatingOldShot.sink.nodes["analysis.commentary.preliminarySubtitle"])
        XCTAssertNotNil(updatingOldShot.sink.nodes["analysis.commentary.updatingBadge"])
    }

    private func captureSnapshot<V: View>(
        name: String,
        view: V,
        size: CGSize? = nil,
        style: UIUserInterfaceStyle,
        palette: BrandPalette,
        statusPalette: StatusPalette
    ) throws -> (png: Data, sink: ResultInspectionSink) {
        let targetSize = size ?? iphoneSize
        let sink = ResultInspectionSink()
        let wrapped = view
            .background(palette.bgPageColor)
            .environment(\.brandPalette, palette)
            .environment(\.statusPalette, statusPalette)
            .environment(\.shellWidth, .narrow)
            .environment(\.resultInspector, sink)

        let (window, controller) = HostedViewInspector.host(
            wrapped,
            size: targetSize,
            style: style,
            sizeClass: .compact,
            settleSeconds: 0.12
        )
        defer { window.isHidden = true }

        let scrollViews = RecoveryViewTestHelper.findViews(ofType: UIScrollView.self, in: controller.view)
        for scrollView in scrollViews where scrollView.contentSize.width > 0 {
            XCTAssertLessThanOrEqual(
                scrollView.contentSize.width,
                targetSize.width + 1.0,
                "\(name) overflowed horizontally: \(scrollView.contentSize.width) > \(targetSize.width)"
            )
        }

        let (image, png) = try HostedViewInspector.renderPNG(window: window, size: targetSize)
        XCTAssertGreaterThan(png.count, 2048, "Snapshot \(name) unexpectedly empty")

        let attachment = XCTAttachment(image: image)
        attachment.name = "\(name).png"
        attachment.lifetime = .keepAlways
        add(attachment)

        writeSnapshotIfConfigured(png: png, name: name)
        return (png, sink)
    }

    private func writeSnapshotIfConfigured(png: Data, name: String) {
        let env = ProcessInfo.processInfo.environment
        let outputDir = [env["TEST_RUNNER_THI360_SNAPSHOT_DIR"], env["THI360_SNAPSHOT_DIR"]]
            .compactMap { $0?.trimmingCharacters(in: .whitespacesAndNewlines) }
            .first(where: { !$0.isEmpty })
        guard let outputDir else { return }
        let dirURL = URL(fileURLWithPath: outputDir, isDirectory: true)
        try? FileManager.default.createDirectory(at: dirURL, withIntermediateDirectories: true)
        try? png.write(to: dirURL.appendingPathComponent("\(name).png"))
    }

    private static func containsVietnameseDiacritics(_ text: String) -> Bool {
        let vietnameseChars = CharacterSet(
            charactersIn: "ăâđêôơưĂÂĐÊÔƠƯáàảãạấầẩẫậắằẳẵặéèẻẽẹếềểễệíìỉĩịóòỏõọốồổỗộớờởỡợúùủũụứừửữựýỳỷỹỵÁÀẢÃẠẤẦẨẪẬẮẰẲẴẶÉÈẺẼẸẾỀỂỄỆÍÌỈĨỊÓÒỎÕỌỐỒỔỖỘỚỜỞỠỢÚÙỦŨỤỨỪỬỮỰÝỲỶỸỴ"
        )
        return text.unicodeScalars.contains(where: { vietnameseChars.contains($0) })
    }
}
