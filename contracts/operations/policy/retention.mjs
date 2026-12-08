// Reference decisions for synthetic examples; storage, permissions and deletion jobs belong to their owning domains.
const day = 86_400_000;
const allowedMedia = new Set(['application/pdf', 'image/png', 'image/jpeg']);

export function attachmentBatch(files) {
  if (files.length > 3 || files.some(f => !Number.isSafeInteger(f.bytes) || f.bytes < 0 ||
      f.bytes > 10 * 1024 ** 2 || !allowedMedia.has(f.detectedType) ||
      !f.matchesDeclaredType || f.scan === 'UNSAFE')) return 'REJECTED';
  if (files.some(f => f.scan !== 'SAFE')) return 'PENDING_SCAN';
  return 'ADMISSIBLE';
}

export function validHold({basis, scope, owner, reviewAt}) {
  return [basis, scope, owner].every(x => typeof x === 'string' && x.trim() !== '') &&
    Number.isFinite(Date.parse(reviewAt));
}

export function supportDisposition(item, now) {
  if (item.deleted) return 'DELETED';
  if (item.hold) {
    if (!validHold(item.hold)) throw new Error('Incomplete dispute hold');
    return 'SEALED_FOR_DISPUTE';
  }
  if (item.ownerDeleted || item.prohibited) return 'REVOKE_AND_ERASE';
  let due;
  if (item.kind === 'ORPHAN') due = item.uploaded + day;
  else if (item.kind === 'MESSAGE' || item.kind === 'ATTACHMENT') {
    const openDue = item.received + 90 * day;
    due = item.closed != null && item.closed < openDue ? item.closed + 90 * day : openDue;
  } else throw new Error('Not support content: ' + item.kind);
  if (!Number.isFinite(due)) throw new Error('Missing retention anchor');
  return now >= due ? 'REVOKE_AND_ERASE' : 'RETAIN';
}

export function exportDisposition(ready, now, scopeLost) {
  return scopeLost || now >= ready + day ? 'BLOCK_DOWNLOAD_AND_DISCARD' : 'WITHIN_DOWNLOAD_WINDOW';
}

export function auditTier(ageInQuarters) {
  return ageInQuarters < 8 ? 'HOT' : 'PERMANENT_ARCHIVE';
}

export function minimalRemovalEvent({id, at, action, reasonClass}) {
  return {id, at, action, reasonClass};
}
