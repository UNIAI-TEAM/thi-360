import Foundation
import XCTest

final class PortalSmokeUITests: XCTestCase {
    private let networkTimeout: TimeInterval = 25
    private let paymentTimeout: TimeInterval = 40
    private let attemptStartTimeout: TimeInterval = 45
    private let gradingTimeout: TimeInterval = 45
    private let mailpitTimeout: TimeInterval = 30
    private let mailpitPollInterval: TimeInterval = 0.5

    private func envValue(_ key: String, fallback: String) -> String {
        let env = ProcessInfo.processInfo.environment
        if let direct = env[key], !direct.isEmpty {
            return direct
        }
        if let runner = env["TEST_RUNNER_\(key)"], !runner.isEmpty {
            return runner
        }
        return fallback
    }

    private var apiBaseURL: String { envValue("THI360_SMOKE_API_URL", fallback: "http://127.0.0.1:8080") }
    private var mailpitBaseURL: String { envValue("THI360_SMOKE_MAILPIT_URL", fallback: "http://127.0.0.1:8361") }
    private var webBaseURL: String { envValue("THI360_SMOKE_WEB_URL", fallback: "http://localhost:3000") }
    private var examCode: String { envValue("THI360_SMOKE_EXAM_CODE", fallback: "QA-SMOKE-ALL7") }
    private var adminUsername: String { envValue("THI360_SMOKE_ADMIN_USERNAME", fallback: "platform") }
    private var adminPassword: String { envValue("THI360_SMOKE_ADMIN_PASSWORD", fallback: "platform-dev-only") }

    override func setUpWithError() throws {
        continueAfterFailure = false
    }

    func testEndToEndPortalPurchaseAttemptReviewProfileAndSelfDelete() throws {
        let suite = "vn.unicom.thi360.uitest.portalsmoke.\(UUID().uuidString)"
        let keychainService = "vn.unicom.thi360.uitest.portalsmoke.kc.\(UUID().uuidString)"
        let timestamp = Int(Date().timeIntervalSince1970)
        let initialFullName = "QA iOS Portal"
        let editedFullName = "QA iOS Edited"
        let username = "qaiosp\(timestamp)"
        let email = "qaiosp\(timestamp)@thi360.local"
        let password = "QaPortal1!a"
        var seenMessageIDs = Set<String>()

        let app = XCUIApplication()
        app.launchArguments = [
            "-uitest-defaults-suite", suite,
            "-uitest-reset-preferences",
            "-uitest-keychain-service", keychainService,
            "-uitest-reset-session",
            "-uitest-api-base-url", apiBaseURL,
            "-uitest-web-base-url", webBaseURL
        ]
        app.launch()

        try registerAndVerifyViaOtp(
            fullName: initialFullName,
            username: username,
            email: email,
            password: password,
            seenMessageIDs: &seenMessageIDs,
            in: app
        )

        verifyMoreExamsOpensExternalSafari(in: app)

        let orderCode = try purchaseExamViaWebApiAndMockVnpay(username: username, password: password)

        refreshMyExamsAndStartAttempt(in: app)

        var answeredTypes = Set<String>()
        var playedAudioAssetIds = Set<String>()

        let part1Items = collectCurrentPartItemIds(in: app)
        XCTAssertFalse(part1Items.isEmpty, "Expected Part 1 items to be non-empty")
        answerAllItemsInCurrentPart(
            itemIds: part1Items,
            answeredTypes: &answeredTypes,
            playedAudioAssetIds: &playedAudioAssetIds,
            in: app
        )
        waitForSavedStatus(in: app)

        let part2Items = finishPartAndCollectNextItemIds(after: part1Items, in: app)
        XCTAssertFalse(part2Items.isEmpty, "Expected Part 2 items to be non-empty")
        answerAllItemsInCurrentPart(
            itemIds: part2Items,
            answeredTypes: &answeredTypes,
            playedAudioAssetIds: &playedAudioAssetIds,
            in: app
        )
        waitForSavedStatus(in: app)

        let requiredTypes: Set<String> = [
            "SINGLE_CHOICE",
            "MULTIPLE_CHOICE",
            "TRUE_FALSE",
            "CLOZE",
            "SHORT_ANSWER",
            "MATCHING",
            "ESSAY"
        ]
        XCTAssertTrue(
            requiredTypes.isSubset(of: answeredTypes),
            "Expected all 7 question types answered across Part 1 & Part 2, got \(answeredTypes)"
        )
        XCTAssertGreaterThanOrEqual(playedAudioAssetIds.count, 1, "Expected at least 1 audio attachment played")

        let submitBtn = app.buttons["player.topBar.actionButton"].firstMatch
        XCTAssertTrue(submitBtn.waitForExistence(timeout: networkTimeout))
        submitBtn.tap()

        let submitConfirm = app.buttons["player.submit.confirmButton"].firstMatch
        XCTAssertTrue(submitConfirm.waitForExistence(timeout: networkTimeout))
        submitConfirm.tap()

        verifyResultReviewAndHistory(in: app)

        verifyMyOrdersContainsPurchasedOrder(orderCode, in: app)

        editProfileAndVerifyPersistence(editedFullName: editedFullName, in: app)

        selfDeleteAndVerifyReloginRejected(username: username, password: password, in: app)

        try verifyAdminPreservationAfterSelfDelete(username: username, orderCode: orderCode)
    }

    func testGridSwitchesToShorterPartAndSavesMatching() throws {
        let server = try PlayerUITestFixtureServer()
        defer { server.stop() }
        let hsa = try PlayerUITestFixtureServer.loadIndexedJSON(operationId: "getState", status: 200, variant: "hsa")
        let parts = try XCTUnwrap(hsa["parts"] as? [[String: Any]])
        let items = try XCTUnwrap(parts.first?["items"] as? [[String: Any]])
        var matching = try XCTUnwrap(items.first { $0["questionType"] as? String == "MATCHING" })
        let matchingId = UUID().uuidString.lowercased()
        matching["itemId"] = matchingId
        matching["answer"] = NSNull()
        matching["answerSeq"] = 0
        try server.serveNextPart(with: [matching])

        let app = XCUIApplication()
        app.launchArguments = [
            "-uitest-defaults-suite", UUID().uuidString, "-uitest-reset-preferences",
            "-uitest-authenticated", "-uitest-destination", "myExams",
            "-uitest-route", "attempt/\(server.attemptId)", "-uitest-api-base-url", server.baseURL
        ]
        app.launch()
        let action = app.buttons["player.topBar.actionButton"].firstMatch
        XCTAssertTrue(action.waitForExistence(timeout: networkTimeout))
        let firstPart = collectCurrentPartItemIds(in: app)
        XCTAssertGreaterThan(firstPart.count, 1)
        XCTAssertFalse(firstPart.contains(matchingId))
        let secondPart = finishPartAndCollectNextItemIds(after: firstPart, in: app)
        XCTAssertEqual(secondPart, [matchingId])

        var types = Set<String>()
        var audio = Set<String>()
        answerAllItemsInCurrentPart(itemIds: secondPart, answeredTypes: &types, playedAudioAssetIds: &audio, in: app)
        XCTAssertEqual(types, ["MATCHING"])
        let unusedChoices = app.buttons.matching(NSPredicate(format: "identifier BEGINSWITH %@", "question.\(matchingId).match.tray."))
        XCTAssertFalse(unusedChoices.firstMatch.exists, "Every matching choice must be placed")
        waitForSavedStatus(in: app)
        XCTAssertGreaterThan(server.counts.save, 0)
    }

    private func registerAndVerifyViaOtp(
        fullName: String,
        username: String,
        email: String,
        password: String,
        seenMessageIDs: inout Set<String>,
        in app: XCUIApplication
    ) throws {
        let registerButton = app.buttons["login.registerButton"].firstMatch
        XCTAssertTrue(registerButton.waitForExistence(timeout: networkTimeout))
        scrollUntilHittable(registerButton, in: app)
        registerButton.tap()

        let fullNameField = app.textFields["register.fullNameField"].firstMatch
        XCTAssertTrue(fullNameField.waitForExistence(timeout: networkTimeout))
        fullNameField.tap()
        fullNameField.typeText(fullName)

        let usernameField = app.textFields["register.usernameField"].firstMatch
        scrollUntilHittable(usernameField, in: app)
        usernameField.tap()
        usernameField.typeText(username)

        let emailField = app.textFields["register.emailField"].firstMatch
        scrollUntilHittable(emailField, in: app)
        emailField.tap()
        emailField.typeText(email)

        // Toggle password visible before typing so iOS Simulator AutoFill overlay does not intercept input.
        let passwordToggle = app.buttons["register.passwordToggle"].firstMatch
        scrollUntilHittable(passwordToggle, in: app)
        passwordToggle.tap()

        let passwordField = app.textFields["register.passwordField"].firstMatch
        XCTAssertTrue(passwordField.waitForExistence(timeout: 5))
        scrollUntilHittable(passwordField, in: app)
        passwordField.tap()
        passwordField.typeText(password)

        dismissKeyboard(in: app, fallbackHeading: "Đăng ký")

        let termsCheckbox = app.buttons["register.termsCheckbox"].firstMatch
        scrollUntilHittable(termsCheckbox, in: app)
        termsCheckbox.tap()

        let submitButton = app.buttons["register.submitButton"].firstMatch
        scrollUntilHittable(submitButton, in: app)
        submitButton.tap()

        XCTAssertTrue(
            app.staticTexts["Xác minh email"].firstMatch.waitForExistence(timeout: networkTimeout),
            "Registration submit must open OTP screen"
        )

        let otpMessage = try awaitMailpitMessage(recipientEmail: email, excluding: seenMessageIDs) { detail in
            self.extractOtpCode(from: detail) != nil
        }
        seenMessageIDs.insert(otpMessage.id)
        let otpCode = try XCTUnwrap(extractOtpCode(from: otpMessage), "Failed to parse 6-digit OTP code")

        let otpField = app.textFields["otp.codeField"].firstMatch
        XCTAssertTrue(otpField.waitForExistence(timeout: networkTimeout))
        otpField.tap()
        otpField.typeText(otpCode)

        dismissKeyboard(in: app, fallbackHeading: "Xác minh email")

        let otpSubmit = app.buttons["otp.submitButton"].firstMatch
        scrollUntilHittable(otpSubmit, in: app)
        otpSubmit.tap()

        waitForAuthenticatedMyExams(in: app)
    }

    private func verifyMoreExamsOpensExternalSafari(in app: XCUIApplication) {
        let button = app.buttons["myExams.empty.moreExamsButton"].firstMatch
        XCTAssertTrue(button.waitForExistence(timeout: networkTimeout), "Expected myExams.empty.moreExamsButton on empty My Exams")
        let tabBar = app.tabBars.firstMatch
        if tabBar.waitForExistence(timeout: 5) {
            for _ in 0..<8 where !(button.isHittable && button.frame.maxY <= tabBar.frame.minY) {
                app.swipeUp()
            }
        } else {
            scrollUntilHittable(button, in: app, maxSwipes: 8)
        }
        XCTAssertTrue(button.isHittable, "myExams.empty.moreExamsButton must be reachable")

        let safari = XCUIApplication(bundleIdentifier: "com.apple.mobilesafari")
        let safariViewService = XCUIApplication(bundleIdentifier: "com.apple.SafariViewService")
        addTeardownBlock { safari.terminate() }
        XCTAssertNotEqual(safari.state, .runningForeground, "Safari must not be in front before tapping See more exams")
        button.tap()
        XCTAssertTrue(safari.wait(for: .runningForeground, timeout: 15), "AC-792: tapping See more exams must open Safari")
        XCTAssertNotEqual(safariViewService.state, .runningForeground, "AC-792: must not open SFSafariViewController")
        XCTAssertNotEqual(app.state, .notRunning, "App must stay alive while Safari is in foreground")

        app.activate()
        XCTAssertTrue(app.wait(for: .runningForeground, timeout: 10))
        XCTAssertFalse(app.webViews.firstMatch.exists, "AC-792: app must not mount any WebView")
        XCTAssertTrue(
            app.staticTexts["myExams.heading"].firstMatch.waitForExistence(timeout: networkTimeout),
            "Returning from Safari must keep My Exams"
        )
        let myExamsTab = app.tabBars.buttons["Bài thi của tôi"].firstMatch
        if myExamsTab.exists {
            XCTAssertTrue(myExamsTab.isSelected)
        }
        XCTAssertTrue(app.buttons["myExams.empty.moreExamsButton"].firstMatch.exists)
        XCTAssertFalse(app.staticTexts["myExams.empty.moreExamsButton.notice"].exists)
    }

    private func purchaseExamViaWebApiAndMockVnpay(username: String, password: String) throws -> String {
        let base = apiBaseURL.trimmingCharacters(in: CharacterSet(charactersIn: "/"))
        let session = try loginWebSession(base: base, identifier: username, password: password)
        let meJSON = try webGetJSON(base: base, pathAndQuery: "/api/v1/me", session: session)
        let accountId = try XCTUnwrap(
            (meJSON["id"] as? String).flatMap { $0.isEmpty ? nil : $0 },
            "Web GET /api/v1/me missing id"
        )

        let cartLines: [[String: Any]] = [["code": examCode, "quantity": 1]]
        let quoteJSON = try webPostJSON(
            base: base,
            path: "/api/v1/me/cart-quote",
            payload: ["lines": cartLines],
            session: session
        )
        let quoteFingerprint = try XCTUnwrap(
            (quoteJSON["quoteFingerprint"] as? String).flatMap { $0.isEmpty ? nil : $0 },
            "Cart quote missing quoteFingerprint"
        )
        let totalsObj = try XCTUnwrap(
            quoteJSON["totals"] as? [String: Any],
            "Cart quote missing totals"
        )
        let expectedAmountDue = try XCTUnwrap(
            (totalsObj["amountDueVnd"] as? NSNumber)?.int64Value,
            "Cart quote missing totals.amountDueVnd"
        )

        let createOrderJSON = try webPostJSON(
            base: base,
            path: "/api/v1/me/orders",
            payload: [
                "lines": cartLines,
                "quoteFingerprint": quoteFingerprint,
                "expectedAccountId": accountId,
                "expectedAmountDue": expectedAmountDue
            ],
            session: session,
            idempotencyKey: UUID().uuidString,
            expectedStatusCode: 201
        )
        XCTAssertEqual(createOrderJSON["next"] as? String, "REDIRECT")
        let orderObj = try XCTUnwrap(createOrderJSON["order"] as? [String: Any], "Create order missing order")
        let orderCode = try XCTUnwrap(
            (orderObj["code"] as? String).flatMap { $0.isEmpty ? nil : $0 },
            "Create order missing order.code"
        )
        let paymentURLString = try XCTUnwrap(
            (createOrderJSON["paymentUrl"] as? String).flatMap { $0.isEmpty ? nil : $0 },
            "Create order missing paymentUrl"
        )

        let resolvedPayURL = try resolveAgainstApiBase(paymentURLString)
        let vnpReturnURL = URLComponents(url: resolvedPayURL, resolvingAgainstBaseURL: false)?
            .queryItems?
            .first(where: { $0.name == "vnp_ReturnUrl" })?
            .value ?? ""
        XCTAssertTrue(
            vnpReturnURL.contains("/checkout/result") && !vnpReturnURL.contains("/checkout/result/app"),
            "WEB channel order must target /checkout/result, got vnp_ReturnUrl=\(vnpReturnURL)"
        )

        let (mockPageData, mockPageResponse) = try performSyncRequest(URLRequest(url: resolvedPayURL))
        guard let mockHttp = mockPageResponse as? HTTPURLResponse, (200...299).contains(mockHttp.statusCode) else {
            throw URLError(.badServerResponse)
        }
        let mockPageHTML = String(data: mockPageData, encoding: .utf8) ?? ""
        let successHref = try XCTUnwrap(
            extractMockSuccessHref(from: mockPageHTML),
            "Failed to find data-mock-action=\"success\" link on /mock-vnpay page"
        )
        let actionURL = try resolveAgainstApiBase(successHref)

        let (_, actionResponse) = try performSyncRequest(URLRequest(url: actionURL), followRedirects: false)
        let actionHttp = try XCTUnwrap(actionResponse as? HTTPURLResponse)
        XCTAssertEqual(actionHttp.statusCode, 302, "Expected HTTP 302 from /mock-vnpay/action")
        let redirectLocation = try XCTUnwrap(
            actionHttp.value(forHTTPHeaderField: "Location"),
            "Missing Location header on /mock-vnpay/action 302 response"
        )
        let locationComponents = try XCTUnwrap(
            URLComponents(string: redirectLocation),
            "Malformed Location redirect URL: \(redirectLocation)"
        )
        XCTAssertTrue(
            locationComponents.path.contains("/checkout/result") && !locationComponents.path.contains("/checkout/result/app"),
            "Expected WEB redirect path to contain /checkout/result (not /app), got: \(locationComponents.path)"
        )
        let rawQuery = locationComponents.percentEncodedQuery ?? ""
        XCTAssertTrue(rawQuery.contains("vnp_ResponseCode=00"), "Expected vnp_ResponseCode=00 in redirect query")

        let returnJSON = try webGetJSON(
            base: base,
            pathAndQuery: "/api/v1/public/payments/vnpay/return?\(rawQuery)",
            session: nil
        )
        XCTAssertEqual(returnJSON["orderCode"] as? String, orderCode)
        XCTAssertEqual(returnJSON["paymentState"] as? String, "SUCCEEDED")

        try awaitWebOrderFulfilled(base: base, orderCode: orderCode, session: session)
        return orderCode
    }

    private func refreshMyExamsAndStartAttempt(in app: XCUIApplication) {
        let namedScroll = app.scrollViews["myExams.scrollView"].firstMatch
        let scrollView = namedScroll.exists ? namedScroll : app.scrollViews.firstMatch
        XCTAssertTrue(scrollView.waitForExistence(timeout: networkTimeout), "Expected My Exams scrollView for pull-to-refresh")

        let start = scrollView.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.25))
        let finish = scrollView.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.85))
        start.press(forDuration: 0.1, thenDragTo: finish)

        let startButton = app.buttons["myExams.card.action.start.\(examCode)"].firstMatch
        XCTAssertTrue(
            startButton.waitForExistence(timeout: networkTimeout),
            "Purchased exam \(examCode) must appear in My Exams after pull-to-refresh"
        )
        XCTAssertFalse(
            app.descendants(matching: .any).matching(identifier: "myExams.emptyState").firstMatch.exists,
            "My Exams empty state must disappear once purchased exam loads"
        )
        openExamFromMyExamsAndStartAttempt(in: app)
    }

    private func openExamFromMyExamsAndStartAttempt(in app: XCUIApplication) {
        let startButton = app.buttons["myExams.card.action.start.\(examCode)"].firstMatch
        XCTAssertTrue(startButton.waitForExistence(timeout: networkTimeout))
        scrollUntilHittable(startButton, in: app)
        startButton.tap()

        let prepareStart = app.buttons["prepare.startButton"].firstMatch
        let prepareContinue = app.buttons["prepare.continueButton"].firstMatch
        let deadline = Date().addingTimeInterval(networkTimeout)
        var nextSwipeAt = Date().addingTimeInterval(2.0)
        var tappedAction = false
        while Date() < deadline {
            if prepareStart.exists {
                scrollUntilHittable(prepareStart, in: app)
                prepareStart.tap()
                tappedAction = true
                break
            }
            if prepareContinue.exists {
                scrollUntilHittable(prepareContinue, in: app)
                prepareContinue.tap()
                tappedAction = true
                break
            }
            if Date() >= nextSwipeAt {
                app.swipeUp()
                nextSwipeAt = Date().addingTimeInterval(2.0)
            }
            RunLoop.current.run(until: Date().addingTimeInterval(0.25))
        }
        XCTAssertTrue(tappedAction, "Expected Prepare screen with prepare.startButton or prepare.continueButton")

        let topBarBack = app.buttons["player.topBar.backButton"].firstMatch
        let topBarTitle = app.staticTexts["player.topBar.examTitle"].firstMatch
        let topBar = app.descendants(matching: .any).matching(identifier: "player.topBar").firstMatch
        let playerDeadline = Date().addingTimeInterval(attemptStartTimeout)
        var playerVisible = false
        while Date() < playerDeadline {
            if topBarBack.exists || topBarTitle.exists || topBar.exists {
                playerVisible = true
                break
            }
            RunLoop.current.run(until: Date().addingTimeInterval(0.3))
        }
        XCTAssertTrue(playerVisible, "Player topBar must appear after starting attempt")
    }

    private func collectCurrentPartItemIds(in app: XCUIApplication) -> [String] {
        let openedSheet = openQuestionGridIfNarrow(in: app)
        let prefix = "player.grid.cell."
        let cells = app.buttons.matching(NSPredicate(format: "identifier BEGINSWITH %@", prefix))
        XCTAssertTrue(cells.firstMatch.waitForExistence(timeout: networkTimeout), "Expected question grid cells")
        var seen = Set<String>()
        let ids = cells.allElementsBoundByAccessibilityElement
            .map { String($0.identifier.dropFirst(prefix.count)) }
            .filter { !$0.isEmpty && seen.insert($0).inserted }

        if openedSheet {
            let closeBtn = app.buttons["player.grid.closeButton"].firstMatch
            if closeBtn.exists && closeBtn.isHittable {
                closeBtn.tap()
            }
        }
        return ids
    }

    private func finishPartAndCollectNextItemIds(after previousIds: [String], in app: XCUIApplication) -> [String] {
        let finishPartBtn = app.buttons["player.topBar.actionButton"].firstMatch
        XCTAssertTrue(finishPartBtn.waitForExistence(timeout: networkTimeout))
        finishPartBtn.tap()

        let finishConfirm = app.buttons["player.finishPart.confirmButton"].firstMatch
        XCTAssertTrue(finishConfirm.waitForExistence(timeout: networkTimeout))
        finishConfirm.tap()

        let previousTitles = previousIds.map { "question.\($0).title" }
        let newTitle = app.staticTexts.matching(NSPredicate(
            format: "identifier BEGINSWITH 'question.' AND identifier ENDSWITH '.title' AND NOT (identifier IN %@)",
            previousTitles
        )).firstMatch
        XCTAssertTrue(newTitle.waitForExistence(timeout: networkTimeout), "Expected a question from the next part")
        let ids = collectCurrentPartItemIds(in: app)
        XCTAssertTrue(Set(previousIds).isDisjoint(with: ids), "The new grid must not contain questions from the finished part")
        return ids
    }

    private func answerAllItemsInCurrentPart(
        itemIds: [String],
        answeredTypes: inout Set<String>,
        playedAudioAssetIds: inout Set<String>,
        in app: XCUIApplication
    ) {
        let audioPredicate = NSPredicate(format: "identifier BEGINSWITH 'audio.primaryButton.'")
        for itemId in itemIds {
            navigateToItem(itemId: itemId, in: app)
            let frame = app.descendants(matching: .any).matching(identifier: "question.\(itemId).frame").firstMatch
            let title = app.staticTexts["question.\(itemId).title"].firstMatch
            XCTAssertTrue(
                frame.waitForExistence(timeout: networkTimeout) || title.waitForExistence(timeout: 3),
                "Expected question frame for \(itemId)"
            )

            if frame.exists {
                let frameAudioButtons = frame.buttons.matching(audioPredicate)
                for i in 0..<frameAudioButtons.count {
                    let btn = frameAudioButtons.element(boundBy: i)
                    guard btn.exists else { continue }
                    let assetId = String(btn.identifier.dropFirst("audio.primaryButton.".count))
                    guard !assetId.isEmpty, !playedAudioAssetIds.contains(assetId) else { continue }
                    scrollUntilHittable(btn, in: app)
                    playAndVerifyAudio(assetId: assetId, button: btn, in: app)
                    playedAudioAssetIds.insert(assetId)
                }
            }
            let visibleAudioButtons = app.buttons.matching(audioPredicate)
            for i in 0..<visibleAudioButtons.count {
                let btn = visibleAudioButtons.element(boundBy: i)
                guard btn.exists else { continue }
                let assetId = String(btn.identifier.dropFirst("audio.primaryButton.".count))
                guard !assetId.isEmpty, !playedAudioAssetIds.contains(assetId) else { continue }
                if !btn.isHittable {
                    scrollUntilHittable(btn, in: app, maxSwipes: 3)
                }
                guard btn.isHittable else { continue }
                playAndVerifyAudio(assetId: assetId, button: btn, in: app)
                playedAudioAssetIds.insert(assetId)
            }

            let optionButtons = app.buttons.matching(NSPredicate(format: "identifier BEGINSWITH 'question.\(itemId).option.'"))
            let tfTrueButtons = app.buttons.matching(NSPredicate(format: "identifier BEGINSWITH 'question.\(itemId).tf.' AND identifier ENDSWITH '.true'"))
            let clozeFields = app.textFields.matching(NSPredicate(format: "identifier BEGINSWITH 'question.\(itemId).cloze.'"))
            let shortAnswerField = app.textFields["question.\(itemId).shortAnswerField"].firstMatch
            let matchSlots = app.buttons.matching(NSPredicate(format: "identifier BEGINSWITH 'question.\(itemId).match.slot.'"))
            let essayInput = app.textViews["question.\(itemId).essayInput"].firstMatch
            let essayEditor = app.textViews["question.\(itemId).essayEditor"].firstMatch
            let essayAny = app.descendants(matching: .any).matching(identifier: "question.\(itemId).essayEditor").firstMatch

            if optionButtons.count > 0 {
                let typeChip = app.staticTexts["question.\(itemId).typeChip"].firstMatch
                let chipLabel = typeChip.exists ? typeChip.label.lowercased() : ""
                let isMultiple = chipLabel.contains("nhiều") || chipLabel.contains("multiple")
                let firstOpt = optionButtons.element(boundBy: 0)
                scrollUntilHittable(firstOpt, in: app)
                firstOpt.tap()
                if isMultiple {
                    if optionButtons.count >= 2 {
                        let secondOpt = optionButtons.element(boundBy: 1)
                        scrollUntilHittable(secondOpt, in: app)
                        secondOpt.tap()
                    }
                    answeredTypes.insert("MULTIPLE_CHOICE")
                } else {
                    answeredTypes.insert("SINGLE_CHOICE")
                }
            } else if tfTrueButtons.count > 0 {
                for i in 0..<tfTrueButtons.count {
                    let btn = tfTrueButtons.element(boundBy: i)
                    scrollUntilHittable(btn, in: app)
                    btn.tap()
                }
                answeredTypes.insert("TRUE_FALSE")
            } else if clozeFields.count > 0 {
                for i in 0..<clozeFields.count {
                    let field = clozeFields.element(boundBy: i)
                    scrollUntilHittable(field, in: app)
                    field.tap()
                    field.typeText("qa\(i + 1)")
                }
                dismissAttemptKeyboard(in: app)
                answeredTypes.insert("CLOZE")
            } else if shortAnswerField.exists {
                scrollUntilHittable(shortAnswerField, in: app)
                shortAnswerField.tap()
                shortAnswerField.typeText("42")
                dismissAttemptKeyboard(in: app)
                answeredTypes.insert("SHORT_ANSWER")
            } else if matchSlots.count > 0 {
                let cards = app.buttons.matching(NSPredicate(format: "identifier BEGINSWITH 'question.\(itemId).match.tray.'"))
                for i in 0..<matchSlots.count {
                    let slot = matchSlots.element(boundBy: i)
                    if cards.count == 0 {
                        let leftId = String(slot.identifier.dropFirst("question.\(itemId).match.slot.".count))
                        let clear = app.buttons["question.\(itemId).match.\(leftId).clear"]
                        scrollUntilHittable(clear, in: app)
                        clear.tap()
                    }
                    let choice = cards.firstMatch
                    XCTAssertTrue(choice.waitForExistence(timeout: 5), "Expected a matching choice for \(itemId)")
                    scrollUntilHittable(choice, in: app)
                    choice.tap()
                    scrollUntilHittable(slot, in: app)
                    slot.tap()
                }
                answeredTypes.insert("MATCHING")
            } else if essayInput.exists || essayEditor.exists || essayAny.exists {
                let editorTarget: XCUIElement
                if essayInput.exists {
                    editorTarget = essayInput
                } else if essayEditor.exists {
                    editorTarget = essayEditor
                } else if essayAny.textViews.firstMatch.exists {
                    editorTarget = essayAny.textViews.firstMatch
                } else {
                    editorTarget = essayAny
                }
                scrollUntilHittable(editorTarget, in: app)
                editorTarget.tap()
                editorTarget.typeText("Bai lam tu luan kiem thu tu dong tren iOS.")
                dismissAttemptKeyboard(in: app)
                answeredTypes.insert("ESSAY")
            }
        }
    }

    private func playAndVerifyAudio(assetId: String, button: XCUIElement, in app: XCUIApplication) {
        let enableDeadline = Date().addingTimeInterval(8)
        while !button.isEnabled && Date() < enableDeadline {
            RunLoop.current.run(until: Date().addingTimeInterval(0.2))
        }
        let badge = app.staticTexts["audio.playsBadge.\(assetId)"].firstMatch
        let timeLabel = app.staticTexts["audio.timeLabel.\(assetId)"].firstMatch
        let badgeBefore = badge.exists ? badge.label : ""
        button.tap()

        let deadline = Date().addingTimeInterval(networkTimeout)
        var started = false
        while Date() < deadline {
            let label = button.label
            let badgeNow = badge.exists ? badge.label : ""
            let timeNow = timeLabel.exists ? timeLabel.label : ""
            if label.localizedCaseInsensitiveContains("Đang phát")
                || label.localizedCaseInsensitiveContains("Playing")
                || label.localizedCaseInsensitiveContains("Phát lại")
                || label.localizedCaseInsensitiveContains("Resume")
                || badgeNow.localizedCaseInsensitiveContains("hết lượt")
                || badgeNow.localizedCaseInsensitiveContains("No plays")
                || (!badgeBefore.isEmpty && !badgeNow.isEmpty && badgeNow != badgeBefore)
                || (!timeNow.isEmpty && !timeNow.hasPrefix("00:00"))
            {
                started = true
                break
            }
            RunLoop.current.run(until: Date().addingTimeInterval(0.3))
        }
        XCTAssertTrue(started, "Expected audio playback to start for asset \(assetId)")
    }

    private func waitForSavedStatus(in app: XCUIApplication) {
        let saveStatus = app.descendants(matching: .any).matching(identifier: "player.topBar.saveStatus").firstMatch
        let deadline = Date().addingTimeInterval(networkTimeout)
        while Date() < deadline {
            if saveStatus.exists {
                let text = saveStatus.label
                if text.localizedCaseInsensitiveContains("Đã lưu") || text.localizedCaseInsensitiveContains("Saved") {
                    return
                }
            }
            RunLoop.current.run(until: Date().addingTimeInterval(0.3))
        }
        XCTAssertTrue(
            saveStatus.exists && (saveStatus.label.localizedCaseInsensitiveContains("Đã lưu") || saveStatus.label.localizedCaseInsensitiveContains("Saved")),
            "Expected player save status to reach Saved state"
        )
    }

    private func navigateToItem(itemId: String, in app: XCUIApplication) {
        let openedSheet = openQuestionGridIfNarrow(in: app)
        let cell = app.buttons["player.grid.cell.\(itemId)"].firstMatch
        if cell.waitForExistence(timeout: 5) {
            scrollUntilHittable(cell, in: app)
            cell.tap()
        } else if openedSheet {
            let closeBtn = app.buttons["player.grid.closeButton"].firstMatch
            if closeBtn.exists && closeBtn.isHittable {
                closeBtn.tap()
            }
        }
    }

    private func openQuestionGridIfNarrow(in app: XCUIApplication) -> Bool {
        let sheet = app.descendants(matching: .any).matching(identifier: "player.grid.sheet").firstMatch
        if sheet.exists { return true }
        let openGrid = app.buttons["player.bottomBar.openGrid"].firstMatch
        if openGrid.exists && openGrid.isHittable {
            openGrid.tap()
            _ = sheet.waitForExistence(timeout: 5)
            return true
        }
        return false
    }

    private func dismissAttemptKeyboard(in app: XCUIApplication) {
        let title = app.staticTexts["player.topBar.examTitle"].firstMatch
        if title.exists && title.isHittable {
            title.tap()
            return
        }
        let saveStatus = app.descendants(matching: .any).matching(identifier: "player.topBar.saveStatus").firstMatch
        if saveStatus.exists && saveStatus.isHittable {
            saveStatus.tap()
        }
    }

    private func verifyResultReviewAndHistory(in app: XCUIApplication) {
        let closedViewResult = app.buttons["player.closed.viewResultButton"].firstMatch
        let reviewButton = app.buttons["result.actions.reviewButton"].firstMatch
        let resultExamName = app.staticTexts["result.header.examName"].firstMatch
        let resultScroll = app.descendants(matching: .any).matching(identifier: "result.loaded.scroll").firstMatch
        let resultTotalCard = app.descendants(matching: .any).matching(identifier: "result.total.card").firstMatch

        let deadline = Date().addingTimeInterval(gradingTimeout)
        while Date() < deadline {
            if closedViewResult.exists {
                scrollUntilHittable(closedViewResult, in: app)
                closedViewResult.tap()
                RunLoop.current.run(until: Date().addingTimeInterval(0.5))
                continue
            }
            if reviewButton.exists {
                break
            }
            if resultExamName.exists || resultScroll.exists || resultTotalCard.exists {
                app.swipeUp()
            }
            RunLoop.current.run(until: Date().addingTimeInterval(0.5))
        }
        XCTAssertTrue(reviewButton.exists, "Expected Result screen with Xem lại bài làm button")
        scrollUntilHittable(reviewButton, in: app)
        reviewButton.tap()

        let reviewHeader = app.staticTexts["review.header.title"].firstMatch
        let reviewScroll = app.descendants(matching: .any).matching(identifier: "review.questions.scroll").firstMatch
        XCTAssertTrue(
            reviewHeader.waitForExistence(timeout: networkTimeout) || reviewScroll.waitForExistence(timeout: 5),
            "Expected Review screen content to load"
        )

        let backBtn = app.navigationBars.buttons.element(boundBy: 0)
        if backBtn.exists && backBtn.isHittable {
            backBtn.tap()
        }

        let historyButton = app.buttons["result.actions.historyButton"].firstMatch
        if historyButton.waitForExistence(timeout: 5) {
            scrollUntilHittable(historyButton, in: app)
            historyButton.tap()
        } else {
            openTab(title: "Lịch sử", fallbackId: "shell.dest.history", in: app)
        }

        let historyRows = app.descendants(matching: .any).matching(
            NSPredicate(format: "identifier BEGINSWITH 'history.row.titleButton.' OR identifier BEGINSWITH 'history.row.titleText.' OR identifier BEGINSWITH 'history.row.scope.'")
        )
        XCTAssertTrue(
            historyRows.firstMatch.waitForExistence(timeout: networkTimeout),
            "Expected submitted attempt row in History tab"
        )
    }

    private func verifyMyOrdersContainsPurchasedOrder(_ orderCode: String, in app: XCUIApplication) {
        openTab(title: "Tài khoản", fallbackId: "shell.dest.account", in: app)
        let ordersRow = app.buttons["account.ordersRow"].firstMatch
        XCTAssertTrue(ordersRow.waitForExistence(timeout: networkTimeout), "Expected account.ordersRow on Account screen")
        scrollUntilHittable(ordersRow, in: app)
        ordersRow.tap()

        let orderOpenButton = app.buttons["orders.row.\(orderCode).open"].firstMatch
        let orderRow = app.descendants(matching: .any).matching(identifier: "orders.row.\(orderCode)").firstMatch
        XCTAssertTrue(
            orderOpenButton.waitForExistence(timeout: networkTimeout) || orderRow.waitForExistence(timeout: 5),
            "Expected purchased order \(orderCode) in My Orders list"
        )
        let rowTarget = orderOpenButton.exists ? orderOpenButton : orderRow
        scrollUntilHittable(rowTarget, in: app)
        XCTAssertTrue(
            rowTarget.label.contains(orderCode) || app.staticTexts[orderCode].firstMatch.exists,
            "Orders row must display order code \(orderCode)"
        )
        XCTAssertTrue(
            rowTarget.label.contains("Đã cấp bài thi")
                || rowTarget.label.contains("Exam granted")
                || app.descendants(matching: .any).matching(identifier: "orders.row.\(orderCode).state").firstMatch.exists,
            "Orders row must display fulfilled state for \(orderCode), got label=\(rowTarget.label)"
        )
        XCTAssertTrue(
            app.buttons["orders.row.\(orderCode).goMyExamsButton"].firstMatch.exists,
            "Fulfilled order row must offer goMyExamsButton"
        )
        XCTAssertFalse(
            app.buttons["orders.row.\(orderCode).payButton"].exists,
            "Orders list must never offer in-app payment"
        )

        rowTarget.tap()
        let detailHeading = app.staticTexts["orderDetail.heading"].firstMatch
        XCTAssertTrue(
            detailHeading.waitForExistence(timeout: networkTimeout),
            "Expected OrderDetail screen for \(orderCode)"
        )
        XCTAssertTrue(
            detailHeading.label.contains(orderCode),
            "OrderDetail heading must contain \(orderCode), got \(detailHeading.label)"
        )
        XCTAssertTrue(
            app.descendants(matching: .any).matching(identifier: "orderDetail.stateBadge").firstMatch.exists,
            "OrderDetail must display state badge"
        )

        for _ in 0..<2 {
            if app.staticTexts["account.profile.fullName"].firstMatch.exists {
                break
            }
            let backBtn = app.navigationBars.buttons.element(boundBy: 0)
            if backBtn.waitForExistence(timeout: 3) && backBtn.isHittable {
                backBtn.tap()
            }
            _ = app.staticTexts["account.profile.fullName"].firstMatch.waitForExistence(timeout: 3)
        }
    }

    private func editProfileAndVerifyPersistence(editedFullName: String, in app: XCUIApplication) {
        openTab(title: "Tài khoản", fallbackId: "shell.dest.account", in: app)
        let accountName = app.staticTexts["account.profile.fullName"].firstMatch
        let profileLoaded = app.descendants(matching: .any).matching(identifier: "account.profile.loaded").firstMatch
        XCTAssertTrue(
            accountName.waitForExistence(timeout: networkTimeout) || profileLoaded.waitForExistence(timeout: 3),
            "Expected Account profile section to load"
        )

        let openProfileBtn = app.buttons["account.profile.openButton"].firstMatch
        if openProfileBtn.exists && openProfileBtn.isHittable {
            openProfileBtn.tap()
        } else if accountName.exists && accountName.isHittable {
            accountName.tap()
        } else {
            profileLoaded.tap()
        }

        let fullNameField = app.textFields["profile.info.fullNameField"].firstMatch
        XCTAssertTrue(fullNameField.waitForExistence(timeout: networkTimeout))
        scrollUntilHittable(fullNameField, in: app)
        fullNameField.tap()
        clearAndType(fullNameField, text: editedFullName)

        dismissKeyboard(in: app, fallbackHeading: "Hồ sơ")

        let saveButton = app.buttons["profile.info.saveButton"].firstMatch
        scrollUntilHittable(saveButton, in: app)
        saveButton.tap()

        let toast = app.descendants(matching: .any).matching(identifier: "profile.toast").firstMatch
        _ = toast.waitForExistence(timeout: networkTimeout)

        let backBtn = app.navigationBars.buttons.element(boundBy: 0)
        if backBtn.exists && backBtn.isHittable {
            backBtn.tap()
        }

        let accountFullName = app.staticTexts["account.profile.fullName"].firstMatch
        XCTAssertTrue(accountFullName.waitForExistence(timeout: networkTimeout))
        XCTAssertEqual(accountFullName.label, editedFullName, "Edited full name must persist on Account screen")
    }

    private func selfDeleteAndVerifyReloginRejected(username: String, password: String, in app: XCUIApplication) {
        let deleteRow = app.buttons["account.deleteAccountRow"].firstMatch
        XCTAssertTrue(deleteRow.waitForExistence(timeout: networkTimeout))
        scrollUntilHittable(deleteRow, in: app)
        deleteRow.tap()

        let deleteToggle = app.buttons["deleteAccount.passwordToggle"].firstMatch
        XCTAssertTrue(deleteToggle.waitForExistence(timeout: networkTimeout))
        scrollUntilHittable(deleteToggle, in: app)
        deleteToggle.tap()

        let deletePasswordField = app.textFields["deleteAccount.passwordField"].firstMatch
        XCTAssertTrue(deletePasswordField.waitForExistence(timeout: 5))
        scrollUntilHittable(deletePasswordField, in: app)
        deletePasswordField.tap()
        deletePasswordField.typeText(password)

        dismissKeyboard(in: app, fallbackHeading: "Xóa tài khoản")

        let acknowledgeButton = app.buttons["deleteAccount.acknowledgeButton"].firstMatch
        scrollUntilHittable(acknowledgeButton, in: app)
        acknowledgeButton.tap()

        let submitButton = app.buttons["deleteAccount.submitButton"].firstMatch
        scrollUntilHittable(submitButton, in: app)
        submitButton.tap()

        let confirmById = app.alerts.buttons["deleteAccount.confirmActionButton"].firstMatch
        let confirmByTitle = app.alerts.buttons["Xóa tài khoản"].firstMatch
        if confirmById.waitForExistence(timeout: 5) {
            confirmById.tap()
        } else {
            XCTAssertTrue(confirmByTitle.waitForExistence(timeout: 5), "Delete confirmation alert must appear")
            confirmByTitle.tap()
        }

        let identifierField = app.textFields["login.identifierField"].firstMatch
        XCTAssertTrue(
            identifierField.waitForExistence(timeout: networkTimeout),
            "Self-deletion must return to Login screen"
        )

        identifierField.tap()
        identifierField.typeText(username)
        let passwordField = app.secureTextFields["login.passwordField"].firstMatch
        XCTAssertTrue(passwordField.waitForExistence(timeout: 5))
        passwordField.tap()
        passwordField.typeText(password)
        let loginSubmit = app.buttons["login.submitButton"].firstMatch
        scrollUntilHittable(loginSubmit, in: app)
        loginSubmit.tap()

        let loginBanner = app.descendants(matching: .any).matching(identifier: "login.bannerMessage").firstMatch
        XCTAssertTrue(
            loginBanner.waitForExistence(timeout: networkTimeout),
            "Deleted account re-login must fail with error banner on Login screen"
        )
        XCTAssertTrue(identifierField.exists, "Must remain on Login screen after deleted account login attempt")
    }

    private func verifyAdminPreservationAfterSelfDelete(username: String, orderCode: String) throws {
        let base = apiBaseURL.trimmingCharacters(in: CharacterSet(charactersIn: "/"))
        let accessToken = try obtainAdminAccessToken(base: base)

        let encodedOrder = orderCode.addingPercentEncoding(withAllowedCharacters: .urlQueryAllowed) ?? orderCode
        let ordersJSON = try adminGetJSON(
            base: base,
            pathAndQuery: "/api/v1/admin/orders?q=\(encodedOrder)",
            accessToken: accessToken
        )
        let orderItems = (ordersJSON["items"] as? [[String: Any]]) ?? []
        let matchingOrder = orderItems.first {
            ($0["code"] as? String) == orderCode
                && ($0["buyerUsername"] as? String)?.caseInsensitiveCompare(username) == .orderedSame
        }
        let unwrappedOrder = try XCTUnwrap(matchingOrder, "Admin orders must preserve fulfilled order \(orderCode)")
        XCTAssertEqual(unwrappedOrder["orderState"] as? String, "FULFILLED")
        let userId = try XCTUnwrap(
            unwrappedOrder["buyerUserId"] as? String,
            "Admin order \(orderCode) missing buyerUserId"
        )

        let encodedUserId = userId.addingPercentEncoding(withAllowedCharacters: .urlQueryAllowed) ?? userId
        let usersJSON = try adminGetJSON(
            base: base,
            pathAndQuery: "/api/v1/admin/users?includeDeleted=true&q=\(encodedUserId)",
            accessToken: accessToken
        )
        let userItems = (usersJSON["items"] as? [[String: Any]]) ?? []
        let userSummary = userItems.first { ($0["id"] as? String) == userId }
        let unwrappedSummary = try XCTUnwrap(
            userSummary,
            "Admin users list with includeDeleted=true must return deleted student \(userId)"
        )
        XCTAssertEqual(unwrappedSummary["username"] as? String, "deleted-\(userId)")
        XCTAssertNotNil(unwrappedSummary["deletedAt"] as? String, "User summary deletedAt must be non-null")

        let userDetail = try adminGetJSON(
            base: base,
            pathAndQuery: "/api/v1/admin/users/\(userId)",
            accessToken: accessToken
        )
        XCTAssertEqual(userDetail["deleteReason"] as? String, "SELF_DELETED")
        XCTAssertNotNil(userDetail["deletedAt"] as? String, "User detail deletedAt must be non-null")

        let attemptsJSON = try adminGetJSON(
            base: base,
            pathAndQuery: "/api/v1/admin/attempts?user=\(encodedUserId)",
            accessToken: accessToken
        )
        let attempts = (attemptsJSON["items"] as? [[String: Any]]) ?? []
        XCTAssertFalse(attempts.isEmpty, "Admin attempts must preserve student's attempt after self-delete")
    }

    private struct WebSessionCookies {
        let accessToken: String
        let xsrfToken: String

        var cookieHeader: String {
            "thi360_at=\(accessToken); thi360_xsrf=\(xsrfToken)"
        }
    }

    private func loginWebSession(base: String, identifier: String, password: String) throws -> WebSessionCookies {
        guard let url = URL(string: "\(base)/api/v1/auth/login") else {
            throw URLError(.badURL)
        }
        var request = URLRequest(url: url)
        request.httpMethod = "POST"
        request.setValue("application/json", forHTTPHeaderField: "Content-Type")
        request.httpBody = try JSONSerialization.data(withJSONObject: [
            "identifier": identifier,
            "password": password
        ])

        let (_, response) = try performSyncRequest(request)
        guard let http = response as? HTTPURLResponse, (200...299).contains(http.statusCode) else {
            throw URLError(.userAuthenticationRequired)
        }

        let headers = http.allHeaderFields.reduce(into: [String: String]()) { acc, pair in
            if let k = pair.key as? String, let v = pair.value as? String {
                acc[k] = v
            }
        }
        let cookies = HTTPCookie.cookies(withResponseHeaderFields: headers, for: url)
        guard let accessCookie = cookies.first(where: { $0.name == "thi360_at" }), !accessCookie.value.isEmpty else {
            throw URLError(.userAuthenticationRequired)
        }
        let xsrfToken = cookies.first(where: { $0.name == "thi360_xsrf" })?.value ?? ""
        return WebSessionCookies(accessToken: accessCookie.value, xsrfToken: xsrfToken)
    }

    private func webGetJSON(base: String, pathAndQuery: String, session: WebSessionCookies?) throws -> [String: Any] {
        guard let url = URL(string: "\(base)\(pathAndQuery)") else {
            throw URLError(.badURL)
        }
        var request = URLRequest(url: url)
        request.httpMethod = "GET"
        if let session {
            request.setValue(session.cookieHeader, forHTTPHeaderField: "Cookie")
        }
        let (data, response) = try performSyncRequest(request)
        guard let http = response as? HTTPURLResponse, (200...299).contains(http.statusCode) else {
            throw URLError(.badServerResponse)
        }
        return try XCTUnwrap(JSONSerialization.jsonObject(with: data) as? [String: Any])
    }

    private func webPostJSON(
        base: String,
        path: String,
        payload: [String: Any],
        session: WebSessionCookies,
        idempotencyKey: String? = nil,
        expectedStatusCode: Int? = nil
    ) throws -> [String: Any] {
        guard !session.xsrfToken.isEmpty else {
            throw URLError(.userAuthenticationRequired)
        }
        guard let url = URL(string: "\(base)\(path)") else {
            throw URLError(.badURL)
        }
        var request = URLRequest(url: url)
        request.httpMethod = "POST"
        request.setValue("application/json", forHTTPHeaderField: "Content-Type")
        request.setValue(session.cookieHeader, forHTTPHeaderField: "Cookie")
        request.setValue(session.xsrfToken, forHTTPHeaderField: "X-XSRF-TOKEN")
        if let idempotencyKey {
            request.setValue(idempotencyKey, forHTTPHeaderField: "Idempotency-Key")
        }
        request.httpBody = try JSONSerialization.data(withJSONObject: payload)

        let (data, response) = try performSyncRequest(request)
        let http = try XCTUnwrap(response as? HTTPURLResponse)
        if let expectedStatusCode {
            XCTAssertEqual(http.statusCode, expectedStatusCode, "Web POST \(path) expected HTTP \(expectedStatusCode)")
        } else {
            guard (200...299).contains(http.statusCode) else {
                throw URLError(.badServerResponse)
            }
        }
        return try XCTUnwrap(JSONSerialization.jsonObject(with: data) as? [String: Any])
    }

    private func awaitWebOrderFulfilled(base: String, orderCode: String, session: WebSessionCookies) throws {
        let encodedOrder = orderCode.addingPercentEncoding(withAllowedCharacters: .urlPathAllowed) ?? orderCode
        let deadline = Date().addingTimeInterval(paymentTimeout)
        var lastState = "unknown"
        while Date() < deadline {
            let detail = try webGetJSON(
                base: base,
                pathAndQuery: "/api/v1/me/orders/\(encodedOrder)",
                session: session
            )
            lastState = (detail["state"] as? String) ?? "missing"
            if lastState == "FULFILLED" {
                return
            }
            Thread.sleep(forTimeInterval: 0.3)
        }
        XCTFail("Timed out waiting for order \(orderCode) to reach FULFILLED via web API (lastState=\(lastState))")
    }

    private func resolveAgainstApiBase(_ rawUrl: String) throws -> URL {
        let baseString = apiBaseURL.trimmingCharacters(in: CharacterSet(charactersIn: "/"))
        guard let baseURL = URL(string: baseString),
              let baseScheme = baseURL.scheme,
              let baseHost = baseURL.host
        else {
            throw URLError(.badURL)
        }
        let trimmed = rawUrl.trimmingCharacters(in: .whitespacesAndNewlines)
        let resolved: URL
        if trimmed.hasPrefix("http://") || trimmed.hasPrefix("https://") {
            guard let parsed = URL(string: trimmed) else { throw URLError(.badURL) }
            resolved = parsed
        } else {
            let cleanPath = trimmed.hasPrefix("/") ? trimmed : "/\(trimmed)"
            guard let parsed = URL(string: "\(baseString)\(cleanPath)") else { throw URLError(.badURL) }
            resolved = parsed
        }
        if let host = resolved.host?.lowercased(), host == "localhost" || host == "127.0.0.1" {
            var comps = URLComponents(url: resolved, resolvingAgainstBaseURL: false) ?? URLComponents()
            comps.scheme = baseScheme
            comps.host = baseHost
            comps.port = baseURL.port
            if let rewritten = comps.url {
                return rewritten
            }
        }
        return resolved
    }

    private func extractMockSuccessHref(from html: String) -> String? {
        guard let anchorRegex = try? NSRegularExpression(pattern: #"<a\b[^>]*>"#, options: [.caseInsensitive]),
              let hrefRegex = try? NSRegularExpression(pattern: #"href\s*=\s*["']([^"']+)["']"#, options: [.caseInsensitive])
        else {
            return nil
        }
        let fullRange = NSRange(html.startIndex..., in: html)
        for match in anchorRegex.matches(in: html, range: fullRange) {
            guard let matchRange = Range(match.range, in: html) else { continue }
            let tag = String(html[matchRange])
            guard tag.contains(#"data-mock-action="success""#) || tag.contains(#"data-mock-action='success'"#) else {
                continue
            }
            let tagRange = NSRange(tag.startIndex..., in: tag)
            guard let hrefMatch = hrefRegex.firstMatch(in: tag, range: tagRange),
                  hrefMatch.numberOfRanges > 1,
                  let hrefRange = Range(hrefMatch.range(at: 1), in: tag)
            else {
                continue
            }
            return String(tag[hrefRange])
                .replacingOccurrences(of: "&amp;", with: "&")
                .replacingOccurrences(of: "&quot;", with: "\"")
                .replacingOccurrences(of: "&#39;", with: "'")
                .replacingOccurrences(of: "&lt;", with: "<")
                .replacingOccurrences(of: "&gt;", with: ">")
        }
        return nil
    }

    private func obtainAdminAccessToken(base: String) throws -> String {
        try loginWebSession(base: base, identifier: adminUsername, password: adminPassword).accessToken
    }

    private func adminGetJSON(base: String, pathAndQuery: String, accessToken: String) throws -> [String: Any] {
        guard let url = URL(string: "\(base)\(pathAndQuery)") else {
            throw URLError(.badURL)
        }
        var request = URLRequest(url: url)
        request.httpMethod = "GET"
        request.setValue("Bearer \(accessToken)", forHTTPHeaderField: "Authorization")
        let (data, response) = try performSyncRequest(request)
        guard let http = response as? HTTPURLResponse, (200...299).contains(http.statusCode) else {
            throw URLError(.badServerResponse)
        }
        return try XCTUnwrap(JSONSerialization.jsonObject(with: data) as? [String: Any])
    }

    private func waitForAuthenticatedMyExams(in app: XCUIApplication) {
        let myExamsHeading = app.staticTexts["myExams.heading"].firstMatch
        let myExamsTitle = app.staticTexts["Bài thi của tôi"].firstMatch
        let bioLater = app.buttons["biometric.enable.laterButton"].firstMatch
        let deadline = Date().addingTimeInterval(networkTimeout)

        while Date() < deadline {
            if myExamsHeading.exists || myExamsTitle.exists {
                break
            }
            if bioLater.exists && bioLater.isHittable {
                bioLater.tap()
            }
            RunLoop.current.run(until: Date().addingTimeInterval(0.25))
        }
        XCTAssertTrue(myExamsHeading.exists || myExamsTitle.exists, "Expected authenticated My Exams screen")
        let emptyState = app.descendants(matching: .any).matching(identifier: "myExams.emptyState").firstMatch
        let moreButton = app.buttons["myExams.empty.moreExamsButton"].firstMatch
        XCTAssertTrue(
            emptyState.waitForExistence(timeout: networkTimeout) || moreButton.waitForExistence(timeout: 5),
            "Expected empty My Exams state for newly registered student"
        )
    }

    private func openTab(title: String, fallbackId: String, in app: XCUIApplication) {
        let tabButton = app.tabBars.buttons[title].firstMatch
        if tabButton.waitForExistence(timeout: 3) {
            tabButton.tap()
            return
        }
        let destButton = app.buttons[fallbackId].firstMatch
        XCTAssertTrue(destButton.waitForExistence(timeout: 5))
        destButton.tap()
    }

    private func clearAndType(_ element: XCUIElement, text: String) {
        if let current = element.value as? String, !current.isEmpty {
            let deleteString = String(repeating: XCUIKeyboardKey.delete.rawValue, count: current.count + 4)
            element.typeText(deleteString)
        }
        element.typeText(text)
    }

    private func scrollUntilHittable(_ element: XCUIElement, in app: XCUIApplication, maxSwipes: Int = 6) {
        for _ in 0..<maxSwipes {
            if element.exists && element.isHittable {
                return
            }
            app.swipeUp()
        }
    }

    private func dismissKeyboard(in app: XCUIApplication, fallbackHeading: String) {
        let heading = app.staticTexts[fallbackHeading].firstMatch
        if heading.exists && heading.isHittable {
            heading.tap()
        }
    }

    private struct MailpitMessageDetail {
        let id: String
        let text: String
        let html: String
    }

    private func awaitMailpitMessage(
        recipientEmail: String,
        excluding seenIDs: Set<String>,
        matcher: (MailpitMessageDetail) -> Bool
    ) throws -> MailpitMessageDetail {
        let deadline = Date().addingTimeInterval(mailpitTimeout)
        let base = mailpitBaseURL.trimmingCharacters(in: CharacterSet(charactersIn: "/"))
        var lastError = "none"

        while Date() < deadline {
            do {
                guard let listURL = URL(string: "\(base)/api/v1/messages?limit=50") else {
                    throw NSError(domain: "PortalSmokeMailpit", code: -1)
                }
                let (data, response) = try performSyncRequest(URLRequest(url: listURL))
                if let http = response as? HTTPURLResponse, (200...299).contains(http.statusCode),
                   let json = try JSONSerialization.jsonObject(with: data) as? [String: Any],
                   let messages = json["messages"] as? [[String: Any]]
                {
                    for entry in messages {
                        guard let id = entry["ID"] as? String, !seenIDs.contains(id) else { continue }
                        guard message(entry, hasRecipient: recipientEmail) else { continue }
                        if let detail = try fetchMailpitMessage(base: base, id: id), matcher(detail) {
                            return detail
                        }
                    }
                }
            } catch {
                lastError = "\(error)"
            }
            Thread.sleep(forTimeInterval: mailpitPollInterval)
        }
        XCTFail("Timed out waiting for Mailpit email to \(recipientEmail) (lastError=\(lastError))")
        throw NSError(domain: "PortalSmokeMailpit", code: -2)
    }

    private func message(_ entry: [String: Any], hasRecipient email: String) -> Bool {
        guard let recipients = entry["To"] as? [[String: Any]] else { return false }
        return recipients.contains { recipient in
            (recipient["Address"] as? String)?.caseInsensitiveCompare(email) == .orderedSame
        }
    }

    private func fetchMailpitMessage(base: String, id: String) throws -> MailpitMessageDetail? {
        guard let url = URL(string: "\(base)/api/v1/message/\(id)") else { return nil }
        let (data, response) = try performSyncRequest(URLRequest(url: url))
        guard let http = response as? HTTPURLResponse, (200...299).contains(http.statusCode),
              let json = try JSONSerialization.jsonObject(with: data) as? [String: Any]
        else {
            return nil
        }
        return MailpitMessageDetail(
            id: id,
            text: (json["Text"] as? String) ?? "",
            html: (json["HTML"] as? String) ?? ""
        )
    }

    private func extractOtpCode(from message: MailpitMessageDetail) -> String? {
        if let code = firstRegexCapture(#"(?<![#\d])(\d{6})(?!\d)"#, in: message.text) {
            return code
        }
        let stripped = message.html.replacingOccurrences(of: #"<[^>]+>"#, with: " ", options: .regularExpression)
        return firstRegexCapture(#"(?<![#\d])(\d{6})(?!\d)"#, in: stripped)
    }

    private func firstRegexCapture(_ pattern: String, in source: String) -> String? {
        guard let regex = try? NSRegularExpression(pattern: pattern) else { return nil }
        let range = NSRange(source.startIndex..., in: source)
        guard let match = regex.firstMatch(in: source, range: range),
              match.numberOfRanges > 1,
              let captureRange = Range(match.range(at: 1), in: source)
        else {
            return nil
        }
        return String(source[captureRange])
    }

    private final class NoRedirectSessionDelegate: NSObject, URLSessionTaskDelegate, @unchecked Sendable {
        func urlSession(
            _ session: URLSession,
            task: URLSessionTask,
            willPerformHTTPRedirection response: HTTPURLResponse,
            newRequest request: URLRequest,
            completionHandler: @escaping (URLRequest?) -> Void
        ) {
            completionHandler(nil)
        }
    }

    private func performSyncRequest(_ request: URLRequest, followRedirects: Bool = true) throws -> (Data, URLResponse) {
        let semaphore = DispatchSemaphore(value: 0)
        var capturedData: Data?
        var capturedResponse: URLResponse?
        var capturedError: Error?

        let config = URLSessionConfiguration.ephemeral
        config.httpShouldSetCookies = false
        config.httpCookieAcceptPolicy = .never
        let delegate: URLSessionTaskDelegate? = followRedirects ? nil : NoRedirectSessionDelegate()
        let session = URLSession(configuration: config, delegate: delegate, delegateQueue: nil)
        defer { session.finishTasksAndInvalidate() }

        let task = session.dataTask(with: request) { data, response, error in
            capturedData = data
            capturedResponse = response
            capturedError = error
            semaphore.signal()
        }
        task.resume()

        if semaphore.wait(timeout: .now() + 20) == .timedOut {
            task.cancel()
            throw URLError(.timedOut)
        }
        if let capturedError {
            throw capturedError
        }
        guard let capturedData, let capturedResponse else {
            throw URLError(.badServerResponse)
        }
        return (capturedData, capturedResponse)
    }
}
