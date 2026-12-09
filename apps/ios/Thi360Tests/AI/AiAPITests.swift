import Foundation
import OpenAPIRuntime
import XCTest
@testable import Thi360

@MainActor
final class AiAPITests: XCTestCase {
    private func makeStack() -> (AiAPI, ContractFakeTransport) {
        let transport = ContractFakeTransport()
        let tokenStore = InMemoryTokenStore(initialTokens: AccountTestFactory.sampleTokens())
        let apiClient = MobileAPIClient(
            serverURL: URL(string: "https://api.thi360.test")!,
            tokenStore: tokenStore,
            transport: transport,
            localeProvider: { .vi }
        )
        return (AiAPI(apiClient: apiClient), transport)
    }

    func testExplanationCreatedOnWebLoadsWithoutPostCreateAndRecordsView() async throws {
        let (api, transport) = makeStack()
        let readyData = try ContractFixtureLoader.loadApiFixture("ai-explanations-200-ready.json")
        let attemptId = "01a25c92-1831-732c-aade-b613509c1d8a"
        let itemId = "01a25c92-1882-774f-b2de-c031ce8a7bfb"
        let outputId = "f4dba1ba-850f-48e6-9a04-0565dd1e6c6f"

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

        let payload = try await api.listAttemptExplanations(attemptId: attemptId)

        XCTAssertEqual(payload.attemptId, attemptId)
        XCTAssertEqual(payload.locale, "vi")
        guard case let .ready(output) = payload.statesByItemId[itemId] else {
            return XCTFail("Expected .ready state for \(itemId)")
        }
        XCTAssertEqual(output.id, outputId)
        XCTAssertEqual(output.content.outcome, .wrong)
        XCTAssertTrue(output.content.whyCorrect?.contains(#"\(\frac{n(n+1)}{2}\)"#) == true)
        XCTAssertNotNil(output.content.whyChosenWrong)
        XCTAssertFalse(output.underReview)
        XCTAssertEqual(
            transport.callCount(method: .post, path: "/api/v1/me/attempts/\(attemptId)/ai-explanations/\(itemId)"),
            0,
            "Opening an explanation already created on web must not send POST create"
        )

        try await api.recordOutputView(outputId: output.id)
        XCTAssertEqual(
            transport.callCount(method: .post, path: "/api/v1/me/ai-outputs/\(outputId)/view"),
            1
        )
    }

    func testPost403NoBenefitPreservesErrorCodeAndDoesNotRetry() async throws {
        let (api, transport) = makeStack()
        let forbiddenData = try ContractFixtureLoader.loadApiFixture("ai-explanation-post-403-no-benefit.json")
        let attemptId = "01a25c92-1ebf-76e5-be30-29ec777b93c0"
        let itemId = "01a25c92-1ee5-7c95-849c-f128ad21ccdd"
        let postPath = "/api/v1/me/attempts/\(attemptId)/ai-explanations/\(itemId)"

        transport.registerJSON(
            method: .post,
            path: postPath,
            statusCode: 403,
            data: forbiddenData
        )

        do {
            _ = try await api.requestAttemptItemExplanation(attemptId: attemptId, itemId: itemId)
            XCTFail("Expected 403 AI_BENEFIT_NOT_INCLUDED to throw")
        } catch let error as AiRequestError {
            XCTAssertEqual(error, .benefitNotIncluded(code: "AI_BENEFIT_NOT_INCLUDED"))
        }

        XCTAssertEqual(
            transport.callCount(method: .post, path: postPath),
            1,
            "403 AI_BENEFIT_NOT_INCLUDED must never auto-retry"
        )
    }

    func testPost200GeneratingAnd409MediaNotSupported() async throws {
        let (api, transport) = makeStack()
        let post200 = try ContractFixtureLoader.loadApiFixture("ai-explanation-post-200.json")
        let post409 = try ContractFixtureLoader.loadApiFixture("ai-explanation-post-409-media.json")
        let attemptId = "01a25c92-1831-732c-aade-b613509c1d8a"
        let itemOk = "01a25c92-1882-774f-b2de-c031ce8a7bfb"
        let itemMedia = "01a25c92-1fac-7943-81a4-de2b823af7f5"

        transport.registerJSON(
            method: .post,
            path: "/api/v1/me/attempts/\(attemptId)/ai-explanations/\(itemOk)",
            statusCode: 200,
            data: post200
        )
        transport.registerJSON(
            method: .post,
            path: "/api/v1/me/attempts/\(attemptId)/ai-explanations/\(itemMedia)",
            statusCode: 409,
            data: post409
        )

        let state = try await api.requestAttemptItemExplanation(attemptId: attemptId, itemId: itemOk)
        XCTAssertEqual(state, .generating(previous: nil))

        do {
            _ = try await api.requestAttemptItemExplanation(attemptId: attemptId, itemId: itemMedia)
            XCTFail("Expected 409 AI_MEDIA_NOT_SUPPORTED")
        } catch let error as AiRequestError {
            XCTAssertEqual(error, .mediaNotSupported(code: "AI_MEDIA_NOT_SUPPORTED"))
        }
        XCTAssertEqual(
            transport.callCount(method: .post, path: "/api/v1/me/attempts/\(attemptId)/ai-explanations/\(itemMedia)"),
            1
        )
    }

    func testAllExplanationContractFixturesDecodeIntoDomainStates() async throws {
        let (api, transport) = makeStack()
        let cases: [(file: String, attemptId: String, itemId: String, check: (AiBlockState<AiExplanationContent>) -> Bool)] = [
            ("ai-explanations-200-creatable.json", "01a25c92-1831-732c-aade-b613509c1d8a", "01a25c92-1882-774f-b2de-c031ce8a7bfb", { $0 == .creatable }),
            ("ai-explanations-200-generating.json", "01a25c92-1831-732c-aade-b613509c1d8a", "01a25c92-1882-774f-b2de-c031ce8a7bfb", { $0 == .generating(previous: nil) }),
            ("ai-explanations-200-failed.json", "01a25c92-1cd2-79bb-8bdc-8db1b4946feb", "01a25c92-1cf9-7ba6-b17b-57d3cbbdb91a", { $0 == .failed(failure: .providerUnavailable, previous: nil) }),
            ("ai-explanations-200-paused.json", "01a25c92-1c5a-7118-bfef-bf32264243c9", "01a25c92-1c8b-77e1-916d-16d36e33b40a", { $0 == .paused }),
            ("ai-explanations-200-paused-with-output.json", "01a25c92-1831-732c-aade-b613509c1d8a", "01a25c92-1888-734f-a44a-babb3ee70055", { $0 == .paused }),
            ("ai-explanations-200-no-benefit.json", "01a25c92-1ebf-76e5-be30-29ec777b93c0", "01a25c92-1ee5-7c95-849c-f128ad21ccdd", { $0 == .noBenefit }),
            ("ai-explanations-200-media-unsupported.json", "01a25c92-1f80-7b19-aced-6dfd198e9187", "01a25c92-1fac-7943-81a4-de2b823af7f5", { $0 == .mediaUnsupported }),
            ("ai-explanations-200-under-review.json", "01a25c92-1db6-7a46-8398-a6f8fc3988c1", "01a25c92-1dda-7257-8538-da636cdb163a", {
                if case let .ready(output) = $0 { return output.underReview && output.content.outcome == .correct }
                return false
            })
        ]

        for entry in cases {
            let data = try ContractFixtureLoader.loadApiFixture(entry.file)
            transport.registerJSON(
                method: .get,
                path: "/api/v1/me/attempts/\(entry.attemptId)/ai-explanations",
                statusCode: 200,
                data: data
            )
            let payload = try await api.listAttemptExplanations(attemptId: entry.attemptId)
            let state = try XCTUnwrap(payload.statesByItemId[entry.itemId], "Missing item in \(entry.file)")
            XCTAssertTrue(entry.check(state), "Unexpected state \(state) for \(entry.file)")
        }
    }
}
