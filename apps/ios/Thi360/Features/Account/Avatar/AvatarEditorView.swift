import SwiftUI
import UIKit

struct AvatarEditorView: View {
    @Bindable var model: AvatarEditorModel
    let locale: AppLocale

    @Environment(\.brandPalette) private var palette
    @Environment(\.colorScheme) private var colorScheme

    @State private var dragStartFocus: AvatarFocusPoint?

    private var scrimColor: Color {
        colorScheme == .dark
            ? palette.bgPageColor.opacity(0.68)
            : palette.textColor.opacity(0.55)
    }

    private var ringColor: Color {
        colorScheme == .dark
            ? palette.textColor
            : palette.bgSurfaceColor
    }

    private var pillBackground: Color {
        colorScheme == .dark
            ? palette.bgPageColor.opacity(0.82)
            : palette.textColor.opacity(0.72)
    }

    private var pillForeground: Color {
        colorScheme == .dark
            ? palette.textColor
            : palette.bgSurfaceColor
    }

    var body: some View {
        VStack(spacing: 0) {
            headerBar

            Divider()
                .overlay(palette.borderColor)

            GeometryReader { container in
                let isWideLandscape = container.size.width >= 560 && container.size.width > container.size.height
                let side = Self.resolvedStageSide(for: container.size, isWideLandscape: isWideLandscape)
                let stageGeom = model.geometry(for: CGSize(width: side, height: side))

                ScrollView {
                    Group {
                        if isWideLandscape {
                            HStack(alignment: .center, spacing: 20) {
                                stageView(side: side, geometry: stageGeom)

                                VStack(alignment: .leading, spacing: 14) {
                                    descriptionText(geometry: stageGeom)
                                    previewAndCenterCard(geometry: stageGeom)
                                    statusBanner
                                }
                                .frame(maxWidth: 360, alignment: .leading)
                            }
                            .frame(maxWidth: 840, alignment: .center)
                            .frame(maxWidth: .infinity, minHeight: max(0, container.size.height - 24), alignment: .center)
                        } else {
                            VStack(alignment: .leading, spacing: 16) {
                                descriptionText(geometry: stageGeom)
                                stageView(side: side, geometry: stageGeom)
                                    .frame(maxWidth: .infinity, alignment: .center)
                                previewAndCenterCard(geometry: stageGeom)
                                statusBanner
                            }
                            .frame(maxWidth: 520, alignment: .leading)
                            .frame(maxWidth: .infinity, alignment: .center)
                        }
                    }
                    .padding(.horizontal, 16)
                    .padding(.vertical, 12)
                }
            }
        }
        .background(palette.bgPageColor.ignoresSafeArea())
        .interactiveDismissDisabled(!model.canCancel)
        .onChange(of: model.canEdit) { _, editable in
            if !editable {
                dragStartFocus = nil
            }
        }
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier("profile.avatar.editor.screen")
    }

    private var headerBar: some View {
        ZStack {
            Text(ProfileStrings.text("account.profile.avatar.editor.title", locale: locale))
                .font(.headline)
                .foregroundStyle(palette.textColor)
                .lineLimit(1)
                .padding(.horizontal, 84)
                .accessibilityAddTraits(.isHeader)
                .accessibilityIdentifier("profile.avatar.editor.title")

            HStack {
                cancelButton
                Spacer(minLength: 8)
                saveButton
            }
        }
        .padding(.horizontal, 12)
        .padding(.vertical, 4)
        .frame(minHeight: 52)
        .background(palette.bgSurfaceColor)
    }

    static func resolvedStageSide(for containerSize: CGSize, isWideLandscape: Bool) -> CGFloat {
        if isWideLandscape {
            let maxByHeight = max(180, containerSize.height - 32)
            let maxByWidth = max(180, containerSize.width * 0.52)
            return min(420, maxByHeight, maxByWidth)
        }
        let maxByWidth = max(200, min(460, containerSize.width - 32))
        let maxByHeight = max(200, containerSize.height - 170)
        return min(maxByWidth, maxByHeight)
    }

    @ViewBuilder
    private var statusBanner: some View {
        if model.isRetryableError {
            retryableErrorBanner
        } else if model.isUncertain {
            uncertainReconcileBanner
        }
    }

    private func descriptionText(geometry: AvatarCoverGeometry) -> some View {
        let key = model.descriptionKey(for: geometry)
        let text = ProfileStrings.text(key, locale: locale)
        return Text(text)
            .font(.subheadline)
            .foregroundStyle(palette.textMutedColor)
            .fixedSize(horizontal: false, vertical: true)
            .padding(.horizontal, 4)
            .accessibilityIdentifier("profile.avatar.editor.description")
            .accountProbe(id: "profile.avatar.editor.description", label: text)
    }

    private func stageView(side: CGFloat, geometry geom: AvatarCoverGeometry) -> some View {
        let size = CGSize(width: side, height: side)
        let movable = model.canMove(in: geom)
        let offset = geom.centerOffset(for: model.focus)
        let label = Self.stageAccessibilityLabel(
            geometry: geom,
            isSaving: model.isSaving,
            isUncertain: model.isUncertain,
            locale: locale
        )
        let value = Self.stageAccessibilityValue(focus: model.focus, locale: locale)
        let actions = Self.accessibilityActionDescriptors(
            geometry: geom,
            canEdit: model.canEdit,
            locale: locale
        )

        return ZStack {
            (colorScheme == .dark ? palette.bgSubtleColor : palette.textColor)

            Image(uiImage: model.sourceImage)
                .resizable()
                .frame(width: geom.scaledSize.width, height: geom.scaledSize.height)
                .offset(x: offset.width, y: offset.height)
                .opacity(model.isSaving ? 0.55 : 1)

            CircularCutoutMask()
                .fill(scrimColor, style: FillStyle(eoFill: true))
                .allowsHitTesting(false)

            Circle()
                .strokeBorder(ringColor, lineWidth: 2)
                .allowsHitTesting(false)

            if movable {
                VStack {
                    Spacer()
                    Text(ProfileStrings.text("account.profile.avatar.editor.dragHint", locale: locale))
                        .font(.footnote.weight(.medium))
                        .foregroundStyle(pillForeground)
                        .padding(.horizontal, 12)
                        .padding(.vertical, 5)
                        .background(Capsule(style: .continuous).fill(pillBackground))
                        .padding(.bottom, 14)
                }
                .allowsHitTesting(false)
            }
        }
        .frame(width: side, height: side)
        .clipShape(RoundedRectangle(cornerRadius: 16, style: .continuous))
        .contentShape(Rectangle())
        .gesture(
            DragGesture(minimumDistance: 0)
                .onChanged { gesture in
                    guard movable else { return }
                    if dragStartFocus == nil {
                        dragStartFocus = model.focus
                    }
                    if let start = dragStartFocus {
                        model.pan(from: start, delta: gesture.translation, in: size)
                    }
                }
                .onEnded { _ in
                    dragStartFocus = nil
                },
            including: movable ? .all : .subviews
        )
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(label)
        .accessibilityValue(value)
        .accessibilityIdentifier("profile.avatar.editor.stage")
        .modifier(
            StageAccessibilityActionsModifier(
                actions: actions,
                movable: movable,
                primaryAxisIsVertical: geom.canPanY,
                onNudge: { direction in
                    model.nudge(direction, in: size)
                }
            )
        )
        .accountProbe(id: "profile.avatar.editor.stage", label: "\(label) · \(value)")
    }

    private func previewAndCenterCard(geometry: AvatarCoverGeometry) -> some View {
        let previewSize: CGFloat = 44
        let previewGeom = model.geometry(for: CGSize(width: previewSize, height: previewSize))
        let previewOffset = previewGeom.centerOffset(for: model.focus)

        return HStack(spacing: 12) {
            ZStack {
                Image(uiImage: model.sourceImage)
                    .resizable()
                    .frame(width: previewGeom.scaledSize.width, height: previewGeom.scaledSize.height)
                    .offset(x: previewOffset.width, y: previewOffset.height)
            }
            .frame(width: previewSize, height: previewSize)
            .clipShape(Circle())
            .overlay(Circle().strokeBorder(palette.borderColor, lineWidth: 1))
            .accessibilityHidden(true)

            Text(ProfileStrings.text("account.profile.avatar.editor.preview", locale: locale))
                .font(.subheadline)
                .foregroundStyle(palette.textSecondaryColor)

            Spacer(minLength: 8)

            if geometry.canPan {
                let centerTitle = ProfileStrings.text("account.profile.avatar.editor.center", locale: locale)
                Button {
                    model.resetToCenter()
                } label: {
                    HStack(spacing: 6) {
                        Image(systemName: "scope")
                            .font(.subheadline.weight(.semibold))
                            .accessibilityHidden(true)
                        Text(centerTitle)
                            .font(.subheadline.weight(.semibold))
                    }
                    .foregroundStyle(palette.textColor)
                    .padding(.horizontal, 14)
                    .frame(minWidth: 44, minHeight: 44)
                    .background(
                        RoundedRectangle(cornerRadius: 12, style: .continuous)
                            .fill(palette.bgSubtleColor)
                    )
                    .opacity(model.canEdit ? 1 : 0.5)
                    .contentShape(Rectangle())
                }
                .buttonStyle(.pressScale)
                .disabled(!model.canEdit)
                .accessibilityIdentifier("profile.avatar.editor.centerButton")
                .accountProbe(id: "profile.avatar.editor.centerButton", label: centerTitle)
            }
        }
        .padding(.horizontal, 14)
        .padding(.vertical, 12)
        .background(
            RoundedRectangle(cornerRadius: 16, style: .continuous)
                .fill(palette.bgSurfaceColor)
        )
        .overlay(
            RoundedRectangle(cornerRadius: 16, style: .continuous)
                .strokeBorder(palette.borderColor, lineWidth: 1)
        )
    }

    private var retryableErrorBanner: some View {
        let message = ProfileStrings.text("account.profile.avatar.editor.saveFailed", locale: locale)
        return HStack(alignment: .top, spacing: 8) {
            Image(systemName: "exclamationmark.circle.fill")
                .font(.subheadline)
                .foregroundStyle(palette.dangerTextColor)
                .accessibilityHidden(true)
            Text(message)
                .font(.footnote)
                .foregroundStyle(palette.dangerTextColor)
                .fixedSize(horizontal: false, vertical: true)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(12)
        .background(
            RoundedRectangle(cornerRadius: 12, style: .continuous)
                .fill(palette.dangerBgColor)
        )
        .overlay(
            RoundedRectangle(cornerRadius: 12, style: .continuous)
                .strokeBorder(palette.dangerTextColor.opacity(0.3), lineWidth: 1)
        )
        .accessibilityElement(children: .combine)
        .accessibilityIdentifier("profile.avatar.editor.errorBanner")
        .accountProbe(id: "profile.avatar.editor.errorBanner", label: message)
    }

    private var uncertainReconcileBanner: some View {
        let message = ProfileStrings.text("account.profile.avatar.editor.saveUncertain", locale: locale)
        let retryTitle = AppStrings.common("common.retry", locale: locale)
        return VStack(alignment: .leading, spacing: 10) {
            HStack(alignment: .top, spacing: 8) {
                Image(systemName: "exclamationmark.circle.fill")
                    .font(.subheadline)
                    .foregroundStyle(palette.dangerTextColor)
                    .accessibilityHidden(true)
                Text(message)
                    .font(.footnote)
                    .foregroundStyle(palette.dangerTextColor)
                    .fixedSize(horizontal: false, vertical: true)
            }

            Button {
                model.startRetryReconcile()
            } label: {
                Text(retryTitle)
                    .font(.footnote.weight(.semibold))
                    .foregroundStyle(palette.primaryTextColor)
                    .padding(.horizontal, 14)
                    .frame(minWidth: 44, minHeight: 44)
                    .background(
                        RoundedRectangle(cornerRadius: 10, style: .continuous)
                            .fill(palette.bgSurfaceColor)
                    )
                    .opacity(model.canRetryReconcile ? 1 : 0.45)
                    .contentShape(Rectangle())
            }
            .buttonStyle(.pressScale)
            .disabled(!model.canRetryReconcile)
            .accessibilityIdentifier("profile.avatar.editor.retryReconcileButton")
            .accountProbe(id: "profile.avatar.editor.retryReconcileButton", label: retryTitle)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(12)
        .background(
            RoundedRectangle(cornerRadius: 12, style: .continuous)
                .fill(palette.dangerBgColor)
        )
        .overlay(
            RoundedRectangle(cornerRadius: 12, style: .continuous)
                .strokeBorder(palette.dangerTextColor.opacity(0.3), lineWidth: 1)
        )
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier("profile.avatar.editor.uncertainBanner")
        .accountProbe(id: "profile.avatar.editor.uncertainBanner", label: message)
    }

    private var cancelButton: some View {
        let title = ProfileStrings.text("account.profile.avatar.editor.cancel", locale: locale)
        return Button {
            model.cancel()
        } label: {
            Text(title)
                .font(.body)
                .foregroundStyle(palette.primaryTextColor)
                .opacity(model.canCancel ? 1 : 0.45)
                .padding(.horizontal, 8)
                .frame(minWidth: 44, minHeight: 44)
                .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .disabled(!model.canCancel)
        .accessibilityIdentifier("profile.avatar.editor.cancelButton")
        .accountProbe(id: "profile.avatar.editor.cancelButton", label: title)
    }

    private var saveButton: some View {
        let title = ProfileStrings.text("account.profile.avatar.editor.save", locale: locale)
        return Button {
            model.startSave()
        } label: {
            ZStack {
                Text(title)
                    .font(.body.weight(.semibold))
                    .foregroundStyle(palette.primaryTextColor)
                    .opacity(model.isSaving ? 0 : (model.canSave ? 1 : 0.45))
                if model.isSaving {
                    ProgressView()
                        .tint(palette.primaryTextColor)
                        .accessibilityHidden(true)
                }
            }
            .padding(.horizontal, 8)
            .frame(minWidth: 44, minHeight: 44)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .disabled(!model.canSave)
        .accessibilityLabel(title)
        .accessibilityIdentifier("profile.avatar.editor.saveButton")
        .accountProbe(id: "profile.avatar.editor.saveButton", label: title)
    }

    struct AccessibilityActionDescriptor: Equatable, Sendable {
        let direction: AvatarNudgeDirection
        let name: String
    }

    static func stageAccessibilityLabel(
        geometry: AvatarCoverGeometry,
        isSaving: Bool,
        isUncertain: Bool = false,
        locale: AppLocale
    ) -> String {
        if isSaving {
            return ProfileStrings.text("account.profile.avatar.editor.stageSavingLabel", locale: locale)
        }
        if isUncertain {
            let base = ProfileStrings.text("account.profile.avatar.editor.stageLabel", locale: locale)
            let uncertain = ProfileStrings.text("account.profile.avatar.editor.saveUncertain", locale: locale)
            return "\(base). \(uncertain)"
        }
        if !geometry.canPan {
            let base = ProfileStrings.text("account.profile.avatar.editor.stageLabel", locale: locale)
            let fit = ProfileStrings.text("account.profile.avatar.editor.fitDescription", locale: locale)
            return "\(base). \(fit)"
        }
        return ProfileStrings.text("account.profile.avatar.editor.stageLabel", locale: locale)
    }

    static func stageAccessibilityValue(focus: AvatarFocusPoint, locale: AppLocale) -> String {
        ProfileStrings.text(
            "account.profile.avatar.editor.a11yValue",
            locale: locale,
            replacements: [
                "x": "\(focus.percentX)",
                "y": "\(focus.percentY)"
            ]
        )
    }

    static func accessibilityActionDescriptors(
        geometry: AvatarCoverGeometry,
        canEdit: Bool,
        locale: AppLocale
    ) -> [AccessibilityActionDescriptor] {
        guard canEdit else { return [] }
        return geometry.availableNudgeDirections.map { direction in
            let key: String
            switch direction {
            case .up:
                key = "account.profile.avatar.editor.moveUp"
            case .down:
                key = "account.profile.avatar.editor.moveDown"
            case .left:
                key = "account.profile.avatar.editor.moveLeft"
            case .right:
                key = "account.profile.avatar.editor.moveRight"
            }
            return AccessibilityActionDescriptor(
                direction: direction,
                name: ProfileStrings.text(key, locale: locale)
            )
        }
    }
}

private struct CircularCutoutMask: Shape {
    func path(in rect: CGRect) -> Path {
        var path = Path()
        path.addRect(rect)
        path.addEllipse(in: rect)
        return path
    }
}

private struct StageAccessibilityActionsModifier: ViewModifier {
    let actions: [AvatarEditorView.AccessibilityActionDescriptor]
    let movable: Bool
    let primaryAxisIsVertical: Bool
    let onNudge: (AvatarNudgeDirection) -> Void

    func body(content: Content) -> some View {
        let withCustomActions = actions.reduce(AnyView(content)) { view, descriptor in
            AnyView(
                view.accessibilityAction(named: Text(descriptor.name)) {
                    onNudge(descriptor.direction)
                }
            )
        }
        if movable {
            withCustomActions.accessibilityAdjustableAction { direction in
                switch direction {
                case .increment:
                    onNudge(primaryAxisIsVertical ? .up : .right)
                case .decrement:
                    onNudge(primaryAxisIsVertical ? .down : .left)
                @unknown default:
                    break
                }
            }
        } else {
            withCustomActions
        }
    }
}
