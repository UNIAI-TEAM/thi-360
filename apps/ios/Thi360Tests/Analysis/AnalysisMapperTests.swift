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
                let summaryVi = try XCTUnwrap(AnalysisFormat.missingSummary(for: firstSubject.label, locale: .vi))
                XCTAssertEqual(summaryVi.haveText, "5/45 câu · 1 lượt làm")
                XCTAssertEqual(summaryVi.needText, "40 câu mới · 2 lượt làm")
                let summaryEn = try XCTUnwrap(AnalysisFormat.missingSummary(for: firstSubject.label, locale: .en))
                XCTAssertEqual(summaryEn.haveText, "5/45 questions · 1 attempt")
                XCTAssertEqual(summaryEn.needText, "40 new questions · 2 attempts")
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

    private func loadCr1Fixture(_ filename: String) throws -> Data {
        let url = ContractFixtureLoader.repoRootURL
            .appendingPathComponent("contracts/fixtures/cr1/\(filename)")
        return try Data(contentsOf: url)
    }

    func testCr1AllAnalysisAndCommentaryFixturesDecodeWithSignedTrendAndLegacyCompatibility() throws {
        let decoder = JSONDecoder()

        let subjectEnough = try decoder.decode(PracticeAnalysisModel.self, from: loadCr1Fixture("subject-enough.json"))
        XCTAssertEqual(subjectEnough.ruleVersion, 2)
        XCTAssertEqual(subjectEnough.level?.code, .average)
        XCTAssertEqual(subjectEnough.level?.rate ?? -1, 0.6266666666666667, accuracy: 0.0001)
        XCTAssertEqual(subjectEnough.questionTypeStats.count, 4)
        XCTAssertEqual(subjectEnough.questionTypeStats[1].questionType, "SINGLE_CHOICE")
        XCTAssertEqual(subjectEnough.questionTypeStats[1].level.code, .fair)
        XCTAssertEqual(subjectEnough.questionTypeStats[2].label?.code, .needsWork)
        XCTAssertEqual(subjectEnough.questionTypeStats[3].level.code, .notEnough)
        XCTAssertEqual(subjectEnough.questionTypeStats[3].missingQuestions, 4)
        XCTAssertEqual(subjectEnough.difficultyStats.count, 5)
        XCTAssertEqual(subjectEnough.difficultyStats[1].levelCode, "TH")
        XCTAssertEqual(subjectEnough.difficultyStats[1].level.code, .fair)
        XCTAssertEqual(subjectEnough.difficultyStats[2].level.code, .notEnough)
        XCTAssertEqual(subjectEnough.difficultyStats[4].levelCode, "UNASSIGNED")
        XCTAssertEqual(subjectEnough.stability?.code, .variable)
        XCTAssertEqual(subjectEnough.stability?.stdDevPoints, 11.2)
        XCTAssertEqual(subjectEnough.trend?.code, .improving)
        XCTAssertEqual(subjectEnough.trend?.deltaPoints, 20.0)
        XCTAssertEqual(subjectEnough.focusItems.first?.level?.code, .veryWeak)
        XCTAssertEqual(subjectEnough.focusItems.first?.practicePlan?.kind, .practice)
        XCTAssertEqual(subjectEnough.focusItems.first?.practicePlan?.questionCount, 10)
        XCTAssertEqual(subjectEnough.focusItems.first?.practicePlan?.levelCode, "TH")
        XCTAssertEqual(subjectEnough.focusItems.first?.practicePlan?.questionTypes, ["SHORT_ANSWER"])
        XCTAssertEqual(subjectEnough.strengthItems.first?.level?.code, .good)

        let topicFair = try XCTUnwrap(subjectEnough.topicStats.first)
        XCTAssertEqual(topicFair.level?.code, .fair)
        XCTAssertEqual(
            AnalysisFormat.formatLevelChipText(try XCTUnwrap(topicFair.level), includeInterval: true, locale: .vi),
            "Khá · 72% (khoảng 52–86%)"
        )
        XCTAssertEqual(
            AnalysisFormat.formatPracticePlan(try XCTUnwrap(subjectEnough.focusItems.first?.practicePlan), locale: .vi),
            "10 câu · Thông hiểu · Trả lời ngắn"
        )

        let missingStrand = try decoder.decode(PracticeAnalysisModel.self, from: loadCr1Fixture("subject-missing-strand.json"))
        XCTAssertEqual(missingStrand.level?.code, .average)
        XCTAssertEqual(try XCTUnwrap(missingStrand.level?.rate), 29.0 / 45.0, accuracy: 1e-9)
        XCTAssertEqual(missingStrand.practicePlan?.kind, .fillGap)
        XCTAssertEqual(missingStrand.practicePlan?.missingStrands.first?.name, "Hình học")
        XCTAssertEqual(missingStrand.practicePlan?.missingStrands.first?.missingCount, 2)
        XCTAssertEqual(missingStrand.subjectStats.first?.practiceStatus, .notEnoughSample)
        XCTAssertEqual(missingStrand.stability?.code, .steady)
        XCTAssertEqual(missingStrand.trend?.code, .notEnough)
        XCTAssertNil(missingStrand.trend?.deltaPoints)
        XCTAssertNil(AnalysisFormat.formatPracticePlan(try XCTUnwrap(missingStrand.practicePlan), locale: .vi))
        let strandSummaryVi = try XCTUnwrap(AnalysisFormat.missingSummary(for: try XCTUnwrap(missingStrand.scopeLabel), locale: .vi))
        XCTAssertEqual(strandSummaryVi.haveText, "45/45 câu · 3 lượt làm")
        XCTAssertEqual(strandSummaryVi.needText, "1 mạch chưa đủ")
        XCTAssertTrue(strandSummaryVi.expandsStrandsByDefault)
        XCTAssertEqual(strandSummaryVi.strands.first?.lineText, "Hình học: 3/5 câu, cần thêm 2")

        let coverageUnknown = try decoder.decode(PracticeAnalysisModel.self, from: loadCr1Fixture("subject-coverage-unknown.json"))
        XCTAssertEqual(coverageUnknown.level?.code, .fair)
        XCTAssertEqual(try XCTUnwrap(coverageUnknown.level?.rate), 30.0 / 45.0, accuracy: 1e-9)
        XCTAssertEqual(coverageUnknown.practicePlan?.kind, .fillGap)
        XCTAssertEqual(coverageUnknown.practicePlan?.coverageUnknown, true)
        XCTAssertNil(AnalysisFormat.formatPracticePlan(try XCTUnwrap(coverageUnknown.practicePlan), locale: .vi))
        let coverageSummaryVi = try XCTUnwrap(AnalysisFormat.missingSummary(for: try XCTUnwrap(coverageUnknown.scopeLabel), locale: .vi))
        XCTAssertEqual(coverageSummaryVi.haveText, "45/45 câu · 3 lượt làm")
        XCTAssertEqual(coverageSummaryVi.needText, "chưa xác định được độ phủ")
        XCTAssertFalse(coverageSummaryVi.expandsStrandsByDefault)

        let topicMissing = try decoder.decode(PracticeAnalysisModel.self, from: loadCr1Fixture("subject-enough-topic-missing.json"))
        XCTAssertEqual(topicMissing.level?.code, .fair)
        XCTAssertEqual(topicMissing.focusItems.first?.practicePlan?.questionCount, 10)
        XCTAssertNil(topicMissing.focusItems.first?.practicePlan?.levelCode)
        XCTAssertEqual(
            AnalysisFormat.formatPracticePlan(try XCTUnwrap(topicMissing.focusItems.first?.practicePlan), locale: .vi),
            "10 câu"
        )
        XCTAssertEqual(topicMissing.topicStats.first?.practicePlan?.missingQuestions, 7)
        let topicMissingSummary = try XCTUnwrap(AnalysisFormat.missingSummary(for: try XCTUnwrap(topicMissing.topicStats.first?.label), locale: .vi))
        XCTAssertEqual(topicMissingSummary.haveText, "18/25 câu · 2 lượt làm")
        XCTAssertEqual(topicMissingSummary.needText, "7 câu mới")

        let examEnough = try decoder.decode(PracticeAnalysisModel.self, from: loadCr1Fixture("exam-enough.json"))
        XCTAssertEqual(examEnough.examLevel?.level.code, .fair)
        XCTAssertTrue(examEnough.examLevel?.missingSubjects.isEmpty == true)
        XCTAssertEqual(
            AnalysisFormat.formatLevelChipText(try XCTUnwrap(examEnough.examLevel?.level), includeInterval: false, locale: .vi),
            "Khá · 69%"
        )
        XCTAssertEqual(examEnough.stability?.code, .erratic)
        XCTAssertEqual(examEnough.stability?.stdDevPoints, 24.2)
        XCTAssertEqual(examEnough.trend?.code, .flat)
        XCTAssertEqual(examEnough.trend?.deltaPoints, -1.0)

        let examMissing = try decoder.decode(PracticeAnalysisModel.self, from: loadCr1Fixture("exam-missing-subject.json"))
        XCTAssertEqual(examMissing.examLevel?.level.code, .notEnough)
        XCTAssertEqual(examMissing.examLevel?.missingSubjects.count, 1)
        XCTAssertEqual(examMissing.examLevel?.missingSubjects.first?.code, "VAN")
        XCTAssertEqual(examMissing.examLevel?.missingSubjects.first?.reason, .notPracticed)

        let examTwoMissing = try decoder.decode(PracticeAnalysisModel.self, from: loadCr1Fixture("exam-two-subjects-missing.json"))
        XCTAssertEqual(examTwoMissing.examLevel?.missingSubjects.count, 2)
        XCTAssertEqual(examTwoMissing.subjectStats[0].practicePlan?.missingQuestions, 10)
        XCTAssertEqual(examTwoMissing.subjectStats[1].practicePlan?.missingAttempts, 1)
        XCTAssertEqual(examTwoMissing.trend?.deltaPoints, -2.2)

        let decliningExtreme = try decoder.decode(PracticeAnalysisModel.self, from: loadCr1Fixture("trend-declining-extreme.json"))
        XCTAssertEqual(decliningExtreme.stability?.code, .erratic)
        XCTAssertEqual(decliningExtreme.stability?.stdDevPoints, 50.0)
        XCTAssertEqual(decliningExtreme.trend?.code, .declining)
        XCTAssertEqual(decliningExtreme.trend?.deltaPoints, -100.0)
        let decliningText = AnalysisFormat.formatTrendLine(try XCTUnwrap(decliningExtreme.trend), locale: .vi)
        XCTAssertTrue(decliningText.contains("−100") || decliningText.contains("-100"), "Expected negative sign in \(decliningText)")

        let noAttempts = try decoder.decode(PracticeAnalysisModel.self, from: loadCr1Fixture("no-attempts.json"))
        XCTAssertTrue(noAttempts.isEmpty)
        XCTAssertNil(noAttempts.level)
        XCTAssertNil(noAttempts.examLevel)
        XCTAssertEqual(noAttempts.stability?.code, .notEnough)
        XCTAssertEqual(noAttempts.trend?.code, .notEnough)

        let legacy = try decoder.decode(PracticeAnalysisModel.self, from: loadCr1Fixture("legacy-without-cr1-fields.json"))
        XCTAssertEqual(legacy.ruleVersion, 1)
        XCTAssertNil(legacy.level)
        XCTAssertNil(legacy.examLevel)
        XCTAssertTrue(legacy.questionTypeStats.isEmpty)
        XCTAssertTrue(legacy.difficultyStats.isEmpty)
        XCTAssertNil(legacy.stability)
        XCTAssertNil(legacy.trend)
        XCTAssertNil(legacy.practicePlan)
        XCTAssertNil(legacy.focusItems.first?.level)
        XCTAssertNil(legacy.focusItems.first?.practicePlan)
        XCTAssertNil(legacy.strengthItems.first?.level)
        XCTAssertNil(legacy.subjectStats.first?.level)
        XCTAssertNil(legacy.topicStats.first?.level)

        let commentaryV2 = try decoder.decode(AnalysisCommentaryContent.self, from: loadCr1Fixture("commentary-v2.json"))
        XCTAssertNotNil(commentaryV2.trend)
        XCTAssertTrue(commentaryV2.trend?.contains("11,2") == true)
        XCTAssertNotNil(commentaryV2.priorities.first?.practicePlan)
        XCTAssertTrue(commentaryV2.priorities.first?.practicePlan?.contains("10 câu") == true)
        XCTAssertFalse(commentaryV2.preliminary)
        XCTAssertTrue(commentaryV2.preliminaryNotes.isEmpty)

        let commentaryV1 = try decoder.decode(AnalysisCommentaryContent.self, from: loadCr1Fixture("commentary-v1-legacy.json"))
        XCTAssertNil(commentaryV1.trend)
        XCTAssertNil(commentaryV1.priorities.first?.practicePlan)
        XCTAssertFalse(commentaryV1.preliminary)
        XCTAssertTrue(commentaryV1.preliminaryNotes.isEmpty)
    }

    func testCr3PreliminaryCommentaryFixtureAndMixedStandardModeDecode() throws {
        let decoder = JSONDecoder()

        let preliminary = try decoder.decode(
            AnalysisCommentaryContent.self,
            from: loadCr1Fixture("commentary-v3-preliminary.json")
        )
        XCTAssertTrue(preliminary.preliminary)
        XCTAssertTrue(preliminary.priorities.isEmpty)
        XCTAssertTrue(preliminary.strengths.isEmpty)
        XCTAssertEqual(preliminary.preliminaryNotes.count, 2)
        guard preliminary.preliminaryNotes.count == 2 else { return }

        let firstNote = preliminary.preliminaryNotes[0]
        XCTAssertEqual(firstNote.targetKind, .topic)
        XCTAssertEqual(firstNote.targetId, "00000000-0000-7000-8300-000000000102")
        XCTAssertEqual(firstNote.targetName, "Cấp số cộng")
        XCTAssertEqual(firstNote.group, .lower)
        XCTAssertEqual(firstNote.focus, "Cấp số cộng là phần có kết quả thấp nhất trong lượt này.")
        XCTAssertEqual(firstNote.evidence, "Đúng 2/6 câu (33%), sai 4 câu, qua 1 lượt làm")
        XCTAssertTrue(firstNote.observation.contains(#"\(u_n = u_1 + (n - 1)d\)"#))
        XCTAssertEqual(firstNote.nextAction, "Xem lại 4 câu sai trong lượt vừa làm, rồi làm thêm một đề Toán để có thêm dữ liệu.")

        let secondNote = preliminary.preliminaryNotes[1]
        XCTAssertEqual(secondNote.targetKind, .topic)
        XCTAssertEqual(secondNote.targetId, "00000000-0000-7000-8300-000000000103")
        XCTAssertEqual(secondNote.targetName, "Giới hạn")
        XCTAssertEqual(secondNote.group, .higher)
        XCTAssertEqual(secondNote.evidence, "Đúng 5/6 câu (83%), sai 1 câu, qua 1 lượt làm")

        let missing = try XCTUnwrap(preliminary.notEnoughData)
        XCTAssertEqual(missing.whatIsMissing, "Cần thêm 28 câu và 2 lượt làm để hệ thống đánh giá chính thức môn Toán học.")
        XCTAssertEqual(missing.recommendedNextStep, "Làm thêm 2 lượt làm đề Toán học đầy đủ.")

        let mixedJSON = Data("""
        {
          "summary": "Toán đã có đánh giá chính thức; Tiếng Anh mới có kết quả bước đầu.",
          "priorities": [
            {
              "targetKind": "SUBJECT",
              "targetId": "00000000-0000-7000-8200-000000000201",
              "focus": "Toán học",
              "evidence": "Đúng 20/45 câu qua 3 lượt làm",
              "observation": "Sai nhiều ở câu trả lời ngắn.",
              "whyPriority": "Thuộc nhãn Cần củng cố.",
              "nextAction": "Ôn lại câu sai.",
              "selfCheck": "Kiểm tra lại bước biến đổi."
            }
          ],
          "strengths": [],
          "preliminaryNotes": [
            {
              "targetKind": "SUBJECT",
              "targetId": "00000000-0000-7000-8200-000000000203",
              "targetName": "Tiếng Anh",
              "group": "LOWER",
              "focus": "Kết quả bước đầu môn Tiếng Anh.",
              "evidence": "Đúng 4/10 câu (40%), sai 6 câu, qua 1 lượt làm",
              "observation": "Sai chủ yếu ở đọc hiểu.",
              "nextAction": "Làm thêm 2 lượt có Tiếng Anh."
            }
          ]
        }
        """.utf8)
        let mixed = try decoder.decode(AnalysisCommentaryContent.self, from: mixedJSON)
        XCTAssertFalse(mixed.preliminary)
        XCTAssertEqual(mixed.priorities.count, 1)
        XCTAssertEqual(mixed.preliminaryNotes.count, 1)
        XCTAssertEqual(mixed.preliminaryNotes[0].targetKind, .subject)
        XCTAssertEqual(mixed.preliminaryNotes[0].targetName, "Tiếng Anh")
        XCTAssertEqual(mixed.preliminaryNotes[0].group, .lower)
    }

    func testR23MissingSummaryBranchesSortingZeroRulesAndEnglishSingularPlural() throws {
        let mathModel = try AnalysisR23Fixtures.mathSubjectSixteenStrandsModel()
        let mathLabel = try XCTUnwrap(mathModel.scopeLabel)

        let mathVi = try XCTUnwrap(AnalysisFormat.missingSummary(for: mathLabel, locale: .vi))
        XCTAssertEqual(mathVi.haveText, "40/45 câu · 1 lượt làm")
        XCTAssertEqual(mathVi.needText, "5 câu mới · 2 lượt làm · 16 mạch chưa đủ")
        XCTAssertFalse(mathVi.expandsStrandsByDefault)
        XCTAssertEqual(mathVi.strands.count, 16)
        XCTAssertEqual(mathVi.strands[0].strandKey, "TOAN-S03")
        XCTAssertEqual(mathVi.strands[0].lineText, "Xác suất: 1/5 câu, cần thêm 4")
        XCTAssertEqual(mathVi.strands[1].strandKey, "TOAN-S04")
        XCTAssertEqual(mathVi.strands[8].strandKey, "TOAN-S16")
        XCTAssertEqual(mathVi.strands[9].strandKey, "TOAN-S02")
        XCTAssertEqual(mathVi.strands[12].strandKey, "TOAN-S11")
        XCTAssertEqual(mathVi.strands[15].strandKey, "TOAN-S01")
        XCTAssertEqual(mathVi.strands[15].lineText, "Hàm số bậc hai và đồ thị: 4/5 câu, cần thêm 1")

        let mathEn = try XCTUnwrap(AnalysisFormat.missingSummary(for: mathLabel, locale: .en))
        XCTAssertEqual(mathEn.haveText, "40/45 questions · 1 attempt")
        XCTAssertEqual(mathEn.needText, "5 new questions · 2 attempts · 16 strands short")
        XCTAssertEqual(mathEn.strands[0].lineText, "Xác suất: 1/5 questions, 4 more")
        XCTAssertEqual(AnalysisFormat.toggleStrandsTitle(count: 16, expanded: false, locale: .vi), "Xem 16 mạch chưa đủ")
        XCTAssertEqual(AnalysisFormat.toggleStrandsTitle(count: 16, expanded: false, locale: .en), "Show 16 short strands")

        let coverageWithQuantityGap = AnalysisLabel(
            code: .notEnough,
            sampleQuestions: 5,
            requiredQuestions: 45,
            sampleAttempts: 1,
            requiredAttempts: 3,
            missingQuestions: 40,
            missingAttempts: 2,
            missingStrands: [],
            coverageUnknown: true
        )
        let covGapVi = try XCTUnwrap(AnalysisFormat.missingSummary(for: coverageWithQuantityGap, locale: .vi))
        XCTAssertEqual(covGapVi.needText, "40 câu mới · 2 lượt làm")
        XCTAssertFalse(covGapVi.needText?.contains("độ phủ") == true)
        let covGapEn = try XCTUnwrap(AnalysisFormat.missingSummary(for: coverageWithQuantityGap, locale: .en))
        XCTAssertEqual(covGapEn.needText, "40 new questions · 2 attempts")
        XCTAssertFalse(covGapEn.needText?.contains("coverage") == true)

        let coverageOnly = AnalysisLabel(
            code: .notEnough,
            sampleQuestions: 45,
            requiredQuestions: 45,
            sampleAttempts: 3,
            requiredAttempts: 3,
            missingQuestions: 0,
            missingAttempts: 0,
            missingStrands: [AnalysisMissingStrand(strandKey: "S1", name: "Mạch A", actualCount: 2, requiredCount: 5, missingCount: 3)],
            coverageUnknown: true
        )
        XCTAssertEqual(AnalysisFormat.missingSummary(for: coverageOnly, locale: .vi)?.needText, "chưa xác định được độ phủ")
        XCTAssertEqual(AnalysisFormat.missingSummary(for: coverageOnly, locale: .en)?.needText, "coverage not determined")

        let zeroSample = AnalysisLabel(
            code: .notEnough,
            sampleQuestions: 0,
            requiredQuestions: 45,
            sampleAttempts: 0,
            requiredAttempts: 3,
            missingQuestions: 45,
            missingAttempts: 3,
            missingStrands: [],
            coverageUnknown: false
        )
        let zeroVi = try XCTUnwrap(AnalysisFormat.missingSummary(for: zeroSample, locale: .vi))
        XCTAssertEqual(zeroVi.haveText, "0/45 câu · 0 lượt làm")
        XCTAssertEqual(zeroVi.needText, "45 câu mới · 3 lượt làm")
        XCTAssertFalse(zeroVi.needText?.contains("0 ") == true)
        let zeroEn = try XCTUnwrap(AnalysisFormat.missingSummary(for: zeroSample, locale: .en))
        XCTAssertEqual(zeroEn.haveText, "0/45 questions · 0 attempts")
        XCTAssertEqual(zeroEn.needText, "45 new questions · 3 attempts")

        let singularLabel = AnalysisLabel(
            code: .notEnough,
            sampleQuestions: 44,
            requiredQuestions: 45,
            sampleAttempts: 1,
            requiredAttempts: 2,
            missingQuestions: 1,
            missingAttempts: 1,
            missingStrands: [AnalysisMissingStrand(strandKey: "G1", name: "Geometry", actualCount: 4, requiredCount: 5, missingCount: 1)],
            coverageUnknown: false
        )
        let singularEn = try XCTUnwrap(AnalysisFormat.missingSummary(for: singularLabel, locale: .en))
        XCTAssertEqual(singularEn.haveText, "44/45 questions · 1 attempt")
        XCTAssertEqual(singularEn.needText, "1 new question · 1 attempt · 1 strand short")
        XCTAssertEqual(AnalysisFormat.toggleStrandsTitle(count: 1, expanded: false, locale: .en), "Show 1 short strand")

        let pluralLabel = AnalysisLabel(
            code: .notEnough,
            sampleQuestions: 43,
            requiredQuestions: 45,
            sampleAttempts: 2,
            requiredAttempts: 4,
            missingQuestions: 2,
            missingAttempts: 2,
            missingStrands: [
                AnalysisMissingStrand(strandKey: "G1", name: "Geometry", actualCount: 3, requiredCount: 5, missingCount: 2),
                AnalysisMissingStrand(strandKey: "A1", name: "Algebra", actualCount: 3, requiredCount: 5, missingCount: 2)
            ],
            coverageUnknown: false
        )
        let pluralEn = try XCTUnwrap(AnalysisFormat.missingSummary(for: pluralLabel, locale: .en))
        XCTAssertEqual(pluralEn.haveText, "43/45 questions · 2 attempts")
        XCTAssertEqual(pluralEn.needText, "2 new questions · 2 attempts · 2 strands short")
        XCTAssertEqual(AnalysisFormat.toggleStrandsTitle(count: 2, expanded: false, locale: .en), "Show 2 short strands")

        XCTAssertNil(AnalysisFormat.missingSummary(for: AnalysisLabel(code: .neutral), locale: .vi))
    }

    func testR23HostedViewWholeExamTapAndMathSubjectStrandsToggle() async throws {
        let examModel = try AnalysisR23Fixtures.wholeExamFiveSubjectsModel(range: .d30)
        let mathModel = try AnalysisR23Fixtures.mathSubjectSixteenStrandsModel(range: .d30)

        final class RecordingAnalysisAPI: AnalysisAPIClient, @unchecked Sendable {
            let examModel: PracticeAnalysisModel
            let mathModel: PracticeAnalysisModel
            var requestedScopes: [(kind: String?, subjectItemId: String?, range: AnalysisRange)] = []

            init(examModel: PracticeAnalysisModel, mathModel: PracticeAnalysisModel) {
                self.examModel = examModel
                self.mathModel = mathModel
            }

            func getPracticeAnalysis(kind: String?, subjectItemId: String?, range: AnalysisRange) async throws -> PracticeAnalysisModel {
                requestedScopes.append((kind, subjectItemId, range))
                return subjectItemId == AnalysisR23Fixtures.mathSubjectId ? mathModel : examModel
            }

            func getCommentary(kind: String, subjectItemId: String?, range: AnalysisRange) async throws -> AnalysisCommentaryPayload {
                AnalysisCommentaryPayload(fingerprint: "fp-r23", locale: "vi", state: .hidden)
            }

            func requestCommentary(kind: String, subjectItemId: String?, range: AnalysisRange) async throws -> AnalysisCommentaryPayload {
                AnalysisCommentaryPayload(fingerprint: "fp-r23", locale: "vi", state: .hidden)
            }

            func recordOutputView(outputId: String) async throws {}
        }

        let recordingApi = RecordingAnalysisAPI(examModel: examModel, mathModel: mathModel)
        let vm = AnalysisViewModel(api: recordingApi)
        vm.setStateForTesting(
            AnalysisViewState(
                loadState: .loaded(value: examModel, stale: false),
                selectedKindCode: "HSA",
                selectedSubjectItemId: nil,
                selectedRange: .d30,
                commentaryState: .hidden
            )
        )

        let (examWindow, _, examSink, _) = ResultViewTestHelper.host(
            AnalysisScreen(
                viewModel: vm,
                locale: .vi,
                showsNavigationTitle: false,
                autoLoadOnAppear: false,
                onOpenPrepare: { _ in },
                onOpenReviewItem: { _, _ in },
                onOpenStorefront: { _ in }
            ),
            size: CGSize(width: 390, height: 2200)
        )
        defer { examWindow.isHidden = true }

        let mathRowId = "analysis.focus.missingSubject.\(AnalysisR23Fixtures.mathSubjectId)"
        let mathRow = try XCTUnwrap(examSink.nodes[mathRowId], "Expected tappable Math missing-subject row in Whole Exam")
        XCTAssertTrue(mathRow.label.contains("40/45 câu · 1 lượt làm"), "Unexpected row label: \(mathRow.label)")
        XCTAssertTrue(mathRow.label.contains("5 câu mới · 2 lượt làm · 16 mạch chưa đủ"), "Unexpected row label: \(mathRow.label)")
        XCTAssertFalse(mathRow.label.contains("Hàm số bậc hai"), "Whole exam row must not list strand names")
        XCTAssertNotNil(examSink.nodes["analysis.focus.missingSubject.\(AnalysisR23Fixtures.litSubjectId)"])
        XCTAssertNotNil(examSink.nodes["analysis.focus.missingSubject.\(AnalysisR23Fixtures.physSubjectId)"])
        XCTAssertNotNil(examSink.nodes["analysis.focus.missingSubject.\(AnalysisR23Fixtures.chemSubjectId)"])
        XCTAssertNotNil(examSink.nodes["analysis.focus.missingSubject.\(AnalysisR23Fixtures.bioSubjectId)"])
        XCTAssertNil(examSink.nodes["analysis.stats.subject.TOAN.practicePlan"], "Stats must not render FILL_GAP practicePlan")

        XCTAssertTrue(examSink.performAction(for: mathRowId))
        for _ in 0..<25 {
            if vm.state.selectedSubjectItemId == AnalysisR23Fixtures.mathSubjectId,
               vm.state.currentModel?.filters.selectedSubjectItemId == AnalysisR23Fixtures.mathSubjectId
            {
                break
            }
            try await Task.sleep(for: .milliseconds(10))
        }
        XCTAssertEqual(vm.state.selectedKindCode, "HSA")
        XCTAssertEqual(vm.state.selectedSubjectItemId, AnalysisR23Fixtures.mathSubjectId)
        XCTAssertEqual(vm.state.selectedRange, .d30)
        XCTAssertEqual(recordingApi.requestedScopes.last?.kind, "HSA")
        XCTAssertEqual(recordingApi.requestedScopes.last?.subjectItemId, AnalysisR23Fixtures.mathSubjectId)
        XCTAssertEqual(recordingApi.requestedScopes.last?.range, .d30)

        let vmMath = AnalysisViewModel(api: recordingApi)
        vmMath.setStateForTesting(
            AnalysisViewState(
                loadState: .loaded(value: mathModel, stale: false),
                selectedKindCode: "HSA",
                selectedSubjectItemId: AnalysisR23Fixtures.mathSubjectId,
                selectedRange: .d30,
                commentaryState: .hidden
            )
        )

        let (mathWindow, _, mathSink, _) = ResultViewTestHelper.host(
            AnalysisScreen(
                viewModel: vmMath,
                locale: .vi,
                showsNavigationTitle: false,
                autoLoadOnAppear: false,
                onOpenPrepare: { _ in },
                onOpenReviewItem: { _, _ in },
                onOpenStorefront: { _ in }
            ),
            size: CGSize(width: 390, height: 2200)
        )
        defer { mathWindow.isHidden = true }

        let toggleId = "analysis.focus.missingStrands.toggle"
        let toggleNode = try XCTUnwrap(mathSink.nodes[toggleId], "Expected collapsed strand toggle button")
        XCTAssertEqual(toggleNode.label, "Xem 16 mạch chưa đủ")
        XCTAssertNil(mathSink.nodes["analysis.focus.missingStrands.item.0"], "Strand list must start collapsed when missing questions or attempts")
        XCTAssertNil(mathSink.nodes["analysis.focus.empty.practicePlan"], "Must not render separate FILL_GAP practicePlan row")

        XCTAssertTrue(mathSink.performAction(for: toggleId))
        HostedViewInspector.settle(window: mathWindow, seconds: 0.1)

        let firstStrand = try XCTUnwrap(mathSink.nodes["analysis.focus.missingStrands.item.0"]?.label)
        let secondStrand = try XCTUnwrap(mathSink.nodes["analysis.focus.missingStrands.item.1"]?.label)
        let thirteenthStrand = try XCTUnwrap(mathSink.nodes["analysis.focus.missingStrands.item.12"]?.label)
        let lastStrand = try XCTUnwrap(mathSink.nodes["analysis.focus.missingStrands.item.15"]?.label)
        XCTAssertEqual(firstStrand, "Xác suất: 1/5 câu, cần thêm 4")
        XCTAssertEqual(secondStrand, "Hàm số lượng giác và phương trình lượng giác: 1/5 câu, cần thêm 4")
        XCTAssertEqual(thirteenthStrand, "Ứng dụng đạo hàm để khảo sát hàm số: 3/5 câu, cần thêm 2")
        XCTAssertEqual(lastStrand, "Hàm số bậc hai và đồ thị: 4/5 câu, cần thêm 1")

        let singleStrandExam = try AnalysisR23Fixtures.wholeExamSingleMissingStrandModel()
        let vmSingle = AnalysisViewModel(api: recordingApi)
        vmSingle.setStateForTesting(
            AnalysisViewState(
                loadState: .loaded(value: singleStrandExam, stale: false),
                selectedKindCode: "HSA",
                selectedSubjectItemId: nil,
                selectedRange: .d90,
                commentaryState: .hidden
            )
        )
        let (singleWindow, _, singleSink, _) = ResultViewTestHelper.host(
            AnalysisScreen(
                viewModel: vmSingle,
                locale: .vi,
                showsNavigationTitle: false,
                autoLoadOnAppear: false,
                onOpenPrepare: { _ in },
                onOpenReviewItem: { _, _ in },
                onOpenStorefront: { _ in }
            ),
            size: CGSize(width: 390, height: 1400)
        )
        defer { singleWindow.isHidden = true }

        let singleRow = try XCTUnwrap(singleSink.nodes[mathRowId])
        XCTAssertTrue(singleRow.label.contains("1 mạch chưa đủ"), "Expected '1 mạch chưa đủ' in \(singleRow.label)")
        XCTAssertFalse(singleRow.label.contains("Hình học"), "Whole exam strand-only row must not show strand name: \(singleRow.label)")
    }
}
