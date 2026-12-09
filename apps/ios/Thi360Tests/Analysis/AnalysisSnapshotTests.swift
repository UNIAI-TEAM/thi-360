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
                XCTAssertEqual(sink.nodes["commentary.generating.generatingLabel"]?.label, "Đang tạo…")
                XCTAssertEqual(sink.nodes["commentary.updating.updatingBadge"]?.label, "Đang cập nhật")
                XCTAssertEqual(sink.nodes["commentary.failed.serviceErrorLabel"]?.label, "Lỗi dịch vụ")
                XCTAssertEqual(sink.nodes["commentary.failed-with-previous.updateFailedBadge"]?.label, "Không cập nhật được")
                XCTAssertEqual(sink.nodes["commentary.outdated-create.updatingBadge"]?.label, "Đang cập nhật")
                XCTAssertNil(sink.nodes["commentary.outdated-none.updatingBadge"])
                XCTAssertEqual(sink.nodes["commentary.paused.pausedTitle"]?.label, "Tính năng AI tạm ngưng")
                XCTAssertEqual(sink.nodes["commentary.no-benefit.noBenefitTitle"]?.label, "Chưa có quyền dùng AI")
                XCTAssertEqual(sink.nodes["commentary.not-enough-data.notEnoughDataTitle"]?.label, "Chưa đủ dữ liệu")
            } else {
                XCTAssertEqual(sink.nodes["commentary.generating.generatingLabel"]?.label, "Generating…")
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
