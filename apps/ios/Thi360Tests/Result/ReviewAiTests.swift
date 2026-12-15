import os
import Foundation
import SwiftUI
import UIKit
import XCTest
@testable import Thi360

@MainActor
final class ReviewAiTests: XCTestCase {
    private func makeStack(
        attemptId: String,
        configure: (ContractFakeTransport) throws -> Void = { _ in }
    ) throws -> (ReviewViewModel, ContractFakeTransport) {
        let (_, _, transport, preferences) = try SessionTestFactory.makeContractStack(
            initialTokens: AccountTestFactory.sampleTokens(),
            configure: configure
        )
        let tokenStore = InMemoryTokenStore(initialTokens: AccountTestFactory.sampleTokens())
        let apiClient = MobileAPIClient(
            serverURL: URL(string: "https://api.thi360.test")!,
            tokenStore: tokenStore,
            transport: transport,
            localeProvider: { await MainActor.run { preferences.locale } }
        )
        let repo = ResultRepository(
            api: OpenAPIResultAPI(apiClient: apiClient),
            catalogOptionsCache: CatalogOptionsCache(apiClient: apiClient)
        )
        let aiAPI = AiAPI(apiClient: apiClient)
        let vm = ReviewViewModel(
            attemptId: attemptId,
            repository: repo,
            assetSource: ResultViewTestHelper.makeOfflineAssetSource(attemptId: attemptId),
            aiAPI: aiAPI,
            aiPollInterval: .milliseconds(10),
            aiPollSleep: { _ in try await Task.sleep(for: .milliseconds(10)) }
        )
        return (vm, transport)
    }

    private func makeSingleQuestionModel(attemptId: String, itemId: String, outcome: String = "WRONG") throws -> ReviewModel {
        let scoredResult = try ResultTestFixtures.decodeResult(variant: "scored")
        let payload = try ResultTestFixtures.decodeReviewPayload(variant: "full-solution") { root in
            root["attemptId"] = attemptId
            let part: [String: Any] = [
                "partId": "p1",
                "partCode": "P1",
                "partName": "Phần 1",
                "ord": 1,
                "state": "CLOSED",
                "pendingReview": false,
                "score": 10.0,
                "maxScore": 20.0
            ]
            root["parts"] = [part]
            let optA: [String: Any] = ["id": "a", "content": "<p>45</p>"]
            let optB: [String: Any] = ["id": "b", "content": "<p>55</p>"]
            let item: [String: Any] = [
                "itemId": itemId,
                "partId": "p1",
                "partCode": "P1",
                "ord": 1,
                "displayNo": 1,
                "questionType": "SINGLE_CHOICE",
                "content": "<p>Tính tổng 1 đến 10.</p>",
                "body": ["options": [optA, optB]],
                "studentAnswer": ["type": "SINGLE_CHOICE", "optionId": "a"],
                "expectedAnswer": ["expectedOptionIds": ["b"]],
                "solution": "<p>Tổng bằng 55.</p>",
                "outcome": outcome,
                "earnedPoints": 0.0,
                "pointsMax": 1.0
            ]
            root["items"] = [item]
        }
        return ReviewMapper.map(payload, fallbackAttemptId: attemptId, resultSummary: scoredResult)
    }

    func testOpeningReadyExplanationFromWebDoesNotPostCreateAndRecordsViewOnce() async throws {
        let attemptId = "01a25c92-1831-732c-aade-b613509c1d8a"
        let itemId = "01a25c92-1882-774f-b2de-c031ce8a7bfb"
        let outputId = "f4dba1ba-850f-48e6-9a04-0565dd1e6c6f"
        let readyData = try ContractFixtureLoader.loadApiFixture("ai-explanations-200-ready.json")

        let (vm, transport) = try makeStack(attemptId: attemptId) { transport in
            transport.registerJSON(
                method: .get,
                path: "/api/v1/me/attempts/\(attemptId)/ai-explanations",
                statusCode: 200,
                data: readyData
            )
            transport.registerEmpty(
                method: .post,
                path: "/api/v1/me/ai-outputs/\(outputId)/view",
                statusCode: 204
            )
        }
        let model = try makeSingleQuestionModel(attemptId: attemptId, itemId: itemId)
        vm.setModelForTesting(model)
        await vm.refreshAiExplanations()

        let (window, _, sink, _) = ResultViewTestHelper.host(
            ReviewView(
                viewModel: vm,
                locale: .vi,
                onBackToResult: {},
                onGoMyExams: {},
                onGoHistory: {},
                autoLoadOnAppear: false
            ),
            size: CGSize(width: 390, height: 1000),
            settleSeconds: 0.1
        )
        defer { window.isHidden = true }

        let createPath = "/api/v1/me/attempts/\(attemptId)/ai-explanations/\(itemId)"
        let viewPath = "/api/v1/me/ai-outputs/\(outputId)/view"
        let buttonReady = await HostedViewInspector.waitUntil {
            window.layoutIfNeeded()
            return sink.nodes["review.ai.button.\(itemId)"] != nil
        }
        XCTAssertTrue(buttonReady, "Ready AI explanation button must appear")
        XCTAssertNotNil(sink.nodes["review.ai.button.\(itemId)"])
        XCTAssertEqual(transport.callCount(method: .post, path: viewPath), 0)

        vm.toggleAiExplanation(for: itemId)
        let viewRecorded = await HostedViewInspector.waitUntil {
            transport.callCount(method: .post, path: viewPath) == 1
        }
        XCTAssertTrue(viewRecorded, "Opening a ready explanation must record POST /view")

        XCTAssertTrue(vm.isAiExpanded(for: itemId))
        XCTAssertEqual(transport.callCount(method: .post, path: createPath), 0)
        XCTAssertEqual(transport.callCount(method: .post, path: viewPath), 1)

        // Collapse and re-open: no duplicate view or create calls.
        vm.toggleAiExplanation(for: itemId)
        vm.toggleAiExplanation(for: itemId)
        for _ in 0..<4 {
            await Task.yield()
        }
        try await Task.sleep(for: .milliseconds(50))
        XCTAssertEqual(transport.callCount(method: .post, path: viewPath), 1)
        XCTAssertEqual(transport.callCount(method: .post, path: createPath), 0)
    }

    func testNoBenefitHidesButtonAndDirectPost403ShowsNoBenefitWithoutRetry() async throws {
        let attemptId = "01a25c92-1ebf-76e5-be30-29ec777b93c0"
        let itemId = "01a25c92-1ee5-7c95-849c-f128ad21ccdd"
        let noBenefitGet = try ContractFixtureLoader.loadApiFixture("ai-explanations-200-no-benefit.json")
        let noBenefitPost = try ContractFixtureLoader.loadApiFixture("ai-explanation-post-403-no-benefit.json")
        let postPath = "/api/v1/me/attempts/\(attemptId)/ai-explanations/\(itemId)"

        let (vm, transport) = try makeStack(attemptId: attemptId) { transport in
            transport.registerJSON(
                method: .get,
                path: "/api/v1/me/attempts/\(attemptId)/ai-explanations",
                statusCode: 200,
                data: noBenefitGet
            )
            transport.registerJSON(
                method: .post,
                path: postPath,
                statusCode: 403,
                data: noBenefitPost
            )
        }
        let model = try makeSingleQuestionModel(attemptId: attemptId, itemId: itemId)
        vm.setModelForTesting(model)
        await vm.refreshAiExplanations()

        let (winBefore, _, sinkBefore, _) = ResultViewTestHelper.host(
            ReviewView(
                viewModel: vm,
                locale: .vi,
                onBackToResult: {},
                onGoMyExams: {},
                onGoHistory: {},
                autoLoadOnAppear: false
            ),
            size: CGSize(width: 390, height: 900)
        )
        XCTAssertNil(sinkBefore.nodes["review.ai.button.\(itemId)"], "NoBenefit from GET must hide AI button")
        XCTAssertNotNil(sinkBefore.nodes["review.header.subtitle"], "Score remains visible without AI benefit")
        winBefore.isHidden = true

        await vm.requestAiExplanation(for: itemId)
        XCTAssertEqual(vm.aiState(for: itemId), .noBenefit)
        XCTAssertEqual(vm.noBenefitErrorCode(for: itemId), "AI_BENEFIT_NOT_INCLUDED")
        XCTAssertEqual(transport.callCount(method: .post, path: postPath), 1)

        // Calling retry after 403 must be a no-op (zero extra requests).
        vm.retryAiExplanation(for: itemId)
        try await Task.sleep(for: .milliseconds(50))
        XCTAssertEqual(transport.callCount(method: .post, path: postPath), 1)

        let (winAfter, _, sinkAfter, _) = ResultViewTestHelper.host(
            ReviewView(
                viewModel: vm,
                locale: .vi,
                onBackToResult: {},
                onGoMyExams: {},
                onGoHistory: {},
                autoLoadOnAppear: false
            ),
            size: CGSize(width: 390, height: 1100)
        )
        defer { winAfter.isHidden = true }
        XCTAssertEqual(
            sinkAfter.nodes["review.ai.panel.\(itemId).noBenefitTitle"]?.label,
            "Chưa có quyền dùng AI"
        )
        XCTAssertNil(sinkAfter.nodes["review.ai.button.\(itemId)"], "NoBenefit after 403 must not render an AI explanation button")
        XCTAssertNil(sinkAfter.nodes["review.ai.panel.\(itemId).retryButton"])
    }

    func testPausedRendersInlineNoticeWithoutToggleOrCreateButton() throws {
        let attemptId = "att-paused"
        let itemId = "item-paused"
        let model = try makeSingleQuestionModel(attemptId: attemptId, itemId: itemId)
        let (vm, _) = try makeStack(attemptId: attemptId)
        vm.setModelForTesting(model)
        vm.setAiStatesForTesting([itemId: .paused])

        let (window, _, sink, _) = ResultViewTestHelper.host(
            ReviewView(
                viewModel: vm,
                locale: .vi,
                onBackToResult: {},
                onGoMyExams: {},
                onGoHistory: {},
                autoLoadOnAppear: false
            ),
            size: CGSize(width: 390, height: 1100)
        )
        defer { window.isHidden = true }

        XCTAssertNil(sink.nodes["review.ai.button.\(itemId)"], "Paused without output must not show AI explanation button")
        XCTAssertNil(sink.nodes["review.ai.panel.\(itemId).createButton"])
        XCTAssertEqual(sink.nodes["review.ai.panel.\(itemId).pausedTitle"]?.label, "Tính năng AI tạm ngưng")
    }

    func testCreatableToggleSendsSinglePostTransitionsImmediatelyAndRecoversTransientPollError() async throws {
        let attemptId = "01a25c92-1831-732c-aade-b613509c1d8a"
        let itemId = "01a25c92-1882-774f-b2de-c031ce8a7bfb"
        let outputId = "f4dba1ba-850f-48e6-9a04-0565dd1e6c6f"
        let post200 = try ContractFixtureLoader.loadApiFixture("ai-explanation-post-200.json")
        let readyData = try ContractFixtureLoader.loadApiFixture("ai-explanations-200-ready.json")
        let getPath = "/api/v1/me/attempts/\(attemptId)/ai-explanations"
        let postPath = "/api/v1/me/attempts/\(attemptId)/ai-explanations/\(itemId)"
        let viewPath = "/api/v1/me/ai-outputs/\(outputId)/view"

        let pollCounter = OSAllocatedUnfairLock(initialState: 0)
        let (vm, transport) = try makeStack(attemptId: attemptId) { transport in
            transport.registerJSON(method: .post, path: postPath, statusCode: 200, data: post200)
            transport.registerEmpty(method: .post, path: viewPath, statusCode: 204)
            transport.register(method: .get, path: getPath) { _ in
                let call = pollCounter.withLock { count -> Int in
                    count += 1
                    return count
                }
                if call == 1 {
                    throw URLError(.timedOut)
                }
                return ContractFakeTransport.jsonResponse(statusCode: 200, data: readyData)
            }
        }
        let model = try makeSingleQuestionModel(attemptId: attemptId, itemId: itemId)
        vm.setModelForTesting(model)
        vm.setAiStatesForTesting([itemId: .creatable])

        vm.toggleAiExplanation(for: itemId)
        XCTAssertEqual(vm.aiState(for: itemId), .generating(previous: nil))

        // Rapid collapse + re-open while POST is in flight must not enqueue a second POST.
        vm.toggleAiExplanation(for: itemId)
        vm.toggleAiExplanation(for: itemId)

        let becameReady = await HostedViewInspector.waitUntil {
            if case .ready = vm.aiState(for: itemId) { return true }
            return false
        }
        XCTAssertTrue(becameReady, "Expected polling to recover after transient error and reach .ready")

        XCTAssertEqual(transport.callCount(method: .post, path: postPath), 1)
        guard case let .ready(output) = vm.aiState(for: itemId) else {
            return XCTFail("Expected polling to recover after transient error and reach .ready")
        }
        XCTAssertEqual(output.id, outputId)
        let viewRecorded = await HostedViewInspector.waitUntil {
            transport.callCount(method: .post, path: viewPath) == 1
        }
        XCTAssertTrue(viewRecorded, "Transitioning to .ready while expanded must record POST /view")
        XCTAssertEqual(transport.callCount(method: .post, path: viewPath), 1)
    }

    func testExplanationNeverRetainsPreviousOutputOnGeneratingOrFailed() {
        let oldOutput = AiOutput(
            id: "f4dba1ba-850f-48e6-9a04-0565dd1e6c6f",
            createdAt: nil,
            createdAtRaw: "2026-12-09T08:00:00Z",
            content: AiExplanationContent(outcome: .wrong, whyCorrect: "Cũ"),
            underReview: false
        )
        XCTAssertEqual(
            ReviewAiDisplayPolicy.normalizeExplanationState(.generating(previous: oldOutput)),
            .generating(previous: nil)
        )
        XCTAssertEqual(
            ReviewAiDisplayPolicy.normalizeExplanationState(.failed(failure: .timeout, previous: oldOutput)),
            .failed(failure: .timeout, previous: nil)
        )
        XCTAssertEqual(
            ReviewAiDisplayPolicy.normalizeExplanationState(.outdated(previous: oldOutput, refresh: .create)),
            .creatable
        )
        XCTAssertEqual(
            ReviewAiDisplayPolicy.normalizeExplanationState(.outdated(previous: oldOutput, refresh: .none)),
            .paused
        )
    }

    func testQuestionSetEssayAndMediaUnsupportedRulesMatchWeb() throws {
        let attemptId = "att-set-rules"
        let payload = try ResultTestFixtures.decodeReviewPayload(variant: "full-solution") { root in
            root["attemptId"] = attemptId
            let part: [String: Any] = [
                "partId": "p1",
                "partCode": "P1",
                "partName": "Tổng hợp",
                "ord": 1,
                "state": "CLOSED",
                "pendingReview": false,
                "score": 5.0,
                "maxScore": 10.0
            ]
            root["parts"] = [part]

            let opt: [String: Any] = ["id": "o1", "content": "<p>A</p>"]
            let setParent: [String: Any] = [
                "itemId": "set-parent",
                "partId": "p1",
                "partCode": "P1",
                "ord": 1,
                "questionType": "QUESTION_SET",
                "content": "<p>Đề chùm</p>",
                "body": ["passage": "<p>Ngữ liệu chung</p>"],
                "outcome": "PARTIAL",
                "earnedPoints": 1.0,
                "pointsMax": 2.0
            ]
            let childSupported: [String: Any] = [
                "itemId": "child-supported",
                "parentItemId": "set-parent",
                "partId": "p1",
                "partCode": "P1",
                "ord": 2,
                "displayNo": 1,
                "questionType": "SINGLE_CHOICE",
                "content": "<p>Câu con 1</p>",
                "body": ["options": [opt]],
                "solution": "<p>Lời giải câu con 1</p>",
                "outcome": "CORRECT",
                "earnedPoints": 1.0,
                "pointsMax": 1.0
            ]
            let childMediaUnsupported: [String: Any] = [
                "itemId": "child-media-unsupported",
                "parentItemId": "set-parent",
                "partId": "p1",
                "partCode": "P1",
                "ord": 3,
                "displayNo": 2,
                "questionType": "SINGLE_CHOICE",
                "content": "<p>Câu con 2 có tệp không hỗ trợ</p>",
                "body": ["options": [opt]],
                "outcome": "WRONG",
                "earnedPoints": 0.0,
                "pointsMax": 1.0
            ]
            let essayItem: [String: Any] = [
                "itemId": "essay-1",
                "partId": "p1",
                "partCode": "P1",
                "ord": 4,
                "displayNo": 3,
                "questionType": "ESSAY",
                "content": "<p>Câu tự luận</p>",
                "outcome": "CORRECT",
                "earnedPoints": 4.0,
                "pointsMax": 8.0
            ]
            root["items"] = [setParent, childSupported, childMediaUnsupported, essayItem]
        }

        let scoredResult = try ResultTestFixtures.decodeResult(variant: "scored")
        let model = ReviewMapper.map(payload, fallbackAttemptId: attemptId, resultSummary: scoredResult)
        let eligible = ReviewMapper.explanationEligibleItemIds(in: model)
        XCTAssertEqual(eligible, Set(["child-supported", "child-media-unsupported"]))
        XCTAssertFalse(eligible.contains("set-parent"))
        XCTAssertFalse(eligible.contains("essay-1"))

        let (vm, _) = try makeStack(attemptId: attemptId)
        vm.setModelForTesting(model)
        vm.setAiStatesForTesting([
            "set-parent": .creatable,
            "child-supported": .creatable,
            "child-media-unsupported": .mediaUnsupported,
            "essay-1": .creatable
        ])

        let (window, _, sink, qSink) = ResultViewTestHelper.host(
            ReviewView(
                viewModel: vm,
                locale: .vi,
                onBackToResult: {},
                onGoMyExams: {},
                onGoHistory: {},
                autoLoadOnAppear: false
            ),
            size: CGSize(width: 390, height: 2200),
            settleSeconds: 0.12
        )
        defer { window.isHidden = true }

        XCTAssertNil(sink.nodes["review.ai.button.set-parent"], "QUESTION_SET parent must not show AI button")
        XCTAssertNotNil(sink.nodes["review.ai.button.child-supported"], "Supported child must show AI button")
        XCTAssertNil(sink.nodes["review.ai.button.child-media-unsupported"], "Situation-4 child must hide AI button")
        XCTAssertNil(sink.nodes["review.ai.button.essay-1"], "ESSAY item must not show AI button")
        XCTAssertNotNil(qSink.nodes["question.child-supported.outcomeChip"])
        XCTAssertNotNil(qSink.nodes["question.child-media-unsupported.outcomeChip"])
    }

    func testScoreRemainsVisibleWhenAiEndpointFailsAndDuringGenerating() async throws {
        let attemptId = "01a25c92-1831-732c-aade-b613509c1d8a"
        let itemId = "01a25c92-1882-774f-b2de-c031ce8a7bfb"

        let (vm, _) = try makeStack(attemptId: attemptId) { transport in
            transport.registerNetworkError(
                method: .get,
                path: "/api/v1/me/attempts/\(attemptId)/ai-explanations",
                code: .timedOut
            )
        }
        let model = try makeSingleQuestionModel(attemptId: attemptId, itemId: itemId)
        vm.setModelForTesting(model)
        await vm.refreshAiExplanations()

        let (winError, _, sinkError, _) = ResultViewTestHelper.host(
            ReviewView(
                viewModel: vm,
                locale: .vi,
                onBackToResult: {},
                onGoMyExams: {},
                onGoHistory: {},
                autoLoadOnAppear: false
            ),
            size: CGSize(width: 390, height: 900)
        )
        let subtitle = try XCTUnwrap(sinkError.nodes["review.header.subtitle"]?.label)
        XCTAssertTrue(subtitle.contains("Tổng điểm:"))
        winError.isHidden = true

        vm.setAiStatesForTesting(
            [itemId: .generating(previous: nil)],
            expanded: [itemId]
        )
        let (winGen, _, sinkGen, _) = ResultViewTestHelper.host(
            ReviewView(
                viewModel: vm,
                locale: .vi,
                onBackToResult: {},
                onGoMyExams: {},
                onGoHistory: {},
                autoLoadOnAppear: false
            ),
            size: CGSize(width: 390, height: 1100)
        )
        defer { winGen.isHidden = true }
        XCTAssertTrue(try XCTUnwrap(sinkGen.nodes["review.header.subtitle"]?.label).contains("Tổng điểm:"))
        XCTAssertEqual(sinkGen.nodes["review.ai.panel.\(itemId).generatingLabel"]?.label, "AI đang soạn nội dung, chờ trong giây lát…")
    }

    func testReviewWithExpandedExplanationSnapshotLightAndDark() throws {
        let attemptId = "01a25c92-1831-732c-aade-b613509c1d8a"
        let itemId = "01a25c92-1882-774f-b2de-c031ce8a7bfb"
        let model = try makeSingleQuestionModel(attemptId: attemptId, itemId: itemId)
        let (vm, _) = try makeStack(attemptId: attemptId)
        vm.setModelForTesting(model)
        let output = AiOutput(
            id: "f4dba1ba-850f-48e6-9a04-0565dd1e6c6f",
            createdAt: FlexibleISO8601DateTranscoder.parse("2026-12-09T08:00:00Z"),
            createdAtRaw: "2026-12-09T08:00:00Z",
            content: AiExplanationContent(
                outcome: .wrong,
                whyCorrect: #"Áp dụng công thức \(\frac{n(n+1)}{2}\) với \(n = 10\), ta có \(\frac{10 \cdot 11}{2} = 55\)."#,
                whyChosenWrong: "45 là tổng của 9 số nguyên dương đầu tiên, thiếu số hạng thứ 10."
            ),
            underReview: false
        )
        vm.setAiStatesForTesting([itemId: .ready(output: output)], expanded: [itemId])

        let env = ProcessInfo.processInfo.environment
        let outputDir = [env["TEST_RUNNER_THI360_SNAPSHOT_DIR"], env["THI360_SNAPSHOT_DIR"]]
            .compactMap { $0?.trimmingCharacters(in: .whitespacesAndNewlines) }
            .first(where: { !$0.isEmpty })

        for (locale, style, palette, statusPalette, suffix) in [
            (AppLocale.vi, UIUserInterfaceStyle.light, BrandPalette.defaultLight, StatusPalette.light, "vi-light"),
            (AppLocale.vi, UIUserInterfaceStyle.dark, BrandPalette.defaultDark, StatusPalette.dark, "vi-dark"),
            (AppLocale.en, UIUserInterfaceStyle.light, BrandPalette.defaultLight, StatusPalette.light, "en-light"),
            (AppLocale.en, UIUserInterfaceStyle.dark, BrandPalette.defaultDark, StatusPalette.dark, "en-dark")
        ] {
            let size = CGSize(width: 390, height: 1100)
            let (window, _, sink, _) = ResultViewTestHelper.host(
                ReviewView(
                    viewModel: vm,
                    locale: locale,
                    onBackToResult: {},
                    onGoMyExams: {},
                    onGoHistory: {},
                    autoLoadOnAppear: false
                ),
                size: size,
                style: style,
                palette: palette,
                statusPalette: statusPalette,
                settleSeconds: 0.1
            )
            let (_, png) = try HostedViewInspector.renderPNG(window: window, size: size)
            window.isHidden = true
            XCTAssertGreaterThan(png.count, 2048)
            if locale == .vi {
                XCTAssertEqual(sink.nodes["review.ai.button.\(itemId)"]?.label, "AI giải thích")
                XCTAssertEqual(sink.nodes["review.ai.panel.\(itemId).title"]?.label, "Giải thích của AI")
            } else {
                XCTAssertEqual(sink.nodes["review.ai.button.\(itemId)"]?.label, "AI explanation")
                XCTAssertEqual(sink.nodes["review.ai.panel.\(itemId).title"]?.label, "AI explanation")
            }
            if let outputDir {
                let dirURL = URL(fileURLWithPath: outputDir, isDirectory: true)
                try? FileManager.default.createDirectory(at: dirURL, withIntermediateDirectories: true)
                try? png.write(to: dirURL.appendingPathComponent("review-ai-expanded-\(suffix).png"))
            }
        }
    }

    func testRealtimeDilatesReviewAiAnd300sMakeupStopsWithoutTimeout() async throws {
        let attemptId = "01a25c92-1831-732c-aade-b613509c1d8a"
        let itemId = "01a25c92-1882-774f-b2de-c031ce8a7bfb"
        let generatingData = try ContractFixtureLoader.loadApiFixture("ai-explanations-200-generating.json")
        let readyData = try ContractFixtureLoader.loadApiFixture("ai-explanations-200-ready.json")

        let driver = MockSseHubDriver()
        let sseStream = driver.enqueueOpen()
        let hub = RealtimeHub(openStream: driver.makeOpener(), clock: FakeRealtimeClock())
        await hub.setSession(RealtimeSessionContext(accountId: "acc-1", principal: "p1", epoch: 1))
        let preSub = Task {
            let s = await hub.subscribe(topic: .learnerBell, key: nil)
            for await _ in s {}
        }
        defer { preSub.cancel() }
        _ = await waitUntilCondition { driver.openCalls.count == 1 }
        sseStream.send(SseFrame(event: "ready"))
        _ = await waitUntilCondition { await hub.health().isHealthy }

        // Case 1: Matching attempt signal resolves generating explanation immediately; wrong key ignored.
        do {
            let pollClock = FakeRealtimeClock()
            let (_, _, transport, preferences) = try SessionTestFactory.makeContractStack(
                initialTokens: AccountTestFactory.sampleTokens()
            ) { transport in
                transport.enqueue(method: .get, path: "/api/v1/me/attempts/\(attemptId)/ai-explanations", handlers: [
                    { _ in ContractFakeTransport.jsonResponse(statusCode: 200, data: generatingData) },
                    { _ in ContractFakeTransport.jsonResponse(statusCode: 200, data: readyData) }
                ])
            }
            let apiClient = MobileAPIClient(
                serverURL: URL(string: "https://api.thi360.test")!,
                tokenStore: InMemoryTokenStore(initialTokens: AccountTestFactory.sampleTokens()),
                transport: transport,
                localeProvider: { await MainActor.run { preferences.locale } }
            )
            let repo = ResultRepository(api: OpenAPIResultAPI(apiClient: apiClient), catalogOptionsCache: CatalogOptionsCache(apiClient: apiClient))
            let vm = ReviewViewModel(
                attemptId: attemptId,
                repository: repo,
                assetSource: ResultViewTestHelper.makeOfflineAssetSource(attemptId: attemptId),
                aiAPI: AiAPI(apiClient: apiClient),
                aiPollInterval: .seconds(2),
                realtimeHub: hub,
                aiPollClock: pollClock
            )
            vm.setModelForTesting(try makeSingleQuestionModel(attemptId: attemptId, itemId: itemId))
            await vm.refreshAiExplanations()
            await pollClock.waitForWaiter()
            XCTAssertEqual(transport.callCount(method: .get, path: "/api/v1/me/attempts/\(attemptId)/ai-explanations"), 1)

            // Wrong key ignored.
            sseStream.send(SseFrame(event: "attempt", key: "other-attempt"))
            await pollClock.settle()
            XCTAssertEqual(transport.callCount(method: .get, path: "/api/v1/me/attempts/\(attemptId)/ai-explanations"), 1)

            // Matching key wakes immediately -> ready.
            sseStream.send(SseFrame(event: "attempt", key: attemptId))
            let becameReady = await waitUntilCondition {
                await MainActor.run {
                    if case .ready = vm.aiState(for: itemId) { return true }
                    return false
                }
            }
            XCTAssertTrue(becameReady)
            vm.onDisappear()
        }

        // Case 2: Dilated past 300s with still-generating response runs 1 post-300s makeup GET and stops WITHOUT setting .timeout.
        do {
            let pollClock = FakeRealtimeClock()
            let (_, _, transport, preferences) = try SessionTestFactory.makeContractStack(
                initialTokens: AccountTestFactory.sampleTokens()
            ) { transport in
                transport.registerJSON(
                    method: .get,
                    path: "/api/v1/me/attempts/\(attemptId)/ai-explanations",
                    statusCode: 200,
                    data: generatingData
                )
            }
            let apiClient = MobileAPIClient(
                serverURL: URL(string: "https://api.thi360.test")!,
                tokenStore: InMemoryTokenStore(initialTokens: AccountTestFactory.sampleTokens()),
                transport: transport,
                localeProvider: { await MainActor.run { preferences.locale } }
            )
            let repo = ResultRepository(api: OpenAPIResultAPI(apiClient: apiClient), catalogOptionsCache: CatalogOptionsCache(apiClient: apiClient))
            let vm = ReviewViewModel(
                attemptId: attemptId,
                repository: repo,
                assetSource: ResultViewTestHelper.makeOfflineAssetSource(attemptId: attemptId),
                aiAPI: AiAPI(apiClient: apiClient),
                aiPollInterval: .seconds(2),
                realtimeHub: hub,
                aiPollClock: pollClock
            )
            vm.setModelForTesting(try makeSingleQuestionModel(attemptId: attemptId, itemId: itemId))
            await vm.refreshAiExplanations()
            await pollClock.waitForWaiter()

            for step in 1...4 {
                await pollClock.advance(by: .seconds(60))
                await pollClock.waitForWaiter()
                XCTAssertEqual(transport.callCount(method: .get, path: "/api/v1/me/attempts/\(attemptId)/ai-explanations"), 1 + step)
            }
            await pollClock.advance(by: .seconds(60))
            let reached6 = await waitUntilCondition {
                transport.callCount(method: .get, path: "/api/v1/me/attempts/\(attemptId)/ai-explanations") == 6
            }
            XCTAssertTrue(reached6, "Dilated #13 must run 60s safety net and 1 post-300s makeup GET")
            await pollClock.advance(by: .seconds(120))
            XCTAssertEqual(transport.callCount(method: .get, path: "/api/v1/me/attempts/\(attemptId)/ai-explanations"), 6, "Must stop after 300s makeup GET")
            if case .failed(failure: .timeout, _) = vm.aiState(for: itemId) {
                XCTFail("#13 ReviewViewModel must NOT assign .timeout when 300s window expires")
            }
            vm.onDisappear()
        }
    }

    func testReviewAiFallbackAfterHealthyIdleConnectingUnhealthyAndNoTimerShiftOnReconnect() async throws {
        let attemptId = "01a25c92-1831-732c-aade-b613509c1d8b"
        let itemId = "01a25c92-1882-774f-b2de-c031ce8a7bfb"
        let generatingData = try ContractFixtureLoader.loadApiFixture("ai-explanations-200-generating.json")

        let driver = MockSseHubDriver()
        let stream1 = driver.enqueueOpen()
        driver.enqueue { _ in .rejected(statusCode: 503, code: nil) }
        driver.enqueue { _ in .rejected(statusCode: 503, code: nil) }

        let hubClock = FakeRealtimeClock()
        let hub = RealtimeHub(openStream: driver.makeOpener(), clock: hubClock)
        await hub.setSession(RealtimeSessionContext(accountId: "acc-1", principal: "p1", epoch: 1))

        let preSub = Task {
            let s = await hub.subscribe(topic: .learnerBell, key: nil)
            for await _ in s {}
        }
        defer { preSub.cancel() }
        _ = await waitUntilCondition { driver.openCalls.count == 1 }
        stream1.send(SseFrame(event: "ready"))
        _ = await waitUntilCondition { await hub.health().isHealthy }

        let pollClock = FakeRealtimeClock()
        let (_, _, transport, preferences) = try SessionTestFactory.makeContractStack(
            initialTokens: AccountTestFactory.sampleTokens()
        ) { transport in
            transport.registerJSON(
                method: .get,
                path: "/api/v1/me/attempts/\(attemptId)/ai-explanations",
                statusCode: 200,
                data: generatingData
            )
        }
        let apiClient = MobileAPIClient(
            serverURL: URL(string: "https://api.thi360.test")!,
            tokenStore: InMemoryTokenStore(initialTokens: AccountTestFactory.sampleTokens()),
            transport: transport,
            localeProvider: { await MainActor.run { preferences.locale } }
        )
        let repo = ResultRepository(
            api: OpenAPIResultAPI(apiClient: apiClient),
            catalogOptionsCache: CatalogOptionsCache(apiClient: apiClient)
        )
        let vm = ReviewViewModel(
            attemptId: attemptId,
            repository: repo,
            assetSource: ResultViewTestHelper.makeOfflineAssetSource(attemptId: attemptId),
            aiAPI: AiAPI(apiClient: apiClient),
            aiPollInterval: .seconds(2),
            realtimeHub: hub,
            aiPollClock: pollClock
        )
        vm.setModelForTesting(try makeSingleQuestionModel(attemptId: attemptId, itemId: itemId))
        await vm.refreshAiExplanations()
        await pollClock.waitForWaiter()
        let path = "/api/v1/me/attempts/\(attemptId)/ai-explanations"
        XCTAssertEqual(transport.callCount(method: .get, path: path), 1)

        // Healthy -> Idle -> Connecting -> Unhealthy(.error)
        await hub.setForeground(false)
        _ = await waitUntilCondition { await hub.health() == .idle }
        XCTAssertEqual(transport.callCount(method: .get, path: path), 1, "Backgrounding to Idle must not wake 60s timer")

        await hub.setForeground(true)
        let becameUnhealthy = await waitUntilCondition { await hub.health() == .unhealthy(.error) }
        XCTAssertTrue(becameUnhealthy)

        let ranFallback = await waitUntilCondition { transport.callCount(method: .get, path: path) == 2 }
        XCTAssertTrue(ranFallback, "Healthy -> Idle -> Connecting -> Unhealthy must wake out of 60s timer into fallback")
        await pollClock.waitForWaiter()

        // Subsequent Connecting -> Unhealthy must NOT shift or wake the 2s poll timer.
        await hubClock.waitForWaiter()
        await hubClock.advance(by: .seconds(5))
        let attempted3 = await waitUntilCondition { driver.openCalls.count == 3 }
        XCTAssertTrue(attempted3)
        XCTAssertEqual(transport.callCount(method: .get, path: path), 2)

        await pollClock.advance(by: .seconds(2))
        let ranFastCadence = await waitUntilCondition { transport.callCount(method: .get, path: path) == 3 }
        XCTAssertTrue(ranFastCadence, "Fallback poll must resume 2s cadence")
        vm.onDisappear()
    }
}
