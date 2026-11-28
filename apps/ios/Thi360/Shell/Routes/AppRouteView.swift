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
        case .catalog:
            CatalogRoutes.homeRoot(router: router, preferences: preferences, showsBrandHeader: true)
        case let .product(code):
            CatalogRoutes.product(code: code, destination: destination, router: router, preferences: preferences)
        case let .checkout(code, seenVersionNo, seenPrice):
            PaymentRoutes.checkout(
                code: code,
                seenVersionNo: seenVersionNo,
                seenPrice: seenPrice,
                destination: destination,
                router: router,
                preferences: preferences
            )
        case let .paymentResult(target):
            PaymentRoutes.paymentResult(
                target: target,
                destination: destination,
                router: router,
                preferences: preferences
            )
        case .orders:
            PaymentRoutes.orders(destination: destination, router: router, preferences: preferences)
        case let .order(orderCode):
            PaymentRoutes.order(
                orderCode: orderCode,
                destination: destination,
                router: router,
                preferences: preferences
            )
        case .myExams:
            MyExamsRoutes.myExamsRoot(router: router, preferences: preferences, showsBrandHeader: false)
        case let .history(resetFilters):
            MyExamsRoutes.historyRoot(resetFilters: resetFilters, router: router, preferences: preferences, showsBrandHeader: false)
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
