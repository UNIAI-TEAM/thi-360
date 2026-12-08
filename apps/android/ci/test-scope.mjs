// Scope Android support intake and attempt preparation changes. Leave unclassified
// changes on the existing workflow. No executable arguments come from filenames.
import {execFileSync, spawnSync} from 'node:child_process';
import {appendFileSync, readFileSync, writeFileSync} from 'node:fs';
import {resolve} from 'node:path';
import {fileURLToPath} from 'node:url';
import {isDeepStrictEqual as equal} from 'node:util';

const app = 'apps/android/app/';
const src = app + 'src/';
const java = 'java/vn/unicom/thi360/';
const abi = 'contracts/mobile/openapi-mobile.json';
const workflows = ['.github/workflows/android.yml','apps/android/ci/test-scope.mjs'];
const git = (cwd,...args) => execFileSync('git',args,{cwd,encoding:'utf8',maxBuffer:32*1024*1024});
const full = reason => ({focused:false,reason});
const changedKeys = (a,b) => [...new Set([...Object.keys(a),...Object.keys(b)])].filter(k=>!equal(a[k],b[k]));

function contracts(cwd,base,head,path,areas) {
  const [a,b]=[base,head].map(t=>JSON.parse(git(cwd,'show',t+':'+path)));
  if (path.endsWith('/index.json')) {
    const lists=[a,b].map(rows=>new Set(rows.map(r=>JSON.stringify(r))));
    return [a,b].every((rows,i)=>rows.filter(r=>!lists[1-i].has(JSON.stringify(r))).every(r=>{
      if(r.path.startsWith('/api/v1/me/support/')) {areas.add('support');return true;}
      if(r.operationId==='getResult') {areas.add('result');return true;}
      if(r.operationId==='start' || /prepare/i.test(r.operationId)) {areas.add('prepare');return true;}
      return false;
    }));
  }
  const supportSchemas=/^(SupportIntakeState|SourceRef|SupportUploadStatus|CreateTicket|PageTicketReceipt|VisibleFile|PublicMessage|TicketView|TicketReceipt|MessageReceipt|AddMessage|PagePublicMessage|PageTicketView)$/;
  return changedKeys(a,b).every(k=>{
    if(k==='paths') return changedKeys(a.paths,b.paths).every(p=>{
      if(!p.startsWith('/api/v1/me/support/')) return false;
      areas.add('support');return true;
    });
    if(k!=='components' || changedKeys(a.components,b.components).some(key=>key!=='schemas')) return false;
    return changedKeys(a.components.schemas,b.components.schemas).every(name=>{
      if(supportSchemas.test(name)) areas.add('support');
      else if(name==='AttemptResultResponse') areas.add('result');
      else if(/^(StartAttemptRequest|AttemptPrepareResponse)$/.test(name)) areas.add('prepare');
      else return false;
      return true;
    });
  });
}

function kotlinTests(cwd,head,kind) {
  const dir=src+kind+'/'+java;
  // Read the sources from the same tree as the diff; do not trust untracked files
  // or infer a class name from a filename (some files declare several classes).
  const entries=git(cwd,'ls-tree','-rz',head,'--',dir).split('\0').filter(p=>p.endsWith('.kt'));
  const paths=entries.map(e=>e.split('\t')[1]);
  const batch=execFileSync('git',['cat-file','--batch'],{cwd,input:entries.map(e=>e.split('\t')[0].split(' ')[2]).join('\n')+'\n',maxBuffer:32*1024*1024});
  let pos=0;
  return paths.flatMap(path=>{
    const e=batch.indexOf(10,pos), size=Number(batch.toString('ascii',pos,e).split(' ')[2]);
    const code=batch.toString('utf8',e+1,e+1+size);pos=e+size+2;
    const pkg=/^package ([\w.]+)/m.exec(code)?.[1];
    if(!pkg || !/@Test\b/.test(code)) return [];
    return [...code.matchAll(/^(?:internal )?class (\w+Tests?)\b/gm)].map(m=>({name:m[1],fqn:pkg+'.'+m[1],path,code}));
  });
}

const supportNames = [
  'ContractFixturesTest','ContractFixtureIndexTest','NativeEnrollmentTransportTest','LogoutWipesAccountDataTest','SessionCleanupTest','AccountScopedStoreTest',
  'PortalAuthCallTest','TokenRefreshTest','ShellScreenshotTest','ShellThreeTabsTest','RouteOpenersTest','RouteTableTest','TabBackStackTest','InboundLinkRouterTest',
  'AppRootSavedStateTest','AccountScreenTest','AccountAndLockScreenshotTest','HistoryNavigationTest','HistoryScreenTest','HistoryScreenshotTest','OrderDetailScreenTest',
  'PaymentScreenshotTest','ResultNavigationTest','ResultScreenTest','ResultScreenshotTest','StringKeyParityTest','BrandNameScanTest','HistoryFilterTest','NoPurchaseSurfaceTest'
];
const prepareNames = ['ContractFixturesTest','ContractFixtureIndexTest','PlayerWaitingRetryTest','AttemptApiHttpTest','ResultNavigationTest','ResultScreenTest'];

export function plan(cwd,base,head) {
  if(!base || /^0+$/.test(base)) return full('No usable comparison base');
  // GitHub PR checks run the merge result; compare its actual contents to the PR base.
  if(!/^[a-f0-9]{40}$/.test(base) || !/^[a-f0-9]{40}$/.test(head)) throw Error('Expected resolved Git objects');
  const paths=git(cwd,'diff','--no-renames','--name-only','-z',base,head,'--','apps/android','contracts/mobile',workflows[0]).split('\0').filter(Boolean);
  const areas=new Set(), touchedTests=new Set();let harness=false;
  for(const p of paths) {
    if(workflows.includes(p) || p==='apps/android/README.md') continue;
    if(p===abi || p==='contracts/mobile/api/index.json') {
      if(!contracts(cwd,base,head,p,areas)) return full('Unmapped mobile contract change: '+p);
      continue;
    }
    if(p===app+'build.gradle.kts' || p===src+'androidTest/AndroidManifest.xml') {
      const lines=git(cwd,'diff','--unified=0','--no-color',base,head,'--',p).split('\n').filter(l=>/^[+-](?![+-])/.test(l));
      // Only additive isolated intake assets/source sets and the test provider/TTS
      // manifest are understood. A plugin, flavor or another manifest change stays broad.
      if(lines.some(l=>l.startsWith('-'))) return full('Shared Android build or manifest changed');
      const known = p.endsWith('.kts')
        ? /^(?:\s*|\s*\}|.*(?:contracts\/mobile\/evidence|intakeDeviceFixture|generated\/intake-lease\/public|separately built devDebug APK).*|\s*maybeCreate\("devDebug"\)\.apply \{)$/
        : /^(?:<\/?manifest(?: xmlns:android="http:\/\/schemas.android.com\/apk\/res\/android")?>|\s*<\/?(?:application|queries|provider|service|intent-filter)>.*|.*(?:LeaseDocuments|LeaseSpeech|fixture.support.documents|MANAGE_DOCUMENTS|android:grantUriPermissions="true"|google.android.marvin.talkback|action.DOCUMENTS_PROVIDER|action.TTS_SERVICE|category.DEFAULT|android.speech.tts|Support speech check).*)$/;
      if(!lines.every(l=>known.test(l.slice(1)))) return full('Unknown Android build or manifest entry');
      areas.add('support');continue;
    }
    if(p.startsWith(src+'test/'+java)) {
      const name=p.slice((src+'test/'+java).length);
      if(name==='testing/AppRootTestHarness.kt'){areas.add('support');harness=true;continue;}
      if(/^(?:feature\/support\/|core\/network\/(?:ContractFixturesTest|NativeEnrollmentTransportTest)\.kt|feature\/(?:history\/History(?:Filter|Navigation)Test|result\/ResultNavigationTest)\.kt)/.test(name)) areas.add('support');
      else if(name.startsWith('feature/prepare/')) areas.add('prepare');
      else return full('Unmapped JVM test: '+p);
      touchedTests.add(p);continue;
    }
    if(p.startsWith(src+'intakeDeviceFixture/') || (p.startsWith(src+'androidTest/'+java+'feature/support/')
      && /\/(?:LeaseDocuments\.java|LeaseSpeech\.java|ReceiptJourney\.kt|(?:SupportPicker|SupportReceipt|SupportRecovery|WebReceiptInterop)InstrumentedTest\.kt)$/.test(p))
      || p===src+'androidTest/res/xml/lease_speech.xml'
      || /^apps\/android\/app\/src\/(?:main\/res\/values(?:-en)?\/strings_support\.xml|test\/snapshots\/support_[\w]+\.png)$/.test(p)
      || /^contracts\/mobile\/(?:api\/(?:support-|evidence-)[^/]+\.json|evidence\/(?:sample\.(?:pdf|png|jpeg)|\.gitattributes))$/.test(p)) {areas.add('support');continue;}
    if(/^contracts\/mobile\/api\/(?:attempts-start-|entitlements-prepare-)[^/]+\.json$/.test(p)) {areas.add('prepare');continue;}
    if(/^contracts\/mobile\/api\/attempts-result-200-(?:compensated|scored|system-fault|vact|zero-score)\.json$/.test(p)) {areas.add('result');continue;}
    if(p.startsWith(src+'main/'+java)) {
      const n=p.slice((src+'main/'+java).length);
      if(/^feature\/prepare\/(?:PrepareDomain|PrepareViewModel|StartCommand|StartContextStore|waiting\/WaitingRetry)\.kt$/.test(n)){areas.add('prepare');continue;}
      // A change in a shared navigator or client only belongs here if every
      // changed hunk is part of the support entry, enrollment or draft storage.
      if(!n.startsWith('feature/support/') && !n.endsWith('/SupportRoutes.kt') &&
        !/\/(?:NativeClientPresentation|SupportEvidenceTransport)\.kt$/.test(n)){
        const diff=git(cwd,'diff','--no-color','-U0',base,head,'--',p);
        const hunks=diff.split(/^@@ .*? @@[^\n]*\n/gm).slice(1).map(h=>h.split('\n').filter(l=>/^[+-]/.test(l)).join('\n'));
        const token=n.endsWith('/AccountScopedStore.kt') ? /\bisInvalidated\b|\bexistingFile\b/ :
          n.endsWith('/Thi360ApiFactory.kt') || n.endsWith('/AppSessionContainer.kt') ? /nativePresentation|packagedPresentation|PresentationInterceptor|import okhttp3.HttpUrl.Companion.toHttpUrl/ :
          /support/i;
        if(!hunks.length || hunks.some(h=>!token.test(h))) return full('Unmapped change in shared Android source: '+p);
      }
      if(n.startsWith('feature/support/') || /^(?:core\/(?:network\/(?:NativeClientPresentation|SupportEvidenceTransport|Thi360ApiFactory)|session\/AppSessionContainer|storage\/AccountScopedStore)|feature\/(?:account\/AccountScreen|history\/HistoryScreen|orders\/ui\/OrderDetailScreen|result\/ResultScreen)|shell\/(?:AppNavHost|routes\/(?:AppNavigator|AppRoute|SupportRoutes)))\.kt$/.test(n)) {areas.add('support');continue;}
    }
    return full('Unmapped Android input: '+p);
  }
  if(!areas.size) return full('No covered runtime or test changes');
  const support=areas.has('support'),prepare=areas.has('prepare');
  const result=areas.has('result');
  const named=new Set([...(support?supportNames:[]),...(prepare?prepareNames:[]),...(result?['ContractFixturesTest','ContractFixtureIndexTest']:[])]);
  const jvm=kotlinTests(cwd,head,'test');
  for(const name of named) if(!jvm.some(t=>t.name===name)) throw Error('Missing mapped JVM test: '+name);
  const units=jvm.filter(t=>named.has(t.name)||touchedTests.has(t.path)||(support && t.path.includes('/feature/support/'))||(prepare && t.path.includes('/feature/prepare/'))||(result && (t.path.includes('/feature/result/') || t.code.includes('"getResult"') || t.code.includes('ResultTestFixtures.')))||(harness && /\bAppRootTestHarness\b/.test(t.code)));
  const instrumented=kotlinTests(cwd,head,'androidTest');
  const devices=['AppLaunchInstrumentedTest','ShellNavigationInstrumentedTest',...(support?['AccountScopedStoreInstrumentedTest','RecentsPrivacyInstrumentedTest']:[]),...(prepare?['PlayerProcessDeathInstrumentedTest']:[]),...(result?['ReviewAssetCleanupInstrumentedTest']:[])];
  const emulator=devices.map(n=>{const hits=instrumented.filter(t=>t.name===n);if(hits.length!==1) throw Error('Missing or ambiguous emulator test: '+n);return hits[0].fqn;});
  const visual=units.filter(t=>/captureRoboImage|BaseScreenshotTest/.test(t.code)).map(t=>t.fqn);
  if(!units.length || !visual.length || !emulator.length) throw Error('Empty Android test selection');
  return {focused:true,areas:[...areas].sort(),jvm:units.map(t=>t.fqn).sort(),visual:visual.sort(),emulator:emulator.sort()};
}

export function commands(p,kind) {
  if(!p.focused) throw Error('No scoped test plan');
  const filters=ary=>ary.flatMap(n=>['--tests',n]);
  switch(kind) {
    case 'jvm': return [[':app:testDevDebugUnitTest',...filters(p.jvm),':app:testDemoDebugUnitTest',...filters(p.jvm)]];
    case 'visual': return [[':app:testDevDebugUnitTest','-Proborazzi.test.verify=true',...filters(p.visual)]];
    case 'emulator': return [[':app:connectedDevDebugAndroidTest','-Pandroid.testInstrumentationRunnerArguments.class='+p.emulator.join(',')]];
    default: throw Error('Unknown Android test lane');
  }
}
if(process.argv[1] && resolve(process.argv[1])===fileURLToPath(import.meta.url)){
  const [mode,arg]=process.argv.slice(2),file=resolve(process.env.RUNNER_TEMP,'android-test-scope.json');
  if(mode==='plan'){
    const cwd=git(process.cwd(),'rev-parse','--show-toplevel').trim();
    const p=plan(cwd,process.env.ANDROID_SCOPE_BASE,git(cwd,'rev-parse','HEAD').trim());
    writeFileSync(file,JSON.stringify(p));appendFileSync(process.env.GITHUB_OUTPUT,'focused='+p.focused+'\n');
    console.log(p.focused ? 'JVM: '+p.jvm.length+' per variant. Screenshots: '+p.visual.length+'. Emulator: '+p.emulator.join(', ')+'. Enrolled backend journeys are separate.' : p.reason);
  } else if(mode==='run'){
    for(const args of commands(JSON.parse(readFileSync(file)),arg)){
      const r=spawnSync('./gradlew',args,{stdio:'inherit'});if(r.error) throw r.error;if(r.status!==0) process.exit(r.status??1);
    }
  } else throw Error('Use plan or run');
}
