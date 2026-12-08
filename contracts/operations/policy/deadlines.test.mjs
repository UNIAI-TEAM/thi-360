import test from 'node:test';
import assert from 'node:assert/strict';
import {readFileSync} from 'node:fs';
import {deadline, unfulfilledReview, extendMinutes, creditEvidence, creditAt, refundBasis} from './deadlines.mjs';

const fixture = JSON.parse(readFileSync(process.env.OPS_DEADLINES_FIXTURE ||
  new URL('../v1/deadlines.json', import.meta.url), 'utf8'));
const clocks = Object.fromEntries(fixture.clocks.map(c => [c.clock, c]));
const at = (kind, at) => ({kind, at});
test('CONTRACT v1 covers every AC-6 clock and threshold', () => {
  assert.equal(fixture.version, 1);
  assert.deepEqual(Object.keys(clocks).sort(),
    ['grant-after-payment', 'refund-credit', 'refund-email', 'refund-response', 'technical-email']);
  assert.deepEqual(fixture.thresholds.map(t => [t.kind, t.elapsedMinutes, t.started]), [
    ['UNFULFILLED', 4320, 0], ['UNFULFILLED', 4321, 0], ['UNFULFILLED', 4321, 1],
    ['OUTAGE', 2879, undefined], ['OUTAGE', 2880, undefined],
  ]);
});

for (const {clock, start, due, stopsAt, doesNotStopAt} of fixture.clocks) {
  test(clock + ': compute due time independently, stop only on the source event', () => {
    const events = doesNotStopAt.map(kind => at(kind, start));
    const waiting = deadline(clock, start, events, fixture);
    assert.equal(waiting.due, new Date(due).toISOString());
    assert.equal(waiting.calendarId, fixture.calendar.id);
    assert.equal(waiting.stoppedAt, null);
    const stopped = deadline(clock, start, [...events, at(stopsAt, due)], fixture);
    assert.equal(stopped.stoppedAt, due);
    assert.equal(stopped.state, 'STOPPED');
  });
}

test('technical email/hotline clocks count weekday holidays; later app receipt has its own clock', () => {
  const start = clocks['grant-after-payment'].start;
  const later = '2027-01-01T03:00:00Z';
  for (const channel of ['technical-hotline', 'technical-email']) {
    const original = deadline(channel, start, [at('APP_RECEIPT', later)], fixture);
    assert.equal(original.due, '2027-01-05T05:00:00.000Z');
    assert.equal(original.stoppedAt, null);
  }
  const app = deadline('internal-ticket', later, [at('AUTO_REPLY', later)], fixture);
  assert.equal(app.due, '2027-01-05T08:00:00.000Z');
  assert.equal(app.stoppedAt, null);
  assert.equal(deadline('internal-ticket', later, [at('PUBLIC_STAFF_REPLY', later)], fixture).stoppedAt, later);
});

test('an on-time ticket cannot replace an email received after D+7 local midnight', () => {
  const email = clocks['refund-email'];
  const t = deadline(email.clock, email.start, [at('TICKET_CREATED', fixture.email.ticketDate + 'T12:00:00+07:00')], fixture);
  assert.equal(t.state, 'TRACKING');
  const received = fixture.email.receivedDate + 'T00:00:00+07:00';
  const stopped = deadline(email.clock, email.start, [at('EMAIL_RECEIVED', received)], fixture);
  assert.equal(Date.parse(stopped.stoppedAt) <= Date.parse(t.due), fixture.email.timely);
  assert.equal(Date.parse(received) - Date.parse(t.due), 1);
});

test('continuous failure and interruption use elapsed minutes, not office hours', () => {
  for (const t of fixture.thresholds) {
    if (t.kind === 'UNFULFILLED')
      assert.equal(unfulfilledReview(t.elapsedMinutes, t.started, true), t.eligible);
    else assert.equal(extendMinutes(t.elapsedMinutes, true, true), t.extendMinutes);
  }
  assert.equal(unfulfilledReview(4321, 0, false), false);
  assert.equal(extendMinutes(3000, true, true), 3000);
  assert.equal(extendMinutes(3000, false, true), 0);
  assert.equal(extendMinutes(3000, true, false), 0);
});

test('missing start is unknown, including when a stop event is present', () => {
  const {start, due, state} = fixture.unknownClock;
  assert.deepEqual(deadline('grant-after-payment', start, [at('GRANT_CREATED', clocks['grant-after-payment'].due)], fixture), {due, state});
});

test('independent §6a grounds preserve the used principal, deletion order and unused-value cap', () => {
  const charge = {kind: 'EXCESS', gatewayConfirmed: true, started: 1, paidVnd: 10000, excessVnd: 3000};
  assert.deepEqual(refundBasis(charge), {reviewVnd: 3000});
  assert.equal(refundBasis({...charge, gatewayConfirmed: false}), null);
  const deletion = {kind: 'ACCOUNT_DELETED', paidVnd: 10000, deletedAt: '2026-12-10T08:00:00Z', paidAt: '2026-12-10T08:00:01Z'};
  assert.deepEqual(refundBasis(deletion), {proactiveVnd: 10000, grant: false});
  assert.equal(refundBasis({...deletion, paidAt: '2026-12-10T07:59:59Z'}), null);
  const change = {kind: 'UNANNOUNCED_CHANGE', changedAt: clocks['refund-email'].start,
    emailAt: clocks['refund-email'].due, unusedVnd: 4000, paidVnd: 10000};
  assert.deepEqual(refundBasis(change), {reviewVnd: 4000});
  assert.equal(refundBasis({...change, emailAt: '2026-12-18T00:00:00+07:00'}), null);
});

test('missing yearly holiday data leaves business deadlines unknown', () => {
  const {start} = clocks['grant-after-payment'];
  for (const calendar of [null, {...fixture.calendar, holidays: undefined}]) {
    assert.deepEqual(deadline('grant-after-payment', start, [], {...fixture, calendar}), {due: null, state: 'UNKNOWN'});
  }
});

test('the first actual response stops the clock even if evidence arrives out of order', () => {
  const {clock, start, stopsAt, due} = clocks['technical-email'];
  const first = '2026-12-07T02:00:00Z';
  assert.equal(deadline(clock, start, [at(stopsAt, due), at(stopsAt, first)], fixture).stoppedAt, first);
});

test('credit requires a matched final record; late 09 reopens the same reconciliation', () => {
  const {start, due} = clocks['refund-credit'];
  const expected = {transaction: 'txn-A', refund: 'refund-A', amountVnd: 12000, maskedMethod: 'method-A-masked'};
  const record = {...expected, type: 'BANK_FINAL', posted: true, effectiveAt: due,
    verifiedAt: '2026-12-25T02:00:00Z', verifiedBy: 'custodian-A', documentRef: 'record-A'};
  const clock = evidence => deadline('refund-credit', start, evidence, fixture);
  for (const mismatch of [{amountVnd: 10000}, {refund: 'refund-B'}, {transaction: 'txn-B'},
    {maskedMethod: 'method-B-masked'}, {type: 'LEARNER_IMAGE'}, {posted: false}, {documentRef: null}, {verifiedBy: null}])
    assert.equal(creditEvidence({...record, ...mismatch}, expected), null);
  const waiting = clock([at('GATEWAY_SUBMITTED', start), at('00/06', start), at('SUCCEEDED', start)]);
  assert.equal(creditAt(waiting, due).state, fixture.credit.atDeadline);
  const confirmed = creditEvidence(record, expected);
  assert.equal(clock([confirmed]).stoppedAt, record.effectiveAt);
  assert.equal(confirmed.verifiedAt, record.verifiedAt);
  assert.equal(confirmed.verifiedBy, record.verifiedBy);
  const late = creditAt(clock([confirmed]), due, '09');
  assert.equal(late.state, fixture.credit.late09);
  assert.deepEqual(late.actions, ['RECONCILE_EXISTING']);
  assert.equal(late.actions.filter(a => a === 'PAY').length, fixture.credit.additionalPayouts);
});
