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
    case sourceMissing(reloadedProfile: AccountProfile?)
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

    func updateFocus(_ next: AvatarFocusPoint) {
        guard !isSaving else { return }
        focus = next
    }

    func resetToCenter() {
        guard !isSaving else { return }
        focus = .center
    }

    func cancel() {
        guard !isSaving else { return }
        onComplete(.cancelled)
    }

    func save() async {
        guard !isSaving else { return }
        saveState = .saving
        let submitted = focus.roundedTo3Decimals()
        switch await profileService.updateAvatarFocus(assetId: assetId, focus: submitted) {
        case let .success(updated):
            saveState = .saved(updated)
            onComplete(.saved(updated))
        case .failure:
            // Red-first baseline: assumes saved on network loss without reconciling profile.
            saveState = .saved(baselineProfile)
            onComplete(.saved(baselineProfile))
        }
    }

    func retryReconcile() async {
        // Implemented after red-first baseline.
    }
}
