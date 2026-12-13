import { execFileSync, spawnSync } from 'node:child_process';
import { readFileSync } from 'node:fs';
import { dirname, resolve } from 'node:path';
import { fileURLToPath, pathToFileURL } from 'node:url';
import { isDeepStrictEqual as equal } from 'node:util';

// Generic simulator jobs use their local fixtures. SupportFlowUITests (including
// receipt, picker and VoiceOver) are exercised separately against a real backend.
const liveUI = ['SmokeAgainstBackendUITests', 'PortalSmokeUITests', 'DemoHostReachabilityUITests', 'SupportFlowUITests'];
const groups = {
  support: ['SupportChannelTests SupportReceiptTests ContractFixturesTests StringCatalogParityTests', 'SupportEvidenceSamplesTests AccountLogoutAlertUITests AccountIsolationSmokeTest'],
  network: ['SupportChannelTests SupportReceiptTests TokenRefreshTests RetryAfterTests ContractFixturesTests IdempotentOperationTests AttemptAPIHTTPTests AttemptTokenRefreshTests PortalAuthCallTests', 'LoginFlowUITests AccountIsolationSmokeTest'],
  logger: ['LogRedactionTests RecoveryLogRedactionTests AttemptLogRedactionTests PaymentLogRedactionTests ResultLogRedactionTests ProfileLogRedactionTests', 'AccountIsolationSmokeTest'],
  storage: ['AccountScopedStoreTests TokenStoreTests TokenStoreUpgradeTests LogoutTests SessionCleanupTests LogoutWipesAccountDataTests FirstRunCleanupTests SupportReceiptTests', 'AccountIsolationSmokeTest AccountLogoutAlertUITests'],
  account: ['AccountViewTests AccountEntryTests AccountLayoutTests AccountTwoPaneTests', 'TabBackStackUITests AccountLogoutAlertUITests'],
  routes: ['RouteTableTests RouteOpenersTests AppRouterSwitchTabTests RouteStateStoreTests ResultNavigationTests HistoryNavigationTests PrivacyShieldPortalRoutesTests', 'TabBackStackUITests PrivacyShieldPortalRoutesUITests PortalStateRestorationUITests'],
  history: ['HistoryViewTests HistoryNavigationTests HistoryRowViewTests', 'TabBackStackUITests'],
  order: ['OrderDetailViewTests OrdersSplitLayoutTests RouteOpenersTests', 'TabBackStackUITests'],
  result: ['GradingPollerTests ResultPreliminaryTests ReviewPreliminaryTests AppealSheetTests ResultAppealTests ReviewMapperTests ReviewViewTests ResultRepositoryTests ResultScreenStatesTests ResultViewTests ResultNavigationTests ResultSnapshotTests StringCatalogParityTests ContractFixturesTests SaveResultTests PlayerRouteTests', 'ResultBackGestureUITests'],
  // These suites decode indexed getResult examples, including when displaying a review.
  resultExamples: ['ContractFixturesTests ResultBreakdownTests ResultDynamicTypeTests ResultFormatTests ResultLogRedactionTests ResultSnapshotTests ReviewPartsTests ReviewScreenStatesTests ReviewSnapshotTests ReviewViewTests', 'TabBackStackUITests'],
  prepare: ['ContractFixturesTests StartCommandTests StartCommandAutoRetryTests StartContextStoreTests PrepareFlowTests PrepareViewTests PrepareViewModelAutoRetryTests AutoRetryChainTests WaitingPollerTests WaitingRetryTests WaitingAutoRetryTests WaitingAutoRetryLifecycleTests WaitingViewTests PlayerWaitingRetryTests', 'PrepareUITests PrepareAccessibilityUITests'],
  notifications: ['NotificationBellTests StringCatalogParityTests ContractFixturesTests', 'TabBackStackUITests'],
  myexams: ['BundleGroupTests CardButtonsTests CardNotesTests CheckingCardTests ExamCardViewTests MoreExamsLinkTests MyExamsAccessibilityTests MyExamsAuthTests MyExamsLayoutTests MyExamsNavigationTests MyExamsReloadTests MyExamsSnapshotTests MyExamsStatesTests MyExamsViewTests MyExamsWideLayoutTests NotificationBellTests StringCatalogParityTests', 'MyExamsUITests'],
  questionReview: ['ReviewEssaySetTests ReviewMapperTests ReviewViewTests ReviewPreliminaryTests', 'ResultBackGestureUITests'],
};
const rules = [
  [/^Thi360\/Features\/Support\/\w+\.swift$|^Thi360\/Resources\/Support\.xcstrings$|^Thi360(?:UI)?Tests\/Support\/\w+\.swift$/, 'support'],
  [/^Thi360\/Core\/Network\/(?:MobileAPIClient|NetworkMiddlewares)\.swift$/, 'network support'],
  [/^Thi360\/Core\/Network\/AppLogger\.swift$/, 'logger'],
  [/^Thi360\/Core\/(?:Session\/SessionStore|Storage\/(?:AccountScopedStore|TokenStore))\.swift$|^Thi360Tests\/Base\/AccountScopedStoreTests\.swift$|^Thi360UITests\/Smoke\/(?:AccountIsolationSmokeTest|SmokeAgainstBackendUITests)\.swift$/, 'storage network'],
  [/^Thi360\/Features\/Account\/AccountView\.swift$/, 'account'],
  [/^Thi360\/Features\/History\/UI\/HistoryScreen\.swift$/, 'history'],
  [/^Thi360\/Features\/Orders\/UI\/OrderDetailView\.swift$/, 'order'],
  [/^Thi360\/Features\/Result\/(?:[\w-]+\/)*\w+\.swift$|^Thi360\/Resources\/Result\.xcstrings$|^Thi360Tests\/Result\/\w+\.swift$|^Thi360Tests\/(?:AttemptEngine\/SaveResultTests|Player\/PlayerRouteTests)\.swift$/, 'result'],
  [/^Thi360\/Features\/Notifications\/(?:[\w-]+\/)*\w+\.swift$|^Thi360\/Resources\/Notifications\.xcstrings$|^Thi360Tests\/Notifications\/\w+\.swift$/, 'notifications'],
  [/^Thi360\/Features\/MyExams\/(?:[\w-]+\/)*\w+\.swift$|^Thi360\/Resources\/MyExams\.xcstrings$|^Thi360Tests\/MyExams\/\w+\.swift$/, 'myexams'],
  [/^Thi360\/Features\/Question\/(?:Logic\/ItemReviewMapper|Model\/QuestionModels|View\/EssayQuestionView)\.swift$|^Thi360Tests\/Question\/ReviewEssaySetTests\.swift$/, 'questionReview'],
  [/^Thi360\/Features\/Prepare\/(?:PrepareAPI|PrepareDomain|PrepareSectionsView|PrepareViewModel|StartCommand|StartContextStore|Waiting\/WaitingRetry)\.swift$|^Thi360\/Resources\/Prepare\.xcstrings$|^Thi360Tests\/Prepare\/(?:AutoRetryTestSupport|PrepareViewTests|WaitingPollerTests)\.swift$/, 'prepare'],
  [/^Thi360\/Shell\/Routes\/(?:AppRoute|AppRouteView|AppRouter\+Open|MyExamsRoutes|NotificationsRoutes|OrderRoutes|ResultRoutes|SupportRoutes)\.swift$|^Thi360UITests\/Base\/(?:PrivacyShieldPortalRoutesUITests|TabBackStackUITests)\.swift$/, 'routes'],
  [/^Thi360Tests\/Session\/ContractFixturesTests\.swift$/, 'support prepare network result'],
];
const fixture = /^(?:support-[\w-]+|evidence-[\w-]+|attempts-start-409-preparation-stale|entitlements-prepare-[\w-]+|storefront-products-detail-[\w-]+)\.json$/;
const schemas = new Set('PagePublicMessage VisibleFile MessageReceipt SourceRef SupportIntakeState CreateTicket PageTicketReceipt AttemptPrepareResponse AddMessage AttemptResultResponse SupportUploadStatus TicketReceipt StartAttemptRequest TicketView PublicMessage PageTicketView ProductDetail OmittedGroupView OmittedEssayGroup'.split(' '));
const changedKeys = (a,b) => [...new Set([...Object.keys(a), ...Object.keys(b)])].filter(k => !equal(a[k], b[k]));
const revisionExample = /^api\/attempts-result-200-(?:compensated|scored|system-fault|vact|zero-score)\.json$/;
function addsOfficialRevision(pair) {
  const [before,after]=pair.map(JSON.parse);
  return [before,after].every(v=>v && typeof v==='object' && !Array.isArray(v) && typeof v.attemptId==='string' && typeof v.examId==='string') &&
    !Object.hasOwn(before,'officialRevisionId') && equal(changedKeys(before,after),['officialRevisionId']) &&
    typeof after.officialRevisionId==='string' && /^[\da-f]{8}(?:-[\da-f]{4}){3}-[\da-f]{12}$/i.test(after.officialRevisionId);
}
function openAPI(a,b) {
  const changed=changedKeys(a,b);
  if (changed.some(k=>!['paths','components'].includes(k))) return false;
  if (changedKeys(a.paths,b.paths).some(k=>!k.startsWith('/api/v1/me/support/'))) return false;
  if (changedKeys(a.components,b.components).some(k=>k!=='schemas')) return false;
  return changedKeys(a.components.schemas,b.components.schemas).every(k=>schemas.has(k));
}
const runnerFiles = new Set(['.github/workflows/ios.yml','.github/scripts/ios-test-scope.mjs']);
export function select(paths, readPair) {
  const selected=new Set(), changedTests={unit:new Set(),ui:new Set()};
  const add=names=>names.split(' ').forEach(n=>selected.add(n));
  for (const file of paths) {
    if (runnerFiles.has(file)) continue;
    if (file==='apps/ios/project.yml') {
      // Only the UI-test resource inclusion is covered; resigning or changing
      // targets, capabilities, settings or dependencies keeps the broad jobs.
      const [a,b]=readPair(file);
      const block=/^      # Copy the fixture directory verbatim\. Xcode rewrites individually bundled PNGs\.\n      - path: \.\.\/\.\.\/contracts\/mobile\/evidence\n        type: folder\n        buildPhase: resources\n/m;
      if (b.replace(block,'')!==a || !block.test(b)) return {fallback:file};
      add('support'); continue;
    }
    if (file.startsWith('apps/ios/')) {
      const relative=file.slice('apps/ios/'.length), rule=rules.find(([r])=>r.test(relative));
      if (!rule) return {fallback:file};
      add(rule[1]);
      const test=relative.match(/^Thi360(UI)?Tests\/.*\.swift$/);
      if (test) {
        const [,source]=readPair(file);
        for (const [,name] of source.matchAll(/\bclass\s+(\w+)\s*:\s*XCTestCase\b/g))
          if (!test[1] || !liveUI.includes(name)) changedTests[test[1]?'ui':'unit'].add(name);
      }
    } else if (file.startsWith('contracts/mobile/')) {
      const rel=file.slice('contracts/mobile/'.length);
      if (rel==='openapi-mobile.json') {
        if (!openAPI(...readPair(file).map(JSON.parse))) return {fallback:file};
        add('support prepare result network');
      } else if (rel==='api/index.json') {
        const [a,b]=readPair(file).map(JSON.parse);
        const other=items=>items.filter(x=>!x.file.startsWith('api/') || !fixture.test(x.file.slice(4)));
        if (!equal(other(a),other(b))) return {fallback:file};
        add('support prepare');
      } else if (/^evidence\/(?:\.gitattributes|sample\.(?:jpeg|pdf|png))$/.test(rel)) add('support');
      else if (revisionExample.test(rel) && addsOfficialRevision(readPair(file))) add('result resultExamples history');
      else if (rel.startsWith('api/') && fixture.test(rel.slice(4))) add(rel.startsWith('api/attempts-') || rel.startsWith('api/entitlements-') || rel.startsWith('api/storefront-products-detail-')?'prepare':'support');
      else return {fallback:file};
    }
  }
  if (!selected.size) return {fallback:'no mapped native change'};
  return Object.fromEntries(['unit','ui'].map((k,i)=>[k,[...new Set([...changedTests[k],...[...selected].flatMap(n=>groups[n][i].split(' '))])].sort()]));
}
export function flags(scope,kind) {
  if (!['unit','ui'].includes(kind)) throw Error('Expected unit or ui');
  const target=kind==='unit'?'Thi360Tests':'Thi360UITests';
  // These four suites require live services. A generic simulator pass cannot attest their results.
  return scope.fallback ? ['-only-testing:'+target,...(kind==='ui'?liveUI.map(n=>'-skip-testing:'+target+'/'+n):[])] :
    scope[kind].map(n=>'-only-testing:'+target+'/'+n);
}
export function fromGit(repo,base,head,isPR) {
  if (![base,head].every(x=>/^[a-f0-9]{40}$/.test(x) && !/^0+$/.test(x))) return {fallback:'no comparison revision'};
  const git=(...args)=>execFileSync('git',['-C',repo,...args],{encoding:'utf8',maxBuffer:32*1024*1024,stdio:['ignore','pipe','pipe']});
  const start=isPR?git('merge-base',base,head).trim():base;
  const paths=git('diff','--no-renames','--name-only','-z',start,head,'--','apps/ios','contracts/mobile','.github/workflows/ios.yml','.github/scripts/ios-test-scope.mjs').split('\0').filter(Boolean);
  const content=(rev,p)=>git('ls-tree',rev,'--',p).trim()?git('show',rev+':'+p):'';
  try {
    return select(paths,p=>[content(start,p),content(head,p)]);
  } catch(e) {
    // Deleted/restructured consolidated inputs cannot be mapped safely.
    if (e instanceof SyntaxError || e instanceof TypeError) return {fallback:'unrecognised fixture or schema layout'};
    throw e;
  }
}
if (process.argv[1] && import.meta.url===pathToFileURL(resolve(process.argv[1])).href) {
  const [kind,exe,...args]=process.argv.slice(2);
  if (exe!=='xcodebuild') throw Error('Expected xcodebuild');
  const event=JSON.parse(readFileSync(process.env.GITHUB_EVENT_PATH,'utf8')), pr=event.pull_request;
  const repo=resolve(dirname(fileURLToPath(import.meta.url)),'../..');
  const scope=fromGit(repo,pr?pr.base.sha:event.before,pr?pr.head.sha:event.after,Boolean(pr));
  const filters=flags(scope,kind);
  console.log(scope.fallback?'Default native coverage: '+scope.fallback:'Affected XCTest classes: '+scope[kind].join(', '));
  const r=spawnSync(exe,[...args,...filters],{stdio:'inherit'});
  if(r.error)throw r.error;
  process.exit(r.status??1);
}
