import SwiftUI

struct AppRouteView: View {
    let route: AppRoute
    let destination: Destination
    @Bindable var router: AppRouter
    @Bindable var preferences: AppPreferences
    var legalRepository: LegalRepository = LegalRepository()
    var webBaseURL: URL = AppEnvironment.current.webBaseURL

    var body: some View {
        switch route {
        case let .support(screen):
            SupportRouteView(screen: screen, router: router, locale: preferences.locale)
        case .orders:
            OrderRoutes.orders(destination: destination, router: router, preferences: preferences)
        case let .order(orderCode):
            OrderRoutes.order(
                orderCode: orderCode,
                destination: destination,
                router: router,
                preferences: preferences
            )
        case .myExams:
            MyExamsRoutes.myExamsRoot(router: router, preferences: preferences, showsBrandHeader: false)
        case .notifications:
            NotificationsRoutes.notifications(router: router, preferences: preferences)
        case let .announcementDetail(announcement):
            AnnouncementDetailView(
                announcement: announcement,
                locale: preferences.locale,
                webBaseURL: webBaseURL
            )
        case let .history(resetFilters):
            MyExamsRoutes.historyRoot(resetFilters: resetFilters, router: router, preferences: preferences, showsBrandHeader: false)
        case let .analysis(target):
            AnalysisRoutes.analysis(
                target: target,
                router: router,
                preferences: preferences,
                webBaseURL: webBaseURL
            )
        case let .prepare(entitlementId):
            PrepareRoutes.prepare(
                entitlementId: entitlementId,
                destination: destination,
                router: router,
                preferences: preferences
            )
        case let .attempt(attemptId):
            AttemptRoutes.attempt(
                attemptId: attemptId,
                destination: destination,
                router: router,
                preferences: preferences
            )
        case let .result(attemptId):
            ResultRoutes.result(
                attemptId: attemptId,
                destination: destination,
                router: router,
                preferences: preferences
            )
        case let .review(attemptId):
            ResultRoutes.review(
                attemptId: attemptId,
                destination: destination,
                router: router,
                preferences: preferences
            )
        case let .reviewItem(attemptId, itemId):
            ResultRoutes.review(
                attemptId: attemptId,
                focusItemId: itemId,
                destination: destination,
                router: router,
                preferences: preferences
            )
        case .profile:
            ProfileRoutes.profile(destination: destination, router: router, preferences: preferences)
        case .profileVerifyEmail:
            ProfileRoutes.profileVerifyEmail(destination: destination, router: router, preferences: preferences)
        case .deleteAccount:
            ProfileRoutes.deleteAccount(destination: destination, router: router, preferences: preferences)
        case let .legal(legalId):
            LegalDocumentView(
                legalId: legalId,
                preferences: preferences,
                repository: legalRepository,
                webBaseURL: webBaseURL
            )
        }
    }
}
