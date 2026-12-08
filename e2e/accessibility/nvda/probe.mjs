import {adminCases} from './admin.mjs';
import {namesButton} from './spoken-role.mjs';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import path from 'node:path';
import {fileURLToPath} from 'node:url';
import {createRequire} from 'node:module';
import {randomUUID,createHash} from 'node:crypto';

const dir=path.dirname(fileURLToPath(import.meta.url)),smoke=process.argv[2]==='--dom-only';
if (!smoke) assert(process.env.GITHUB_ACTIONS==='true' && process.env.RUNNER_ENVIRONMENT==='github-hosted');
const repo=smoke?path.resolve(process.argv[3]):path.resolve(dir,'../../..');
const out=smoke?dir:process.env.NVDA_CHECK_DIR,app=path.join(repo,'apps/web-student');
const modules=path.join(repo,'node_modules/.pnpm'),ebPackage=fs.readdirSync(modules).filter(n=>/^esbuild@[0-9.]+$/.test(n));assert.equal(ebPackage.length,1);
const req=createRequire(path.join(repo,'e2e/package.json')),eb=req(path.join(modules,ebPackage[0],'node_modules/esbuild'));
const sleep=n=>new Promise(r=>setTimeout(r,n)),hash=b=>createHash('sha256').update(b).digest('hex');
const result={scope:'Student support filters and admin desk, journal and reports; real components, fixture services; no physical audio measurement',mode:smoke?'DOM-only':'NVDA-speech-output',commit:process.env.GITHUB_SHA??null,runId:process.env.GITHUB_RUN_ID??null,calibrated:false,passed:false,tests:[]};
const log=path.join(out,'speech.log');
const cursor=()=>smoke?0:fs.statSync(log).size;
// The log offset for the next observation, taken once NVDA has said nothing new for `still` ms.
async function settled(still=400,limit=10000){
  if(smoke)return 0;
  let size=cursor(),since=Date.now();const until=since+limit;
  while(Date.now()-since<still){
    if(Date.now()>until)throw new Error('Reader speech did not settle.');
    await sleep(50);const now=cursor();if(now!==size){size=now;since=Date.now();}
  }
  return size;
}
const text=start=>fs.readFileSync(log).subarray(start).toString('utf8').split(/\r?\n/).filter(l=>l.startsWith('Speaking '));
async function spoken(start,expected,negative,role) {
  if(smoke)return;
  for(let i=0;i<64;i++){
    const lines=text(start);
    assert(!negative || !lines.some(l=>l.includes(negative)),'Unfocused control was spoken');
    if(lines.some(l=>role==='button' ? namesButton(l,expected) : l.includes(expected)))return;
    await sleep(250);
  }
  throw new Error('Expected reader output was not observed.');
}
const vi=JSON.parse(fs.readFileSync(path.join(app,'src/messages/vi.json'))).supportFlow;
let browser;
try {
 result.phase='bundle';
 const packed=await eb.build({absWorkingDir:app,stdin:{contents:fs.readFileSync(path.join(dir,'harness.tsx'),'utf8'),resolveDir:app,loader:'tsx'},tsconfig:path.join(app,'tsconfig.json'),alias:{'@':path.join(app,'src')},bundle:true,platform:'browser',minify:true,jsx:'automatic',define:{'process.env.NODE_ENV':'"production"','process.env.__NEXT_ROUTER_BASEPATH':'""','process.env.__NEXT_TRAILING_SLASH':'false','process.env.__NEXT_I18N_SUPPORT':'false','process.env.__NEXT_CROSS_ORIGIN':'""'},banner:{js:'var process={env:{NODE_ENV:"production"},browser:true};'},loader:{'.css':'empty'},write:false,metafile:true,plugins:[{
   name:'fixture-router',setup(build){
    build.onResolve({filter:/^next\/navigation$/},args=>args.importer.replaceAll('\\','/').endsWith('/features/support/list.tsx')?{path:'router',namespace:'fixture'}:null);
    build.onLoad({filter:/^router$/,namespace:'fixture'},()=>({contents:`import {useSyncExternalStore} from "react";
       const sub=cb=>{addEventListener('popstate',cb);return ()=>removeEventListener('popstate',cb)};
       export const useSearchParams=()=>new URLSearchParams(useSyncExternalStore(sub,()=>location.search));
       export const useRouter=()=>({replace(url){history.replaceState(null,"",url);dispatchEvent(new Event("popstate"))}});`,resolveDir:app}));
   }
 }]});
 for(const rel of ['src/features/support/list.tsx','src/components/student-state-filter.tsx'])assert(Object.keys(packed.metafile.inputs).some(p=>path.resolve(app,p)===path.resolve(app,rel)));
 result.bundleSha256=hash(packed.outputFiles[0].contents);
 result.phase='calibration';
 browser=await req('@playwright/test').chromium.launch({headless:smoke,args:['--force-renderer-accessibility','--enable-features=UiaProvider','--disable-background-networking']});
 const page=await browser.newPage({viewport:{width:320,height:800}});result.chromium=browser.version();
 const id=randomUUID().slice(0,8),pos='Áp dụng bộ lọc '+id,neg='Bỏ bộ lọc '+id;
 const base='http://support.invalid';
 await page.route('**/*',r=>{
    const u=new URL(r.request().url());
    if(u.origin!==base)return r.abort();
    if(u.pathname==='/control')return r.fulfill({contentType:'text/html; charset=utf-8',body:'<html lang="vi"><meta charset="utf-8"><title>Hiệu chuẩn</title><button id="start">Bắt đầu</button><button id="yes">'+pos+'</button><button id="no">'+neg+'</button></html>'});
    if(u.pathname==='/account/support')return r.fulfill({contentType:'text/html; charset=utf-8',body:'<html lang="vi"><meta charset="utf-8"><title>Hỗ trợ</title><main></main><script src="/fixture.js"></script></html>'});
    if(u.pathname==='/fixture.js')return r.fulfill({contentType:'application/javascript',body:Buffer.from(packed.outputFiles[0].contents)});
    return r.abort();
 });
 await page.goto(base+'/control');await page.bringToFront();await page.locator('#start').focus();
 await page.evaluate(()=>{window.trail=[];document.addEventListener('focusin',e=>window.trail.push(e.target.id))});
 const p=await settled();await page.keyboard.press('Tab');assert.deepEqual(await page.evaluate(()=>[document.hasFocus(),document.activeElement.id,window.trail]),[true,'yes',['yes']]);
 await spoken(p,pos,neg);if(!smoke){await settled();assert(!text(p).some(l=>l.includes(neg)));result.calibrated=true;}
 result.phase='supportFilter';await page.goto(base+'/account/support');
 const all=page.getByRole('button',{name:vi.all,exact:true}),next=page.getByRole('button',{name:vi.NEW,exact:true});
 await all.waitFor();await all.focus();assert.equal(await all.getAttribute('aria-pressed'),'true');
 const start=await settled();await page.keyboard.press('Tab');assert(await next.evaluate(el=>el===document.activeElement));await spoken(start,vi.NEW);
 await page.keyboard.press('Space');await page.waitForFunction(()=>window.fixtureReads.join(',')==='all,NEW');assert.equal(await next.getAttribute('aria-pressed'),'true');assert.equal(await all.getAttribute('aria-pressed'),'false');
 assert.equal(new URL(page.url()).searchParams.get('state'),'NEW');
 result.tests.push({case:'Tab to New and apply support filter',expectedLabel:vi.NEW,focusMatched:true,labelSpoken:smoke?null:true,selected:true,reads:['all','NEW']});
 await adminCases({browser,repo,eb,smoke,result,spoken,settled,hash});
 result.passed=true;result.phase='complete';
} finally {
 if(browser)await browser.close();
 if(!smoke&&fs.existsSync(log))result.originalLogSha256=hash(fs.readFileSync(log));
 fs.writeFileSync(path.join(out,smoke?'dom-check.json':'result.json'),JSON.stringify(result,null,2));
}
