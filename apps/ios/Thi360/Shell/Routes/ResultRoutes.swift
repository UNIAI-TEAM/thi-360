import SwiftUI

enum ResultRoutes {
    @MainActor
    static func result(
        attemptId: String,
        destination: Destination,
        router: AppRouter,
        preferences: AppPreferences
    ) -> some View {
        ResultRouteHostView(
            attemptId: attemptId,
            destination: destination,
            router: router,
            preferences: preferences
        )
        .id(attemptId)
    }

    @MainActor
    static func review(
        attemptId: String,
        focusItemId: String? = nil,
        destination: Destination,
        router: AppRouter,
        preferences: AppPreferences
    ) -> some View {
        ReviewRouteHostView(
            attemptId: attemptId,
            focusItemId: focusItemId,
            destination: destination,
            router: router,
            preferences: preferences
        )
        .id("\(attemptId):\(focusItemId ?? "")")
    }
}

private struct ResultRouteHostView: View {
    let attemptId: String
    let destination: Destination
    @Bindable var router: AppRouter
    @Bindable var preferences: AppPreferences

    @Environment(\.sessionStore) private var sessionStore
    @Environment(\.catalogOptionsCache) private var catalogOptionsCache
    @Environment(\.connectivityMonitor) private var connectivityMonitor
    @State private var viewModel: ResultViewModel?

    var body: some View {
        Group {
            if let sessionStore {
                if let vm = viewModel {
                    ResultView(
                        viewModel: vm,
                        locale: preferences.locale,
                        onOpenReview: { targetAttemptId in
                            router.openReview(attemptId: targetAttemptId)
                        },
                        onContinueAttempt: { targetAttemptId in
                            router.openAttempt(attemptId: targetAttemptId)
                        },
                        onGoMyExams: {
                            router.switchTab(.myExams, reload: true)
                        },
                        onGoHistory: {
                            router.switchTab(.history, reload: true)
                        },
                        onOpenAnalysis: { target in
                            router.openAnalysis(target)
                        }
                    )
                } else {
                    Color.clear
                        .onAppear {
                            let repo = ResultRepositoryRegistry.shared.repository(
                                sessionStore: sessionStore,
                                catalogOptionsCache: catalogOptionsCache
                            )
                            viewModel = ResultViewModel(
                                attemptId: attemptId,
                                repository: repo,
                                connectivityMonitor: connectivityMonitor,
                                realtimeHub: sessionStore.realtimeHub
                            )
                        }
                }
            } else {
                ResultUnboundSessionFallbackView(
                    title: ResultStrings.text("result.pageTitle", locale: preferences.locale),
                    identifier: AppRoute.result(attemptId: attemptId).accessibilityIdentifier
                )
            }
        }
    }
}

private struct ReviewRouteHostView: View {
    let attemptId: String
    let focusItemId: String?
    let destination: Destination
    @Bindable var router: AppRouter
    @Bindable var preferences: AppPreferences

    @Environment(\.sessionStore) private var sessionStore
    @Environment(\.catalogOptionsCache) private var catalogOptionsCache
    @Environment(\.connectivityMonitor) private var connectivityMonitor
    @State private var viewModel: ReviewViewModel?
    @State private var didApplyInitialFocus: Bool = false

    var body: some View {
        Group {
            if let sessionStore {
                if let vm = viewModel {
                    ReviewView(
                        viewModel: vm,
                        locale: preferences.locale,
                        onBackToResult: {
                            let stack = router.path(for: destination)
                            if stack.count >= 2, case .result = stack[stack.count - 2] {
                                router.back()
                            } else {
                                var next = stack
                                if !next.isEmpty { next.removeLast() }
                                next.append(.result(attemptId: attemptId))
                                router.setPath(next, for: destination)
                            }
                        },
                        onGoMyExams: {
                            router.switchTab(.myExams, reload: true)
                        },
                        onGoHistory: {
                            router.switchTab(.history, reload: true)
                        },
                        shouldPurgeAssetsOnDisappear: {
                            sessionStore.state != .locked
                        }
                    )
                    .onChange(of: vm.currentModel?.attemptId) { _, _ in
                        applyFocusIfNeeded(on: vm)
                    }
                    .onAppear {
                        applyFocusIfNeeded(on: vm)
                    }
                } else {
                    Color.clear
                        .onAppear {
                            let repo = ResultRepositoryRegistry.shared.repository(
                                sessionStore: sessionStore,
                                catalogOptionsCache: catalogOptionsCache
                            )
                            let assetSource = AttemptAssetSource(
                                attemptId: attemptId,
                                mobileAPIClient: sessionStore.apiClient,
                                tokenStore: sessionStore.tokenStore,
                                localeProvider: { [preferences] in
                                    await MainActor.run { preferences.locale }
                                }
                            )
                            viewModel = ReviewViewModel(
                                attemptId: attemptId,
                                repository: repo,
                                assetSource: assetSource,
                                connectivityMonitor: connectivityMonitor,
                                realtimeHub: sessionStore.realtimeHub
                            )
                        }
                }
            } else {
                ResultUnboundSessionFallbackView(
                    title: ResultStrings.text("review.pageTitle", locale: preferences.locale),
                    identifier: AppRoute.review(attemptId: attemptId).accessibilityIdentifier
                )
            }
        }
    }

    private func applyFocusIfNeeded(on vm: ReviewViewModel) {
        guard !didApplyInitialFocus, let focusItemId, let model = vm.currentModel else { return }
        didApplyInitialFocus = true
        guard let location = ReviewFocusLocator.locate(itemId: focusItemId, in: model) else { return }
        if let partIndex = location.partIndex {
            vm.selectPart(at: partIndex)
        }
        vm.focusGroup(id: location.groupId)
    }
}

enum ReviewFocusLocator {
    struct Match: Equatable, Sendable {
        let partIndex: Int?
        let groupId: String
    }

    static func locate(itemId: String, in model: ReviewModel) -> Match? {
        if !model.parts.isEmpty {
            for (partIndex, part) in model.parts.enumerated() {
                for group in model.groups(for: part) where groupMatches(group, itemId: itemId) {
                    return Match(partIndex: partIndex, groupId: group.id)
                }
            }
        }
        for group in model.groups where groupMatches(group, itemId: itemId) {
            return Match(partIndex: nil, groupId: group.id)
        }
        return nil
    }

    private static func groupMatches(_ group: ReviewGroup, itemId: String) -> Bool {
        if group.id == itemId || group.item.id == itemId {
            return true
        }
        if case let .questionSet(_, _, _, _, _, children) = group.item {
            return children.contains(where: { $0.id == itemId })
        }
        return false
    }
}

private struct ResultUnboundSessionFallbackView: View {
    let title: String
    let identifier: String

    @Environment(\.brandPalette) private var palette

    var body: some View {
        VStack(spacing: 12) {
            Text(title)
                .font(.headline)
                .foregroundStyle(palette.textColor)
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .background(palette.bgPageColor.ignoresSafeArea())
        .accessibilityIdentifier(identifier)
    }
}
