import XCTest
@testable import Thi360

@MainActor
final class PaymentLogRedactionTests: XCTestCase {
    func testDemoOrdersFlowAndOldReturnLinkNeverLogVnpParamsOrTokens() async throws {
        let secretVnpHash = "HASH99887766AABBCC"
        let secretTxnRef = "DH26112600000199"
        let secretVnpAmount = "20000000"
        let secretToken = "demo-secret-orders-access-token"
        let secretRefresh = "refresh-secret-orders-01"

        let harness = try PaymentTestFactory.makeHarness(environment: .demo) { transport in
            try transport.registerFixture(
                method: .get,
                path: "/api/v1/me/orders",
                statusCode: 200,
                relativeFixturePath: "api/orders-list-200.json"
            )
            try transport.registerFixture(
                method: .get,
                path: "/api/v1/me/orders/DH261126000001",
                statusCode: 200,
                relativeFixturePath: "api/orders-detail-200-pending-payment.json"
            )
            try transport.registerFixture(
                method: .post,
                path: "/api/v1/me/orders/DH261126000001/cancel",
                statusCode: 200,
                relativeFixturePath: "api/orders-cancel-200.json"
            )
        }
        defer { try? FileManager.default.removeItem(at: harness.storeDirURL) }

        try harness.tokenStore.write(
            AccountTestFactory.sampleTokens(accessToken: secretToken, refreshToken: secretRefresh)
        )

        let listVM = OrdersViewModel(
            gateway: harness.gateway,
            clock: harness.clock,
            usernameProvider: { "student.demo" }
        )
        await listVM.loadFirstPage(isRefresh: false)

        let detailVM = OrderDetailViewModel(
            orderCode: "DH261126000001",
            gateway: harness.gateway,
            clock: harness.clock
        )
        await detailVM.load(isRefresh: false)
        detailVM.requestCancel()
        await detailVM.confirmCancel()

        let router = AppRouter()
        await router.inboundLinkRouter.notifySessionStateChanged(.active)
        let demoEnv = AppEnvironment(
            kind: .demo,
            apiBaseURL: URL(string: "https://thi360.zone17.click")!,
            webBaseURL: URL(string: "https://thi360.zone17.click")!
        )
        let returnURL = URL(
            string: "https://thi360.zone17.click/checkout/result/app?vnp_TxnRef=\(secretTxnRef)&vnp_Amount=\(secretVnpAmount)&vnp_ResponseCode=00&vnp_SecureHash=\(secretVnpHash)"
        )!
        XCTAssertTrue(router.handleIncomingURL(returnURL, environment: demoEnv))
        XCTAssertEqual(router.selectedDestination, .myExams)
        XCTAssertEqual(harness.transport.recordedRequests.filter { $0.path.contains("vnpay") }.count, 0)

        let entries = harness.logSink.recordedEntries
        XCTAssertFalse(entries.isEmpty, "Expected network logs from the orders flow")

        let secrets = [secretVnpHash, secretTxnRef, secretVnpAmount, secretToken, secretRefresh]
        for logEntry in entries {
            for secret in secrets {
                XCTAssertFalse(
                    logEntry.message.contains(secret),
                    "Demo log leaked '\(secret)' in entry: \(logEntry.message)"
                )
            }
        }
    }
}
