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
test('maps Prepare view, string catalog, storefront detail fixture, and removed essay schemas without fallback',()=>{
  const oldSpec={paths:{},components:{schemas:{
    AttemptPrepareResponse:{properties:{omittedGroups:{type:'array'}}},
    ProductDetail:{properties:{omittedEssayGroups:{type:'array'}}},
    OmittedGroupView:{type:'object'},
    OmittedEssayGroup:{type:'object'},
  }}};
  const newSpec={paths:{},components:{schemas:{
    AttemptPrepareResponse:{properties:{}},
    ProductDetail:{properties:{}},
  }}};
  const oldFixture={code:'EXAM-1',omittedEssayGroups:[]};
  const newFixture={code:'EXAM-1'};
  const scope=select([
    'apps/ios/Thi360/Features/Prepare/PrepareSectionsView.swift',
    'apps/ios/Thi360/Resources/Prepare.xcstrings',
    'contracts/mobile/openapi-mobile.json',
    'contracts/mobile/api/storefront-products-detail-200-exam.json',
  ],(file)=>file.endsWith('openapi-mobile.json')?pair(oldSpec,newSpec):file.endsWith('.json')?pair(oldFixture,newFixture):['','']);
  assert.equal(scope.fallback,undefined);
  assert.ok(scope.unit.includes('ContractFixturesTests'));
  assert.ok(scope.unit.includes('PrepareViewTests'));
});
