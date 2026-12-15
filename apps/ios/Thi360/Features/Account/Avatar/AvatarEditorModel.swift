import CoreGraphics
import Foundation
import Observation
import UIKit

enum AvatarSourceLoadError: Error, Equatable, Sendable {
    case notFound
    case failed
}

enum AvatarFocusSaveError: Error, Equatable, Sendable {
    case avatarChanged
    case sourceMissing
    case rejected
    case ambiguous
}

enum AvatarNoticeStyle: Equatable, Sendable {
    case info
    case error
}

enum AvatarNoticeAction: Equatable, Sendable {
    case retryOpenEditor
    case retryRefreshProfile
}

struct AvatarNotice: Equatable, Sendable {
    let messageKey: String
    let style: AvatarNoticeStyle
    let action: AvatarNoticeAction?
}

enum AvatarEditorOutcome: Equatable, Sendable {
    case cancelled
    case saved(AccountProfile)
    case changed(reloadedProfile: AccountProfile?)
    case sourceMissing(reloadedProfile: AccountProfile?, missingSourceUrl: String)
    case changedElsewhere(reloadedProfile: AccountProfile)
    case removedElsewhere(reloadedProfile: AccountProfile)
    case uncertain
}

@Observable
@MainActor
final class AvatarEditorModel: Identifiable {
    enum SaveState: Equatable, Sendable {
        case idle
        case saving
        case saved(AccountProfile)
        case changed
        case sourceMissing
        case retryableError
        case uncertain
    }

    let id = UUID()
    let sourceImage: UIImage
    let sourceUrl: String
    let assetId: String
    let initialFocus: AvatarFocusPoint
    let baselineProfile: AccountProfile

    var focus: AvatarFocusPoint
    private(set) var saveState: SaveState = .idle
    private(set) var lastSubmittedFocus: AvatarFocusPoint?

    private let profileService: any ProfileServiceProtocol
    private let onComplete: @MainActor (AvatarEditorOutcome) -> Void

    init(
        profile: AccountProfile,
        sourceImage: UIImage,
        sourceUrl: String,
        assetId: String,
        profileService: any ProfileServiceProtocol,
        onComplete: @escaping @MainActor (AvatarEditorOutcome) -> Void = { _ in }
    ) {
        self.baselineProfile = profile
        self.sourceImage = sourceImage
        self.sourceUrl = sourceUrl
        self.assetId = assetId
        let startFocus = profile.effectiveAvatarFocus
        self.initialFocus = startFocus
        self.focus = startFocus
        self.profileService = profileService
        self.onComplete = onComplete
    }

    var isSaving: Bool {
        saveState == .saving
    }

    func geometry(for frameSize: CGSize) -> AvatarCoverGeometry {
        AvatarCoverGeometry(imageSize: sourceImage.size, frameSize: frameSize)
    }

    func updateFocus(_ next: AvatarFocusPoint) {
        guard !isSaving else { return }
        focus = next
    }

    func pan(from start: AvatarFocusPoint, delta: CGSize, in frameSize: CGSize) {
        guard !isSaving else { return }
        let next = geometry(for: frameSize).focusByPanning(from: start, delta: delta)
        focus = next
    }

    func nudge(_ direction: AvatarNudgeDirection, in frameSize: CGSize) {
        guard !isSaving else { return }
        let next = geometry(for: frameSize).focusByNudging(from: focus, direction: direction)
        focus = next
    }

    func resetToCenter() {
        guard !isSaving else { return }
        focus = .center
    }

    func cancel() {
        guard !isSaving else { return }
        if saveState == .uncertain {
            onComplete(.uncertain)
        } else {
            onComplete(.cancelled)
        }
    }

    func save() async {
        guard !isSaving else { return }
        saveState = .saving
        let submitted = focus.roundedTo3Decimals()
        lastSubmittedFocus = submitted

        switch await profileService.updateAvatarFocus(assetId: assetId, focus: submitted) {
        case let .success(updated):
            saveState = .saved(updated)
            onComplete(.saved(updated))
        case .failure(.avatarChanged):
            let reloaded = try? await profileService.fetchProfile()
            if let reloaded, !reloaded.hasAvatar {
                saveState = .changed
                onComplete(.removedElsewhere(reloadedProfile: reloaded))
            } else if let reloaded, reloaded.trimmedAvatarSourceUrl == nil {
                saveState = .sourceMissing
                onComplete(.sourceMissing(reloadedProfile: reloaded, missingSourceUrl: sourceUrl))
            } else {
                saveState = .changed
                onComplete(.changed(reloadedProfile: reloaded))
            }
        case .failure(.sourceMissing):
            let reloaded = try? await profileService.fetchProfile()
            saveState = .sourceMissing
            onComplete(.sourceMissing(reloadedProfile: reloaded, missingSourceUrl: sourceUrl))
        case .failure(.rejected):
            saveState = .retryableError
        case .failure(.ambiguous):
            await reconcileAfterAmbiguousSave(submitted: submitted)
        }
    }

    func retryReconcile() async {
        guard !isSaving, let submitted = lastSubmittedFocus else { return }
        saveState = .saving
        await reconcileAfterAmbiguousSave(submitted: submitted)
    }

    private func reconcileAfterAmbiguousSave(submitted: AvatarFocusPoint) async {
        let fresh: AccountProfile
        do {
            fresh = try await profileService.fetchProfile()
        } catch {
            saveState = .uncertain
            return
        }

        if fresh.trimmedAvatarSourceUrl != sourceUrl {
            if !fresh.hasAvatar {
                saveState = .changed
                onComplete(.removedElsewhere(reloadedProfile: fresh))
            } else if fresh.trimmedAvatarSourceUrl == nil {
                saveState = .sourceMissing
                onComplete(.sourceMissing(reloadedProfile: fresh, missingSourceUrl: sourceUrl))
            } else {
                saveState = .changed
                onComplete(.changedElsewhere(reloadedProfile: fresh))
            }
            return
        }

        let freshFocus = fresh.effectiveAvatarFocus
        if freshFocus.matches(submitted) {
            saveState = .saved(fresh)
            onComplete(.saved(fresh))
        } else if freshFocus.matches(initialFocus) {
            saveState = .retryableError
        } else {
            saveState = .changed
            onComplete(.changedElsewhere(reloadedProfile: fresh))
        }
    }
}
