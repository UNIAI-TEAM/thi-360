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

        let orderCode = try browsePurchaseAndFulfillExam(in: app)

        openExamFromMyExamsAndStartAttempt(in: app)

        var answeredTypes = Set<String>()
        var audioPlayedCount = 0

        let part1Items = collectCurrentPartItemIds(in: app)
        XCTAssertFalse(part1Items.isEmpty, "Expected Part 1 items to be non-empty")
        audioPlayedCount += answerAllItemsInCurrentPart(
            itemIds: part1Items,
            answeredTypes: &answeredTypes,
            in: app
        )
        waitForSavedStatus(in: app)

        let finishPartBtn = app.buttons["player.topBar.actionButton"].firstMatch
        XCTAssertTrue(finishPartBtn.waitForExistence(timeout: networkTimeout))
        finishPartBtn.tap()

        let finishConfirm = app.buttons["player.finishPart.confirmButton"].firstMatch
        XCTAssertTrue(finishConfirm.waitForExistence(timeout: networkTimeout))
        finishConfirm.tap()

        let part1Set = Set(part1Items)
        let part2Items = waitForNextPartItems(previousItemIds: part1Set, in: app)
        XCTAssertFalse(part2Items.isEmpty, "Expected Part 2 items to be non-empty")
        audioPlayedCount += answerAllItemsInCurrentPart(
            itemIds: part2Items,
            answeredTypes: &answeredTypes,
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
        XCTAssertGreaterThanOrEqual(audioPlayedCount, 1, "Expected at least 1 audio attachment played")

        let submitBtn = app.buttons["player.topBar.actionButton"].firstMatch
        XCTAssertTrue(submitBtn.waitForExistence(timeout: networkTimeout))
        submitBtn.tap()

        let submitConfirm = app.buttons["player.submit.confirmButton"].firstMatch
        XCTAssertTrue(submitConfirm.waitForExistence(timeout: networkTimeout))
        submitConfirm.tap()

        verifyResultReviewAndHistory(in: app)

        editProfileAndVerifyPersistence(editedFullName: editedFullName, in: app)

        selfDeleteAndVerifyReloginRejected(username: username, password: password, in: app)

        try verifyAdminPreservationAfterSelfDelete(username: username, orderCode: orderCode)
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

        waitForAuthenticatedHome(in: app)
    }

    private func browsePurchaseAndFulfillExam(in app: XCUIApplication) throws -> String {
        let searchField = app.textFields["catalog.searchField"].firstMatch
        XCTAssertTrue(searchField.waitForExistence(timeout: networkTimeout))
        searchField.tap()
        searchField.typeText(examCode)

        let cardTitle = app.descendants(matching: .any).matching(identifier: "catalog.card.title.\(examCode)").firstMatch
        let card = app.descendants(matching: .any).matching(identifier: "catalog.card.\(examCode)").firstMatch
        XCTAssertTrue(
            cardTitle.waitForExistence(timeout: networkTimeout) || card.waitForExistence(timeout: 5),
            "Expected catalog card for \(examCode)"
        )
        if cardTitle.exists {
            scrollUntilHittable(cardTitle, in: app)
            cardTitle.tap()
        } else {
            scrollUntilHittable(card, in: app)
            card.tap()
        }

        let detailScreen = app.descendants(matching: .any).matching(identifier: "productDetail.screen").firstMatch
        XCTAssertTrue(detailScreen.waitForExistence(timeout: networkTimeout))

        let buyButton = app.buttons["catalog.access.buy.\(examCode)"].firstMatch
        XCTAssertTrue(buyButton.waitForExistence(timeout: networkTimeout))
        scrollUntilHittable(buyButton, in: app)
        buyButton.tap()

        let payButton = app.buttons["checkout.payButton"].firstMatch
        for _ in 0..<5 where !payButton.waitForExistence(timeout: 2) {
            app.swipeUp()
        }
        XCTAssertTrue(payButton.waitForExistence(timeout: networkTimeout))
        scrollUntilHittable(payButton, in: app)
        payButton.tap()

        completeLiveMockVnpayInAuthSession(in: app)

        let fulfilledHeading = app.staticTexts["Đã cấp bài thi"].firstMatch
        XCTAssertTrue(
            fulfilledHeading.waitForExistence(timeout: paymentTimeout),
            "Expected PaymentResult to reach fulfilled state (Đã cấp bài thi)"
        )

        let orderCodeElement = app.descendants(matching: .any).matching(identifier: "paymentResult.orderCode").firstMatch
        let rawOrderText = orderCodeElement.exists ? orderCodeElement.label : ""
        let orderCode = firstRegexCapture(#"\b(DH[A-Z0-9]{8,})\b"#, in: rawOrderText)
            ?? extractOrderCodeFromVisibleText(in: app)
        let unwrappedOrderCode = try XCTUnwrap(orderCode, "Expected order code on PaymentResult screen")

        let goMyExams = app.buttons["paymentResult.goMyExamsButton"].firstMatch
        XCTAssertTrue(goMyExams.waitForExistence(timeout: networkTimeout))
        scrollUntilHittable(goMyExams, in: app)
        goMyExams.tap()

        return unwrappedOrderCode
    }

    private func completeLiveMockVnpayInAuthSession(in app: XCUIApplication) {
        let springboard = XCUIApplication(bundleIdentifier: "com.apple.springboard")
        let continueTitles = ["Continue", "Tiếp tục"]
        for title in continueTitles {
            let alertBtn = springboard.alerts.buttons[title].firstMatch
            if alertBtn.waitForExistence(timeout: 5) {
                alertBtn.tap()
                break
            }
        }

        let successLink = app.webViews.links["Thành công"].firstMatch
        let fallbackSuccessLink = app.links["Thành công"].firstMatch
        let deadline = Date().addingTimeInterval(paymentTimeout)
        var tappedSuccess = false
        while Date() < deadline {
            if successLink.exists && successLink.isHittable {
                successLink.tap()
                tappedSuccess = true
                break
            }
            if fallbackSuccessLink.exists && fallbackSuccessLink.isHittable {
                fallbackSuccessLink.tap()
                tappedSuccess = true
                break
            }
            if app.staticTexts["Đã cấp bài thi"].firstMatch.exists {
                return
            }
            RunLoop.current.run(until: Date().addingTimeInterval(0.3))
        }
        XCTAssertTrue(tappedSuccess, "Expected 'Thành công' action link on live /mock-vnpay page")

        let resultReadyDeadline = Date().addingTimeInterval(20)
        while Date() < resultReadyDeadline {
            if app.staticTexts["Đã cấp bài thi"].firstMatch.exists {
                return
            }
            if app.webViews.staticTexts.containing(NSPredicate(format: "label CONTAINS[c] 'Thanh toán thành công' OR label CONTAINS[c] 'Mở trong ứng dụng' OR label CONTAINS[c] 'Đã cấp bài thi'")).firstMatch.exists {
                break
            }
            RunLoop.current.run(until: Date().addingTimeInterval(0.3))
        }

        if !app.staticTexts["Đã cấp bài thi"].firstMatch.exists {
            let dismissTitles = ["Cancel", "Done", "Hủy", "Xong"]
            for title in dismissTitles {
                let navBtn = app.buttons[title].firstMatch
                if navBtn.exists && navBtn.isHittable {
                    navBtn.tap()
                    break
                }
            }
        }
    }

    private func openExamFromMyExamsAndStartAttempt(in app: XCUIApplication) {
        let startButton = app.buttons["myExams.card.action.start.\(examCode)"].firstMatch
        XCTAssertTrue(startButton.waitForExistence(timeout: networkTimeout))
        scrollUntilHittable(startButton, in: app)
        startButton.tap()

        let prepareScreen = app.descendants(matching: .any).matching(identifier: "prepare.screen").firstMatch
        XCTAssertTrue(prepareScreen.waitForExistence(timeout: networkTimeout))

        let prepareStart = app.buttons["prepare.startButton"].firstMatch
        let prepareContinue = app.buttons["prepare.continueButton"].firstMatch
        let deadline = Date().addingTimeInterval(networkTimeout)
        while Date() < deadline {
            if prepareStart.exists {
                scrollUntilHittable(prepareStart, in: app)
                prepareStart.tap()
                break
            }
            if prepareContinue.exists {
                scrollUntilHittable(prepareContinue, in: app)
                prepareContinue.tap()
                break
            }
            app.swipeUp()
        }

        let topBar = app.descendants(matching: .any).matching(identifier: "player.topBar").firstMatch
        XCTAssertTrue(
            topBar.waitForExistence(timeout: attemptStartTimeout),
            "Player topBar must appear after starting attempt"
        )
    }

    private func collectCurrentPartItemIds(in app: XCUIApplication) -> [String] {
        let openedSheet = openQuestionGridIfNarrow(in: app)
        let predicate = NSPredicate(format: "identifier BEGINSWITH 'player.grid.cell.'")
        let cellsQuery = app.buttons.matching(predicate)
        let deadline = Date().addingTimeInterval(networkTimeout)
        while cellsQuery.count == 0 && Date() < deadline {
            RunLoop.current.run(until: Date().addingTimeInterval(0.25))
        }

        var ids: [String] = []
        let count = cellsQuery.count
        for index in 0..<count {
            let id = cellsQuery.element(boundBy: index).identifier
            let itemId = String(id.dropFirst("player.grid.cell.".count))
            if !itemId.isEmpty && !ids.contains(itemId) {
                ids.append(itemId)
            }
        }

        if openedSheet {
            let closeBtn = app.buttons["player.grid.closeButton"].firstMatch
            if closeBtn.exists && closeBtn.isHittable {
                closeBtn.tap()
            }
        }
        return ids
    }

    private func waitForNextPartItems(previousItemIds: Set<String>, in app: XCUIApplication) -> [String] {
        let deadline = Date().addingTimeInterval(networkTimeout)
        while Date() < deadline {
            let ids = collectCurrentPartItemIds(in: app)
            if !ids.isEmpty && Set(ids) != previousItemIds {
                return ids
            }
            RunLoop.current.run(until: Date().addingTimeInterval(0.4))
        }
        return collectCurrentPartItemIds(in: app)
    }

    private func answerAllItemsInCurrentPart(
        itemIds: [String],
        answeredTypes: inout Set<String>,
        in app: XCUIApplication
    ) -> Int {
        var audioPlayed = 0
        for itemId in itemIds {
            navigateToItem(itemId: itemId, in: app)
            let frame = app.descendants(matching: .any).matching(identifier: "question.\(itemId).frame").firstMatch
            XCTAssertTrue(frame.waitForExistence(timeout: networkTimeout), "Expected question frame for \(itemId)")

            let audioButtons = frame.buttons.matching(NSPredicate(format: "identifier BEGINSWITH 'audio.primaryButton.'"))
            for i in 0..<audioButtons.count {
                let btn = audioButtons.element(boundBy: i)
                if btn.exists {
                    scrollUntilHittable(btn, in: app)
                    let assetId = String(btn.identifier.dropFirst("audio.primaryButton.".count))
                    playAndVerifyAudio(assetId: assetId, button: btn, in: app)
                    audioPlayed += 1
                }
            }

            let optionButtons = app.buttons.matching(NSPredicate(format: "identifier BEGINSWITH 'question.\(itemId).option.'"))
            let tfTrueButtons = app.buttons.matching(NSPredicate(format: "identifier BEGINSWITH 'question.\(itemId).tf.' AND identifier ENDSWITH '.true'"))
            let clozeFields = app.textFields.matching(NSPredicate(format: "identifier BEGINSWITH 'question.\(itemId).cloze.'"))
            let shortAnswerField = app.textFields["question.\(itemId).shortAnswerField"].firstMatch
            let matchPickers = app.buttons.matching(NSPredicate(format: "identifier BEGINSWITH 'question.\(itemId).match.' AND identifier ENDSWITH '.picker'"))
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
            } else if matchPickers.count > 0 {
                for i in 0..<matchPickers.count {
                    let picker = matchPickers.element(boundBy: i)
                    scrollUntilHittable(picker, in: app)
                    picker.tap()

                    let sheetOptions = app.buttons.matching(
                        NSPredicate(
                            format: "identifier BEGINSWITH 'question.\(itemId).matchSheet.' AND NOT identifier ENDSWITH '.clear' AND NOT identifier ENDSWITH '.close'"
                        )
                    )
                    XCTAssertTrue(
                        sheetOptions.firstMatch.waitForExistence(timeout: 5),
                        "Expected matching sheet options for \(itemId)"
                    )
                    let target = sheetOptions.element(boundBy: i % sheetOptions.count)
                    scrollUntilHittable(target, in: app)
                    target.tap()
                }
                answeredTypes.insert("MATCHING")
            } else if essayEditor.exists || essayAny.exists {
                let editorTarget = essayEditor.exists ? essayEditor : essayAny
                scrollUntilHittable(editorTarget, in: app)
                editorTarget.tap()
                editorTarget.typeText("Bai lam tu luan kiem thu tu dong tren iOS.")
                dismissAttemptKeyboard(in: app)
                answeredTypes.insert("ESSAY")
            }
        }
        return audioPlayed
    }

    private func playAndVerifyAudio(assetId: String, button: XCUIElement, in app: XCUIApplication) {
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
        let topBar = app.descendants(matching: .any).matching(identifier: "player.topBar").firstMatch
        if topBar.exists && topBar.isHittable {
            topBar.tap()
        }
    }

    private func verifyResultReviewAndHistory(in app: XCUIApplication) {
        let reviewButton = app.buttons["result.actions.reviewButton"].firstMatch
        let deadline = Date().addingTimeInterval(gradingTimeout)
        while Date() < deadline {
            if reviewButton.exists {
                break
            }
            if app.descendants(matching: .any).matching(identifier: "result.loaded.scroll").firstMatch.exists {
                app.swipeUp()
            }
            RunLoop.current.run(until: Date().addingTimeInterval(0.5))
        }
        XCTAssertTrue(reviewButton.exists, "Expected Result screen with Xem lại bài làm button")
        scrollUntilHittable(reviewButton, in: app)
        reviewButton.tap()

        let reviewScreen = app.descendants(matching: .any).matching(identifier: "route.review").firstMatch
        XCTAssertTrue(reviewScreen.waitForExistence(timeout: networkTimeout))
        let reviewScroll = app.descendants(matching: .any).matching(identifier: "review.questions.scroll").firstMatch
        XCTAssertTrue(reviewScroll.waitForExistence(timeout: networkTimeout))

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
            NSPredicate(format: "identifier BEGINSWITH 'history.row.' AND NOT identifier BEGINSWITH 'history.row.title' AND NOT identifier BEGINSWITH 'history.row.score'")
        )
        XCTAssertTrue(
            historyRows.firstMatch.waitForExistence(timeout: networkTimeout),
            "Expected submitted attempt row in History tab"
        )
    }

    private func editProfileAndVerifyPersistence(editedFullName: String, in app: XCUIApplication) {
        openTab(title: "Tài khoản", fallbackId: "shell.dest.account", in: app)
        let profileLoaded = app.descendants(matching: .any).matching(identifier: "account.profile.loaded").firstMatch
        XCTAssertTrue(profileLoaded.waitForExistence(timeout: networkTimeout))

        let openProfileBtn = app.buttons["account.profile.openButton"].firstMatch
        if openProfileBtn.exists && openProfileBtn.isHittable {
            openProfileBtn.tap()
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

        let encodedUsername = username.addingPercentEncoding(withAllowedCharacters: .urlQueryAllowed) ?? username
        let usersJSON = try adminGetJSON(
            base: base,
            pathAndQuery: "/api/v1/admin/users?includeDeleted=true&q=\(encodedUsername)",
            accessToken: accessToken
        )
        let userItems = (usersJSON["items"] as? [[String: Any]]) ?? []
        let userSummary = userItems.first { ($0["username"] as? String)?.caseInsensitiveCompare(username) == .orderedSame }
        let unwrappedSummary = try XCTUnwrap(userSummary, "Admin users list with includeDeleted=true must return deleted student")
        let userId = try XCTUnwrap(unwrappedSummary["id"] as? String)
        XCTAssertNotNil(unwrappedSummary["deletedAt"] as? String, "User summary deletedAt must be non-null")

        let userDetail = try adminGetJSON(
            base: base,
            pathAndQuery: "/api/v1/admin/users/\(userId)",
            accessToken: accessToken
        )
        XCTAssertEqual(userDetail["deleteReason"] as? String, "SELF_DELETED")
        XCTAssertNotNil(userDetail["deletedAt"] as? String, "User detail deletedAt must be non-null")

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

        let encodedUserId = userId.addingPercentEncoding(withAllowedCharacters: .urlQueryAllowed) ?? userId
        let attemptsJSON = try adminGetJSON(
            base: base,
            pathAndQuery: "/api/v1/admin/attempts?user=\(encodedUserId)",
            accessToken: accessToken
        )
        let attempts = (attemptsJSON["items"] as? [[String: Any]]) ?? []
        XCTAssertFalse(attempts.isEmpty, "Admin attempts must preserve student's attempt after self-delete")
    }

    private func obtainAdminAccessToken(base: String) throws -> String {
        guard let url = URL(string: "\(base)/api/v1/auth/login") else {
            throw URLError(.badURL)
        }
        var request = URLRequest(url: url)
        request.httpMethod = "POST"
        request.setValue("application/json", forHTTPHeaderField: "Content-Type")
        request.httpBody = try JSONSerialization.data(withJSONObject: [
            "identifier": adminUsername,
            "password": adminPassword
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
        if let tokenCookie = cookies.first(where: { $0.name == "thi360_at" }), !tokenCookie.value.isEmpty {
            return tokenCookie.value
        }
        throw URLError(.userAuthenticationRequired)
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

    private func waitForAuthenticatedHome(in app: XCUIApplication) {
        let homeHeading = app.staticTexts["catalog.heading"].firstMatch
        let homeTitle = app.staticTexts["Chọn bài thi"].firstMatch
        let bioLater = app.buttons["biometric.enable.laterButton"].firstMatch
        let deadline = Date().addingTimeInterval(networkTimeout)

        while Date() < deadline {
            if homeHeading.exists || homeTitle.exists {
                return
            }
            if bioLater.exists && bioLater.isHittable {
                bioLater.tap()
            }
            RunLoop.current.run(until: Date().addingTimeInterval(0.25))
        }
        XCTAssertTrue(homeHeading.exists || homeTitle.exists, "Expected authenticated Catalog screen")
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

    private func extractOrderCodeFromVisibleText(in app: XCUIApplication) -> String? {
        let texts = app.staticTexts.allElementsBoundByIndex
        for element in texts {
            if let code = firstRegexCapture(#"\b(DH[A-Z0-9]{8,})\b"#, in: element.label) {
                return code
            }
        }
        return nil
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

    private func performSyncRequest(_ request: URLRequest) throws -> (Data, URLResponse) {
        let semaphore = DispatchSemaphore(value: 0)
        var capturedData: Data?
        var capturedResponse: URLResponse?
        var capturedError: Error?

        let task = URLSession.shared.dataTask(with: request) { data, response, error in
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
