import SwiftUI
import UIKit
import XCTest

@MainActor
enum HostedViewInspector {
    struct Node {
        let identifier: String
        let label: String
        let value: String
        let traits: UIAccessibilityTraits
        let frameInWindow: CGRect
        let isEnabled: Bool
    }

    static func host<Content: View>(
        _ view: Content,
        size: CGSize = CGSize(width: 390, height: 844),
        style: UIUserInterfaceStyle = .light,
        sizeClass: UIUserInterfaceSizeClass = .compact,
        uiCategory: UIContentSizeCategory = .large,
        settleSeconds: TimeInterval = 0.08
    ) -> (UIWindow, UIHostingController<Content>) {
        let controller = UIHostingController(rootView: view)
        controller.traitOverrides.horizontalSizeClass = sizeClass
        controller.traitOverrides.userInterfaceStyle = style
        controller.traitOverrides.preferredContentSizeCategory = uiCategory

        let window: UIWindow
        if let scene = UIApplication.shared.connectedScenes.compactMap({ $0 as? UIWindowScene }).first {
            window = UIWindow(windowScene: scene)
            window.frame = CGRect(origin: .zero, size: size)
        } else {
            window = UIWindow(frame: CGRect(origin: .zero, size: size))
        }
        window.rootViewController = controller
        window.overrideUserInterfaceStyle = style
        window.makeKeyAndVisible()
        window.setNeedsLayout()
        window.layoutIfNeeded()
        RunLoop.main.run(until: Date().addingTimeInterval(settleSeconds))
        window.layoutIfNeeded()
        return (window, controller)
    }

    static func settle(window: UIWindow, seconds: TimeInterval = 0.08) {
        window.setNeedsLayout()
        window.layoutIfNeeded()
        RunLoop.main.run(until: Date().addingTimeInterval(seconds))
        window.layoutIfNeeded()
    }

    @discardableResult
    static func waitUntil(
        timeout: TimeInterval = 5.0,
        pollInterval: TimeInterval = 0.02,
        condition: @MainActor () -> Bool
    ) async -> Bool {
        let deadline = Date().addingTimeInterval(timeout)
        while Date() < deadline {
            if condition() {
                return true
            }
            RunLoop.main.run(until: Date().addingTimeInterval(min(pollInterval, 0.01)))
            let sleepNs = UInt64(max(pollInterval, 0.005) * 1_000_000_000)
            try? await Task.sleep(nanoseconds: sleepNs)
        }
        return condition()
    }

    static func collectNodes(in root: UIView, window: UIWindow) -> [Node] {
        var results: [Node] = []
        var visited = Set<ObjectIdentifier>()

        func visitChildren(of nsObject: NSObject) {
            if let elements = nsObject.accessibilityElements, !elements.isEmpty {
                for element in elements {
                    visit(element)
                }
            }
            let count = nsObject.accessibilityElementCount()
            if count != NSNotFound && count > 0 {
                for index in 0..<count {
                    if let child = nsObject.accessibilityElement(at: index) {
                        visit(child)
                    }
                }
            }
        }

        func visit(_ object: Any) {
            guard let nsObject = object as? NSObject else { return }
            let oid = ObjectIdentifier(nsObject)
            guard visited.insert(oid).inserted else { return }

            if let view = nsObject as? UIView {
                if view.isHidden || view.alpha < 0.01 { return }
                if view.isAccessibilityElement {
                    let frame = view.convert(view.bounds, to: window)
                    let textFallback = (view as? UILabel)?.text ?? (view as? UITextField)?.text ?? ""
                    results.append(
                        Node(
                            identifier: view.accessibilityIdentifier ?? "",
                            label: view.accessibilityLabel ?? textFallback,
                            value: view.accessibilityValue ?? "",
                            traits: view.accessibilityTraits,
                            frameInWindow: frame,
                            isEnabled: !view.accessibilityTraits.contains(.notEnabled)
                        )
                    )
                    return
                }
                visitChildren(of: view)
                for subview in view.subviews { visit(subview) }
                return
            }

            if nsObject.isAccessibilityElement {
                let rawFrame = nsObject.accessibilityFrame
                let frame = (!rawFrame.isNull && !rawFrame.isInfinite && !rawFrame.isEmpty)
                    ? window.convert(rawFrame, from: nil)
                    : .zero
                let identifier = (nsObject as? UIAccessibilityIdentification)?.accessibilityIdentifier ?? ""
                results.append(
                    Node(
                        identifier: identifier,
                        label: nsObject.accessibilityLabel ?? "",
                        value: nsObject.accessibilityValue ?? "",
                        traits: nsObject.accessibilityTraits,
                        frameInWindow: frame,
                        isEnabled: !nsObject.accessibilityTraits.contains(.notEnabled)
                    )
                )
            }
            visitChildren(of: nsObject)
        }

        visit(root)
        return results
    }

    static func allStrings(in root: UIView, window: UIWindow) -> [String] {
        var strings: [String] = []
        for node in collectNodes(in: root, window: window) {
            if !node.label.isEmpty { strings.append(node.label) }
            if !node.value.isEmpty { strings.append(node.value) }
        }
        for label in RecoveryViewTestHelper.findViews(ofType: UILabel.self, in: root) {
            if let text = label.text, !text.isEmpty {
                strings.append(text)
            }
        }
        return strings
    }

    static func renderPNG(window: UIWindow, size: CGSize) throws -> (UIImage, Data) {
        let format = UIGraphicsImageRendererFormat()
        format.scale = 2.0
        format.opaque = true
        let renderer = UIGraphicsImageRenderer(size: size, format: format)
        let image = renderer.image { context in
            let drew = window.drawHierarchy(in: CGRect(origin: .zero, size: size), afterScreenUpdates: true)
            if !drew {
                window.layer.render(in: context.cgContext)
            }
        }
        let png = try XCTUnwrap(image.pngData())
        return (image, png)
    }
}
