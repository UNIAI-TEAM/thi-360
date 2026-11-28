import Foundation
import XCTest

final class PortalPerformanceBenchmarkUITests: XCTestCase {
    private let timeout: TimeInterval = 15
    private var server: ContractFixtureHTTPServer?
    private var state: BenchmarkState?

    private static let entitlementId = "00000000-0000-7000-8000-0000000000e1"
    private static let attempt50Id = "10000000-0000-4000-8000-000000000001"
    private static let firstItemId = "40000000-0000-4000-8000-000000000001"
    private static let firstOptionId = "o1"
    private static let perfExamCode = "PERF-EXAM-50"

    private static let isoFormatter: ISO8601DateFormatter = {
        let fmt = ISO8601DateFormatter()
        fmt.formatOptions = [.withInternetDateTime, .withFractionalSeconds]
        return fmt
    }()

    private final class BenchmarkState: @unchecked Sendable {
        private let lock = NSLock()
        private let attempt50Template: [String: Any]
        private var _putDelaySeconds: TimeInterval = 0
        private var _putStarted = false
        private var _putResponded = false

        init(attempt50Template: [String: Any]) {
            self.attempt50Template = attempt50Template
        }

        func configureSlowPut(delaySeconds: TimeInterval) {
            lock.withLock {
                _putDelaySeconds = delaySeconds
                _putStarted = false
                _putResponded = false
            }
        }

        func markPutStartedAndGetDelay() -> TimeInterval {
            lock.withLock {
                _putStarted = true
                return _putDelaySeconds
            }
        }

        func markPutResponded() {
            lock.withLock {
                _putResponded = true
            }
        }

        var putResponded: Bool {
            lock.withLock { _putResponded }
        }

        var putCompleted: Bool {
            lock.withLock { _putStarted && _putResponded }
        }

        func makeAttempt50Payload() -> Data {
            let nowIso = PortalPerformanceBenchmarkUITests.isoFormatter.string(from: Date())
            let deadlineIso = PortalPerformanceBenchmarkUITests.isoFormatter.string(from: Date().addingTimeInterval(5400))
            let rewritten: [String: Any] = lock.withLock {
                var copy = attempt50Template
                copy["serverNow"] = nowIso
                copy["startedAt"] = nowIso
                copy["deadlineAt"] = deadlineIso
                if var parts = copy["parts"] as? [[String: Any]] {
                    for i in parts.indices {
                        parts[i]["startedAt"] = nowIso
                        parts[i]["deadlineAt"] = deadlineIso
                    }
                    copy["parts"] = parts
                }
                return copy
            }
            return (try? JSONSerialization.data(withJSONObject: rewritten)) ?? Data()
        }
    }

    override func setUpWithError() throws {
        continueAfterFailure = false

        let attempt50Data = try ContractFixtureHTTPServer.loadFixture("rich-text/attempt-50.json")
        let attempt50Template = try XCTUnwrap(JSONSerialization.jsonObject(with: attempt50Data) as? [String: Any])
        let benchmarkState = BenchmarkState(attempt50Template: attempt50Template)
        self.state = benchmarkState

        let catalog60Data = try Self.makeSixtyCardCatalogData()
        let access60Data = try Self.makeSixtyCardAccessData()
        let myExamsData = Data(
            #"{"items":[{"entitlementId":"\#(Self.entitlementId)","code":"\#(Self.perfExamCode)","name":"Đề mẫu tổng hợp Thi360 · 50 câu","examKind":{"code":"HSA","nameVi":"HSA","nameEn":"HSA"},"format":"FULL","scopeLabel":null,"buildMode":"STANDARD","coverUrl":null,"questionCount":{"min":50,"max":50},"durationMinutes":{"min":90,"max":90},"attemptsLeft":5,"attemptsTotal":5,"saleState":"ON_SALE","state":"READY","activeAttemptId":null,"activeAttemptState":null,"resultAttemptId":null,"hasPendingFulfillment":false,"pendingOrderCode":null,"actions":["START"],"bundles":[],"entitlementSource":"PURCHASE","classId":null,"className":null}]}"#.utf8
        )
        let filtersData = Data(#"{"kinds":[{"code":"HSA","nameVi":"HSA","nameEn":"HSA","count":60}],"formats":[{"code":"FULL","count":60}],"subjects":[],"parts":[],"catalogKinds":[{"code":"HSA","nameVi":"HSA","nameEn":"HSA"}]}"#.utf8)

        let httpServer = try ContractFixtureHTTPServer()
        try httpServer.registerStandardAuthFixtures()
        httpServer.register(method: "GET", path: "/api/v1/public/storefront/filters", statusCode: 200, body: filtersData)
        httpServer.register(method: "GET", path: "/api/v1/public/storefront/products", statusCode: 200, body: catalog60Data)
        httpServer.register(method: "POST", path: "/api/v1/me/exam-access/query", statusCode: 200, body: access60Data)
        httpServer.register(method: "GET", path: "/api/v1/me/exams", statusCode: 200, body: myExamsData)

        let entitlementId = Self.entitlementId
        let attempt50Id = Self.attempt50Id
        let perfExamCode = Self.perfExamCode

        httpServer.register(method: "GET", path: "/api/v1/me/entitlements/\(entitlementId)/prepare") { _, _, _ in
            let nowIso = Self.isoFormatter.string(from: Date())
            let json = """
            {
              "entitlementId":"\(entitlementId)",
              "examId":"20000000-0000-4000-8000-000000000001",
              "examCode":"\(perfExamCode)",
              "examName":"Đề mẫu tổng hợp Thi360 · 50 câu",
              "examKind":{"id":"00000000-0000-7000-8400-000000000101","code":"HSA","nameVi":"HSA","nameEn":"HSA"},
              "scope":"FULL",
              "partCode":null,
              "subject":null,
              "buildMode":"STANDARD",
              "grantSource":{"source":"PURCHASE","orderCode":"DH261128000001","grantedAt":"\(nowIso)"},
              "instructions":null,
              "timing":"PER_PART",
              "durationMinutes":90,
              "navigationMode":"FREE",
              "attemptsLeft":5,
              "servingStatus":"PUBLISHED",
              "openAttempt":null,
              "omittedGroups":[],
              "parts":[{"partCode":"P1","ord":0,"name":"Phần 1 · Tổng hợp 50 câu","required":true,"choiceTiming":"NONE","durationMinutes":90,"questionCount":50,"maxPoints":100}],
              "preChoice":null,
              "afterStartChoices":[],
              "answerFormats":["SINGLE_CHOICE","MULTIPLE_CHOICE","TRUE_FALSE","CLOZE","SHORT_ANSWER","MATCHING","ESSAY"],
              "listeningPolicy":null
            }
            """
            return ContractHTTPResponse(statusCode: 200, body: Data(json.utf8))
        }

        httpServer.register(method: "POST", path: "/api/v1/me/attempts") { _, _, _ in
            let json = #"{"attemptId":"\#(attempt50Id)","state":"IN_PROGRESS","resumed":true,"abortReason":null,"retryable":false}"#
            return ContractHTTPResponse(statusCode: 200, body: Data(json.utf8))
        }

        httpServer.register(method: "GET", path: "/api/v1/me/attempts/\(attempt50Id)") { _, _, _ in
            ContractHTTPResponse(statusCode: 200, body: benchmarkState.makeAttempt50Payload())
        }

        httpServer.register(method: "POST", path: "/api/v1/me/attempts/\(attempt50Id)/session") { _, _, _ in
            let nowIso = Self.isoFormatter.string(from: Date())
            let json = #"{"sessionId":"\#(UUID().uuidString.lowercased())","serverNow":"\#(nowIso)"}"#
            return ContractHTTPResponse(statusCode: 200, body: Data(json.utf8))
        }

        httpServer.register(method: "POST", path: "/api/v1/me/attempts/\(attempt50Id)/heartbeat") { _, _, _ in
            let nowIso = Self.isoFormatter.string(from: Date())
            let json = #"{"serverNow":"\#(nowIso)","state":"IN_PROGRESS"}"#
            return ContractHTTPResponse(statusCode: 200, body: Data(json.utf8))
        }

        httpServer.register(method: "PUT", path: "/api/v1/me/attempts/\(attempt50Id)/answers") { _, _, body in
            let delay = benchmarkState.markPutStartedAndGetDelay()
            if delay > 0 {
                Thread.sleep(forTimeInterval: delay)
            }
            let req = (try? JSONSerialization.jsonObject(with: body) as? [String: Any]) ?? [:]
            var results: [[String: Any]] = []
            if let changes = req["changes"] as? [[String: Any]] {
                for c in changes {
                    if let itemId = c["itemId"] as? String, let seq = c["seq"] as? NSNumber {
                        results.append(["itemId": itemId, "seq": seq.int64Value, "status": "SAVED", "reason": NSNull()])
                    }
                }
            }
            let resp: [String: Any] = [
                "results": results,
                "serverNow": Self.isoFormatter.string(from: Date())
            ]
            let data = (try? JSONSerialization.data(withJSONObject: resp)) ?? Data()
            benchmarkState.markPutResponded()
            return ContractHTTPResponse(statusCode: 200, body: data)
        }

        try httpServer.start()
        self.server = httpServer
    }

    override func tearDownWithError() throws {
        server?.stop()
        server = nil
        state = nil
    }

    func testOpenFiftyItemPartMedianWithinTwoSeconds() throws {
        let server = try XCTUnwrap(server)
        let suite = "vn.unicom.thi360.uitest.perf.open50.\(UUID().uuidString)"
        let keychainService = "vn.unicom.thi360.uitest.perf.open50.kc.\(UUID().uuidString)"
        let baseURL = "http://127.0.0.1:\(server.port)"

        let app = XCUIApplication()
        app.launchArguments = [
            "-uitest-defaults-suite", suite,
            "-uitest-reset-preferences",
            "-uitest-keychain-service", keychainService,
            "-uitest-reset-session",
            "-uitest-authenticated",
            "-uitest-destination", "myExams",
            "-uitest-api-base-url", baseURL
        ]
        app.launch()

        var durationsSeconds: [TimeInterval] = []
        let options = XCTMeasureOptions()
        options.iterationCount = 5
        options.invocationOptions = [.manuallyStart, .manuallyStop]

        measure(metrics: [XCTClockMetric()], options: options) {
            let myExamsStart = app.buttons["myExams.card.action.start.\(Self.perfExamCode)"].firstMatch
            let startButton = app.buttons["prepare.startButton"].firstMatch
            if !startButton.exists {
                XCTAssertTrue(myExamsStart.waitForExistence(timeout: self.timeout))
                myExamsStart.tap()
            }
            for _ in 0..<5 where !startButton.exists {
                app.swipeUp()
            }
            XCTAssertTrue(startButton.waitForExistence(timeout: self.timeout))
            if !startButton.isHittable {
                app.swipeUp()
            }

            let firstOption = app.buttons["question.\(Self.firstItemId).option.\(Self.firstOptionId)"].firstMatch
            let t0 = CFAbsoluteTimeGetCurrent()
            self.startMeasuring()
            startButton.tap()
            let appeared = firstOption.waitForExistence(timeout: self.timeout)
            self.stopMeasuring()
            let elapsed = CFAbsoluteTimeGetCurrent() - t0
            XCTAssertTrue(appeared, "First question of 50-item part must render after tapping Start")
            durationsSeconds.append(elapsed)

            let backButton = app.buttons["player.topBar.backButton"].firstMatch
            XCTAssertTrue(backButton.waitForExistence(timeout: self.timeout))
            backButton.tap()
            let leaveButton = app.buttons["player.leaveConfirm.leaveButton"].firstMatch
            if leaveButton.waitForExistence(timeout: 5) {
                leaveButton.tap()
            }
            XCTAssertTrue(myExamsStart.waitForExistence(timeout: self.timeout))
        }

        let sorted = durationsSeconds.sorted()
        let median = sorted[sorted.count / 2]
        print("QA_IOS_OPEN50_SEC runs=\(durationsSeconds) median=\(median)")
        XCTAssertLessThanOrEqual(
            median,
            2.0,
            "Expected median open-50-item part <= 2.0s, got \(median)s (runs=\(durationsSeconds))"
        )
    }

    func testSlowThreeSecondNetworkOptionSelectShowsSelectedImmediately() throws {
        let server = try XCTUnwrap(server)
        let benchmarkState = try XCTUnwrap(state)
        benchmarkState.configureSlowPut(delaySeconds: 3.0)

        let suite = "vn.unicom.thi360.uitest.perf.slow3s.\(UUID().uuidString)"
        let keychainService = "vn.unicom.thi360.uitest.perf.slow3s.kc.\(UUID().uuidString)"
        let baseURL = "http://127.0.0.1:\(server.port)"

        let app = XCUIApplication()
        app.launchArguments = [
            "-uitest-defaults-suite", suite,
            "-uitest-reset-preferences",
            "-uitest-keychain-service", keychainService,
            "-uitest-reset-session",
            "-uitest-authenticated",
            "-uitest-destination", "myExams",
            "-uitest-route", "attempt/\(Self.attempt50Id)",
            "-uitest-api-base-url", baseURL
        ]
        app.launch()

        let optionButton = app.buttons["question.\(Self.firstItemId).option.\(Self.firstOptionId)"].firstMatch
        XCTAssertTrue(optionButton.waitForExistence(timeout: timeout))

        let tapStart = CFAbsoluteTimeGetCurrent()
        optionButton.tap()
        let deadline = Date().addingTimeInterval(2.0)
        while !optionButton.isSelected && Date() < deadline {
            RunLoop.current.run(until: Date().addingTimeInterval(0.02))
        }
        let elapsed = CFAbsoluteTimeGetCurrent() - tapStart
        let respondedAtSelect = benchmarkState.putResponded

        print("QA_IOS_SLOW3S_SELECT_SEC=\(elapsed) putRespondedAtSelect=\(respondedAtSelect)")
        XCTAssertTrue(optionButton.isSelected, "Option must display selected immediately")
        XCTAssertLessThan(elapsed, 1.0, "Option selection visual feedback must take < 1.0s")
        XCTAssertFalse(respondedAtSelect, "Option must render selected before 3.0s PUT response finishes")

        let flushDeadline = Date().addingTimeInterval(12.0)
        while Date() < flushDeadline {
            if benchmarkState.putCompleted { break }
            RunLoop.current.run(until: Date().addingTimeInterval(0.2))
        }
        XCTAssertTrue(benchmarkState.putCompleted, "Delayed 3.0s PUT must complete cleanly")
    }

    func testScrollSixtyCardCatalogJank() throws {
        let server = try XCTUnwrap(server)
        let suite = "vn.unicom.thi360.uitest.perf.cat60.\(UUID().uuidString)"
        let keychainService = "vn.unicom.thi360.uitest.perf.cat60.kc.\(UUID().uuidString)"
        let baseURL = "http://127.0.0.1:\(server.port)"

        let app = XCUIApplication()
        app.launchArguments = [
            "-uitest-defaults-suite", suite,
            "-uitest-reset-preferences",
            "-uitest-keychain-service", keychainService,
            "-uitest-reset-session",
            "-uitest-authenticated",
            "-uitest-destination", "home",
            "-uitest-api-base-url", baseURL
        ]
        app.launch()

        let firstCardTitle = app.buttons["catalog.card.title.PERF-EXAM-01"].firstMatch
        let firstCard = app.descendants(matching: .any).matching(identifier: "catalog.card.PERF-EXAM-01").firstMatch
        XCTAssertTrue(
            firstCardTitle.waitForExistence(timeout: timeout) || firstCard.waitForExistence(timeout: 3),
            "Expected catalog card PERF-EXAM-01 to appear"
        )
        let namedScroll = app.scrollViews["catalog.listScrollView"].firstMatch
        let scrollView = namedScroll.exists ? namedScroll : app.scrollViews.firstMatch
        XCTAssertTrue(scrollView.waitForExistence(timeout: timeout))

        let options = XCTMeasureOptions()
        options.iterationCount = 3
        measure(metrics: [XCTOSSignpostMetric.scrollingAndDecelerationMetric], options: options) {
            scrollView.swipeUp(velocity: .fast)
            scrollView.swipeUp(velocity: .fast)
            scrollView.swipeUp(velocity: .fast)
            scrollView.swipeDown(velocity: .fast)
            scrollView.swipeDown(velocity: .fast)
            scrollView.swipeDown(velocity: .fast)
        }
    }

    func testScrollFiftyItemSheetJank() throws {
        let server = try XCTUnwrap(server)
        let suite = "vn.unicom.thi360.uitest.perf.sheet50.\(UUID().uuidString)"
        let keychainService = "vn.unicom.thi360.uitest.perf.sheet50.kc.\(UUID().uuidString)"
        let baseURL = "http://127.0.0.1:\(server.port)"

        let app = XCUIApplication()
        app.launchArguments = [
            "-uitest-defaults-suite", suite,
            "-uitest-reset-preferences",
            "-uitest-keychain-service", keychainService,
            "-uitest-reset-session",
            "-uitest-authenticated",
            "-uitest-destination", "myExams",
            "-uitest-route", "attempt/\(Self.attempt50Id)",
            "-uitest-api-base-url", baseURL
        ]
        app.launch()

        let firstOption = app.buttons["question.\(Self.firstItemId).option.\(Self.firstOptionId)"].firstMatch
        XCTAssertTrue(firstOption.waitForExistence(timeout: timeout))
        let scrollTarget = app.scrollViews.firstMatch
        XCTAssertTrue(scrollTarget.waitForExistence(timeout: timeout))

        let options = XCTMeasureOptions()
        options.iterationCount = 3
        measure(metrics: [XCTOSSignpostMetric.scrollingAndDecelerationMetric], options: options) {
            scrollTarget.swipeUp(velocity: .fast)
            scrollTarget.swipeUp(velocity: .fast)
            scrollTarget.swipeUp(velocity: .fast)
            scrollTarget.swipeDown(velocity: .fast)
            scrollTarget.swipeDown(velocity: .fast)
            scrollTarget.swipeDown(velocity: .fast)
        }
    }

    private static func makeSixtyCardCatalogData() throws -> Data {
        var items: [[String: Any]] = []
        items.reserveCapacity(60)
        for i in 1...60 {
            let code = String(format: "PERF-EXAM-%02d", i)
            items.append([
                "code": code,
                "name": "Đề thi đánh giá năng lực HSA #\(i)",
                "summary": "Đề chuẩn cấu trúc 50 câu phục vụ đo hiệu năng cuộn danh mục #\(i)",
                "coverUrl": NSNull(),
                "examKind": ["code": "HSA", "nameVi": "Đánh giá năng lực ĐHQGHN", "nameEn": "HSA"],
                "format": "FULL",
                "scopeLabel": NSNull(),
                "buildMode": "STANDARD",
                "questionCount": ["min": 50, "max": 50],
                "durationMinutes": ["min": 75, "max": 75],
                "attemptsGranted": 3,
                "listPrice": 200_000,
                "price": 150_000,
                "promotion": NSNull(),
                "versionNo": 1,
                "productType": "EXAM"
            ])
        }
        let payload: [String: Any] = [
            "items": items,
            "page": 0,
            "size": 60,
            "totalItems": 60,
            "totalPages": 1
        ]
        return try JSONSerialization.data(withJSONObject: payload)
    }

    private static func makeSixtyCardAccessData() throws -> Data {
        var items: [[String: Any]] = []
        items.reserveCapacity(60)
        for i in 1...60 {
            let code = String(format: "PERF-EXAM-%02d", i)
            items.append([
                "code": code,
                "state": "NONE",
                "attemptsLeft": 0,
                "entitlementId": NSNull(),
                "activeAttemptId": NSNull(),
                "hasPendingFulfillment": false,
                "pendingOrderCode": NSNull(),
                "items": NSNull()
            ])
        }
        return try JSONSerialization.data(withJSONObject: ["items": items])
    }
}
