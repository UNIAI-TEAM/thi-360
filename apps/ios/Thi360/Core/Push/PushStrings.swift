import Foundation

enum PushStrings {
    static let table = "Push"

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
