import SwiftUI
import UIKit

struct MyExamsScreen: View {
    @Bindable var feed: MyExamsFeed
    @Bindable var router: AppRouter
    let locale: AppLocale
    let showsBrandHeader: Bool
    var supportContact: SupportContact = AppEnvironment.current.supportContact
    var onFocusBundleGroup: ((String) -> Void)? = nil
    var webBaseURL: URL = AppEnvironment.current.webBaseURL
    var openExternalURL: @MainActor (URL) async -> Bool = { await UIApplication.shared.open($0) }
    var notificationBellModel: NotificationBellModel? = nil
    var onOpenNotifications: (() -> Void)? = nil

    @Environment(\.brandPalette) private var palette
    @Environment(\.connectivityMonitor) private var connectivityMonitor
    @Environment(\.horizontalSizeClass) private var horizontalSizeClass
    @Environment(\.shellWidth) private var shellWidth
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Environment(\.scenePhase) private var scenePhase
    @AccessibilityFocusState private var focusedBundleId: String?

    private var isRegularWidth: Bool {
        horizontalSizeClass == .regular || shellWidth == .twoColumn
    }

    private var navigationHandler: MyExamsNavigationHandler {
        MyExamsNavigationHandler(router: router, debouncer: feed.navigationDebouncer)
    }

    func triggerCardAction(_ action: MyExamCardButtonAction) {
        navigationHandler.handleCardAction(action)
    }

    func triggerOrderDetail(orderCode: String) {
        navigationHandler.openOrderDetail(orderCode: orderCode)
    }

    func moreExamsLink(isOnline: @escaping @MainActor () -> Bool) -> MoreExamsLink {
        MoreExamsLink(
            webBaseURL: webBaseURL,
            debouncer: feed.navigationDebouncer,
            isOnline: isOnline,
            open: openExternalURL
        )
    }

    private func moreExamsButton(identifier: String) -> some View {
        let monitor = connectivityMonitor
        return MoreExamsButton(
            link: moreExamsLink(isOnline: { monitor?.isOnline ?? true }),
            locale: locale,
            identifier: identifier
        )
    }

    private var gridColumns: [GridItem] {
        if isRegularWidth {
            return [
                GridItem(.flexible(), spacing: 16, alignment: .top),
                GridItem(.flexible(), spacing: 16, alignment: .top)
            ]
        }
        return [GridItem(.flexible(), spacing: 16, alignment: .top)]
    }

    private var greetingSubtitle: String {
        MyExamsStrings.text(
            "home.subtitle",
            locale: locale,
            replacements: ["name": feed.greetingDisplayName]
        )
    }

    private var loadTaskKey: String {
        "\(ObjectIdentifier(feed)):\(router.selectedDestination == .myExams):\(router.reloadCount(for: .myExams))"
    }

    var body: some View {
        ScrollViewReader { proxy in
            ScrollView {
                VStack(alignment: .leading, spacing: 16) {
                    if showsBrandHeader {
                        BrandWordmarkHeader(locale: locale)
                    }

                    HStack(alignment: .top, spacing: 12) {
                        VStack(alignment: .leading, spacing: 6) {
                            Text(MyExamsStrings.text("home.pageTitle", locale: locale))
                                .font(.largeTitle.weight(.bold))
                                .foregroundStyle(palette.textColor)
                                .fixedSize(horizontal: false, vertical: true)
                                .accessibilityAddTraits(.isHeader)
                                .accessibilityIdentifier("myExams.heading")

                            Text(greetingSubtitle)
                                .font(.subheadline)
                                .foregroundStyle(palette.textMutedColor)
                                .fixedSize(horizontal: false, vertical: true)
                                .accessibilityIdentifier("myExams.greeting")
                        }
                        .frame(maxWidth: .infinity, alignment: .leading)

                        if let notificationBellModel {
                            NotificationBellButton(
                                model: notificationBellModel,
                                locale: locale,
                                action: {
                                    if let onOpenNotifications {
                                        onOpenNotifications()
                                    } else {
                                        router.openNotifications()
                                    }
                                }
                            )
                        }
                    }

                    contentBody(scrollProxy: proxy)
                }
                .frame(maxWidth: .infinity, alignment: .leading)
                .padding(.horizontal, ScreenSpacing.horizontalPadding(horizontalSizeClass: horizontalSizeClass, shellWidth: shellWidth))
                .padding(.vertical, 16)
            }
            .refreshable {
                await feed.pullToRefresh()
            }
            .accessibilityIdentifier("myExams.scrollView")
        }
        .background(palette.bgPageColor.ignoresSafeArea())
        .task(id: loadTaskKey) {
            guard router.selectedDestination == .myExams else { return }
            notificationBellModel?.start(isSceneActive: scenePhase == .active)
            await feed.loadOnAppear(reloadToken: router.reloadCount(for: .myExams))
        }
        .onChange(of: scenePhase) { _, newPhase in
            notificationBellModel?.setSceneActive(newPhase == .active)
        }
        .onChange(of: router.selectedDestination) { oldDestination, newDestination in
            if oldDestination == .myExams && newDestination != .myExams {
                feed.markLeftTab()
                notificationBellModel?.stop()
            }
        }
        .onChange(of: router.path(for: .myExams).count) { oldCount, newCount in
            if newCount < oldCount && newCount == 0 && router.selectedDestination == .myExams {
                Task {
                    await feed.reloadKeepingExisting()
                    await notificationBellModel?.refreshUnreadCountNow()
                }
            }
        }
        .onChange(of: router.presentedAttempt) { oldAttempt, newAttempt in
            if oldAttempt != nil && newAttempt == nil && router.selectedDestination == .myExams {
                Task { await feed.reloadKeepingExisting() }
            }
        }
        .onDisappear {
            notificationBellModel?.stop()
            if router.presentedAttempt != nil
                || router.isPresentingChangePassword
                || router.selectedDestination != .myExams
                || !router.path(for: .myExams).isEmpty
            {
                feed.markLeftTab()
            }
        }
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier("myExams.screen")
    }

    var renderedStrings: [String] {
        var out: [String] = [
            MyExamsStrings.text("home.pageTitle", locale: locale),
            greetingSubtitle
        ]
        switch feed.loadState {
        case .loading:
            out.append(AppStrings.common("common.loading", locale: locale))
        case .empty:
            out.append(MyExamsStrings.text("home.emptyTitle", locale: locale))
            out.append(MyExamsStrings.text("home.emptyDescription", locale: locale))
            out.append(MyExamsStrings.text("home.moreExams.action", locale: locale))
        case let .failed(kind, _, _):
            if kind == .offline {
                out.append(AppStrings.common("common.offline.title", locale: locale))
                out.append(AppStrings.common("common.offline.description", locale: locale))
                out.append(AppStrings.common("common.retry", locale: locale))
            } else {
                out.append(MyExamsStrings.text("home.errorTitle", locale: locale))
                out.append(MyExamsStrings.text("home.errorDescription", locale: locale))
                out.append(AppStrings.common("common.retry", locale: locale))
            }
        case let .loaded(cards, stale):
            if stale {
                let banner = MyExamsStaleBannerView(
                    lastLoadedAt: feed.lastLoadedAt,
                    isReloading: feed.isReloading,
                    locale: locale,
                    onRetry: {}
                )
                out.append(contentsOf: banner.renderedStrings)
            }
            let grouped = MyExamsLayout.group(cards)
            out.append(MyExamsStrings.text("home.sectionTitle", locale: locale))
            out.append(MyExamsStrings.plural("home.examCount", count: grouped.count, locale: locale))
            if !grouped.checking.isEmpty {
                out.append(MyExamsStrings.text("home.checking.sectionTitle", locale: locale))
                for card in grouped.checking {
                    out.append(
                        contentsOf: CheckingExamCardView(
                            card: card,
                            supportContact: supportContact,
                            isReloading: feed.isReloading,
                            locale: locale,
                            onViewOrder: { _ in },
                            onReload: {}
                        ).renderedStrings
                    )
                }
            }
            for group in grouped.bundleGroups {
                out.append(group.ref.name)
                out.append(MyExamsStrings.plural("home.examCount", count: group.totalCount, locale: locale))
                out.append(group.ref.code)
                for card in group.cards {
                    out.append(contentsOf: MyExamCardView(card: card, locale: locale, onAction: { _ in }).renderedStrings)
                }
                for ref in group.crossRefs {
                    let parts = MyExamsStrings.crossReferenceParts(
                        examName: ref.examName,
                        bundleName: ref.primaryBundle.name,
                        locale: locale
                    )
                    out.append(parts.prefix + parts.examName + parts.middle + parts.bundleName + parts.suffix)
                }
                out.append(MyExamsStrings.text("bundle.home.groupFootnote", locale: locale))
            }
            if !grouped.standalone.isEmpty {
                if grouped.showsStandaloneHeading {
                    out.append(MyExamsStrings.text("bundle.home.standaloneHeading", locale: locale))
                    out.append(MyExamsStrings.plural("home.examCount", count: grouped.standalone.count, locale: locale))
                }
                for card in grouped.standalone {
                    out.append(contentsOf: MyExamCardView(card: card, locale: locale, onAction: { _ in }).renderedStrings)
                }
            }
            out.append(MyExamsStrings.text("home.moreExams.action", locale: locale))
        }
        return out
    }

    private var loadStatePhase: Int {
        switch feed.loadState {
        case .loading: 0
        case .empty: 1
        case .failed: 2
        case .loaded: 3
        }
    }

    @ViewBuilder
    private func contentBody(scrollProxy: ScrollViewProxy) -> some View {
        Group {
            switch feed.loadState {
            case .loading:
                MyExamsSkeletonView(locale: locale, isRegularWidth: isRegularWidth)
                    .transition(Motion.contentReplaceTransition)

            case .empty:
                emptyStateCard
                    .transition(Motion.contentReplaceTransition)

            case let .failed(kind, canRetry, retryAfter):
                Group {
                    if kind == .offline {
                        LoadStateView(
                            state: LoadState<Void>.failed(kind: .offline, canRetry: canRetry, retryAfter: retryAfter),
                            locale: locale,
                            onRetry: {
                                Task { await feed.retryFromError() }
                            }
                        ) { _ in
                            EmptyView()
                        }
                    } else {
                        errorStateCard
                    }
                }
                .transition(Motion.contentReplaceTransition)

            case let .loaded(cards, stale):
                let grouped = MyExamsLayout.group(cards)
                VStack(alignment: .leading, spacing: 16) {
                    if stale {
                        MyExamsStaleBannerView(
                            lastLoadedAt: feed.lastLoadedAt,
                            isReloading: feed.isReloading,
                            locale: locale,
                            onRetry: {
                                Task { await feed.retryFromStaleBanner() }
                            }
                        )
                        .transition(Motion.bannerTransition(edge: .top, reduceMotion: reduceMotion))
                    }

                    sectionHeader(count: grouped.count)

                    if !grouped.checking.isEmpty {
                        VStack(alignment: .leading, spacing: 10) {
                            Text(MyExamsStrings.text("home.checking.sectionTitle", locale: locale))
                                .font(.footnote.weight(.semibold))
                                .foregroundStyle(palette.textMutedColor)
                                .textCase(.uppercase)
                                .accessibilityAddTraits(.isHeader)
                                .accessibilityIdentifier("myExams.checking.sectionTitle")

                            LazyVGrid(columns: gridColumns, alignment: .leading, spacing: 16) {
                                ForEach(grouped.checking) { card in
                                    CheckingExamCardView(
                                        card: card,
                                        supportContact: supportContact,
                                        isReloading: feed.isReloading,
                                        locale: locale,
                                        onViewOrder: { orderCode in
                                            navigationHandler.openOrderDetail(orderCode: orderCode)
                                        },
                                        onReload: {
                                            Task { await feed.reloadFromCheckingCard() }
                                        }
                                    )
                                }
                            }
                        }
                    }

                    if !grouped.bundleGroups.isEmpty {
                        VStack(alignment: .leading, spacing: 16) {
                            ForEach(grouped.bundleGroups) { group in
                                BundleGroupSectionView(
                                    group: group,
                                    isRegularWidth: isRegularWidth,
                                    locale: locale,
                                    focusedBundleId: $focusedBundleId,
                                    onCardAction: { action in
                                        navigationHandler.handleCardAction(action)
                                    },
                                    onJumpToBundle: { targetBundleId in
                                        Motion.withAnimation(reduceMotion: reduceMotion, Motion.smooth) {
                                            scrollProxy.scrollTo("myExams.bundleGroup.\(targetBundleId)", anchor: .top)
                                        }
                                        focusedBundleId = targetBundleId
                                        onFocusBundleGroup?(targetBundleId)
                                    }
                                )
                            }
                        }
                    }

                    if !grouped.standalone.isEmpty {
                        VStack(alignment: .leading, spacing: 12) {
                            if grouped.showsStandaloneHeading {
                                HStack(spacing: 8) {
                                    Text(MyExamsStrings.text("bundle.home.standaloneHeading", locale: locale))
                                        .font(.headline.weight(.semibold))
                                        .foregroundStyle(palette.textColor)
                                        .accessibilityAddTraits(.isHeader)
                                        .accessibilityIdentifier("myExams.standalone.heading")

                                    MyExamsBadgeView(
                                        text: MyExamsStrings.plural("home.examCount", count: grouped.standalone.count, locale: locale),
                                        style: .subtle
                                    )
                                }
                            }

                            LazyVGrid(columns: gridColumns, alignment: .leading, spacing: 16) {
                                ForEach(grouped.standalone) { card in
                                    MyExamCardView(card: card, locale: locale) { action in
                                        navigationHandler.handleCardAction(action)
                                    }
                                }
                            }
                        }
                    }

                    moreExamsButton(identifier: "myExams.moreExamsButton")
                        .padding(.top, 8)
                }
                .animation(
                    Motion.presenceAnimation(isPresented: stale, reduceMotion: reduceMotion),
                    value: stale
                )
                .transition(Motion.contentReplaceTransition)
            }
        }
        .animation(Motion.fast, value: loadStatePhase)
    }

    private func sectionHeader(count: Int) -> some View {
        HStack(spacing: 8) {
            Text(MyExamsStrings.text("home.sectionTitle", locale: locale))
                .font(.title3.weight(.bold))
                .foregroundStyle(palette.textColor)
                .fixedSize(horizontal: false, vertical: true)
                .accessibilityAddTraits(.isHeader)

            MyExamsBadgeView(
                text: MyExamsStrings.plural("home.examCount", count: count, locale: locale),
                style: .subtle
            )
            .accessibilityIdentifier("myExams.sectionCount")
        }
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier("myExams.sectionHeader")
    }

    private var emptyStateCard: some View {
        VStack(spacing: 14) {
            ZStack {
                RoundedRectangle(cornerRadius: 16, style: .continuous)
                    .fill(palette.bgSubtleColor)
                    .frame(width: 56, height: 56)

                Image(systemName: "doc.text")
                    .font(.system(size: 24, weight: .semibold))
                    .foregroundStyle(palette.textMutedColor)
            }
            .accessibilityHidden(true)

            Text(MyExamsStrings.text("home.emptyTitle", locale: locale))
                .font(.headline)
                .foregroundStyle(palette.textColor)
                .multilineTextAlignment(.center)
                .fixedSize(horizontal: false, vertical: true)

            Text(MyExamsStrings.text("home.emptyDescription", locale: locale))
                .font(.subheadline)
                .foregroundStyle(palette.textMutedColor)
                .multilineTextAlignment(.center)
                .fixedSize(horizontal: false, vertical: true)

            moreExamsButton(identifier: "myExams.empty.moreExamsButton")
        }
        .frame(maxWidth: .infinity)
        .padding(24)
        .background(
            RoundedRectangle(cornerRadius: 18, style: .continuous)
                .fill(palette.bgSurfaceColor)
        )
        .overlay(
            RoundedRectangle(cornerRadius: 18, style: .continuous)
                .strokeBorder(palette.borderColor, lineWidth: 1)
        )
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier("myExams.emptyState")
    }

    private var errorStateCard: some View {
        VStack(spacing: 14) {
            Image(systemName: "exclamationmark.triangle")
                .font(.system(size: 30, weight: .semibold))
                .foregroundStyle(palette.dangerTextColor)
                .accessibilityHidden(true)

            Text(MyExamsStrings.text("home.errorTitle", locale: locale))
                .font(.headline)
                .foregroundStyle(palette.textColor)
                .multilineTextAlignment(.center)
                .fixedSize(horizontal: false, vertical: true)
                .accessibilityAddTraits(.isHeader)

            Text(MyExamsStrings.text("home.errorDescription", locale: locale))
                .font(.subheadline)
                .foregroundStyle(palette.textMutedColor)
                .multilineTextAlignment(.center)
                .fixedSize(horizontal: false, vertical: true)

            Button {
                Task { await feed.retryFromError() }
            } label: {
                Text(AppStrings.common("common.retry", locale: locale))
                    .font(.body.weight(.semibold))
                    .foregroundStyle(palette.onPrimaryColor)
                    .padding(.horizontal, 24)
                    .frame(minWidth: 120, minHeight: 44)
                    .background(
                        Capsule(style: .continuous)
                            .fill(palette.primaryFillColor)
                    )
                    .contentShape(Capsule(style: .continuous))
            }
            .buttonStyle(.pressScale)
            .accessibilityLabel(AppStrings.common("common.retry", locale: locale))
            .accessibilityIdentifier("myExams.error.retryButton")
        }
        .frame(maxWidth: .infinity)
        .padding(24)
        .background(
            RoundedRectangle(cornerRadius: 18, style: .continuous)
                .fill(palette.bgSurfaceColor)
        )
        .overlay(
            RoundedRectangle(cornerRadius: 18, style: .continuous)
                .strokeBorder(palette.borderColor, lineWidth: 1)
        )
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier("myExams.errorState")
    }
}
