import SwiftUI

enum AnalysisRoutes {
    @MainActor
    static func analysis(
        target: AnalysisRouteTarget,
        router: AppRouter,
        preferences: AppPreferences,
        webBaseURL: URL = AppEnvironment.current.webBaseURL
    ) -> some View {
        AnalysisRouteHostView(
            target: target,
            router: router,
            preferences: preferences,
            webBaseURL: webBaseURL
        )
        .id(target)
    }
}

private struct AnalysisRouteHostView: View {
    let target: AnalysisRouteTarget
    @Bindable var router: AppRouter
    @Bindable var preferences: AppPreferences
    let webBaseURL: URL

    @Environment(\.sessionStore) private var sessionStore
    @Environment(\.connectivityMonitor) private var connectivityMonitor
    @Environment(\.openURL) private var openURL
    @Environment(\.brandPalette) private var palette
    @State private var viewModel: AnalysisViewModel?

    var body: some View {
        Group {
            if let sessionStore {
                if let vm = viewModel {
                    AnalysisScreen(
                        viewModel: vm,
                        locale: preferences.locale,
                        showsNavigationTitle: true,
                        embeddedInScrollView: false,
                        onOpenPrepare: { entitlementId in
                            router.openPrepare(entitlementId: entitlementId)
                        },
                        onOpenReviewItem: { attemptId, itemId in
                            router.openReview(attemptId: attemptId, focusItemId: itemId)
                        },
                        onOpenStorefront: { kindCode in
                            let url = AnalysisFormat.storefrontURL(webBaseURL: webBaseURL, kindCode: kindCode)
                            openURL(url)
                        },
                        onGoMyExams: {
                            router.switchTab(.myExams, reload: true)
                        },
                        onReportAi: { outputId in
                            router.openSupport(.aiFeedback(outputId: outputId))
                        }
                    )
                } else {
                    Color.clear
                        .onAppear {
                            viewModel = AnalysisViewModel(
                                api: AnalysisAPI(apiClient: sessionStore.apiClient),
                                initialTarget: target,
                                connectivityMonitor: connectivityMonitor
                            )
                        }
                }
            } else {
                VStack(spacing: 12) {
                    Text(AnalysisStrings.text("analysis.pageTitle", locale: preferences.locale))
                        .font(.headline)
                        .foregroundStyle(palette.textColor)
                }
                .frame(maxWidth: .infinity, maxHeight: .infinity)
                .background(palette.bgPageColor.ignoresSafeArea())
                .accessibilityIdentifier(AppRoute.analysis(target).accessibilityIdentifier)
            }
        }
    }
}
