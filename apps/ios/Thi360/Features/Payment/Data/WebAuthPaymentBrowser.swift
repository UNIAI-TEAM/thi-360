import AuthenticationServices
import Foundation
import SafariServices
import UIKit

@MainActor
protocol PaymentAuthSessionControlling: AnyObject {
    var prefersEphemeralWebBrowserSession: Bool { get set }
    var presentationContextProvider: (any ASWebAuthenticationPresentationContextProviding)? { get set }
    func start() -> Bool
    func cancel()
}

extension ASWebAuthenticationSession: PaymentAuthSessionControlling {}

@MainActor
final class WebAuthPaymentBrowser: NSObject, PaymentBrowser, ASWebAuthenticationPresentationContextProviding, SFSafariViewControllerDelegate {
    typealias AuthSessionFactory = @MainActor (
        URL,
        String,
        String,
        @escaping @Sendable (URL?, (any Error)?) -> Void
    ) -> any PaymentAuthSessionControlling

    typealias SafariFallbackPresenter = @MainActor (URL, @escaping @MainActor () -> Void) -> Bool

    let callbackScheme: String
    let callbackHost: String
    private let callbackPath: String
    private let authSessionFactory: AuthSessionFactory
    private let customSafariFallbackPresenter: SafariFallbackPresenter?
    private let onFallbackDismissed: @MainActor () -> Void

    private var activeSession: (any PaymentAuthSessionControlling)?
    private var activeSafariDismissCallback: (@MainActor () -> Void)?

    init(
        callbackScheme: String? = nil,
        callbackHost: String? = nil,
        callbackPath: String = PaymentReturnLink.returnPath,
        authSessionFactory: AuthSessionFactory? = nil,
        safariFallbackPresenter: SafariFallbackPresenter? = nil,
        onFallbackDismissed: @escaping @MainActor () -> Void = {}
    ) {
        let resolvedScheme: String
        let resolvedHost: String
        if let callbackHost {
            resolvedScheme = callbackScheme ?? "https"
            resolvedHost = callbackHost
        } else {
            let webBaseURL = AppEnvironment.current.webBaseURL
            resolvedScheme = callbackScheme ?? (webBaseURL.scheme ?? "https")
            resolvedHost = webBaseURL.host ?? ""
        }
        self.callbackScheme = resolvedScheme.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        self.callbackHost = resolvedHost.trimmingCharacters(in: .whitespacesAndNewlines)
        self.callbackPath = callbackPath
        self.onFallbackDismissed = onFallbackDismissed
        self.authSessionFactory = authSessionFactory ?? { url, host, path, completion in
            ASWebAuthenticationSession(
                url: url,
                callback: .https(host: host, path: path),
                completionHandler: completion
            )
        }
        self.customSafariFallbackPresenter = safariFallbackPresenter
        super.init()
    }

    static func isEligibleForHTTPSCallback(scheme: String, host: String) -> Bool {
        let normalizedScheme = scheme.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        guard normalizedScheme == "https" else {
            return false
        }
        let normalizedHost = host
            .trimmingCharacters(in: .whitespacesAndNewlines)
            .lowercased()
            .trimmingCharacters(in: CharacterSet(charactersIn: "."))
        guard !normalizedHost.isEmpty else {
            return false
        }
        if normalizedHost == "localhost"
            || normalizedHost.hasSuffix(".localhost")
            || normalizedHost.contains(":")
            || isIPv4Literal(normalizedHost)
        {
            return false
        }
        return true
    }

    static func isAssociatedDomainsUnavailableError(_ error: (any Error)?) -> Bool {
        guard let error else { return false }
        let markers = [
            "not associated",
            "associated domains",
            "webcredentials"
        ]
        var queue: [NSError] = [error as NSError]
        var visited = Set<ObjectIdentifier>()
        var steps = 0

        while !queue.isEmpty && steps < 8 {
            let current = queue.removeFirst()
            guard visited.insert(ObjectIdentifier(current)).inserted else { continue }
            steps += 1

            let candidates: [String?] = [
                current.localizedDescription,
                current.localizedFailureReason,
                current.userInfo[NSDebugDescriptionErrorKey] as? String
            ]
            for text in candidates.compactMap({ $0 }) {
                let lowered = text.lowercased()
                if markers.contains(where: { lowered.contains($0) }) {
                    return true
                }
            }

            if let underlying = current.userInfo[NSUnderlyingErrorKey] as? any Error {
                queue.append(underlying as NSError)
            }
            if let multiple = current.userInfo[NSMultipleUnderlyingErrorsKey] as? [any Error] {
                queue.append(contentsOf: multiple.map { $0 as NSError })
            }
        }
        return false
    }

    func open(_ url: URL) async -> PaymentBrowserOutcome {
        guard Self.isEligibleForHTTPSCallback(scheme: callbackScheme, host: callbackHost) else {
            return presentSafariFallback(url: url) ? .openedFallback : .failedToOpen
        }

        return await withCheckedContinuation { continuation in
            var resumed = false
            let finish: @MainActor (PaymentBrowserOutcome) -> Void = { [weak self] outcome in
                guard !resumed else { return }
                resumed = true
                self?.activeSession = nil
                continuation.resume(returning: outcome)
            }

            let session = authSessionFactory(url, callbackHost, callbackPath) { [weak self] callbackURL, error in
                Task { @MainActor in
                    if let callbackURL {
                        finish(.callback(callbackURL))
                        return
                    }
                    // iOS 18+ SafariViewService reports missing Associated Domains (webcredentials) as
                    // ASWebAuthenticationSessionError.canceledLogin (Code=1); fall back to Safari instead of .dismissed.
                    if let authError = error as? ASWebAuthenticationSessionError,
                       authError.code == .canceledLogin,
                       !Self.isAssociatedDomainsUnavailableError(error)
                    {
                        finish(.dismissed)
                        return
                    }
                    if let self, self.presentSafariFallback(url: url) {
                        finish(.openedFallback)
                    } else {
                        finish(.failedToOpen)
                    }
                }
            }

            session.prefersEphemeralWebBrowserSession = true
            session.presentationContextProvider = self
            activeSession = session

            let started = session.start()
            if !started {
                activeSession = nil
                if presentSafariFallback(url: url) {
                    finish(.openedFallback)
                } else {
                    finish(.failedToOpen)
                }
            }
        }
    }

    func presentationAnchor(for session: ASWebAuthenticationSession) -> ASPresentationAnchor {
        Self.activeKeyWindow() ?? ASPresentationAnchor()
    }

    nonisolated func safariViewControllerDidFinish(_ controller: SFSafariViewController) {
        Task { @MainActor in
            let callback = self.activeSafariDismissCallback
            self.activeSafariDismissCallback = nil
            callback?()
        }
    }

    private func presentSafariFallback(url: URL) -> Bool {
        if let customSafariFallbackPresenter {
            return customSafariFallbackPresenter(url, onFallbackDismissed)
        }
        guard let scheme = url.scheme?.lowercased(), scheme == "http" || scheme == "https" else {
            return false
        }
        guard let presenter = Self.topViewController() else {
            return false
        }
        let configuration = SFSafariViewController.Configuration()
        configuration.entersReaderIfAvailable = false
        let safariVC = SFSafariViewController(url: url, configuration: configuration)
        safariVC.delegate = self
        safariVC.modalPresentationStyle = .pageSheet
        activeSafariDismissCallback = onFallbackDismissed
        if let dismissing = presenter.presentedViewController, dismissing.isBeingDismissed {
            if let coordinator = dismissing.transitionCoordinator {
                coordinator.animate(alongsideTransition: nil) { _ in
                    guard presenter.presentedViewController == nil else { return }
                    presenter.present(safariVC, animated: true)
                }
            } else {
                DispatchQueue.main.async {
                    guard presenter.presentedViewController == nil else { return }
                    presenter.present(safariVC, animated: true)
                }
            }
        } else {
            presenter.present(safariVC, animated: true)
        }
        return true
    }

    private static func isIPv4Literal(_ host: String) -> Bool {
        let parts = host.split(separator: ".", omittingEmptySubsequences: false)
        guard parts.count == 4 else { return false }
        return parts.allSatisfy { part in
            (1...3).contains(part.count) && part.allSatisfy { $0.isASCII && $0.isNumber }
        }
    }

    private static func activeKeyWindow() -> UIWindow? {
        let scenes = UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }
        let foregroundScenes = scenes.filter {
            $0.activationState == .foregroundActive || $0.activationState == .foregroundInactive
        }
        let windows = (foregroundScenes.isEmpty ? scenes : foregroundScenes).flatMap(\.windows)
        return windows.first(where: { $0.isKeyWindow && $0.rootViewController != nil })
            ?? windows.first(where: { $0.rootViewController != nil })
    }

    private static func topViewController() -> UIViewController? {
        var controller = activeKeyWindow()?.rootViewController
        while let presented = controller?.presentedViewController, !presented.isBeingDismissed {
            controller = presented
        }
        return controller
    }
}
