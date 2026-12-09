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

    func testPresenceAnimationExitsFasterWithoutBounceAndRespectsReduceMotion() {
        XCTAssertEqual(
            Motion.presenceAnimation(isPresented: true, reduceMotion: false),
            Motion.snappy
        )
        XCTAssertEqual(
            Motion.presenceAnimation(isPresented: false, reduceMotion: false),
            Motion.exitFast
        )
        XCTAssertEqual(
            Motion.presenceAnimation(isPresented: true, enter: Motion.smooth, exit: Motion.exitFast, reduceMotion: false),
            Motion.smooth
        )
        XCTAssertEqual(
            Motion.presenceAnimation(isPresented: false, enter: Motion.smooth, exit: Motion.exitFast, reduceMotion: false),
            Motion.exitFast
        )
        XCTAssertEqual(
            Motion.presenceAnimation(isPresented: true, reduceMotion: true),
            Motion.fast
        )
        XCTAssertEqual(
            Motion.presenceAnimation(isPresented: false, reduceMotion: true),
            Motion.fast
        )
        XCTAssertNil(
            Motion.presenceAnimation(isPresented: true, reduceMotion: true, reducedFallback: nil)
        )
    }

    func testPressAnimationCurvesMatchSpec() {
        XCTAssertEqual(Motion.pressAnimation(isPressed: true, reduceMotion: false), Motion.instant)
        XCTAssertEqual(Motion.pressAnimation(isPressed: false, reduceMotion: false), Motion.bouncy)
        XCTAssertEqual(Motion.pressAnimation(isPressed: true, reduceMotion: true), Motion.fast)
        XCTAssertEqual(Motion.pressAnimation(isPressed: false, reduceMotion: true), Motion.fast)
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

    func testResultScoreCounterDisplayResolution() {
        // Resting / snapshot mode always renders target immediately
        XCTAssertEqual(
            ResultScoreCounterText.resolvedDisplayScore(
                targetScore: 87.5,
                displayedScore: 0,
                shouldAnimateOnAppear: false,
                reduceMotion: false
            ),
            87.5,
            accuracy: 0.0001
        )
        // Reduce Motion always renders target immediately
        XCTAssertEqual(
            ResultScoreCounterText.resolvedDisplayScore(
                targetScore: 87.5,
                displayedScore: 0,
                shouldAnimateOnAppear: true,
                reduceMotion: true
            ),
            87.5,
            accuracy: 0.0001
        )
        // Live animated mode uses displayedScore while counting up
        XCTAssertEqual(
            ResultScoreCounterText.resolvedDisplayScore(
                targetScore: 87.5,
                displayedScore: 42.0,
                shouldAnimateOnAppear: true,
                reduceMotion: false
            ),
            42.0,
            accuracy: 0.0001
        )
    }

    // MARK: - Hosted SwiftUI component checks & visual frame capture

    @MainActor
    func testSlidingSegmentedControlAndChevronRenderAcrossStatesLightAndDark() throws {
        XCTAssertEqual(ResultFormat.formatScore(87.5, locale: .vi), "87,5")

        for mode in ThemeMode.allCases {
            let palette = BrandPaletteSet.defaultThi360Green.palette(for: mode)
            let uiStyle: UIUserInterfaceStyle = (mode == .dark) ? .dark : .light

            let startView = VStack(spacing: 16) {
                SlidingSegmentedControl(
                    options: [
                        SlidingSegmentedOption(value: "vi", title: "Tiếng Việt", identifier: "test.seg.vi"),
                        SlidingSegmentedOption(value: "en", title: "English", identifier: "test.seg.en")
                    ],
                    selection: "vi",
                    onSelect: { _ in }
                )
                HStack(spacing: 12) {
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

            let midView = VStack(spacing: 16) {
                Text("Đã lưu thay đổi")
                    .font(.footnote.weight(.medium))
                    .foregroundStyle(palette.onPrimaryColor)
                    .padding(.horizontal, 14)
                    .padding(.vertical, 8)
                    .background(Capsule().fill(palette.primaryFillColor))
                SlidingSegmentedControl(
                    options: [
                        SlidingSegmentedOption(value: "vi", title: "Tiếng Việt", identifier: "test.seg.vi"),
                        SlidingSegmentedOption(value: "en", title: "English", identifier: "test.seg.en")
                    ],
                    selection: "en",
                    onSelect: { _ in }
                )
                HStack(spacing: 12) {
                    Image(systemName: "chevron.down")
                        .font(.footnote.weight(.semibold))
                        .foregroundStyle(palette.primaryTextColor)
                        .rotationEffect(.degrees(90))
                    Button("Action") {}
                        .buttonStyle(.plain)
                        .padding(.horizontal, 16)
                        .frame(minHeight: 44)
                        .background(Capsule().fill(palette.primaryFillColor))
                        .foregroundStyle(palette.onPrimaryColor)
                        .scaleEffect(Motion.buttonPressScale)
                }
                ResultScoreCounterText(
                    targetScore: 42.0,
                    locale: .vi,
                    shouldAnimateOnAppear: false,
                    color: palette.primaryTextColor
                )
            }
            .padding(20)
            .frame(maxWidth: .infinity, maxHeight: .infinity)
            .background(palette.bgPageColor)
            .environment(\.brandPalette, palette)

            let endView = VStack(spacing: 16) {
                SlidingSegmentedControl(
                    options: [
                        SlidingSegmentedOption(value: "vi", title: "Tiếng Việt", identifier: "test.seg.vi"),
                        SlidingSegmentedOption(value: "en", title: "English", identifier: "test.seg.en")
                    ],
                    selection: "en",
                    onSelect: { _ in }
                )
                HStack(spacing: 12) {
                    AnimatedChevron(isExpanded: true, color: palette.primaryTextColor)
                    Button("Action") {}
                        .buttonStyle(.pressScale)
                        .padding(.horizontal, 16)
                        .frame(minHeight: 44)
                        .background(Capsule().fill(palette.primaryFillColor))
                        .foregroundStyle(palette.onPrimaryColor)
                }
                Text("Chi tiết mở rộng")
                    .font(.subheadline)
                    .foregroundStyle(palette.textSecondaryColor)
                    .padding(.horizontal, 14)
                    .padding(.vertical, 10)
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .background(
                        RoundedRectangle(cornerRadius: 10, style: .continuous)
                            .fill(palette.bgSubtleColor)
                    )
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

            let size = CGSize(width: 390, height: 340)
            let (winStart, _) = HostedViewInspector.host(startView, size: size, style: uiStyle)
            defer { winStart.isHidden = true }
            let (imgStart, pngStart) = try HostedViewInspector.renderPNG(window: winStart, size: size)

            let (winMid, _) = HostedViewInspector.host(midView, size: size, style: uiStyle)
            defer { winMid.isHidden = true }
            let (imgMid, pngMid) = try HostedViewInspector.renderPNG(window: winMid, size: size)

            let (winEnd, _) = HostedViewInspector.host(endView, size: size, style: uiStyle)
            defer { winEnd.isHidden = true }
            let (imgEnd, pngEnd) = try HostedViewInspector.renderPNG(window: winEnd, size: size)

            XCTAssertGreaterThan(pngStart.count, 1024)
            XCTAssertGreaterThan(pngMid.count, 1024)
            XCTAssertGreaterThan(pngEnd.count, 1024)
            XCTAssertNotEqual(pngStart, pngMid, "Start and mid motion frames must visibly differ")
            XCTAssertNotEqual(pngMid, pngEnd, "Mid and end motion frames must visibly differ")
            XCTAssertNotEqual(pngStart, pngEnd, "Start and end motion frames must visibly differ")

            // Resting ResultScoreCounterText must match static final score Text pixel-identically
            let scoreSize = CGSize(width: 200, height: 80)
            let restingCounter = ResultScoreCounterText(
                targetScore: 87.5,
                locale: .vi,
                shouldAnimateOnAppear: false,
                color: palette.primaryTextColor
            )
            .frame(maxWidth: .infinity, maxHeight: .infinity)
            .background(palette.bgPageColor)
            .environment(\.brandPalette, palette)

            let referenceScore = Text("87,5")
                .font(.system(size: 44, weight: .bold).monospacedDigit())
                .foregroundStyle(palette.primaryTextColor)
                .minimumScaleFactor(0.6)
                .lineLimit(1)
                .frame(maxWidth: .infinity, maxHeight: .infinity)
                .background(palette.bgPageColor)
                .environment(\.brandPalette, palette)

            let (winCounter, _) = HostedViewInspector.host(restingCounter, size: scoreSize, style: uiStyle)
            defer { winCounter.isHidden = true }
            let (_, pngCounter) = try HostedViewInspector.renderPNG(window: winCounter, size: scoreSize)

            let (winRefScore, _) = HostedViewInspector.host(referenceScore, size: scoreSize, style: uiStyle)
            defer { winRefScore.isHidden = true }
            let (_, pngRefScore) = try HostedViewInspector.renderPNG(window: winRefScore, size: scoreSize)

            XCTAssertEqual(
                pngCounter,
                pngRefScore,
                "Resting ResultScoreCounterText must render final score pixel-identically to static Text"
            )

            // Resting PressScaleButtonStyle must match plain rendering identically
            let restingPlain = Button("Submit") {}
                .buttonStyle(.plain)
                .padding(.horizontal, 16)
                .frame(minHeight: 44)
                .background(Capsule().fill(palette.primaryFillColor))
                .foregroundStyle(palette.onPrimaryColor)
                .padding(16)
                .background(palette.bgPageColor)
                .environment(\.brandPalette, palette)
            let restingPress = Button("Submit") {}
                .buttonStyle(.pressScale)
                .padding(.horizontal, 16)
                .frame(minHeight: 44)
                .background(Capsule().fill(palette.primaryFillColor))
                .foregroundStyle(palette.onPrimaryColor)
                .padding(16)
                .background(palette.bgPageColor)
                .environment(\.brandPalette, palette)
            let btnSize = CGSize(width: 200, height: 80)
            let (winPlain, _) = HostedViewInspector.host(restingPlain, size: btnSize, style: uiStyle)
            defer { winPlain.isHidden = true }
            let (_, pngPlain) = try HostedViewInspector.renderPNG(window: winPlain, size: btnSize)
            let (winPress, _) = HostedViewInspector.host(restingPress, size: btnSize, style: uiStyle)
            defer { winPress.isHidden = true }
            let (_, pngPress) = try HostedViewInspector.renderPNG(window: winPress, size: btnSize)
            XCTAssertEqual(pngPlain, pngPress, "Resting PressScaleButtonStyle must be pixel-identical to plain style")

            let attachStart = XCTAttachment(image: imgStart)
            attachStart.name = "motion-frame-start-\(mode.rawValue).png"
            attachStart.lifetime = .keepAlways
            add(attachStart)

            let attachMid = XCTAttachment(image: imgMid)
            attachMid.name = "motion-frame-mid-\(mode.rawValue).png"
            attachMid.lifetime = .keepAlways
            add(attachMid)

            let attachEnd = XCTAttachment(image: imgEnd)
            attachEnd.name = "motion-frame-end-\(mode.rawValue).png"
            attachEnd.lifetime = .keepAlways
            add(attachEnd)
        }
    }
}
