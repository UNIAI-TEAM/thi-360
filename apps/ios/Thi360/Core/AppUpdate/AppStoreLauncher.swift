import Foundation
import UIKit

@MainActor
protocol AppStoreLaunching {
    func openAppStore()
}

@MainActor
struct AppStoreLauncher: AppStoreLaunching {
    static let appStoreID = "6845434387"
    static let appStoreURL = URL(string: "https://apps.apple.com/app/id\(appStoreID)")!

    private let openURL: @MainActor (URL) -> Void

    init(openURL: @escaping @MainActor (URL) -> Void = { url in
        UIApplication.shared.open(url)
    }) {
        self.openURL = openURL
    }

    func openAppStore() {
        openURL(Self.appStoreURL)
    }
}
