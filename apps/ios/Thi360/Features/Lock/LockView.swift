import SwiftUI

struct LockView: View {
    @Bindable var viewModel: LockViewModel
    @Bindable var preferences: AppPreferences
    var displayName: String? = nil

    @Environment(\.brandPalette) private var palette
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    @State private var shakeCount: CGFloat = 0

    private var locale: AppLocale { preferences.locale }

    private var resolvedDisplayName: String {
        let candidate = displayName?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
        if !candidate.isEmpty {
            return candidate
        }
        return viewModel.lockedUsername.isEmpty
            ? ShellStrings.text("shell.app.name", locale: locale)
            : viewModel.lockedUsername
    }

    private var initials: String {
        AccountProfile.makeInitials(fullName: displayName, username: viewModel.lockedUsername)
    }

    /// Mật khẩu thành nút chính khi không dùng được Face ID hoặc vừa có lỗi cần chú ý.
    private var passwordIsPrimary: Bool {
        !viewModel.canUseBiometrics || viewModel.isErrorEmphasized
    }

    private var statusText: String {
        viewModel.errorMessage(locale: locale) ?? viewModel.subtitleText(locale: locale)
    }

    private var statusColor: Color {
        if viewModel.isErrorEmphasized { return palette.dangerTextColor }
        return viewModel.errorMessageKey == nil ? palette.textSecondaryColor : palette.textMutedColor
    }

    var body: some View {
        GeometryReader { proxy in
            ScrollView {
                VStack(spacing: 0) {
                    BrandMark(markSize: 32, locale: locale)
                        .padding(.top, 28)

                    identity
                        .padding(.top, 40)

                    Spacer(minLength: 32)

                    unlockArea

                    Spacer(minLength: 32)

                    footerActions
                        .padding(.bottom, 20)
                }
                .frame(maxWidth: 440)
                .padding(.horizontal, 24)
                .frame(maxWidth: .infinity, minHeight: proxy.size.height)
            }
            .scrollBounceBehavior(.basedOnSize)
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .background(background.ignoresSafeArea())
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier("session.locked.screen")
        .onAppear {
            viewModel.checkInvalidationOnAppear()
        }
        .onChange(of: viewModel.errorMessageKey) { _, _ in
            guard viewModel.isErrorEmphasized, !reduceMotion else { return }
            withAnimation(Motion.errorShake) { shakeCount += 1 }
        }
    }

    private var background: some View {
        ZStack(alignment: .top) {
            palette.bgSurfaceColor
            RadialGradient(
                colors: [palette.primaryFillColor.opacity(0.16), palette.primaryFillColor.opacity(0)],
                center: .top,
                startRadius: 0,
                endRadius: 360
            )
            .frame(height: 360)
            .accessibilityHidden(true)
        }
    }

    private var identity: some View {
        VStack(spacing: 0) {
            ZStack {
                Circle()
                    .fill(palette.primaryContainerStrongColor)
                Text(initials)
                    .font(.system(size: 26, weight: .semibold))
                    .foregroundStyle(palette.primaryTextColor)
            }
            .frame(width: 72, height: 72)
            .overlay(Circle().strokeBorder(palette.bgSurfaceColor, lineWidth: 4))
            .accessibilityHidden(true)

            Text(AccountStrings.text("lock.greeting", locale: locale))
                .font(.subheadline)
                .foregroundStyle(palette.textMutedColor)
                .padding(.top, 16)

            Text(resolvedDisplayName)
                .font(.title2.weight(.bold))
                .foregroundStyle(palette.textColor)
                .multilineTextAlignment(.center)
                .padding(.top, 2)
                .accessibilityAddTraits(.isHeader)
                .accessibilityIdentifier("lock.displayName")

            if !viewModel.lockedUsername.isEmpty, viewModel.lockedUsername != resolvedDisplayName {
                Text(viewModel.lockedUsername)
                    .font(.footnote)
                    .foregroundStyle(palette.textMutedColor)
                    .padding(.top, 2)
                    .accessibilityIdentifier("lock.username")
            }
        }
    }

    private var unlockArea: some View {
        VStack(spacing: 16) {
            if viewModel.canUseBiometrics {
                Button {
                    Task { await viewModel.unlockWithBiometrics(locale: locale) }
                } label: {
                    glyphTile(
                        symbol: viewModel.biometricKind.symbolName,
                        tint: viewModel.isErrorEmphasized ? palette.dangerTextColor : palette.primaryTextColor,
                        fill: viewModel.isErrorEmphasized ? palette.dangerBgColor : palette.primaryFillColor.opacity(0.12),
                        showsProgress: viewModel.isAuthenticating
                    )
                    .modifier(ShakeEffect(travel: shakeCount))
                }
                .buttonStyle(.pressScale)
                .disabled(viewModel.isAuthenticating || viewModel.isSigningOut)
                .accessibilityLabel(viewModel.unlockButtonTitle(locale: locale))
                .accessibilityIdentifier("lock.unlockBiometricButton")
            } else {
                glyphTile(
                    symbol: "lock.fill",
                    tint: palette.textMutedColor,
                    fill: palette.bgSubtleColor,
                    showsProgress: false
                )
                .accessibilityHidden(true)
            }

            Text(statusText)
                .font(.subheadline)
                .foregroundStyle(statusColor)
                .multilineTextAlignment(.center)
                .fixedSize(horizontal: false, vertical: true)
                .frame(maxWidth: 300)
                .accessibilityIdentifier(viewModel.errorMessageKey == nil ? "lock.subtitle" : "lock.statusBanner")
                .animation(Motion.colorAnimation(reduceMotion: reduceMotion), value: viewModel.errorMessageKey)
        }
    }

    private func glyphTile(symbol: String, tint: Color, fill: Color, showsProgress: Bool) -> some View {
        ZStack {
            RoundedRectangle(cornerRadius: 28, style: .continuous)
                .fill(fill)
                .frame(width: 88, height: 88)
                .background(
                    RoundedRectangle(cornerRadius: 36, style: .continuous)
                        .fill(fill.opacity(0.45))
                        .frame(width: 104, height: 104)
                )
            if showsProgress {
                ProgressView()
                    .controlSize(.large)
                    .tint(tint)
            } else {
                Image(systemName: symbol)
                    .font(.system(size: 42, weight: .regular))
                    .foregroundStyle(tint)
                    .accessibilityHidden(true)
            }
        }
        .frame(width: 104, height: 104)
        .contentShape(RoundedRectangle(cornerRadius: 36, style: .continuous))
    }

    private var footerActions: some View {
        VStack(spacing: 6) {
            Button {
                viewModel.openPasswordFallback()
            } label: {
                Text(AccountStrings.text("lock.enterPasswordButton", locale: locale))
                    .font(.body.weight(.semibold))
                    .foregroundStyle(passwordIsPrimary ? palette.onPrimaryColor : palette.primaryTextColor)
                    .frame(maxWidth: passwordIsPrimary ? .infinity : nil, minHeight: passwordIsPrimary ? 50 : 44)
                    .padding(.horizontal, 20)
                    .background(
                        Capsule(style: .continuous)
                            .fill(passwordIsPrimary ? palette.primaryFillColor : .clear)
                    )
                    .contentShape(Capsule(style: .continuous))
            }
            .buttonStyle(.pressScale)
            .disabled(viewModel.isSigningOut)
            .accessibilityIdentifier("lock.enterPasswordButton")

            // Chữ lớn (Dynamic Type) không vừa một dòng thì xếp hai dòng, không bẻ đôi nút.
            ViewThatFits(in: .horizontal) {
                HStack(spacing: 4) {
                    notYouLabel
                    switchAccountButton
                }
                VStack(spacing: 0) {
                    notYouLabel
                    switchAccountButton
                }
            }
        }
        .animation(Motion.colorAnimation(reduceMotion: reduceMotion), value: passwordIsPrimary)
    }
}

extension LockView {
    fileprivate var notYouLabel: some View {
        Text(AccountStrings.text("lock.notYou", locale: locale))
            .font(.subheadline)
            .foregroundStyle(palette.textMutedColor)
            .multilineTextAlignment(.center)
    }

    fileprivate var switchAccountButton: some View {
        Button {
            Task { await viewModel.signInWithOtherAccount() }
        } label: {
            Text(AccountStrings.text("lock.otherAccountButton", locale: locale))
                .font(.subheadline.weight(.semibold))
                .foregroundStyle(palette.primaryTextColor)
                .fixedSize()
                .frame(minHeight: 44)
                .padding(.horizontal, 6)
                .contentShape(Rectangle())
        }
        .buttonStyle(.pressScale)
        .disabled(viewModel.isSigningOut)
        .accessibilityIdentifier("lock.otherAccountButton")
    }
}

/// Rung ngang nhẹ khi Face ID không nhận ra.
private struct ShakeEffect: GeometryEffect {
    var travel: CGFloat

    var animatableData: CGFloat {
        get { travel }
        set { travel = newValue }
    }

    func effectValue(size: CGSize) -> ProjectionTransform {
        ProjectionTransform(CGAffineTransform(translationX: 8 * sin(travel * .pi * 4), y: 0))
    }
}
