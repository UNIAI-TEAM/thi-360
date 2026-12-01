import Foundation
import XCTest
@testable import Thi360

@MainActor
final class MoreExamsLinkTests: XCTestCase {
    private let demoWebBaseURL = URL(string: "https://thi360.zone17.click")!

    private final class RecordingOpener {
        var opened: [URL] = []
        var answer = true

        func open(_ url: URL) async -> Bool {
            opened.append(url)
            return answer
        }
    }

    private func makeLink(
        opener: RecordingOpener,
        isOnline: Bool = true,
        clock: MyExamsManualClock = MyExamsManualClock()
    ) -> MoreExamsLink {
        MoreExamsLink(
            webBaseURL: demoWebBaseURL,
            debouncer: MyExamsNavigationDebouncer(clock: clock),
            isOnline: { isOnline },
            open: opener.open
        )
    }

    func testCatalogURLIsWebBaseURLWithExamsAnchorAndNoQuery() {
        XCTAssertEqual(
            MoreExamsLink.catalogURL(webBaseURL: demoWebBaseURL).absoluteString,
            "https://thi360.zone17.click/#exams"
        )
        XCTAssertEqual(
            MoreExamsLink.catalogURL(webBaseURL: URL(string: "http://localhost:3000/")!).absoluteString,
            "http://localhost:3000/#exams"
        )
    }

    func testTapOpensWebCatalogOnceInExternalBrowser() async {
        let opener = RecordingOpener()
        let link = makeLink(opener: opener)

        let result = await link.tap()

        XCTAssertEqual(result, .opened)
        XCTAssertEqual(opener.opened, [URL(string: "https://thi360.zone17.click/#exams")!])
        XCTAssertNil(URLComponents(url: opener.opened[0], resolvingAgainstBaseURL: false)?.query)
        XCTAssertNil(result.noticeKey)
    }

    func testOfflineDoesNotOpenAndReportsOffline() async {
        let opener = RecordingOpener()
        let link = makeLink(opener: opener, isOnline: false)

        let result = await link.tap()

        XCTAssertEqual(result, .offline)
        XCTAssertTrue(opener.opened.isEmpty)
        XCTAssertEqual(result.noticeKey, "home.moreExams.offline")
    }

    func testSystemRefusalReportsOpenFailed() async {
        let opener = RecordingOpener()
        opener.answer = false
        let link = makeLink(opener: opener)

        let result = await link.tap()

        XCTAssertEqual(result, .openFailed)
        XCTAssertEqual(result.noticeKey, "home.moreExams.openFailed")
    }

    func testRapidDoubleTapOpensOnce() async {
        let opener = RecordingOpener()
        let clock = MyExamsManualClock()
        let link = makeLink(opener: opener, clock: clock)

        _ = await link.tap()
        clock.advance(by: 0.2)
        let second = await link.tap()

        XCTAssertEqual(second, .ignored)
        XCTAssertEqual(opener.opened.count, 1)

        clock.advance(by: 1.0)
        _ = await link.tap()
        XCTAssertEqual(opener.opened.count, 2)
    }

    func testScreenLinkUsesInjectedOpenerAndStaysOnMyExams() async {
        let opener = RecordingOpener()
        let router = AppRouter(initialDestination: .myExams)
        let feed = MyExamsFeed(
            accountId: "acc-more",
            api: PreviewEmptyMyExamsAPI(),
            clock: MyExamsManualClock(),
            retrySleeper: RecordingRetrySleeper()
        )
        let screen = MyExamsScreen(
            feed: feed,
            router: router,
            locale: .vi,
            showsBrandHeader: false,
            webBaseURL: demoWebBaseURL,
            openExternalURL: opener.open
        )

        let result = await screen.moreExamsLink(isOnline: { true }).tap()

        XCTAssertEqual(result, .opened)
        XCTAssertEqual(opener.opened, [URL(string: "https://thi360.zone17.click/#exams")!])
        XCTAssertEqual(router.selectedDestination, .myExams)
        XCTAssertEqual(router.path(for: .myExams), [])
    }

    func testButtonAppearsInEmptyStateAndAfterLastGroupOnly() throws {
        let bundleRef = try MyExamsTestFixtures.cloneBundleRefTemplate(bundleId: "bundle-x", code: "BX-100", name: "Bộ đề X")
        let bundledJSON = try MyExamsTestFixtures.cloneMyExamCardJSON(templateState: "CAN_START") { item in
            item["code"] = "EXAM-B"
            item["bundles"] = [bundleRef]
        }
        let standaloneJSON = try MyExamsTestFixtures.cloneMyExamCardJSON(templateState: "CAN_START") { item in
            item["code"] = "EXAM-S"
            item["bundles"] = []
        }
        let cards = try MyExamsTestFixtures.decodeMyExamCards(
            from: try MyExamsTestFixtures.makeMyExamsPayload(items: [bundledJSON, standaloneJSON])
        )
        let router = AppRouter(initialDestination: .myExams)
        let feed = MyExamsFeed(accountId: "acc-more", api: PreviewEmptyMyExamsAPI(), clock: MyExamsManualClock())
        let removedTexts: Set<String> = ["Khám phá bài thi", "Xem bộ đề", "Explore exams", "View bundle"]

        for locale in [AppLocale.vi, .en] {
            let screen = MyExamsScreen(feed: feed, router: router, locale: locale, showsBrandHeader: false)
            let action = MyExamsStrings.text("home.moreExams.action", locale: locale)

            feed.setLoadedStateForTesting(items: cards, lastLoadedAt: nil, stale: true)
            let loaded = screen.renderedStrings
            XCTAssertEqual(loaded.last, action)
            XCTAssertEqual(loaded.filter { $0 == action }.count, 1)
            XCTAssertTrue(removedTexts.isDisjoint(with: loaded))

            feed.setLoadedStateForTesting(items: [], lastLoadedAt: nil, stale: false)
            let empty = screen.renderedStrings
            XCTAssertTrue(empty.contains(action))
            XCTAssertTrue(empty.contains(MyExamsStrings.text("home.emptyDescription", locale: locale)))
            XCTAssertTrue(removedTexts.isDisjoint(with: empty))

            feed.setFailedStateForTesting(kind: .server)
            XCTAssertFalse(screen.renderedStrings.contains(action))
        }
        XCTAssertEqual(
            MyExamsStrings.text("home.emptyDescription", locale: .vi),
            "Bài thi bạn đã mua và bài được giao theo lớp sẽ hiện ở đây."
        )
        XCTAssertEqual(
            MyExamsStrings.text("home.emptyDescription", locale: .en),
            "Exams you have purchased and exams assigned by your class will appear here."
        )
    }

    func testMessagesExistInBothLanguages() {
        let expected: [String: (vi: String, en: String)] = [
            "home.moreExams.action": ("Xem thêm bài thi", "See more exams"),
            "home.moreExams.accessibilityLabel": (
                "Xem thêm bài thi trên web Thi360, mở trong trình duyệt",
                "See more exams on the Thi360 website, opens in your browser"
            ),
            "home.moreExams.offline": (
                "Không có kết nối mạng. Kiểm tra kết nối rồi thử lại.",
                "No internet connection. Check your connection and try again."
            ),
            "home.moreExams.openFailed": (
                "Không mở được trình duyệt. Vui lòng thử lại.",
                "Couldn't open your browser. Please try again."
            )
        ]
        for (key, texts) in expected {
            XCTAssertEqual(MyExamsStrings.text(key, locale: .vi), texts.vi, key)
            XCTAssertEqual(MyExamsStrings.text(key, locale: .en), texts.en, key)
        }
    }

    private func tapEmptyStateButton(
        isOnline: Bool,
        opener: RecordingOpener,
        usesDefaultWebBaseURL: Bool = false
    ) async throws -> String? {
        let feed = MyExamsFeed(accountId: "acc-more", api: PreviewEmptyMyExamsAPI(), clock: MyExamsManualClock())
        await feed.loadOnAppear()
        XCTAssertEqual(feed.loadState, .empty)
        var screen = MyExamsScreen(
            feed: feed,
            router: AppRouter(initialDestination: .myExams),
            locale: .vi,
            showsBrandHeader: false,
            openExternalURL: opener.open
        )
        if !usesDefaultWebBaseURL {
            screen.webBaseURL = demoWebBaseURL
        }
        let monitor = ConnectivityMonitor(initialIsOnline: isOnline, observer: StubNetworkPathObserver(), autoStart: false)
        let inspector = QuestionInspectionSink()
        let (window, _) = HostedViewInspector.host(
            screen
                .environment(\.brandPalette, .defaultLight)
                .environment(\.statusPalette, .light)
                .environment(\.connectivityMonitor, monitor)
                .environment(\.questionInspector, inspector),
            settleSeconds: 0.12
        )
        defer { window.isHidden = true }

        let buttonID = "myExams.empty.moreExamsButton"
        XCTAssertEqual(inspector.nodes[buttonID]?.isButton, true, "Empty state must render the See more exams button")
        XCTAssertTrue(inspector.performAction(for: buttonID))
        try await MyExamsTestStackFactory.waitUntil(window: window) {
            !opener.opened.isEmpty || inspector.nodes["\(buttonID).notice"] != nil
        }
        HostedViewInspector.settle(window: window, seconds: 0.08)
        return inspector.nodes["\(buttonID).notice"]?.label
    }

    func testEmptyStateButtonOfflineShowsOfflineNoticeWithoutOpening() async throws {
        let opener = RecordingOpener()

        let notice = try await tapEmptyStateButton(isOnline: false, opener: opener)

        XCTAssertEqual(notice, "Không có kết nối mạng. Kiểm tra kết nối rồi thử lại.")
        XCTAssertTrue(opener.opened.isEmpty)
    }

    func testEmptyStateButtonSystemRefusalShowsOpenFailedNotice() async throws {
        let opener = RecordingOpener()
        opener.answer = false

        let notice = try await tapEmptyStateButton(isOnline: true, opener: opener)

        XCTAssertEqual(notice, "Không mở được trình duyệt. Vui lòng thử lại.")
        XCTAssertEqual(opener.opened.count, 1)
    }

    func testEmptyStateButtonOnlineOpensWebCatalogOnceWithoutNotice() async throws {
        let opener = RecordingOpener()

        let notice = try await tapEmptyStateButton(isOnline: true, opener: opener)

        XCTAssertNil(notice)
        XCTAssertEqual(opener.opened, [URL(string: "https://thi360.zone17.click/#exams")!])
    }

    func testEmptyStateButtonOpensConfiguredWebCatalogByDefault() async throws {
        let configured = try XCTUnwrap(Bundle.main.object(forInfoDictionaryKey: "THI360_WEB_BASE_URL") as? String)
        let opener = RecordingOpener()

        _ = try await tapEmptyStateButton(isOnline: true, opener: opener, usesDefaultWebBaseURL: true)

        XCTAssertEqual(opener.opened.map(\.absoluteString), ["\(configured)/#exams"])
    }
}
