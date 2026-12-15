import SwiftUI

enum AnalysisRoutes {
    static let analysisSpansBothPanesOnPhoneBook = true

    @MainActor
    static func analysisRoot(
        target: AnalysisRouteTarget,
        targetVersion: Int,
        router: AppRouter,
        preferences: AppPreferences,
        showsBrandHeader: Bool,
        webBaseURL: URL = AppEnvironment.current.webBaseURL
    ) -> some View {
        AnalysisRouteHostView(
            target: target,
            router: router,
            preferences: preferences,
            showsBrandHeader: showsBrandHeader,
            isRootTab: true,
            webBaseURL: webBaseURL
        )
        .id(targetVersion)
    }

    @MainActor
    static func analysisEmptyDetail(
        router: AppRouter? = nil,
        preferences: AppPreferences
    ) -> some View {
        let _ = (router, preferences)
        return Color.clear
    }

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
            showsBrandHeader: false,
            isRootTab: false,
            webBaseURL: webBaseURL
        )
        .id(target)
    }
}

private struct AnalysisRouteHostView: View {
    let target: AnalysisRouteTarget
    @Bindable var router: AppRouter
    @Bindable var preferences: AppPreferences
    let showsBrandHeader: Bool
    let isRootTab: Bool
    let webBaseURL: URL

    @Environment(\.sessionStore) private var sessionStore
    @Environment(\.connectivityMonitor) private var connectivityMonitor
    @Environment(\.openURL) private var openURL
    @Environment(\.brandPalette) private var palette
    @Environment(\.horizontalSizeClass) private var horizontalSizeClass
    @Environment(\.shellWidth) private var shellWidth
    @State private var viewModel: AnalysisViewModel?

    private var shouldActivate: Bool {
        !isRootTab || router.selectedDestination == .analysis
    }

    var body: some View {
        Group {
            if let sessionStore {
                if let vm = viewModel {
                    AnalysisScreen(
                        viewModel: vm,
                        locale: preferences.locale,
                        showsNavigationTitle: !isRootTab,
                        showsPageHeader: isRootTab,
                        showsBrandHeader: showsBrandHeader,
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
                        .frame(maxWidth: .infinity, maxHeight: .infinity)
                        .background(palette.bgPageColor.ignoresSafeArea())
                        .task(id: shouldActivate) {
                            guard shouldActivate, viewModel == nil else { return }
                            viewModel = AnalysisViewModel(
                                api: AnalysisAPI(apiClient: sessionStore.apiClient),
                                initialTarget: target,
                                connectivityMonitor: connectivityMonitor,
                                realtimeHub: sessionStore.realtimeHub
                            )
                        }
                }
            } else {
                ScrollView {
                    VStack(alignment: .leading, spacing: 16) {
                        if showsBrandHeader {
                            BrandWordmarkHeader(locale: preferences.locale)
                        }
                        VStack(alignment: .leading, spacing: 6) {
                            Text(AnalysisStrings.text("analysis.pageTitle", locale: preferences.locale))
                                .font(.largeTitle.weight(.bold))
                                .foregroundStyle(palette.textColor)
                                .fixedSize(horizontal: false, vertical: true)
                                .accessibilityAddTraits(.isHeader)
                                .accessibilityIdentifier("analysis.heading")

                            Text(AnalysisStrings.text("analysis.subtitle", locale: preferences.locale))
                                .font(.subheadline)
                                .foregroundStyle(palette.textMutedColor)
                                .fixedSize(horizontal: false, vertical: true)
                                .accessibilityIdentifier("analysis.subtitle")
                        }
                    }
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .padding(.horizontal, ScreenSpacing.horizontalPadding(horizontalSizeClass: horizontalSizeClass, shellWidth: shellWidth))
                    .padding(.vertical, 16)
                }
                .background(palette.bgPageColor.ignoresSafeArea())
                .accessibilityElement(children: .contain)
                .accessibilityIdentifier("analysis.screen")
            }
        }
    }
}
