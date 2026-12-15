import Foundation
import HTTPTypes
import OpenAPIRuntime
import SwiftUI
import UIKit
import XCTest
@testable import Thi360

@MainActor
final class AvatarEditorViewTests: XCTestCase {
    func testProfileShowsAdjustButtonOnlyWhenAvatarSourceUrlPresentAndHas44ptHitTarget() async throws {
        let withSource = try ContractFixtureLoader.loadApiFixture("me-profile-200-with-avatar-source.json")
        let withoutSource = try ContractFixtureLoader.loadApiFixture("me-avatar-put-200.json")

        let stackWith = AccountTestFactory.makeContractStack(
            initialTokens: AccountTestFactory.sampleTokens()
        ) { transport in
            transport.registerJSON(method: .get, path: "/api/v1/me/profile", statusCode: 200, data: withSource)
        }
        defer { UserDefaults(suiteName: stackWith.defaultsSuiteName)?.removePersistentDomain(forName: stackWith.defaultsSuiteName) }

        let accountVMWith = AccountViewModel(sessionStore: stackWith.sessionStore, biometricManager: stackWith.biometricManager)
        await accountVMWith.loadProfile()
        let profileVMWith = accountVMWith.ensureProfileViewModel()

        let viewWith = NavigationStack {
            ProfileView(viewModel: profileVMWith, preferences: stackWith.preferences)
        }
        .environment(\.brandPalette, .defaultLight)
        .environment(\.statusPalette, .light)

        let (windowWith, controllerWith) = ProfileFixtureHelper.host(
            viewWith,
            size: CGSize(width: 390, height: 1000),
            sizeClass: .compact,
            themeMode: .light
        )
        defer { ProfileFixtureHelper.teardown(windowWith) }

        let idsWith = ProfileFixtureHelper.collectAccessibilityIdentifiers(in: controllerWith.view)
        XCTAssertTrue(idsWith.contains("profile.avatar.adjustButton"))
        let adjustFrame = try XCTUnwrap(
            ProfileFixtureHelper.findElementFrame(
                identifier: "profile.avatar.adjustButton",
                in: controllerWith.view,
                window: windowWith
            )
        )
        XCTAssertGreaterThanOrEqual(adjustFrame.width, 44)
        XCTAssertGreaterThanOrEqual(adjustFrame.height, 44)

        let stackWithout = AccountTestFactory.makeContractStack(
            initialTokens: AccountTestFactory.sampleTokens()
        ) { transport in
            transport.registerJSON(method: .get, path: "/api/v1/me/profile", statusCode: 200, data: withoutSource)
        }
        defer { UserDefaults(suiteName: stackWithout.defaultsSuiteName)?.removePersistentDomain(forName: stackWithout.defaultsSuiteName) }

        let accountVMWithout = AccountViewModel(sessionStore: stackWithout.sessionStore, biometricManager: stackWithout.biometricManager)
        await accountVMWithout.loadProfile()
        let profileVMWithout = accountVMWithout.ensureProfileViewModel()

        let viewWithout = NavigationStack {
            ProfileView(viewModel: profileVMWithout, preferences: stackWithout.preferences)
        }
        .environment(\.brandPalette, .defaultLight)
        .environment(\.statusPalette, .light)

        let (windowWithout, controllerWithout) = ProfileFixtureHelper.host(
            viewWithout,
            size: CGSize(width: 390, height: 1000),
            sizeClass: .compact,
            themeMode: .light
        )
        defer { ProfileFixtureHelper.teardown(windowWithout) }

        let idsWithout = ProfileFixtureHelper.collectAccessibilityIdentifiers(in: controllerWithout.view)
        XCTAssertFalse(idsWithout.contains("profile.avatar.adjustButton"))
    }

    func testAvatarHintAndErrorStringsMatchAC52aAndD37InVietnameseAndEnglish() {
        let hintVi = ProfileStrings.text("account.profile.avatar.hint", locale: .vi)
        let hintEn = ProfileStrings.text("account.profile.avatar.hint", locale: .en)
        XCTAssertEqual(
            hintVi,
            "Ảnh hiện trong khung tròn. Nhận JPG, PNG hoặc WEBP. Tải lên xong, bạn bấm Điều chỉnh để chọn phần muốn hiện."
        )
        XCTAssertFalse(hintEn.isEmpty)
        for text in [hintVi, hintEn] {
            XCTAssertFalse(text.contains("5 MB"))
            XCTAssertFalse(text.contains("20 MB"))
            XCTAssertFalse(text.contains("4.096"))
            XCTAssertFalse(text.contains("4,096"))
            XCTAssertFalse(text.contains("cắt vuông"))
            XCTAssertFalse(text.contains("cropped to a square"))
        }

        XCTAssertEqual(
            ProfileStrings.text("account.profile.avatar.errors.TOO_LARGE", locale: .vi),
            "Ảnh quá lớn. Bạn hãy chọn ảnh nhẹ hơn."
        )
        XCTAssertEqual(
            ProfileStrings.text("account.profile.avatar.errors.TOO_LARGE", locale: .en),
            "The image is too large. Please choose a smaller file."
        )
        XCTAssertEqual(
            ProfileStrings.text("account.profile.avatar.errors.DIMENSIONS_EXCEEDED", locale: .vi),
            "Ảnh có kích thước quá lớn. Bạn hãy chọn ảnh nhỏ hơn."
        )
        XCTAssertEqual(
            ProfileStrings.text("account.profile.avatar.errors.DIMENSIONS_EXCEEDED", locale: .en),
            "The image dimensions are too large. Please choose a smaller image."
        )
    }

    func testVoiceOverActionsLabelsAndValuesForPortraitLandscapeSquareAndSaving() {
        let portraitGeom = AvatarCoverGeometry(imageSize: CGSize(width: 200, height: 400), frameSize: CGSize(width: 300, height: 300))
        let landscapeGeom = AvatarCoverGeometry(imageSize: CGSize(width: 400, height: 200), frameSize: CGSize(width: 300, height: 300))
        let squareGeom = AvatarCoverGeometry(imageSize: CGSize(width: 300, height: 300), frameSize: CGSize(width: 300, height: 300))

        XCTAssertEqual(
            AvatarEditorView.accessibilityActionDescriptors(geometry: portraitGeom, canEdit: true, locale: .vi).map(\.name),
            ["Dời ảnh lên", "Dời ảnh xuống"]
        )
        XCTAssertEqual(
            AvatarEditorView.accessibilityActionDescriptors(geometry: portraitGeom, canEdit: true, locale: .en).map(\.name),
            ["Move image up", "Move image down"]
        )
        XCTAssertEqual(
            AvatarEditorView.accessibilityActionDescriptors(geometry: landscapeGeom, canEdit: true, locale: .vi).map(\.name),
            ["Dời ảnh sang trái", "Dời ảnh sang phải"]
        )
        XCTAssertEqual(
            AvatarEditorView.accessibilityActionDescriptors(geometry: landscapeGeom, canEdit: true, locale: .en).map(\.name),
            ["Move image left", "Move image right"]
        )
        XCTAssertTrue(
            AvatarEditorView.accessibilityActionDescriptors(geometry: squareGeom, canEdit: true, locale: .vi).isEmpty
        )
        XCTAssertTrue(
            AvatarEditorView.accessibilityActionDescriptors(geometry: portraitGeom, canEdit: false, locale: .vi).isEmpty
        )

        XCTAssertEqual(
            AvatarEditorView.stageAccessibilityValue(focus: AvatarFocusPoint(x: 0.3, y: 0.5), locale: .vi),
            "Ngang 30%, dọc 50%"
        )
        XCTAssertEqual(
            AvatarEditorView.stageAccessibilityValue(focus: AvatarFocusPoint(x: 0.3, y: 0.5), locale: .en),
            "Horizontal 30%, vertical 50%"
        )
        XCTAssertEqual(
            AvatarEditorView.stageAccessibilityLabel(geometry: portraitGeom, isSaving: false, locale: .vi),
            "Khung chỉnh ảnh đại diện"
        )
        XCTAssertEqual(
            AvatarEditorView.stageAccessibilityLabel(geometry: portraitGeom, isSaving: true, locale: .vi),
            "Khung chỉnh ảnh đại diện. Đang lưu vị trí ảnh."
        )
        XCTAssertEqual(
            AvatarEditorView.stageAccessibilityLabel(geometry: portraitGeom, isSaving: false, isUncertain: true, locale: .vi),
            "Khung chỉnh ảnh đại diện. Chưa rõ ảnh đã được lưu chưa."
        )
    }

    func testAvatarEditorRendersLightAndDarkWith44ptTargetsAndHidesCenterForSquareImage() async throws {
        let stack = AccountTestFactory.makeContractStack(initialTokens: AccountTestFactory.sampleTokens())
        defer { UserDefaults(suiteName: stack.defaultsSuiteName)?.removePersistentDomain(forName: stack.defaultsSuiteName) }
        let service = OpenAPIProfileService(apiClient: stack.sessionStore.apiClient)
        let profile = AccountProfile(
            username: "student.demo",
            fullName: "Trần Minh Anh",
            email: "student.demo@thi360.vn",
            emailVerified: true,
            avatarAssetId: "00000000-0000-7000-8000-000000000003",
            avatarUrl: "/api/v1/avatars/00000000-0000-7000-8000-000000000003",
            avatarSourceUrl: "/api/v1/me/avatar/source/00000000-0000-7000-8000-000000000002",
            avatarFocus: AvatarFocusPoint(x: 0.5, y: 0.2)
        )
        let portraitImage = try XCTUnwrap(UIImage(data: ProfileFixtureHelper.makeSamplePNG(width: 240, height: 480)))
        var pngs: [ThemeMode: Data] = [:]

        for mode in ThemeMode.allCases {
            let model = AvatarEditorModel(
                profile: profile,
                sourceImage: portraitImage,
                sourceUrl: try XCTUnwrap(profile.avatarSourceUrl),
                assetId: try XCTUnwrap(profile.avatarAssetId),
                profileService: service
            )
            let view = AvatarEditorView(model: model, locale: .vi)
                .environment(\.brandPalette, BrandPaletteSet.defaultThi360Green.palette(for: mode))
                .environment(\.statusPalette, StatusPalette.forMode(mode))

            let (window, controller) = ProfileFixtureHelper.host(
                view,
                size: CGSize(width: 390, height: 844),
                sizeClass: .compact,
                themeMode: mode
            )
            defer { ProfileFixtureHelper.teardown(window) }

            let ids = ProfileFixtureHelper.collectAccessibilityIdentifiers(in: controller.view)
            XCTAssertTrue(ids.contains("profile.avatar.editor.stage"))
            XCTAssertTrue(ids.contains("profile.avatar.editor.centerButton"))

            let centerFrame = try XCTUnwrap(
                ProfileFixtureHelper.findElementFrame(
                    identifier: "profile.avatar.editor.centerButton",
                    in: controller.view,
                    window: window
                )
            )
            XCTAssertGreaterThanOrEqual(centerFrame.width, 44)
            XCTAssertGreaterThanOrEqual(centerFrame.height, 44)

            pngs[mode] = try RecoveryViewTestHelper.captureSnapshot(
                window: window,
                size: CGSize(width: 390, height: 844),
                name: "avatar-editor-iphone-390x844-\(mode.rawValue)",
                in: self
            )
        }
        XCTAssertNotEqual(pngs[.light], pngs[.dark], "Avatar editor light and dark rendering must differ")

        let squareImage = try XCTUnwrap(UIImage(data: ProfileFixtureHelper.makeSamplePNG(width: 300, height: 300)))
        let squareModel = AvatarEditorModel(
            profile: profile,
            sourceImage: squareImage,
            sourceUrl: try XCTUnwrap(profile.avatarSourceUrl),
            assetId: try XCTUnwrap(profile.avatarAssetId),
            profileService: service
        )
        let squareView = AvatarEditorView(model: squareModel, locale: .vi)
            .environment(\.brandPalette, .defaultLight)
            .environment(\.statusPalette, .light)
        let (squareWindow, squareController) = ProfileFixtureHelper.host(
            squareView,
            size: CGSize(width: 390, height: 844),
            sizeClass: .compact,
            themeMode: .light
        )
        defer { ProfileFixtureHelper.teardown(squareWindow) }

        let squareIds = ProfileFixtureHelper.collectAccessibilityIdentifiers(in: squareController.view)
        XCTAssertFalse(squareIds.contains("profile.avatar.editor.centerButton"))
        let squareLabels = ProfileFixtureHelper.collectAccessibilityLabels(in: squareController.view)
        XCTAssertTrue(squareLabels.contains("Ảnh đã vừa khung tròn."))
    }

    func testProfileHidesAdjustButtonAndShowsSourceMissingNoticeWhenServerStillReturnsSameAvatarSourceUrl() async throws {
        let withSource = try ContractFixtureLoader.loadApiFixture("me-profile-200-with-avatar-source.json")
        let notFoundData = try ContractFixtureLoader.loadApiFixture("me-avatar-source-404.json")

        let stack = AccountTestFactory.makeContractStack(
            initialTokens: AccountTestFactory.sampleTokens()
        ) { transport in
            transport.registerJSON(method: .get, path: "/api/v1/me/profile", statusCode: 200, data: withSource)
            transport.registerJSON(method: .get, path: "/api/v1/me/avatar/source/00000000-0000-7000-8000-000000000002", statusCode: 404, data: notFoundData)
        }
        defer { UserDefaults(suiteName: stack.defaultsSuiteName)?.removePersistentDomain(forName: stack.defaultsSuiteName) }

        let accountVM = AccountViewModel(sessionStore: stack.sessionStore, biometricManager: stack.biometricManager)
        await accountVM.loadProfile()
        let profileVM = accountVM.ensureProfileViewModel()
        await profileVM.beginAdjustAvatar(locale: .vi)

        let view = NavigationStack {
            ProfileView(viewModel: profileVM, preferences: stack.preferences)
        }
        .environment(\.brandPalette, .defaultLight)
        .environment(\.statusPalette, .light)

        let (window, controller) = ProfileFixtureHelper.host(
            view,
            size: CGSize(width: 390, height: 1000),
            sizeClass: .compact,
            themeMode: .light
        )
        defer { ProfileFixtureHelper.teardown(window) }

        let ids = ProfileFixtureHelper.collectAccessibilityIdentifiers(in: controller.view)
        let labels = ProfileFixtureHelper.collectAccessibilityLabels(in: controller.view)
        XCTAssertFalse(ids.contains("profile.avatar.adjustButton"))
        XCTAssertTrue(ids.contains("profile.avatar.notice"))
        XCTAssertTrue(labels.contains("Không còn ảnh gốc để chỉnh. Bạn hãy tải ảnh lên lại."))
    }

    func testUncertainStateHidesOldAvatarAdjustAndRemoveButtonsUntilRetryRefreshesProfile() async throws {
        let withSource = try ContractFixtureLoader.loadApiFixture("me-profile-200-with-avatar-source.json")
        let sourcePNG = try ProfileFixtureHelper.makeSamplePNG(width: 200, height: 400)
        final class FlagBox: @unchecked Sendable {
            private let lock = NSLock()
            private var value = false
            var isSet: Bool {
                get { lock.lock(); defer { lock.unlock() }; return value }
                set { lock.lock(); value = newValue; lock.unlock() }
            }
        }
        let failProfileGet = FlagBox()

        let stack = AccountTestFactory.makeContractStack(
            initialTokens: AccountTestFactory.sampleTokens()
        ) { transport in
            transport.register(method: .get, path: "/api/v1/me/profile") { _ in
                if failProfileGet.isSet {
                    throw URLError(.notConnectedToInternet)
                }
                return ContractFakeTransport.jsonResponse(statusCode: 200, data: withSource)
            }
            transport.register(method: .get, path: "/api/v1/me/avatar/source/00000000-0000-7000-8000-000000000002") { _ in
                (
                    HTTPResponse(status: .ok, headerFields: [.contentType: "image/png"]),
                    HTTPBody(sourcePNG)
                )
            }
            transport.register(method: .put, path: "/api/v1/me/avatar/focus") { _ in
                throw URLError(.networkConnectionLost)
            }
        }
        defer { UserDefaults(suiteName: stack.defaultsSuiteName)?.removePersistentDomain(forName: stack.defaultsSuiteName) }

        let accountVM = AccountViewModel(sessionStore: stack.sessionStore, biometricManager: stack.biometricManager)
        await accountVM.loadProfile()
        let profileVM = accountVM.ensureProfileViewModel()
        await profileVM.beginAdjustAvatar(locale: .vi)
        let editor = try XCTUnwrap(profileVM.activeAvatarEditor)

        failProfileGet.isSet = true
        await editor.save()
        XCTAssertEqual(editor.saveState, .uncertain)

        editor.cancel()
        XCTAssertNil(profileVM.activeAvatarEditor)
        XCTAssertTrue(profileVM.isAvatarUncertain)

        let uncertainView = NavigationStack {
            ProfileView(viewModel: profileVM, preferences: stack.preferences)
        }
        .environment(\.brandPalette, .defaultLight)
        .environment(\.statusPalette, .light)

        let (window, controller) = ProfileFixtureHelper.host(
            uncertainView,
            size: CGSize(width: 390, height: 1000),
            sizeClass: .compact,
            themeMode: .light
        )
        defer { ProfileFixtureHelper.teardown(window) }

        let ids = ProfileFixtureHelper.collectAccessibilityIdentifiers(in: controller.view)
        XCTAssertTrue(ids.contains("profile.avatar.uncertain"))
        XCTAssertFalse(ids.contains("profile.avatar.image"))
        XCTAssertFalse(ids.contains("profile.avatar.initials"))
        XCTAssertFalse(ids.contains("profile.avatar.adjustButton"))
        XCTAssertFalse(ids.contains("profile.avatar.removeButton"))
        XCTAssertTrue(ids.contains("profile.avatar.notice"))
        XCTAssertTrue(ids.contains("profile.avatar.noticeRetryButton"))

        let retryFrame = try XCTUnwrap(
            ProfileFixtureHelper.findElementFrame(
                identifier: "profile.avatar.noticeRetryButton",
                in: controller.view,
                window: window
            )
        )
        XCTAssertGreaterThanOrEqual(retryFrame.width, 44)
        XCTAssertGreaterThanOrEqual(retryFrame.height, 44)

        failProfileGet.isSet = false
        await profileVM.handleAvatarNoticeAction(.retryRefreshProfile, locale: .vi)
        XCTAssertFalse(profileVM.isAvatarUncertain)
        XCTAssertNil(profileVM.avatarNotice)
    }

    func testUncertainStatePreservedDuringUploadAndAfterRejectionUntilUploadOrRefreshSucceeds() async throws {
        let withSource = try ContractFixtureLoader.loadApiFixture("me-profile-200-with-avatar-source.json")
        let uploadedWithSource = try ContractFixtureLoader.loadApiFixture("me-avatar-put-200-with-avatar-source.json")
        let tooLarge413 = try ContractFixtureLoader.loadApiFixture("me-avatar-put-413-avatar-too-large.json")
        let dimensions422 = try ContractFixtureLoader.loadApiFixture("me-avatar-put-422-avatar-dimensions-exceeded.json")
        let sourcePNG = try ProfileFixtureHelper.makeSamplePNG(width: 200, height: 400)
        let validPNG = try ProfileFixtureHelper.makeSamplePNG(width: 64, height: 64)

        final class StateBox: @unchecked Sendable {
            private let lock = NSLock()
            private var _failProfileGet = false
            private var _uploadMode = "413"
            var failProfileGet: Bool {
                get { lock.lock(); defer { lock.unlock() }; return _failProfileGet }
                set { lock.lock(); _failProfileGet = newValue; lock.unlock() }
            }
            var uploadMode: String {
                get { lock.lock(); defer { lock.unlock() }; return _uploadMode }
                set { lock.lock(); _uploadMode = newValue; lock.unlock() }
            }
        }
        let state = StateBox()
        let uploadGate = TestAsyncGate()

        let stack = AccountTestFactory.makeContractStack(
            initialTokens: AccountTestFactory.sampleTokens()
        ) { transport in
            transport.register(method: .get, path: "/api/v1/me/profile") { _ in
                if state.failProfileGet {
                    throw URLError(.notConnectedToInternet)
                }
                return ContractFakeTransport.jsonResponse(statusCode: 200, data: withSource)
            }
            transport.register(method: .get, path: "/api/v1/me/avatar/source/00000000-0000-7000-8000-000000000002") { _ in
                (
                    HTTPResponse(status: .ok, headerFields: [.contentType: "image/png"]),
                    HTTPBody(sourcePNG)
                )
            }
            transport.register(method: .put, path: "/api/v1/me/avatar/focus") { _ in
                throw URLError(.networkConnectionLost)
            }
            transport.register(method: .put, path: "/api/v1/me/avatar") { _ in
                switch state.uploadMode {
                case "413":
                    await uploadGate.enterAndWait()
                    return ContractFakeTransport.jsonResponse(statusCode: 413, data: tooLarge413)
                case "422":
                    return ContractFakeTransport.jsonResponse(statusCode: 422, data: dimensions422)
                default:
                    return ContractFakeTransport.jsonResponse(statusCode: 200, data: uploadedWithSource)
                }
            }
        }
        defer { UserDefaults(suiteName: stack.defaultsSuiteName)?.removePersistentDomain(forName: stack.defaultsSuiteName) }

        let accountVM = AccountViewModel(sessionStore: stack.sessionStore, biometricManager: stack.biometricManager)
        await accountVM.loadProfile()
        let profileVM = accountVM.ensureProfileViewModel()
        await profileVM.beginAdjustAvatar(locale: .vi)
        let editor = try XCTUnwrap(profileVM.activeAvatarEditor)

        state.failProfileGet = true
        await editor.save()
        editor.cancel()

        func assertUncertainUI(_ context: String) {
            let profile = profileVM.profile!
            XCTAssertTrue(profileVM.isAvatarUncertain, "\(context): isAvatarUncertain must remain true")
            XCTAssertFalse(profileVM.canShowAdjustAvatarButton(for: profile), "\(context): Adjust must stay hidden")
            XCTAssertFalse(profileVM.canShowRemoveAvatarButton(for: profile), "\(context): Remove must stay hidden")
            XCTAssertEqual(
                profileVM.avatarNotice,
                AvatarNotice(
                    messageKey: "account.profile.avatar.editor.saveUncertain",
                    style: .error,
                    action: .retryRefreshProfile
                ),
                "\(context): retry reload notice must remain available"
            )

            let view = NavigationStack {
                ProfileView(viewModel: profileVM, preferences: stack.preferences)
            }
            .environment(\.brandPalette, .defaultLight)
            .environment(\.statusPalette, .light)
            let (window, controller) = ProfileFixtureHelper.host(
                view,
                size: CGSize(width: 390, height: 1000),
                sizeClass: .compact,
                themeMode: .light
            )
            defer { ProfileFixtureHelper.teardown(window) }

            let ids = ProfileFixtureHelper.collectAccessibilityIdentifiers(in: controller.view)
            XCTAssertTrue(ids.contains("profile.avatar.uncertain"), "\(context): must show uncertain placeholder")
            XCTAssertFalse(ids.contains("profile.avatar.image"), "\(context): must not show old avatar as current")
            XCTAssertFalse(ids.contains("profile.avatar.adjustButton"), "\(context): must hide Adjust")
            XCTAssertFalse(ids.contains("profile.avatar.removeButton"), "\(context): must hide Remove")
            XCTAssertTrue(ids.contains("profile.avatar.noticeRetryButton"), "\(context): must keep Retry reload path")
        }

        profileVM.requestAvatarSourceSelection()
        profileVM.cancelMediaPicker()
        assertUncertainUI("picker cancelled")

        await profileVM.handleSelectedImageData(Data("not-an-image".utf8), locale: .vi)
        XCTAssertEqual(profileVM.avatarErrorKey, "account.profile.avatar.errors.INVALID_IMAGE")
        assertUncertainUI("local unreadable rejection")

        let inFlight413 = Task { @MainActor in
            await profileVM.handleSelectedImageData(validPNG, locale: .vi)
        }
        await uploadGate.waitUntilEntered()
        XCTAssertTrue(profileVM.isUploadingAvatar)
        assertUncertainUI("while uploading")
        await uploadGate.release()
        await inFlight413.value
        XCTAssertEqual(profileVM.avatarErrorKey, "account.profile.avatar.errors.TOO_LARGE")
        assertUncertainUI("413 rejection")

        state.uploadMode = "422"
        await profileVM.handleSelectedImageData(validPNG, locale: .vi)
        XCTAssertEqual(profileVM.avatarErrorKey, "account.profile.avatar.errors.DIMENSIONS_EXCEEDED")
        assertUncertainUI("422 rejection")

        state.uploadMode = "200"
        await profileVM.handleSelectedImageData(validPNG, locale: .vi)
        XCTAssertFalse(profileVM.isAvatarUncertain)
        XCTAssertNil(profileVM.avatarNotice)
        XCTAssertNil(profileVM.avatarErrorKey)
        let restoredProfile = try XCTUnwrap(profileVM.profile)
        XCTAssertTrue(profileVM.canShowAdjustAvatarButton(for: restoredProfile))
        XCTAssertTrue(profileVM.canShowRemoveAvatarButton(for: restoredProfile))
    }

    func testAvatarEditorWideLandscapeIPadAndDuoShowsStageCenterAndSaveSimultaneously() async throws {
        let stack = AccountTestFactory.makeContractStack(initialTokens: AccountTestFactory.sampleTokens())
        defer { UserDefaults(suiteName: stack.defaultsSuiteName)?.removePersistentDomain(forName: stack.defaultsSuiteName) }
        let service = OpenAPIProfileService(apiClient: stack.sessionStore.apiClient)
        let profile = AccountProfile(
            username: "student.demo",
            fullName: "Trần Minh Anh",
            email: "student.demo@thi360.vn",
            emailVerified: true,
            avatarAssetId: "00000000-0000-7000-8000-000000000003",
            avatarUrl: "/api/v1/avatars/00000000-0000-7000-8000-000000000003",
            avatarSourceUrl: "/api/v1/me/avatar/source/00000000-0000-7000-8000-000000000002",
            avatarFocus: AvatarFocusPoint(x: 0.5, y: 0.2)
        )
        let portraitImage = try XCTUnwrap(UIImage(data: ProfileFixtureHelper.makeSamplePNG(width: 240, height: 480)))

        let viewports: [(name: String, size: CGSize, sizeClass: UIUserInterfaceSizeClass)] = [
            ("iphone-duo-951x669", CGSize(width: 951, height: 669), .regular),
            ("ipad-landscape-1180x820", CGSize(width: 1180, height: 820), .regular),
            ("iphone-landscape-844x390", CGSize(width: 844, height: 390), .compact)
        ]

        for vp in viewports {
            let model = AvatarEditorModel(
                profile: profile,
                sourceImage: portraitImage,
                sourceUrl: try XCTUnwrap(profile.avatarSourceUrl),
                assetId: try XCTUnwrap(profile.avatarAssetId),
                profileService: service
            )
            let view = AvatarEditorView(model: model, locale: .vi)
                .environment(\.brandPalette, .defaultLight)
                .environment(\.statusPalette, .light)

            let (window, controller) = ProfileFixtureHelper.host(
                view,
                size: vp.size,
                sizeClass: vp.sizeClass,
                themeMode: .light
            )
            defer { ProfileFixtureHelper.teardown(window) }

            let stageFrame = try XCTUnwrap(
                ProfileFixtureHelper.findElementFrame(
                    identifier: "profile.avatar.editor.stage",
                    in: controller.view,
                    window: window
                ),
                "Missing stage in \(vp.name)"
            )
            let centerFrame = try XCTUnwrap(
                ProfileFixtureHelper.findElementFrame(
                    identifier: "profile.avatar.editor.centerButton",
                    in: controller.view,
                    window: window
                ),
                "Missing center button in \(vp.name)"
            )
            let cancelFrame = try XCTUnwrap(
                ProfileFixtureHelper.findElementFrame(
                    identifier: "profile.avatar.editor.cancelButton",
                    in: controller.view,
                    window: window
                ),
                "Missing cancel button in \(vp.name)"
            )
            let saveFrame = try XCTUnwrap(
                ProfileFixtureHelper.findElementFrame(
                    identifier: "profile.avatar.editor.saveButton",
                    in: controller.view,
                    window: window
                ),
                "Missing save button in \(vp.name)"
            )

            XCTAssertGreaterThanOrEqual(stageFrame.minY, 0, "\(vp.name) stage minY")
            XCTAssertLessThanOrEqual(stageFrame.maxY, vp.size.height + 1, "\(vp.name) stage must fit vertically")
            XCTAssertGreaterThanOrEqual(centerFrame.minY, 0, "\(vp.name) center minY")
            XCTAssertLessThanOrEqual(centerFrame.maxY, vp.size.height + 1, "\(vp.name) center must fit vertically")
            XCTAssertGreaterThanOrEqual(cancelFrame.minY, 0, "\(vp.name) cancel minY")
            XCTAssertLessThanOrEqual(cancelFrame.maxY, vp.size.height + 1, "\(vp.name) cancel must fit vertically")
            XCTAssertGreaterThanOrEqual(saveFrame.minY, 0, "\(vp.name) save minY")
            XCTAssertLessThanOrEqual(saveFrame.maxY, vp.size.height + 1, "\(vp.name) save must fit vertically")
            XCTAssertGreaterThanOrEqual(centerFrame.width, 44)
            XCTAssertGreaterThanOrEqual(centerFrame.height, 44)
            XCTAssertGreaterThanOrEqual(cancelFrame.width, 44)
            XCTAssertGreaterThanOrEqual(cancelFrame.height, 44)
            XCTAssertGreaterThanOrEqual(saveFrame.width, 44)
            XCTAssertGreaterThanOrEqual(saveFrame.height, 44)
        }
    }

    func testUncertainStateLocksEditorControlsAndDoesNotInviteDragging() async throws {
        let stack = AccountTestFactory.makeContractStack(
            initialTokens: AccountTestFactory.sampleTokens()
        ) { transport in
            transport.register(method: .put, path: "/api/v1/me/avatar/focus") { _ in
                throw URLError(.networkConnectionLost)
            }
            transport.register(method: .get, path: "/api/v1/me/profile") { _ in
                throw URLError(.notConnectedToInternet)
            }
        }
        defer { UserDefaults(suiteName: stack.defaultsSuiteName)?.removePersistentDomain(forName: stack.defaultsSuiteName) }

        let service = OpenAPIProfileService(apiClient: stack.sessionStore.apiClient)
        let profile = AccountProfile(
            username: "student.demo",
            fullName: "Trần Minh Anh",
            email: "student.demo@thi360.vn",
            emailVerified: true,
            avatarAssetId: "00000000-0000-7000-8000-000000000003",
            avatarUrl: "/api/v1/avatars/00000000-0000-7000-8000-000000000003",
            avatarSourceUrl: "/api/v1/me/avatar/source/00000000-0000-7000-8000-000000000002",
            avatarFocus: AvatarFocusPoint(x: 0.5, y: 0.2)
        )
        let portraitImage = try XCTUnwrap(UIImage(data: ProfileFixtureHelper.makeSamplePNG(width: 240, height: 480)))
        let model = AvatarEditorModel(
            profile: profile,
            sourceImage: portraitImage,
            sourceUrl: try XCTUnwrap(profile.avatarSourceUrl),
            assetId: try XCTUnwrap(profile.avatarAssetId),
            profileService: service
        )
        model.updateFocus(AvatarFocusPoint(x: 0.5, y: 0.7))
        await model.save()
        XCTAssertEqual(model.saveState, .uncertain)

        let view = AvatarEditorView(model: model, locale: .vi)
            .environment(\.brandPalette, .defaultLight)
            .environment(\.statusPalette, .light)

        let (window, controller) = ProfileFixtureHelper.host(
            view,
            size: CGSize(width: 390, height: 844),
            sizeClass: .compact,
            themeMode: .light
        )
        defer { ProfileFixtureHelper.teardown(window) }

        let ids = ProfileFixtureHelper.collectAccessibilityIdentifiers(in: controller.view)
        XCTAssertTrue(ids.contains("profile.avatar.editor.uncertainBanner"))
        XCTAssertTrue(ids.contains("profile.avatar.editor.retryReconcileButton"))

        let retryFrame = try XCTUnwrap(
            ProfileFixtureHelper.findElementFrame(
                identifier: "profile.avatar.editor.retryReconcileButton",
                in: controller.view,
                window: window
            )
        )
        XCTAssertGreaterThanOrEqual(retryFrame.width, 44)
        XCTAssertGreaterThanOrEqual(retryFrame.height, 44)

        let labels = ProfileFixtureHelper.collectAccessibilityLabels(in: controller.view)
        XCTAssertFalse(
            labels.contains(ProfileStrings.text("account.profile.avatar.editor.description", locale: .vi)),
            "Uncertain state must not show drag invitation description"
        )
        XCTAssertTrue(
            labels.contains {
                $0.contains(ProfileStrings.text("account.profile.avatar.editor.stageLabel", locale: .vi))
                    && $0.contains(ProfileStrings.text("account.profile.avatar.editor.saveUncertain", locale: .vi))
            },
            "Stage accessibility label must announce uncertain state instead of normal editable label"
        )
    }

    func testFoldingPhoneTwoPaneWhileAvatarEditorIsOpenOrSavingOrUncertainKeepsProfileAndEditor() async throws {
        let profileData = try ContractFixtureLoader.loadApiFixture("me-profile-200-with-avatar-source.json")
        let savedData = try ContractFixtureLoader.loadApiFixture("me-avatar-focus-200.json")
        let sourcePNG = try ProfileFixtureHelper.makeSamplePNG(width: 200, height: 400)
        let sourceGate = TestAsyncGate()
        let saveGate = TestAsyncGate()

        let stack = AccountTestFactory.makeContractStack(
            initialTokens: AccountTestFactory.sampleTokens()
        ) { transport in
            transport.registerJSON(method: .get, path: "/api/v1/me/profile", statusCode: 200, data: profileData)
            transport.register(method: .get, path: "/api/v1/me/avatar/source/00000000-0000-7000-8000-000000000002") { _ in
                await sourceGate.enterAndWait()
                return (
                    HTTPResponse(status: .ok, headerFields: [.contentType: "image/png"]),
                    HTTPBody(sourcePNG)
                )
            }
            transport.register(method: .put, path: "/api/v1/me/avatar/focus") { _ in
                await saveGate.enterAndWait()
                return ContractFakeTransport.jsonResponse(statusCode: 200, data: savedData)
            }
        }
        defer { UserDefaults(suiteName: stack.defaultsSuiteName)?.removePersistentDomain(forName: stack.defaultsSuiteName) }

        let router = AppRouter(initialDestination: .account)
        let accountVM = router.accountViewModel(
            sessionStore: stack.sessionStore,
            biometricManager: stack.biometricManager
        )
        await accountVM.loadProfile()

        let rootView = AppRootView(
            router: router,
            preferences: stack.preferences,
            sessionStore: stack.sessionStore,
            biometricManager: stack.biometricManager,
            idiomOverride: .phone
        )

        let (window, controller) = RecoveryViewTestHelper.host(
            rootView,
            size: CGSize(width: 951, height: 669),
            sizeClass: .regular,
            themeMode: .light
        )
        defer { window.isHidden = true }

        let twoPaneReady = await ProfileFixtureHelper.waitUntil(timeout: 5.0) {
            accountVM.existingProfileViewModel() != nil && accountVM.isInTwoPaneLayout
        }
        XCTAssertTrue(twoPaneReady)
        XCTAssertEqual(accountVM.selectedDetail, .profile)
        XCTAssertFalse(accountVM.hasExplicitDetailSelection)
        XCTAssertTrue(router.path(for: .account).isEmpty)

        let profileVM = try XCTUnwrap(accountVM.existingProfileViewModel())
        XCTAssertFalse(profileVM.hasUnsavedDraft)

        let openTask = Task { @MainActor in
            await profileVM.beginAdjustAvatar(locale: .vi)
        }
        await sourceGate.waitUntilEntered()
        XCTAssertTrue(profileVM.isLoadingAvatarSource)
        XCTAssertTrue(profileVM.hasUnsavedDraft, "hasUnsavedDraft must be true while loading avatar source")
        await sourceGate.release()
        await openTask.value

        let editor = try XCTUnwrap(profileVM.activeAvatarEditor)
        XCTAssertTrue(profileVM.hasUnsavedDraft, "hasUnsavedDraft must be true while avatar editor is open")

        let saveTask = Task { @MainActor in
            await editor.save()
        }
        await saveGate.waitUntilEntered()
        XCTAssertTrue(editor.isSaving)

        window.frame = CGRect(x: 0, y: 0, width: 466, height: 678)
        controller.traitOverrides.horizontalSizeClass = .compact
        window.setNeedsLayout()
        window.layoutIfNeeded()

        let keptProfileOnFold = await ProfileFixtureHelper.waitUntil(timeout: 2.0) {
            router.path(for: .account) == [.profile]
        }
        XCTAssertTrue(keptProfileOnFold, "Folding phone two-pane while avatar editor is saving must push .profile")
        XCTAssertEqual(accountVM.existingProfileViewModel()?.activeAvatarEditor?.id, editor.id)
        XCTAssertTrue(editor.isSaving)

        await saveGate.release()
        await saveTask.value

        let uncertainStack = AccountTestFactory.makeContractStack(
            initialTokens: AccountTestFactory.sampleTokens()
        ) { transport in
            let failGet = LockedBool(false)
            transport.register(method: .get, path: "/api/v1/me/profile") { _ in
                if failGet.value { throw URLError(.notConnectedToInternet) }
                return ContractFakeTransport.jsonResponse(statusCode: 200, data: profileData)
            }
            transport.register(method: .get, path: "/api/v1/me/avatar/source/00000000-0000-7000-8000-000000000002") { _ in
                failGet.set(true)
                return (
                    HTTPResponse(status: .ok, headerFields: [.contentType: "image/png"]),
                    HTTPBody(sourcePNG)
                )
            }
            transport.register(method: .put, path: "/api/v1/me/avatar/focus") { _ in
                throw URLError(.networkConnectionLost)
            }
        }
        defer { UserDefaults(suiteName: uncertainStack.defaultsSuiteName)?.removePersistentDomain(forName: uncertainStack.defaultsSuiteName) }

        let uncertainAccountVM = AccountViewModel(
            sessionStore: uncertainStack.sessionStore,
            biometricManager: uncertainStack.biometricManager
        )
        await uncertainAccountVM.loadProfile()
        let uncertainProfileVM = uncertainAccountVM.ensureProfileViewModel()
        await uncertainProfileVM.beginAdjustAvatar(locale: .vi)
        let uncertainEditor = try XCTUnwrap(uncertainProfileVM.activeAvatarEditor)
        await uncertainEditor.save()
        uncertainEditor.cancel()

        XCTAssertTrue(uncertainProfileVM.isAvatarUncertain)
        XCTAssertTrue(uncertainProfileVM.hasUnsavedDraft, "hasUnsavedDraft must be true while avatar state is uncertain")
    }

    func testSave409AvatarChangedWhenProfileReloadFailsMarksUncertainWithRetryAndRestoresNewAvatar() async throws {
        let initialData = try ContractFixtureLoader.loadApiFixture("me-profile-200-with-avatar-source.json")
        let changed409 = try ContractFixtureLoader.loadApiFixture("me-avatar-focus-409-changed.json")
        let replacedProfileData = try ProfileFixtureHelper.mutateJSON("me-profile-200-with-avatar-source.json") { dict in
            dict["avatarAssetId"] = "00000000-0000-7000-8000-000000000051"
            dict["avatarUrl"] = "/api/v1/avatars/00000000-0000-7000-8000-000000000051"
            dict["avatarSourceUrl"] = "/api/v1/me/avatar/source/00000000-0000-7000-8000-000000000052"
        }
        let sourcePNG = try ProfileFixtureHelper.makeSamplePNG(width: 200, height: 400)

        let profileMode = LockedString("initial")
        let stack = AccountTestFactory.makeContractStack(
            initialTokens: AccountTestFactory.sampleTokens()
        ) { transport in
            transport.register(method: .get, path: "/api/v1/me/profile") { _ in
                switch profileMode.value {
                case "initial":
                    return ContractFakeTransport.jsonResponse(statusCode: 200, data: initialData)
                case "fail":
                    throw URLError(.notConnectedToInternet)
                default:
                    return ContractFakeTransport.jsonResponse(statusCode: 200, data: replacedProfileData)
                }
            }
            transport.register(method: .get, path: "/api/v1/me/avatar/source/00000000-0000-7000-8000-000000000002") { _ in
                (
                    HTTPResponse(status: .ok, headerFields: [.contentType: "image/png"]),
                    HTTPBody(sourcePNG)
                )
            }
            transport.registerJSON(method: .put, path: "/api/v1/me/avatar/focus", statusCode: 409, data: changed409)
        }
        defer { UserDefaults(suiteName: stack.defaultsSuiteName)?.removePersistentDomain(forName: stack.defaultsSuiteName) }

        let accountVM = AccountViewModel(sessionStore: stack.sessionStore, biometricManager: stack.biometricManager)
        await accountVM.loadProfile()
        let profileVM = accountVM.ensureProfileViewModel()
        await profileVM.beginAdjustAvatar(locale: .vi)
        let editor = try XCTUnwrap(profileVM.activeAvatarEditor)

        profileMode.set("fail")
        await editor.save()

        XCTAssertNil(profileVM.activeAvatarEditor)
        XCTAssertTrue(profileVM.isAvatarUncertain, "409 AVATAR_CHANGED with failed profile reload must mark avatar uncertain")
        XCTAssertEqual(profileVM.avatarNotice?.messageKey, "account.profile.avatar.editor.avatarChanged")
        XCTAssertEqual(profileVM.avatarNotice?.action, .retryRefreshProfile, "Must provide Retry action to reload current profile")

        let staleProfile = try XCTUnwrap(profileVM.profile)
        XCTAssertFalse(profileVM.canShowAdjustAvatarButton(for: staleProfile))
        XCTAssertFalse(profileVM.canShowRemoveAvatarButton(for: staleProfile))

        let view = NavigationStack {
            ProfileView(viewModel: profileVM, preferences: stack.preferences)
        }
        .environment(\.brandPalette, .defaultLight)
        .environment(\.statusPalette, .light)

        let (window, controller) = ProfileFixtureHelper.host(
            view,
            size: CGSize(width: 390, height: 1000),
            sizeClass: .compact,
            themeMode: .light
        )
        defer { ProfileFixtureHelper.teardown(window) }

        let ids = ProfileFixtureHelper.collectAccessibilityIdentifiers(in: controller.view)
        XCTAssertTrue(ids.contains("profile.avatar.uncertain"))
        XCTAssertFalse(ids.contains("profile.avatar.image"))
        XCTAssertFalse(ids.contains("profile.avatar.adjustButton"))
        XCTAssertFalse(ids.contains("profile.avatar.removeButton"))
        XCTAssertTrue(ids.contains("profile.avatar.noticeRetryButton"))

        profileMode.set("replaced")
        await profileVM.handleAvatarNoticeAction(.retryRefreshProfile, locale: .vi)

        XCTAssertFalse(profileVM.isAvatarUncertain)
        XCTAssertNil(profileVM.avatarNotice)
        let restored = try XCTUnwrap(profileVM.profile)
        XCTAssertEqual(restored.avatarAssetId, "00000000-0000-7000-8000-000000000051")
        XCTAssertTrue(profileVM.canShowAdjustAvatarButton(for: restored))
        XCTAssertTrue(profileVM.canShowRemoveAvatarButton(for: restored))
    }
}

private final class LockedBool: @unchecked Sendable {
    private let lock = NSLock()
    private var _value: Bool
    init(_ value: Bool) { self._value = value }
    var value: Bool { lock.lock(); defer { lock.unlock() }; return _value }
    func set(_ next: Bool) { lock.lock(); _value = next; lock.unlock() }
}

private final class LockedString: @unchecked Sendable {
    private let lock = NSLock()
    private var _value: String
    init(_ value: String) { self._value = value }
    var value: String { lock.lock(); defer { lock.unlock() }; return _value }
    func set(_ next: String) { lock.lock(); _value = next; lock.unlock() }
}
