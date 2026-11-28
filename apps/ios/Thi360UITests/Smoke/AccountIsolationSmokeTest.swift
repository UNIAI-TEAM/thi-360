import Foundation
import Network
import XCTest

final class AccountIsolationSmokeTest: XCTestCase {
    private let timeout: TimeInterval = 15
    private var server: IsolationFixtureServer?

    private static let accountAUsername = "account-a"
    private static let accountBUsername = "account-b"
    private static let accountAId = "00000000-0000-7000-8000-0000000000a1"
    private static let accountBId = "00000000-0000-7000-8000-0000000000b2"
    private static let accountAFullName = "Học Viên Alpha"
    private static let accountBFullName = "Học Viên Beta"
    private static let avatarAId = "00000000-0000-7000-8000-000000000aa1"
    private static let examAlphaCode = "EXAM-ALPHA"
    private static let examAlphaName = "Bài thi riêng của Alpha"
    private static let historyAlphaId = "00000000-0000-7000-8000-000000000501"
    private static let historyAlphaName = "Lượt thi riêng của Alpha"
    private static let sharedAttemptId = "00000000-0000-7000-8000-000000000777"
    private static let partId = "00000000-0000-7000-8000-000000000701"
    private static let itemChoiceId = "00000000-0000-7000-8000-000000000711"
    private static let itemShortId = "00000000-0000-7000-8000-000000000712"
    private static let optionAId = "iso-opt-a"
    private static let optionBId = "iso-opt-b"
    private static let accountADraftText = "Draft only for Account A"

    override func setUpWithError() throws {
        continueAfterFailure = false
        let fixtureServer = try IsolationFixtureServer()
        try fixtureServer.start()
        self.server = fixtureServer
    }

    override func tearDownWithError() throws {
        server?.stop()
        server = nil
    }

    func testAccountBSeesZeroCachedProfileAvatarExamsHistoryOrDraftsFromAccountA() throws {
        let server = try XCTUnwrap(server)
        let suite = "vn.unicom.thi360.uitest.isolation.\(UUID().uuidString)"
        let keychainService = "vn.unicom.thi360.uitest.isolation.kc.\(UUID().uuidString)"
        let baseURL = "http://127.0.0.1:\(server.port)"

        let app = XCUIApplication()
        app.launchArguments = [
            "-uitest-defaults-suite", suite,
            "-uitest-reset-preferences",
            "-uitest-keychain-service", keychainService,
            "-uitest-reset-session",
            "-uitest-api-base-url", baseURL
        ]
        app.launch()

        login(identifier: Self.accountAUsername, password: "QaIsolation1!a", in: app)
        waitForAuthenticatedHome(in: app)

        openTab(title: "Bài thi của tôi", fallbackId: "shell.dest.myExams", in: app)
        XCTAssertTrue(
            app.staticTexts[Self.examAlphaName].firstMatch.waitForExistence(timeout: timeout),
            "Account A must see its purchased exam"
        )

        openTab(title: "Lịch sử", fallbackId: "shell.dest.history", in: app)
        let historyAlphaButton = app.buttons["history.row.titleButton.\(Self.historyAlphaId)"].firstMatch
        let historyAlphaAny = app.descendants(matching: .any)[Self.historyAlphaName].firstMatch
        XCTAssertTrue(
            historyAlphaButton.waitForExistence(timeout: timeout) || historyAlphaAny.waitForExistence(timeout: 3),
            "Account A must see its attempt history"
        )
        if historyAlphaButton.exists {
            XCTAssertEqual(historyAlphaButton.label, Self.historyAlphaName)
        }

        openTab(title: "Tài khoản", fallbackId: "shell.dest.account", in: app)
        let fullNameA = app.staticTexts["account.profile.fullName"].firstMatch
        XCTAssertTrue(fullNameA.waitForExistence(timeout: timeout))
        XCTAssertEqual(fullNameA.label, Self.accountAFullName)
        let avatarDeadline = Date().addingTimeInterval(timeout)
        while server.avatarRequestsByA == 0 && Date() < avatarDeadline {
            RunLoop.current.run(until: Date().addingTimeInterval(0.2))
        }
        XCTAssertGreaterThanOrEqual(server.avatarRequestsByA, 1, "Account A must load its avatar image")

        openTab(title: "Bài thi của tôi", fallbackId: "shell.dest.myExams", in: app)
        let continueAlpha = app.buttons["myExams.card.action.continue.\(Self.examAlphaCode)"].firstMatch
        XCTAssertTrue(continueAlpha.waitForExistence(timeout: timeout))
        scrollUntilHittable(continueAlpha, in: app)
        continueAlpha.tap()

        let optAButton = app.buttons["question.\(Self.itemChoiceId).option.\(Self.optionAId)"].firstMatch
        XCTAssertTrue(optAButton.waitForExistence(timeout: timeout))
        scrollUntilHittable(optAButton, in: app)
        optAButton.tap()
        let selectDeadline = Date().addingTimeInterval(3)
        while !optAButton.isSelected && Date() < selectDeadline {
            RunLoop.current.run(until: Date().addingTimeInterval(0.1))
        }
        XCTAssertTrue(optAButton.isSelected, "Account A option selection must apply locally")

        let shortField = app.textFields["question.\(Self.itemShortId).shortAnswerField"].firstMatch
        scrollUntilHittable(shortField, in: app)
        XCTAssertTrue(shortField.waitForExistence(timeout: timeout))
        shortField.tap()
        shortField.typeText(Self.accountADraftText)

        let topBarBack = app.buttons["player.topBar.backButton"].firstMatch
        XCTAssertTrue(topBarBack.waitForExistence(timeout: timeout))
        topBarBack.tap()

        let leaveButton = app.buttons["player.leaveConfirm.leaveButton"].firstMatch
        if leaveButton.waitForExistence(timeout: 5) {
            leaveButton.tap()
        }

        openTab(title: "Tài khoản", fallbackId: "shell.dest.account", in: app)
        logoutFromAccount(in: app)

        login(identifier: Self.accountBUsername, password: "QaIsolation2!b", in: app)
        waitForAuthenticatedHome(in: app)

        openTab(title: "Tài khoản", fallbackId: "shell.dest.account", in: app)
        let fullNameB = app.staticTexts["account.profile.fullName"].firstMatch
        XCTAssertTrue(fullNameB.waitForExistence(timeout: timeout))
        XCTAssertEqual(fullNameB.label, Self.accountBFullName)
        XCTAssertFalse(app.staticTexts[Self.accountAFullName].firstMatch.exists)
        XCTAssertEqual(server.avatarRequestsByB, 0, "Account B must never fetch or see Account A's avatar")

        openTab(title: "Bài thi của tôi", fallbackId: "shell.dest.myExams", in: app)
        let myExamsEmpty = app.descendants(matching: .any).matching(identifier: "myExams.emptyState").firstMatch
        let myExamsEmptyAction = app.buttons["myExams.empty.exploreButton"].firstMatch
        XCTAssertTrue(
            myExamsEmpty.waitForExistence(timeout: timeout) || myExamsEmptyAction.waitForExistence(timeout: 3),
            "Account B must see empty MyExams state"
        )
        XCTAssertFalse(app.staticTexts[Self.examAlphaName].firstMatch.exists)

        openTab(title: "Lịch sử", fallbackId: "shell.dest.history", in: app)
        let historyEmpty = app.descendants(matching: .any).matching(identifier: "history.emptyNoAttempts").firstMatch
        let historyEmptyAction = app.buttons["history.empty.toMyExamsButton"].firstMatch
        XCTAssertTrue(
            historyEmpty.waitForExistence(timeout: timeout) || historyEmptyAction.waitForExistence(timeout: 3),
            "Account B must see empty History state"
        )
        XCTAssertFalse(app.buttons["history.row.titleButton.\(Self.historyAlphaId)"].firstMatch.exists)
        XCTAssertFalse(app.staticTexts[Self.historyAlphaName].firstMatch.exists)

        // Reopen with the exact same suite & keychain (persisted Account B session) directly on the attempt route.
        app.terminate()
        let attemptApp = XCUIApplication()
        attemptApp.launchArguments = [
            "-uitest-defaults-suite", suite,
            "-uitest-keychain-service", keychainService,
            "-uitest-api-base-url", baseURL,
            "-uitest-destination", "myExams",
            "-uitest-route", "attempt/\(Self.sharedAttemptId)"
        ]
        attemptApp.launch()

        let optAButtonForB = attemptApp.buttons["question.\(Self.itemChoiceId).option.\(Self.optionAId)"].firstMatch
        XCTAssertTrue(optAButtonForB.waitForExistence(timeout: timeout))
        XCTAssertFalse(optAButtonForB.isSelected, "Account B must never inherit Account A's local option draft")

        let shortFieldForB = attemptApp.textFields["question.\(Self.itemShortId).shortAnswerField"].firstMatch
        scrollUntilHittable(shortFieldForB, in: attemptApp)
        XCTAssertTrue(shortFieldForB.waitForExistence(timeout: timeout))
        let valueForB = (shortFieldForB.value as? String) ?? ""
        XCTAssertFalse(
            valueForB.contains(Self.accountADraftText),
            "Account B must never inherit Account A's local short-answer draft"
        )
    }

    private func login(identifier: String, password: String, in app: XCUIApplication) {
        let identifierField = app.textFields["login.identifierField"].firstMatch
        XCTAssertTrue(identifierField.waitForExistence(timeout: timeout))
        scrollUntilHittable(identifierField, in: app)
        identifierField.tap()
        identifierField.typeText(identifier)

        let passwordField = app.secureTextFields["login.passwordField"].firstMatch
        XCTAssertTrue(passwordField.waitForExistence(timeout: 5))
        scrollUntilHittable(passwordField, in: app)
        passwordField.tap()
        passwordField.typeText(password)

        let submitButton = app.buttons["login.submitButton"].firstMatch
        scrollUntilHittable(submitButton, in: app)
        submitButton.tap()
    }

    private func waitForAuthenticatedHome(in app: XCUIApplication) {
        let heading = app.staticTexts["catalog.heading"].firstMatch
        let bioLater = app.buttons["biometric.enable.laterButton"].firstMatch
        let deadline = Date().addingTimeInterval(timeout)
        while Date() < deadline {
            if heading.exists { return }
            if bioLater.exists && bioLater.isHittable { bioLater.tap() }
            RunLoop.current.run(until: Date().addingTimeInterval(0.2))
        }
        XCTAssertTrue(heading.exists, "Expected authenticated Catalog screen")
    }

    private func openTab(title: String, fallbackId: String, in app: XCUIApplication) {
        let tab = app.tabBars.buttons[title].firstMatch
        if tab.waitForExistence(timeout: 3) {
            tab.tap()
            return
        }
        let dest = app.buttons[fallbackId].firstMatch
        XCTAssertTrue(dest.waitForExistence(timeout: 5))
        dest.tap()
    }

    private func logoutFromAccount(in app: XCUIApplication) {
        let logoutButton = app.buttons["account.logoutButton"].firstMatch
        XCTAssertTrue(logoutButton.waitForExistence(timeout: timeout))
        scrollUntilHittable(logoutButton, in: app)
        logoutButton.tap()

        let confirmById = app.alerts.buttons["account.logout.confirmButton"].firstMatch
        if confirmById.waitForExistence(timeout: 5) {
            confirmById.tap()
        } else {
            let confirmByTitle = app.alerts.buttons["Đăng xuất"].firstMatch
            XCTAssertTrue(confirmByTitle.waitForExistence(timeout: 5))
            confirmByTitle.tap()
        }
        XCTAssertTrue(app.textFields["login.identifierField"].firstMatch.waitForExistence(timeout: timeout))
    }

    private func scrollUntilHittable(_ element: XCUIElement, in app: XCUIApplication, maxSwipes: Int = 6) {
        for _ in 0..<maxSwipes {
            if element.exists && element.isHittable { return }
            app.swipeUp()
        }
    }

    private final class IsolationFixtureServer: @unchecked Sendable {
        private let listener: NWListener
        private let queue = DispatchQueue(label: "vn.unicom.thi360.uitest.isolation.server")
        private let lock = NSLock()
        private(set) var port: UInt16 = 0
        private var _avatarRequestsByA = 0
        private var _avatarRequestsByB = 0

        private static let tokenA = "iso-access-token-a"
        private static let tokenB = "iso-access-token-b"
        private static let refreshA = "iso-refresh-token-a"
        private static let refreshB = "iso-refresh-token-b"
        private static let png1x1 = Data(base64Encoded: "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8BQDwAEhQGAhKmMIQAAAABJRU5ErkJggg==")!

        private static let isoFormatter: ISO8601DateFormatter = {
            let fmt = ISO8601DateFormatter()
            fmt.formatOptions = [.withInternetDateTime, .withFractionalSeconds]
            return fmt
        }()

        var avatarRequestsByA: Int {
            lock.withLock { _avatarRequestsByA }
        }

        var avatarRequestsByB: Int {
            lock.withLock { _avatarRequestsByB }
        }

        init() throws {
            let params = NWParameters.tcp
            params.requiredLocalEndpoint = NWEndpoint.hostPort(host: .ipv4(.loopback), port: .any)
            self.listener = try NWListener(using: params)
        }

        func start() throws {
            let ready = DispatchSemaphore(value: 0)
            var startError: Error?
            listener.stateUpdateHandler = { [weak self] state in
                switch state {
                case .ready:
                    self?.port = self?.listener.port?.rawValue ?? 0
                    ready.signal()
                case let .failed(error):
                    startError = error
                    ready.signal()
                default:
                    break
                }
            }
            listener.newConnectionHandler = { [weak self] conn in
                self?.handle(conn)
            }
            listener.start(queue: queue)
            if ready.wait(timeout: .now() + 5) == .timedOut {
                throw NSError(domain: "IsolationFixtureServer", code: -1)
            }
            if let startError { throw startError }
        }

        func stop() {
            listener.cancel()
        }

        private func handle(_ connection: NWConnection) {
            connection.start(queue: queue)
            receive(on: connection, buffer: Data())
        }

        private func receive(on connection: NWConnection, buffer: Data) {
            connection.receive(minimumIncompleteLength: 1, maximumLength: 65_536) { [weak self] chunk, _, isComplete, error in
                guard let self, error == nil else {
                    connection.cancel()
                    return
                }
                var acc = buffer
                if let chunk { acc.append(chunk) }
                let sep = Data("\r\n\r\n".utf8)
                if let range = acc.range(of: sep) {
                    let headerString = String(data: acc[..<range.lowerBound], encoding: .utf8) ?? ""
                    let contentLength = Self.parseHeader(headerString, name: "content-length").flatMap(Int.init) ?? 0
                    let bodyData = Data(acc[range.upperBound...])
                    if bodyData.count >= contentLength || isComplete {
                        self.respond(headerString: headerString, body: bodyData, on: connection)
                        return
                    }
                }
                if isComplete {
                    connection.cancel()
                    return
                }
                self.receive(on: connection, buffer: acc)
            }
        }

        private func respond(headerString: String, body: Data, on connection: NWConnection) {
            let firstLine = headerString.split(separator: "\r\n", maxSplits: 1).first ?? ""
            let parts = firstLine.split(separator: " ")
            let method = parts.count > 0 ? String(parts[0]).uppercased() : "GET"
            let rawTarget = parts.count > 1 ? String(parts[1]) : "/"
            let targetParts = rawTarget.split(separator: "?", maxSplits: 1)
            let path = String(targetParts[0])
            let query = targetParts.count > 1 ? String(targetParts[1]) : ""
            let authHeader = Self.parseHeader(headerString, name: "authorization") ?? ""
            let bodyString = String(data: body, encoding: .utf8) ?? ""
            let isB = authHeader.contains(Self.tokenB)

            let (status, contentType, payloadBody) = route(
                method: method,
                path: path,
                query: query,
                bodyString: bodyString,
                isB: isB
            )

            let reason: String
            switch status {
            case 200: reason = "OK"
            case 204: reason = "No Content"
            case 403: reason = "Forbidden"
            case 503: reason = "Service Unavailable"
            default: reason = "Not Found"
            }

            var header = "HTTP/1.1 \(status) \(reason)\r\n"
            if status != 204 {
                header += "Content-Type: \(contentType)\r\n"
                header += "Content-Length: \(payloadBody.count)\r\n"
            }
            header += "Connection: close\r\n\r\n"

            var payload = Data(header.utf8)
            if status != 204 {
                payload.append(payloadBody)
            }
            connection.send(content: payload, completion: .contentProcessed { _ in
                connection.cancel()
            })
        }

        private func route(
            method: String,
            path: String,
            query: String,
            bodyString: String,
            isB: Bool
        ) -> (Int, String, Data) {
            let nowIso = Self.isoFormatter.string(from: Date())
            let deadlineIso = Self.isoFormatter.string(from: Date().addingTimeInterval(3600))
            let jsonCT = "application/json; charset=utf-8"

            if method == "POST", path == "/api/v1/auth/mobile/login" {
                let token = bodyString.contains(AccountIsolationSmokeTest.accountBUsername) ? Self.tokenB : Self.tokenA
                let refresh = bodyString.contains(AccountIsolationSmokeTest.accountBUsername) ? Self.refreshB : Self.refreshA
                let json = #"{"accessToken":"\#(token)","refreshToken":"\#(refresh)","accessExpiresIn":300,"refreshExpiresIn":604800,"mustChangePassword":false}"#
                return (200, jsonCT, Data(json.utf8))
            }
            if method == "POST", path == "/api/v1/auth/mobile/refresh" {
                let token = bodyString.contains(Self.refreshB) ? Self.tokenB : Self.tokenA
                let refresh = bodyString.contains(Self.refreshB) ? Self.refreshB : Self.refreshA
                let json = #"{"accessToken":"\#(token)","refreshToken":"\#(refresh)","accessExpiresIn":300,"refreshExpiresIn":604800,"mustChangePassword":false}"#
                return (200, jsonCT, Data(json.utf8))
            }
            if method == "POST", path == "/api/v1/auth/mobile/logout" {
                return (204, "text/plain", Data())
            }
            if method == "GET", path == "/api/v1/me" {
                let id = isB ? AccountIsolationSmokeTest.accountBId : AccountIsolationSmokeTest.accountAId
                let user = isB ? AccountIsolationSmokeTest.accountBUsername : AccountIsolationSmokeTest.accountAUsername
                let name = isB ? AccountIsolationSmokeTest.accountBFullName : AccountIsolationSmokeTest.accountAFullName
                let json = #"{"id":"\#(id)","username":"\#(user)","fullName":"\#(name)","realm":"APP","access":"EXAM","permissions":[],"homeUrl":"http://localhost:3000/home"}"#
                return (200, jsonCT, Data(json.utf8))
            }
            if method == "GET", path == "/api/v1/me/profile" {
                if isB {
                    let json = #"{"username":"\#(AccountIsolationSmokeTest.accountBUsername)","fullName":"\#(AccountIsolationSmokeTest.accountBFullName)","email":"beta@thi360.local","emailVerified":true,"phone":null,"avatarAssetId":null,"avatarUrl":null,"pendingEmail":null}"#
                    return (200, jsonCT, Data(json.utf8))
                }
                let json = #"{"username":"\#(AccountIsolationSmokeTest.accountAUsername)","fullName":"\#(AccountIsolationSmokeTest.accountAFullName)","email":"alpha@thi360.local","emailVerified":true,"phone":null,"avatarAssetId":"\#(AccountIsolationSmokeTest.avatarAId)","avatarUrl":"/api/v1/avatars/\#(AccountIsolationSmokeTest.avatarAId)","pendingEmail":null}"#
                return (200, jsonCT, Data(json.utf8))
            }
            if method == "GET", path == "/api/v1/avatars/\(AccountIsolationSmokeTest.avatarAId)" {
                if isB {
                    lock.withLock { _avatarRequestsByB += 1 }
                    return (403, jsonCT, Data(#"{"code":"FORBIDDEN","message":"Forbidden","fieldErrors":[],"traceId":"iso"}"#.utf8))
                }
                lock.withLock { _avatarRequestsByA += 1 }
                return (200, "image/png", Self.png1x1)
            }
            if method == "GET", path == "/api/v1/public/storefront/filters" {
                return (200, jsonCT, Data(#"{"kinds":[{"code":"HSA","nameVi":"HSA","nameEn":"HSA","count":1}],"formats":[{"code":"FULL","count":1}],"subjects":[],"parts":[],"catalogKinds":[{"code":"HSA","nameVi":"HSA","nameEn":"HSA"}]}"#.utf8))
            }
            if method == "GET", path == "/api/v1/public/storefront/products" {
                let json = #"{"items":[{"code":"\#(AccountIsolationSmokeTest.examAlphaCode)","name":"\#(AccountIsolationSmokeTest.examAlphaName)","summary":"Isolation","coverUrl":null,"examKind":{"code":"HSA","nameVi":"HSA","nameEn":"HSA"},"format":"FULL","scopeLabel":null,"buildMode":"STANDARD","questionCount":{"min":2,"max":2},"durationMinutes":{"min":30,"max":30},"attemptsGranted":2,"listPrice":50000,"price":50000,"promotion":null,"versionNo":1,"productType":"EXAM"}],"page":0,"size":12,"totalItems":1,"totalPages":1}"#
                return (200, jsonCT, Data(json.utf8))
            }
            if method == "POST", path == "/api/v1/me/exam-access/query" {
                return (200, jsonCT, Data(#"{"items":[]}"#.utf8))
            }
            if method == "GET", path == "/api/v1/catalog/options" {
                if query.contains("SUBJECT") {
                    return (200, jsonCT, Data(#"[{"id":"00000000-0000-7000-8000-000000000201","code":"TOAN","value":1,"nameVi":"Toán học","nameEn":"Mathematics","description":null,"displayOrder":0}]"#.utf8))
                }
                return (200, jsonCT, Data(#"[{"id":"00000000-0000-7000-8000-000000000101","code":"HSA","value":1,"nameVi":"HSA","nameEn":"HSA","description":null,"displayOrder":0}]"#.utf8))
            }
            if method == "GET", path == "/api/v1/me/exams" {
                if isB {
                    return (200, jsonCT, Data(#"{"items":[]}"#.utf8))
                }
                let json = #"{"items":[{"entitlementId":"00000000-0000-7000-8000-000000000301","code":"\#(AccountIsolationSmokeTest.examAlphaCode)","name":"\#(AccountIsolationSmokeTest.examAlphaName)","examKind":{"code":"HSA","nameVi":"HSA","nameEn":"HSA"},"format":"FULL","scopeLabel":null,"buildMode":"STANDARD","coverUrl":null,"questionCount":{"min":2,"max":2},"durationMinutes":{"min":30,"max":30},"attemptsLeft":1,"attemptsTotal":2,"saleState":"ON_SALE","state":"IN_PROGRESS","activeAttemptId":"\#(AccountIsolationSmokeTest.sharedAttemptId)","activeAttemptState":"IN_PROGRESS","resultAttemptId":null,"hasPendingFulfillment":false,"pendingOrderCode":null,"actions":["CONTINUE"],"bundles":[],"entitlementSource":"PURCHASE","classId":null,"className":null}]}"#
                return (200, jsonCT, Data(json.utf8))
            }
            if method == "GET", path == "/api/v1/me/attempts" {
                if isB {
                    return (200, jsonCT, Data(#"{"items":[],"page":0,"size":20,"totalItems":0,"totalPages":0}"#.utf8))
                }
                let json = #"{"items":[{"attemptId":"\#(AccountIsolationSmokeTest.historyAlphaId)","examId":"00000000-0000-7000-8000-000000000401","examVersionNo":1,"examName":"\#(AccountIsolationSmokeTest.historyAlphaName)","examKindCode":"HSA","scope":"FULL","partCode":null,"subjectCode":null,"choices":{},"attemptNo":1,"startedAt":"\#(nowIso)","finishedAt":"\#(nowIso)","gradedAt":"\#(nowIso)","state":"SCORED","regrading":false,"regradingLabel":null,"practiceScoring":"RAW","rawScore":90.0,"displayScore":90.0,"maxScore":100.0,"scaleMax":100.0,"action":"VIEW_RESULT","resultView":"FULL_SOLUTION","faultFlag":null,"faultReason":null,"compensated":false}],"page":0,"size":20,"totalItems":1,"totalPages":1}"#
                return (200, jsonCT, Data(json.utf8))
            }
            if method == "GET", path == "/api/v1/me/attempts/\(AccountIsolationSmokeTest.sharedAttemptId)" {
                let json = """
                {
                  "serverNow":"\(nowIso)",
                  "attemptId":"\(AccountIsolationSmokeTest.sharedAttemptId)",
                  "state":"IN_PROGRESS",
                  "examId":"00000000-0000-7000-8000-000000000401",
                  "examVersionNo":1,
                  "examName":"Bài thi cách ly tài khoản",
                  "examKindCode":"HSA",
                  "scope":"FULL",
                  "timing":"PER_PART",
                  "navigationMode":"SEQUENTIAL",
                  "attemptNo":1,
                  "choices":{},
                  "startedAt":"\(nowIso)",
                  "deadlineAt":"\(deadlineIso)",
                  "lastPosition":{"partId":"\(AccountIsolationSmokeTest.partId)","itemId":"\(AccountIsolationSmokeTest.itemChoiceId)"},
                  "maxScore":10,
                  "audioPolicy":null,
                  "audioPlays":[],
                  "parts":[{
                    "partId":"\(AccountIsolationSmokeTest.partId)",
                    "partCode":"P1",
                    "partName":"Phần 1",
                    "ord":0,
                    "state":"OPEN",
                    "durationMinutes":60,
                    "questionCount":2,
                    "maxPoints":10,
                    "startedAt":"\(nowIso)",
                    "deadlineAt":"\(deadlineIso)",
                    "closedAt":null,
                    "choice":null,
                    "choiceDeadlineAt":null,
                    "items":[
                      {
                        "itemId":"\(AccountIsolationSmokeTest.itemChoiceId)",
                        "parentItemId":null,
                        "displayNo":1,
                        "unitCount":1,
                        "questionType":"SINGLE_CHOICE",
                        "points":5,
                        "sectionId":"s1",
                        "componentCode":null,
                        "blockId":"b1",
                        "optionOrder":["\(AccountIsolationSmokeTest.optionAId)","\(AccountIsolationSmokeTest.optionBId)"],
                        "flagged":false,
                        "answerSeq":0,
                        "answer":null,
                        "content":"<p>Câu trắc nghiệm kiểm thử cách ly</p>",
                        "questionBody":{"type":"SINGLE_CHOICE","options":[
                          {"id":"\(AccountIsolationSmokeTest.optionAId)","content":"<p>Phương án Alpha</p>"},
                          {"id":"\(AccountIsolationSmokeTest.optionBId)","content":"<p>Phương án Beta</p>"}
                        ]},
                        "attachments":[]
                      },
                      {
                        "itemId":"\(AccountIsolationSmokeTest.itemShortId)",
                        "parentItemId":null,
                        "displayNo":2,
                        "unitCount":1,
                        "questionType":"SHORT_ANSWER",
                        "points":5,
                        "sectionId":"s1",
                        "componentCode":null,
                        "blockId":"b2",
                        "optionOrder":null,
                        "flagged":false,
                        "answerSeq":0,
                        "answer":null,
                        "content":"<p>Câu trả lời ngắn kiểm thử cách ly</p>",
                        "questionBody":{"type":"SHORT_ANSWER","answerFormat":"TEXT","inputHint":null},
                        "attachments":[]
                      }
                    ]
                  }]
                }
                """
                return (200, jsonCT, Data(json.utf8))
            }
            if method == "POST", path == "/api/v1/me/attempts/\(AccountIsolationSmokeTest.sharedAttemptId)/session" {
                let sid = isB ? "00000000-0000-7000-8000-000000000902" : "00000000-0000-7000-8000-000000000901"
                return (200, jsonCT, Data(#"{"sessionId":"\#(sid)","serverNow":"\#(nowIso)"}"#.utf8))
            }
            if method == "POST", path == "/api/v1/me/attempts/\(AccountIsolationSmokeTest.sharedAttemptId)/heartbeat" {
                return (200, jsonCT, Data(#"{"serverNow":"\#(nowIso)","state":"IN_PROGRESS"}"#.utf8))
            }
            if method == "PUT", path == "/api/v1/me/attempts/\(AccountIsolationSmokeTest.sharedAttemptId)/answers" {
                return (503, jsonCT, Data(#"{"code":"SERVICE_UNAVAILABLE","message":"Offline draft test","fieldErrors":[],"traceId":"iso-503"}"#.utf8))
            }
            return (404, jsonCT, Data(#"{"code":"NOT_FOUND","message":"Not found","fieldErrors":[],"traceId":"iso-404"}"#.utf8))
        }

        private static func parseHeader(_ raw: String, name: String) -> String? {
            let prefix = name.lowercased() + ":"
            for line in raw.split(separator: "\r\n") {
                if line.lowercased().hasPrefix(prefix) {
                    return String(line.dropFirst(prefix.count)).trimmingCharacters(in: .whitespaces)
                }
            }
            return nil
        }
    }
}
