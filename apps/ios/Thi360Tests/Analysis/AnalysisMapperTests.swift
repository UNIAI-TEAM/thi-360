import Foundation
import SwiftUI
import XCTest
@testable import Thi360

@MainActor
final class AnalysisMapperTests: XCTestCase {
    private func makeStack(locale: AppLocale = .vi) -> (AnalysisAPI, ContractFakeTransport) {
        let transport = ContractFakeTransport()
        let tokenStore = InMemoryTokenStore(initialTokens: AccountTestFactory.sampleTokens())
        let apiClient = MobileAPIClient(
            serverURL: URL(string: "https://api.thi360.test")!,
            tokenStore: tokenStore,
            transport: transport,
            localeProvider: { locale }
        )
        return (AnalysisAPI(apiClient: apiClient), transport)
    }

    func testExamAndSubjectFixturesMatchWebMetricsLabelsAc47eProgressAndMilestones() async throws {
        let (api, transport) = makeStack()
        let examData = try ContractFixtureLoader.loadApiFixture("practice-analysis-200-exam.json")
        let subjectData = try ContractFixtureLoader.loadApiFixture("practice-analysis-200-subject.json")

        transport.registerJSON(method: .get, path: "/api/v1/me/practice-analysis", statusCode: 200, data: examData)
        let exam = try await api.getPracticeAnalysis(kind: "HSA", subjectItemId: nil, range: .d90)

        XCTAssertEqual(exam.filters.selectedKindCode, "HSA")
        XCTAssertNil(exam.filters.selectedSubjectItemId)
        XCTAssertEqual(exam.filters.selectedRange, .d90)
        XCTAssertTrue(exam.isWholeExamScope)
        XCTAssertEqual(exam.summary.attemptCount, 6)
        XCTAssertEqual(exam.summary.answeredCount, 140)
        XCTAssertEqual(exam.summary.countableCount, 151)
        XCTAssertEqual(AnalysisFormat.formatPercent(exam.summary.completionRate, locale: .vi), "92,7%")
        XCTAssertEqual(AnalysisFormat.formatPercent(exam.summary.completionRate, locale: .en), "92.7%")
        XCTAssertEqual(AnalysisFormat.formatPercent(exam.summary.accuracyRate, locale: .vi), "48,6%")
        XCTAssertEqual(
            AnalysisFormat.summaryHeadline(model: exam, locale: .vi),
            "Tổng hợp từ 6 lượt HSA · 140/151 câu đã trả lời · Hoàn thành 92,7%"
        )

        let focusEntries = AnalysisFocusDisplayBuilder.build(
            focusItems: exam.focusItems,
            isWholeExamScope: true,
            locale: .vi
        )
        XCTAssertEqual(focusEntries.count, 2)
        guard case let .standalone(litItem) = focusEntries[0] else {
            return XCTFail("Expected Literature subject focus item first")
        }
        XCTAssertEqual(litItem.kind, .subject)
        XCTAssertEqual(litItem.subjectCode, "VAN")
        XCTAssertEqual(litItem.label.code, .needsWork)
        XCTAssertEqual(litItem.suggestions, .storefront(kindCode: "HSA"))

        guard case let .subjectTopicGroup(subjectItemId, subjectName, topics) = focusEntries[1] else {
            return XCTFail("Expected Math topic group under neutral subject header (AC-47e)")
        }
        XCTAssertEqual(subjectItemId, "00000000-0000-7000-8200-000000000201")
        XCTAssertEqual(subjectName, "Toán học")
        XCTAssertEqual(topics.count, 1)
        XCTAssertEqual(topics[0].topicNameVi, "Cấp số cộng")
        XCTAssertEqual(topics[0].subjectLabelCode, .neutral)
        XCTAssertEqual(topics[0].label.code, .needsWork)
        guard case let .exams(mathSuggestions) = topics[0].suggestions else {
            return XCTFail("Expected EXAMS suggestions for Cấp số cộng")
        }
        XCTAssertEqual(mathSuggestions.count, 3)
        XCTAssertEqual(mathSuggestions[0].entitlementId, "01a25ca3-ef42-7b6b-b997-c1bd86ec17d1")
        XCTAssertEqual(mathSuggestions[0].scope, .subject)
        XCTAssertEqual(mathSuggestions[2].scope, .full)

        XCTAssertEqual(exam.strengthItems.count, 1)
        XCTAssertEqual(exam.strengthItems[0].topicNameVi, "Hàm số")
        XCTAssertEqual(exam.strengthItems[0].correctCount, 22)
        XCTAssertEqual(exam.strengthItems[0].sampleQuestionCount, 25)

        XCTAssertEqual(exam.progress.count, 6)
        XCTAssertEqual(exam.progress.filter(\.isPlottable).count, 5)
        let unplotted = try XCTUnwrap(exam.progress.first(where: { !$0.isPlottable }))
        XCTAssertTrue(unplotted.noAnsweredItems)
        XCTAssertNil(unplotted.accuracyRate)
        XCTAssertEqual(AnalysisFormat.formatPercent(unplotted.accuracyRate, locale: .vi), "—")
        XCTAssertEqual(AnalysisFormat.formatShortDate(unplotted.finishedAt), "01/12")

        let milestonePoint = try XCTUnwrap(exam.progress.first(where: { !$0.milestones.isEmpty }))
        XCTAssertEqual(AnalysisFormat.formatShortDate(milestonePoint.finishedAt), "20/11")
        XCTAssertEqual(milestonePoint.milestones.count, 2)
        XCTAssertEqual(milestonePoint.milestones[0].targetCode, "TOAN")
        XCTAssertEqual(milestonePoint.milestones[0].fromLabel, .notEnough)
        XCTAssertEqual(milestonePoint.milestones[0].toLabel, .neutral)
        XCTAssertEqual(milestonePoint.milestones[1].targetCode, "VAN")
        XCTAssertEqual(milestonePoint.milestones[1].toLabel, .needsWork)

        transport.registerJSON(method: .get, path: "/api/v1/me/practice-analysis", statusCode: 200, data: subjectData)
        let subject = try await api.getPracticeAnalysis(
            kind: "HSA",
            subjectItemId: "00000000-0000-7000-8200-000000000201",
            range: .d90
        )
        XCTAssertFalse(subject.isWholeExamScope)
        XCTAssertEqual(subject.summary.attemptCount, 4)
        XCTAssertEqual(subject.scopeLabel?.code, .neutral)
        XCTAssertEqual(subject.topicStats.count, 3)
        XCTAssertEqual(
            AnalysisFormat.summaryHeadline(model: subject, locale: .vi),
            "Tổng hợp từ 4 lượt có môn Toán học · 75/86 câu đã trả lời · Hoàn thành 87,2%"
        )

        let subjectMilestonePoint = try XCTUnwrap(subject.progress.first(where: { !$0.topicMilestones.isEmpty }))
        let cscMilestones = subjectMilestonePoint.activeMilestones(selectedTopicId: "00000000-0000-7000-8300-000000000102")
        XCTAssertEqual(cscMilestones.count, 1)
        XCTAssertEqual(cscMilestones[0].targetNameVi, "Cấp số cộng")
        XCTAssertEqual(cscMilestones[0].toLabel, .needsWork)
    }

    func testAllAnalysisAndCommentaryContractFixturesDecode() async throws {
        let (api, transport) = makeStack()

        for file in [
            "practice-analysis-200-exam.json",
            "practice-analysis-200-subject.json",
            "practice-analysis-200-not-enough.json",
            "practice-analysis-200-partial.json",
            "practice-analysis-200-no-attempts.json"
        ] {
            let data = try ContractFixtureLoader.loadApiFixture(file)
            transport.registerJSON(method: .get, path: "/api/v1/me/practice-analysis", statusCode: 200, data: data)
            let model = try await api.getPracticeAnalysis(kind: "HSA", subjectItemId: nil, range: .d90)
            if file.contains("no-attempts") {
                XCTAssertTrue(model.isEmpty)
                XCTAssertEqual(model.notices.first?.code, .noScoredAttempts)
            } else if file.contains("partial") {
                XCTAssertEqual(model.notices.first?.code, .partialSubjectsPracticed)
                let viNotice = AnalysisFormat.noticeText(try XCTUnwrap(model.notices.first), locale: .vi)
                XCTAssertEqual(viNotice, "Trong khoảng thời gian này, bạn mới luyện môn Toán học của kỳ thi HSA.")
                let enNotice = AnalysisFormat.noticeText(try XCTUnwrap(model.notices.first), locale: .en)
                XCTAssertEqual(enNotice, "In this time range, you have only practiced Mathematics in HSA.")
            } else if file.contains("not-enough") {
                let firstSubject = try XCTUnwrap(model.subjectStats.first)
                XCTAssertEqual(firstSubject.label.code, .notEnough)
                let reasonVi = AnalysisFormat.missingReasonText(firstSubject.label, locale: .vi)
                XCTAssertEqual(reasonVi, "5/45 câu khác nhau qua 1 lượt, cần thêm 40 câu mới và 2 lượt khác")
            }
        }

        let commentaryCases: [(file: String, verify: (AiBlockState<AnalysisCommentaryContent>) -> Bool)] = [
            ("practice-commentary-200-ready.json", {
                if case let .ready(out) = $0 { return out.content.priorities.count == 1 && out.content.strengths.count == 1 }
                return false
            }),
            ("practice-commentary-200-generating.json", { $0 == .generating(previous: nil) }),
            ("practice-commentary-200-updating.json", {
                if case let .generating(prev) = $0 { return prev != nil }
                return false
            }),
            ("practice-commentary-200-failed.json", { $0 == .failed(failure: .providerUnavailable, previous: nil) }),
            ("practice-commentary-200-failed-with-previous.json", {
                if case let .failed(.providerUnavailable, prev) = $0 { return prev != nil }
                return false
            }),
            ("practice-commentary-200-outdated-create.json", {
                if case let .outdated(_, refresh) = $0 { return refresh == .create }
                return false
            }),
            ("practice-commentary-200-outdated-none.json", {
                if case let .outdated(_, refresh) = $0 { return refresh == .none }
                return false
            }),
            ("practice-commentary-200-paused.json", { $0 == .paused }),
            ("practice-commentary-200-no-benefit.json", { $0 == .noBenefit })
        ]

        for entry in commentaryCases {
            let data = try ContractFixtureLoader.loadApiFixture(entry.file)
            transport.registerJSON(method: .get, path: "/api/v1/me/practice-analysis/commentary", statusCode: 200, data: data)
            let payload = try await api.getCommentary(kind: "HSA", subjectItemId: nil, range: .d90)
            XCTAssertTrue(entry.verify(payload.state), "Unexpected commentary state \(payload.state) for \(entry.file)")
        }
    }

    func testP12SinglePostPerFingerprintAndZeroPostWhenRefreshNoneOrForbidden() async throws {
        let (api, transport) = makeStack()
        let examData = try ContractFixtureLoader.loadApiFixture("practice-analysis-200-exam.json")
        let outdatedCreate = try ContractFixtureLoader.loadApiFixture("practice-commentary-200-outdated-create.json")
        let updating = try ContractFixtureLoader.loadApiFixture("practice-commentary-200-updating.json")
        let ready = try ContractFixtureLoader.loadApiFixture("practice-commentary-200-ready.json")
        let outdatedNone = try ContractFixtureLoader.loadApiFixture("practice-commentary-200-outdated-none.json")

        transport.registerJSON(method: .get, path: "/api/v1/me/practice-analysis", statusCode: 200, data: examData)
        transport.enqueue(
            method: .get,
            path: "/api/v1/me/practice-analysis/commentary",
            handlers: [
                { _ in ContractFakeTransport.jsonResponse(statusCode: 200, data: outdatedCreate) },
                { _ in ContractFakeTransport.jsonResponse(statusCode: 200, data: ready) }
            ]
        )
        transport.registerJSON(method: .post, path: "/api/v1/me/practice-analysis/commentary", statusCode: 200, data: updating)
        transport.registerEmpty(method: .post, path: "/api/v1/me/ai-outputs/f7b3712e-02d1-4799-bde1-2ec51858490f/view", statusCode: 204)

        let vm = AnalysisViewModel(
            api: api,
            pollInterval: .milliseconds(1),
            pollSleep: { _ in }
        )
        await vm.loadNow()

        XCTAssertEqual(
            transport.callCount(method: .post, path: "/api/v1/me/practice-analysis/commentary"),
            1,
            "Outdated{refresh: CREATE} must send exactly one POST for its fingerprint"
        )

        for _ in 0..<20 {
            if case .ready = vm.state.commentaryState { break }
            try await Task.sleep(for: .milliseconds(5))
        }
        guard case let .ready(output) = vm.state.commentaryState else {
            return XCTFail("Expected commentary to settle to Ready after polling, got \(vm.state.commentaryState)")
        }
        XCTAssertEqual(output.id, "f7b3712e-02d1-4799-bde1-2ec51858490f")

        transport.registerJSON(method: .get, path: "/api/v1/me/practice-analysis/commentary", statusCode: 200, data: outdatedCreate)
        await vm.loadNow()
        XCTAssertEqual(
            transport.callCount(method: .post, path: "/api/v1/me/practice-analysis/commentary"),
            1,
            "Same fingerprint in the same screen session must never trigger a second POST"
        )

        let (apiNone, transportNone) = makeStack()
        transportNone.registerJSON(method: .get, path: "/api/v1/me/practice-analysis", statusCode: 200, data: examData)
        transportNone.registerJSON(method: .get, path: "/api/v1/me/practice-analysis/commentary", statusCode: 200, data: outdatedNone)

        let vmNone = AnalysisViewModel(api: apiNone)
        await vmNone.loadNow()
        XCTAssertEqual(transportNone.callCount(method: .post, path: "/api/v1/me/practice-analysis/commentary"), 0)
        if case let .outdated(previous, refresh) = vmNone.state.commentaryState {
            XCTAssertEqual(refresh, .none)
            XCTAssertEqual(previous.id, "f7b3712e-02d1-4799-bde1-2ec51858490f")
        } else {
            XCTFail("Expected .outdated(.none), got \(vmNone.state.commentaryState)")
        }

        let (apiForbidden, transportForbidden) = makeStack()
        let forbiddenData = try ContractFixtureLoader.loadApiFixture("ai-explanation-post-403-no-benefit.json")
        let creatableJSON = Data("""
        {"fingerprint":"fp-creatable-1","locale":"vi","state":{"kind":"Creatable"}}
        """.utf8)
        transportForbidden.registerJSON(method: .get, path: "/api/v1/me/practice-analysis", statusCode: 200, data: examData)
        transportForbidden.registerJSON(method: .get, path: "/api/v1/me/practice-analysis/commentary", statusCode: 200, data: creatableJSON)
        transportForbidden.registerJSON(method: .post, path: "/api/v1/me/practice-analysis/commentary", statusCode: 403, data: forbiddenData)

        let vmForbidden = AnalysisViewModel(api: apiForbidden)
        await vmForbidden.loadNow()
        XCTAssertEqual(vmForbidden.state.currentModel?.summary.attemptCount, 6)
        XCTAssertEqual(vmForbidden.state.commentaryState, .noBenefit)
        XCTAssertEqual(vmForbidden.state.noBenefitErrorCode, "AI_BENEFIT_NOT_INCLUDED")
        XCTAssertEqual(transportForbidden.callCount(method: .post, path: "/api/v1/me/practice-analysis/commentary"), 1)

        vmForbidden.retryCommentary()
        try await Task.sleep(for: .milliseconds(20))
        XCTAssertEqual(
            transportForbidden.callCount(method: .post, path: "/api/v1/me/practice-analysis/commentary"),
            1,
            "After 403 AI_BENEFIT_NOT_INCLUDED, retry must not send another POST"
        )

        let (apiOutdated403, transportOutdated403) = makeStack()
        transportOutdated403.registerJSON(method: .get, path: "/api/v1/me/practice-analysis", statusCode: 200, data: examData)
        transportOutdated403.registerJSON(method: .get, path: "/api/v1/me/practice-analysis/commentary", statusCode: 200, data: outdatedCreate)
        transportOutdated403.registerJSON(method: .post, path: "/api/v1/me/practice-analysis/commentary", statusCode: 403, data: forbiddenData)

        let vmOutdated403 = AnalysisViewModel(api: apiOutdated403)
        await vmOutdated403.loadNow()
        XCTAssertEqual(vmOutdated403.state.noBenefitErrorCode, "AI_BENEFIT_NOT_INCLUDED")
        if case let .outdated(previous, refresh) = vmOutdated403.state.commentaryState {
            XCTAssertEqual(previous.id, "f7b3712e-02d1-4799-bde1-2ec51858490f")
            XCTAssertEqual(refresh, .none)
        } else {
            XCTFail("Expected 403 on Outdated{CREATE} to preserve previous output as Outdated{NONE}, got \(vmOutdated403.state.commentaryState)")
        }
        vmOutdated403.retryCommentary()
        try await Task.sleep(for: .milliseconds(20))
        XCTAssertEqual(
            transportOutdated403.callCount(method: .post, path: "/api/v1/me/practice-analysis/commentary"),
            1,
            "After 403 on Outdated{CREATE}, retry must not send another POST"
        )
    }

    func testStaleGetCannotOverwriteNewerPostDoubleTapSendsSinglePostAndLocaleReloadsCommentary() async throws {
        let examData = try ContractFixtureLoader.loadApiFixture("practice-analysis-200-exam.json")
        let examModel = try JSONDecoder().decode(PracticeAnalysisModel.self, from: examData)

        let viOutput = AiOutput(
            id: "11111111-1111-4111-8111-111111111111",
            createdAt: FlexibleISO8601DateTranscoder.parse("2026-12-09T08:00:00Z"),
            createdAtRaw: "2026-12-09T08:00:00Z",
            content: AnalysisCommentaryContent(summary: "Nhận xét tiếng Việt"),
            underReview: false
        )
        let enOutput = AiOutput(
            id: "22222222-2222-4222-8222-222222222222",
            createdAt: FlexibleISO8601DateTranscoder.parse("2026-12-09T08:05:00Z"),
            createdAtRaw: "2026-12-09T08:05:00Z",
            content: AnalysisCommentaryContent(summary: "English commentary"),
            underReview: false
        )

        final class ControlledAnalysisAPI: AnalysisAPIClient, @unchecked Sendable {
            let model: PracticeAnalysisModel
            let viOutput: AiOutput<AnalysisCommentaryContent>
            let enOutput: AiOutput<AnalysisCommentaryContent>
            var getCallCount = 0
            var postCallCount = 0
            var pendingFirstGet: CheckedContinuation<AnalysisCommentaryPayload, Error>?
            var onFirstGetStarted: (() -> Void)?

            init(
                model: PracticeAnalysisModel,
                viOutput: AiOutput<AnalysisCommentaryContent>,
                enOutput: AiOutput<AnalysisCommentaryContent>
            ) {
                self.model = model
                self.viOutput = viOutput
                self.enOutput = enOutput
            }

            func getPracticeAnalysis(kind: String?, subjectItemId: String?, range: AnalysisRange) async throws -> PracticeAnalysisModel {
                model
            }

            func getCommentary(kind: String, subjectItemId: String?, range: AnalysisRange) async throws -> AnalysisCommentaryPayload {
                getCallCount += 1
                if getCallCount == 1 {
                    return try await withCheckedThrowingContinuation { continuation in
                        pendingFirstGet = continuation
                        onFirstGetStarted?()
                    }
                }
                return AnalysisCommentaryPayload(
                    fingerprint: "fp-en-1",
                    locale: "en",
                    state: .ready(output: enOutput)
                )
            }

            func requestCommentary(kind: String, subjectItemId: String?, range: AnalysisRange) async throws -> AnalysisCommentaryPayload {
                postCallCount += 1
                return AnalysisCommentaryPayload(
                    fingerprint: "fp-vi-1",
                    locale: "vi",
                    state: .ready(output: viOutput)
                )
            }

            func recordOutputView(outputId: String) async throws {}
        }

        let controlled = ControlledAnalysisAPI(model: examModel, viOutput: viOutput, enOutput: enOutput)
        let firstGetStarted = expectation(description: "First GET commentary started")
        controlled.onFirstGetStarted = { firstGetStarted.fulfill() }

        let vm = AnalysisViewModel(api: controlled)
        let loadTask = Task { await vm.loadNow() }
        await fulfillment(of: [firstGetStarted], timeout: 1.0)

        vm.retryCommentary()
        vm.retryCommentary()
        for _ in 0..<20 {
            if case .ready = vm.state.commentaryState { break }
            try await Task.sleep(for: .milliseconds(5))
        }
        XCTAssertEqual(controlled.postCallCount, 1, "Double-tap retryCommentary must send only one POST")
        XCTAssertEqual(vm.state.commentaryState, .ready(output: viOutput))

        controlled.pendingFirstGet?.resume(
            returning: AnalysisCommentaryPayload(
                fingerprint: "fp-stale",
                locale: "vi",
                state: .failed(failure: .providerUnavailable, previous: nil)
            )
        )
        await loadTask.value
        XCTAssertEqual(
            vm.state.commentaryState,
            .ready(output: viOutput),
            "Stale GET returning after newer POST must never overwrite commentary state"
        )

        vm.handleLocaleChanged()
        for _ in 0..<20 {
            if case let .ready(out) = vm.state.commentaryState, out.id == enOutput.id { break }
            try await Task.sleep(for: .milliseconds(5))
        }
        XCTAssertEqual(vm.state.commentaryState, .ready(output: enOutput))
        XCTAssertEqual(vm.state.commentaryLocale, "en")
        XCTAssertEqual(controlled.getCallCount, 2)
    }

    func testSuggestionOpensPrepareAndBasisOpensExactReviewItemAndResultLinkRoutesCorrectly() async throws {
        let (api, transport) = makeStack()
        let examData = try ContractFixtureLoader.loadApiFixture("practice-analysis-200-exam.json")
        let subjectData = try ContractFixtureLoader.loadApiFixture("practice-analysis-200-subject.json")
        let readyData = try ContractFixtureLoader.loadApiFixture("practice-commentary-200-ready.json")

        transport.enqueue(
            method: .get,
            path: "/api/v1/me/practice-analysis",
            handlers: [
                { _ in ContractFakeTransport.jsonResponse(statusCode: 200, data: examData) },
                { _ in ContractFakeTransport.jsonResponse(statusCode: 200, data: subjectData) }
            ]
        )
        transport.registerJSON(method: .get, path: "/api/v1/me/practice-analysis/commentary", statusCode: 200, data: readyData)
        transport.registerEmpty(method: .post, path: "/api/v1/me/ai-outputs/f7b3712e-02d1-4799-bde1-2ec51858490f/view", statusCode: 204)

        let vm = AnalysisViewModel(
            api: api,
            initialTarget: AnalysisRouteTarget(kindCode: "HSA", subjectCode: "TOAN")
        )
        await vm.loadNow()
        XCTAssertEqual(vm.state.selectedKindCode, "HSA")
        XCTAssertEqual(vm.state.selectedSubjectItemId, "00000000-0000-7000-8200-000000000201")
        XCTAssertEqual(vm.state.currentModel?.summary.attemptCount, 4)

        let router = AppRouter(initialDestination: .history)
        var openedStorefrontURL: URL?

        let (window, _, sink, _) = ResultViewTestHelper.host(
            AnalysisScreen(
                viewModel: vm,
                locale: .vi,
                showsNavigationTitle: false,
                autoLoadOnAppear: false,
                fixedContentWidth: 330,
                onOpenPrepare: { router.openPrepare(entitlementId: $0) },
                onOpenReviewItem: { router.openReview(attemptId: $0, focusItemId: $1) },
                onOpenStorefront: { kind in
                    openedStorefrontURL = AnalysisFormat.storefrontURL(
                        webBaseURL: URL(string: "https://thi360.vn")!,
                        kindCode: kind
                    )
                }
            ),
            size: CGSize(width: 390, height: 1800)
        )
        defer { window.isHidden = true }

        let cscTopicId = "00000000-0000-7000-8300-000000000102"
        XCTAssertTrue(sink.performAction(for: "analysis.focus.item.\(cscTopicId).suggestion.0"))
        XCTAssertEqual(
            router.path(for: .history).last,
            .prepare(entitlementId: "01a25ca3-ef42-7b6b-b997-c1bd86ec17d1")
        )

        XCTAssertTrue(sink.performAction(for: "analysis.focus.item.\(cscTopicId).basisPrimary"))
        XCTAssertEqual(
            router.path(for: .history).last,
            .reviewItem(
                attemptId: "d7c58cb3-1aac-456d-8968-587ab38ad094",
                itemId: "3862cee0-0c79-49fd-88c7-2cb8d6ef24e8"
            )
        )

        XCTAssertEqual(
            AnalysisFormat.storefrontURL(webBaseURL: URL(string: "https://thi360.vn")!, kindCode: "HSA").absoluteString,
            "https://thi360.vn/?kind=HSA"
        )
        XCTAssertNil(openedStorefrontURL)

        for _ in 0..<20 {
            if transport.callCount(method: .post, path: "/api/v1/me/ai-outputs/f7b3712e-02d1-4799-bde1-2ec51858490f/view") == 1 {
                break
            }
            try await Task.sleep(for: .milliseconds(10))
        }
        XCTAssertEqual(
            transport.callCount(method: .post, path: "/api/v1/me/ai-outputs/f7b3712e-02d1-4799-bde1-2ec51858490f/view"),
            1,
            "Displaying commentary output in AnalysisScreen must record output view once (P-10)"
        )

        let partA = ReviewPartItem(id: "p1", partId: "p1", partCode: "P1", partName: "Phần 1", ord: 1, state: "CLOSED", pendingReview: false, score: nil, maxScore: nil)
        let partB = ReviewPartItem(id: "p2", partId: "p2", partCode: "P2", partName: "Phần 2", ord: 2, state: "CLOSED", pendingReview: false, score: nil, maxScore: nil)
        let standaloneQ = QuestionItem.singleChoice(
            id: "item-1",
            displayNo: 1,
            points: 1,
            stem: nil,
            optionOrder: nil,
            options: []
        )
        let childQ = QuestionItem.singleChoice(
            id: "item-child-2",
            displayNo: 2,
            points: 1,
            stem: nil,
            optionOrder: nil,
            options: []
        )
        let setQ = QuestionItem.questionSet(
            id: "item-set-parent",
            displayNo: 2,
            points: 2,
            stem: nil,
            passage: "",
            children: [childQ]
        )
        let group1 = ReviewGroup(id: "item-1", partId: "p1", partCode: "P1", displayNo: 1, rangeFrom: nil, rangeTo: nil, outcome: .wrong, item: standaloneQ, studentAnswer: nil, childAnswers: [:], mode: .answering, essayCriteria: [])
        let group2 = ReviewGroup(id: "item-set-parent", partId: "p2", partCode: "P2", displayNo: 2, rangeFrom: 2, rangeTo: 3, outcome: .wrong, item: setQ, studentAnswer: nil, childAnswers: [:], mode: .answering, essayCriteria: [])
        let reviewModel = ReviewModel(attemptId: "att-1", state: .scored, selectedPartCode: "P1", parts: [partA, partB], groups: [group1, group2], resultSummary: nil)

        XCTAssertEqual(
            ReviewFocusLocator.locate(itemId: "item-1", in: reviewModel),
            ReviewFocusLocator.Match(partIndex: 0, groupId: "item-1")
        )
        XCTAssertEqual(
            ReviewFocusLocator.locate(itemId: "item-child-2", in: reviewModel),
            ReviewFocusLocator.Match(partIndex: 1, groupId: "item-set-parent")
        )

        XCTAssertEqual(
            AppRoute.decode(path: "analysis?kind=HSA&subject=TOAN&range=D30"),
            .analysis(AnalysisRouteTarget(kindCode: "HSA", subjectCode: "TOAN", range: .d30))
        )
        XCTAssertEqual(
            AppRoute.decode(path: "review/att-9?item=item-7"),
            .reviewItem(attemptId: "att-9", itemId: "item-7")
        )
    }

    func testResultViewShowsAnalysisLinkForSubjectAndFullAttempts() throws {
        let examOptions = try ResultTestFixtures.decodeCatalogOptions(variant: "exam")
        let subjectOptions = try ResultTestFixtures.decodeCatalogOptions(variant: "subject")
        let (sessionStore, _, _, _) = try SessionTestFactory.makeContractStack(
            initialTokens: AccountTestFactory.sampleTokens()
        )
        let repo = ResultRepository(apiClient: sessionStore.apiClient)

        let subjectResult = try ResultTestFixtures.decodeResult(variant: "scored") { root in
            root["examKindCode"] = "HSA"
            root["scope"] = "SUBJECT"
            root["subjectCode"] = "TOAN"
        }
        let vm = ResultViewModel(attemptId: subjectResult.attemptId, repository: repo)
        vm.setStateForTesting(
            loadState: .loaded(value: subjectResult, stale: false),
            examOptions: examOptions,
            subjectOptions: subjectOptions
        )

        var capturedTarget: AnalysisRouteTarget?
        let (win1, _, sink1, _) = ResultViewTestHelper.host(
            ResultView(
                viewModel: vm,
                locale: .vi,
                onOpenReview: { _ in },
                onContinueAttempt: { _ in },
                onGoMyExams: {},
                onGoHistory: {},
                onOpenAnalysis: { capturedTarget = $0 },
                autoLoadOnAppear: false
            ),
            size: CGSize(width: 390, height: 1400)
        )
        defer { win1.isHidden = true }

        let subjectLinkLabel = try XCTUnwrap(sink1.nodes["result.actions.analysisLink"]?.label)
        XCTAssertTrue(subjectLinkLabel.contains("Xem phân tích môn"), "Unexpected label: \(subjectLinkLabel)")
        XCTAssertTrue(sink1.performAction(for: "result.actions.analysisLink"))
        XCTAssertEqual(capturedTarget, AnalysisRouteTarget(kindCode: "HSA", subjectCode: "TOAN"))

        let fullResult = try ResultTestFixtures.decodeResult(variant: "scored") { root in
            root["examKindCode"] = "HSA"
            root["scope"] = "FULL"
            root.removeValue(forKey: "subjectCode")
        }
        let vmFull = ResultViewModel(attemptId: fullResult.attemptId, repository: repo)
        vmFull.setStateForTesting(
            loadState: .loaded(value: fullResult, stale: false),
            examOptions: examOptions,
            subjectOptions: subjectOptions
        )

        var capturedFullTarget: AnalysisRouteTarget?
        let (win2, _, sink2, _) = ResultViewTestHelper.host(
            ResultView(
                viewModel: vmFull,
                locale: .en,
                onOpenReview: { _ in },
                onContinueAttempt: { _ in },
                onGoMyExams: {},
                onGoHistory: {},
                onOpenAnalysis: { capturedFullTarget = $0 },
                autoLoadOnAppear: false
            ),
            size: CGSize(width: 390, height: 1400)
        )
        defer { win2.isHidden = true }

        let fullLinkLabel = try XCTUnwrap(sink2.nodes["result.actions.analysisLink"]?.label)
        XCTAssertTrue(fullLinkLabel.contains("View") && fullLinkLabel.contains("analysis"), "Unexpected en label: \(fullLinkLabel)")
        XCTAssertTrue(sink2.performAction(for: "result.actions.analysisLink"))
        XCTAssertEqual(capturedFullTarget, AnalysisRouteTarget(kindCode: "HSA"))
    }
}
