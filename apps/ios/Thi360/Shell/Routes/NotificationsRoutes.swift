import SwiftUI

enum NotificationsRoutes {
    @MainActor
    static func notifications(
        router: AppRouter,
        preferences: AppPreferences
    ) -> some View {
        NotificationsRouteHostView(
            router: router,
            preferences: preferences
        )
    }
}

private struct NotificationsRouteHostView: View {
    @Bindable var router: AppRouter
    @Bindable var preferences: AppPreferences

    @Environment(\.sessionStore) private var sessionStore
    @State private var viewModel: NotificationsViewModel?

    var body: some View {
        Group {
            if let sessionStore {
                if let vm = viewModel {
                    NotificationsView(
                        viewModel: vm,
                        locale: preferences.locale,
                        onOpenAttemptResult: { attemptId in
                            router.openResult(attemptId: attemptId)
                        },
                        onOpenAnnouncement: { announcement in
                            router.openAnnouncementDetail(announcement)
                        },
                        unavailableBannerMessage: router.notificationsUnavailableBanner
                            ? NotificationsStrings.text("notifications.unavailable", locale: preferences.locale)
                            : nil
                    )
                } else {
                    Color.clear
                        .onAppear {
                            let bell = NotificationBellRegistry.shared.model(sessionStore: sessionStore)
                            viewModel = NotificationsViewModel(
                                repository: bell.repository,
                                bellModel: bell
                            )
                        }
                }
            } else {
                Text(NotificationsStrings.text("notifications.title", locale: preferences.locale))
                    .accessibilityIdentifier(AppRoute.notifications.accessibilityIdentifier)
            }
        }
    }
}
