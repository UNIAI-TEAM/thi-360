import assert from 'node:assert/strict';
import { test } from 'node:test';
import { flags, select } from './ios-test-scope.mjs';

const example=variant=>'contracts/mobile/api/attempts-result-200-'+variant+'.json';
const before={attemptId:'attempt',examId:'exam',score:0};
const after={...before,officialRevisionId:'192519dc-fd77-463f-a06c-598c5778d62a'};
const pair=(a,b)=>[JSON.stringify(a),JSON.stringify(b)];

test('adds the result fixture consumers without replacing the scopes of other changed files',()=>{
  const five=['compensated','scored','system-fault','vact','zero-score'].map(example);
  for (const file of five) {
    const both=select([file,'apps/ios/Thi360/Resources/Support.xcstrings'],()=>pair(before,after));
    for(const required of ['ContractFixturesTests','ResultFormatTests','ResultSnapshotTests','ResultRepositoryTests','ReviewViewTests','HistoryNavigationTests','SupportChannelTests']) assert.ok(both.unit.includes(required),required);
    assert.ok(both.ui.includes('ResultBackGestureUITests') && both.ui.includes('TabBackStackUITests'));
    assert.ok(!both.unit.includes('PrepareFlowTests'));
    assert.ok(!flags(both,'ui').some(f=>f.includes('SupportFlowUITests')));
  }
});
test('unknown variants, changed scores, invalid revisions and replaced revisions retain the broad fallback',()=>{
  for (const [file,old,newer] of [
    [example('new-variant'),before,after],
    [example('scored'),before,{...after,score:1}],
    [example('scored'),before,{...after,officialRevisionId:'invalid'}],
    [example('scored'),{...before,officialRevisionId:null},after],
  ]) assert.deepEqual(select([file],()=>pair(old,newer)),{fallback:file});
});
