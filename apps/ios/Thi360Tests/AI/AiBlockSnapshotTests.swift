import Foundation
import SwiftUI
import UIKit
import XCTest
@testable import Thi360

@MainActor
final class AiBlockSnapshotTests: XCTestCase {
    private let iphoneSize = CGSize(width: 390, height: 844)

    private func sampleOutput(underReview: Bool = false) -> AiOutput<AiExplanationContent> {
        AiOutput(
            id: "f4dba1ba-850f-48e6-9a04-0565dd1e6c6f",
            createdAt: FlexibleISO8601DateTranscoder.parse("2026-12-09T08:00:00Z"),
            createdAtRaw: "2026-12-09T08:00:00Z",
            content: AiExplanationContent(
                outcome: .wrong,
                whyCorrect: #"Áp dụng công thức \(\frac{n(n+1)}{2}\) với \(n = 10\), ta có \(\frac{10 \cdot 11}{2} = 55\)."#,
                whyChosenWrong: "45 là tổng của 9 số nguyên dương đầu tiên, thiếu số hạng thứ 10."
            ),
            underReview: underReview
        )
    }

    func testAllR2StatesAndAppStatusesRenderInLightDarkViAndEn() throws {
        let readyOutput = sampleOutput(underReview: false)
        let underReviewOutput = sampleOutput(underReview: true)

        let blockStates: [(name: String, state: AiBlockState<AiExplanationContent>, showNoBenefit: Bool)] = [
            ("creatable", .creatable, false),
            ("generating", .generating(previous: nil), false),
            ("generating-with-previous", .generating(previous: readyOutput), false),
            ("failed", .failed(failure: .providerUnavailable, previous: nil), false),
            ("failed-with-previous", .failed(failure: .timeout, previous: readyOutput), false),
            ("ready", .ready(output: readyOutput), false),
            ("ready-under-review", .ready(output: underReviewOutput), false),
            ("outdated-create", .outdated(previous: readyOutput, refresh: .create), false),
            ("outdated-none", .outdated(previous: readyOutput, refresh: .none), false),
            ("paused", .paused, false),
            ("no-benefit-card", .noBenefit, true),
            ("not-enough-data", .notEnoughData(reasons: ["Cần thêm 7 câu mới qua ít nhất 2 lượt."]), false)
        ]

        for locale in [AppLocale.vi, AppLocale.en] {
            let galleryView = ScrollView {
                VStack(alignment: .leading, spacing: 14) {
                    ForEach(Array(blockStates.enumerated()), id: \.offset) { _, entry in
                        AiBlockView(
                            state: entry.state,
                            title: AiStrings.text("ai.explanation.title", locale: locale),
                            locale: locale,
                            isOpen: true,
                            showNoBenefitCard: entry.showNoBenefit,
                            probePrefix: "snap.\(entry.name)",
                            onCreate: {},
                            onRetry: {},
                            onReport: { _ in }
                        ) { output in
                            AiExplanationContentView(
                                content: output.content,
                                locale: locale,
                                fixedWidth: 330
                            )
                        }
                    }

                    ForEach(AiAppStatus.allCases, id: \.self) { status in
                        AiAppStatusCardView(
                            status: status,
                            locale: locale,
                            detail: status == .notEnoughData
                                ? (locale == .vi ? "Cần thêm 7 câu mới." : "7 more questions required.")
                                : nil,
                            onRetry: status == .serviceError ? {} : nil
                        )
                    }
                }
                .padding(16)
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity)

            let lightResult = try captureSnapshot(
                name: "ai-block-states-\(locale.rawValue)-light",
                view: galleryView,
                style: .light,
                palette: .defaultLight,
                statusPalette: .light
            )
            let darkResult = try captureSnapshot(
                name: "ai-block-states-\(locale.rawValue)-dark",
                view: galleryView,
                style: .dark,
                palette: .defaultDark,
                statusPalette: .dark
            )
            XCTAssertNotEqual(lightResult.png, darkResult.png, "Light and dark PNG must differ for \(locale.rawValue)")

            let sink = lightResult.sink
            if locale == .vi {
                XCTAssertEqual(sink.nodes["snap.generating.generatingLabel"]?.label, "AI đang soạn nội dung, chờ trong giây lát…")
                XCTAssertEqual(sink.nodes["snap.generating-with-previous.updatingBadge"]?.label, "Đang cập nhật")
                XCTAssertEqual(sink.nodes["snap.failed.serviceErrorLabel"]?.label, "Lỗi dịch vụ")
                XCTAssertEqual(sink.nodes["snap.failed.retryButton"]?.label, "Thử lại")
                XCTAssertEqual(sink.nodes["snap.failed-with-previous.updateFailedBadge"]?.label, "Không cập nhật được")
                XCTAssertEqual(sink.nodes["snap.ready-under-review.underReview"]?.label, "Nội dung câu này đang được kiểm tra lại")
                XCTAssertEqual(sink.nodes["snap.outdated-create.updatingBadge"]?.label, "Đang cập nhật")
                XCTAssertNil(sink.nodes["snap.outdated-none.updatingBadge"])
                XCTAssertEqual(sink.nodes["snap.paused.pausedTitle"]?.label, "Tính năng AI tạm ngưng")
                XCTAssertEqual(sink.nodes["snap.no-benefit-card.noBenefitTitle"]?.label, "Chưa có quyền dùng AI")
                XCTAssertNil(sink.nodes["snap.no-benefit-card.retryButton"])
                XCTAssertEqual(sink.nodes["snap.not-enough-data.notEnoughDataTitle"]?.label, "Chưa đủ dữ liệu")

                XCTAssertEqual(sink.nodes["ai.appStatus.grading.title"]?.label, "Đang chấm")
                XCTAssertEqual(sink.nodes["ai.appStatus.analyzing.title"]?.label, "Đang phân tích")
                XCTAssertEqual(sink.nodes["ai.appStatus.notEnoughData.title"]?.label, "Chưa đủ dữ liệu")
                XCTAssertEqual(sink.nodes["ai.appStatus.noBenefit.title"]?.label, "Chưa có quyền dùng AI")
                XCTAssertEqual(sink.nodes["ai.appStatus.paused.title"]?.label, "Tính năng AI tạm ngưng")
                XCTAssertEqual(sink.nodes["ai.appStatus.serviceError.title"]?.label, "Lỗi dịch vụ")
                XCTAssertNotNil(sink.nodes["ai.appStatus.serviceError.retryButton"])
                XCTAssertNil(sink.nodes["ai.appStatus.noBenefit.retryButton"])
            } else {
                XCTAssertEqual(sink.nodes["snap.generating.generatingLabel"]?.label, "AI is writing this, just a moment…")
                XCTAssertEqual(sink.nodes["snap.generating-with-previous.updatingBadge"]?.label, "Updating")
                XCTAssertEqual(sink.nodes["snap.failed.serviceErrorLabel"]?.label, "Service error")
                XCTAssertEqual(sink.nodes["snap.failed.retryButton"]?.label, "Retry")
                XCTAssertEqual(sink.nodes["snap.failed-with-previous.updateFailedBadge"]?.label, "Could not update")
                XCTAssertEqual(sink.nodes["snap.ready-under-review.underReview"]?.label, "This question's content is currently under review")
                XCTAssertEqual(sink.nodes["snap.paused.pausedTitle"]?.label, "AI features are temporarily paused")
                XCTAssertEqual(sink.nodes["snap.no-benefit-card.noBenefitTitle"]?.label, "No AI access")
                XCTAssertEqual(sink.nodes["snap.not-enough-data.notEnoughDataTitle"]?.label, "Not enough data")

                XCTAssertEqual(sink.nodes["ai.appStatus.grading.title"]?.label, "Grading")
                XCTAssertEqual(sink.nodes["ai.appStatus.analyzing.title"]?.label, "Analyzing")
                XCTAssertEqual(sink.nodes["ai.appStatus.notEnoughData.title"]?.label, "Not enough data")
                XCTAssertEqual(sink.nodes["ai.appStatus.noBenefit.title"]?.label, "No AI access")
                XCTAssertEqual(sink.nodes["ai.appStatus.paused.title"]?.label, "AI features are temporarily paused")
                XCTAssertEqual(sink.nodes["ai.appStatus.serviceError.title"]?.label, "Service error")
            }
        }
    }

    func testHiddenAndMediaUnsupportedDoNotRender() {
        for state in [AiBlockState<AiExplanationContent>.hidden, .mediaUnsupported, .noBenefit] {
            let (window, _, sink, _) = ResultViewTestHelper.host(
                AiBlockView(
                    state: state,
                    title: "Giải thích của AI",
                    locale: .vi,
                    probePrefix: "hidden.block"
                ) { _ in EmptyView() },
                size: CGSize(width: 390, height: 120)
            )
            XCTAssertNil(sink.nodes["hidden.block"])
            window.isHidden = true
        }
    }

    func testSmallPhoneWidthDoesNotOverflowHorizontally() {
        let smallPhone = CGSize(width: 320, height: 700)
        let output = sampleOutput(underReview: true)

        for locale in [AppLocale.vi, AppLocale.en] {
            let view = ScrollView {
                VStack(alignment: .leading, spacing: 12) {
                    AiBlockView(
                        state: .ready(output: output),
                        title: AiStrings.text("ai.explanation.title", locale: locale),
                        locale: locale,
                        probePrefix: "small.ready",
                        onReport: { _ in }
                    ) { item in
                        AiExplanationContentView(
                            content: item.content,
                            locale: locale,
                            fixedWidth: 260
                        )
                    }
                    AiBlockView(
                        state: .failed(failure: .providerUnavailable, previous: output),
                        title: AiStrings.text("ai.explanation.title", locale: locale),
                        locale: locale,
                        probePrefix: "small.failedPrev",
                        onRetry: {},
                        onReport: { _ in }
                    ) { item in
                        AiExplanationContentView(
                            content: item.content,
                            locale: locale,
                            fixedWidth: 260
                        )
                    }
                    AiAppStatusCardView(
                        status: .serviceError,
                        locale: locale,
                        onRetry: {}
                    )
                }
                .padding(12)
            }
            .environment(\.brandPalette, .defaultLight)
            .environment(\.statusPalette, .light)
            .environment(\.shellWidth, .narrow)

            let (window, controller) = HostedViewInspector.host(
                view,
                size: smallPhone,
                style: .light,
                sizeClass: .compact,
                settleSeconds: 0.1
            )
            let scrollViews = RecoveryViewTestHelper.findViews(ofType: UIScrollView.self, in: controller.view)
            for scrollView in scrollViews where scrollView.contentSize.width > 0 {
                XCTAssertLessThanOrEqual(
                    scrollView.contentSize.width,
                    smallPhone.width + 1.0,
                    "Small phone (\(locale.rawValue)) overflowed horizontally: \(scrollView.contentSize.width) > \(smallPhone.width)"
                )
            }
            window.isHidden = true
        }
    }

    private func captureSnapshot<V: View>(
        name: String,
        view: V,
        style: UIUserInterfaceStyle,
        palette: BrandPalette,
        statusPalette: StatusPalette
    ) throws -> (png: Data, sink: ResultInspectionSink) {
        let sink = ResultInspectionSink()
        let wrapped = view
            .background(palette.bgPageColor)
            .environment(\.brandPalette, palette)
            .environment(\.statusPalette, statusPalette)
            .environment(\.shellWidth, .narrow)
            .environment(\.resultInspector, sink)

        let (window, controller) = HostedViewInspector.host(
            wrapped,
            size: iphoneSize,
            style: style,
            sizeClass: .compact,
            settleSeconds: 0.1
        )
        defer { window.isHidden = true }

        let scrollViews = RecoveryViewTestHelper.findViews(ofType: UIScrollView.self, in: controller.view)
        for scrollView in scrollViews where scrollView.contentSize.width > 0 {
            XCTAssertLessThanOrEqual(
                scrollView.contentSize.width,
                iphoneSize.width + 1.0,
                "\(name) overflowed horizontally: \(scrollView.contentSize.width) > \(iphoneSize.width)"
            )
        }

        let (image, png) = try HostedViewInspector.renderPNG(window: window, size: iphoneSize)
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
}
