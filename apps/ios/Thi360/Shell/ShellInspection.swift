#if DEBUG
import SwiftUI
import UIKit

@MainActor
enum ShellInspection {
    private struct WeakAnchor {
        weak var view: UIView?
    }

    private static var duoTabBarAnchors: [ObjectIdentifier: WeakAnchor] = [:]

    private static func registerDuoTabBarAnchor(_ view: UIView) {
        duoTabBarAnchors[ObjectIdentifier(view)] = WeakAnchor(view: view)
    }

    private static func unregisterDuoTabBarAnchor(_ view: UIView) {
        duoTabBarAnchors.removeValue(forKey: ObjectIdentifier(view))
    }

    static func duoCustomTabBarCount(in root: UIView) -> Int {
        duoTabBarAnchors = duoTabBarAnchors.filter { $0.value.view != nil }
        return duoTabBarAnchors.values.reduce(0) { count, entry in
            guard let view = entry.view,
                  let window = view.window,
                  !window.isHidden,
                  view.isDescendant(of: root),
                  !isHiddenInHierarchy(view, upTo: root)
            else {
                return count
            }
            return count + 1
        }
    }

    private static func isHiddenInHierarchy(_ view: UIView, upTo root: UIView) -> Bool {
        var current: UIView? = view
        while let candidate = current {
            if candidate.isHidden || candidate.alpha <= 0.01 {
                return true
            }
            if candidate === root {
                return false
            }
            current = candidate.superview
        }
        return false
    }

    private final class AnchorView: UIView {
        override init(frame: CGRect) {
            super.init(frame: frame)
            isUserInteractionEnabled = false
            backgroundColor = .clear
            isOpaque = false
            isAccessibilityElement = false
            accessibilityElementsHidden = true
        }

        @available(*, unavailable)
        required init?(coder: NSCoder) {
            nil
        }

        override func didMoveToWindow() {
            super.didMoveToWindow()
            if window != nil {
                ShellInspection.registerDuoTabBarAnchor(self)
            } else {
                ShellInspection.unregisterDuoTabBarAnchor(self)
            }
        }
    }

    private struct DuoTabBarAnchor: UIViewRepresentable {
        func makeUIView(context: Context) -> AnchorView {
            let view = AnchorView(frame: .zero)
            ShellInspection.registerDuoTabBarAnchor(view)
            return view
        }

        func updateUIView(_ uiView: AnchorView, context: Context) {}

        static func dismantleUIView(_ uiView: AnchorView, coordinator: ()) {
            ShellInspection.unregisterDuoTabBarAnchor(uiView)
        }
    }

    static func duoTabBarAnchor() -> some View {
        DuoTabBarAnchor()
            .allowsHitTesting(false)
            .accessibilityHidden(true)
    }
}
#endif
