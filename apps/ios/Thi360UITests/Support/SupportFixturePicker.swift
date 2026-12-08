import XCTest

enum SupportFixturePicker {
    static let filename = "UNI3010-proof.pdf"
    private static let stem = "UNI3010-proof"
    private static let localFolder = "DOC.browsingRoot Source: com.apple.FileProvider.LocalStorage, Title: UNI3010 Files"

    // Files may expose the name alone as a child and the type/date/size on its cell.
    // Match the document row, never a child label, a prefix or an arbitrary first file.
    static func isFixture(identifier: String, label: String) -> Bool {
        let representations = [identifier, label].map {
            $0.components(separatedBy: ",").map { $0.trimmingCharacters(in: .whitespacesAndNewlines) }
        }
        let pdfTypes = ["pdf", "pdf document", "tài liệu pdf"]
        var proved = false
        for fields in representations {
            guard let name = fields.first, name == stem || name == filename else { continue }
            if fields.count == 1 {
                if name == filename { proved = true }
            } else if pdfTypes.contains(fields[1].lowercased()) {
                proved = true
            } else if fields[1].first?.isLetter == true {
                // An explicit non-PDF type (including folders) contradicts the extension.
                return false
            } else if name == filename {
                proved = true
            }
        }
        return proved
    }

    static func unique<T>(_ items: [T]) -> T? { items.count == 1 ? items.first : nil }

    @MainActor static func select(in app: XCUIApplication, expected: String, timeout: TimeInterval) throws {
        guard expected == filename else { return XCTFail("Unexpected staged fixture name") }
        // In Recents, some Files versions omit the Browse View wrapper entirely.
        let filesSurface = app.otherElements.matching(NSPredicate(format: "identifier == %@ OR identifier BEGINSWITH %@",
            "Browse View (Picker)", "DOC.browsingRoot Source: ")).firstMatch
        guard filesSurface.waitForExistence(timeout: timeout) else { return XCTFail("Files picker did not appear") }

        let folder = app.otherElements.matching(identifier: localFolder).firstMatch
        let namedFileView = folder.collectionViews.matching(identifier: "File View").firstMatch
        let locations = ["On My iPhone", "On My iPad", "Trên iPhone", "Trên iPad", "Trên iPhone của tôi", "Trên iPad của tôi"]
        let localTitles = locations.map { "DOC.browsingRoot Source: com.apple.FileProvider.LocalStorage, Title: " + $0 }
        let localRoot = app.otherElements.matching(NSPredicate(format: "identifier IN %@", localTitles)).firstMatch
        let localFiles = localRoot.collectionViews.matching(identifier: "File View").firstMatch
        let localCells = app.cells.matching(NSPredicate(format: "identifier IN %@ OR (identifier BEGINSWITH %@ AND label IN %@)",
            locations.map { "DOC.sidebar.item." + $0 }, "DOC.sidebar.item.", locations))
        // Files places its mode buttons beside the content root on some devices.
        let browseButtons = app.buttons.matching(NSPredicate(format: "label IN %@", ["Browse", "Duyệt"]))
        let recents = app.otherElements.matching(NSPredicate(format: "identifier BEGINSWITH %@",
            "DOC.browsingRoot Source: com.apple.DocumentManager.RecentDocuments,")).firstMatch

        func available(_ query: XCUIElementQuery) -> XCUIElement? {
            unique(query.allElementsBoundByAccessibilityElement.filter { $0.isHittable })
        }
        func wait(until ready: () -> Bool) -> Bool {
            let deadline = Date().addingTimeInterval(timeout)
            repeat {
                if ready() { return true }
                Thread.sleep(forTimeInterval: 0.2)
            } while Date() < deadline
            return false
        }
        let isPad = UIDevice.current.userInterfaceIdiom == .pad
        // Use the destination type, not the display size or the simulator's editable name.
        let environment = ProcessInfo.processInfo.environment
        let advertisedType = environment["SIMULATOR_VERSION_INFO"]?.components(separatedBy: " - ").last
        let duoType = "com.apple.CoreSimulator.SimDeviceType.iPhone-Duo"
        let hasType = advertisedType?.hasPrefix("DeviceType: ") == true
        let isDuo = UIDevice.current.userInterfaceIdiom == .phone && (hasType
            ? advertisedType == "DeviceType: iPhone Duo" : environment["HT_PICKER_DEVICE_TYPE"] == duoType)
        // On iPad the detail pane can update while Files still exposes its local-device root.
        // A title alone (or a matching file in another provider) does not identify this folder.
        func destination() -> XCUIElement? {
            if namedFileView.exists { return namedFileView }
            if isDuo {
                guard localFiles.exists else { return nil }
                // Files may keep the local-device root while drawing the restored folder’s title as a menu button.
                let titles = localRoot.buttons.matching(NSPredicate(format: "label IN %@",
                    ["UNI3010 Files, Actions Menu", "UNI3010 Files, Menu Tác vụ"]))
                guard titles.count == 1, titles.element.exists else { return nil }
            } else {
                guard isPad && localFiles.exists else { return nil }
                let titles = app.navigationBars.matching(identifier: "UNI3010 Files")
                // The split-view navigation bar keeps the local-device name on its root.
                // Files exposes the displayed folder as the title's Actions Menu button.
                let ipadRoot = localRoot.identifier == "DOC.browsingRoot Source: com.apple.FileProvider.LocalStorage, Title: On My iPad"
                let folderTitle = localRoot.navigationBars.matching(identifier: "FullDocumentManagerViewControllerNavigationBar")
                    .buttons.matching(NSPredicate(format: "label == %@", "UNI3010 Files, Actions Menu"))
                guard (titles.count == 1 && titles.element.exists) ||
                        (ipadRoot && folderTitle.count == 1 && folderTitle.element.isHittable) else { return nil }
            }
            let docs = localFiles.cells.allElementsBoundByAccessibilityElement.filter {
                isFixture(identifier: $0.identifier, label: $0.label)
            }
            return unique(docs) == nil ? nil : localFiles
        }
        func locationVisible() -> Bool { destination() != nil || localFiles.exists || available(localCells) != nil }

        if !locationVisible() {
            guard wait(until: { locationVisible() || available(browseButtons) != nil }) else {
                return XCTFail("Files showed neither Browse nor local storage")
            }
            if !locationVisible() {
                let browse = try XCTUnwrap(available(browseButtons), "Expected one hittable Files Browse button")
                browse.tap()
                guard wait(until: { !recents.exists && locationVisible() }) else {
                    return XCTFail("Browse did not leave Recents for a local location or the Locations list")
                }
            }
        }
        if destination() == nil && !localFiles.exists {
            let local = try XCTUnwrap(available(localCells), "Expected one local device in Files Locations")
            local.tap()
            guard wait(until: { !recents.exists && (localFiles.exists || ((isPad || isDuo) && destination() != nil)) }) else {
                return XCTFail("Local storage did not open after selecting the device")
            }
        }
        var lastTotal = 0
        var lastHittable = 0
        var lastQueryAt: TimeInterval?
        func recordFolderFailure(_ stage: String) {
            XCTContext.runActivity(named: "Files folder: " + stage) { activity in
                // The system picker can cover the app even when the app AX tree still shows Account.
                let screenAt = Date().timeIntervalSince1970
                let screen = XCTAttachment(screenshot: XCUIScreen.main.screenshot())
                screen.name = "files-folder-" + stage + "-screen"
                screen.lifetime = .keepAlways
                activity.add(screen)
                var facts: [String: Any] = [
                    "stage": stage, "screenAt": screenAt,
                    "localRootExists": localRoot.exists, "localFilesExists": localFiles.exists,
                    "expectedFolderExists": folder.exists, "expectedFileViewExists": namedFileView.exists,
                    "lastExactTextCount": lastTotal, "lastHittableExactTextCount": lastHittable
                ]
                if let lastQueryAt { facts["lastQueryAt"] = lastQueryAt }
                var rows: [[String: Any]] = []
                func inspect(_ node: XCUIElementSnapshot) {
                    let fields = [node.label, node.identifier]
                    // Classify only the known fixture name. Do not retain other Files names.
                    let exact = fields.contains("UNI3010 Files")
                    let metadata = fields.contains { $0.hasPrefix("UNI3010 Files,") }
                    if exact || metadata {
                        rows.append(["type": node.elementType.rawValue, "exact": exact,
                                     "exactLabel": node.label == "UNI3010 Files",
                                     "exactIdentifier": node.identifier == "UNI3010 Files",
                                     "hasMetadata": metadata, "enabled": node.isEnabled,
                                     "frame": String(describing: node.frame)])
                    }
                    for child in node.children { inspect(child) }
                }
                // One snapshot scoped to the local provider; a disappearing view is not an empty listing.
                facts["snapshotAt"] = Date().timeIntervalSince1970
                if localFiles.exists, let snapshot = try? localFiles.snapshot() {
                    inspect(snapshot)
                    facts["localSnapshotRead"] = true
                    facts["fixtureRows"] = rows
                } else {
                    facts["localSnapshotRead"] = false
                }
                if let data = try? JSONSerialization.data(withJSONObject: facts, options: [.sortedKeys]) {
                    let query = XCTAttachment(data: data, uniformTypeIdentifier: "public.json")
                    query.name = "files-folder-" + stage + "-query"
                    query.lifetime = .keepAlways
                    activity.add(query)
                }
            }
        }
        var fileView: XCUIElement
        if isPad || isDuo {
            // Files may restore the last folder after the local-device listing has appeared.
            // Re-evaluate the destination on every poll and immediately before tapping a link.
            let links = localFiles.staticTexts.matching(NSPredicate(format: "label == %@", "UNI3010 Files"))
            var tappedFolder = false
            var opened: XCUIElement?
            guard wait(until: {
                if let view = destination() { opened = view; return true }
                guard !tappedFolder, localFiles.exists else { return false }
                let elements = links.allElementsBoundByAccessibilityElement
                let hittable = elements.filter { $0.isHittable }
                lastTotal = elements.count
                lastHittable = hittable.count
                lastQueryAt = Date().timeIntervalSince1970
                guard unique(hittable) != nil, let link = available(links) else { return false }
                if let view = destination() { opened = view; return true }
                guard link.exists && link.isHittable else { return false }
                tappedFolder = true
                link.tap()
                return false
            }), let selected = opened else {
                recordFolderFailure(tappedFolder ? "did-not-open" : "unreachable")
                return XCTFail("Expected the UNI3010 Files collection in local storage")
            }
            fileView = selected
        } else {
            if !namedFileView.exists {
                let links = localFiles.staticTexts.matching(NSPredicate(format: "label == %@", "UNI3010 Files"))
                guard wait(until: {
                    let elements = links.allElementsBoundByAccessibilityElement
                    let hittable = elements.filter { $0.isHittable }
                    lastTotal = elements.count
                    lastHittable = hittable.count
                    lastQueryAt = Date().timeIntervalSince1970
                    return unique(hittable) != nil
                }) else {
                    recordFolderFailure("unreachable")
                    return XCTFail("Expected one UNI3010 Files folder in local storage")
                }
                guard let ready = available(links) else {
                    recordFolderFailure("changed-before-tap")
                    return XCTFail("The unique local fixture folder changed before tap")
                }
                ready.tap()
            }
            guard namedFileView.waitForExistence(timeout: timeout) else {
                recordFolderFailure("did-not-open")
                return XCTFail("The selected local fixture folder did not show its Files collection")
            }
            fileView = namedFileView
        }
        func matchingCells() -> [XCUIElement] {
            fileView.cells.allElementsBoundByAccessibilityElement.filter { isFixture(identifier: $0.identifier, label: $0.label) }
        }
        func exactFile() throws -> XCUIElement {
            var matches: [XCUIElement] = []
            _ = wait(until: { matches = matchingCells(); return !matches.isEmpty })
            return try XCTUnwrap(unique(matches), "Expected exactly one staged PDF, found " + String(matches.count))
        }
        var file = try exactFile()
        // A tall Files icon tile can extend below both the document viewport and
        // the bottom bar at AX XXXL. List mode keeps the same directory and text size.
        // The Duo cover places its view menu on the side rail, named for the current mode.
        let iconMenus = app.buttons.matching(NSPredicate(format: "identifier IN %@",
            ["OverflowBarButtonItem", "DOC.itemCollectionMenuButton.Icons", "DOC.itemCollectionMenuButton.Biểu tượng"]))
        let modeButton: XCUIElement?
        if isDuo {
            // A restored folder may expose the rail in a later AX snapshot than the PDF row.
            // Wait for one actual mode control on a tall, clipped icon. Tapping the default
            // thumbnail hit point while no mode control is visible does not select the PDF.
            let visible = fileView.frame.intersection(app.frame)
            let clippedIcon = file.frame.height > file.frame.width && file.frame.maxY > visible.maxY
            if file.frame.height > file.frame.width && (clippedIcon || available(iconMenus) != nil) {
                func modeTrigger() -> XCUIElement? {
                    let rail = app.buttons.matching(NSPredicate(format: "identifier IN %@",
                        ["DOC.itemCollectionMenuButton.Icons", "DOC.itemCollectionMenuButton.Biểu tượng"]))
                    if rail.count == 1, rail.element.exists, rail.element.isHittable { return rail.element }
                    return available(iconMenus)
                }
                guard wait(until: { modeTrigger() != nil }),
                      let trigger = modeTrigger() else { return XCTFail("The clipped PDF tile has no reachable Files view menu") }
                modeButton = trigger
            } else {
                modeButton = nil
            }
        } else {
            modeButton = file.frame.height > file.frame.width ? available(iconMenus) : nil
        }
        if let more = modeButton {
            more.tap()
            let lists = app.buttons.matching(NSPredicate(format: "label IN %@", ["List", "Danh sách"]))
            guard wait(until: { available(lists) != nil }) else { return XCTFail("Files did not offer List view") }
            try XCTUnwrap(available(lists)).tap()
            guard wait(until: {
                if isDuo {
                    guard let view = destination(), view.value as? String == "List Mode" else { return false }
                    let items = view.cells.allElementsBoundByAccessibilityElement.filter {
                        isFixture(identifier: $0.identifier, label: $0.label)
                    }
                    guard unique(items) != nil else { return false }
                    fileView = view
                } else {
                    if !isPad { return fileView.exists && available(lists) == nil }
                    guard let refreshed = destination() else { return false }
                    // In the iPad split view the closed menu's trigger itself is named "List".
                    // Match the local file collection and its actual mode, not that trigger's absence.
                    let listApplied = refreshed.value as? String == "List Mode"
                    let listTrigger = app.navigationBars.matching(identifier: "FullDocumentManagerViewControllerNavigationBar")
                        .buttons.matching(identifier: "DOC.itemCollectionMenuButton.List")
                    let isIPadList = UIDevice.current.userInterfaceIdiom == .pad &&
                        listApplied && listTrigger.count == 1 && listTrigger.element.isHittable
                    guard isIPadList || available(lists) == nil else { return false }
                    fileView = refreshed
                }
                return true
            }) else {
                return XCTFail("Files did not return to the fixture folder after changing view")
            }
            file = try exactFile()
        }
        // Files can expose a row wider than the sheet. In its List representation the row
        // has no valid AX activation point, even while its exact filename is visibly drawn.
        if UIDevice.current.userInterfaceIdiom == .pad && fileView.value as? String == "List Mode" {
            let labels = file.staticTexts.matching(NSPredicate(format: "label IN %@", [stem, filename]))
            let name = try XCTUnwrap(unique(labels.allElementsBoundByAccessibilityElement),
                                     "Expected one filename label inside the selected local PDF row")
            let viewport = fileView.frame.intersection(app.frame)
            let target = name.frame.intersection(file.frame).intersection(viewport)
            guard !target.isNull && target.width > 2 && target.height > 2 else {
                return XCTFail("Exact filename is outside the visible local PDF row")
            }
            let screen = app.frame
            let delta = CGVector(dx: target.midX - screen.minX, dy: target.midY - screen.minY)
            XCTContext.runActivity(named: "Tap visible filename of the unique local PDF row") { _ in
                app.coordinate(withNormalizedOffset: .zero).withOffset(delta).tap()
            }
        } else {
            for _ in 0..<4 where !file.wait(for: \.isHittable, toEqual: true, timeout: 1) {
                if file.frame.midY < fileView.frame.midY { fileView.swipeDown() } else { fileView.swipeUp() }
                file = try exactFile()
            }
            guard file.isHittable else { return XCTFail("The unique fixture PDF is not reachable in Files") }
            file.tap()
        }
        let confirm = app.buttons.matching(NSPredicate(format: "label IN %@", ["Open", "Mở"]))
        if !fileView.waitForNonExistence(timeout: 2), let open = available(confirm) { open.tap() }
        guard fileView.waitForNonExistence(timeout: timeout) else { return XCTFail("Files did not return the fixture PDF") }
    }
}
