import test from 'node:test';
import assert from 'node:assert/strict';
import {readFileSync} from 'node:fs';
import {attachmentBatch, supportDisposition, validHold, exportDisposition, auditTier, minimalRemovalEvent} from './retention.mjs';

const day = 86_400_000;
const received = Date.parse('2026-12-01T00:00:00Z');
const open = {kind: 'MESSAGE', received};
const hold = {basis: 'case-basis-A', scope: 'item-A', owner: 'custodian-A', reviewAt: '2027-01-02T00:00:00Z'};

test('support can accept text alone or three scanned, matching files of exactly 10 MiB', () => {
  const batch = ['application/pdf', 'image/jpeg', 'image/png'].map(detectedType =>
    ({detectedType, matchesDeclaredType: true, bytes: 10_485_760, scan: 'SAFE'}));
  assert.equal(attachmentBatch([]), 'ADMISSIBLE');
  assert.equal(attachmentBatch(batch), 'ADMISSIBLE');
  assert.equal(attachmentBatch([...batch, batch[0]]), 'REJECTED');
  for (const delta of [{bytes: 10_485_761}, {matchesDeclaredType: false}, {detectedType: 'text/plain'}, {scan: 'UNSAFE'}])
    assert.equal(attachmentBatch([{...batch[0], ...delta}]), 'REJECTED');
  assert.equal(attachmentBatch([{...batch[1], scan: 'PENDING'}]), 'PENDING_SCAN');
});

test('unattached upload expires at 24 hours; CSV has an independent ready-time clock', () => {
  const orphan = {kind: 'ORPHAN', uploaded: received};
  const ready = received + day / 2;
  assert.equal(supportDisposition(orphan, received + day - 1), 'RETAIN');
  assert.equal(supportDisposition(orphan, received + day), 'REVOKE_AND_ERASE');
  assert.equal(exportDisposition(ready, ready + day - 1, false), 'WITHIN_DOWNLOAD_WINDOW');
  assert.equal(exportDisposition(ready, ready + day, false), 'BLOCK_DOWNLOAD_AND_DISCARD');
  assert.equal(exportDisposition(ready, ready + 1, true), 'BLOCK_DOWNLOAD_AND_DISCARD');
});

for (const kind of ['MESSAGE', 'ATTACHMENT']) {
  test(kind + ': each item ages while open; closing late never revives expired content', () => {
    const item = {kind, received};
    const next = {...item, received: received + 5 * day};
    const due = received + 90 * day;
    assert.equal(supportDisposition(item, due - 1), 'RETAIN');
    assert.equal(supportDisposition(item, due), 'REVOKE_AND_ERASE');
    assert.equal(supportDisposition(next, due), 'RETAIN');
    assert.equal(supportDisposition({...item, closed: due + day}, due + day), 'REVOKE_AND_ERASE');
    const early = {...item, closed: received + day};
    assert.equal(supportDisposition(early, due + day - 1), 'RETAIN');
    assert.equal(supportDisposition(early, due + day), 'REVOKE_AND_ERASE');
  });
}

test('prohibited text or a previously scanned attachment is withdrawn; the event contains no payload', () => {
  for (const kind of ['MESSAGE', 'ATTACHMENT'])
    assert.equal(supportDisposition({kind, received, prohibited: true}, received), 'REVOKE_AND_ERASE');
  const event = {id: 'item-A', at: received, action: 'REVOKED', reasonClass: 'PROHIBITED'};
  assert.deepEqual(minimalRemovalEvent({...event, text: 'synthetic-description', fileName: 'fixture.png',
    ownerEmail: 'fixture@example.invalid', url: '/private/fixture', bytes: [1, 2, 3]}), event);
});

test('self-deletion blocks content immediately; a held item remains sealed across its review date', () => {
  const deleted = {...open, ownerDeleted: true};
  assert.equal(supportDisposition(deleted, received), 'REVOKE_AND_ERASE');
  assert.equal(supportDisposition({...deleted, hold}, received + 100 * day), 'SEALED_FOR_DISPUTE');
  assert.equal(supportDisposition({...open, prohibited: true, hold}, received), 'SEALED_FOR_DISPUTE');
  assert.equal(supportDisposition({...open, deleted: true, hold}, received), 'DELETED');
  for (const field of Object.keys(hold)) assert.equal(validHold({...hold, [field]: null}), false);
});

test('release applies the original deadline or account deletion, with no new 90-day term', () => {
  const due = received + 90 * day;
  assert.equal(supportDisposition({...open, hold}, due), 'SEALED_FOR_DISPUTE');
  assert.equal(supportDisposition({...open, hold: null}, due), 'REVOKE_AND_ERASE');
  assert.equal(supportDisposition({...open, hold: null}, due - 1), 'RETAIN');
  assert.equal(supportDisposition({...open, ownerDeleted: true, hold: null}, due - 1), 'REVOKE_AND_ERASE');
});

test('moving audit from the default eight hot quarters never erases the event; accounting has its own schedule', () => {
  assert.equal(auditTier(7), 'HOT');
  assert.equal(auditTier(8), 'PERMANENT_ARCHIVE');
  assert.equal(auditTier(80), 'PERMANENT_ARCHIVE');
  for (const kind of ['AUDIT', 'ACCOUNTING']) assert.throws(() => supportDisposition({kind, received}, received + 365 * day));
});

const root = new URL('../../../', import.meta.url);
const json = path => JSON.parse(readFileSync(new URL(path, root), 'utf8'));
test('no production intake publication; synthetic receipts live only in test resources', () => {
  assert.deepEqual(json('backend/src/main/resources/shared/config/ops-publications.json'), {});
  assert.deepEqual(Object.keys(json('backend/src/test/resources/ops-policy/fixture-publications.json')).sort(),
    ['ANDROID', 'IOS', 'WEB']);
});

for (const lang of ['vi', 'en']) {
  test(lang + ': review copy points to the published technical and privacy contacts', () => {
    const draft = readFileSync(new URL('docs/legal/operations-draft/notice.' + lang + '.md', root), 'utf8');
    for (const [document, phone] of [['terms', '0974187313'], ['privacy', '0968964334']]) {
      const published = JSON.stringify(json('contracts/mobile/legal/' + document + '.' + lang + '.json'));
      for (const contact of ['hsaeducation.jsc@gmail.com', phone]) {
        assert.ok(published.includes(contact), document + ' contact');
        assert.ok(draft.includes(contact), 'draft contact');
      }
    }
  });
}
