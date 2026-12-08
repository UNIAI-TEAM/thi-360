import { readFileSync } from 'node:fs';
import assert from 'node:assert/strict';
import test from 'node:test';

const matrix = JSON.parse(readFileSync(new URL('verified-channel.json', import.meta.url)));
const verified = {
  web: 'WEB', android: 'ANDROID', ios: 'IOS', 'android-labelled-web': 'ANDROID',
  'ios-labelled-android': 'IOS', 'android-labelled-ios': 'ANDROID',
  'legacy-mobile': 'UNKNOWN', 'legacy-web': 'UNKNOWN', 'missing-channel': 'UNKNOWN',
};
const approvals = {closed: [], web: ['WEB'], android: ['ANDROID'], ios: ['IOS'], native: ['ANDROID', 'IOS'], all: ['WEB', 'ANDROID', 'IOS']};

test('session evidence is separate from login defaults and client diagnostics', () => {
  assert.deepEqual(Object.fromEntries(matrix.sessions.map(s => [s.id, s.verifiedIntakeChannel])), verified);
  assert.deepEqual(matrix.sessions.filter(s => s.id.startsWith('legacy')).map(s => s.loginChannel), ['MOBILE','WEB']);
  assert.equal(matrix.sessions.find(s => s.id === 'missing-channel').loginChannel, null);
  for (const s of matrix.sessions.filter(s => s.id.includes('-labelled-'))) {
    assert.notEqual(s.declaredPlatform, s.verifiedIntakeChannel);
  }
  assert.deepEqual(Object.fromEntries(matrix.policies.map(p => [p.id, p.approved])), approvals);
  assert.deepEqual(matrix.expected.map(row => row.policy).sort(), Object.keys(approvals).sort());
});
for (const [id, channels] of Object.entries(approvals)) {
  test(id + ': both intake checks use only the current verified session channel', () => {
    const output = matrix.expected.find(row => row.policy === id);
    const allowed = Object.keys(verified).filter(session => channels.includes(verified[session])).sort();
    for (const field of ['acceptText', 'acceptBytes']) assert.deepEqual([...output[field]].sort(), allowed, field);
  });
}
