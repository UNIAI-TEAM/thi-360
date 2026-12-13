import SwiftUI

/// Single source of truth for Thi360 iOS motion tokens, springs, transitions, and Reduce Motion helpers.
/// Values follow `docs/specs/2026-12-09-chuyen-dong.md` (UNI-3089 / UNI-3095).
enum Motion {
    // MARK: - Spring parameters (spec §2.1)

    /// Small positional changes: tab indicator, switch thumb, segmented selection, menu/popover.
    static let snappyResponse: Double = 0.30
    static let snappyDamping: Double = 0.82

    /// Large surfaces & size changes: dialog, sheet, expandable blocks, list reflow, progress bar.
    static let smoothResponse: Double = 0.42
    static let smoothDamping: Double = 1.0

    /// Button release and success confirmation ONLY. Never for large surfaces.
    static let bouncyResponse: Double = 0.35
    static let bouncyDamping: Double = 0.62

    // MARK: - Linear durations (spec §2.2)

    /// Press-down feedback & calm exam answer selection color change (100 ms).
    static let instantDuration: Double = 0.10

    /// Color, border, opacity, skeleton replacement, small exits, exam question switch fade (150 ms).
    static let fastDuration: Double = 0.15

    /// Non-spring entrances, route-in, dialog/drawer backdrop & exits (200 ms).
    static let baseDuration: Double = 0.20

    /// One-shot score count-up on ResultView open (≤ 600 ms, ease-out).
    static let scoreCountUpDuration: Double = 0.55

    /// Lock screen error shake: one 400 ms linear pass (skipped under Reduce Motion by the caller).
    static let errorShakeDuration: Double = 0.40

    // MARK: - Scale & visual feedback constants (spec §3)

    static let buttonPressScale: CGFloat = 0.97
    static let iconButtonPressScale: CGFloat = 0.92
    static let reducedMotionPressOpacity: Double = 0.85
    static let dialogEnterScale: CGFloat = 0.96
    static let dialogExitScale: CGFloat = 0.98
    static let radioDotInitialScale: CGFloat = 0.5

    // MARK: - Animations

    static var snappy: Animation {
        .spring(response: snappyResponse, dampingFraction: snappyDamping)
    }

    static var smooth: Animation {
        .spring(response: smoothResponse, dampingFraction: smoothDamping)
    }

    static var bouncy: Animation {
        .spring(response: bouncyResponse, dampingFraction: bouncyDamping)
    }

    /// Standard ease-out curve matching web `--ease-out: cubic-bezier(0.22, 1, 0.36, 1)`.
    static func easeOut(duration: Double) -> Animation {
        .timingCurve(0.22, 1.0, 0.36, 1.0, duration: duration)
    }

    /// Standard ease-in curve for exits matching web `--ease-in: cubic-bezier(0.4, 0, 1, 1)`.
    static func easeIn(duration: Double) -> Animation {
        .timingCurve(0.4, 0.0, 1.0, 1.0, duration: duration)
    }

    static var instant: Animation {
        easeOut(duration: instantDuration)
    }

    static var fast: Animation {
        easeOut(duration: fastDuration)
    }

    static var base: Animation {
        easeOut(duration: baseDuration)
    }

    static var exitFast: Animation {
        easeIn(duration: fastDuration)
    }

    static var scoreCountUp: Animation {
        easeOut(duration: scoreCountUpDuration)
    }

    static var errorShake: Animation {
        .linear(duration: errorShakeDuration)
    }

    // MARK: - Reduce Motion helpers (spec §5)

    /// Resolves an animation while respecting `accessibilityReduceMotion`.
    /// Spatial/spring motion collapses to `fallback` (default `nil`, i.e., immediate) when Reduce Motion is enabled.
    static func resolve(
        _ animation: Animation,
        reduceMotion: Bool,
        fallback: Animation? = nil
    ) -> Animation? {
        reduceMotion ? fallback : animation
    }

    /// Asymmetric enter/exit animation: enters with `enter` (default `snappy`) and exits faster with `exit` (`exitFast`, ease-in, no bounce).
    static func presenceAnimation(
        isPresented: Bool,
        enter: Animation = snappy,
        exit: Animation = exitFast,
        reduceMotion: Bool,
        reducedFallback: Animation? = fast
    ) -> Animation? {
        resolve(isPresented ? enter : exit, reduceMotion: reduceMotion, fallback: reducedFallback)
    }

    /// Color and opacity transitions stay enabled under Reduce Motion, clamped to ≤ 150 ms.
    static func colorAnimation(
        reduceMotion: Bool,
        duration: Double = fastDuration
    ) -> Animation {
        let clamped = min(duration, fastDuration)
        return reduceMotion ? .easeOut(duration: clamped) : easeOut(duration: duration)
    }

    /// Executes `body` inside `SwiftUI.withAnimation` when permitted by `reduceMotion`.
    static func withAnimation<Result>(
        reduceMotion: Bool,
        _ animation: Animation,
        reducedFallback: Animation? = nil,
        _ body: () throws -> Result
    ) rethrows -> Result {
        if let resolved = resolve(animation, reduceMotion: reduceMotion, fallback: reducedFallback) {
            return try SwiftUI.withAnimation(resolved, body)
        }
        return try body()
    }

    /// Target scale for a pressable button. Disabled controls and Reduce Motion never scale.
    static func pressScale(
        isPressed: Bool,
        isEnabled: Bool,
        pressedScale: CGFloat = buttonPressScale,
        reduceMotion: Bool
    ) -> CGFloat {
        guard isEnabled, !reduceMotion, isPressed else { return 1.0 }
        return pressedScale
    }

    /// Subtle opacity feedback used instead of scale when Reduce Motion is active.
    static func pressOpacity(
        isPressed: Bool,
        isEnabled: Bool,
        reduceMotion: Bool
    ) -> Double {
        guard isEnabled, reduceMotion, isPressed else { return 1.0 }
        return reducedMotionPressOpacity
    }

    /// Press-down uses `instant` (100 ms); release uses `bouncy`. Reduce Motion uses `fast`.
    static func pressAnimation(isPressed: Bool, reduceMotion: Bool) -> Animation {
        if reduceMotion {
            return fast
        }
        return isPressed ? instant : bouncy
    }

    // MARK: - Transitions

    /// Banner/toast slides from its screen edge with opacity; Reduce Motion uses opacity only.
    static func bannerTransition(edge: Edge, reduceMotion: Bool) -> AnyTransition {
        if reduceMotion {
            return .opacity
        }
        return .asymmetric(
            insertion: .move(edge: edge).combined(with: .opacity),
            removal: .move(edge: edge).combined(with: .opacity)
        )
    }

    /// Dialog rises from 0.96 -> 1.0 and exits to 0.98 + fade; Reduce Motion uses opacity only.
    static func dialogTransition(reduceMotion: Bool) -> AnyTransition {
        if reduceMotion {
            return .opacity
        }
        return .asymmetric(
            insertion: .scale(scale: dialogEnterScale).combined(with: .opacity),
            removal: .scale(scale: dialogExitScale).combined(with: .opacity)
        )
    }

    /// Expandable block reveals smoothly without bounce; Reduce Motion uses opacity only.
    static func expandTransition(reduceMotion: Bool) -> AnyTransition {
        if reduceMotion {
            return .opacity
        }
        return .opacity.combined(with: .move(edge: .top))
    }

    /// Skeleton -> data replacement: pure opacity crossfade so layout never shifts.
    static var contentReplaceTransition: AnyTransition {
        .opacity
    }
}

// MARK: - Shared Pressable ButtonStyle (spec §3: Button / IconButton)

struct PressScaleButtonStyle: ButtonStyle {
    let pressedScale: CGFloat

    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Environment(\.isEnabled) private var isEnabled

    init(pressedScale: CGFloat = Motion.buttonPressScale) {
        self.pressedScale = pressedScale
    }

    func makeBody(configuration: Configuration) -> some View {
        let scale = Motion.pressScale(
            isPressed: configuration.isPressed,
            isEnabled: isEnabled,
            pressedScale: pressedScale,
            reduceMotion: reduceMotion
        )
        let opacity = Motion.pressOpacity(
            isPressed: configuration.isPressed,
            isEnabled: isEnabled,
            reduceMotion: reduceMotion
        )
        let animation = Motion.pressAnimation(
            isPressed: configuration.isPressed,
            reduceMotion: reduceMotion
        )

        configuration.label
            .scaleEffect(scale)
            .opacity(opacity)
            .animation(animation, value: configuration.isPressed)
    }
}

extension ButtonStyle where Self == PressScaleButtonStyle {
    /// Standard button press style (0.97 scale down in 100 ms, bouncy spring on release).
    static var pressScale: PressScaleButtonStyle {
        PressScaleButtonStyle(pressedScale: Motion.buttonPressScale)
    }

    /// Icon button press style (0.92 scale down in 100 ms, bouncy spring on release).
    static var pressScaleIcon: PressScaleButtonStyle {
        PressScaleButtonStyle(pressedScale: Motion.iconButtonPressScale)
    }
}

// MARK: - Shared Sliding Segmented Control (spec §3: Tab / Segmented)

struct SlidingSegmentedOption<Value: Hashable>: Identifiable {
    let value: Value
    let title: String
    let identifier: String

    var id: Value { value }
}

/// Segmented selector whose active pill slides cleanly via `matchedGeometryEffect` on `Motion.snappy`.
/// Owns its own `@Namespace` so multiple instances (including inside `ViewThatFits`) never collide.
struct SlidingSegmentedControl<Value: Hashable>: View {
    let options: [SlidingSegmentedOption<Value>]
    let selection: Value
    let onSelect: (Value) -> Void

    @Environment(\.brandPalette) private var palette
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Namespace private var pillNamespace

    var body: some View {
        HStack(spacing: 4) {
            ForEach(options) { option in
                let isSelected = selection == option.value
                Button {
                    onSelect(option.value)
                } label: {
                    Text(option.title)
                        .font(.footnote.weight(isSelected ? .semibold : .medium))
                        .lineLimit(1)
                        .fixedSize(horizontal: true, vertical: false)
                        .foregroundStyle(isSelected ? palette.onPrimaryColor : palette.textSecondaryColor)
                        .animation(Motion.colorAnimation(reduceMotion: reduceMotion), value: isSelected)
                        .padding(.horizontal, 10)
                        .frame(minWidth: 44, minHeight: 38)
                        .background {
                            if isSelected {
                                pillBackground
                            }
                        }
                        .frame(minWidth: 44, minHeight: 44)
                        .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .accessibilityAddTraits(isSelected ? [.isSelected] : [])
                .accessibilityIdentifier(option.identifier)
            }
        }
        .padding(3)
        .background(
            RoundedRectangle(cornerRadius: 10, style: .continuous)
                .fill(palette.bgSubtleColor)
        )
        .fixedSize(horizontal: true, vertical: false)
        .animation(
            Motion.resolve(Motion.snappy, reduceMotion: reduceMotion, fallback: Motion.fast),
            value: selection
        )
    }

    @ViewBuilder
    private var pillBackground: some View {
        if reduceMotion {
            RoundedRectangle(cornerRadius: 8, style: .continuous)
                .fill(palette.primaryFillColor)
        } else {
            RoundedRectangle(cornerRadius: 8, style: .continuous)
                .fill(palette.primaryFillColor)
                .matchedGeometryEffect(id: "slidingSegmentedPill", in: pillNamespace)
        }
    }
}

// MARK: - Expandable Chevron (spec §3: Accordion / Expandable)

/// Chevron icon that rotates 180° in sync with its container (snaps without rotation under Reduce Motion).
struct AnimatedChevron: View {
    let isExpanded: Bool
    var font: Font = .footnote.weight(.semibold)
    let color: Color
    var animation: Animation = Motion.smooth

    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    var body: some View {
        Image(systemName: "chevron.down")
            .font(font)
            .foregroundStyle(color)
            .rotationEffect(.degrees(isExpanded ? 180 : 0))
            .animation(
                Motion.resolve(animation, reduceMotion: reduceMotion, fallback: nil),
                value: isExpanded
            )
            .accessibilityHidden(true)
    }
}

// MARK: - Result Score Count-Up (spec §3: Result screen ONLY, never exam timer)

/// Animates the total score once when `ResultView` opens using `.contentTransition(.numericText())`.
/// Under Reduce Motion or resting snapshot/unit-test rendering (`shouldAnimateOnAppear == false`),
/// immediately renders the final score without intermediate frames.
struct ResultScoreCounterText: View {
    let targetScore: Double
    let locale: AppLocale
    let shouldAnimateOnAppear: Bool
    let font: Font
    let color: Color

    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @State private var displayedScore: Double
    @State private var hasAnimatedOnce: Bool = false

    init(
        targetScore: Double,
        locale: AppLocale,
        shouldAnimateOnAppear: Bool,
        font: Font = .system(size: 44, weight: .bold).monospacedDigit(),
        color: Color
    ) {
        self.targetScore = targetScore
        self.locale = locale
        self.shouldAnimateOnAppear = shouldAnimateOnAppear
        self.font = font
        self.color = color
        _displayedScore = State(initialValue: (shouldAnimateOnAppear && targetScore > 0) ? 0 : targetScore)
    }

    private var shownScore: Double {
        Self.resolvedDisplayScore(
            targetScore: targetScore,
            displayedScore: displayedScore,
            shouldAnimateOnAppear: shouldAnimateOnAppear,
            reduceMotion: reduceMotion
        )
    }

    static func resolvedDisplayScore(
        targetScore: Double,
        displayedScore: Double,
        shouldAnimateOnAppear: Bool,
        reduceMotion: Bool
    ) -> Double {
        (reduceMotion || !shouldAnimateOnAppear) ? targetScore : displayedScore
    }

    var body: some View {
        let finalLabel = ResultFormat.formatScore(targetScore, locale: locale)
        Text(ResultFormat.formatScore(shownScore, locale: locale))
            .font(font)
            .foregroundStyle(color)
            .minimumScaleFactor(0.6)
            .lineLimit(1)
            .contentTransition(reduceMotion ? .identity : .numericText(value: shownScore))
            .accessibilityLabel(finalLabel)
            .onAppear {
                guard shouldAnimateOnAppear, !hasAnimatedOnce else { return }
                hasAnimatedOnce = true
                guard !reduceMotion, targetScore > 0 else {
                    displayedScore = targetScore
                    return
                }
                SwiftUI.withAnimation(Motion.scoreCountUp) {
                    displayedScore = targetScore
                }
            }
            .onChange(of: targetScore) { _, newScore in
                Motion.withAnimation(reduceMotion: reduceMotion, Motion.scoreCountUp) {
                    displayedScore = newScore
                }
            }
    }
}
