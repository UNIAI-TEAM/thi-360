import Foundation
import XCTest
@testable import Thi360

final class StringCatalogParityTests: XCTestCase {
    private struct StringCatalogFile: Decodable {
        let sourceLanguage: String
        let strings: [String: StringEntry]
    }

    private struct StringEntry: Decodable {
        let localizations: [String: LocalizationValue]?
    }

    private struct LocalizationValue: Decodable {
        let stringUnit: StringUnit?
    }

    private struct StringUnit: Decodable {
        let state: String?
        let value: String?
    }

    func testAllStringCatalogsHaveCompleteVietnameseAndEnglishParity() throws {
        let resourcesURL = URL(fileURLWithPath: #filePath)
            .deletingLastPathComponent()
            .deletingLastPathComponent()
            .appendingPathComponent("Thi360/Resources", isDirectory: true)

        let files = try FileManager.default.contentsOfDirectory(
            at: resourcesURL,
            includingPropertiesForKeys: nil
        )
        .filter { $0.pathExtension == "xcstrings" }
        .sorted { $0.lastPathComponent < $1.lastPathComponent }

        XCTAssertFalse(files.isEmpty, "Expected at least one .xcstrings file in \(resourcesURL.path)")
        XCTAssertTrue(
            files.contains { $0.lastPathComponent == "Shell.xcstrings" },
            "Shell.xcstrings must exist"
        )
        XCTAssertTrue(
            files.contains { $0.lastPathComponent == "Auth.xcstrings" },
            "Auth.xcstrings must exist"
        )
        XCTAssertTrue(
            files.contains { $0.lastPathComponent == "Recovery.xcstrings" },
            "Recovery.xcstrings must exist"
        )
        XCTAssertTrue(
            files.contains { $0.lastPathComponent == "Account.xcstrings" },
            "Account.xcstrings must exist"
        )
        XCTAssertTrue(
            files.contains { $0.lastPathComponent == "InfoPlist.xcstrings" },
            "InfoPlist.xcstrings must exist"
        )
        XCTAssertTrue(
            files.contains { $0.lastPathComponent == "Common.xcstrings" },
            "Common.xcstrings must exist"
        )
        XCTAssertTrue(
            files.contains { $0.lastPathComponent == "Legal.xcstrings" },
            "Legal.xcstrings must exist"
        )

        let decoder = JSONDecoder()
        var keyOwners: [String: String] = [:]

        for file in files {
            let data = try Data(contentsOf: file)
            let catalog = try decoder.decode(StringCatalogFile.self, from: data)
            XCTAssertFalse(catalog.strings.isEmpty, "\(file.lastPathComponent) must contain keys")

            var viKeys = Set<String>()
            var enKeys = Set<String>()

            for (key, entry) in catalog.strings {
                if let existingOwner = keyOwners[key] {
                    XCTFail("Duplicate string key '\(key)' defined in both \(existingOwner) and \(file.lastPathComponent)")
                } else {
                    keyOwners[key] = file.lastPathComponent
                }

                let localizations = entry.localizations ?? [:]

                if let vi = localizations["vi"]?.stringUnit,
                   let value = vi.value?.trimmingCharacters(in: .whitespacesAndNewlines),
                   !value.isEmpty
                {
                    viKeys.insert(key)
                    XCTAssertEqual(vi.state, "translated", "vi key \(key) in \(file.lastPathComponent) must be translated")
                }

                if let en = localizations["en"]?.stringUnit,
                   let value = en.value?.trimmingCharacters(in: .whitespacesAndNewlines),
                   !value.isEmpty
                {
                    enKeys.insert(key)
                    XCTAssertEqual(en.state, "translated", "en key \(key) in \(file.lastPathComponent) must be translated")
                }
            }

            let missingInEn = viKeys.subtracting(enKeys).sorted()
            let missingInVi = enKeys.subtracting(viKeys).sorted()
            let allKeys = Set(catalog.strings.keys)
            let missingBoth = allKeys.subtracting(viKeys).subtracting(enKeys).sorted()

            XCTAssertTrue(missingInEn.isEmpty, "\(file.lastPathComponent) missing en keys: \(missingInEn)")
            XCTAssertTrue(missingInVi.isEmpty, "\(file.lastPathComponent) missing vi keys: \(missingInVi)")
            XCTAssertTrue(missingBoth.isEmpty, "\(file.lastPathComponent) empty entries: \(missingBoth)")
            XCTAssertEqual(viKeys, enKeys)

            let tableName = file.deletingPathExtension().lastPathComponent
            if tableName != "InfoPlist" {
                for key in allKeys.sorted() {
                    let expectedVi = catalog.strings[key]?.localizations?["vi"]?.stringUnit?.value
                    let expectedEn = catalog.strings[key]?.localizations?["en"]?.stringUnit?.value
                    XCTAssertEqual(
                        AppStrings.text(key, table: tableName, locale: .vi),
                        expectedVi,
                        "Runtime vi mismatch for \(tableName)::\(key)"
                    )
                    XCTAssertEqual(
                        AppStrings.text(key, table: tableName, locale: .en),
                        expectedEn,
                        "Runtime en mismatch for \(tableName)::\(key)"
                    )
                }
            } else {
                XCTAssertTrue(allKeys.contains("NSFaceIDUsageDescription"), "InfoPlist.xcstrings must localize NSFaceIDUsageDescription")
                let bundleValue = Bundle.main.object(forInfoDictionaryKey: "NSFaceIDUsageDescription") as? String
                XCTAssertFalse((bundleValue ?? "").trimmingCharacters(in: .whitespacesAndNewlines).isEmpty, "Bundle Info.plist must include NSFaceIDUsageDescription")
            }
        }
    }

    func testAllHardcodedLocalizationKeysExistInStringCatalogs() throws {
        let appSourceRoot = URL(fileURLWithPath: #filePath)
            .deletingLastPathComponent()
            .deletingLastPathComponent()
            .appendingPathComponent("Thi360", isDirectory: true)
        let resourcesURL = appSourceRoot.appendingPathComponent("Resources", isDirectory: true)

        let catalogFiles = try FileManager.default.contentsOfDirectory(
            at: resourcesURL,
            includingPropertiesForKeys: nil
        )
        .filter { $0.pathExtension == "xcstrings" }

        let decoder = JSONDecoder()
        var keysByTable: [String: Set<String>] = [:]
        var allKeys = Set<String>()
        for file in catalogFiles {
            let table = file.deletingPathExtension().lastPathComponent
            let catalog = try decoder.decode(StringCatalogFile.self, from: Data(contentsOf: file))
            let keys = Set(catalog.strings.keys)
            keysByTable[table] = keys
            allKeys.formUnion(keys)
        }

        let helperTableMap: [String: String] = [
            "ShellStrings": "Shell",
            "AuthStrings": "Auth",
            "UnknownDataStrings": "UnknownData",
            "PushStrings": "Push",
            "AiStrings": "AI",
            "AccountStrings": "Account",
            "ProfileStrings": "Profile",
            "AnalysisStrings": "Analysis",
            "AttachmentsStrings": "Attachments",
            "MyExamsStrings": "MyExams",
            "NotificationsStrings": "Notifications",
            "PaymentStrings": "Payment",
            "PlayerStrings": "Player",
            "PrepareStrings": "Prepare",
            "QuestionStrings": "Question",
            "RecoveryStrings": "Recovery",
            "ResultStrings": "Result",
            "RichContentStrings": "RichContent",
            "SupportStrings": "Support"
        ]

        let commentPattern = try NSRegularExpression(pattern: #"//[^\n]*"#)
        let helperPattern = try NSRegularExpression(
            pattern: #"\b([A-Za-z]+Strings)\.(?:text|format)\(\s*"([^"\\]+)"\s*[,)]"#
        )
        let appCommonLegalPattern = try NSRegularExpression(
            pattern: #"\bAppStrings\.(common|legal)\(\s*"([^"\\]+)"\s*[,)]"#
        )
        let appTextPattern = try NSRegularExpression(
            pattern: #"\bAppStrings\.text\(\s*"([^"\\]+)"\s*,\s*table:\s*"([^"\\]+)"\s*[,)]"#
        )
        let supportShortPattern = try NSRegularExpression(
            pattern: #"(?<![A-Za-z0-9_.])s\(\s*"([^"\\]+)"\s*\)"#
        )

        func lineNumber(in text: String, utf16Offset: Int) -> Int {
            let prefix = (text as NSString).substring(to: min(utf16Offset, (text as NSString).length))
            return prefix.components(separatedBy: "\n").count
        }

        var missing: [String] = []
        guard let enumerator = FileManager.default.enumerator(at: appSourceRoot, includingPropertiesForKeys: nil) else {
            XCTFail("Cannot enumerate \(appSourceRoot.path)")
            return
        }

        for case let fileURL as URL in enumerator where fileURL.pathExtension == "swift" {
            let relativePath = fileURL.path.replacingOccurrences(of: appSourceRoot.path + "/", with: "")
            let raw = try String(contentsOf: fileURL, encoding: .utf8)
            let nsRaw = raw as NSString
            let fullRange = NSRange(location: 0, length: nsRaw.length)

            let mutable = NSMutableString(string: raw)
            for match in commentPattern.matches(in: raw, range: fullRange).reversed() {
                let spaces = String(repeating: " ", count: match.range.length)
                mutable.replaceCharacters(in: match.range, with: spaces)
            }
            let stripped = mutable as String
            let nsStripped = stripped as NSString
            let strippedRange = NSRange(location: 0, length: nsStripped.length)

            for match in helperPattern.matches(in: stripped, range: strippedRange) {
                let helper = nsStripped.substring(with: match.range(at: 1))
                if helper == "AppStrings" { continue }
                let key = nsStripped.substring(with: match.range(at: 2))
                let table = helperTableMap[helper]
                let exists = table.map { keysByTable[$0]?.contains(key) == true } ?? allKeys.contains(key)
                if !exists {
                    let line = lineNumber(in: raw, utf16Offset: match.range.location)
                    missing.append("\(relativePath):\(line) \(helper) missing key \"\(key)\" in \(table ?? "<any>").xcstrings")
                }
            }

            for match in appCommonLegalPattern.matches(in: stripped, range: strippedRange) {
                let fn = nsStripped.substring(with: match.range(at: 1))
                let key = nsStripped.substring(with: match.range(at: 2))
                let table = fn == "common" ? "Common" : "Legal"
                if keysByTable[table]?.contains(key) != true {
                    let line = lineNumber(in: raw, utf16Offset: match.range.location)
                    missing.append("\(relativePath):\(line) AppStrings.\(fn) missing key \"\(key)\" in \(table).xcstrings")
                }
            }

            for match in appTextPattern.matches(in: stripped, range: strippedRange) {
                let key = nsStripped.substring(with: match.range(at: 1))
                let table = nsStripped.substring(with: match.range(at: 2))
                if keysByTable[table]?.contains(key) != true {
                    let line = lineNumber(in: raw, utf16Offset: match.range.location)
                    missing.append("\(relativePath):\(line) AppStrings.text missing key \"\(key)\" in \(table).xcstrings")
                }
            }

            if relativePath.hasPrefix("Features/Support/") {
                for match in supportShortPattern.matches(in: stripped, range: strippedRange) {
                    let key = nsStripped.substring(with: match.range(at: 1))
                    if keysByTable["Support"]?.contains(key) != true {
                        let line = lineNumber(in: raw, utf16Offset: match.range.location)
                        missing.append("\(relativePath):\(line) Support s() missing key \"\(key)\" in Support.xcstrings")
                    }
                }
            }
        }

        XCTAssertTrue(
            missing.isEmpty,
            "Found hardcoded localization keys missing from .xcstrings:\n" + missing.sorted().joined(separator: "\n")
        )
    }
}
