import Foundation
import SwiftUI
import UIKit
import XCTest
@testable import Thi360

@MainActor
final class UnknownDataEvidenceSnapshotTests: XCTestCase {
    private let viewportSize = CGSize(width: 390, height: 844)

    func testUnknownDataScreensRenderCleanlyInViEnLightAndDark() async throws {
        let decoder = JSONDecoder()
        decoder.dateDecodingStrategy = .iso8601

        // 1. UnsupportedQuestionCardView
        let unsupportedItem = QuestionItem.unsupported(
            id: "item-unsupported-snap",
            displayNo: 1,
            points: 1.0,
            stem: nil,
            rawType: "FUTURE_QTYPE"
        )

        // 2. PlayerView in .unsupportedAttemptState
        let (sharedAttempt, _) = try PlayerTestFixtures.decodeAttemptState(variant: "in-progress-shared")
        let encoder = JSONEncoder()
        encoder.dateEncodingStrategy = .iso8601
        let encodedAttempt = try encoder.encode(sharedAttempt)
        var attemptObj = try XCTUnwrap(JSONSerialization.jsonObject(with: encodedAttempt) as? [String: Any])
        attemptObj["state"] = "FUTURE_ATTEMPT_STATE"
        let unknownAttemptData = try JSONSerialization.data(withJSONObject: attemptObj)
        let unknownAttempt = try MobileAPIClient.makeJSONDecoder().decode(
            Components.Schemas.AttemptStateResponse.self,
            from: unknownAttemptData
        )
        var unknownPlayerState = EngineState.initial(isOnline: true)
        unknownPlayerState.load = .loaded(value: (), stale: false)
        unknownPlayerState.attempt = unknownAttempt
        unknownPlayerState.session = .readOnly(.unsupportedAttemptState)

        // 3. ResultView with unknown state
        let unknownResultJSON = Data(
            """
            {
              "attemptId": "att-unknown-snap",
              "examName": "Đề thi đánh giá tư duy",
              "examKindCode": "TSA",
              "scope": "FULL",
              "attemptNo": 1,
              "state": "FUTURE_RESULT_STATE",
              "endReason": "FUTURE_END_REASON",
              "regrading": false,
              "reviewAvailable": false,
              "compensated": false,
              "essayAiPending": false
            }
            """.utf8
        )
        let unknownResult = AttemptResult(
            dto: try decoder.decode(Components.Schemas.AttemptResultResponse.self, from: unknownResultJSON),
            fallbackAttemptId: "att-unknown-snap"
        )

        // 4. ReviewView with unknown question & outcome
        let unknownReviewJSON = Data(
            """
            {
              "attemptId": "att-review-unknown-snap",
              "state": "SCORED",
              "parts": [
                { "partId": "p1", "partCode": "P1", "partName": "Phần 1", "ord": 1, "state": "CLOSED" }
              ],
              "items": [
                {
                  "itemId": "item-future-snap",
                  "partId": "p1",
                  "ord": 1,
                  "displayNo": 1,
                  "questionType": "FUTURE_QTYPE",
                  "pointsMax": 1.0,
                  "outcome": "FUTURE_OUTCOME"
                },
                {
                  "itemId": "item-known-snap",
                  "partId": "p1",
                  "ord": 2,
                  "displayNo": 2,
                  "questionType": "SINGLE_CHOICE",
                  "pointsMax": 1.0,
                  "outcome": "CORRECT",
                  "earnedPoints": 1.0,
                  "stem": "<p>2 + 2 = ?</p>",
                  "body": {
                    "type": "SINGLE_CHOICE",
                    "options": [{ "id": "a", "content": "4" }, { "id": "b", "content": "5" }]
                  }
                }
              ]
            }
            """.utf8
        )
        let unknownReviewModel = ReviewMapper.map(
            try decoder.decode(Components.Schemas.AttemptReviewResponse.self, from: unknownReviewJSON)
        )

        // 5. NotificationsView with an unknown kind alongside a known announcement
        let notificationsPageJSON = Data(
            """
            {
              "items": [
                {
                  "id": "00000000-0000-4000-8000-000000000101",
                  "kind": "FUTURE_NOTIFICATION_KIND",
                  "createdAt": "2026-12-15T09:30:00Z",
                  "readAt": null
                },
                {
                  "id": "00000000-0000-4000-8000-000000000102",
                  "kind": "ANNOUNCEMENT",
                  "title": "Lịch mở đợt thi thử tháng 12",
                  "body": "Hệ thống đã mở thêm đề thi thử mới cho kỳ thi ĐGNL.",
                  "createdAt": "2026-12-14T08:00:00Z",
                  "readAt": "2026-12-14T09:00:00Z"
                }
              ],
              "page": 0,
              "size": 20,
              "totalItems": 2,
              "totalPages": 1
            }
            """.utf8
        )

        let (sessionStore, _, _, _) = try SessionTestFactory.makeContractStack(
            initialTokens: AccountTestFactory.sampleTokens()
        ) { transport in
            transport.registerJSON(
                method: .get,
                path: "/api/v1/me/notifications",
                statusCode: 200,
                data: notificationsPageJSON
            )
        }

        let resultRepo = ResultRepository(apiClient: sessionStore.apiClient)
        let resultVM = ResultViewModel(attemptId: unknownResult.attemptId, repository: resultRepo)
        resultVM.setStateForTesting(loadState: .loaded(value: unknownResult, stale: false))

        let reviewVM = ReviewViewModel(
            attemptId: unknownReviewModel.attemptId,
            repository: resultRepo,
            assetSource: ResultViewTestHelper.makeOfflineAssetSource(attemptId: unknownReviewModel.attemptId)
        )
        reviewVM.setModelForTesting(unknownReviewModel, selectedPartIndex: 0)

        let notificationsRepo = NotificationsRepository(apiClient: sessionStore.apiClient)
        let notificationsVM = NotificationsViewModel(repository: notificationsRepo)
        await notificationsVM.loadInitial()

        for locale in [AppLocale.vi, .en] {
            let loc = locale.rawValue

            try captureLightAndDark(prefix: "unsupported-question-\(loc)", locale: locale) {
                UnsupportedQuestionCardScreenWrapper(item: unsupportedItem, locale: locale)
            }

            try captureLightAndDark(prefix: "player-unknown-attempt-state-\(loc)", locale: locale) {
                PlayerView(
                    attemptId: unknownAttempt.attemptId,
                    engineState: unknownPlayerState,
                    localUI: PlayerLocalUI(),
                    bodies: [:],
                    locale: locale,
                    idiomOverride: .phone
                )
            }

            try captureLightAndDark(prefix: "result-unknown-state-\(loc)", locale: locale) {
                NavigationStack {
                    ResultView(
                        viewModel: resultVM,
                        locale: locale,
                        onOpenReview: { _ in },
                        onContinueAttempt: { _ in },
                        onGoMyExams: {},
                        onGoHistory: {},
                        autoLoadOnAppear: false
                    )
                }
            }

            try captureLightAndDark(prefix: "review-unknown-outcome-\(loc)", locale: locale) {
                NavigationStack {
                    ReviewView(
                        viewModel: reviewVM,
                        locale: locale,
                        onBackToResult: {},
                        onGoMyExams: {},
                        onGoHistory: {},
                        autoLoadOnAppear: false
                    )
                }
            }

            try captureLightAndDark(prefix: "notifications-unknown-kind-\(loc)", locale: locale) {
                NavigationStack {
                    NotificationsView(
                        viewModel: notificationsVM,
                        locale: locale,
                        onOpenAttemptResult: { _ in },
                        autoLoadOnAppear: false
                    )
                }
            }
        }
    }

    private func captureLightAndDark<Content: View>(
        prefix: String,
        locale: AppLocale,
        @ViewBuilder content: () -> Content
    ) throws {
        let lightPNG = try capture(name: "\(prefix)-light", style: .light, locale: locale, content: content())
        let darkPNG = try capture(name: "\(prefix)-dark", style: .dark, locale: locale, content: content())
        XCTAssertNotEqual(lightPNG, darkPNG, "Light and dark captures for \(prefix) must differ")
    }

    private func capture<Content: View>(
        name: String,
        style: UIUserInterfaceStyle,
        locale: AppLocale,
        content: Content
    ) throws -> Data {
        let (win, _) = PlayerViewTestHost.host(
            content,
            size: viewportSize,
            style: style,
            sizeClass: .compact,
            locale: locale,
            settleSeconds: 0.12
        )
        defer { win.isHidden = true }

        let (img, png) = try HostedViewInspector.renderPNG(window: win, size: viewportSize)
        XCTAssertGreaterThan(png.count, 2048, "Snapshot \(name) unexpectedly empty")
        persistSnapshot(image: img, png: png, name: name)
        return png
    }

    private func persistSnapshot(image: UIImage, png: Data, name: String) {
        let attachment = XCTAttachment(image: image)
        attachment.name = "\(name).png"
        attachment.lifetime = .keepAlways
        add(attachment)

        let env = ProcessInfo.processInfo.environment
        let outputDir = [env["TEST_RUNNER_THI360_SNAPSHOT_DIR"], env["THI360_SNAPSHOT_DIR"]]
            .compactMap { $0?.trimmingCharacters(in: .whitespacesAndNewlines) }
            .first(where: { !$0.isEmpty })

        if let outputDir {
            let dirURL = URL(fileURLWithPath: outputDir, isDirectory: true)
            try? FileManager.default.createDirectory(at: dirURL, withIntermediateDirectories: true)
            try? png.write(to: dirURL.appendingPathComponent("\(name).png"))
        }
    }
}

private struct UnsupportedQuestionCardScreenWrapper: View {
    let item: QuestionItem
    let locale: AppLocale

    @Environment(\.brandPalette) private var palette

    var body: some View {
        VStack(alignment: .leading, spacing: 16) {
            UnsupportedQuestionCardView(item: item, locale: locale)
            Spacer()
        }
        .padding(16)
        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topLeading)
        .background(palette.bgPageColor.ignoresSafeArea())
    }
}
