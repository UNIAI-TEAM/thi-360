import { readFileSync } from 'node:fs';
import assert from 'node:assert/strict';
import test from 'node:test';

const matrix = JSON.parse(readFileSync(new URL('verified-channel.json', import.meta.url)));
const verified = {
  web: 'WEB',
  'web-labelled-ios': 'WEB',
  android: 'ANDROID',
  ios: 'IOS',
  'mobile-labelled-web': 'UNKNOWN',
  'mobile-missing-platform': 'UNKNOWN',
  'missing-channel': 'UNKNOWN',
};
const approvals = {closed: [], web: ['WEB'], android: ['ANDROID'], ios: ['IOS'], native: ['ANDROID', 'IOS'], all: ['WEB', 'ANDROID', 'IOS']};

test('channel resolution follows server login session and mobile platform header', () => {
  assert.deepEqual(Object.fromEntries(matrix.sessions.map(s => [s.id, s.verifiedIntakeChannel])), verified);
  assert.equal(matrix.sessions.find(s => s.id === 'web-labelled-ios').loginChannel, 'WEB');
  assert.equal(matrix.sessions.find(s => s.id === 'web-labelled-ios').declaredPlatform, 'IOS');
  assert.equal(matrix.sessions.find(s => s.id === 'mobile-labelled-web').loginChannel, 'MOBILE');
  assert.equal(matrix.sessions.find(s => s.id === 'mobile-missing-platform').declaredPlatform, null);
  assert.equal(matrix.sessions.find(s => s.id === 'missing-channel').loginChannel, null);
  assert.deepEqual(Object.fromEntries(matrix.policies.map(p => [p.id, p.approved])), approvals);
  assert.deepEqual(matrix.expected.map(row => row.policy).sort(), Object.keys(approvals).sort());
});
for (const [id, channels] of Object.entries(approvals)) {
  test(id + ': both intake checks use only the resolved session channel', () => {
    const output = matrix.expected.find(row => row.policy === id);
    const allowed = Object.keys(verified).filter(session => channels.includes(verified[session])).sort();
    for (const field of ['acceptText', 'acceptBytes']) assert.deepEqual([...output[field]].sort(), allowed, field);
  });
}
