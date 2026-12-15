import Foundation

enum UnknownDataStrings {
    static let table = "UnknownData"

    static func text(
        _ key: String,
        locale: AppLocale,
        replacements: [String: String] = [:],
        bundle: Bundle = .main
    ) -> String {
        AppStrings.text(key, table: table, locale: locale, replacements: replacements, bundle: bundle)
    }

    static func updateToView(locale: AppLocale, bundle: Bundle = .main) -> String {
        text("unknown.status.updateToView", locale: locale, bundle: bundle)
    }

    static func notificationBody(locale: AppLocale, bundle: Bundle = .main) -> String {
        text("unknown.notification.body", locale: locale, bundle: bundle)
    }

    static func questionMessage(locale: AppLocale, bundle: Bundle = .main) -> String {
        text("unknown.question.message", locale: locale, bundle: bundle)
    }

    static func attemptStateTitle(locale: AppLocale, bundle: Bundle = .main) -> String {
        text("unknown.attemptState.title", locale: locale, bundle: bundle)
    }

    static func attemptStateMessage(locale: AppLocale, bundle: Bundle = .main) -> String {
        text("unknown.attemptState.message", locale: locale, bundle: bundle)
    }

    static func attemptStateReload(locale: AppLocale, bundle: Bundle = .main) -> String {
        text("unknown.attemptState.reload", locale: locale, bundle: bundle)
    }
}
