// Executable examples for FLOW, not a production holiday calendar or a payment writer.
const hour = 3_600_000;
const day = 24 * hour;
const vietnamOffset = 7 * hour;
const localMidnight = t => Math.floor((t + vietnamOffset) / day) * day - vietnamOffset;
const atLocalTime = (midnight, hhmm) => {
  const [h, m] = hhmm.split(':').map(Number);
  return midnight + h * hour + m * 60_000;
};

const rules = {
  'technical-email': ['weekday-hours', 24, 'HUMAN_TECH_REPLY'],
  'technical-hotline': ['weekday-hours', 24, 'HUMAN_TECH_REPLY'],
  'internal-ticket': ['weekday-hours', 24, 'PUBLIC_STAFF_REPLY'],
  'grant-after-payment': ['business-hours', 48, 'GRANT_CREATED'],
  'refund-email': ['calendar-days', 7, 'EMAIL_RECEIVED'],
  'refund-response': ['business-days', 3, 'STAFF_RESPONSE'],
  'refund-credit': ['business-days', 7, 'MATCHED_ORIGINAL_METHOD_CREDIT'],
};

function dueTime(start, [unit, count], calendar) {
  const midnight = localMidnight(start);
  if (unit === 'calendar-days') return midnight + (count + 1) * day - 1;
  let remaining = unit === 'business-days' ? count : count * hour;
  for (let d = midnight; ; d += day) {
    const localDate = new Date(d + vietnamOffset);
    if (!calendar.workdays.includes(localDate.getUTCDay())) continue;
    if (unit !== 'weekday-hours' && calendar.holidays.includes(localDate.toISOString().slice(0, 10))) continue;
    const close = atLocalTime(d, calendar.close);
    if (unit === 'business-days') {
      if (d > midnight && --remaining === 0) return close;
    } else {
      const from = Math.max(start, atLocalTime(d, calendar.open));
      const available = Math.max(0, close - from);
      if (remaining <= available) return from + remaining;
      remaining -= available;
    }
  }
}

export function deadline(clock, start, evidence, fixture) {
  if (!Object.hasOwn(rules, clock)) throw new Error('Unknown clock: ' + clock);
  const {zone, calendar} = fixture;
  if (start == null || zone !== 'Asia/Ho_Chi_Minh' || !calendar?.id ||
      !calendar.workdays?.some(n => Number.isInteger(n) && n >= 0 && n <= 6) ||
      !/^([01]\d|2[0-3]):[0-5]\d$/.test(calendar.open) ||
      !/^([01]\d|2[0-3]):[0-5]\d$/.test(calendar.close) || calendar.open >= calendar.close ||
      (rules[clock][0].startsWith('business-') && !Array.isArray(calendar.holidays)))
    return {due: null, state: 'UNKNOWN'};
  const startTime = Date.parse(start);
  if (!Number.isFinite(startTime)) throw new Error('Invalid start');
  const due = dueTime(startTime, rules[clock], fixture.calendar);
  const [stop] = evidence.filter(e => e.kind === rules[clock][2] && Date.parse(e.at) >= startTime)
    .sort((a, b) => Date.parse(a.at) - Date.parse(b.at));
  return {due: new Date(due).toISOString(), calendarId: fixture.calendar.id,
    state: stop ? 'STOPPED' : 'TRACKING', stoppedAt: stop?.at ?? null};
}

export function unfulfilledReview(elapsedMinutes, started, confirmedContinuousFault) {
  return confirmedContinuousFault && elapsedMinutes > 72 * 60 && started === 0;
}

export function extendMinutes(elapsedMinutes, providerFault, hasActiveExpiry) {
  return providerFault && hasActiveExpiry && elapsedMinutes >= 48 * 60 ? elapsedMinutes : 0;
}

// These are separate grounds in §6a, not instructions to issue money or grant access.
export function refundBasis(claim) {
  switch (claim.kind) {
    case 'EXCESS':
      return claim.gatewayConfirmed ? {reviewVnd: claim.excessVnd} : null;
    case 'ACCOUNT_DELETED':
      return Date.parse(claim.paidAt) > Date.parse(claim.deletedAt)
        ? {proactiveVnd: claim.paidVnd, grant: false} : null;
    case 'UNANNOUNCED_CHANGE': {
      const received = Date.parse(claim.emailAt);
      const change = Date.parse(claim.changedAt);
      return received >= change && received < localMidnight(change) + 8 * day
        ? {reviewVnd: claim.unusedVnd} : null;
    }
    default: return null;
  }
}

// Inputs to this example are supplied by the assigned reconciliation owner, not learner uploads.
export function creditEvidence(source, expected) {
  if (!['BANK_FINAL', 'GATEWAY_FINAL', 'OFFICIAL_RECONCILIATION'].includes(source.type) ||
      !source.posted || !source.documentRef || !source.verifiedBy ||
      !Number.isFinite(Date.parse(source.effectiveAt)) || !Number.isFinite(Date.parse(source.verifiedAt))) return null;
  if (!['transaction', 'refund', 'amountVnd', 'maskedMethod'].every(k =>
    expected[k] != null && expected[k] === source[k])) return null;
  return {kind: 'MATCHED_ORIGINAL_METHOD_CREDIT', at: source.effectiveAt,
    verifiedAt: source.verifiedAt, verifiedBy: source.verifiedBy, documentRef: source.documentRef};
}

export function creditAt(clock, now, bankCode) {
  if (bankCode === '09') return {state: 'REOPEN_RECONCILIATION', actions: ['RECONCILE_EXISTING']};
  if (clock.state === 'TRACKING' && Date.parse(now) >= Date.parse(clock.due))
    return {state: 'DUE_UNCONFIRMED', actions: ['RECONCILE_EXISTING']};
  return {state: clock.state, actions: []};
}
