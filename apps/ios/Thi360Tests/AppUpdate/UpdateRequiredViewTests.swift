import SwiftUI
import UIKit
import XCTest
@testable import Thi360

@MainActor
final class UpdateRequiredViewTests: XCTestCase {
    func testRequiredViewCopyTouchTargetsAndNoUnderlyingShellControlsAcrossLocalesThemesAndDevices() throws {
        struct DeviceSpec {
            let name: String
            let size: CGSize
            let sizeClass: UIUserInterfaceSizeClass
            let idiom: UIUserInterfaceIdiom
        }

        let devices: [DeviceSpec] = [
            DeviceSpec(name: "iphone", size: CGSize(width: 390, height: 844), sizeClass: .compact, idiom: .phone),
            DeviceSpec(name: "ipad", size: CGSize(width: 1180, height: 820), sizeClass: .regular, idiom: .pad),
            DeviceSpec(name: "duo", size: CGSize(width: 951, height: 669), sizeClass: .regular, idiom: .phone)
        ]

        let captureDir = ProcessInfo.processInfo.environment["THI360_CAPTURE_UPDATE_EVIDENCE_DIR"]

        for locale in [AppLocale.vi, AppLocale.en] {
            for mode in [ThemeMode.light, ThemeMode.dark] {
                for device in devices {
                    let suite = "vn.unicom.thi360.tests.appupdate.view.\(UUID().uuidString)"
                    let defaults = UserDefaults(suiteName: suite)!
                    defer { defaults.removePersistentDomain(forName: suite) }

                    let preferences = AppPreferences(userDefaults: defaults)
                    preferences.locale = locale
                    preferences.themeMode = mode

                    let router = AppRouter(initialDestination: .myExams)
                    let gateway = StubAppVersionPolicyGateway(
                        policy: AppVersionPolicy(minimumBuild: 202612150000, recommendedBuild: 202612150100)
                    )
                    let controller = AppUpdateController(
                        gateway: gateway,
                        buildInfo: AppUpdateBuildInfo(buildNumber: 202612141332, isDebugBuild: false),
                        snoozeStore: InMemoryAppUpdateSnoozeStore()
                    )
                    controller.onApiErrorCode("APP_UPDATE_REQUIRED")

                    let storeLauncher = RecordingAppStoreLauncher()
                    let sink = ResultInspectionSink()

                    let rootView = AppRootView(
                        router: router,
                        preferences: preferences,
                        appUpdateController: controller,
                        storeLauncher: storeLauncher,
                        idiomOverride: device.idiom
                    )
                    .environment(\.resultInspector, sink)

                    let (window, hosting) = HostedViewInspector.host(
                        rootView,
                        size: device.size,
                        style: mode == .dark ? .dark : .light,
                        sizeClass: device.sizeClass
                    )
                    defer { window.isHidden = true }

                    let titleNode = try XCTUnwrap(sink.nodes["appUpdate.required.title"])
                    let descNode = try XCTUnwrap(sink.nodes["appUpdate.required.description"])
                    let updateNode = try XCTUnwrap(sink.nodes["appUpdate.required.updateButton"])
                    let resumeNode = try XCTUnwrap(sink.nodes["appUpdate.required.resumeButton"])

                    if locale == .vi {
                        XCTAssertEqual(titleNode.label, "Cập nhật app để tiếp tục nhé")
                        XCTAssertEqual(
                            descNode.label,
                            "Phiên bản bạn đang dùng đã cũ và không còn được hỗ trợ. Cập nhật miễn phí, bài làm và tài khoản của bạn vẫn được giữ nguyên."
                        )
                        XCTAssertEqual(updateNode.label, "Cập nhật")
                        XCTAssertEqual(resumeNode.label, "Làm tiếp bài đang dở")
                    } else {
                        XCTAssertEqual(titleNode.label, "Update the app to continue")
                        XCTAssertEqual(
                            descNode.label,
                            "Your version is out of date and no longer supported. The update is free, and your work and account are kept."
                        )
                        XCTAssertEqual(updateNode.label, "Update")
                        XCTAssertEqual(resumeNode.label, "Continue an unfinished exam")
                    }

                    // Heading sits visually first (above description and buttons), and touch targets >= 44pt.
                    XCTAssertLessThan(titleNode.frame.minY, descNode.frame.minY)
                    XCTAssertLessThan(descNode.frame.maxY, updateNode.frame.minY)
                    XCTAssertGreaterThanOrEqual(updateNode.frame.height, 44)
                    XCTAssertGreaterThanOrEqual(resumeNode.frame.height, 44)

                    // No underlying shell controls (tab bar / sidebar) exist beneath UpdateRequiredView.
                    XCTAssertTrue(
                        RecoveryViewTestHelper.findViews(ofType: UITabBar.self, in: hosting.view).isEmpty,
                        "Underlying tab bar must not exist when UpdateRequiredView is presented"
                    )
                    XCTAssertNil(sink.nodes["appUpdate.recommended.laterButton"])

                    // Tapping Update triggers AppStoreLauncher.
                    XCTAssertTrue(sink.performAction(for: "appUpdate.required.updateButton"))
                    XCTAssertEqual(storeLauncher.openCount, 1)

                    if let captureDir {
                        let shouldCapture = (device.name == "iphone" && ((locale == .vi && mode == .light) || (locale == .en && mode == .dark)))
                            || (device.name != "iphone" && locale == .vi && mode == .light)
                        if shouldCapture {
                            let (_, png) = try HostedViewInspector.renderPNG(window: window, size: device.size)
                            try saveEvidencePNG(
                                png,
                                name: "required-\(device.name)-\(mode.rawValue)-\(locale.rawValue).png",
                                directory: captureDir
                            )
                        }
                    }
                }
            }
        }
    }

    func testRequiredAndRecommendedSupportLargestAccessibilityDynamicTypeWithScroll() throws {
        let captureDir = ProcessInfo.processInfo.environment["THI360_CAPTURE_UPDATE_EVIDENCE_DIR"]

        // 1. UpdateRequiredView at AX5 (accessibilityExtraExtraExtraLarge)
        let requiredSink = ResultInspectionSink()
        let requiredView = UpdateRequiredView(
            locale: .vi,
            onUpdate: {},
            onResumeUnfinishedExam: {}
        )
        .environment(\.brandPalette, .defaultLight)
        .environment(\.resultInspector, requiredSink)

        let (reqWindow, reqHost) = HostedViewInspector.host(
            requiredView,
            size: CGSize(width: 390, height: 844),
            style: .light,
            sizeClass: .compact,
            uiCategory: .accessibilityExtraExtraExtraLarge
        )
        defer { reqWindow.isHidden = true }

        XCTAssertFalse(
            RecoveryViewTestHelper.findViews(ofType: UIScrollView.self, in: reqHost.view).isEmpty,
            "UpdateRequiredView must scroll at largest accessibility Dynamic Type"
        )
        let reqUpdate = try XCTUnwrap(requiredSink.nodes["appUpdate.required.updateButton"])
        let reqResume = try XCTUnwrap(requiredSink.nodes["appUpdate.required.resumeButton"])
        XCTAssertGreaterThanOrEqual(reqUpdate.frame.height, 44)
        XCTAssertGreaterThanOrEqual(reqResume.frame.height, 44)

        if let captureDir {
            let (_, png) = try HostedViewInspector.renderPNG(window: reqWindow, size: CGSize(width: 390, height: 844))
            try saveEvidencePNG(png, name: "required-iphone-ax5-light-vi.png", directory: captureDir)
        }

        // 2. UpdateRecommendedOverlay across light/vi, dark/en, and AX5/light/vi
        for (locale, mode, category, shotName) in [
            (AppLocale.vi, ThemeMode.light, UIContentSizeCategory.large, "recommended-iphone-light-vi.png"),
            (AppLocale.en, ThemeMode.dark, UIContentSizeCategory.large, "recommended-iphone-dark-en.png"),
            (AppLocale.vi, ThemeMode.light, UIContentSizeCategory.accessibilityExtraExtraExtraLarge, "recommended-iphone-ax5-light-vi.png")
        ] {
            let recSink = ResultInspectionSink()
            var didLater = false
            var didUpdate = false
            let recView = ZStack {
                Color.white.ignoresSafeArea()
                UpdateRecommendedOverlay(
                    locale: locale,
                    onUpdate: { didUpdate = true },
                    onLater: { didLater = true }
                )
            }
            .environment(\.brandPalette, mode == .dark ? .defaultDark : .defaultLight)
            .environment(\.resultInspector, recSink)

            let (recWindow, recHost) = HostedViewInspector.host(
                recView,
                size: CGSize(width: 390, height: 844),
                style: mode == .dark ? .dark : .light,
                sizeClass: .compact,
                uiCategory: category
            )
            defer { recWindow.isHidden = true }

            let title = try XCTUnwrap(recSink.nodes["appUpdate.recommended.title"])
            let update = try XCTUnwrap(recSink.nodes["appUpdate.recommended.updateButton"])
            let later = try XCTUnwrap(recSink.nodes["appUpdate.recommended.laterButton"])

            if locale == .vi {
                XCTAssertEqual(title.label, "Đã có phiên bản mới")
                XCTAssertEqual(update.label, "Cập nhật")
                XCTAssertEqual(later.label, "Để sau")
            } else {
                XCTAssertEqual(title.label, "A new version is available")
                XCTAssertEqual(update.label, "Update")
                XCTAssertEqual(later.label, "Later")
            }
            XCTAssertGreaterThanOrEqual(update.frame.height, 44)
            XCTAssertGreaterThanOrEqual(later.frame.height, 44)
            XCTAssertFalse(RecoveryViewTestHelper.findViews(ofType: UIScrollView.self, in: recHost.view).isEmpty)

            XCTAssertTrue(recSink.performAction(for: "appUpdate.recommended.updateButton"))
            XCTAssertTrue(didUpdate)
            XCTAssertTrue(recSink.performAction(for: "appUpdate.recommended.laterButton"))
            XCTAssertTrue(didLater)

            if let captureDir {
                let (_, png) = try HostedViewInspector.renderPNG(window: recWindow, size: CGSize(width: 390, height: 844))
                try saveEvidencePNG(png, name: shotName, directory: captureDir)
            }
        }
    }

    func testResumeListScreenshotsAndAccessibilityForLightDarkAndAX5() throws {
        let captureDir = ProcessInfo.processInfo.environment["THI360_CAPTURE_UPDATE_EVIDENCE_DIR"]

        let items = [
            ResumableAttemptItem(
                attemptId: "11111111-2222-3333-4444-555555555555",
                examName: "Đề luyện thi ĐGNL số 1",
                examCode: "HSA-2026-01",
                examKindName: "ĐGNL HSA",
                isStarting: false
            ),
            ResumableAttemptItem(
                attemptId: "aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee",
                examName: "Đề luyện thi ĐGTD số 2",
                examCode: "TSA-2026-02",
                examKindName: "ĐGTD TSA",
                isStarting: true
            )
        ]

        for (locale, mode, category, showClosed, listState, shotName) in [
            (AppLocale.vi, ThemeMode.light, UIContentSizeCategory.large, false, ResumeAttemptListState.loaded(items), "resume-list-iphone-light-vi.png"),
            (AppLocale.en, ThemeMode.dark, UIContentSizeCategory.large, false, ResumeAttemptListState.loaded(items), "resume-list-iphone-dark-en.png"),
            (AppLocale.vi, ThemeMode.light, UIContentSizeCategory.accessibilityExtraExtraExtraLarge, false, ResumeAttemptListState.loaded(items), "resume-list-iphone-ax5-light-vi.png"),
            (AppLocale.vi, ThemeMode.light, UIContentSizeCategory.accessibilityExtraExtraExtraLarge, true, ResumeAttemptListState.empty, "resume-empty-closed-ax5-light-vi.png")
        ] {
            let sink = ResultInspectionSink()
            let view = ResumeAttemptListView(
                locale: locale,
                listState: listState,
                showClosedNotice: showClosed,
                onBack: {},
                onRetry: {},
                onSelectAttempt: { _ in }
            )
            .environment(\.brandPalette, mode == .dark ? .defaultDark : .defaultLight)
            .environment(\.statusPalette, StatusPalette.forMode(mode))
            .environment(\.resultInspector, sink)

            let (window, host) = HostedViewInspector.host(
                view,
                size: CGSize(width: 390, height: 844),
                style: mode == .dark ? .dark : .light,
                sizeClass: .compact,
                uiCategory: category
            )
            defer { window.isHidden = true }

            let backButton = try XCTUnwrap(sink.nodes["appUpdate.resume.backButton"])
            XCTAssertGreaterThanOrEqual(backButton.frame.height, 44)
            XCTAssertFalse(RecoveryViewTestHelper.findViews(ofType: UIScrollView.self, in: host.view).isEmpty)

            // Verify zero UUID leakage in rendered labels.
            for rendered in sink.allRecordedStrings {
                XCTAssertFalse(rendered.contains("11111111-2222-3333-4444-555555555555"))
                XCTAssertFalse(rendered.contains("aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee"))
            }

            if let captureDir {
                let (_, png) = try HostedViewInspector.renderPNG(window: window, size: CGSize(width: 390, height: 844))
                try saveEvidencePNG(png, name: shotName, directory: captureDir)
            }
        }
    }

    private func saveEvidencePNG(_ data: Data, name: String, directory: String) throws {
        let dirURL = URL(fileURLWithPath: directory, isDirectory: true)
        try FileManager.default.createDirectory(at: dirURL, withIntermediateDirectories: true)
        try data.write(to: dirURL.appendingPathComponent(name), options: .atomic)
    }
}
