import {request} from "@playwright/test";
import {spawn} from "node:child_process";
import {readFileSync,writeFileSync} from "node:fs";
import {resolve} from "node:path";
import {hostname} from "node:os";
import {check,read,uuid,verifyCommon,verifyTrace,verifyPaths,verifyTerminals} from "./verify.mjs";

const env=process.env,phase=env.JOURNAL_PHASE;
const selects={smoke:["invalid page size",1],common:["direct archive lookup|six legacy filter|question versions open|revoking audit access",5],trace:["both directions show|unavailable branches have",2]};
selects.paths=["both directions show",1];
selects.cuts=["unavailable branches have",1];
selects.detail=["historical receipt survives",2];
check(Object.hasOwn(selects,phase),"invalid phase");
function loopback(raw){const u=new URL(raw);check(["localhost","127.0.0.1"].includes(u.hostname)&&u.protocol==="http:"&&u.port&&u.href===u.origin+"/","nonlocal origin");return u.origin}
const admin=loopback(env.THI360_ADMIN_URL),apiUrl=loopback(env.THI360_API_URL);
check(new URL(admin).hostname===new URL(apiUrl).hostname,"cookie domain mismatch");
const auditLog=resolve(env.JOURNAL_RECORD_DIR,phase+".json"), resultFile=resolve(env.JOURNAL_RECORD_DIR,phase+"-browser.json");
const record={phase,host:hostname(),javaPid:Number(env.JOURNAL_OWNER_PID),nodePid:process.pid,admin,apiUrl,started:new Date().toISOString(),browserStarted:false};
check(record.javaPid===process.ppid,"fixture owner PID");
const persist=()=>writeFileSync(auditLog,JSON.stringify(record,null,2),{mode:0o600});
persist();
const contexts=[];
async function login(who,password,yes,no=[]){
 uuid(who.id);check(/^intake\.[a-z0-9-]{12}$/.test(who.username),"not a generated account");
 const api=await request.newContext({baseURL:apiUrl,extraHTTPHeaders:{origin:admin},timeout:10000});contexts.push(api);
 const response=await api.post("/api/v1/auth/login",{data:{identifier:who.username,password},maxRedirects:0});check(response.status()===200,"ordinary login failed");
 const me=await read(api,"/api/v1/me");
 check(me.id===who.id&&me.access==="MANAGE"&&yes.every(p=>me.permissions.includes(p))&&no.every(p=>!me.permissions.includes(p)),"incorrect ordinary principal or permission cut");
 return api;
}
try{
 let bytes=0;const chunks=[];for await(const chunk of process.stdin){bytes+=chunk.length;check(bytes<=65536,"oversize producer envelope");chunks.push(chunk)}
 const seed=JSON.parse(Buffer.concat(chunks).toString());
 const viewer=await login(seed.viewer,seed.password,["paths","cuts"].includes(phase)?["AUDIT.VIEW","ORDER.VIEW","ATTEMPT.VIEW"]:["AUDIT.VIEW","ORDER.VIEW","ATTEMPT.VIEW","QUESTION.VIEW","USER.ASSIGN"]);
 const state=await viewer.storageState();
 const cases={};
 if(phase==="common"){
   const limited=await login(seed.revokee,seed.password,["AUDIT.VIEW","QUESTION.VIEW"],["USER.ASSIGN"]);
   const traceId=await verifyCommon(viewer,limited,seed);
   const direct=await read(viewer,"/api/v1/admin/users/"+seed.revokee.id+"/permissions");
   check(direct.permissions.length===1&&direct.permissions[0].permissionCode==="AUDIT.VIEW","wrong direct grant");
   Object.assign(cases,{question:seed.question,payments:seed.payments,revoke:{userId:seed.revokee.id,traceId,eventId:seed.question.eventId,storageState:await limited.storageState(),restoreDirectPermissions:["AUDIT.VIEW"]}});
 }else if(phase==="detail"){
   const q=seed.question;
   for(const v of [q.id,q.eventId,q.before,q.after])uuid(v);
   const found=await read(viewer,"/api/v1/admin/audit-events/"+q.eventId);
   check(found.targetId===q.id&&found.action==="QUESTION.UPDATE"&&q.before!==q.after,"wrong historical edit");
   cases.question=q;
 }else if(phase==="paths"){
   cases.chain=await verifyPaths(viewer,seed.chain);
 }else if(phase==="cuts"){
   const limited=await login(seed.restricted,seed.password,["AUDIT.VIEW","ORDER.VIEW","CLASS.VIEW"],["ATTEMPT.VIEW"]);
   const rows=await verifyTerminals(viewer,limited,seed.terminal);
   const restrictedState=await limited.storageState();
   cases.terminal=rows.map(row=>({...row,storageState:row.state==="RESTRICTED"?restrictedState:state}));
 }else if(phase==="trace"){
   const limited=await login(seed.restricted,seed.password,["AUDIT.VIEW","ORDER.VIEW"],["ATTEMPT.VIEW"]);
   Object.assign(cases,await verifyTrace(viewer,limited,seed.relay));
   const restrictedState=await limited.storageState();
   cases.terminal=cases.terminal.map(v=>({...v,storageState:v.state==="RESTRICTED"?restrictedState:state}));
 }
 record.preflight="passed";persist();
 // Cookies stay in the private process tree. Never serialize request context or cases to a report.
 const childEnv={...env,THI360_JOURNAL_SUITE:"provisioned",JOURNAL_VIEWER_STATE:JSON.stringify(state),JOURNAL_INLINE_CASES:JSON.stringify(cases),JOURNAL_RESULTS:resultFile};
 delete childEnv.THI360_AUDIT_CASES;
 check(childEnv.JOURNAL_INLINE_CASES.length<30000,"oversize verified cases");
 const child=spawn(process.execPath,["node_modules/@playwright/test/cli.js","test","--config","tests/helpers/journal-browser/playwright.config.ts","--grep",selects[phase][0],"--workers=1","--retries=0"],{env:childEnv,stdio:"inherit",windowsHide:true});
 record.browserStarted=true;record.playwrightPid=child.pid;persist();
 const code=await new Promise((resolve,reject)=>{child.once("error",reject);child.once("exit",resolve)});
 record.browserExit=code;check(code===0,"Playwright failed");
 const report=JSON.parse(readFileSync(resultFile,"utf8"));check(report.stats.expected===selects[phase][1]&&!report.stats.skipped&&!report.stats.flaky&&!report.stats.unexpected,"wrong execution cardinality");
 const selected=new RegExp(selects[phase][0]),titles=report.suites.flatMap(s=>s.specs.map(v=>v.title));
 check(titles.length===selects[phase][1]&&new Set(titles).size===titles.length&&titles.every(t=>selected.test(t)),"journey identity mismatch");
 record.passed=report.stats.expected;record.executedTitles=titles;
}catch(error){record.failure=record.browserStarted?"browser-or-count":"fixture-preflight";process.exitCode=1;console.error(error.message.startsWith("JOURNAL fixture:")?error.message:"JOURNAL phase failed; inspect bounded local diagnostics");}
finally{await Promise.all(contexts.map(c=>c.dispose()));record.finished=new Date().toISOString();persist();}
