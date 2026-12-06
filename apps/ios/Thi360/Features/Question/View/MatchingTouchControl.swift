import SwiftUI
import UIKit

struct MatchingTouchControl: UIViewRepresentable {
    let identifier: String
    let label: String
    let actionName: String?
    let enabled: Bool
    let selected: Bool
    let activate: () -> Void
    var unpair: (name: String, perform: () -> Void)?
    var drag: ((UUID, UIGestureRecognizer.State, CGPoint) -> Bool)?

    func makeUIView(context: Context) -> MatchingCardButton {
        MatchingCardButton(type: .custom)
    }

    func updateUIView(_ button: MatchingCardButton, context: Context) {
        button.input = self
        button.isEnabled = enabled
        button.isSelected = selected
        button.hold.isEnabled = enabled && drag != nil
        button.accessibilityIdentifier = identifier
        button.accessibilityLabel = label
        button.accessibilityHint = enabled ? actionName : nil
        var actions: [UIAccessibilityCustomAction] = []
        if enabled, let actionName {
            actions.append(UIAccessibilityCustomAction(name: actionName) { [weak button] _ in
                button?.accessibilityActivate() ?? false
            })
        }
        if enabled, let name = unpair?.name {
            actions.append(UIAccessibilityCustomAction(name: name) { [weak button] _ in
                guard let button, button.isEnabled, let unpair = button.input?.unpair else { return false }
                unpair.perform()
                return true
            })
        }
        button.accessibilityCustomActions = actions
    }
}

final class MatchingCardButton: UIButton {
    var input: MatchingTouchControl?
    fileprivate lazy var hold: UILongPressGestureRecognizer = {
        let press = UILongPressGestureRecognizer(target: self, action: #selector(handleHold))
        press.minimumPressDuration = 0.15
        press.allowableMovement = 8
        return press
    }()
    private var scrollLink: CADisplayLink?
    private var lastScrollTimestamp: CFTimeInterval?
    private var contact: UUID?
    private weak var scroll: UIScrollView?
    private var finger: CGPoint = .zero
    private var consumedPress = false

    override init(frame: CGRect) {
        super.init(frame: frame)
        isExclusiveTouch = true
        isAccessibilityElement = true
        addGestureRecognizer(hold)
        addTarget(self, action: #selector(tap), for: .touchUpInside)
    }

    required init?(coder: NSCoder) { fatalError("init(coder:) is unavailable") }

    override func beginTracking(_ touch: UITouch, with event: UIEvent?) -> Bool {
        consumedPress = false
        return super.beginTracking(touch, with: event)
    }

    @objc private func tap() {
        if !consumedPress { input?.activate() }
    }

    override func accessibilityActivate() -> Bool {
        guard isEnabled, let input else { return false }
        input.activate()
        return true
    }

    @objc private func handleHold() {
        guard let window else { return }
        finger = hold.location(in: window)
        switch hold.state {
        case .began:
            consumedPress = true
            let id = UUID()
            guard input?.drag?(id, .began, finger) == true else { return }
            contact = id
            var ancestor = superview
            while let view = ancestor {
                if let host = view as? UIScrollView, host.isScrollEnabled {
                    scroll = host
                    break
                }
                ancestor = view.superview
            }
            let link = CADisplayLink(target: self, selector: #selector(scrollAtEdge(_:)))
            link.add(to: .main, forMode: .common)
            scrollLink = link
        case .changed:
            if let contact { _ = input?.drag?(contact, .changed, finger) }
        case .ended, .cancelled, .failed:
            guard let id = contact else { return }
            stopScrolling()
            _ = input?.drag?(id, hold.state, finger)
        default: break
        }
    }

    @objc private func scrollAtEdge(_ link: CADisplayLink) {
        guard let window, hold.isEnabled else { stopScrolling(); return }
        guard let scroll else { return }
        let now = link.timestamp
        defer { lastScrollTimestamp = now }
        guard let previous = lastScrollTimestamp, now > previous else { return }
        let viewport = scroll.convert(scroll.bounds, to: window)
        let edge: CGFloat = min(56, viewport.height / 5)
        guard edge > 0, (viewport.minX...viewport.maxX).contains(finger.x) else { return }
        let above = max(0, edge - (finger.y - viewport.minY))
        let below = max(0, edge - (viewport.maxY - finger.y))
        let speed = min(1, max(-1, (below - above) / edge)) * 420
        guard speed != 0 else { return }
        let minY = -scroll.adjustedContentInset.top
        let maxY = max(minY, scroll.contentSize.height + scroll.adjustedContentInset.bottom - scroll.bounds.height)
        let y = min(maxY, max(minY, scroll.contentOffset.y + speed * (now - previous)))
        if y != scroll.contentOffset.y { scroll.contentOffset.y = y }
    }

    private func stopScrolling() {
        scrollLink?.invalidate()
        scrollLink = nil
        lastScrollTimestamp = nil
        scroll = nil
        contact = nil
    }

    override func didMoveToWindow() {
        super.didMoveToWindow()
        if window == nil { stopScrolling() }
    }
}
