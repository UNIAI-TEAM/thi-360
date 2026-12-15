import Foundation
import HTTPTypes
import OpenAPIRuntime
import OpenAPIURLSession
import UIKit
import XCTest
@testable import Thi360

@MainActor
final class AvatarEditorModelTests: XCTestCase {
    func testPositionMathPortraitOverflowPanNudgeClampAndRounding() {
        let geom = AvatarCoverGeometry(
            imageSize: CGSize(width: 200, height: 400),
            frameSize: CGSize(width: 300, height: 300)
        )
        XCTAssertEqual(geom.scaledSize.width, 300, accuracy: 0.001)
        XCTAssertEqual(geom.scaledSize.height, 600, accuracy: 0.001)
        XCTAssertFalse(geom.canPanX)
        XCTAssertTrue(geom.canPanY)
        XCTAssertEqual(geom.overflowX, 0, accuracy: 0.001)
        XCTAssertEqual(geom.overflowY, 300, accuracy: 0.001)
        XCTAssertEqual(geom.availableNudgeDirections, [.up, .down])

        let atTop = geom.focusByPanning(from: .center, delta: CGSize(width: 120, height: 150))
        XCTAssertEqual(atTop.x, 0.5, accuracy: 0.0001)
        XCTAssertEqual(atTop.y, 0.0, accuracy: 0.0001)
        XCTAssertEqual(geom.centerOffset(for: atTop).height, 150, accuracy: 0.001)

        let clampedBottom = geom.focusByPanning(from: .center, delta: CGSize(width: -90, height: -500))
        XCTAssertEqual(clampedBottom.x, 0.5, accuracy: 0.0001)
        XCTAssertEqual(clampedBottom.y, 1.0, accuracy: 0.0001)
        XCTAssertEqual(geom.centerOffset(for: clampedBottom).height, -150, accuracy: 0.001)

        let nudgedUp = geom.focusByNudging(from: .center, direction: .up, step: 0.1)
        XCTAssertEqual(nudgedUp.y, 0.6, accuracy: 0.0001)
        let nudgedDown = geom.focusByNudging(from: .center, direction: .down, step: 0.1)
        XCTAssertEqual(nudgedDown.y, 0.4, accuracy: 0.0001)
        let ignoredLeft = geom.focusByNudging(from: .center, direction: .left, step: 0.1)
        XCTAssertEqual(ignoredLeft, .center)

        let rounded = AvatarFocusPoint(x: 0.12349, y: 0.98761).roundedTo3Decimals()
        XCTAssertEqual(rounded.x, 0.123, accuracy: 0.00001)
        XCTAssertEqual(rounded.y, 0.988, accuracy: 0.00001)
        XCTAssertEqual(AvatarFocusPoint(x: .nan, y: 2.5), AvatarFocusPoint(x: 0.5, y: 1.0))
    }

    func testPositionMathLandscapeAndSquareFit() {
        let landscape = AvatarCoverGeometry(
            imageSize: CGSize(width: 600, height: 300),
            frameSize: CGSize(width: 300, height: 300)
        )
        XCTAssertTrue(landscape.canPanX)
        XCTAssertFalse(landscape.canPanY)
        XCTAssertEqual(landscape.availableNudgeDirections, [.left, .right])
        XCTAssertEqual(landscape.focusByNudging(from: .center, direction: .right, step: 0.1).x, 0.4, accuracy: 0.0001)
        XCTAssertEqual(landscape.focusByNudging(from: .center, direction: .left, step: 0.1).x, 0.6, accuracy: 0.0001)

        let square = AvatarCoverGeometry(
            imageSize: CGSize(width: 300, height: 300),
            frameSize: CGSize(width: 300, height: 300)
        )
        XCTAssertFalse(square.canPan)
        XCTAssertTrue(square.availableNudgeDirections.isEmpty)
        XCTAssertEqual(square.focusByPanning(from: AvatarFocusPoint(x: 0.2, y: 0.8), delta: CGSize(width: 50, height: 50)), AvatarFocusPoint(x: 0.2, y: 0.8))

        let subPixelOverflow = AvatarCoverGeometry(
            imageSize: CGSize(width: 300, height: 300.5),
            frameSize: CGSize(width: 300, height: 300)
        )
        XCTAssertFalse(subPixelOverflow.canPan)
    }

    func testOpenEditorLoadsSourceWithBearerPrepopulatesFocusPanCenterCancelDoesNotWrite() async throws {
        let profileData = try ContractFixtureLoader.loadApiFixture("me-profile-200-with-avatar-source.json")
        let sourcePNG = try ProfileFixtureHelper.makeSamplePNG(width: 200, height: 400)
        let probe = AvatarEditorURLProtocolHarness()
        defer { probe.reset() }
        probe.setHandler { request in
            let path = request.url?.path ?? ""
            let method = request.httpMethod ?? "GET"
            if method == "GET", path == "/api/v1/me/profile" {
                return (200, ["Content-Type": "application/json"], profileData)
            }
            if method == "GET", path == "/api/v1/me/avatar/source/00000000-0000-7000-8000-000000000002" {
                return (200, ["Content-Type": "image/png"], sourcePNG)
            }
            return (404, ["Content-Type": "application/json"], Data("{}".utf8))
        }

        let (accountVM, profileVM) = probe.makeViewModels()
        await accountVM.loadProfile()
        XCTAssertEqual(profileVM.profile?.avatarSourceUrl, "/api/v1/me/avatar/source/00000000-0000-7000-8000-000000000002")
        XCTAssertEqual(profileVM.profile?.avatarFocus, AvatarFocusPoint(x: 0.25, y: 0.75))

        await profileVM.beginAdjustAvatar(locale: .vi)
        let editor = try XCTUnwrap(profileVM.activeAvatarEditor)
        XCTAssertEqual(editor.focus, AvatarFocusPoint(x: 0.25, y: 0.75))

        let sourceReq = try XCTUnwrap(probe.requests(method: "GET", path: "/api/v1/me/avatar/source/00000000-0000-7000-8000-000000000002").first)
        XCTAssertEqual(sourceReq.header("Authorization"), "Bearer access-token-1")

        editor.pan(from: editor.focus, delta: CGSize(width: 0, height: 75), in: CGSize(width: 300, height: 300))
        XCTAssertEqual(editor.focus.y, 0.5, accuracy: 0.001)
        editor.resetToCenter()
        XCTAssertEqual(editor.focus, .center)

        editor.cancel()
        XCTAssertNil(profileVM.activeAvatarEditor)
        XCTAssertEqual(probe.requestCount(method: "PUT", path: "/api/v1/me/avatar/focus"), 0)
    }

    func testOpenEditorSourceLoadFailureStaysOnProfileWithRetryThenOpens() async throws {
        let profileData = try ContractFixtureLoader.loadApiFixture("me-profile-200-with-avatar-source.json")
        let sourcePNG = try ProfileFixtureHelper.makeSamplePNG(width: 200, height: 400)
        let shouldFail = LockedFlag(true)

        let probe = AvatarEditorURLProtocolHarness()
        defer { probe.reset() }
        probe.setHandler { request in
            let path = request.url?.path ?? ""
            if path == "/api/v1/me/profile" {
                return (200, ["Content-Type": "application/json"], profileData)
            }
            if path == "/api/v1/me/avatar/source/00000000-0000-7000-8000-000000000002" {
                if shouldFail.value {
                    throw URLError(.notConnectedToInternet)
                }
                return (200, ["Content-Type": "image/png"], sourcePNG)
            }
            return (404, ["Content-Type": "application/json"], Data("{}".utf8))
        }

        let (accountVM, profileVM) = probe.makeViewModels()
        await accountVM.loadProfile()

        await profileVM.beginAdjustAvatar(locale: .vi)
        XCTAssertNil(profileVM.activeAvatarEditor)
        XCTAssertEqual(
            profileVM.avatarNotice,
            AvatarNotice(
                messageKey: "account.profile.avatar.editor.loadFailed",
                style: .error,
                action: .retryOpenEditor
            )
        )
        XCTAssertEqual(
            ProfileStrings.text("account.profile.avatar.editor.loadFailed", locale: .vi),
            "Chưa tải được ảnh để chỉnh."
        )

        shouldFail.set(false)
        await profileVM.handleAvatarNoticeAction(.retryOpenEditor, locale: .vi)
        XCTAssertNotNil(profileVM.activeAvatarEditor)
        XCTAssertNil(profileVM.avatarNotice)
    }

    func testOpenEditorSource404ReconcilesAllThreeBranchesWithoutOpeningEditor() async throws {
        let initialData = try ContractFixtureLoader.loadApiFixture("me-profile-200-with-avatar-source.json")
        let notFoundData = try ContractFixtureLoader.loadApiFixture("me-avatar-source-404.json")

        let replacedProfileData = try ProfileFixtureHelper.mutateJSON("me-profile-200-with-avatar-source.json") { dict in
            dict["avatarAssetId"] = "00000000-0000-7000-8000-000000000051"
            dict["avatarUrl"] = "/api/v1/avatars/00000000-0000-7000-8000-000000000051"
            dict["avatarSourceUrl"] = "/api/v1/me/avatar/source/00000000-0000-7000-8000-000000000052"
        }
        let noSourceProfileData = try ContractFixtureLoader.loadApiFixture("me-avatar-put-200.json")
        let noAvatarProfileData = try ContractFixtureLoader.loadApiFixture("me-profile-200.json")

        let branches: [(Data, Bool, String?)] = [
            (replacedProfileData, true, "account.profile.avatar.editor.changedElsewhere"),
            (noSourceProfileData, false, "account.profile.avatar.editor.sourceMissing"),
            (noAvatarProfileData, false, nil)
        ]

        for (reloadedData, expectedCanAdjust, expectedNoticeKey) in branches {
            let getCount = LockedCounter()
            let probe = AvatarEditorURLProtocolHarness()
            defer { probe.reset() }
            probe.setHandler { request in
                let path = request.url?.path ?? ""
                if path == "/api/v1/me/profile" {
                    let count = getCount.incrementAndGet()
                    return (200, ["Content-Type": "application/json"], count == 1 ? initialData : reloadedData)
                }
                if path.hasPrefix("/api/v1/me/avatar/source/") {
                    return (404, ["Content-Type": "application/json"], notFoundData)
                }
                return (404, ["Content-Type": "application/json"], Data("{}".utf8))
            }

            let (accountVM, profileVM) = probe.makeViewModels()
            await accountVM.loadProfile()
            await profileVM.beginAdjustAvatar(locale: .vi)

            XCTAssertNil(profileVM.activeAvatarEditor)
            XCTAssertEqual(profileVM.profile?.canAdjustAvatar, expectedCanAdjust)
            XCTAssertEqual(profileVM.avatarNotice?.messageKey, expectedNoticeKey)
        }
    }

    func testLegacyServerMissingAvatarSourceFieldDecodesSafelyWithoutAdjustButton() async throws {
        let legacyData = try ProfileFixtureHelper.mutateJSON("me-avatar-put-200.json") { dict in
            dict.removeValue(forKey: "avatarSourceUrl")
            dict.removeValue(forKey: "avatarFocus")
        }
        let probe = AvatarEditorURLProtocolHarness()
        defer { probe.reset() }
        probe.setHandler { request in
            if request.url?.path == "/api/v1/me/profile" {
                return (200, ["Content-Type": "application/json"], legacyData)
            }
            return (404, ["Content-Type": "application/json"], Data("{}".utf8))
        }

        let (accountVM, profileVM) = probe.makeViewModels()
        await accountVM.loadProfile()

        let profile = try XCTUnwrap(profileVM.profile)
        XCTAssertTrue(profile.hasAvatar)
        XCTAssertNil(profile.avatarSourceUrl)
        XCTAssertNil(profile.avatarFocus)
        XCTAssertFalse(profile.canAdjustAvatar)
        XCTAssertEqual(profile.effectiveAvatarFocus, .center)
    }

    func testSaveLocksControlsDeduplicatesDoubleTapAndUpdatesAssetIdAcrossConsecutiveSaves() async throws {
        let initialData = try ContractFixtureLoader.loadApiFixture("me-profile-200-with-avatar-source.json")
        let savedFirst = try ProfileFixtureHelper.mutateJSON("me-avatar-focus-200.json") { dict in
            dict["avatarAssetId"] = "00000000-0000-7000-8000-000000000011"
            dict["avatarUrl"] = "/api/v1/avatars/00000000-0000-7000-8000-000000000011"
            dict["avatarSourceUrl"] = "/api/v1/me/avatar/source/00000000-0000-7000-8000-000000000002"
            dict["avatarFocus"] = ["x": 0.333, "y": 0.667]
        }
        let savedSecond = try ProfileFixtureHelper.mutateJSON("me-avatar-focus-200.json") { dict in
            dict["avatarAssetId"] = "00000000-0000-7000-8000-000000000012"
            dict["avatarUrl"] = "/api/v1/avatars/00000000-0000-7000-8000-000000000012"
            dict["avatarSourceUrl"] = "/api/v1/me/avatar/source/00000000-0000-7000-8000-000000000002"
            dict["avatarFocus"] = ["x": 0.5, "y": 0.2]
        }
        let sourcePNG = try ProfileFixtureHelper.makeSamplePNG(width: 200, height: 400)
        let gate = TestAsyncGate()
        let putCount = LockedCounter()

        let stack = AccountTestFactory.makeContractStack(
            initialTokens: AccountTestFactory.sampleTokens()
        ) { transport in
            transport.registerJSON(method: .get, path: "/api/v1/me/profile", statusCode: 200, data: initialData)
            transport.register(method: .get, path: "/api/v1/me/avatar/source/00000000-0000-7000-8000-000000000002") { _ in
                (
                    HTTPResponse(status: .ok, headerFields: [.contentType: "image/png"]),
                    HTTPBody(sourcePNG)
                )
            }
            transport.register(method: .put, path: "/api/v1/me/avatar/focus") { _ in
                let count = putCount.incrementAndGet()
                if count == 1 {
                    await gate.enterAndWait()
                    return ContractFakeTransport.jsonResponse(statusCode: 200, data: savedFirst)
                }
                return ContractFakeTransport.jsonResponse(statusCode: 200, data: savedSecond)
            }
        }
        defer { UserDefaults(suiteName: stack.defaultsSuiteName)?.removePersistentDomain(forName: stack.defaultsSuiteName) }

        let accountVM = AccountViewModel(sessionStore: stack.sessionStore, biometricManager: stack.biometricManager)
        await accountVM.loadProfile()
        let profileVM = accountVM.ensureProfileViewModel()
        await profileVM.beginAdjustAvatar(locale: .vi)
        let editor = try XCTUnwrap(profileVM.activeAvatarEditor)
        editor.updateFocus(AvatarFocusPoint(x: 0.3334, y: 0.6666))

        let firstSave = Task { @MainActor in await editor.save() }
        await gate.waitUntilEntered()
        XCTAssertTrue(editor.isSaving)

        editor.cancel()
        editor.resetToCenter()
        editor.pan(from: editor.focus, delta: CGSize(width: 0, height: 100), in: CGSize(width: 300, height: 300))
        XCTAssertNotNil(profileVM.activeAvatarEditor, "Cancel while saving must not dismiss editor")
        XCTAssertEqual(editor.focus, AvatarFocusPoint(x: 0.3334, y: 0.6666))

        let duplicateSave = Task { @MainActor in await editor.save() }
        await gate.release()
        await firstSave.value
        await duplicateSave.value

        let putRequests = stack.transport.requests(method: .put, path: "/api/v1/me/avatar/focus")
        XCTAssertEqual(putRequests.count, 1)
        let firstBody = try XCTUnwrap(putRequests.first?.bodyData)
        let firstJSON = try XCTUnwrap(JSONSerialization.jsonObject(with: firstBody) as? [String: Any])
        XCTAssertEqual(firstJSON["assetId"] as? String, "00000000-0000-7000-8000-000000000003")
        XCTAssertEqual(try XCTUnwrap(firstJSON["x"] as? Double), 0.333, accuracy: 0.0001)
        XCTAssertEqual(try XCTUnwrap(firstJSON["y"] as? Double), 0.667, accuracy: 0.0001)

        XCTAssertNil(profileVM.activeAvatarEditor)
        XCTAssertEqual(profileVM.profile?.avatarAssetId, "00000000-0000-7000-8000-000000000011")
        XCTAssertEqual(profileVM.profile?.avatarSourceUrl, "/api/v1/me/avatar/source/00000000-0000-7000-8000-000000000002")
        XCTAssertEqual(profileVM.profile?.avatarFocus, AvatarFocusPoint(x: 0.333, y: 0.667))

        await profileVM.beginAdjustAvatar(locale: .vi)
        let secondEditor = try XCTUnwrap(profileVM.activeAvatarEditor)
        XCTAssertEqual(secondEditor.assetId, "00000000-0000-7000-8000-000000000011")
        secondEditor.updateFocus(AvatarFocusPoint(x: 0.5, y: 0.2))
        await secondEditor.save()
        XCTAssertEqual(profileVM.profile?.avatarAssetId, "00000000-0000-7000-8000-000000000012")
        XCTAssertEqual(profileVM.profile?.avatarSourceUrl, "/api/v1/me/avatar/source/00000000-0000-7000-8000-000000000002")
    }

    func testSave409ChangedAnd409SourceMissingAnd422Rejected() async throws {
        let initialData = try ContractFixtureLoader.loadApiFixture("me-profile-200-with-avatar-source.json")
        let changed409 = try ContractFixtureLoader.loadApiFixture("me-avatar-focus-409-changed.json")
        let missing409 = try ContractFixtureLoader.loadApiFixture("me-avatar-focus-409-missing.json")
        let invalid422 = try ContractFixtureLoader.loadApiFixture("me-avatar-focus-422.json")
        let reloadedAfterMissing = try ContractFixtureLoader.loadApiFixture("me-avatar-put-200.json")
        let sourcePNG = try ProfileFixtureHelper.makeSamplePNG(width: 200, height: 400)

        let probe = AvatarEditorURLProtocolHarness()
        defer { probe.reset() }
        let mode = LockedValue<String>("422")
        probe.setHandler { request in
            let path = request.url?.path ?? ""
            let method = request.httpMethod ?? "GET"
            if method == "GET", path == "/api/v1/me/profile" {
                let data = (mode.value == "409-missing") ? reloadedAfterMissing : initialData
                return (200, ["Content-Type": "application/json"], data)
            }
            if method == "GET", path.hasPrefix("/api/v1/me/avatar/source/") {
                return (200, ["Content-Type": "image/png"], sourcePNG)
            }
            if method == "PUT", path == "/api/v1/me/avatar/focus" {
                switch mode.value {
                case "422":
                    return (422, ["Content-Type": "application/json"], invalid422)
                case "409-changed":
                    return (409, ["Content-Type": "application/json"], changed409)
                default:
                    return (409, ["Content-Type": "application/json"], missing409)
                }
            }
            return (404, ["Content-Type": "application/json"], Data("{}".utf8))
        }

        let (accountVM, profileVM) = probe.makeViewModels()
        await accountVM.loadProfile()

        await profileVM.beginAdjustAvatar(locale: .vi)
        let editor422 = try XCTUnwrap(profileVM.activeAvatarEditor)
        editor422.updateFocus(AvatarFocusPoint(x: 0.4, y: 0.8))
        await editor422.save()
        XCTAssertEqual(editor422.saveState, .retryableError)
        XCTAssertEqual(editor422.focus, AvatarFocusPoint(x: 0.4, y: 0.8))
        XCTAssertNotNil(profileVM.activeAvatarEditor)

        mode.set("409-changed")
        await editor422.save()
        XCTAssertNil(profileVM.activeAvatarEditor)
        XCTAssertEqual(profileVM.avatarNotice?.messageKey, "account.profile.avatar.editor.avatarChanged")
        XCTAssertEqual(
            ProfileStrings.text("account.profile.avatar.editor.avatarChanged", locale: .vi),
            "Ảnh đại diện vừa được đổi ở nơi khác nên vị trí chưa được lưu. Bạn hãy chỉnh lại trên ảnh hiện tại."
        )

        await profileVM.beginAdjustAvatar(locale: .vi)
        let editorMissing = try XCTUnwrap(profileVM.activeAvatarEditor)
        mode.set("409-missing")
        await editorMissing.save()
        XCTAssertNil(profileVM.activeAvatarEditor)
        XCTAssertEqual(profileVM.profile?.canAdjustAvatar, false)
        XCTAssertEqual(profileVM.avatarNotice?.messageKey, "account.profile.avatar.editor.sourceMissing")
        XCTAssertEqual(
            ProfileStrings.text("account.profile.avatar.editor.sourceMissing", locale: .vi),
            "Không còn ảnh gốc để chỉnh. Bạn hãy tải ảnh lên lại."
        )
    }

    func testNetworkLossReconcilesBeforeReporting() async throws {
        let initialProfile = AccountProfile(
            username: "student.demo",
            fullName: "Nguyễn Minh Anh",
            email: "student.demo@thi360.vn",
            emailVerified: false,
            phone: "0912345678",
            avatarAssetId: "00000000-0000-7000-8000-000000000001",
            avatarUrl: "/api/v1/avatars/00000000-0000-7000-8000-000000000001",
            avatarSourceUrl: "/api/v1/me/avatar/source/00000000-0000-7000-8000-000000000010",
            avatarFocus: AvatarFocusPoint(x: 0.5, y: 0.5)
        )
        let profileAfterOtherDeviceReplaced = try ProfileFixtureHelper.mutateJSON("me-profile-200-with-avatar-source.json") { dict in
            dict["avatarAssetId"] = "00000000-0000-7000-8000-000000000099"
            dict["avatarUrl"] = "/api/v1/avatars/00000000-0000-7000-8000-000000000099"
            dict["avatarSourceUrl"] = "/api/v1/me/avatar/source/00000000-0000-7000-8000-000000000098"
            dict["avatarFocus"] = ["x": 0.25, "y": 0.75]
        }

        let probe = AvatarEditorURLProtocolHarness()
        defer { probe.reset() }
        probe.setHandler { request in
            let path = request.url?.path ?? ""
            let method = request.httpMethod ?? "GET"
            if method == "PUT", path == "/api/v1/me/avatar/focus" {
                throw URLError(.networkConnectionLost)
            }
            if method == "GET", path == "/api/v1/me/profile" {
                return (200, ["Content-Type": "application/json"], profileAfterOtherDeviceReplaced)
            }
            return (404, ["Content-Type": "application/json"], Data("{}".utf8))
        }

        let service = probe.makeProfileService()
        var recordedOutcome: AvatarEditorOutcome?
        let image = try XCTUnwrap(UIImage(data: ProfileFixtureHelper.makeSamplePNG(width: 200, height: 400)))
        let model = AvatarEditorModel(
            profile: initialProfile,
            sourceImage: image,
            sourceUrl: try XCTUnwrap(initialProfile.avatarSourceUrl),
            assetId: try XCTUnwrap(initialProfile.avatarAssetId),
            profileService: service,
            onComplete: { outcome in
                recordedOutcome = outcome
            }
        )
        model.updateFocus(AvatarFocusPoint(x: 0.25, y: 0.75))

        await model.save()

        XCTAssertEqual(
            probe.requestCount(method: "GET", path: "/api/v1/me/profile"),
            1,
            "Network loss on PUT /api/v1/me/avatar/focus must fetch GET /api/v1/me/profile to reconcile before reporting"
        )
        if case .saved = model.saveState {
            XCTFail("Network loss when another device replaced avatarSourceUrl must never report .saved")
        }
        guard case let .changedElsewhere(reloaded) = recordedOutcome else {
            return XCTFail("Expected .changedElsewhere after reconciling different avatarSourceUrl, got \(String(describing: recordedOutcome))")
        }
        XCTAssertEqual(reloaded.avatarSourceUrl, "/api/v1/me/avatar/source/00000000-0000-7000-8000-000000000098")
    }

    func testNetworkLossReconcilesSameSourceSavedPreviousThirdDeletedAndUncertainRetry() async throws {
        let sourceUrl = "/api/v1/me/avatar/source/00000000-0000-7000-8000-000000000010"
        let baseProfile = AccountProfile(
            username: "student.demo",
            fullName: "Nguyễn Minh Anh",
            email: "student.demo@thi360.vn",
            emailVerified: false,
            phone: "0912345678",
            avatarAssetId: "00000000-0000-7000-8000-000000000001",
            avatarUrl: "/api/v1/avatars/00000000-0000-7000-8000-000000000001",
            avatarSourceUrl: sourceUrl,
            avatarFocus: AvatarFocusPoint(x: 0.5, y: 0.5)
        )
        let image = try XCTUnwrap(UIImage(data: ProfileFixtureHelper.makeSamplePNG(width: 200, height: 400)))

        func makeProfileJSON(source: String?, asset: String?, focus: [String: Double]?) throws -> Data {
            try ProfileFixtureHelper.mutateJSON("me-profile-200-with-avatar-source.json") { dict in
                dict["avatarAssetId"] = asset ?? NSNull()
                dict["avatarUrl"] = asset.map { "/api/v1/avatars/\($0)" } ?? NSNull()
                dict["avatarSourceUrl"] = source ?? NSNull()
                dict["avatarFocus"] = focus ?? NSNull()
            }
        }

        do {
            let probe = AvatarEditorURLProtocolHarness()
            defer { probe.reset() }
            let savedData = try makeProfileJSON(source: sourceUrl, asset: "00000000-0000-7000-8000-000000000002", focus: ["x": 0.5, "y": 0.2])
            probe.setHandler { req in
                if req.httpMethod == "PUT" { return (502, [:], Data()) }
                return (200, ["Content-Type": "application/json"], savedData)
            }
            var outcome: AvatarEditorOutcome?
            let model = AvatarEditorModel(profile: baseProfile, sourceImage: image, sourceUrl: sourceUrl, assetId: "00000000-0000-7000-8000-000000000001", profileService: probe.makeProfileService()) { outcome = $0 }
            model.updateFocus(AvatarFocusPoint(x: 0.5, y: 0.2))
            await model.save()
            guard case let .saved(updated) = outcome else {
                return XCTFail("Expected .saved when same source matches submitted focus, got \(String(describing: outcome))")
            }
            XCTAssertEqual(updated.avatarFocus, AvatarFocusPoint(x: 0.5, y: 0.2))
        }

        do {
            let probe = AvatarEditorURLProtocolHarness()
            defer { probe.reset() }
            let unchangedData = try makeProfileJSON(source: sourceUrl, asset: "00000000-0000-7000-8000-000000000001", focus: ["x": 0.5, "y": 0.5])
            probe.setHandler { req in
                if req.httpMethod == "PUT" { throw URLError(.timedOut) }
                return (200, ["Content-Type": "application/json"], unchangedData)
            }
            var outcome: AvatarEditorOutcome?
            let model = AvatarEditorModel(profile: baseProfile, sourceImage: image, sourceUrl: sourceUrl, assetId: "00000000-0000-7000-8000-000000000001", profileService: probe.makeProfileService()) { outcome = $0 }
            model.updateFocus(AvatarFocusPoint(x: 0.5, y: 0.8))
            await model.save()
            XCTAssertNil(outcome)
            XCTAssertEqual(model.saveState, .retryableError)
            XCTAssertEqual(model.focus, AvatarFocusPoint(x: 0.5, y: 0.8))
        }

        do {
            let probe = AvatarEditorURLProtocolHarness()
            defer { probe.reset() }
            let thirdFocusData = try makeProfileJSON(source: sourceUrl, asset: "00000000-0000-7000-8000-000000000005", focus: ["x": 0.5, "y": 0.1])
            probe.setHandler { req in
                if req.httpMethod == "PUT" { throw URLError(.networkConnectionLost) }
                return (200, ["Content-Type": "application/json"], thirdFocusData)
            }
            var outcome: AvatarEditorOutcome?
            let model = AvatarEditorModel(profile: baseProfile, sourceImage: image, sourceUrl: sourceUrl, assetId: "00000000-0000-7000-8000-000000000001", profileService: probe.makeProfileService()) { outcome = $0 }
            model.updateFocus(AvatarFocusPoint(x: 0.5, y: 0.9))
            await model.save()
            XCTAssertEqual(probe.requestCount(method: "PUT", path: "/api/v1/me/avatar/focus"), 1)
            guard case let .changedElsewhere(reloaded) = outcome else {
                return XCTFail("Expected .changedElsewhere for third focus Q, got \(String(describing: outcome))")
            }
            XCTAssertEqual(reloaded.avatarFocus, AvatarFocusPoint(x: 0.5, y: 0.1))
        }

        do {
            let probe = AvatarEditorURLProtocolHarness()
            defer { probe.reset() }
            let removedData = try makeProfileJSON(source: nil, asset: nil, focus: nil)
            probe.setHandler { req in
                if req.httpMethod == "PUT" { throw URLError(.networkConnectionLost) }
                return (200, ["Content-Type": "application/json"], removedData)
            }
            var outcome: AvatarEditorOutcome?
            let model = AvatarEditorModel(profile: baseProfile, sourceImage: image, sourceUrl: sourceUrl, assetId: "00000000-0000-7000-8000-000000000001", profileService: probe.makeProfileService()) { outcome = $0 }
            model.updateFocus(AvatarFocusPoint(x: 0.5, y: 0.9))
            await model.save()
            guard case let .removedElsewhere(reloaded) = outcome else {
                return XCTFail("Expected .removedElsewhere when avatar deleted, got \(String(describing: outcome))")
            }
            XCTAssertFalse(reloaded.hasAvatar)
        }

        do {
            let probe = AvatarEditorURLProtocolHarness()
            defer { probe.reset() }
            let getShouldFail = LockedFlag(true)
            let savedData = try makeProfileJSON(source: sourceUrl, asset: "00000000-0000-7000-8000-000000000009", focus: ["x": 0.5, "y": 0.9])
            probe.setHandler { req in
                if req.httpMethod == "PUT" { throw URLError(.networkConnectionLost) }
                if getShouldFail.value { throw URLError(.notConnectedToInternet) }
                return (200, ["Content-Type": "application/json"], savedData)
            }
            var outcome: AvatarEditorOutcome?
            let model = AvatarEditorModel(profile: baseProfile, sourceImage: image, sourceUrl: sourceUrl, assetId: "00000000-0000-7000-8000-000000000001", profileService: probe.makeProfileService()) { outcome = $0 }
            model.updateFocus(AvatarFocusPoint(x: 0.5, y: 0.9))
            await model.save()
            XCTAssertEqual(model.saveState, .uncertain)
            XCTAssertNil(outcome)

            getShouldFail.set(false)
            await model.retryReconcile()
            XCTAssertEqual(probe.requestCount(method: "PUT", path: "/api/v1/me/avatar/focus"), 1)
            XCTAssertEqual(probe.requestCount(method: "GET", path: "/api/v1/me/profile"), 2)
            guard case .saved = outcome else {
                return XCTFail("Expected .saved after retryReconcile succeeded, got \(String(describing: outcome))")
            }
        }
    }

    func testSourceMissingWithSameAvatarSourceUrlInReloadedProfileShowsNoticeAndHidesAdjustOnOpenAndSave() async throws {
        let profileWithSource = try ContractFixtureLoader.loadApiFixture("me-profile-200-with-avatar-source.json")
        let notFoundData = try ContractFixtureLoader.loadApiFixture("me-avatar-source-404.json")
        let missing409Data = try ContractFixtureLoader.loadApiFixture("me-avatar-focus-409-missing.json")
        let sourcePNG = try ProfileFixtureHelper.makeSamplePNG(width: 200, height: 400)

        do {
            let probe = AvatarEditorURLProtocolHarness()
            defer { probe.reset() }
            probe.setHandler { request in
                let path = request.url?.path ?? ""
                if path == "/api/v1/me/profile" {
                    return (200, ["Content-Type": "application/json"], profileWithSource)
                }
                if path.hasPrefix("/api/v1/me/avatar/source/") {
                    return (404, ["Content-Type": "application/json"], notFoundData)
                }
                return (404, ["Content-Type": "application/json"], Data("{}".utf8))
            }

            let (accountVM, profileVM) = probe.makeViewModels()
            await accountVM.loadProfile()
            let initialProfile = try XCTUnwrap(profileVM.profile)
            XCTAssertTrue(profileVM.canShowAdjustAvatarButton(for: initialProfile))

            await profileVM.beginAdjustAvatar(locale: .vi)
            XCTAssertNil(profileVM.activeAvatarEditor)
            XCTAssertEqual(
                profileVM.avatarNotice,
                AvatarNotice(
                    messageKey: "account.profile.avatar.editor.sourceMissing",
                    style: .info,
                    action: nil
                )
            )
            XCTAssertEqual(
                ProfileStrings.text("account.profile.avatar.editor.sourceMissing", locale: .vi),
                "Không còn ảnh gốc để chỉnh. Bạn hãy tải ảnh lên lại."
            )
            let reloaded = try XCTUnwrap(profileVM.profile)
            XCTAssertEqual(reloaded.avatarSourceUrl, initialProfile.avatarSourceUrl)
            XCTAssertFalse(profileVM.canShowAdjustAvatarButton(for: reloaded))
        }

        do {
            let probe = AvatarEditorURLProtocolHarness()
            defer { probe.reset() }
            probe.setHandler { request in
                let path = request.url?.path ?? ""
                let method = request.httpMethod ?? "GET"
                if method == "GET", path == "/api/v1/me/profile" {
                    return (200, ["Content-Type": "application/json"], profileWithSource)
                }
                if method == "GET", path.hasPrefix("/api/v1/me/avatar/source/") {
                    return (200, ["Content-Type": "image/png"], sourcePNG)
                }
                if method == "PUT", path == "/api/v1/me/avatar/focus" {
                    return (409, ["Content-Type": "application/json"], missing409Data)
                }
                return (404, ["Content-Type": "application/json"], Data("{}".utf8))
            }

            let (accountVM, profileVM) = probe.makeViewModels()
            await accountVM.loadProfile()
            await profileVM.beginAdjustAvatar(locale: .vi)
            let editor = try XCTUnwrap(profileVM.activeAvatarEditor)

            await editor.save()
            XCTAssertNil(profileVM.activeAvatarEditor)
            XCTAssertEqual(
                profileVM.avatarNotice,
                AvatarNotice(
                    messageKey: "account.profile.avatar.editor.sourceMissing",
                    style: .info,
                    action: nil
                )
            )
            let reloaded = try XCTUnwrap(profileVM.profile)
            XCTAssertEqual(reloaded.avatarSourceUrl, "/api/v1/me/avatar/source/00000000-0000-7000-8000-000000000002")
            XCTAssertFalse(profileVM.canShowAdjustAvatarButton(for: reloaded))
        }
    }

    func testHttp408And499ReconcileProfileBeforeReporting() async throws {
        let sourceUrl = "/api/v1/me/avatar/source/00000000-0000-7000-8000-000000000010"
        let baseProfile = AccountProfile(
            username: "student.demo",
            fullName: "Nguyễn Minh Anh",
            email: "student.demo@thi360.vn",
            emailVerified: false,
            phone: "0912345678",
            avatarAssetId: "00000000-0000-7000-8000-000000000001",
            avatarUrl: "/api/v1/avatars/00000000-0000-7000-8000-000000000001",
            avatarSourceUrl: sourceUrl,
            avatarFocus: AvatarFocusPoint(x: 0.5, y: 0.5)
        )
        let savedProfileJSON = try ProfileFixtureHelper.mutateJSON("me-profile-200-with-avatar-source.json") { dict in
            dict["avatarAssetId"] = "00000000-0000-7000-8000-000000000022"
            dict["avatarUrl"] = "/api/v1/avatars/00000000-0000-7000-8000-000000000022"
            dict["avatarSourceUrl"] = sourceUrl
            dict["avatarFocus"] = ["x": 0.5, "y": 0.25]
        }
        let image = try XCTUnwrap(UIImage(data: ProfileFixtureHelper.makeSamplePNG(width: 200, height: 400)))

        for statusCode in [408, 499] {
            do {
                let probe = AvatarEditorURLProtocolHarness()
                defer { probe.reset() }
                probe.setHandler { req in
                    if req.httpMethod == "PUT" {
                        return (statusCode, ["Content-Type": "text/plain"], Data("timeout".utf8))
                    }
                    return (200, ["Content-Type": "application/json"], savedProfileJSON)
                }
                var outcome: AvatarEditorOutcome?
                let model = AvatarEditorModel(
                    profile: baseProfile,
                    sourceImage: image,
                    sourceUrl: sourceUrl,
                    assetId: "00000000-0000-7000-8000-000000000001",
                    profileService: probe.makeProfileService()
                ) { outcome = $0 }
                model.updateFocus(AvatarFocusPoint(x: 0.5, y: 0.25))
                await model.save()

                XCTAssertEqual(
                    probe.requestCount(method: "GET", path: "/api/v1/me/profile"),
                    1,
                    "HTTP \(statusCode) must reconcile via GET /api/v1/me/profile"
                )
                guard case let .saved(updated) = outcome else {
                    return XCTFail("Expected .saved after reconciling HTTP \(statusCode), got \(String(describing: outcome))")
                }
                XCTAssertEqual(updated.avatarFocus, AvatarFocusPoint(x: 0.5, y: 0.25))
            }

            do {
                let probe = AvatarEditorURLProtocolHarness()
                defer { probe.reset() }
                probe.setHandler { req in
                    if req.httpMethod == "PUT" {
                        return (statusCode, [:], Data())
                    }
                    throw URLError(.notConnectedToInternet)
                }
                var outcome: AvatarEditorOutcome?
                let model = AvatarEditorModel(
                    profile: baseProfile,
                    sourceImage: image,
                    sourceUrl: sourceUrl,
                    assetId: "00000000-0000-7000-8000-000000000001",
                    profileService: probe.makeProfileService()
                ) { outcome = $0 }
                model.updateFocus(AvatarFocusPoint(x: 0.5, y: 0.25))
                await model.save()

                XCTAssertEqual(
                    probe.requestCount(method: "GET", path: "/api/v1/me/profile"),
                    1,
                    "HTTP \(statusCode) must attempt reconciliation via GET /api/v1/me/profile"
                )
                XCTAssertNil(outcome)
                XCTAssertEqual(model.saveState, .uncertain)
            }
        }
    }

    func testFocusMatchesDistinguishesAllAdjacentThousandthPairsAndReconcilesBoundary() async throws {
        for i in 0..<1_000 {
            let a = AvatarFocusPoint(x: Double(i) / 1_000.0, y: 0.5)
            let b = AvatarFocusPoint(x: Double(i + 1) / 1_000.0, y: 0.5)
            XCTAssertFalse(a.matches(b), "Adjacent thousandths \(a.x) and \(b.x) must not match")
        }

        let sourceUrl = "/api/v1/me/avatar/source/00000000-0000-7000-8000-000000000010"
        let baseProfile = AccountProfile(
            username: "student.demo",
            fullName: "Nguyễn Minh Anh",
            email: "student.demo@thi360.vn",
            emailVerified: false,
            phone: "0912345678",
            avatarAssetId: "00000000-0000-7000-8000-000000000001",
            avatarUrl: "/api/v1/avatars/00000000-0000-7000-8000-000000000001",
            avatarSourceUrl: sourceUrl,
            avatarFocus: AvatarFocusPoint(x: 0.0, y: 0.5)
        )
        let unchangedJSON = try ProfileFixtureHelper.mutateJSON("me-profile-200-with-avatar-source.json") { dict in
            dict["avatarAssetId"] = "00000000-0000-7000-8000-000000000001"
            dict["avatarUrl"] = "/api/v1/avatars/00000000-0000-7000-8000-000000000001"
            dict["avatarSourceUrl"] = sourceUrl
            dict["avatarFocus"] = ["x": 0.0, "y": 0.5]
        }
        let probe = AvatarEditorURLProtocolHarness()
        defer { probe.reset() }
        probe.setHandler { req in
            if req.httpMethod == "PUT" { throw URLError(.networkConnectionLost) }
            return (200, ["Content-Type": "application/json"], unchangedJSON)
        }
        var outcome: AvatarEditorOutcome?
        let image = try XCTUnwrap(UIImage(data: ProfileFixtureHelper.makeSamplePNG(width: 400, height: 200)))
        let model = AvatarEditorModel(
            profile: baseProfile,
            sourceImage: image,
            sourceUrl: sourceUrl,
            assetId: "00000000-0000-7000-8000-000000000001",
            profileService: probe.makeProfileService()
        ) { outcome = $0 }
        model.updateFocus(AvatarFocusPoint(x: 0.001, y: 0.5))

        await model.save()

        XCTAssertNil(outcome)
        XCTAssertEqual(model.saveState, .retryableError)
    }

    func testSave409AvatarChangedWhenAvatarRemovedOrSourceMissingElsewhereUsesAccurateOutcome() async throws {
        let initialData = try ContractFixtureLoader.loadApiFixture("me-profile-200-with-avatar-source.json")
        let changed409 = try ContractFixtureLoader.loadApiFixture("me-avatar-focus-409-changed.json")
        let removedProfileData = try ContractFixtureLoader.loadApiFixture("me-profile-200.json")
        let noSourceProfileData = try ContractFixtureLoader.loadApiFixture("me-avatar-put-200.json")
        let sourcePNG = try ProfileFixtureHelper.makeSamplePNG(width: 200, height: 400)

        do {
            let getCount = LockedCounter()
            let probe = AvatarEditorURLProtocolHarness()
            defer { probe.reset() }
            probe.setHandler { req in
                let path = req.url?.path ?? ""
                let method = req.httpMethod ?? "GET"
                if method == "GET", path == "/api/v1/me/profile" {
                    let data = getCount.incrementAndGet() == 1 ? initialData : removedProfileData
                    return (200, ["Content-Type": "application/json"], data)
                }
                if method == "GET", path.hasPrefix("/api/v1/me/avatar/source/") {
                    return (200, ["Content-Type": "image/png"], sourcePNG)
                }
                if method == "PUT", path == "/api/v1/me/avatar/focus" {
                    return (409, ["Content-Type": "application/json"], changed409)
                }
                return (404, ["Content-Type": "application/json"], Data("{}".utf8))
            }

            let (accountVM, profileVM) = probe.makeViewModels()
            await accountVM.loadProfile()
            await profileVM.beginAdjustAvatar(locale: .vi)
            let editor = try XCTUnwrap(profileVM.activeAvatarEditor)
            await editor.save()

            XCTAssertNil(profileVM.activeAvatarEditor)
            XCTAssertEqual(profileVM.profile?.hasAvatar, false)
            XCTAssertNil(
                profileVM.avatarNotice,
                "409 AVATAR_CHANGED after avatar was deleted elsewhere must not show 'adjust current picture' notice"
            )
        }

        do {
            let getCount = LockedCounter()
            let probe = AvatarEditorURLProtocolHarness()
            defer { probe.reset() }
            probe.setHandler { req in
                let path = req.url?.path ?? ""
                let method = req.httpMethod ?? "GET"
                if method == "GET", path == "/api/v1/me/profile" {
                    let data = getCount.incrementAndGet() == 1 ? initialData : noSourceProfileData
                    return (200, ["Content-Type": "application/json"], data)
                }
                if method == "GET", path.hasPrefix("/api/v1/me/avatar/source/") {
                    return (200, ["Content-Type": "image/png"], sourcePNG)
                }
                if method == "PUT", path == "/api/v1/me/avatar/focus" {
                    return (409, ["Content-Type": "application/json"], changed409)
                }
                return (404, ["Content-Type": "application/json"], Data("{}".utf8))
            }

            let (accountVM, profileVM) = probe.makeViewModels()
            await accountVM.loadProfile()
            await profileVM.beginAdjustAvatar(locale: .vi)
            let editor = try XCTUnwrap(profileVM.activeAvatarEditor)
            await editor.save()

            XCTAssertNil(profileVM.activeAvatarEditor)
            XCTAssertEqual(profileVM.avatarNotice?.messageKey, "account.profile.avatar.editor.sourceMissing")
        }
    }

    func testUncertainAndSavedStatesBlockEditsAndDuplicateSaveWhileRetryReconcileStillWorks() async throws {
        let sourceUrl = "/api/v1/me/avatar/source/00000000-0000-7000-8000-000000000010"
        let baseProfile = AccountProfile(
            username: "student.demo",
            fullName: "Nguyễn Minh Anh",
            email: "student.demo@thi360.vn",
            emailVerified: false,
            phone: "0912345678",
            avatarAssetId: "00000000-0000-7000-8000-000000000001",
            avatarUrl: "/api/v1/avatars/00000000-0000-7000-8000-000000000001",
            avatarSourceUrl: sourceUrl,
            avatarFocus: AvatarFocusPoint(x: 0.5, y: 0.5)
        )
        let savedProfileJSON = try ProfileFixtureHelper.mutateJSON("me-profile-200-with-avatar-source.json") { dict in
            dict["avatarAssetId"] = "00000000-0000-7000-8000-000000000002"
            dict["avatarUrl"] = "/api/v1/avatars/00000000-0000-7000-8000-000000000002"
            dict["avatarSourceUrl"] = sourceUrl
            dict["avatarFocus"] = ["x": 0.5, "y": 0.2]
        }
        let changed409 = try ContractFixtureLoader.loadApiFixture("me-avatar-focus-409-changed.json")
        let image = try XCTUnwrap(UIImage(data: ProfileFixtureHelper.makeSamplePNG(width: 200, height: 400)))

        let putCount = LockedCounter()
        let failProfileGet = LockedFlag(true)
        let probe = AvatarEditorURLProtocolHarness()
        defer { probe.reset() }
        probe.setHandler { req in
            let method = req.httpMethod ?? "GET"
            let path = req.url?.path ?? ""
            if method == "PUT", path == "/api/v1/me/avatar/focus" {
                let n = putCount.incrementAndGet()
                if n == 1 {
                    throw URLError(.networkConnectionLost)
                }
                return (409, ["Content-Type": "application/json"], changed409)
            }
            if method == "GET", path == "/api/v1/me/profile" {
                if failProfileGet.value {
                    throw URLError(.notConnectedToInternet)
                }
                return (200, ["Content-Type": "application/json"], savedProfileJSON)
            }
            return (404, ["Content-Type": "application/json"], Data("{}".utf8))
        }

        var outcomes: [AvatarEditorOutcome] = []
        let model = AvatarEditorModel(
            profile: baseProfile,
            sourceImage: image,
            sourceUrl: sourceUrl,
            assetId: "00000000-0000-7000-8000-000000000001",
            profileService: probe.makeProfileService()
        ) { outcomes.append($0) }

        let submittedFocus = AvatarFocusPoint(x: 0.5, y: 0.2)
        model.updateFocus(submittedFocus)
        await model.save()

        XCTAssertEqual(model.saveState, .uncertain)
        XCTAssertEqual(probe.requestCount(method: "PUT", path: "/api/v1/me/avatar/focus"), 1)
        XCTAssertEqual(probe.requestCount(method: "GET", path: "/api/v1/me/profile"), 1)

        model.updateFocus(AvatarFocusPoint(x: 0.5, y: 0.9))
        model.pan(from: submittedFocus, delta: CGSize(width: 0, height: 120), in: CGSize(width: 300, height: 300))
        model.nudge(.down, in: CGSize(width: 300, height: 300))
        model.resetToCenter()
        XCTAssertEqual(model.focus, submittedFocus, "Edits must be blocked while saveState is .uncertain")

        await model.save()
        XCTAssertEqual(
            probe.requestCount(method: "PUT", path: "/api/v1/me/avatar/focus"),
            1,
            "Calling save() while .uncertain must not issue another PUT /api/v1/me/avatar/focus"
        )
        XCTAssertEqual(model.saveState, .uncertain)
        XCTAssertTrue(outcomes.isEmpty)

        failProfileGet.set(false)
        await model.retryReconcile()
        XCTAssertEqual(probe.requestCount(method: "PUT", path: "/api/v1/me/avatar/focus"), 1)
        XCTAssertEqual(probe.requestCount(method: "GET", path: "/api/v1/me/profile"), 2)
        XCTAssertEqual(outcomes.count, 1)
        guard case .saved = outcomes.first else {
            return XCTFail("Expected .saved after retryReconcile, got \(outcomes)")
        }

        model.updateFocus(AvatarFocusPoint(x: 0.5, y: 0.9))
        model.pan(from: submittedFocus, delta: CGSize(width: 0, height: 120), in: CGSize(width: 300, height: 300))
        model.nudge(.up, in: CGSize(width: 300, height: 300))
        model.resetToCenter()
        await model.save()
        model.cancel()
        await model.retryReconcile()

        XCTAssertEqual(model.focus, submittedFocus, "Edits must be blocked after .saved")
        XCTAssertEqual(
            probe.requestCount(method: "PUT", path: "/api/v1/me/avatar/focus"),
            1,
            "Calling save() after .saved must not issue another PUT"
        )
        XCTAssertEqual(outcomes.count, 1, "onComplete must fire at most once")
    }

    func testSessionChangeWhileSavingCancelsAndIgnoresStaleOutcomesWithoutFetchingProfileForNewAccount() async throws {
        let profileAData = try ContractFixtureLoader.loadApiFixture("me-profile-200-with-avatar-source.json")
        let savedAData = try ContractFixtureLoader.loadApiFixture("me-avatar-focus-200.json")
        let changed409 = try ContractFixtureLoader.loadApiFixture("me-avatar-focus-409-changed.json")
        let profileBData = try ProfileFixtureHelper.mutateJSON("me-profile-200.json") { dict in
            dict["username"] = "student.b"
            dict["fullName"] = "Học Viên B"
        }
        let sourcePNG = try ProfileFixtureHelper.makeSamplePNG(width: 200, height: 400)

        for branch in ["200", "409-changed", "network-loss"] {
            let putGate = TestAsyncGate()
            let switchedToB = LockedFlag(false)
            let stack = AccountTestFactory.makeContractStack(
                initialTokens: AccountTestFactory.sampleTokens(username: "student.demo", accessToken: "token-a")
            ) { transport in
                transport.register(method: .get, path: "/api/v1/me/profile") { _ in
                    let data = switchedToB.value ? profileBData : profileAData
                    return ContractFakeTransport.jsonResponse(statusCode: 200, data: data)
                }
                transport.register(method: .get, path: "/api/v1/me/avatar/source/00000000-0000-7000-8000-000000000002") { _ in
                    (
                        HTTPResponse(status: .ok, headerFields: [.contentType: "image/png"]),
                        HTTPBody(sourcePNG)
                    )
                }
                transport.register(method: .put, path: "/api/v1/me/avatar/focus") { _ in
                    await putGate.enterAndWait()
                    switch branch {
                    case "200":
                        return ContractFakeTransport.jsonResponse(statusCode: 200, data: savedAData)
                    case "409-changed":
                        return ContractFakeTransport.jsonResponse(statusCode: 409, data: changed409)
                    default:
                        throw URLError(.networkConnectionLost)
                    }
                }
            }
            defer { UserDefaults(suiteName: stack.defaultsSuiteName)?.removePersistentDomain(forName: stack.defaultsSuiteName) }

            let accountVM = AccountViewModel(sessionStore: stack.sessionStore, biometricManager: stack.biometricManager)
            await accountVM.loadProfile()
            let profileVM = accountVM.ensureProfileViewModel()
            await profileVM.beginAdjustAvatar(locale: .vi)
            let editor = try XCTUnwrap(profileVM.activeAvatarEditor)
            editor.updateFocus(AvatarFocusPoint(x: 0.5, y: 0.2))

            let inFlightSave = Task { @MainActor in
                await editor.save()
            }
            await putGate.waitUntilEntered()

            let getCountBeforeReset = stack.transport.requests(method: .get, path: "/api/v1/me/profile").count
            switchedToB.set(true)
            accountVM.resetForSessionChange()

            await putGate.release()
            await inFlightSave.value

            XCTAssertEqual(
                stack.transport.requests(method: .get, path: "/api/v1/me/profile").count,
                getCountBeforeReset,
                "Branch \(branch): invalidated editor must not call GET /api/v1/me/profile after session change"
            )
            XCTAssertNil(profileVM.activeAvatarEditor, "Branch \(branch): activeAvatarEditor must remain nil")
            XCTAssertFalse(profileVM.isAvatarUncertain, "Branch \(branch): stale outcome must not mark uncertain")
            XCTAssertNil(profileVM.avatarNotice, "Branch \(branch): stale outcome must not set avatarNotice")
            XCTAssertNil(profileVM.profile, "Branch \(branch): stale outcome must not repopulate wiped profileStore")

            let accountVMB = AccountViewModel(sessionStore: stack.sessionStore, biometricManager: stack.biometricManager)
            await accountVMB.loadProfile()
            let profileVMB = accountVMB.ensureProfileViewModel()
            XCTAssertEqual(profileVMB.profile?.username, "student.b")
            XCTAssertNil(profileVMB.avatarNotice)
            XCTAssertFalse(profileVMB.isAvatarUncertain)
            XCTAssertNil(profileVMB.activeAvatarEditor)
        }

        let sourceGate = TestAsyncGate()
        let stackLoad = AccountTestFactory.makeContractStack(
            initialTokens: AccountTestFactory.sampleTokens(username: "student.demo", accessToken: "token-a")
        ) { transport in
            transport.registerJSON(method: .get, path: "/api/v1/me/profile", statusCode: 200, data: profileAData)
            transport.register(method: .get, path: "/api/v1/me/avatar/source/00000000-0000-7000-8000-000000000002") { _ in
                await sourceGate.enterAndWait()
                return (
                    HTTPResponse(status: .ok, headerFields: [.contentType: "image/png"]),
                    HTTPBody(sourcePNG)
                )
            }
        }
        defer { UserDefaults(suiteName: stackLoad.defaultsSuiteName)?.removePersistentDomain(forName: stackLoad.defaultsSuiteName) }

        let accountVMLoad = AccountViewModel(sessionStore: stackLoad.sessionStore, biometricManager: stackLoad.biometricManager)
        await accountVMLoad.loadProfile()
        let profileVMLoad = accountVMLoad.ensureProfileViewModel()
        let loadTask = Task { @MainActor in
            await profileVMLoad.beginAdjustAvatar(locale: .vi)
        }
        await sourceGate.waitUntilEntered()
        accountVMLoad.resetForSessionChange()
        await sourceGate.release()
        await loadTask.value

        XCTAssertNil(profileVMLoad.activeAvatarEditor, "In-flight source load after session change must not open editor")
        XCTAssertFalse(profileVMLoad.isLoadingAvatarSource)
        XCTAssertNil(profileVMLoad.avatarNotice)
    }

    func testEditorCapabilityFlagsAndUsernameMismatchDiscardCrossAccountResponse() async throws {
        let sourceUrl = "/api/v1/me/avatar/source/00000000-0000-7000-8000-000000000010"
        let profileA = AccountProfile(
            username: "student.a",
            fullName: "Học Viên A",
            email: "student.a@thi360.vn",
            emailVerified: true,
            avatarAssetId: "00000000-0000-7000-8000-000000000001",
            avatarUrl: "/api/v1/avatars/00000000-0000-7000-8000-000000000001",
            avatarSourceUrl: sourceUrl,
            avatarFocus: .center
        )
        let profileBJSON = try ProfileFixtureHelper.mutateJSON("me-profile-200-with-avatar-source.json") { dict in
            dict["username"] = "student.b"
        }
        let image = try XCTUnwrap(UIImage(data: ProfileFixtureHelper.makeSamplePNG(width: 200, height: 400)))
        let probe = AvatarEditorURLProtocolHarness()
        defer { probe.reset() }
        probe.setHandler { req in
            if req.httpMethod == "PUT" {
                throw URLError(.networkConnectionLost)
            }
            return (200, ["Content-Type": "application/json"], profileBJSON)
        }

        var outcomes: [AvatarEditorOutcome] = []
        let model = AvatarEditorModel(
            profile: profileA,
            sourceImage: image,
            sourceUrl: sourceUrl,
            assetId: "00000000-0000-7000-8000-000000000001",
            profileService: probe.makeProfileService()
        ) { outcomes.append($0) }

        XCTAssertTrue(model.canEdit)
        XCTAssertTrue(model.canSave)
        XCTAssertTrue(model.canCancel)
        XCTAssertFalse(model.canRetryReconcile)
        XCTAssertFalse(model.isUncertain)

        model.updateFocus(AvatarFocusPoint(x: 0.5, y: 0.2))
        await model.save()

        XCTAssertTrue(model.isInvalidated, "Mismatched username from GET /api/v1/me/profile must invalidate editor")
        XCTAssertTrue(outcomes.isEmpty, "Mismatched username must never emit completion")
        XCTAssertFalse(model.canEdit)
        XCTAssertFalse(model.canSave)
        XCTAssertFalse(model.canCancel)
        XCTAssertFalse(model.canRetryReconcile)
    }
}

private final class LockedFlag: @unchecked Sendable {
    private let lock = NSLock()
    private var _value: Bool
    init(_ value: Bool) { self._value = value }
    var value: Bool { lock.withLock { _value } }
    func set(_ next: Bool) { lock.withLock { _value = next } }
}

private final class LockedCounter: @unchecked Sendable {
    private let lock = NSLock()
    private var _value: Int = 0
    func incrementAndGet() -> Int { lock.withLock { _value += 1; return _value } }
}

private final class LockedValue<T>: @unchecked Sendable {
    private let lock = NSLock()
    private var _value: T
    init(_ value: T) { self._value = value }
    var value: T { lock.withLock { _value } }
    func set(_ next: T) { lock.withLock { _value = next } }
}

private final class AvatarEditorURLProtocolHarness: @unchecked Sendable {
    typealias Handler = @Sendable (URLRequest) throws -> (Int, [String: String], Data)

    struct RecordedRequest: Sendable {
        let method: String
        let path: String
        let headers: [String: String]
        let body: Data?

        func header(_ name: String) -> String? {
            headers.first { $0.key.caseInsensitiveCompare(name) == .orderedSame }?.value
        }
    }

    private final class Box: @unchecked Sendable {
        let lock = NSLock()
        var handler: Handler?
        var requests: [RecordedRequest] = []
    }

    private static let sharedBox = Box()

    private final class StubURLProtocol: URLProtocol {
        override class func canInit(with request: URLRequest) -> Bool { true }
        override class func canonicalRequest(for request: URLRequest) -> URLRequest { request }

        override func startLoading() {
            let bodyData = readBody(from: request)
            let method = request.httpMethod ?? "GET"
            let path = request.url?.path ?? ""
            let headers = request.allHTTPHeaderFields ?? [:]

            let handler: Handler? = AvatarEditorURLProtocolHarness.sharedBox.lock.withLock {
                AvatarEditorURLProtocolHarness.sharedBox.requests.append(
                    RecordedRequest(method: method, path: path, headers: headers, body: bodyData)
                )
                return AvatarEditorURLProtocolHarness.sharedBox.handler
            }

            guard let handler, let url = request.url else {
                client?.urlProtocol(self, didFailWithError: URLError(.badURL))
                return
            }

            do {
                let (status, responseHeaders, data) = try handler(request)
                guard let response = HTTPURLResponse(
                    url: url,
                    statusCode: status,
                    httpVersion: "HTTP/1.1",
                    headerFields: responseHeaders
                ) else {
                    client?.urlProtocol(self, didFailWithError: URLError(.badServerResponse))
                    return
                }
                client?.urlProtocol(self, didReceive: response, cacheStoragePolicy: .notAllowed)
                client?.urlProtocol(self, didLoad: data)
                client?.urlProtocolDidFinishLoading(self)
            } catch {
                client?.urlProtocol(self, didFailWithError: error)
            }
        }

        override func stopLoading() {}

        private func readBody(from request: URLRequest) -> Data? {
            if let body = request.httpBody {
                return body
            }
            guard let stream = request.httpBodyStream else { return nil }
            stream.open()
            defer { stream.close() }
            var data = Data()
            var buffer = [UInt8](repeating: 0, count: 4096)
            while stream.hasBytesAvailable {
                let count = stream.read(&buffer, maxLength: buffer.count)
                if count <= 0 { break }
                data.append(buffer, count: count)
            }
            return data
        }
    }

    func setHandler(_ handler: @escaping Handler) {
        Self.sharedBox.lock.withLock {
            Self.sharedBox.requests.removeAll()
            Self.sharedBox.handler = handler
        }
    }

    func reset() {
        Self.sharedBox.lock.withLock {
            Self.sharedBox.requests.removeAll()
            Self.sharedBox.handler = nil
        }
    }

    func requests(method: String, path: String) -> [RecordedRequest] {
        Self.sharedBox.lock.withLock {
            Self.sharedBox.requests.filter { $0.method == method && $0.path == path }
        }
    }

    func requestCount(method: String, path: String) -> Int {
        requests(method: method, path: path).count
    }

    @MainActor
    func makeProfileService() -> OpenAPIProfileService {
        let config = URLSessionConfiguration.ephemeral
        config.protocolClasses = [StubURLProtocol.self]
        let session = URLSession(configuration: config)
        let transport = URLSessionTransport(configuration: .init(session: session))
        let tokenStore = InMemoryTokenStore(initialTokens: AccountTestFactory.sampleTokens())
        let client = MobileAPIClient(
            serverURL: URL(string: "https://api.thi360.test")!,
            tokenStore: tokenStore,
            transport: transport,
            localeProvider: { .vi }
        )
        return OpenAPIProfileService(apiClient: client)
    }

    @MainActor
    func makeViewModels() -> (AccountViewModel, ProfileViewModel) {
        let config = URLSessionConfiguration.ephemeral
        config.protocolClasses = [StubURLProtocol.self]
        let session = URLSession(configuration: config)
        let transport = URLSessionTransport(configuration: .init(session: session))
        let tokenStore = InMemoryTokenStore(initialTokens: AccountTestFactory.sampleTokens())
        let client = MobileAPIClient(
            serverURL: URL(string: "https://api.thi360.test")!,
            tokenStore: tokenStore,
            transport: transport,
            localeProvider: { .vi }
        )
        let biometric = BiometricManager(
            authenticator: FakeBiometricAuthenticator(),
            secretStore: InMemoryBiometricSecretStore(),
            enrollmentStore: InMemoryBiometricEnrollmentStore(),
            promptMemoryStore: InMemoryPromptMemoryStore()
        )
        let storeProvider = AccountScopedStoreProvider(
            rootDirectoryURL: FileManager.default.temporaryDirectory
                .appendingPathComponent("thi360-avatar-editor-\(UUID().uuidString)", isDirectory: true)
        )
        let sessionStore = SessionStore(
            tokenStore: tokenStore,
            apiClient: client,
            biometricManager: biometric,
            storeProvider: storeProvider,
            sessionCleanup: SessionCleanup(storeProvider: storeProvider)
        )
        let accountVM = AccountViewModel(
            sessionStore: sessionStore,
            biometricManager: biometric,
            profileService: OpenAPIProfileService(apiClient: client)
        )
        return (accountVM, accountVM.ensureProfileViewModel())
    }
}

private extension NSLock {
    func withLock<T>(_ body: () -> T) -> T {
        lock()
        defer { unlock() }
        return body()
    }
}
