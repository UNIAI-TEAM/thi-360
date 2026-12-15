import Foundation
import HTTPTypes
import OpenAPIRuntime
import SwiftUI
import XCTest
@testable import Thi360

final class UnknownListItemTests: XCTestCase {
    private func makeISO8601Decoder() -> JSONDecoder {
        let decoder = JSONDecoder()
        decoder.dateDecodingStrategy = .iso8601
        return decoder
    }

    func testUnknownDataStringsMatchSpecCopyInVietnameseAndEnglish() {
        XCTAssertEqual(UnknownDataStrings.updateToView(locale: .vi), "Cập nhật app để xem")
        XCTAssertEqual(UnknownDataStrings.updateToView(locale: .en), "Update the app to view")

        XCTAssertEqual(
            UnknownDataStrings.notificationBody(locale: .vi),
            "Bạn có thông báo mới. Cập nhật app để xem."
        )
        XCTAssertEqual(
            UnknownDataStrings.notificationBody(locale: .en),
            "You have a new notification. Update the app to view it."
        )

        XCTAssertEqual(
            UnknownDataStrings.questionMessage(locale: .vi),
            "Bạn cần cập nhật app để xem câu này. Bạn cũng có thể làm câu này trên web nhé."
        )
        XCTAssertEqual(
            UnknownDataStrings.questionMessage(locale: .en),
            "Update the app to see this question. You can also answer it on the web."
        )

        XCTAssertEqual(
            UnknownDataStrings.attemptStateMessage(locale: .vi),
            "Phiên bản app hiện tại chưa hỗ trợ trạng thái này của bài thi. Bài làm của bạn vẫn được giữ nguyên. Hãy cập nhật app hoặc tải lại."
        )
        XCTAssertEqual(
            UnknownDataStrings.attemptStateMessage(locale: .en),
            "This app version does not support the current exam state yet. Your work is kept safe. Please update the app or reload."
        )

        XCTAssertEqual(UnknownDataStrings.attemptStateReload(locale: .vi), "Tải lại")
        XCTAssertEqual(UnknownDataStrings.attemptStateReload(locale: .en), "Reload")
    }

    func testOrdersUnknownStateAndPaymentEnumsRenderNeutralUpdateCopyWithoutBreakingKnownItems() throws {
        XCTAssertEqual(
            PaymentFormatters.orderStateLabel("FUTURE_ORDER_STATE", locale: .vi),
            UnknownDataStrings.updateToView(locale: .vi)
        )
        XCTAssertEqual(
            PaymentFormatters.orderStateLabel("FUTURE_ORDER_STATE", locale: .en),
            UnknownDataStrings.updateToView(locale: .en)
        )
        XCTAssertEqual(PaymentFormatters.orderStateTone("FUTURE_ORDER_STATE"), .neutral)

        let unknownPaymentState = try JSONDecoder().decode(
            WireEnum.OrderPaymentViewState.self,
            from: Data(#""FUTURE_PAYMENT_STATE""#.utf8)
        )
        XCTAssertEqual(unknownPaymentState, .UNKNOWN_DEFAULT)
        XCTAssertEqual(PaymentFormatters.paymentStateTone(unknownPaymentState), .neutral)
        XCTAssertEqual(
            PaymentFormatters.paymentStateLabel(unknownPaymentState, locale: .vi),
            UnknownDataStrings.updateToView(locale: .vi)
        )
        XCTAssertEqual(
            PaymentFormatters.paymentStateLabel(unknownPaymentState, locale: .en),
            UnknownDataStrings.updateToView(locale: .en)
        )

        let unknownMethod = try JSONDecoder().decode(
            WireEnum.OrderDetailPaymentMethod.self,
            from: Data(#""FUTURE_METHOD""#.utf8)
        )
        XCTAssertEqual(unknownMethod, .UNKNOWN_DEFAULT)
        XCTAssertEqual(
            PaymentFormatters.formatPaymentMethodBadge(
                paymentMethod: unknownMethod,
                voucherDiscountVnd: 0,
                locale: .vi
            ),
            UnknownDataStrings.updateToView(locale: .vi)
        )
        XCTAssertEqual(
            PaymentFormatters.formatPaymentMethodBadge(
                paymentMethod: unknownMethod,
                voucherDiscountVnd: 0,
                locale: .en
            ),
            UnknownDataStrings.updateToView(locale: .en)
        )
    }

    func testMyExamsUnknownCardStateHidesActionsAndShowsUpdateCopyWhileKnownCardIgnoresUnknownActions() {
        let kind = MyExamKind(
            code: "TSA",
            name: MyExamLocalizedName(nameVi: "Đánh giá tư duy", nameEn: "TSA")
        )
        let unknownCard = MyExamCard(
            entitlementId: "ent-1",
            code: "EX-1",
            name: "Đề thử 1",
            examKind: kind,
            format: "FULL",
            scopeLabel: nil,
            buildMode: "FIXED",
            questionCount: nil,
            durationMinutes: nil,
            attemptsLeft: 1,
            attemptsTotal: 2,
            saleState: "OPEN",
            state: "FUTURE_EXAM_STATE",
            activeAttemptId: "att-1",
            activeAttemptState: "FUTURE_ATTEMPT_STATE",
            resultAttemptId: "res-1",
            hasPendingFulfillment: false,
            pendingOrderCode: nil,
            actions: ["CONTINUE", "START", "VIEW_RESULT", "HISTORY", "FUTURE_ACTION"],
            bundles: [],
            entitlementSource: nil,
            classId: nil,
            className: nil,
            classes: []
        )

        XCTAssertTrue(CardButtons.of(unknownCard).orderedActions.isEmpty)
        XCTAssertEqual(
            MyExamsStrings.examStateLabel(for: "FUTURE_EXAM_STATE", locale: .vi),
            UnknownDataStrings.updateToView(locale: .vi)
        )
        XCTAssertEqual(
            MyExamsStrings.examStateLabel(for: "FUTURE_EXAM_STATE", locale: .en),
            UnknownDataStrings.updateToView(locale: .en)
        )

        let knownCardWithExtraAction = MyExamCard(
            entitlementId: "ent-2",
            code: "EX-2",
            name: "Đề thử 2",
            examKind: kind,
            format: "FULL",
            scopeLabel: nil,
            buildMode: "FIXED",
            questionCount: nil,
            durationMinutes: nil,
            attemptsLeft: 2,
            attemptsTotal: 2,
            saleState: "OPEN",
            state: "CAN_START",
            activeAttemptId: nil,
            activeAttemptState: nil,
            resultAttemptId: nil,
            hasPendingFulfillment: false,
            pendingOrderCode: nil,
            actions: ["START", "FUTURE_ACTION"],
            bundles: [],
            entitlementSource: nil,
            classId: nil,
            className: nil,
            classes: []
        )
        XCTAssertEqual(
            CardButtons.of(knownCardWithExtraAction).orderedActions,
            [.start(entitlementId: "ent-2")]
        )
    }

    func testHistoryUnknownStateIsNeutralUpdateCopyWhileGradingErrorRemainsDanger() {
        let unknown = HistoryRowFormat.resolveStatus(state: "FUTURE_HISTORY_STATE", regrading: false)
        XCTAssertTrue(unknown.isUnknown)
        XCTAssertEqual(unknown.tone, .neutral)
        XCTAssertEqual(unknown.displayLabel(locale: .vi), UnknownDataStrings.updateToView(locale: .vi))
        XCTAssertEqual(unknown.displayLabel(locale: .en), UnknownDataStrings.updateToView(locale: .en))

        let gradingError = HistoryRowFormat.resolveStatus(state: "GRADING_ERROR", regrading: false)
        XCTAssertFalse(gradingError.isUnknown)
        XCTAssertEqual(gradingError.tone, .danger)

        let aborted = HistoryRowFormat.resolveStatus(state: "ABORTED", regrading: false)
        XCTAssertFalse(aborted.isUnknown)
        XCTAssertEqual(aborted.tone, .danger)
    }

    func testSupportPageDecodesUnknownCategoryStateAndSourceWhileKeepingCreateCategoryClosed() throws {
        XCTAssertEqual(SupportCategory.allCases.count, 5)

        let pageJSON = Data(
            """
            {
              "items": [
                {
                  "ticketId": "00000000-0000-4000-8000-000000000010",
                  "category": "FUTURE_CATEGORY",
                  "state": "FUTURE_TICKET_STATE",
                  "receivedAt": "2026-12-15T10:00:00Z",
                  "code": "HT261215001",
                  "shortTitle": "Yêu cầu mới",
                  "source": {
                    "kind": "FUTURE_SOURCE_KIND",
                    "id": "00000000-0000-4000-8000-000000000099"
                  }
                },
                {
                  "ticketId": "00000000-0000-4000-8000-000000000011",
                  "category": "ORDER",
                  "state": "IN_PROGRESS",
                  "receivedAt": "2026-12-15T10:05:00Z",
                  "code": "HT261215002",
                  "shortTitle": "Đơn hàng"
                }
              ],
              "nextCursor": null
            }
            """.utf8
        )

        let page = try makeISO8601Decoder().decode(SupportPage<SupportTicket>.self, from: pageJSON)
        XCTAssertEqual(page.items.count, 2)
        XCTAssertEqual(page.items[0].category.rawValue, "FUTURE_CATEGORY")
        XCTAssertNil(page.items[0].category.known)
        XCTAssertNil(page.items[0].source)
        XCTAssertEqual(page.items[1].category.known, .order)

        XCTAssertFalse(SupportFormatting.isReplyAllowed(ticketState: "FUTURE_TICKET_STATE"))
        XCTAssertTrue(SupportFormatting.isReplyAllowed(ticketState: "NEW"))
        XCTAssertTrue(SupportFormatting.isReplyAllowed(ticketState: "IN_PROGRESS"))
        XCTAssertFalse(SupportFormatting.isReplyAllowed(ticketState: "RESOLVED"))

        XCTAssertEqual(
            SupportFormatting.ticketStateLabel(for: "FUTURE_TICKET_STATE", locale: .vi),
            UnknownDataStrings.updateToView(locale: .vi)
        )
        XCTAssertEqual(
            SupportFormatting.ticketStateLabel(for: "FUTURE_TICKET_STATE", locale: .en),
            UnknownDataStrings.updateToView(locale: .en)
        )
        XCTAssertEqual(
            SupportFormatting.categoryLabel(for: "FUTURE_CATEGORY", locale: .vi),
            UnknownDataStrings.updateToView(locale: .vi)
        )
        XCTAssertEqual(
            SupportFormatting.categoryLabel(for: "FUTURE_CATEGORY", locale: .en),
            UnknownDataStrings.updateToView(locale: .en)
        )
        XCTAssertEqual(
            SupportFormatting.authorLabel(for: "FUTURE_AUTHOR", locale: .vi),
            UnknownDataStrings.updateToView(locale: .vi)
        )
        XCTAssertEqual(
            SupportFormatting.authorLabel(for: "FUTURE_AUTHOR", locale: .en),
            UnknownDataStrings.updateToView(locale: .en)
        )
    }

    func testResultUnknownStateStopsPollingAndReviewMapsUnknownOutcomeToUnknownNotBlank() throws {
        let resultJSON = Data(
            """
            {
              "attemptId": "att-future-1",
              "examName": "Đề thử",
              "state": "FUTURE_RESULT_STATE",
              "endReason": "FUTURE_END_REASON",
              "regrading": false,
              "reviewAvailable": false,
              "compensated": false,
              "essayAiPending": false
            }
            """.utf8
        )
        let resultDto = try makeISO8601Decoder().decode(
            Components.Schemas.AttemptResultResponse.self,
            from: resultJSON
        )
        let result = AttemptResult(dto: resultDto, fallbackAttemptId: "att-future-1")
        XCTAssertEqual(result.state, .unknown)
        XCTAssertNil(ResultPollSchedule.forResult(result))
        XCTAssertEqual(ResultFormat.resolveStatusTone(state: result.state, regrading: false), .neutral)
        XCTAssertEqual(
            ResultFormat.resolveStatusLabel(state: result.state, regrading: false, locale: .vi),
            UnknownDataStrings.updateToView(locale: .vi)
        )
        XCTAssertEqual(
            ResultFormat.resolveStatusLabel(state: result.state, regrading: false, locale: .en),
            UnknownDataStrings.updateToView(locale: .en)
        )
        XCTAssertEqual(
            ResultFormat.resolveEndReasonLabel(result.endReason, locale: .vi),
            UnknownDataStrings.updateToView(locale: .vi)
        )
        XCTAssertEqual(
            ResultFormat.resolveEndReasonLabel(result.endReason, locale: .en),
            UnknownDataStrings.updateToView(locale: .en)
        )

        let reviewJSON = Data(
            """
            {
              "attemptId": "att-future-2",
              "state": "SCORED",
              "parts": [
                { "partId": "p1", "partCode": "P1", "partName": "Phần 1", "ord": 1, "state": "CLOSED" }
              ],
              "items": [
                {
                  "itemId": "item-future",
                  "partId": "p1",
                  "ord": 1,
                  "displayNo": 1,
                  "questionType": "FUTURE_QTYPE",
                  "pointsMax": 1.0,
                  "outcome": "FUTURE_OUTCOME"
                },
                {
                  "itemId": "item-known",
                  "partId": "p1",
                  "ord": 2,
                  "displayNo": 2,
                  "questionType": "SINGLE_CHOICE",
                  "pointsMax": 1.0,
                  "outcome": "CORRECT",
                  "earnedPoints": 1.0,
                  "stem": "<p>1 + 1 = ?</p>",
                  "body": {
                    "type": "SINGLE_CHOICE",
                    "options": [{ "id": "a", "content": "2" }]
                  }
                }
              ]
            }
            """.utf8
        )
        let reviewDto = try makeISO8601Decoder().decode(
            Components.Schemas.AttemptReviewResponse.self,
            from: reviewJSON
        )
        let model = ReviewMapper.map(reviewDto)
        XCTAssertEqual(model.groups.count, 2)

        let unknownGroup = try XCTUnwrap(model.groups.first { $0.id == "item-future" })
        XCTAssertEqual(unknownGroup.outcome, .unknown, "Unknown review outcome must map to .unknown, never .blank")
        XCTAssertNotEqual(unknownGroup.outcome, .blank)
        let paletteSummary = ReviewModel.paletteSummary(for: model.groups)
        XCTAssertEqual(paletteSummary.correct, 1)
        XCTAssertEqual(paletteSummary.blank, 0, "Unknown review outcome must not be counted as blank in palette summary")
        if case let .unsupported(id, _, _, _, _) = unknownGroup.item {
            XCTAssertEqual(id, "item-future")
        } else {
            XCTFail("Expected unsupported QuestionItem for future questionType, got \(unknownGroup.item)")
        }

        let knownGroup = try XCTUnwrap(model.groups.first { $0.id == "item-known" })
        XCTAssertEqual(knownGroup.outcome, .correct)
    }

    func testAccountDeletionPreservesUnknownBlockerSoDeletionStaysBlocked() throws {
        let json = Data(
            """
            {
              "canDelete": false,
              "blockers": ["FUTURE_BLOCKER", "ATTEMPT_IN_PROGRESS"],
              "unusedAttempts": 0,
              "pendingGrading": false
            }
            """.utf8
        )
        let dto = try JSONDecoder().decode(
            Components.Schemas.AccountDeletionCheckResponse.self,
            from: json
        )
        let mapped = dto.blockers.map { DeletionBlocker(rawValue: $0.rawValue) ?? .unknown }
        XCTAssertEqual(mapped, [.unknown, .attemptInProgress])
    }

    func testResultEvaluationUnknownQuestionTypeAndDifficultyRenderUpdateCopyWithoutRawUnknownDefault() throws {
        let json = Data(
            """
            {
              "attemptId": "att-eval-unknown",
              "examName": "Đề thử",
              "state": "SCORED",
              "regrading": false,
              "reviewAvailable": false,
              "compensated": false,
              "essayAiPending": false,
              "evaluation": {
                "level": { "code": "FAIR", "rate": 0.5 },
                "rate": 0.5,
                "correct": 2,
                "partial": 0,
                "wrong": 2,
                "blank": 0,
                "pendingReview": 0,
                "questionTypeStats": [
                  { "questionType": "FUTURE_QTYPE_1", "total": 2, "correct": 1, "partial": 0, "wrong": 1, "blank": 0, "rate": 0.5, "level": { "code": "FAIR", "rate": 0.5 } },
                  { "questionType": "FUTURE_QTYPE_2", "total": 2, "correct": 1, "partial": 0, "wrong": 1, "blank": 0, "rate": 0.5, "level": { "code": "FAIR", "rate": 0.5 } }
                ],
                "difficultyStats": [
                  { "levelCode": "FUTURE_LVL_1", "total": 2, "correct": 1, "partial": 0, "wrong": 1, "blank": 0, "rate": 0.5, "level": { "code": "FAIR", "rate": 0.5 } },
                  { "levelCode": "FUTURE_LVL_2", "total": 2, "correct": 1, "partial": 0, "wrong": 1, "blank": 0, "rate": 0.5, "level": { "code": "FAIR", "rate": 0.5 } }
                ]
              }
            }
            """.utf8
        )
        let dto = try makeISO8601Decoder().decode(Components.Schemas.AttemptResultResponse.self, from: json)
        let result = AttemptResult(dto: dto, fallbackAttemptId: "att-eval-unknown")
        let evaluation = try XCTUnwrap(result.evaluation)

        XCTAssertEqual(evaluation.questionTypeStats.count, 2)
        XCTAssertNotEqual(
            evaluation.questionTypeStats[0].id,
            evaluation.questionTypeStats[1].id,
            "Multiple unknown questionTypeStats rows must have distinct ForEach IDs"
        )
        XCTAssertEqual(evaluation.difficultyStats.count, 2)
        XCTAssertNotEqual(
            evaluation.difficultyStats[0].id,
            evaluation.difficultyStats[1].id,
            "Multiple unknown difficultyStats rows must have distinct ForEach IDs"
        )

        for locale in [AppLocale.vi, .en] {
            let expected = UnknownDataStrings.updateToView(locale: locale)
            let qTitle = AnalysisFormat.questionTypeTitle(evaluation.questionTypeStats[0].questionType, locale: locale)
            let dTitle = evaluation.difficultyStats[0].displayName(locale: locale)
            XCTAssertEqual(qTitle, expected)
            XCTAssertEqual(dTitle, expected)
            XCTAssertFalse(qTitle.contains("UNKNOWN_DEFAULT"))
            XCTAssertFalse(dTitle.contains("UNKNOWN_DEFAULT"))
        }
    }

    func testSupportUploadAndStatusMapUnknownUploadStateToUnknownNotUnknownDefault() async throws {
        let fileId = "00000000-0000-4000-8000-000000000042"
        let uploadJSON = Data(#"{"fileId":"\#(fileId)","state":"FUTURE_UPLOAD_STATE"}"#.utf8)
        let transport = ContractFakeTransport()
        transport.register(method: .put, path: "/api/v1/me/support/uploads/msg-1/file-1") { _ in
            (HTTPResponse(status: .ok, headerFields: [.contentType: "application/json"]), HTTPBody(uploadJSON))
        }
        transport.register(method: .get, path: "/api/v1/me/support/uploads/msg-1/file-1") { _ in
            (HTTPResponse(status: .ok, headerFields: [.contentType: "application/json"]), HTTPBody(uploadJSON))
        }

        let tokenStore = InMemoryTokenStore(
            initialTokens: SessionTokens(
                accessToken: "test-token",
                refreshToken: "test-refresh",
                accessExpiresIn: 3600,
                refreshExpiresIn: 86_400,
                mustChangePassword: false
            )
        )
        let apiClient = MobileAPIClient(
            serverURL: URL(string: "https://api.thi360.test")!,
            tokenStore: tokenStore,
            transport: transport,
            localeProvider: { .vi }
        )
        let gateway = SupportGateway(client: apiClient.authenticatedClient)

        let uploaded = try await gateway.upload(
            SupportSelection(media: .png, data: Data([0x89, 0x50, 0x4E, 0x47])),
            key: "msg-1",
            fileKey: "file-1",
            name: "proof.png"
        )
        XCTAssertEqual(uploaded.state, "UNKNOWN", "Unknown upload state must map to UNKNOWN, never UNKNOWN_DEFAULT")
        XCTAssertNotEqual(uploaded.state, "UNKNOWN_DEFAULT")

        let checkedRaw = try await gateway.status(uploaded, key: "msg-1")
        let checked = try XCTUnwrap(checkedRaw)
        XCTAssertEqual(checked.state, "UNKNOWN", "Unknown status state must map to UNKNOWN, never UNKNOWN_DEFAULT")
        XCTAssertNotEqual(checked.state, "UNKNOWN_DEFAULT")
    }

    @MainActor
    func testUnknownDataViewsRenderLocalizedCopyWithoutRawKeysInViAndEn() throws {
        let unsupportedItem = QuestionItem.unsupported(
            id: "item-unsupported-1",
            displayNo: 1,
            points: 1.0,
            stem: nil,
            rawType: "FUTURE_QTYPE"
        )

        let unknownResultJSON = Data(
            """
            {
              "attemptId": "att-unknown-view",
              "examName": "Đề thử",
              "state": "FUTURE_RESULT_STATE",
              "regrading": false,
              "reviewAvailable": false,
              "compensated": false,
              "essayAiPending": false
            }
            """.utf8
        )
        let unknownResult = AttemptResult(
            dto: try makeISO8601Decoder().decode(Components.Schemas.AttemptResultResponse.self, from: unknownResultJSON),
            fallbackAttemptId: "att-unknown-view"
        )

        let unknownReviewJSON = Data(
            """
            {
              "attemptId": "att-review-unknown-view",
              "state": "SCORED",
              "parts": [
                { "partId": "p1", "partCode": "P1", "partName": "Phần 1", "ord": 1, "state": "CLOSED" }
              ],
              "items": [
                {
                  "itemId": "item-future-view",
                  "partId": "p1",
                  "ord": 1,
                  "displayNo": 1,
                  "questionType": "FUTURE_QTYPE",
                  "pointsMax": 1.0,
                  "outcome": "FUTURE_OUTCOME"
                }
              ]
            }
            """.utf8
        )
        let unknownReviewModel = ReviewMapper.map(
            try makeISO8601Decoder().decode(Components.Schemas.AttemptReviewResponse.self, from: unknownReviewJSON)
        )

        let (sessionStore, _, _, _) = try SessionTestFactory.makeContractStack(
            initialTokens: AccountTestFactory.sampleTokens()
        )
        let resultRepo = ResultRepository(apiClient: sessionStore.apiClient)
        let resultVM = ResultViewModel(attemptId: unknownResult.attemptId, repository: resultRepo)
        resultVM.setStateForTesting(loadState: .loaded(value: unknownResult, stale: false))

        let reviewVM = ReviewViewModel(
            attemptId: unknownReviewModel.attemptId,
            repository: resultRepo,
            assetSource: ResultViewTestHelper.makeOfflineAssetSource(attemptId: unknownReviewModel.attemptId)
        )
        reviewVM.setModelForTesting(unknownReviewModel, selectedPartIndex: 0)

        for locale in [AppLocale.vi, .en] {
            // 1. UnsupportedQuestionCardView
            let (qWin, _, _, qSink) = ResultViewTestHelper.host(
                UnsupportedQuestionCardView(item: unsupportedItem, locale: locale),
                size: CGSize(width: 390, height: 240)
            )
            defer { qWin.isHidden = true }
            let renderedTitle = try XCTUnwrap(qSink.nodes["question.unsupported.title.item-unsupported-1"]?.label)
            let renderedBody = try XCTUnwrap(qSink.nodes["question.unsupported.item-unsupported-1"]?.label)
            let expectedQuestionHeading = QuestionStrings.questionLabel(no: 1, locale: locale)
            XCTAssertEqual(renderedTitle, expectedQuestionHeading)
            XCTAssertEqual(renderedBody, UnknownDataStrings.questionMessage(locale: locale))
            XCTAssertFalse(renderedTitle.contains("question.number"))

            // 2. ResultView unknownStateCard
            let (resWin, _, resSink, _) = ResultViewTestHelper.host(
                ResultView(
                    viewModel: resultVM,
                    locale: locale,
                    onOpenReview: { _ in },
                    onContinueAttempt: { _ in },
                    onGoMyExams: {},
                    onGoHistory: {},
                    autoLoadOnAppear: false
                ),
                size: CGSize(width: 390, height: 844)
            )
            defer { resWin.isHidden = true }

            let historyBtn = try XCTUnwrap(resSink.nodes["result.unknownState.toHistoryButton"]?.label)
            let myExamsBtn = try XCTUnwrap(resSink.nodes["result.unknownState.toMyExamsButton"]?.label)
            XCTAssertEqual(historyBtn, ResultStrings.text("result.backToHistory", locale: locale))
            XCTAssertEqual(myExamsBtn, ResultStrings.text("result.actions.myExams", locale: locale))
            XCTAssertFalse(historyBtn.contains("result."))
            XCTAssertFalse(myExamsBtn.contains("result."))

            // 3. ReviewView unknown outcome palette cell
            let (revWin, _, revSink, _) = ResultViewTestHelper.host(
                ReviewView(
                    viewModel: reviewVM,
                    locale: locale,
                    onBackToResult: {},
                    onGoMyExams: {},
                    onGoHistory: {},
                    autoLoadOnAppear: false
                ),
                size: CGSize(width: 390, height: 844)
            )
            defer { revWin.isHidden = true }

            let cellLabel = try XCTUnwrap(revSink.nodes["review.palette.cell.item-future-view"]?.label)
            XCTAssertTrue(
                cellLabel.contains(UnknownDataStrings.updateToView(locale: locale)),
                "Review palette cell (\(locale)) must include localized update copy, got: \(cellLabel)"
            )
            XCTAssertFalse(
                cellLabel.contains("review.outcomes.UNKNOWN"),
                "Review palette cell (\(locale)) must not leak raw key 'review.outcomes.UNKNOWN'"
            )
        }
    }
}
