import SwiftUI

enum OrderRoutes {
    @MainActor
    static func orders(
        destination: Destination,
        router: AppRouter,
        preferences: AppPreferences
    ) -> some View {
        OrdersRouteHostView(
            destination: destination,
            router: router,
            preferences: preferences
        )
    }

    @MainActor
    static func order(
        orderCode: String,
        destination: Destination,
        router: AppRouter,
        preferences: AppPreferences
    ) -> some View {
        OrderDetailRouteHostView(
            orderCode: orderCode,
            destination: destination,
            router: router,
            preferences: preferences
        )
    }
}

private struct OrdersRouteHostView: View {
    let destination: Destination
    @Bindable var router: AppRouter
    @Bindable var preferences: AppPreferences

    @Environment(\.sessionStore) private var sessionStore
    @State private var viewModel: OrdersViewModel?

    var body: some View {
        Group {
            if let sessionStore {
                if let vm = viewModel {
                    OrdersView(
                        viewModel: vm,
                        locale: preferences.locale,
                        supportContact: AppEnvironment.current.supportContact,
                        onOpenOrderDetail: { orderCode in
                            router.openOrder(orderCode: orderCode)
                        },
                        onGoMyExams: { router.switchTab(.myExams, reload: true) },
                        detailPane: { selectedCode in
                            OrderDetailRouteHostView(
                                orderCode: selectedCode,
                                destination: destination,
                                router: router,
                                preferences: preferences,
                                onOrderMutated: { updated in
                                    vm.applyUpdatedOrderDetail(updated)
                                },
                                onOpenOrderInSplit: { replacementCode in
                                    vm.selectedOrderCode = replacementCode
                                }
                            )
                            .id(selectedCode)
                        }
                    )
                } else {
                    Color.clear
                        .onAppear {
                            viewModel = makeViewModel(sessionStore: sessionStore)
                        }
                }
            } else {
                PaymentUnboundSessionFallbackView(
                    title: PaymentStrings.text("orders.pageTitle", locale: preferences.locale),
                    identifier: AppRoute.orders.accessibilityIdentifier
                )
            }
        }
    }

    private func makeViewModel(sessionStore: SessionStore) -> OrdersViewModel {
        OrdersViewModel(
            gateway: OpenApiPaymentGateway(apiClient: sessionStore.apiClient),
            usernameProvider: { [weak sessionStore] in
                sessionStore?.currentUsername
            }
        )
    }
}

private struct OrderDetailRouteHostView: View {
    let orderCode: String
    let destination: Destination
    @Bindable var router: AppRouter
    @Bindable var preferences: AppPreferences
    var onOrderMutated: (@MainActor (Components.Schemas.OrderDetail) -> Void)? = nil
    var onOpenOrderInSplit: (@MainActor (String) -> Void)? = nil

    @Environment(\.sessionStore) private var sessionStore
    @State private var viewModel: OrderDetailViewModel?

    var body: some View {
        Group {
            if let sessionStore {
                if let vm = viewModel {
                    OrderDetailView(
                        viewModel: vm,
                        locale: preferences.locale,
                        supportContact: AppEnvironment.current.supportContact,
                        onGoMyExams: { router.switchTab(.myExams, reload: true) },
                        onOpenOrder: { targetCode in
                            if let onOpenOrderInSplit {
                                onOpenOrderInSplit(targetCode)
                            } else {
                                router.openOrder(orderCode: targetCode)
                            }
                        },
                        onBackToOrders: { router.back() },
                        onSwitchAccount: {
                            Task { await sessionStore.signOut() }
                        },
                        onSupport: { id in router.openSupport(.compose(.init(kind: .order, id: id), nil)) }
                    )
                } else {
                    Color.clear
                        .onAppear {
                            viewModel = makeViewModel(sessionStore: sessionStore)
                        }
                }
            } else {
                PaymentUnboundSessionFallbackView(
                    title: PaymentStrings.text("orders.detailPageTitle", locale: preferences.locale),
                    identifier: AppRoute.order(orderCode: orderCode).accessibilityIdentifier
                )
            }
        }
    }

    private func makeViewModel(sessionStore: SessionStore) -> OrderDetailViewModel {
        OrderDetailViewModel(
            orderCode: orderCode,
            gateway: OpenApiPaymentGateway(apiClient: sessionStore.apiClient),
            onOrderMutated: { detail in
                onOrderMutated?(detail)
            }
        )
    }
}

private struct PaymentUnboundSessionFallbackView: View {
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
