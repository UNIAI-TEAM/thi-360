import SwiftUI
import UIKit

final class ResumeOnlyPrepareAPI: PrepareAPIClientProtocol, Sendable {
    private let delegate: any PrepareAPIClientProtocol
    private let onAttemptAlreadyClosed: @MainActor @Sendable () -> Void

    init(
        delegate: any PrepareAPIClientProtocol,
        onAttemptAlreadyClosed: @escaping @MainActor @Sendable () -> Void
    ) {
        self.delegate = delegate
        self.onAttemptAlreadyClosed = onAttemptAlreadyClosed
    }

    func prepare(entitlementId _: String) async throws -> AttemptPrepareResponse {
        throw MobileApiError.api(
            statusCode: 403,
            error: ApiError(code: AppUpdateController.updateRequiredErrorCode)
        )
    }

    func startAttempt(
        entitlementId _: String,
        preparationToken _: String?,
        idempotencyKey _: String
    ) async throws -> StartAttemptResult {
        throw MobileApiError.api(
            statusCode: 403,
            error: ApiError(code: AppUpdateController.updateRequiredErrorCode)
        )
    }

    func getAttemptState(attemptId: String) async throws -> AttemptPollResult {
        let result = try await delegate.getAttemptState(attemptId: attemptId)
        switch result.state {
        case .aborted, .closed:
            await onAttemptAlreadyClosed()
        case .starting, .inProgress:
            break
        }
        return result
    }
}

struct ResumeFlowHostView: View {
    @Bindable var flowController: ResumeFlowController
    @Bindable var router: AppRouter
    @Bindable var preferences: AppPreferences
    let sessionStore: SessionStore
    let biometricManager: BiometricManager?
    let fetchExams: @Sendable () async throws -> [MyExamCard]
    let onExitToRequired: () -> Void

    private var accountKey: String? {
        guard let accountId = sessionStore.currentAccountId?.trimmingCharacters(in: .whitespacesAndNewlines),
              !accountId.isEmpty
        else {
            return nil
        }
        return accountId
    }

    private var sessionEpoch: UInt64 {
        _ = sessionStore.accountIdentityRevision
        return sessionStore.apiClient.principalStore.epoch()
    }

    private var authMode: ResumeAuthMode? {
        switch sessionStore.state {
        case .active:
            nil
        case let .signedOut(reason):
            .signedOut(reason)
        case .locked:
            .locked
        case .mustChangePassword:
            .mustChangePassword
        }
    }

    var body: some View {
        Group {
            if let authMode {
                ResumeAuthStepView(
                    router: router,
                    preferences: preferences,
                    sessionStore: sessionStore,
                    biometricManager: biometricManager,
                    mode: authMode,
                    onCancel: onExitToRequired
                )
            } else if sessionStore.isSigningOut {
                Color.clear
            } else {
                activeContent
            }
        }
        .onChange(of: sessionStore.isSigningOut) { _, isSigningOut in
            guard isSigningOut else { return }
            flowController.handleSessionChange(
                state: .signedOut(reason: .none),
                accountKey: nil,
                sessionEpoch: sessionEpoch,
                locale: preferences.locale,
                fetchExams: fetchExams,
                releaseAttempt: { PlayerRuntime.shared.release(attemptId: $0) }
            )
        }
        .onChange(of: sessionStore.state) { _, newState in
            let effectiveState: SessionState = sessionStore.isSigningOut ? .signedOut(reason: .none) : newState
            flowController.handleSessionChange(
                state: effectiveState,
                accountKey: sessionStore.isSigningOut ? nil : accountKey,
                sessionEpoch: sessionEpoch,
                locale: preferences.locale,
                fetchExams: fetchExams,
                releaseAttempt: { PlayerRuntime.shared.release(attemptId: $0) }
            )
        }
        .onChange(of: accountKey) { _, newKey in
            guard sessionStore.state == .active, !sessionStore.isSigningOut else { return }
            flowController.handleSessionChange(
                state: .active,
                accountKey: newKey,
                sessionEpoch: sessionEpoch,
                locale: preferences.locale,
                fetchExams: fetchExams,
                releaseAttempt: { PlayerRuntime.shared.release(attemptId: $0) }
            )
        }
        .onChange(of: sessionEpoch) { _, newEpoch in
            guard sessionStore.state == .active, !sessionStore.isSigningOut else { return }
            flowController.handleSessionChange(
                state: .active,
                accountKey: accountKey,
                sessionEpoch: newEpoch,
                locale: preferences.locale,
                fetchExams: fetchExams,
                releaseAttempt: { PlayerRuntime.shared.release(attemptId: $0) }
            )
        }
    }

    @ViewBuilder
    private var activeContent: some View {
        switch flowController.step {
        case .list:
            ResumeAttemptListView(
                locale: preferences.locale,
                listState: flowController.listState,
                showClosedNotice: flowController.showClosedNotice,
                onBack: onExitToRequired,
                onRetry: {
                    flowController.retryLoad(
                        accountKey: accountKey,
                        sessionEpoch: sessionEpoch,
                        locale: preferences.locale,
                        fetchExams: fetchExams
                    )
                },
                onSelectAttempt: { attemptId in
                    flowController.selectAttempt(
                        attemptId,
                        accountKey: accountKey,
                        sessionEpoch: sessionEpoch
                    )
                }
            )
        case let .player(attemptId):
            if flowController.matchesSessionOwner(accountKey: accountKey, sessionEpoch: sessionEpoch) {
                ResumePlayerHostView(
                    attemptId: attemptId,
                    flowController: flowController,
                    router: router,
                    preferences: preferences,
                    sessionStore: sessionStore,
                    onExitToRequired: onExitToRequired,
                    onAttemptAlreadyClosed: { closedAttemptId in
                        flowController.handleAttemptAlreadyClosed(
                            attemptId: closedAttemptId,
                            accountKey: accountKey,
                            sessionEpoch: sessionEpoch,
                            locale: preferences.locale,
                            fetchExams: fetchExams,
                            releaseAttempt: { PlayerRuntime.shared.release(attemptId: $0) }
                        )
                    }
                )
            } else {
                Color.clear
            }
        }
    }
}

private enum ResumeAuthMode: Equatable {
    case signedOut(SignedOutReason)
    case locked
    case mustChangePassword
}

private struct ResumeAuthStepView: View {
    @Bindable var router: AppRouter
    @Bindable var preferences: AppPreferences
    let sessionStore: SessionStore
    let biometricManager: BiometricManager?
    let mode: ResumeAuthMode
    let onCancel: () -> Void

    @Environment(\.brandPalette) private var palette
    @Environment(\.scenePhase) private var scenePhase

    private var locale: AppLocale { preferences.locale }

    var body: some View {
        VStack(spacing: 0) {
            HStack(spacing: 8) {
                Button(action: onCancel) {
                    HStack(spacing: 6) {
                        Image(systemName: "chevron.left")
                            .font(.body.weight(.semibold))
                            .accessibilityHidden(true)
                        Text(AppUpdateStrings.text("appUpdate.resume.back", locale: locale))
                            .font(.body.weight(.semibold))
                    }
                    .foregroundStyle(palette.primaryTextColor)
                    .frame(minHeight: 44)
                    .padding(.horizontal, 4)
                    .contentShape(Rectangle())
                }
                .buttonStyle(.pressScale)
                .accessibilityLabel(AppUpdateStrings.text("appUpdate.resume.backToRequired", locale: locale))
                .accessibilityIdentifier("appUpdate.resume.authCancelButton")
                .resultProbe(
                    id: "appUpdate.resume.authCancelButton",
                    label: AppUpdateStrings.text("appUpdate.resume.backToRequired", locale: locale),
                    isButton: true,
                    action: onCancel
                )

                Spacer(minLength: 0)
            }
            .padding(.horizontal, 16)
            .padding(.vertical, 6)
            .background(palette.bgSurfaceColor)
            .overlay(alignment: .bottom) {
                Rectangle()
                    .fill(palette.borderColor)
                    .frame(height: 1)
            }

            content
                .frame(maxWidth: .infinity, maxHeight: .infinity)
        }
        .background(palette.bgSurfaceColor.ignoresSafeArea())
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier("appUpdate.resume.authScreen")
    }

    @ViewBuilder
    private var content: some View {
        switch mode {
        case let .signedOut(reason):
            switch reason {
            case let .studentOnly(username):
                RoleNoticeView(
                    username: username,
                    preferences: preferences,
                    onSwitchAccount: {
                        sessionStore.acknowledgeRoleNotice()
                    }
                )
            case .none, .expired, .passwordReset, .accountDeleted:
                ResumeLoginFormHostView(
                    sessionStore: sessionStore,
                    preferences: preferences,
                    prefilledIdentifier: "",
                    initialReason: reason,
                    isLockPasswordFallback: false,
                    onBackToLock: nil
                )
            }

        case .locked:
            if let manager = biometricManager {
                let lockVM = router.lockViewModel(sessionStore: sessionStore, biometricManager: manager)
                Group {
                    if lockVM.isShowingPasswordFallback {
                        ResumeLoginFormHostView(
                            sessionStore: sessionStore,
                            preferences: preferences,
                            prefilledIdentifier: lockVM.lockedUsername,
                            initialReason: .none,
                            isLockPasswordFallback: true,
                            onBackToLock: { lockVM.closePasswordFallback() }
                        )
                    } else {
                        LockView(
                            viewModel: lockVM,
                            preferences: preferences,
                            displayName: router.cachedAccountDisplayName
                        )
                    }
                }
                .task(id: scenePhase) {
                    guard scenePhase == .active else { return }
                    await lockVM.autoPromptIfNeeded(locale: preferences.locale)
                }
            } else {
                LockedGateView(
                    locale: locale,
                    onSignOut: { Task { await sessionStore.signOut() } }
                )
            }

        case .mustChangePassword:
            ResumeForcedPasswordHostView(
                sessionStore: sessionStore,
                preferences: preferences
            )
        }
    }
}

private struct ResumeLoginFormHostView: View {
    let sessionStore: SessionStore
    @Bindable var preferences: AppPreferences
    let initialReason: SignedOutReason
    let onBackToLock: (() -> Void)?

    @State private var viewModel: LoginViewModel
    @Environment(\.brandPalette) private var palette
    @FocusState private var focusedField: Field?

    private enum Field: Hashable {
        case identifier
        case password
    }

    init(
        sessionStore: SessionStore,
        preferences: AppPreferences,
        prefilledIdentifier: String,
        initialReason: SignedOutReason,
        isLockPasswordFallback: Bool,
        onBackToLock: (() -> Void)?
    ) {
        self.sessionStore = sessionStore
        self.preferences = preferences
        self.initialReason = initialReason
        self.onBackToLock = onBackToLock
        _viewModel = State(
            initialValue: LoginViewModel(
                sessionStore: sessionStore,
                prefilledIdentifier: prefilledIdentifier,
                initialReason: initialReason,
                isLockPasswordFallback: isLockPasswordFallback
            )
        )
    }

    private var locale: AppLocale { preferences.locale }

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 20) {
                if let onBackToLock {
                    Button(action: onBackToLock) {
                        HStack(spacing: 6) {
                            Image(systemName: "chevron.left")
                                .font(.body.weight(.medium))
                                .accessibilityHidden(true)
                            Text(AccountStrings.text("lock.backToLockLabel", locale: locale))
                                .font(.subheadline.weight(.semibold))
                        }
                        .foregroundStyle(palette.primaryTextColor)
                        .frame(minHeight: 44)
                        .contentShape(Rectangle())
                    }
                    .buttonStyle(.pressScale)
                    .accessibilityIdentifier("lock.passwordFallback.backButton")
                }

                VStack(alignment: .leading, spacing: 6) {
                    Text(AuthStrings.text("auth.login.title", locale: locale))
                        .font(.title2.weight(.bold))
                        .foregroundStyle(palette.textColor)
                        .accessibilityAddTraits(.isHeader)
                        .accessibilityIdentifier("appUpdate.resume.loginHeading")
                        .resultProbe(
                            id: "appUpdate.resume.loginHeading",
                            label: AuthStrings.text("auth.login.title", locale: locale)
                        )

                    Text(AuthStrings.text("auth.login.headline", locale: locale))
                        .font(.subheadline)
                        .foregroundStyle(palette.textMutedColor)
                        .fixedSize(horizontal: false, vertical: true)
                }

                if let banner = viewModel.serverBanner {
                    let textColor = banner.isDestructive ? palette.dangerTextColor : palette.primaryTextColor
                    let bgColor = banner.isDestructive ? palette.dangerBgColor : palette.primaryContainerColor
                    Text(banner.message(locale: locale))
                        .font(.subheadline)
                        .foregroundStyle(textColor)
                        .fixedSize(horizontal: false, vertical: true)
                        .padding(12)
                        .frame(maxWidth: .infinity, alignment: .leading)
                        .background(RoundedRectangle(cornerRadius: 12, style: .continuous).fill(bgColor))
                        .accessibilityIdentifier("login.bannerMessage")
                }

                VStack(alignment: .leading, spacing: 6) {
                    Text(AuthStrings.text("auth.login.identifierLabel", locale: locale))
                        .font(.footnote.weight(.semibold))
                        .foregroundStyle(palette.textMutedColor)

                    TextField(
                        AuthStrings.text("auth.login.identifierPlaceholder", locale: locale),
                        text: $viewModel.identifier
                    )
                    .textFieldStyle(.plain)
                    .textInputAutocapitalization(.never)
                    .autocorrectionDisabled(true)
                    .textContentType(.username)
                    .submitLabel(.next)
                    .focused($focusedField, equals: .identifier)
                    .onSubmit { focusedField = .password }
                    .onChange(of: viewModel.identifier) { _, _ in
                        viewModel.clearIdentifierErrorIfNeeded()
                    }
                    .padding(.horizontal, 16)
                    .frame(minHeight: 50)
                    .foregroundStyle(palette.textColor)
                    .background(RoundedRectangle(cornerRadius: 14, style: .continuous).fill(palette.bgSubtleColor))
                    .overlay(
                        RoundedRectangle(cornerRadius: 14, style: .continuous)
                            .strokeBorder(
                                viewModel.identifierError != nil ? palette.dangerTextColor : palette.borderColor,
                                lineWidth: 1
                            )
                    )
                    .accessibilityLabel(AuthStrings.text("auth.login.identifierLabel", locale: locale))
                    .accessibilityIdentifier("login.identifierField")

                    if let error = viewModel.identifierError {
                        Text(error.message(locale: locale))
                            .font(.footnote)
                            .foregroundStyle(palette.dangerTextColor)
                            .fixedSize(horizontal: false, vertical: true)
                            .accessibilityIdentifier("login.identifierError")
                    }
                }

                VStack(alignment: .leading, spacing: 6) {
                    Text(AuthStrings.text("auth.login.passwordLabel", locale: locale))
                        .font(.footnote.weight(.semibold))
                        .foregroundStyle(palette.textMutedColor)

                    HStack(spacing: 4) {
                        Group {
                            if viewModel.isPasswordVisible {
                                TextField(
                                    AuthStrings.text("auth.login.passwordPlaceholder", locale: locale),
                                    text: $viewModel.password
                                )
                                .textInputAutocapitalization(.never)
                                .autocorrectionDisabled(true)
                            } else {
                                SecureField(
                                    AuthStrings.text("auth.login.passwordPlaceholder", locale: locale),
                                    text: $viewModel.password
                                )
                            }
                        }
                        .textFieldStyle(.plain)
                        .textContentType(.password)
                        .submitLabel(.go)
                        .focused($focusedField, equals: .password)
                        .onSubmit {
                            Task { await viewModel.submit() }
                        }
                        .onChange(of: viewModel.password) { _, _ in
                            viewModel.clearPasswordErrorIfNeeded()
                        }
                        .padding(.leading, 16)
                        .frame(minHeight: 50)
                        .foregroundStyle(palette.textColor)
                        .accessibilityLabel(AuthStrings.text("auth.login.passwordLabel", locale: locale))
                        .accessibilityIdentifier("login.passwordField")

                        Button {
                            viewModel.togglePasswordVisibility()
                        } label: {
                            Image(systemName: viewModel.isPasswordVisible ? "eye.slash" : "eye")
                                .font(.system(size: 17, weight: .medium))
                                .foregroundStyle(palette.textMutedColor)
                                .frame(minWidth: 44, minHeight: 44)
                                .contentShape(Rectangle())
                        }
                        .buttonStyle(.pressScaleIcon)
                        .accessibilityLabel(
                            AuthStrings.text(
                                viewModel.isPasswordVisible ? "auth.login.hidePassword" : "auth.login.showPassword",
                                locale: locale
                            )
                        )
                        .accessibilityIdentifier("login.passwordToggle")
                    }
                    .background(RoundedRectangle(cornerRadius: 14, style: .continuous).fill(palette.bgSubtleColor))
                    .overlay(
                        RoundedRectangle(cornerRadius: 14, style: .continuous)
                            .strokeBorder(
                                viewModel.passwordError != nil ? palette.dangerTextColor : palette.borderColor,
                                lineWidth: 1
                            )
                    )

                    if let error = viewModel.passwordError {
                        Text(error.message(locale: locale))
                            .font(.footnote)
                            .foregroundStyle(palette.dangerTextColor)
                            .fixedSize(horizontal: false, vertical: true)
                            .accessibilityIdentifier("login.passwordError")
                    }
                }

                Button {
                    focusedField = nil
                    Task { await viewModel.submit() }
                } label: {
                    HStack(spacing: 8) {
                        if viewModel.isSubmitting {
                            ProgressView()
                                .tint(palette.onPrimaryColor)
                        }
                        Text(
                            AuthStrings.text(
                                viewModel.isSubmitting ? "auth.login.submitting" : "auth.login.submit",
                                locale: locale
                            )
                        )
                        .font(.body.weight(.semibold))
                    }
                    .foregroundStyle(palette.onPrimaryColor)
                    .frame(maxWidth: .infinity, minHeight: 50)
                    .padding(.horizontal, 16)
                    .background(
                        RoundedRectangle(cornerRadius: 14, style: .continuous)
                            .fill(palette.primaryFillColor)
                            .opacity(viewModel.isSubmitting ? 0.72 : 1.0)
                    )
                    .contentShape(RoundedRectangle(cornerRadius: 14, style: .continuous))
                }
                .buttonStyle(.pressScale)
                .disabled(viewModel.isSubmitting)
                .accessibilityIdentifier("login.submitButton")
            }
            .padding(.horizontal, 24)
            .padding(.vertical, 20)
            .frame(maxWidth: 460, alignment: .leading)
            .frame(maxWidth: .infinity)
        }
        .background(palette.bgSurfaceColor.ignoresSafeArea())
        .onChange(of: initialReason) { _, newReason in
            viewModel.updateSignedOutReason(newReason)
        }
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier("appUpdate.resume.loginScreen")
    }
}

private struct ResumeForcedPasswordHostView: View {
    let sessionStore: SessionStore
    @Bindable var preferences: AppPreferences
    @State private var viewModel: NewPasswordViewModel

    init(
        sessionStore: SessionStore,
        preferences: AppPreferences
    ) {
        self.sessionStore = sessionStore
        self.preferences = preferences
        _viewModel = State(
            initialValue: NewPasswordViewModel(
                mode: .forced(username: sessionStore.currentUsername),
                sessionStore: sessionStore
            )
        )
    }

    var body: some View {
        NewPasswordView(
            viewModel: viewModel,
            preferences: preferences,
            onSignOut: {
                Task { await sessionStore.signOut() }
            }
        )
    }
}

struct ResumeAttemptListView: View {
    let locale: AppLocale
    let listState: ResumeAttemptListState
    let showClosedNotice: Bool
    let onBack: () -> Void
    let onRetry: () -> Void
    let onSelectAttempt: (String) -> Void

    @Environment(\.brandPalette) private var palette
    @Environment(\.statusPalette) private var statusPalette

    var body: some View {
        let title = AppUpdateStrings.text("appUpdate.resume.title", locale: locale)
        let backTitle = AppUpdateStrings.text("appUpdate.resume.back", locale: locale)

        VStack(spacing: 0) {
            ViewThatFits(in: .horizontal) {
                HStack(spacing: 12) {
                    backHeaderButton(backTitle: backTitle)
                    Text(title)
                        .font(.headline.weight(.bold))
                        .foregroundStyle(palette.textColor)
                        .fixedSize(horizontal: true, vertical: false)
                        .accessibilityAddTraits(.isHeader)
                        .accessibilityIdentifier("appUpdate.resume.title")
                        .resultProbe(id: "appUpdate.resume.title", label: title)
                    Spacer(minLength: 0)
                }

                VStack(alignment: .leading, spacing: 4) {
                    backHeaderButton(backTitle: backTitle)
                    Text(title)
                        .font(.headline.weight(.bold))
                        .foregroundStyle(palette.textColor)
                        .fixedSize(horizontal: false, vertical: true)
                        .accessibilityAddTraits(.isHeader)
                        .accessibilityIdentifier("appUpdate.resume.title")
                        .resultProbe(id: "appUpdate.resume.title", label: title)
                }
                .frame(maxWidth: .infinity, alignment: .leading)
            }
            .padding(.horizontal, 16)
            .padding(.vertical, 8)
            .background(palette.bgSurfaceColor)
            .overlay(alignment: .bottom) {
                Rectangle()
                    .fill(palette.borderColor)
                    .frame(height: 1)
            }

            ScrollView {
                VStack(alignment: .leading, spacing: 16) {
                    if showClosedNotice {
                        closedNoticeBanner
                    }

                    switch listState {
                    case .idle, .loading:
                        VStack(spacing: 12) {
                            ProgressView()
                                .controlSize(.regular)
                                .tint(palette.primaryFillColor)
                            Text(AppUpdateStrings.text("appUpdate.resume.loading", locale: locale))
                                .font(.subheadline)
                                .foregroundStyle(palette.textSecondaryColor)
                                .multilineTextAlignment(.center)
                                .fixedSize(horizontal: false, vertical: true)
                        }
                        .frame(maxWidth: .infinity)
                        .padding(.vertical, 48)
                        .accessibilityIdentifier("appUpdate.resume.loadingView")

                    case .empty:
                        VStack(spacing: 16) {
                            Text(AppUpdateStrings.text("appUpdate.resume.empty", locale: locale))
                                .font(.body)
                                .foregroundStyle(palette.textSecondaryColor)
                                .multilineTextAlignment(.center)
                                .fixedSize(horizontal: false, vertical: true)
                                .accessibilityIdentifier("appUpdate.resume.emptyText")
                                .resultProbe(
                                    id: "appUpdate.resume.emptyText",
                                    label: AppUpdateStrings.text("appUpdate.resume.empty", locale: locale)
                                )

                            Button(action: onBack) {
                                Text(backTitle)
                                    .font(.body.weight(.semibold))
                                    .foregroundStyle(palette.primaryTextColor)
                                    .padding(.horizontal, 20)
                                    .frame(minHeight: 44)
                                    .background(
                                        RoundedRectangle(cornerRadius: 12, style: .continuous)
                                            .strokeBorder(palette.borderStrongColor, lineWidth: 1)
                                    )
                                    .contentShape(RoundedRectangle(cornerRadius: 12, style: .continuous))
                            }
                            .buttonStyle(.pressScale)
                            .accessibilityIdentifier("appUpdate.resume.emptyBackButton")
                        }
                        .frame(maxWidth: .infinity)
                        .padding(.vertical, 48)

                    case .error:
                        VStack(spacing: 12) {
                            Text(AppUpdateStrings.text("appUpdate.resume.errorTitle", locale: locale))
                                .font(.headline)
                                .foregroundStyle(palette.textColor)
                                .multilineTextAlignment(.center)
                                .fixedSize(horizontal: false, vertical: true)
                                .accessibilityIdentifier("appUpdate.resume.errorTitle")

                            Text(AppUpdateStrings.text("appUpdate.resume.errorDescription", locale: locale))
                                .font(.subheadline)
                                .foregroundStyle(palette.textSecondaryColor)
                                .multilineTextAlignment(.center)
                                .fixedSize(horizontal: false, vertical: true)

                            Button(action: onRetry) {
                                Text(AppUpdateStrings.text("appUpdate.resume.retry", locale: locale))
                                    .font(.body.weight(.semibold))
                                    .foregroundStyle(palette.onPrimaryColor)
                                    .padding(.horizontal, 24)
                                    .frame(minHeight: 48)
                                    .background(
                                        RoundedRectangle(cornerRadius: 12, style: .continuous)
                                            .fill(palette.primaryFillColor)
                                    )
                                    .contentShape(RoundedRectangle(cornerRadius: 12, style: .continuous))
                            }
                            .buttonStyle(.pressScale)
                            .padding(.top, 4)
                            .accessibilityIdentifier("appUpdate.resume.retryButton")
                            .resultProbe(
                                id: "appUpdate.resume.retryButton",
                                label: AppUpdateStrings.text("appUpdate.resume.retry", locale: locale),
                                isButton: true,
                                action: onRetry
                            )
                        }
                        .frame(maxWidth: .infinity)
                        .padding(.vertical, 48)

                    case let .loaded(items):
                        VStack(spacing: 12) {
                            ForEach(items) { item in
                                resumableCard(item)
                            }
                        }
                    }
                }
                .padding(.horizontal, 16)
                .padding(.vertical, 16)
                .frame(maxWidth: 560, alignment: .leading)
                .frame(maxWidth: .infinity)
            }
            .scrollBounceBehavior(.basedOnSize)
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .background(palette.bgPageColor.ignoresSafeArea())
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier("appUpdate.resume.listScreen")
    }

    private func backHeaderButton(backTitle: String) -> some View {
        Button(action: onBack) {
            HStack(spacing: 6) {
                Image(systemName: "chevron.left")
                    .font(.body.weight(.semibold))
                    .accessibilityHidden(true)
                Text(backTitle)
                    .font(.body.weight(.semibold))
                    .fixedSize(horizontal: true, vertical: false)
            }
            .foregroundStyle(palette.primaryTextColor)
            .frame(minHeight: 44)
            .padding(.horizontal, 4)
            .contentShape(Rectangle())
        }
        .buttonStyle(.pressScale)
        .accessibilityLabel(AppUpdateStrings.text("appUpdate.resume.backToRequired", locale: locale))
        .accessibilityIdentifier("appUpdate.resume.backButton")
        .resultProbe(
            id: "appUpdate.resume.backButton",
            label: AppUpdateStrings.text("appUpdate.resume.backToRequired", locale: locale),
            isButton: true,
            action: onBack
        )
    }

    private var closedNoticeBanner: some View {
        HStack(alignment: .top, spacing: 10) {
            Image(systemName: "info.circle.fill")
                .font(.body)
                .foregroundStyle(statusPalette.warningColor)
                .accessibilityHidden(true)

            Text(AppUpdateStrings.text("appUpdate.resume.closedNotice", locale: locale))
                .font(.subheadline)
                .foregroundStyle(palette.textColor)
                .fixedSize(horizontal: false, vertical: true)
                .frame(maxWidth: .infinity, alignment: .leading)
        }
        .padding(14)
        .background(
            RoundedRectangle(cornerRadius: 12, style: .continuous)
                .fill(statusPalette.warningBgColor)
        )
        .overlay(
            RoundedRectangle(cornerRadius: 12, style: .continuous)
                .strokeBorder(statusPalette.warningColor.opacity(0.35), lineWidth: 1)
        )
        .accessibilityElement(children: .combine)
        .accessibilityIdentifier("appUpdate.resume.closedNotice")
        .resultProbe(
            id: "appUpdate.resume.closedNotice",
            label: AppUpdateStrings.text("appUpdate.resume.closedNotice", locale: locale)
        )
    }

    private func resumableCard(_ item: ResumableAttemptItem) -> some View {
        let statusTitle = AppUpdateStrings.text(
            item.isStarting ? "appUpdate.resume.statusStarting" : "appUpdate.resume.statusInProgress",
            locale: locale
        )
        let continueTitle = AppUpdateStrings.text("appUpdate.resume.continueAction", locale: locale)

        return Button {
            onSelectAttempt(item.attemptId)
        } label: {
            VStack(alignment: .leading, spacing: 10) {
                Text(item.examName)
                    .font(.body.weight(.semibold))
                    .foregroundStyle(palette.textColor)
                    .multilineTextAlignment(.leading)
                    .fixedSize(horizontal: false, vertical: true)

                if !item.subtitle.isEmpty {
                    Text(item.subtitle)
                        .font(.subheadline)
                        .foregroundStyle(palette.textMutedColor)
                        .multilineTextAlignment(.leading)
                        .fixedSize(horizontal: false, vertical: true)
                }

                ViewThatFits(in: .horizontal) {
                    HStack(spacing: 12) {
                        statusChip(title: statusTitle, isStarting: item.isStarting)
                        Spacer(minLength: 8)
                        continueLabel(title: continueTitle)
                    }

                    VStack(alignment: .leading, spacing: 8) {
                        statusChip(title: statusTitle, isStarting: item.isStarting)
                        continueLabel(title: continueTitle)
                    }
                }
            }
            .padding(16)
            .frame(maxWidth: .infinity, minHeight: 44, alignment: .leading)
            .background(
                RoundedRectangle(cornerRadius: 14, style: .continuous)
                    .fill(palette.bgSurfaceColor)
            )
            .overlay(
                RoundedRectangle(cornerRadius: 14, style: .continuous)
                    .strokeBorder(palette.borderColor, lineWidth: 1)
            )
            .contentShape(RoundedRectangle(cornerRadius: 14, style: .continuous))
        }
        .buttonStyle(.pressScale)
        .accessibilityElement(children: .combine)
        .accessibilityIdentifier("appUpdate.resume.card.\(item.examCode)")
        .resultProbe(
            id: "appUpdate.resume.card.\(item.examCode)",
            label: [item.examName, item.subtitle, statusTitle, continueTitle]
                .filter { !$0.isEmpty }
                .joined(separator: " · "),
            isButton: true,
            action: { onSelectAttempt(item.attemptId) }
        )
    }

    private func statusChip(title: String, isStarting: Bool) -> some View {
        Text(title)
            .font(.caption.weight(.semibold))
            .foregroundStyle(isStarting ? statusPalette.warningColor : statusPalette.infoColor)
            .padding(.horizontal, 10)
            .padding(.vertical, 5)
            .background(
                Capsule(style: .continuous)
                    .fill(isStarting ? statusPalette.warningBgColor : statusPalette.infoBgColor)
            )
            .fixedSize(horizontal: false, vertical: true)
    }

    private func continueLabel(title: String) -> some View {
        HStack(spacing: 4) {
            Text(title)
                .font(.subheadline.weight(.semibold))
            Image(systemName: "chevron.right")
                .font(.caption.weight(.bold))
                .accessibilityHidden(true)
        }
        .foregroundStyle(palette.primaryTextColor)
        .fixedSize(horizontal: false, vertical: true)
    }
}

private struct ResumePlayerHostView: View {
    let attemptId: String
    @Bindable var flowController: ResumeFlowController
    @Bindable var router: AppRouter
    @Bindable var preferences: AppPreferences
    let sessionStore: SessionStore
    let onExitToRequired: () -> Void
    let onAttemptAlreadyClosed: (String) -> Void

    @Environment(\.connectivityMonitor) private var connectivityMonitor
    @Environment(\.horizontalSizeClass) private var horizontalSizeClass

    var body: some View {
        let runtime = PlayerRuntime.shared
        let engine = runtime.engine(
            for: attemptId,
            sessionStore: sessionStore,
            connectivity: connectivityMonitor
        )
        let basePrepareAPI = PrepareAPI(apiClient: sessionStore.apiClient)
        let resumePrepareAPI = ResumeOnlyPrepareAPI(
            delegate: basePrepareAPI,
            onAttemptAlreadyClosed: {
                onAttemptAlreadyClosed(attemptId)
            }
        )
        let partChoiceLoader = PartChoiceOptionsLoader(
            startContextStore: nil,
            api: OpenAPIPartChoiceMetadataAPI(apiClient: sessionStore.apiClient)
        )
        let assets = runtime.assetSource(
            for: attemptId,
            sessionStore: sessionStore,
            localeProvider: { @MainActor in preferences.locale }
        )
        let attachmentHost = runtime.attachmentHost(
            for: attemptId,
            engine: engine,
            sessionStore: sessionStore,
            assets: assets
        )

        PlayerHostView(
            attemptId: attemptId,
            engine: engine,
            bodyStore: runtime.bodyStore,
            locale: preferences.locale,
            partChoiceLoader: partChoiceLoader,
            prepareAPI: resumePrepareAPI,
            startContextStore: nil,
            assets: assets,
            managesScenePhase: false,
            realtimeHub: sessionStore.realtimeHub,
            onCloseAttempt: onExitToRequired,
            onBackToMyExams: onExitToRequired,
            onViewResult: onExitToRequired,
            onReplaceAttempt: { _ in onExitToRequired() },
            onOpenPrepare: { _ in onExitToRequired() }
        )
        .environment(\.playerAttachmentHost, attachmentHost)
        .bindAttemptEngineLifecycle(
            registry: runtime.engineRegistry,
            inboundLinkRouter: router.inboundLinkRouter
        )
        .onAppear {
            runtime.bindLifecycleIfNeeded(router: router, sessionStore: sessionStore)
            Thi360AppDelegate.refreshSupportedOrientations(for: horizontalSizeClass)
            evaluateEngineAttemptState(engine.state.attempt?.state)
        }
        .onChange(of: horizontalSizeClass) { _, newValue in
            Thi360AppDelegate.refreshSupportedOrientations(for: newValue)
        }
        .onChange(of: engine.state.attempt?.state) { _, newState in
            evaluateEngineAttemptState(newState)
        }
        .onDisappear {
            if flowController.activeAttemptId != attemptId {
                runtime.release(attemptId: attemptId)
            }
        }
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier("appUpdate.resume.playerScreen")
    }

    private func evaluateEngineAttemptState(_ attemptState: WireEnum.AttemptStateResponseState?) {
        guard let attemptState else { return }
        if attemptState == .IN_PROGRESS {
            flowController.markActiveAttemptSawInProgress(attemptId)
        } else if attemptState == .ABORTED {
            onAttemptAlreadyClosed(attemptId)
        } else if PartSelection.closedAttemptStates.contains(attemptState) {
            if !flowController.sawInProgressForActiveAttempt {
                onAttemptAlreadyClosed(attemptId)
            }
        }
    }
}
