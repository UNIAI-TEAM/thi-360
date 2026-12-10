import XCTest
import UIKit
import CryptoKit

@MainActor
final class SupportFlowUITests: XCTestCase {
    private let suite = "vn.unicom.thi360.uitest.support." + UUID().uuidString
    private let timeout: TimeInterval = 20
    override func setUpWithError() throws { continueAfterFailure=false }

    private func app(_ url:URL, reset:Bool, route:String? = nil, large:Bool = false) -> XCUIApplication {
        let app=XCUIApplication()
        app.launchArguments=["-uitest-defaults-suite",suite,"-uitest-keychain-service",suite+".kc",
                             "-uitest-api-base-url",url.absoluteString,"-uitest-destination","account"]
        // App preferences take precedence over the system appearance and test language.
        for (key, argument, choices) in [("HT_UI_LOCALE", "-uitest-locale", ["vi", "en"]),
                                         ("HT_UI_THEME", "-uitest-theme", ["light", "dark"])] {
            let env = ProcessInfo.processInfo.environment
            if let value = env[key] ?? env["TEST_RUNNER_" + key] {
                XCTAssertTrue(choices.contains(value), "Invalid fixture setting: " + key)
                app.launchArguments += [argument, value]
            }
        }
        if reset { app.launchArguments += ["-uitest-reset-preferences","-uitest-reset-session"] }
        if let route { app.launchArguments += ["-uitest-route",route] }
        if large { app.launchArguments += ["-UIPreferredContentSizeCategoryName","UICTContentSizeCategoryAccessibilityXXXL"] }
        app.launch()
        return app
    }
    private func node(_ id:String,_ app:XCUIApplication)->XCUIElement {
        app.descendants(matching:.any).matching(identifier:id).firstMatch
    }
    private func tap(_ item:XCUIElement,_ app:XCUIApplication) {
        for _ in 0..<8 {
            if item.exists && item.isHittable { item.tap(); return }
            app.swipeUp()
        }
        XCTFail("Control not reachable")
    }
    private func login(_ actor:String,_ app:XCUIApplication) throws {
        let user=app.textFields["login.identifierField"], secret=app.secureTextFields["login.passwordField"]
        XCTAssertTrue(user.waitForExistence(timeout:timeout))
        user.tap(); user.typeText(try SupportTestInput.value("HT_"+actor+"_USER"))
        // Use the login form's Next and Go actions. At AX XXXL the keyboard can
        // cover the password field while the identifier is still focused.
        user.typeText("\n")
        XCTAssertTrue(secret.waitForExistence(timeout: timeout))
        secret.typeText(try SupportTestInput.value("HT_"+actor+"_PASSWORD"))
        secret.typeText("\n")
        let prompt=app.buttons["biometric.enable.laterButton"]
        if prompt.waitForExistence(timeout:3) { prompt.tap() }
    }
    private func account(_ app:XCUIApplication) {
        let dest=app.buttons["shell.dest.account"]
        if dest.waitForExistence(timeout:2) { dest.tap() }
        else {
            let tab=app.tabBars.buttons.matching(NSPredicate(format:"label IN %@",["Tài khoản","Account"])).firstMatch
            if tab.waitForExistence(timeout: 2) { tab.tap(); return }
            let rail = app.buttons.matching(NSPredicate(format: "label IN %@", ["Tài khoản", "Account"])).firstMatch
            XCTAssertTrue(rail.waitForExistence(timeout: timeout) && rail.isHittable)
            rail.tap()
        }
    }
    private func inbox(_ app:XCUIApplication, username:String? = nil) {
        account(app)
        if let username {
            let accountName=app.staticTexts["account.profile.username"].firstMatch
            XCTAssertTrue(accountName.waitForExistence(timeout:timeout)); XCTAssertEqual(accountName.label,username)
        }
        tap(app.buttons["account.support"],app)
        XCTAssertTrue(app.buttons["support.new"].waitForExistence(timeout:timeout))
    }
    private func back(_ app: XCUIApplication, from list: SupportConversationList? = nil) {
        for attempt in 0...6 {
            if let bar = app.navigationBars.allElementsBoundByIndex.last,
               bar.buttons.firstMatch.isHittable {
                bar.buttons.firstMatch.tap()
                return
            }
            guard let list, attempt < 6 else { break }
            list.drag(towardEnd: false)
        }
        XCTFail("Missing Back")
    }

    func testCrossDeviceReceipt() async throws {
        let writer=try SupportTestLearner()
        let writerID = try await writer.login("A")
        let receipt=try await writer.seed()
        try await compare(receipt, expectedOwner:writerID)
    }
    func testReadsWebReceipt() async throws {
        try await compare(SupportTestLearner.Receipt.fromWeb(), expectedOwner:SupportTestInput.uuid("HT_OWNER_ID"),
                          expectedOther:SupportTestInput.uuid("HT_SECOND_OWNER_ID"))
    }
    private func compare(_ receipt:SupportTestLearner.Receipt, expectedOwner:String, expectedOther:String? = nil) async throws {
        let a=try SupportTestLearner(), b=try SupportTestLearner()
        let owner=try await a.login("A"), other=try await b.login("B")
        XCTAssertEqual(owner,expectedOwner)
        if let expectedOther { XCTAssertEqual(other,expectedOther) }
        XCTAssertNotEqual(owner,other)
        let verified=try await a.verify(receipt)
        let types=verified.files
        try await b.verifyDenied(receipt)
        let url=try SupportTestInput.url("THI360_SMOKE_API_URL")
        let phone=app(url,reset:true)
        try login("A",phone); inbox(phone,username:try SupportTestInput.value("HT_A_USER"))
        let row=phone.buttons["support.ticket."+receipt.ticket]
        XCTAssertTrue(row.waitForExistence(timeout:timeout))
        XCTAssertEqual(phone.buttons.matching(identifier:"support.ticket."+receipt.ticket).count,1)
        XCTAssertFalse(phone.staticTexts[receipt.ticket].exists, "Raw ticket UUID must not appear in inbox")
        tap(row,phone)
        let code=phone.staticTexts["support.detail.code"]
        XCTAssertTrue(code.waitForExistence(timeout:timeout)); XCTAssertEqual(code.label,verified.code)
        XCTAssertFalse(phone.staticTexts[receipt.ticket].exists, "Raw ticket UUID must not appear in detail")
        XCTAssertFalse(phone.staticTexts[receipt.key].exists, "Raw requestKey UUID must not appear in detail")
        let list = try SupportConversationList(in: phone)
        let msg = try list.reveal(.staticText, id: "support.message." + receipt.message)
        XCTAssertEqual(msg.label, "Reply " + receipt.run)
        for (file,ext) in types.sorted(by:{$0.key<$1.key}) {
            try list.reveal(.button, id: "support.file." + file).tap()
            let digest=SHA256.hash(data:try SupportTestInput.sample(ext)).map{String(format:"%02x",$0)}.joined()
            XCTAssertTrue(node("support.preview."+digest,phone).waitForExistence(timeout:timeout),"Wrong native bytes")
            tap(phone.buttons["support.preview.close"],phone)
        }
        back(phone, from: list); back(phone)
        tap(phone.buttons["account.logoutButton"],phone)
        AccountLogoutAlert.confirm(in: phone, timeout: timeout)
        try login("B",phone); inbox(phone,username:try SupportTestInput.value("HT_B_USER"))
        XCTAssertTrue(node("support.empty",phone).waitForExistence(timeout:timeout))
        XCTAssertFalse(phone.buttons["support.ticket."+receipt.ticket].exists)
        phone.terminate()
        let link=app(url,reset:false,route:"account/support/"+receipt.ticket)
        XCTAssertTrue(node("support.detail.unavailable",link).waitForExistence(timeout:timeout))
        XCTAssertFalse(link.staticTexts["support.detail.code"].exists)
        XCTAssertFalse(link.staticTexts["support.message."+receipt.message].exists)
        for file in receipt.files { XCTAssertFalse(link.buttons["support.file."+file].exists) }
    }

    // Separate W5 lease: the sender posts from an independent learner session. Never use the shared QA receipt.
    func testReceivesNewPublicMessageAfterRefresh() async throws {
        let peer = try SupportTestLearner()
        let owner = try await peer.login("A")
        let seeded = try await peer.seed()
        let phone = app(try SupportTestInput.url("THI360_SMOKE_API_URL"), reset: true)
        try login("A", phone)
        inbox(phone, username: try SupportTestInput.value("HT_A_USER"))
        tap(phone.buttons["support.ticket." + seeded.ticket], phone)
        XCTAssertTrue(phone.staticTexts["support.detail.code"].waitForExistence(timeout: timeout))
        XCTAssertTrue(phone.staticTexts["support.message." + seeded.message].waitForExistence(timeout: timeout))
        // The host enables the actual service only after login and initial history, on this simulator.
        let run = try SupportTestInput.uuid("HT_SPEECH_RUN")
        let ready = URL.cachesDirectory.appendingPathComponent("speech-ready-" + run)
        try Data().write(to: ready, options: .withoutOverwriting)
        defer { try? FileManager.default.removeItem(at: ready) }
        for _ in 0..<80 where !UIAccessibility.isVoiceOverRunning {
            try await Task.sleep(for: .milliseconds(500))
        }
        XCTAssertTrue(UIAccessibility.isVoiceOverRunning, "Requires actual VoiceOver")
        let key = UUID().uuidString.lowercased(), body = "Public update " + key
        let ack = try await peer.object("POST", SupportTestLearner.root + "/tickets/" + seeded.ticket + "/messages",
                                        ["messageKey": key, "text": body, "fileIds": [String]()])
        XCTAssertEqual(ack["result"] as? String, "RECORDED")
        XCTAssertEqual(ack["ticketId"] as? String, seeded.ticket)
        XCTAssertEqual(ack["messageKey"] as? String, key)
        let message = try XCTUnwrap(ack["messageId"] as? String)
        let rendered = phone.staticTexts["support.message." + message]
        XCTAssertFalse(rendered.exists)
        let refresh = phone.buttons["support.detail.refresh"]
        XCTAssertTrue(refresh.waitForExistence(timeout: timeout) && refresh.isHittable)
        refresh.tap()
        if !rendered.waitForExistence(timeout: 2) {
            refresh.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.5)).doubleTap()
        }
        XCTAssertTrue(rendered.waitForExistence(timeout: timeout)); XCTAssertEqual(rendered.label, body)
        try await Task.sleep(for: .seconds(8))
        refresh.tap()
        refresh.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.5)).doubleTap()
        XCTAssertEqual(phone.staticTexts.matching(identifier: "support.message." + message).count, 1)
        // The host separately requires exactly one successful system speech completion.
        try await Task.sleep(for: .seconds(8))
        let proof = ["run":run, "ticketID":seeded.ticket, "messageID":message, "messageKey":key, "ownerID":owner]
        try JSONEncoder().encode(proof).write(to: URL.cachesDirectory.appendingPathComponent("speech-result-" + run),
                                               options: .withoutOverwriting)
    }

    func testChannelAndPicker() throws {
        let closedURL=try SupportTestInput.url("HT_CLOSED_API_URL")
        let closed=app(closedURL,reset:true)
        try login("A",closed)
        let account = closed.buttons["account.support"]
        let later = closed.buttons["biometric.enable.laterButton"]
        let ready = NSPredicate { _, _ in account.exists || (later.exists && later.isHittable) }
        let reached = XCTNSPredicateExpectation(predicate: ready, object: nil)
        guard XCTWaiter.wait(for: [reached], timeout: timeout) == .completed else {
            return XCTFail("Closed-fixture sign-in never reached the authenticated Account screen or biometric prompt")
        }
        if later.exists && later.isHittable { later.tap() }
        guard account.waitForExistence(timeout: timeout) else {
            return XCTFail("Closed-fixture sign-in never reached the authenticated Account screen")
        }
        closed.terminate()
        let direct=app(closedURL,reset:false,route:"account/support/new")
        XCTAssertTrue(node("support.contact",direct).waitForExistence(timeout:timeout))
        XCTAssertFalse(direct.buttons["support.editor.attach"].exists); XCTAssertFalse(direct.buttons["support.editor.send"].exists)
        direct.terminate()
        let opened=app(try SupportTestInput.url("THI360_SMOKE_API_URL"),reset:true)
        try login("A",opened); inbox(opened); tap(opened.buttons["support.new"],opened)
        let attach=opened.buttons["support.editor.attach"]
        XCTAssertTrue(attach.waitForExistence(timeout:timeout)); tap(attach,opened)
        // Stage this one disposable document in the simulator's Files picker before the run.
        let label = try SupportTestInput.value("HT_PICKER_LABEL")
        try SupportFixturePicker.select(in: opened, expected: label, timeout: timeout)
        let remove=opened.buttons["support.attachment.remove"]
        XCTAssertTrue(remove.waitForExistence(timeout:timeout)); XCTAssertEqual(opened.buttons.matching(identifier:"support.attachment.remove").count,1)
        // The pending row is visible before the upload releases the editor.
        guard remove.wait(for: \.isEnabled, toEqual: true, timeout: timeout) else {
            return XCTFail("Remove file stayed disabled after picking the PDF")
        }
        tap(remove,opened)
        let absent=XCTNSPredicateExpectation(predicate:NSPredicate(format:"exists == false"),object:remove)
        XCTAssertEqual(XCTWaiter.wait(for:[absent],timeout:timeout),.completed)
        let editor=opened.textViews["support.editor.text"]
        let text = "Picker " + UUID().uuidString
        tap(editor, opened); editor.typeText(text)
        // Leaving immediately keeps the draft without showing any confirmation alert.
        backToSupportOrigin(opened)
        XCTAssertFalse(opened.alerts.firstMatch.exists)
        XCTAssertTrue(opened.buttons["support.new"].waitForExistence(timeout: timeout))
        tap(opened.buttons["support.new"], opened)
        XCTAssertTrue(editor.waitForExistence(timeout: timeout))
        XCTAssertEqual(editor.value as? String, text)
        // Discard draft opens confirmation alert; Keep editing preserves text, Discard clears it.
        let discard = opened.buttons["support.editor.discard"]
        tap(discard, opened)
        let alert = opened.alerts.firstMatch
        XCTAssertTrue(alert.waitForExistence(timeout: timeout))
        let keepButton = alert.buttons.matching(NSPredicate(format: "label IN %@", ["Tiếp tục soạn", "Keep editing"])).firstMatch
        XCTAssertTrue(keepButton.waitForExistence(timeout: timeout))
        keepButton.tap()
        XCTAssertTrue(alert.waitForNonExistence(timeout: timeout))
        XCTAssertEqual(editor.value as? String, text)
        tap(discard, opened)
        XCTAssertTrue(alert.waitForExistence(timeout: timeout))
        let confirmDiscard = alert.buttons.matching(NSPredicate(format: "label IN %@", ["Bỏ nội dung", "Discard"])).firstMatch
        XCTAssertTrue(confirmDiscard.waitForExistence(timeout: timeout))
        confirmDiscard.tap()
        XCTAssertTrue(alert.waitForNonExistence(timeout: timeout))
        XCTAssertTrue(discard.waitForNonExistence(timeout: timeout))
        tap(editor, opened); editor.typeText(text)
        try SupportEditorSubmit.send(text, in: opened)
        let detailCode = opened.staticTexts["support.detail.code"]
        XCTAssertTrue(detailCode.waitForExistence(timeout:timeout))
        XCTAssertTrue(detailCode.label.hasPrefix("HT"))
    }

    private func backToSupportOrigin(_ app: XCUIApplication) {
        // On the Duo cover the navigation title and its system Back button live in different bars.
        let supportBar = app.navigationBars.matching(NSPredicate(format: "identifier IN %@", ["Support", "Hỗ trợ", "Support requests", "Yêu cầu hỗ trợ"]))
        let rail = app.toolbars.matching(identifier: "Toolbar").buttons.matching(identifier: "BackButton")
        if supportBar.count == 1, rail.count > 0 {
            let picker = app.otherElements.matching(NSPredicate(format: "identifier BEGINSWITH %@", "DOC.browsingRoot Source: "))
            guard !picker.firstMatch.exists, !app.alerts.firstMatch.exists,
                  app.buttons["support.new"].exists || app.textViews["support.editor.text"].exists else {
                return XCTFail("Back requires the active support screen")
            }
            let keyboard = app.keyboards.firstMatch
            let candidates = rail.allElementsBoundByAccessibilityElement.filter {
                $0.isEnabled && $0.isHittable && (!keyboard.exists || !keyboard.frame.contains(CGPoint(x: $0.frame.midX, y: $0.frame.midY)))
            }
            guard candidates.count == 1 else { return XCTFail("Expected one reachable support Back button") }
            candidates[0].tap()
            return
        }
        back(app)
    }

    func testAccessibleReturnToOrigin() throws {
        let url=try SupportTestInput.url("THI360_SMOKE_API_URL")
        let fresh=app(url,reset:true,large:true)
        try login("A",fresh); inbox(fresh); backToSupportOrigin(fresh)
        XCTAssertTrue(fresh.buttons["account.support"].exists); fresh.terminate()
        let order=try SupportTestInput.value("HT_ORDER_CODE"), attempt=try SupportTestInput.uuid("HT_ATTEMPT_ID")
        for (route,entry) in [("order/"+order,"order.support"),("history","history.support."+attempt)] {
            let phone=app(url,reset:false,route:route,large:true)
            tap(phone.buttons[entry],phone)
            let editor=phone.textViews["support.editor.text"]
            XCTAssertTrue(editor.waitForExistence(timeout:timeout)); tap(editor,phone)
            XCTAssertTrue(phone.keyboards.firstMatch.waitForExistence(timeout:5))
            let keyboard = XCTAttachment(screenshot: phone.screenshot())
            keyboard.name = entry + "-keyboard"; keyboard.lifetime = .keepAlways; add(keyboard)
            let send = phone.buttons["support.editor.send"]
            XCTAssertGreaterThanOrEqual(send.frame.width, 44)
            XCTAssertGreaterThanOrEqual(send.frame.height, 44)
            try SupportEditorSubmit.send("", in: phone)
            let error = phone.staticTexts["support.editor.error"]
            let keyboardFrame = phone.keyboards.firstMatch
            XCTAssertTrue(error.waitForExistence(timeout: timeout))
            let checkDuoPixels = SupportDuoValidationPixels.isReferenceProfile(phone)
            let visible = NSPredicate { _, _ in
                guard keyboardFrame.exists, !error.frame.isEmpty else { return false }
                if checkDuoPixels {
                    return SupportDuoValidationPixels.visible(error, above: keyboardFrame, in: phone)
                }
                let top = phone.navigationBars.allElementsBoundByIndex
                    .map(\.frame).filter { $0.intersects(CGRect(x: error.frame.minX, y: 0,
                        width: error.frame.width, height: phone.frame.height)) }.map(\.maxY).max() ?? phone.frame.minY
                return error.frame.minY >= top - 1 && error.frame.maxY <= keyboardFrame.frame.minY + 1
            }
            XCTAssertEqual(XCTWaiter.wait(for: [XCTNSPredicateExpectation(predicate: visible, object: nil)], timeout: 5),
                           .completed, "The entire validation message must be visible above the keyboard")
            let image=XCTAttachment(screenshot:phone.screenshot()); image.name=entry+"-error"; image.lifetime = .keepAlways; add(image)
            backToSupportOrigin(phone); XCTAssertTrue(phone.buttons[entry].waitForExistence(timeout:timeout)); phone.terminate()
        }
    }
}
