import Foundation

struct ItemSyncRecord: Equatable, Sendable {
    let itemId: ItemID
    let partId: PartID
    var partClosed: Bool
    var localSeq: Int64
    var serverConfirmedSeq: Int64
    var answer: AnswerValue?
    var flagged: Bool
    var serverFlagged: Bool
    var dirtyAnswer: Bool
    var dirtyFlag: Bool
    var rejectedReason: String?
    var rejectedSeq: Int64?
    var unsupported: Bool = false

    var hasUnresolvedAnswer: Bool {
        if partClosed || unsupported || localSeq <= 0 {
            return false
        }
        if rejectedReason != nil,
           !dirtyAnswer,
           rejectedSeq == nil || localSeq <= (rejectedSeq ?? 0)
        {
            return false
        }
        return dirtyAnswer || localSeq > serverConfirmedSeq
    }

    var isDirty: Bool {
        !partClosed && !unsupported && (dirtyFlag || hasUnresolvedAnswer)
    }

    func toLocalAnswer() -> LocalAnswer {
        let sync: AnswerSyncState
        if partClosed || unsupported {
            sync = .locked
        } else if rejectedReason != nil && !dirtyAnswer && (rejectedSeq == nil || localSeq <= (rejectedSeq ?? 0)) {
            sync = .rejected
        } else if isDirty {
            sync = .pending
        } else {
            sync = .saved
        }
        return LocalAnswer(value: answer, seq: localSeq, flagged: flagged, sync: sync)
    }

    func toDraftRecord() -> ItemDraftRecord {
        ItemDraftRecord(
            itemId: itemId,
            partId: partId,
            seq: localSeq,
            answer: answer,
            flagged: flagged,
            dirtyAnswer: dirtyAnswer,
            dirtyFlag: dirtyFlag
        )
    }
}

struct DraftReconcileResult: Equatable, Sendable {
    let records: [ItemID: ItemSyncRecord]
    let orderedItemIds: [ItemID]
    let draftsToDelete: [ItemID]
    let draftsToPersist: [ItemDraftRecord]
}

enum DraftReconciler {
    static func reconcile(
        attempt: Components.Schemas.AttemptStateResponse,
        decodedServerAnswers: [ItemID: AnswerValue],
        existing: [ItemID: ItemSyncRecord],
        diskDrafts: [ItemID: ItemDraftRecord]
    ) -> DraftReconcileResult {
        let attemptUnknown = attempt.state == .UNKNOWN_DEFAULT
        let attemptClosed = PartSelection.isClosedAttemptState(attempt.state) || attempt.state == .STARTING
        var records: [ItemID: ItemSyncRecord] = [:]
        var orderedIds: [ItemID] = []
        var draftsToDelete: [ItemID] = []
        var draftsToPersist: [ItemDraftRecord] = []

        for part in PartSelection.sortedParts(from: attempt) {
            let partId = part.partId ?? ""
            let partUnknown = !attemptClosed && !attemptUnknown && part.state == .UNKNOWN_DEFAULT
            let preserveDraftsReadOnly = attemptUnknown || partUnknown
            let partClosed = attemptClosed || preserveDraftsReadOnly || part.state != .OPEN

            for item in part.items ?? [] {
                guard let itemId = item.itemId,
                      !itemId.isEmpty,
                      item.questionType != .QUESTION_SET
                else {
                    continue
                }

                orderedIds.append(itemId)
                let serverSeq = item.answerSeq ?? 0
                let serverFlagged = item.flagged ?? false
                let serverAnswer = decodedServerAnswers[itemId]
                let prior = existing[itemId]
                let draft = diskDrafts[itemId]
                let itemUnsupported = item.questionType == .UNKNOWN_DEFAULT
                    || serverAnswer?.isUnsupported == true

                if preserveDraftsReadOnly {
                    let confirmedSeq = max(prior?.serverConfirmedSeq ?? 0, serverSeq)
                    let preservedSeq = max(serverSeq, max(prior?.localSeq ?? 0, draft?.seq ?? 0))
                    let preservedAnswer: AnswerValue?
                    if let draft, draft.seq >= max(serverSeq, prior?.localSeq ?? 0), draft.answer != nil {
                        preservedAnswer = draft.answer
                    } else if let prior, prior.localSeq >= serverSeq, prior.answer != nil {
                        preservedAnswer = prior.answer
                    } else {
                        preservedAnswer = serverAnswer
                    }
                    let preservedFlagged: Bool
                    let preservedDirtyFlag: Bool
                    if prior?.dirtyFlag == true {
                        preservedFlagged = prior!.flagged
                        preservedDirtyFlag = preservedFlagged != serverFlagged
                    } else if let draft {
                        let wantsFlagSync = draft.dirtyFlag ?? (draft.flagged != serverFlagged)
                        if wantsFlagSync && draft.flagged != serverFlagged {
                            preservedFlagged = draft.flagged
                            preservedDirtyFlag = true
                        } else {
                            preservedFlagged = serverFlagged
                            preservedDirtyFlag = false
                        }
                    } else {
                        preservedFlagged = serverFlagged
                        preservedDirtyFlag = false
                    }
                    let preservedDirtyAnswer = (prior?.dirtyAnswer == true)
                        || (draft?.dirtyAnswer == true)
                        || preservedSeq > confirmedSeq
                    records[itemId] = ItemSyncRecord(
                        itemId: itemId,
                        partId: partId,
                        partClosed: true,
                        localSeq: preservedSeq,
                        serverConfirmedSeq: confirmedSeq,
                        answer: preservedAnswer,
                        flagged: preservedFlagged,
                        serverFlagged: serverFlagged,
                        dirtyAnswer: preservedDirtyAnswer,
                        dirtyFlag: preservedDirtyFlag,
                        rejectedReason: nil,
                        rejectedSeq: nil,
                        unsupported: itemUnsupported
                    )
                    continue
                }

                if itemUnsupported {
                    records[itemId] = ItemSyncRecord(
                        itemId: itemId,
                        partId: partId,
                        partClosed: partClosed,
                        localSeq: serverSeq,
                        serverConfirmedSeq: max(prior?.serverConfirmedSeq ?? 0, serverSeq),
                        answer: serverAnswer,
                        flagged: serverFlagged,
                        serverFlagged: serverFlagged,
                        dirtyAnswer: false,
                        dirtyFlag: false,
                        rejectedReason: nil,
                        rejectedSeq: nil,
                        unsupported: true
                    )
                    continue
                }

                if partClosed {
                    records[itemId] = ItemSyncRecord(
                        itemId: itemId,
                        partId: partId,
                        partClosed: true,
                        localSeq: serverSeq,
                        serverConfirmedSeq: max(prior?.serverConfirmedSeq ?? 0, serverSeq),
                        answer: serverAnswer,
                        flagged: serverFlagged,
                        serverFlagged: serverFlagged,
                        dirtyAnswer: false,
                        dirtyFlag: false,
                        rejectedReason: nil,
                        rejectedSeq: nil,
                        unsupported: false
                    )
                    if draft != nil || prior?.isDirty == true {
                        draftsToDelete.append(itemId)
                    }
                    continue
                }

                var localSeq = serverSeq
                var answer = serverAnswer
                var dirtyAnswer = false
                var flagged = serverFlagged
                var dirtyFlag = false
                var rejectedReason: String?
                var rejectedSeq: Int64?
                let confirmed = max(prior?.serverConfirmedSeq ?? 0, serverSeq)

                if let prior {
                    let priorSeq = prior.localSeq
                    let draftSeq = draft?.seq ?? 0
                    if let draft, draftSeq > max(confirmed, priorSeq) {
                        localSeq = draft.seq
                        answer = draft.answer
                        dirtyAnswer = true
                    } else if priorSeq > confirmed {
                        localSeq = priorSeq
                        answer = prior.answer
                        rejectedReason = prior.rejectedReason
                        rejectedSeq = prior.rejectedSeq
                        if prior.rejectedReason != nil,
                           !prior.dirtyAnswer,
                           let rSeq = prior.rejectedSeq,
                           priorSeq <= rSeq
                        {
                            dirtyAnswer = false
                        } else {
                            dirtyAnswer = true
                        }
                    } else {
                        localSeq = confirmed
                        answer = serverAnswer
                        dirtyAnswer = false
                    }

                    if prior.dirtyFlag {
                        flagged = prior.flagged
                        dirtyFlag = flagged != serverFlagged
                    } else if let draft {
                        let wantsFlagSync = draft.dirtyFlag ?? (draft.flagged != serverFlagged)
                        if wantsFlagSync && draft.flagged != serverFlagged {
                            flagged = draft.flagged
                            dirtyFlag = true
                        }
                    }
                } else if let draft {
                    if draft.seq > serverSeq {
                        localSeq = draft.seq
                        answer = draft.answer
                        dirtyAnswer = true
                    }
                    let wantsFlagSync = draft.dirtyFlag ?? (draft.flagged != serverFlagged)
                    if wantsFlagSync && draft.flagged != serverFlagged {
                        flagged = draft.flagged
                        dirtyFlag = true
                    }
                }

                let record = ItemSyncRecord(
                    itemId: itemId,
                    partId: partId,
                    partClosed: false,
                    localSeq: localSeq,
                    serverConfirmedSeq: confirmed,
                    answer: answer,
                    flagged: flagged,
                    serverFlagged: serverFlagged,
                    dirtyAnswer: dirtyAnswer,
                    dirtyFlag: dirtyFlag,
                    rejectedReason: rejectedReason,
                    rejectedSeq: rejectedSeq
                )
                records[itemId] = record

                if !record.isDirty && draft != nil {
                    draftsToDelete.append(itemId)
                } else if record.isDirty && draft != nil && record.localSeq <= serverSeq && record.dirtyFlag {
                    draftsToPersist.append(record.toDraftRecord())
                }
            }
        }

        return DraftReconcileResult(
            records: records,
            orderedItemIds: orderedIds,
            draftsToDelete: draftsToDelete,
            draftsToPersist: draftsToPersist
        )
    }
}
