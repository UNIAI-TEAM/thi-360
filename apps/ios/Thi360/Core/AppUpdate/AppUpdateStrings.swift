import Foundation

enum AppUpdateStrings {
    static let table = "AppUpdate"

    static func text(
        _ key: String,
        locale: AppLocale,
        replacements: [String: String] = [:],
        bundle: Bundle = .main
    ) -> String {
        AppStrings.text(
            key,
            table: table,
            locale: locale,
            replacements: replacements,
            bundle: bundle
        )
    }
}
