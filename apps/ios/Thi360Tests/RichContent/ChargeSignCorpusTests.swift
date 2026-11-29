import SwaTex
import SwaTexRender
import XCTest
@testable import Thi360

struct ChargeSignCase: Decodable {
    struct Sign: Decodable {
        let char: String
        let bold: Bool
        let glyphIndex: Int
    }

    let id: String
    let latex: String
    let display: Bool
    let glyphs: String
    let signs: [Sign]

    var style: MathStyle { display ? .display : .text }

    static func loadAll() throws -> [ChargeSignCase] {
        struct File: Decodable {
            let version: Int
            let cases: [ChargeSignCase]
        }
        let url = FormulaCorpusLoader.richTextBundleURL.appendingPathComponent("charge-sign-cases.json")
        let file = try JSONDecoder().decode(File.self, from: Data(contentsOf: url))
        XCTAssertEqual(file.version, 1)
        return file.cases
    }
}

/// AC-13: the app bolds exactly the signs the web bolds, on every case of `charge-sign-cases.json`.
///
/// The web lists glyphs in `.katex-html` tree order, which differs from SwaTex's drawing order (script pairs,
/// fractions, `\overset`, `\underset` stack in another order; SwaTex splits stacked Vietnamese accents). Web glyphs
/// are matched to app glyphs by greedy string tiling: repeatedly pair the longest common run not yet paired. A tie
/// that could pair one web sign with two app glyphs fails the case instead of guessing.
final class ChargeSignCorpusTests: XCTestCase {
    func testSelectionMatchesWebOnEveryCase() throws {
        let cases = try ChargeSignCase.loadAll()
        XCTAssertEqual(cases.count, 868)
        var boldSigns = 0
        for item in cases {
            let layout = try selectChargeSigns(source: item.latex, style: item.style, color: .black)
            let plain = try SwaTexEngine.displayList(for: item.latex, style: item.style, color: .black)
            XCTAssertEqual(layout.list.items, plain.items, "\(item.id): selection must not change the drawing")

            let glyphItems = layout.list.items.indices.compactMap { index -> (item: Int, char: Character)? in
                guard case let .glyphPath(_, _, _, _, charCode, _) = layout.list.items[index],
                      let scalar = Unicode.Scalar(charCode)
                else { return nil }
                return (index, Character(scalar))
            }
            let appSignItems = Set(glyphItems.filter { $0.char == "+" || $0.char == "\u{2212}" }.map(\.item))
            let web = Array(item.glyphs)
            let tiling = Self.tile(app: glyphItems.map(\.char), web: web)

            var matchedSigns = Set<Int>()
            var expectedBold = Set<Int>()
            for sign in item.signs {
                XCTAssertFalse(
                    tiling.ambiguous.contains(sign.glyphIndex),
                    "\(item.id): web sign #\(sign.glyphIndex) has two equally good matches")
                guard let appGlyph = tiling.map[sign.glyphIndex] else {
                    XCTFail("\(item.id): web sign #\(sign.glyphIndex) has no app glyph")
                    continue
                }
                let appItem = glyphItems[appGlyph]
                XCTAssertEqual(String(appItem.char), sign.char, "\(item.id): web sign #\(sign.glyphIndex)")
                matchedSigns.insert(appItem.item)
                if sign.bold { expectedBold.insert(appItem.item) }
            }
            XCTAssertEqual(matchedSigns, appSignItems, "\(item.id): app and web must draw the same signs")
            XCTAssertEqual(layout.chargeSigns, expectedBold, "\(item.id) \(item.latex)")
            boldSigns += layout.chargeSigns.count
        }
        XCTAssertEqual(boldSigns, 436)
    }

    func testFormulaWithoutCeHasNoChargeSign() throws {
        for latex in [#"\pu{10^-3 mol}"#, #"{\vphantom{X}}^{+}"#, #"x^{-1} + \mathrm{Na}^{+}"#] {
            let layout = try selectChargeSigns(source: latex, style: .text, color: .black)
            XCTAssertEqual(layout.chargeSigns, [], latex)
        }
    }

    func testChargeKeepsItsOwnColor() throws {
        let red = try XCTUnwrap(SwaTex.Color.parse("red"))
        let layout = try selectChargeSigns(source: #"\color{red}{\ce{Na+}}"#, style: .text, color: .black)
        let index = try XCTUnwrap(layout.chargeSigns.first)
        XCTAssertEqual(layout.chargeSigns.count, 1)
        guard case let .glyphPath(_, _, _, _, _, color) = layout.list.items[index] else {
            return XCTFail("charge sign must be a glyph")
        }
        XCTAssertEqual(color, red)
        let options = RenderOptions(fontSize: 17, padding: 0, backgroundColor: nil)
        XCTAssertEqual(
            layout.boldGlyphs(options: options).first?.color, CGColor(srgbRed: 1, green: 0, blue: 0, alpha: 1))
    }

    /// Bold counts from the web rule on KaTeX 0.19.1 (reviewer probes `reviewer/divergence-web-2.log`,
    /// `reviewer/r2/divergence-web-4.log`); none of these is in the corpus.
    func testChargeInsideFontCommandKeepsItsBold() throws {
        let expected: [(latex: String, bold: Int)] = [
            (#"\mathbf{\ce{Na+}}"#, 1),
            (#"\boldsymbol{\ce{Na+}}"#, 1),
            (#"\mathsf{\ce{SO4^2-}}"#, 1),
            (#"\mathbf{\ce{Fe^3+}} + \ce{Cl-}"#, 2),
            (#"\textbf{$\ce{Na+}$}"#, 1),
            (#"\text{\textbf{$\ce{Na+}$}}"#, 1),
            (#"\ce{\mathbf{Na+}}"#, 0),
            (#"\ce{Na}{\vphantom{X}}^{\textbf{+}}"#, 1),
            (#"\ce{Na}{\vphantom{X}}^{\texttt{+}}"#, 1),
            (#"\ce{Na}{\vphantom{X}}^{\mathbf{+}}"#, 1),
            (#"\ce{Na}{\vphantom{X}}^{\boldsymbol{+}}"#, 1),
            (#"\mathbf{\color{red}{\ce{Na+}}}"#, 1),
            (#"\mathbf{\displaystyle\ce{Na+}}"#, 1),
            (#"\mathbf{\ce{A ->[H+] B}}"#, 1),
        ]
        for item in expected {
            let layout = try selectChargeSigns(source: item.latex, style: .text, color: .black)
            XCTAssertEqual(layout.chargeSigns.count, item.bold, item.latex)
        }
    }

    func testTilingFlagsOverlappingTie() {
        let tiling = Self.tile(app: Array("a++b"), web: Array("a+b"))
        XCTAssertTrue(tiling.ambiguous.contains(1))
    }

    /// Maps web glyph indices to app glyph indices; `ambiguous` holds web indices of a chosen run that had an equally
    /// long rival overlapping it on the app or the web side.
    static func tile(app: [Character], web: [Character]) -> (map: [Int: Int], ambiguous: Set<Int>) {
        var appUsed = [Bool](repeating: false, count: app.count)
        var webUsed = [Bool](repeating: false, count: web.count)
        var map: [Int: Int] = [:]
        var ambiguous = Set<Int>()
        while true {
            var longest = 0
            var runs: [(app: Int, web: Int)] = []
            for a in app.indices where !appUsed[a] {
                for w in web.indices where !webUsed[w] {
                    var length = 0
                    while a + length < app.count, w + length < web.count, !appUsed[a + length], !webUsed[w + length],
                          app[a + length] == web[w + length]
                    {
                        length += 1
                    }
                    if length > longest {
                        longest = length
                        runs = [(a, w)]
                    } else if length == longest, length > 0 {
                        runs.append((a, w))
                    }
                }
            }
            guard longest > 0 else { return (map, ambiguous) }
            let chosen = runs[0]
            let contested = runs.dropFirst().contains {
                abs($0.app - chosen.app) < longest || abs($0.web - chosen.web) < longest
            }
            for offset in 0..<longest {
                appUsed[chosen.app + offset] = true
                webUsed[chosen.web + offset] = true
                map[chosen.web + offset] = chosen.app + offset
                if contested { ambiguous.insert(chosen.web + offset) }
            }
        }
    }
}
