import AuthenticationServices
import XCTest
@testable import Thi360

@MainActor
final class WebAuthPaymentBrowserTests: XCTestCase {
    private final class StubAuthSession: PaymentAuthSessionControlling {
        var prefersEphemeralWebBrowserSession: Bool = false
        weak var presentationContextProvider: (any ASWebAuthenticationPresentationContextProviding)?
        let startResult: Bool
        var onStart: ((StubAuthSession) -> Void)?
        private(set) var startCalledCount = 0
        private(set) var cancelCalledCount = 0

        init(startResult: Bool = true, onStart: ((StubAuthSession) -> Void)? = nil) {
            self.startResult = startResult
            self.onStart = onStart
        }

        func start() -> Bool {
            startCalledCount += 1
            if startResult {
                onStart?(self)
            }
            return startResult
        }

        func cancel() {
            cancelCalledCount += 1
        }
    }

    func testAbsoluteAndRelativePaymentURLResolution() {
        let apiBase = URL(string: "https://api.thi360.test")!

        let absolute = PaymentURLResolver.resolve(
            "https://sandbox.vnpayment.vn/paymentv2/vpcpay.html?vnp_Amount=20000000",
            apiBaseURL: apiBase
        )
        XCTAssertEqual(
            absolute?.absoluteString,
            "https://sandbox.vnpayment.vn/paymentv2/vpcpay.html?vnp_Amount=20000000"
        )

        let relative = PaymentURLResolver.resolve(
            "/mock-vnpay/pay?vnp_TxnRef=DH26112600000101",
            apiBaseURL: apiBase
        )
        XCTAssertEqual(
            relative?.absoluteString,
            "https://api.thi360.test/mock-vnpay/pay?vnp_TxnRef=DH26112600000101"
        )

        XCTAssertNil(PaymentURLResolver.resolve("javascript:alert(1)", apiBaseURL: apiBase))
        XCTAssertNil(PaymentURLResolver.resolve("   ", apiBaseURL: apiBase))
    }

    func testOpensASWebAuthenticationSessionWithEphemeralAndHttpsCallback() async {
        var capturedURL: URL?
        var capturedHost: String?
        var capturedPath: String?
        var capturedSession: StubAuthSession?
        let callbackURL = URL(string: "https://thi360.zone17.click/checkout/result/app?vnp_TxnRef=DH1&vnp_ResponseCode=00")!

        let browser = WebAuthPaymentBrowser(
            callbackHost: "thi360.zone17.click",
            callbackPath: "/checkout/result/app",
            authSessionFactory: { url, host, path, completion in
                capturedURL = url
                capturedHost = host
                capturedPath = path
                let stub = StubAuthSession(startResult: true) { _ in
                    completion(callbackURL, nil)
                }
                capturedSession = stub
                return stub
            },
            safariFallbackPresenter: { _, _ in
                XCTFail("Safari fallback must not run when ASWebAuthenticationSession succeeds")
                return false
            }
        )

        let target = URL(string: "https://sandbox.vnpayment.vn/paymentv2/vpcpay.html?vnp_TxnRef=DH1")!
        let outcome = await browser.open(target)

        XCTAssertEqual(outcome, .callback(callbackURL))
        XCTAssertEqual(capturedURL, target)
        XCTAssertEqual(capturedHost, "thi360.zone17.click")
        XCTAssertEqual(capturedPath, "/checkout/result/app")
        XCTAssertEqual(capturedSession?.prefersEphemeralWebBrowserSession, true)
        XCTAssertNotNil(capturedSession?.presentationContextProvider)
    }

    func testCanceledLoginReturnsDismissedWithoutFallback() async {
        var fallbackCalled = false
        let browser = WebAuthPaymentBrowser(
            callbackHost: "thi360.zone17.click",
            callbackPath: "/checkout/result/app",
            authSessionFactory: { _, _, _, completion in
                StubAuthSession(startResult: true) { _ in
                    completion(nil, ASWebAuthenticationSessionError(.canceledLogin))
                }
            },
            safariFallbackPresenter: { _, _ in
                fallbackCalled = true
                return true
            }
        )

        let outcome = await browser.open(URL(string: "https://sandbox.vnpayment.vn/pay")!)
        XCTAssertEqual(outcome, .dismissed)
        XCTAssertFalse(fallbackCalled)
    }

    override func tearDown() {
        PaymentRoutesCoordinator.shared.resetMemory()
        super.tearDown()
    }

    func testStartReturningFalseFallsBackToSafariAndKeepsPendingOrder() async throws {
        var authSessionCreatedCount = 0
        var fallbackURL: URL?
        let targetURL = URL(string: "http://localhost:3000/mock-vnpay/pay?vnp_TxnRef=DH26112600000101&vnp_SecureHash=fixture-vnpay-hash")!
        let browser = WebAuthPaymentBrowser(
            callbackHost: "thi360.zone17.click",
            callbackPath: "/checkout/result/app",
            authSessionFactory: { _, _, _, _ in
                authSessionCreatedCount += 1
                return StubAuthSession(startResult: false)
            },
            safariFallbackPresenter: { url, _ in
                fallbackURL = url
                return true
            }
        )

        let harness = try PaymentTestFactory.makeHarness { transport in
            try PaymentTestFactory.registerExamCheckoutDefaults(on: transport)
            try transport.registerFixture(
                method: .post,
                path: "/api/v1/me/orders",
                statusCode: 201,
                relativeFixturePath: "api/orders-create-201-redirect.json"
            )
        }
        defer { try? FileManager.default.removeItem(at: harness.storeDirURL) }

        let vm = CheckoutViewModel(
            code: "EXAM-DEMO-01",
            gateway: harness.gateway,
            paymentBrowser: browser,
            pendingOrderStore: harness.pendingOrderStore,
            apiBaseURL: harness.sessionStore.apiClient.serverURL,
            clock: harness.clock
        )
        await vm.loadAll()
        await vm.createOrder()

        XCTAssertEqual(authSessionCreatedCount, 1)
        XCTAssertEqual(fallbackURL, targetURL)
        XCTAssertEqual(vm.submit, .idle)
        let pending = await harness.pendingOrderStore.readValid(now: harness.clock.now)
        XCTAssertEqual(pending?.orderCode, "DH261126000001")
    }

    func testBothBrowsersFailingShowsGenericErrorAndClearsPendingOrder() async throws {
        var authSessionCreatedCount = 0
        let browser = WebAuthPaymentBrowser(
            callbackHost: "thi360.zone17.click",
            callbackPath: "/checkout/result/app",
            authSessionFactory: { _, _, _, _ in
                authSessionCreatedCount += 1
                return StubAuthSession(startResult: false)
            },
            safariFallbackPresenter: { _, _ in false }
        )

        let harness = try PaymentTestFactory.makeHarness { transport in
            try PaymentTestFactory.registerExamCheckoutDefaults(on: transport)
            try transport.registerFixture(
                method: .post,
                path: "/api/v1/me/orders",
                statusCode: 201,
                relativeFixturePath: "api/orders-create-201-redirect.json"
            )
        }
        defer { try? FileManager.default.removeItem(at: harness.storeDirURL) }

        let vm = CheckoutViewModel(
            code: "EXAM-DEMO-01",
            gateway: harness.gateway,
            paymentBrowser: browser,
            pendingOrderStore: harness.pendingOrderStore,
            apiBaseURL: harness.sessionStore.apiClient.serverURL,
            clock: harness.clock
        )
        await vm.loadAll()
        await vm.createOrder()

        XCTAssertEqual(authSessionCreatedCount, 1)
        XCTAssertEqual(vm.submit, .failed(.generic))
        let pending = await harness.pendingOrderStore.readValid(now: harness.clock.now)
        XCTAssertNil(pending, "Pending order must be cleared when no OS browser surface can open")
    }

    func testAssociatedDomainsCode1FallsBackToSafari() async {
        let target = URL(string: "https://sandbox.vnpayment.vn/paymentv2/vpcpay.html?vnp_TxnRef=DH2")!
        let errorVariants: [(label: String, error: NSError)] = [
            (
                "localizedDescription",
                NSError(
                    domain: ASWebAuthenticationSessionErrorDomain,
                    code: ASWebAuthenticationSessionError.Code.canceledLogin.rawValue,
                    userInfo: [
                        NSLocalizedDescriptionKey: "Application with identifier vn.unicom.thi360 is not associated with domain thi360.vn. Using HTTPS callbacks requires Associated Domains using the webcredentials service type for thi360.vn."
                    ]
                )
            ),
            (
                "localizedFailureReason",
                NSError(
                    domain: ASWebAuthenticationSessionErrorDomain,
                    code: ASWebAuthenticationSessionError.Code.canceledLogin.rawValue,
                    userInfo: [
                        NSLocalizedFailureReasonErrorKey: "Missing Associated Domains entitlement for domain thi360.vn"
                    ]
                )
            ),
            (
                "debugDescription",
                NSError(
                    domain: ASWebAuthenticationSessionErrorDomain,
                    code: ASWebAuthenticationSessionError.Code.canceledLogin.rawValue,
                    userInfo: [
                        NSDebugDescriptionErrorKey: "HTTPS callback requires webcredentials service type"
                    ]
                )
            ),
            (
                "underlyingError",
                NSError(
                    domain: ASWebAuthenticationSessionErrorDomain,
                    code: ASWebAuthenticationSessionError.Code.canceledLogin.rawValue,
                    userInfo: [
                        NSUnderlyingErrorKey: NSError(
                            domain: "SafariViewService",
                            code: 1,
                            userInfo: [NSLocalizedDescriptionKey: "App is not associated with domain thi360.vn"]
                        )
                    ]
                )
            )
        ]

        for variant in errorVariants {
            var safariFallbackCount = 0
            var capturedFallbackURL: URL?
            var capturedDismiss: (@MainActor () -> Void)?
            var dismissInvokedCount = 0

            let browser = WebAuthPaymentBrowser(
                callbackHost: "thi360.vn",
                callbackPath: "/checkout/result/app",
                authSessionFactory: { _, _, _, completion in
                    StubAuthSession(startResult: true) { _ in
                        completion(nil, variant.error)
                    }
                },
                safariFallbackPresenter: { url, onDismissed in
                    safariFallbackCount += 1
                    capturedFallbackURL = url
                    capturedDismiss = onDismissed
                    return true
                },
                onFallbackDismissed: {
                    dismissInvokedCount += 1
                }
            )

            let outcome = await browser.open(target)
            XCTAssertEqual(outcome, .openedFallback, "Expected Safari fallback for \(variant.label)")
            XCTAssertEqual(safariFallbackCount, 1, "Expected 1 Safari presentation for \(variant.label)")
            XCTAssertEqual(capturedFallbackURL, target, "Expected exact payment URL for \(variant.label)")
            capturedDismiss?()
            XCTAssertEqual(dismissInvokedCount, 1, "Expected onFallbackDismissed invocation for \(variant.label)")
        }

        let failingFallbackBrowser = WebAuthPaymentBrowser(
            callbackHost: "thi360.vn",
            callbackPath: "/checkout/result/app",
            authSessionFactory: { _, _, _, completion in
                StubAuthSession(startResult: true) { _ in
                    completion(nil, errorVariants[0].error)
                }
            },
            safariFallbackPresenter: { _, _ in false }
        )
        let failedOutcome = await failingFallbackBrowser.open(target)
        XCTAssertEqual(failedOutcome, .failedToOpen)
    }

    func testLoopbackAndDevDefaultBypassASWebAuthenticationSession() async {
        let target = URL(string: "http://localhost:3000/mock-vnpay/pay?vnp_TxnRef=DH3")!
        let loopbackHosts = ["localhost", "LOCALHOST", "127.0.0.1", "::1", "[::1]", "0.0.0.0", "192.168.1.25"]

        for host in loopbackHosts {
            var authSessionCreatedCount = 0
            var safariFallbackCount = 0
            var capturedFallbackURL: URL?
            var capturedDismiss: (@MainActor () -> Void)?
            var dismissInvokedCount = 0

            let browser = WebAuthPaymentBrowser(
                callbackHost: host,
                callbackPath: "/checkout/result/app",
                authSessionFactory: { _, _, _, completion in
                    authSessionCreatedCount += 1
                    return StubAuthSession(startResult: true) { _ in
                        completion(
                            nil,
                            NSError(
                                domain: ASWebAuthenticationSessionErrorDomain,
                                code: ASWebAuthenticationSessionError.Code.canceledLogin.rawValue,
                                userInfo: [
                                    NSLocalizedDescriptionKey: "Application with identifier vn.unicom.thi360 is not associated with domain \(host)."
                                ]
                            )
                        )
                    }
                },
                safariFallbackPresenter: { url, onDismissed in
                    safariFallbackCount += 1
                    capturedFallbackURL = url
                    capturedDismiss = onDismissed
                    return true
                },
                onFallbackDismissed: {
                    dismissInvokedCount += 1
                }
            )

            let outcome = await browser.open(target)
            XCTAssertEqual(authSessionCreatedCount, 0, "Expected 0 ASWebAuthenticationSession creations for host \(host)")
            XCTAssertEqual(safariFallbackCount, 1, "Expected Safari fallback for host \(host)")
            XCTAssertEqual(capturedFallbackURL, target)
            XCTAssertEqual(outcome, .openedFallback)
            capturedDismiss?()
            XCTAssertEqual(dismissInvokedCount, 1)
        }

        if AppEnvironment.current.isDev {
            var defaultAuthCreatedCount = 0
            var defaultFallbackCount = 0
            let defaultBrowser = WebAuthPaymentBrowser(
                authSessionFactory: { _, _, _, completion in
                    defaultAuthCreatedCount += 1
                    return StubAuthSession(startResult: true) { _ in
                        completion(nil, ASWebAuthenticationSessionError(.canceledLogin))
                    }
                },
                safariFallbackPresenter: { _, _ in
                    defaultFallbackCount += 1
                    return true
                }
            )
            let outcome = await defaultBrowser.open(target)
            XCTAssertEqual(defaultAuthCreatedCount, 0)
            XCTAssertEqual(defaultFallbackCount, 1)
            XCTAssertEqual(outcome, .openedFallback)
        }
    }

    func testNonHttpsSchemeBypassesASWebAuthenticationSessionAndEligibilityMatrix() async {
        let target = URL(string: "http://localhost:3000/mock-vnpay/pay?vnp_TxnRef=DH4")!
        var authSessionCreatedCount = 0
        var safariFallbackCount = 0
        var dismissInvokedCount = 0
        var capturedDismiss: (@MainActor () -> Void)?

        let httpBrowser = WebAuthPaymentBrowser(
            callbackScheme: "http",
            callbackHost: "thi360.vn",
            callbackPath: "/checkout/result/app",
            authSessionFactory: { _, _, _, completion in
                authSessionCreatedCount += 1
                return StubAuthSession(startResult: true) { _ in
                    completion(nil, ASWebAuthenticationSessionError(.canceledLogin))
                }
            },
            safariFallbackPresenter: { _, onDismissed in
                safariFallbackCount += 1
                capturedDismiss = onDismissed
                return true
            },
            onFallbackDismissed: {
                dismissInvokedCount += 1
            }
        )

        let outcome = await httpBrowser.open(target)
        XCTAssertEqual(authSessionCreatedCount, 0)
        XCTAssertEqual(safariFallbackCount, 1)
        XCTAssertEqual(outcome, .openedFallback)
        capturedDismiss?()
        XCTAssertEqual(dismissInvokedCount, 1)

        XCTAssertTrue(WebAuthPaymentBrowser.isEligibleForHTTPSCallback(scheme: "https", host: "thi360.vn"))
        XCTAssertTrue(WebAuthPaymentBrowser.isEligibleForHTTPSCallback(scheme: "HTTPS", host: "thi360.zone17.click"))
        XCTAssertTrue(WebAuthPaymentBrowser.isEligibleForHTTPSCallback(scheme: "https", host: "123.thi360.vn"))

        XCTAssertFalse(WebAuthPaymentBrowser.isEligibleForHTTPSCallback(scheme: "http", host: "thi360.vn"))
        XCTAssertFalse(WebAuthPaymentBrowser.isEligibleForHTTPSCallback(scheme: "", host: "thi360.vn"))
        XCTAssertFalse(WebAuthPaymentBrowser.isEligibleForHTTPSCallback(scheme: "https", host: ""))
        XCTAssertFalse(WebAuthPaymentBrowser.isEligibleForHTTPSCallback(scheme: "https", host: "localhost"))
        XCTAssertFalse(WebAuthPaymentBrowser.isEligibleForHTTPSCallback(scheme: "https", host: "localhost."))
        XCTAssertFalse(WebAuthPaymentBrowser.isEligibleForHTTPSCallback(scheme: "https", host: "app.localhost"))
        XCTAssertFalse(WebAuthPaymentBrowser.isEligibleForHTTPSCallback(scheme: "https", host: "127.0.0.1"))
        XCTAssertFalse(WebAuthPaymentBrowser.isEligibleForHTTPSCallback(scheme: "https", host: "::1"))
        XCTAssertFalse(WebAuthPaymentBrowser.isEligibleForHTTPSCallback(scheme: "https", host: "[::1]"))
        XCTAssertFalse(WebAuthPaymentBrowser.isEligibleForHTTPSCallback(scheme: "https", host: "0.0.0.0"))
        XCTAssertFalse(WebAuthPaymentBrowser.isEligibleForHTTPSCallback(scheme: "https", host: "10.0.2.2"))
        XCTAssertFalse(WebAuthPaymentBrowser.isEligibleForHTTPSCallback(scheme: "https", host: "localhost:3000"))
    }

    func testPaymentRoutesWiringPassesSchemeHostAndHandlesFallbackDismissed() async throws {
        let harness = try PaymentTestFactory.makeHarness { transport in
            try transport.registerFixture(
                method: .get,
                path: "/api/v1/me/orders/DH261126000001",
                statusCode: 200,
                relativeFixturePath: "api/orders-detail-200-fulfilled.json"
            )
        }
        defer { try? FileManager.default.removeItem(at: harness.storeDirURL) }

        let router = AppRouter()
        let devEnv = AppEnvironment(
            kind: .dev,
            apiBaseURL: URL(string: "http://localhost:8080")!,
            webBaseURL: URL(string: "http://localhost:3000")!
        )
        let demoEnv = AppEnvironment(
            kind: .demo,
            apiBaseURL: URL(string: "https://thi360.zone17.click")!,
            webBaseURL: URL(string: "https://thi360.zone17.click")!
        )

        let devBrowser = try XCTUnwrap(
            PaymentRoutesCoordinator.shared.makePaymentBrowser(
                router: router,
                sessionStore: harness.sessionStore,
                environment: devEnv
            ) as? WebAuthPaymentBrowser
        )
        XCTAssertEqual(devBrowser.callbackScheme, "http")
        XCTAssertEqual(devBrowser.callbackHost, "localhost")
        XCTAssertFalse(
            WebAuthPaymentBrowser.isEligibleForHTTPSCallback(
                scheme: devBrowser.callbackScheme,
                host: devBrowser.callbackHost
            )
        )

        let demoBrowser = try XCTUnwrap(
            PaymentRoutesCoordinator.shared.makePaymentBrowser(
                router: router,
                sessionStore: harness.sessionStore,
                environment: demoEnv
            ) as? WebAuthPaymentBrowser
        )
        XCTAssertEqual(demoBrowser.callbackScheme, "https")
        XCTAssertEqual(demoBrowser.callbackHost, "thi360.zone17.click")
        XCTAssertTrue(
            WebAuthPaymentBrowser.isEligibleForHTTPSCallback(
                scheme: demoBrowser.callbackScheme,
                host: demoBrowser.callbackHost
            )
        )

        PaymentRoutesCoordinator.shared.handleFallbackDismissed(
            orderCode: "DH261126000001",
            router: router,
            sessionStore: harness.sessionStore
        )
        XCTAssertEqual(router.path(for: .home), [.paymentResult(.byOrder(orderCode: "DH261126000001"))])

        let resultVM = PaymentRoutesCoordinator.shared.resultViewModel(
            target: .byOrder(orderCode: "DH261126000001"),
            router: router,
            sessionStore: harness.sessionStore,
            environment: devEnv
        )
        PaymentRoutesCoordinator.shared.handleFallbackDismissed(
            orderCode: "DH261126000001",
            router: router,
            sessionStore: harness.sessionStore
        )
        let deadline = Date().addingTimeInterval(2.0)
        while Date() < deadline {
            if case .fulfilled = resultVM.state {
                break
            }
            try? await Task.sleep(nanoseconds: 10_000_000)
        }
        if case let .fulfilled(order) = resultVM.state {
            XCTAssertEqual(order.code, "DH261126000001")
        } else {
            XCTFail("Expected active PaymentResultViewModel to reload order on fallback dismissal, got \(resultVM.state)")
        }
    }
}
