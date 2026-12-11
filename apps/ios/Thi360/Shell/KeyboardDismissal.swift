import SwiftUI
import UIKit

/// App-wide way out of the keyboard (UNI-3225): a tap anywhere outside a text input ends editing,
/// on every screen (exam answers, login, register OTP number pad, profile, search, support editor)
/// without per-screen code and without a "Done" bar above the keyboard.
@MainActor
final class KeyboardDismissal: NSObject, UIGestureRecognizerDelegate {
    static let shared = KeyboardDismissal()

    private var observer: NSObjectProtocol?

    /// Installs the tap recognizer on every window that becomes key, now and later (sheets, covers).
    func start() {
        guard observer == nil else { return }
        observer = NotificationCenter.default.addObserver(
            forName: UIWindow.didBecomeKeyNotification,
            object: nil,
            queue: .main
        ) { notification in
            guard let window = notification.object as? UIWindow else { return }
            MainActor.assumeIsolated { KeyboardDismissal.shared.install(on: window) }
        }
        for scene in UIApplication.shared.connectedScenes {
            guard let windowScene = scene as? UIWindowScene else { continue }
            windowScene.windows.forEach(install(on:))
        }
    }

    func install(on window: UIWindow) {
        let alreadyInstalled = window.gestureRecognizers?.contains { $0.delegate === self } ?? false
        guard !alreadyInstalled else { return }
        let tap = UITapGestureRecognizer(target: self, action: #selector(endEditing(_:)))
        tap.cancelsTouchesInView = false
        tap.delegate = self
        window.addGestureRecognizer(tap)
    }

    @objc private func endEditing(_ recognizer: UITapGestureRecognizer) {
        recognizer.view?.endEditing(true)
        // The first responder is not always a subview the window walk reaches (newer SwiftUI fields),
        // so also tell whatever holds the keyboard to let go.
        UIApplication.shared.sendAction(#selector(UIResponder.resignFirstResponder), to: nil, from: nil, for: nil)
    }

    /// Taps that land on a text input (or inside one) keep the keyboard, so moving between fields works.
    static func keepsKeyboard(for touchedView: UIView?) -> Bool {
        var view = touchedView
        while let current = view {
            if current is UITextField || current is UITextView || current is UISearchBar { return true }
            view = current.superview
        }
        return false
    }

    func gestureRecognizer(_ gestureRecognizer: UIGestureRecognizer, shouldReceive touch: UITouch) -> Bool {
        !Self.keepsKeyboard(for: touch.view)
    }

    func gestureRecognizer(
        _ gestureRecognizer: UIGestureRecognizer,
        shouldRecognizeSimultaneouslyWith otherGestureRecognizer: UIGestureRecognizer
    ) -> Bool {
        true
    }
}
