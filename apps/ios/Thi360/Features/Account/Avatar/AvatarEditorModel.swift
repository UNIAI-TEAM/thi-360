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

    let id: UUID
    let sourceImage: UIImage
    let sourceUrl: String
    let assetId: String
    let initialFocus: AvatarFocusPoint
    let baselineProfile: AccountProfile

    var focus: AvatarFocusPoint
    private(set) var saveState: SaveState = .idle
    private(set) var lastSubmittedFocus: AvatarFocusPoint?
    private(set) var isInvalidated: Bool = false
    private var didComplete: Bool = false

    @ObservationIgnored private var saveTask: Task<Void, Never>?
    private let profileService: any ProfileServiceProtocol
    private let onComplete: @MainActor (AvatarEditorOutcome) -> Void

    init(
        id: UUID = UUID(),
        profile: AccountProfile,
        sourceImage: UIImage,
        sourceUrl: String,
        assetId: String,
        profileService: any ProfileServiceProtocol,
        onComplete: @escaping @MainActor (AvatarEditorOutcome) -> Void = { _ in }
    ) {
        self.id = id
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

    var isUncertain: Bool {
        saveState == .uncertain
    }

    var isRetryableError: Bool {
        saveState == .retryableError
    }

    var canEdit: Bool {
        !isInvalidated && !didComplete && (saveState == .idle || saveState == .retryableError)
    }

    var canSave: Bool {
        canEdit
    }

    var canCancel: Bool {
        !isInvalidated && !didComplete && (saveState == .idle || saveState == .retryableError || saveState == .uncertain)
    }

    var canRetryReconcile: Bool {
        !isInvalidated && !didComplete && saveState == .uncertain && lastSubmittedFocus != nil
    }

    func canMove(in geometry: AvatarCoverGeometry) -> Bool {
        canEdit && geometry.canPan
    }

    func descriptionKey(for geometry: AvatarCoverGeometry) -> String {
        if isSaving {
            return "account.profile.avatar.editor.savingDescription"
        }
        if isUncertain {
            return "account.profile.avatar.editor.saveUncertain"
        }
        if !geometry.canPan {
            return "account.profile.avatar.editor.fitDescription"
        }
        return "account.profile.avatar.editor.description"
    }

    func geometry(for frameSize: CGSize) -> AvatarCoverGeometry {
        AvatarCoverGeometry(imageSize: sourceImage.size, frameSize: frameSize)
    }

    func invalidate() {
        isInvalidated = true
        saveTask?.cancel()
        saveTask = nil
    }

    func updateFocus(_ next: AvatarFocusPoint) {
        guard canEdit else { return }
        focus = next
    }

    func pan(from start: AvatarFocusPoint, delta: CGSize, in frameSize: CGSize) {
        guard canEdit else { return }
        let next = geometry(for: frameSize).focusByPanning(from: start, delta: delta)
        focus = next
    }

    func nudge(_ direction: AvatarNudgeDirection, in frameSize: CGSize) {
        guard canEdit else { return }
        let next = geometry(for: frameSize).focusByNudging(from: focus, direction: direction)
        focus = next
    }

    func resetToCenter() {
        guard canEdit else { return }
        focus = .center
    }

    func cancel() {
        guard canCancel else { return }
        emitCompletion(isUncertain ? .uncertain : .cancelled)
    }

    func startSave() {
        _ = enqueueSaveTask()
    }

    func save() async {
        await enqueueSaveTask()?.value
    }

    func startRetryReconcile() {
        _ = enqueueRetryReconcileTask()
    }

    func retryReconcile() async {
        await enqueueRetryReconcileTask()?.value
    }

    private func enqueueSaveTask() -> Task<Void, Never>? {
        guard canSave else { return nil }
        let submitted = beginSavingSubmission()
        let task = Task<Void, Never> { [weak self] in
            guard let self else { return }
            await self.performSave(submitted: submitted)
        }
        saveTask = task
        return task
    }

    private func enqueueRetryReconcileTask() -> Task<Void, Never>? {
        guard canRetryReconcile, let submitted = lastSubmittedFocus else { return nil }
        saveState = .saving
        let task = Task<Void, Never> { [weak self] in
            guard let self else { return }
            await self.performRetryReconcile(submitted: submitted)
        }
        saveTask = task
        return task
    }

    private func beginSavingSubmission() -> AvatarFocusPoint {
        let submitted = focus.roundedTo3Decimals()
        lastSubmittedFocus = submitted
        saveState = .saving
        return submitted
    }

    private func performSave(submitted: AvatarFocusPoint) async {
        defer { saveTask = nil }
        let result = await profileService.updateAvatarFocus(assetId: assetId, focus: submitted)
        guard !isInvalidated, !Task.isCancelled else { return }

        switch result {
        case let .success(updated):
            guard updated.username == baselineProfile.username else {
                invalidate()
                return
            }
            saveState = .saved(updated)
            emitCompletion(.saved(updated))
        case .failure(.avatarChanged):
            switch await fetchProfileForCurrentSession() {
            case .staleSession:
                return
            case .failed:
                saveState = .changed
                emitCompletion(.changed(reloadedProfile: nil))
            case let .matched(reloaded):
                if !reloaded.hasAvatar {
                    saveState = .changed
                    emitCompletion(.removedElsewhere(reloadedProfile: reloaded))
                } else if reloaded.trimmedAvatarSourceUrl == nil {
                    saveState = .sourceMissing
                    emitCompletion(.sourceMissing(reloadedProfile: reloaded, missingSourceUrl: sourceUrl))
                } else {
                    saveState = .changed
                    emitCompletion(.changed(reloadedProfile: reloaded))
                }
            }
        case .failure(.sourceMissing):
            switch await fetchProfileForCurrentSession() {
            case .staleSession:
                return
            case .failed:
                saveState = .sourceMissing
                emitCompletion(.sourceMissing(reloadedProfile: nil, missingSourceUrl: sourceUrl))
            case let .matched(reloaded):
                saveState = .sourceMissing
                emitCompletion(.sourceMissing(reloadedProfile: reloaded, missingSourceUrl: sourceUrl))
            }
        case .failure(.rejected):
            saveState = .retryableError
        case .failure(.ambiguous):
            await reconcileAfterAmbiguousSave(submitted: submitted)
        }
    }

    private func performRetryReconcile(submitted: AvatarFocusPoint) async {
        defer { saveTask = nil }
        await reconcileAfterAmbiguousSave(submitted: submitted)
    }

    private enum ProfileFetchOutcome {
        case matched(AccountProfile)
        case failed
        case staleSession
    }

    private func fetchProfileForCurrentSession() async -> ProfileFetchOutcome {
        guard !isInvalidated, !Task.isCancelled else { return .staleSession }
        do {
            let fresh = try await profileService.fetchProfile()
            guard !isInvalidated, !Task.isCancelled else { return .staleSession }
            guard fresh.username == baselineProfile.username else {
                invalidate()
                return .staleSession
            }
            return .matched(fresh)
        } catch {
            guard !isInvalidated, !Task.isCancelled else { return .staleSession }
            return .failed
        }
    }

    private func reconcileAfterAmbiguousSave(submitted: AvatarFocusPoint) async {
        let fresh: AccountProfile
        switch await fetchProfileForCurrentSession() {
        case .staleSession:
            return
        case .failed:
            saveState = .uncertain
            return
        case let .matched(profile):
            fresh = profile
        }

        if fresh.trimmedAvatarSourceUrl != sourceUrl {
            if !fresh.hasAvatar {
                saveState = .changed
                emitCompletion(.removedElsewhere(reloadedProfile: fresh))
            } else if fresh.trimmedAvatarSourceUrl == nil {
                saveState = .sourceMissing
                emitCompletion(.sourceMissing(reloadedProfile: fresh, missingSourceUrl: sourceUrl))
            } else {
                saveState = .changed
                emitCompletion(.changedElsewhere(reloadedProfile: fresh))
            }
            return
        }

        let freshFocus = fresh.effectiveAvatarFocus
        if freshFocus.matches(submitted) {
            saveState = .saved(fresh)
            emitCompletion(.saved(fresh))
        } else if freshFocus.matches(initialFocus) {
            saveState = .retryableError
        } else {
            saveState = .changed
            emitCompletion(.changedElsewhere(reloadedProfile: fresh))
        }
    }

    private func emitCompletion(_ outcome: AvatarEditorOutcome) {
        guard !isInvalidated, !didComplete else { return }
        didComplete = true
        onComplete(outcome)
    }
}
