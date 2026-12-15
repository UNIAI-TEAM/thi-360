import PhotosUI
import SwiftUI

struct ProfileView: View {
    @Bindable var viewModel: ProfileViewModel
    @Bindable var preferences: AppPreferences
    var isEmbeddedPane: Bool = false
    var onVerifyEmail: () -> Void = {}

    @Environment(\.brandPalette) private var palette
    @Environment(\.horizontalSizeClass) private var horizontalSizeClass
    @Environment(\.shellWidth) private var shellWidth
    @Environment(\.scenePhase) private var scenePhase
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    private var horizontalPadding: CGFloat {
        ScreenSpacing.horizontalPadding(horizontalSizeClass: horizontalSizeClass, shellWidth: shellWidth)
    }

    @State private var selectedPhotoItem: PhotosPickerItem?
    @State private var avatarReloadToken: Int = 0
    @State private var didDisappearOnce: Bool = false

    private var locale: AppLocale { preferences.locale }

    var body: some View {
        ZStack(alignment: .top) {
            ScrollView {
                VStack(alignment: .leading, spacing: 20) {
                    if isEmbeddedPane {
                        Text(ProfileStrings.text("account.profile.title", locale: locale))
                            .font(.largeTitle.weight(.bold))
                            .foregroundStyle(palette.textColor)
                            .accessibilityAddTraits(.isHeader)
                            .accessibilityIdentifier("profile.heading")
                    }

                    contentByState
                }
                .frame(maxWidth: isEmbeddedPane ? 680 : 620, alignment: .leading)
                .frame(maxWidth: .infinity, alignment: .center)
                .padding(.horizontal, horizontalPadding)
                .padding(.vertical, 20)
            }
            .background(palette.bgPageColor.ignoresSafeArea())

            if let toast = viewModel.activeToast {
                ProfileToastBanner(viewModel: viewModel, locale: locale, toast: toast)
                    .padding(.horizontal, 16)
                    .padding(.top, 8)
                    .transition(Motion.bannerTransition(edge: .top, reduceMotion: reduceMotion))
            }
        }
        .animation(
            Motion.presenceAnimation(
                isPresented: viewModel.activeToast != nil,
                reduceMotion: reduceMotion
            ),
            value: viewModel.activeToast?.id
        )
        .navigationTitle(isEmbeddedPane ? "" : ProfileStrings.text("account.profile.title", locale: locale))
        .navigationBarTitleDisplayMode(.inline)
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier("profile.screen")
        .onAppear {
            if didDisappearOnce {
                didDisappearOnce = false
                avatarReloadToken &+= 1
            }
            viewModel.syncFromStoreIfChanged()
            viewModel.tickCooldown(locale: locale)
        }
        .onDisappear {
            didDisappearOnce = true
        }
        .task {
            await viewModel.onAppearLoad()
        }
        .onChange(of: viewModel.profile) { oldProfile, newProfile in
            viewModel.syncFromStoreIfChanged()
            if oldProfile?.avatarAssetId != newProfile?.avatarAssetId {
                avatarReloadToken &+= 1
            }
        }
        .onChange(of: scenePhase) { _, newPhase in
            if newPhase == .active {
                viewModel.tickCooldown(locale: locale)
            }
        }
        .task(id: viewModel.cooldown) {
            guard viewModel.cooldown != .ready else { return }
            while !Task.isCancelled && viewModel.isCooldownActive {
                try? await Task.sleep(nanoseconds: 500_000_000)
                if !Task.isCancelled {
                    viewModel.tickCooldown(locale: locale)
                }
            }
        }
        .confirmationDialog(
            ProfileStrings.text("account.profile.avatar.title", locale: locale),
            isPresented: $viewModel.isShowingAvatarSourceDialog,
            titleVisibility: .visible
        ) {
            Button(ProfileStrings.text("account.profile.avatar.sourceGallery", locale: locale)) {
                viewModel.selectGallerySource()
            }
            .accessibilityIdentifier("profile.avatar.sourceGalleryButton")

            if viewModel.hasCamera {
                Button(ProfileStrings.text("account.profile.avatar.sourceCamera", locale: locale)) {
                    Task { await viewModel.selectCameraSource() }
                }
                .accessibilityIdentifier("profile.avatar.sourceCameraButton")
            }

            Button(ProfileStrings.text("account.profile.email.cancel", locale: locale), role: .cancel) {
                viewModel.cancelMediaPicker()
            }
        }
        .photosPicker(
            isPresented: $viewModel.isShowingPhotosPicker,
            selection: $selectedPhotoItem,
            matching: .images
        )
        .onChange(of: selectedPhotoItem) { _, newItem in
            guard let newItem else { return }
            selectedPhotoItem = nil
            Task {
                if let data = try? await newItem.loadTransferable(type: Data.self) {
                    await viewModel.handleSelectedImageData(data, locale: locale)
                } else {
                    await viewModel.handleSelectedImageData(Data(), locale: locale)
                }
            }
        }
        .fullScreenCover(isPresented: $viewModel.isShowingCameraPicker) {
            CameraImagePickerView(
                onPickedData: { data in
                    viewModel.isShowingCameraPicker = false
                    Task { await viewModel.handleSelectedImageData(data, locale: locale) }
                },
                onCancel: {
                    viewModel.cancelMediaPicker()
                }
            )
            .ignoresSafeArea()
        }
        .fullScreenCover(item: $viewModel.activeAvatarEditor) { editorModel in
            AvatarEditorView(model: editorModel, locale: locale)
        }
    }

    private var profileStatePhase: Int {
        switch viewModel.profileState {
        case .loading: 0
        case .loaded: 1
        case .empty, .failed: 2
        }
    }

    @ViewBuilder
    private var contentByState: some View {
        Group {
            switch viewModel.profileState {
            case .loading:
                ProfileLoadingView(locale: locale)
                    .transition(Motion.contentReplaceTransition)
            case let .loaded(profile, stale):
                VStack(alignment: .leading, spacing: 20) {
                    if stale, let refreshError = viewModel.refreshError {
                        ProfileStaleRefreshBanner(viewModel: viewModel, locale: locale, kind: refreshError)
                            .transition(Motion.bannerTransition(edge: .top, reduceMotion: reduceMotion))
                    }

                    Text(ProfileStrings.text("account.profile.intro", locale: locale))
                        .font(.subheadline)
                        .foregroundStyle(palette.textMutedColor)
                        .fixedSize(horizontal: false, vertical: true)
                        .accessibilityIdentifier("profile.intro")
                        .accountProbe(
                            id: "profile.intro",
                            label: ProfileStrings.text("account.profile.intro", locale: locale)
                        )

                    if profile.needsEmailVerificationBanner {
                        ProfileUnverifiedEmailBanner(locale: locale, onVerifyEmail: onVerifyEmail)
                    }

                    ProfileAvatarSection(
                        viewModel: viewModel,
                        profile: profile,
                        locale: locale,
                        avatarReloadToken: avatarReloadToken
                    )

                    ProfilePersonalInfoSection(viewModel: viewModel, profile: profile, locale: locale)

                    ProfileEmailSection(viewModel: viewModel, profile: profile, locale: locale)
                }
                .animation(
                    Motion.presenceAnimation(
                        isPresented: stale && viewModel.refreshError != nil,
                        reduceMotion: reduceMotion
                    ),
                    value: stale && viewModel.refreshError != nil
                )
                .transition(Motion.contentReplaceTransition)
            case .empty:
                ProfileErrorCard(viewModel: viewModel, locale: locale, isOffline: false)
                    .transition(Motion.contentReplaceTransition)
            case let .failed(kind, _, _):
                ProfileErrorCard(viewModel: viewModel, locale: locale, isOffline: kind == .offline)
                    .transition(Motion.contentReplaceTransition)
            }
        }
        .animation(Motion.fast, value: profileStatePhase)
    }
}
