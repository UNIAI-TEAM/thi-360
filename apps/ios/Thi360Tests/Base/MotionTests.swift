import Foundation
import SwiftUI
import UIKit
import XCTest
@testable import Thi360

final class MotionTests: XCTestCase {
    // MARK: - Spec numeric constants (§2.1, §2.2, §3)

    func testSpringParametersMatchSpec() {
        XCTAssertEqual(Motion.snappyResponse, 0.30, accuracy: 0.0001)
        XCTAssertEqual(Motion.snappyDamping, 0.82, accuracy: 0.0001)

        XCTAssertEqual(Motion.smoothResponse, 0.42, accuracy: 0.0001)
        XCTAssertEqual(Motion.smoothDamping, 1.0, accuracy: 0.0001)

        XCTAssertEqual(Motion.bouncyResponse, 0.35, accuracy: 0.0001)
        XCTAssertEqual(Motion.bouncyDamping, 0.62, accuracy: 0.0001)
    }

    func testLinearDurationsAndScalesMatchSpec() {
        XCTAssertEqual(Motion.instantDuration, 0.10, accuracy: 0.0001)
        XCTAssertEqual(Motion.fastDuration, 0.15, accuracy: 0.0001)
        XCTAssertEqual(Motion.baseDuration, 0.20, accuracy: 0.0001)
        XCTAssertLessThanOrEqual(Motion.scoreCountUpDuration, 0.60)
        XCTAssertGreaterThan(Motion.scoreCountUpDuration, 0.0)

        XCTAssertEqual(Motion.buttonPressScale, 0.97, accuracy: 0.0001)
        XCTAssertEqual(Motion.iconButtonPressScale, 0.92, accuracy: 0.0001)
        XCTAssertEqual(Motion.dialogEnterScale, 0.96, accuracy: 0.0001)
        XCTAssertEqual(Motion.dialogExitScale, 0.98, accuracy: 0.0001)
        XCTAssertEqual(Motion.radioDotInitialScale, 0.50, accuracy: 0.0001)
    }

    // MARK: - Reduce Motion behavior (§5)

    func testResolveRespectsReduceMotion() {
        XCTAssertNotNil(Motion.resolve(Motion.snappy, reduceMotion: false))
        XCTAssertNil(Motion.resolve(Motion.snappy, reduceMotion: true))
        XCTAssertNil(Motion.resolve(Motion.smooth, reduceMotion: true))
        XCTAssertNil(Motion.resolve(Motion.bouncy, reduceMotion: true))

        XCTAssertNotNil(
            Motion.resolve(Motion.snappy, reduceMotion: true, fallback: Motion.fast),
            "Explicit opacity/color fallback must be preserved under Reduce Motion"
        )
    }

    func testPressScaleRulesForNormalDisabledAndReduceMotion() {
        // Normal enabled press -> 0.97 (button) / 0.92 (icon)
        XCTAssertEqual(
            Motion.pressScale(isPressed: true, isEnabled: true, pressedScale: Motion.buttonPressScale, reduceMotion: false),
            0.97,
            accuracy: 0.0001
        )
        XCTAssertEqual(
            Motion.pressScale(isPressed: true, isEnabled: true, pressedScale: Motion.iconButtonPressScale, reduceMotion: false),
            0.92,
            accuracy: 0.0001
        )

        // Released -> always 1.0
        XCTAssertEqual(
            Motion.pressScale(isPressed: false, isEnabled: true, pressedScale: Motion.buttonPressScale, reduceMotion: false),
            1.0,
            accuracy: 0.0001
        )

        // Disabled -> never scales
        XCTAssertEqual(
            Motion.pressScale(isPressed: true, isEnabled: false, pressedScale: Motion.buttonPressScale, reduceMotion: false),
            1.0,
            accuracy: 0.0001
        )

        // Reduce Motion -> never scales, uses subtle opacity instead
        XCTAssertEqual(
            Motion.pressScale(isPressed: true, isEnabled: true, pressedScale: Motion.buttonPressScale, reduceMotion: true),
            1.0,
            accuracy: 0.0001
        )
        XCTAssertEqual(
            Motion.pressOpacity(isPressed: true, isEnabled: true, reduceMotion: true),
            Motion.reducedMotionPressOpacity,
            accuracy: 0.0001
        )
        XCTAssertEqual(
            Motion.pressOpacity(isPressed: true, isEnabled: true, reduceMotion: false),
            1.0,
            accuracy: 0.0001
        )
        XCTAssertEqual(
            Motion.pressOpacity(isPressed: true, isEnabled: false, reduceMotion: true),
            1.0,
            accuracy: 0.0001
        )
    }

    func testWithAnimationHelperExecutesImmediatelyAndReturnsValue() {
        var normalExecuted = false
        let normalResult = Motion.withAnimation(reduceMotion: false, Motion.snappy) {
            normalExecuted = true
            return 42
        }
        XCTAssertTrue(normalExecuted)
        XCTAssertEqual(normalResult, 42)

        var reducedExecuted = false
        let reducedResult = Motion.withAnimation(reduceMotion: true, Motion.smooth) {
            reducedExecuted = true
            return "ok"
        }
        XCTAssertTrue(reducedExecuted)
        XCTAssertEqual(reducedResult, "ok")
    }

    // MARK: - Source hygiene scans (single source of truth & calm exam rule)

    func testNoHardcodedAnimationCurvesOutsideMotionTheme() throws {
        let sourceRoot = URL(fileURLWithPath: #filePath)
            .deletingLastPathComponent()
            .deletingLastPathComponent()
            .deletingLastPathComponent()
            .appendingPathComponent("Thi360", isDirectory: true)

        let forbiddenPattern = try NSRegularExpression(
            pattern: #"(?:withAnimation\s*\(\s*\.|withAnimation\s*\{|\.animation\s*\(\s*\.|\.spring\s*\()"#
        )
        var violations: [String] = []

        guard let enumerator = FileManager.default.enumerator(at: sourceRoot, includingPropertiesForKeys: nil) else {
            XCTFail("Failed to enumerate Thi360 sources")
            return
        }

        for case let fileURL as URL in enumerator where fileURL.pathExtension == "swift" {
            let relativePath = fileURL.path.replacingOccurrences(of: sourceRoot.path + "/", with: "")
            if relativePath == "Core/Theme/Motion.swift" { continue }

            let content = try String(contentsOf: fileURL, encoding: .utf8)
            for (index, line) in content.components(separatedBy: .newlines).enumerated() {
                let trimmed = line.trimmingCharacters(in: .whitespaces)
                if trimmed.hasPrefix("//") { continue }
                let range = NSRange(line.startIndex..., in: line)
                if forbiddenPattern.firstMatch(in: line, range: range) != nil {
                    violations.append("\(relativePath):\(index + 1): \(trimmed)")
                }
            }
        }

        XCTAssertTrue(
            violations.isEmpty,
            "Hardcoded animations found outside Core/Theme/Motion.swift:\n" + violations.joined(separator: "\n")
        )
    }

    func testExamPlayerTimerNeverUsesNumericTextContentTransition() throws {
        let playerRoot = URL(fileURLWithPath: #filePath)
            .deletingLastPathComponent()
            .deletingLastPathComponent()
            .deletingLastPathComponent()
            .appendingPathComponent("Thi360/Features/Player", isDirectory: true)

        var violations: [String] = []
        guard let enumerator = FileManager.default.enumerator(at: playerRoot, includingPropertiesForKeys: nil) else {
            XCTFail("Failed to enumerate Features/Player sources")
            return
        }

        for case let fileURL as URL in enumerator where fileURL.pathExtension == "swift" {
            let content = try String(contentsOf: fileURL, encoding: .utf8)
            if content.contains("numericText") {
                violations.append(fileURL.lastPathComponent)
            }
        }

        XCTAssertTrue(
            violations.isEmpty,
            "numericText transition is forbidden in exam player: \(violations.joined(separator: ", "))"
        )
    }

    // MARK: - Hosted SwiftUI component checks & visual frame capture

    @MainActor
    func testSlidingSegmentedControlAndChevronRenderAcrossStatesLightAndDark() throws {
        for mode in ThemeMode.allCases {
            let palette = BrandPaletteSet.defaultThi360Green.palette(for: mode)
            let uiStyle: UIUserInterfaceStyle = (mode == .dark) ? .dark : .light

            let collapsedView = VStack(spacing: 16) {
                SlidingSegmentedControl(
                    options: [
                        SlidingSegmentedOption(value: "vi", title: "Tiếng Việt", identifier: "test.seg.vi"),
                        SlidingSegmentedOption(value: "en", title: "English", identifier: "test.seg.en")
                    ],
                    selection: "vi",
                    onSelect: { _ in }
                )
                HStack {
                    AnimatedChevron(isExpanded: false, color: palette.primaryTextColor)
                    Button("Action") {}
                        .buttonStyle(.pressScale)
                        .padding(.horizontal, 16)
                        .frame(minHeight: 44)
                        .background(Capsule().fill(palette.primaryFillColor))
                        .foregroundStyle(palette.onPrimaryColor)
                }
                ResultScoreCounterText(
                    targetScore: 87.5,
                    locale: .vi,
                    shouldAnimateOnAppear: false,
                    color: palette.primaryTextColor
                )
            }
            .padding(20)
            .frame(maxWidth: .infinity, maxHeight: .infinity)
            .background(palette.bgPageColor)
            .environment(\.brandPalette, palette)

            let expandedView = VStack(spacing: 16) {
                SlidingSegmentedControl(
                    options: [
                        SlidingSegmentedOption(value: "vi", title: "Tiếng Việt", identifier: "test.seg.vi"),
                        SlidingSegmentedOption(value: "en", title: "English", identifier: "test.seg.en")
                    ],
                    selection: "en",
                    onSelect: { _ in }
                )
                HStack {
                    AnimatedChevron(isExpanded: true, color: palette.primaryTextColor)
                    Button("Action") {}
                        .buttonStyle(.pressScale)
                        .padding(.horizontal, 16)
                        .frame(minHeight: 44)
                        .background(Capsule().fill(palette.primaryFillColor))
                        .foregroundStyle(palette.onPrimaryColor)
                }
                ResultScoreCounterText(
                    targetScore: 87.5,
                    locale: .vi,
                    shouldAnimateOnAppear: false,
                    color: palette.primaryTextColor
                )
            }
            .padding(20)
            .frame(maxWidth: .infinity, maxHeight: .infinity)
            .background(palette.bgPageColor)
            .environment(\.brandPalette, palette)

            let size = CGSize(width: 390, height: 320)
            let (winA, controllerA) = HostedViewInspector.host(collapsedView, size: size, style: uiStyle)
            defer { winA.isHidden = true }
            let stringsA = HostedViewInspector.allStrings(in: controllerA.view, window: winA)
            XCTAssertTrue(stringsA.contains("87,5"), "Resting ResultScoreCounterText must render final score immediately")
            let (imgA, pngA) = try HostedViewInspector.renderPNG(window: winA, size: size)

            let (winB, _) = HostedViewInspector.host(expandedView, size: size, style: uiStyle)
            defer { winB.isHidden = true }
            let (imgB, pngB) = try HostedViewInspector.renderPNG(window: winB, size: size)

            XCTAssertGreaterThan(pngA.count, 1024)
            XCTAssertGreaterThan(pngB.count, 1024)
            XCTAssertNotEqual(pngA, pngB, "State transition between option A/collapsed and option B/expanded must visibly update")

            let attachA = XCTAttachment(image: imgA)
            attachA.name = "motion-state-start-\(mode.rawValue).png"
            attachA.lifetime = .keepAlways
            add(attachA)

            let attachB = XCTAttachment(image: imgB)
            attachB.name = "motion-state-end-\(mode.rawValue).png"
            attachB.lifetime = .keepAlways
            add(attachB)
        }
    }
}
