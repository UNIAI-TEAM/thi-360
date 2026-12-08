import { spawn } from "node:child_process";
import fs from "node:fs";
import path from "node:path";
import net from "node:net";
import { waitForNext } from "./tests/helpers/next-ready.mjs";
// The Java fixture owns EXAM_BOX; without it there is nowhere to stage apps or write runner.json.
if(!process.env.EXAM_BOX)throw Error("EXAM_BOX is required; start this runner from its Java fixture");
const box=process.env.EXAM_BOX,root=process.cwd(),uis=[],urls=[process.env.THI360_WEB_URL,process.env.THI360_ADMIN_URL].map(u=>new URL(u));let browserExit=null,cleanupExit=1;
const correction = process.argv[2] === "correction-denial";
const approval = process.argv[2] === "correction-approval";
const fault = process.argv[2] === "fault";
let ownedApps = false;
function fixtureBox() {
  const target=fs.realpathSync(path.join(root,"backend","target")),actual=fs.realpathSync(box);
  const name=approval ? /^correction-approved-\d+$/ : correction ? /^correction-denied-\d+$/ : fault ? /^fault-browser-\d+$/ : /^eligible-grant-\d+$/;
  if(path.dirname(actual)!==target || !name.test(path.basename(actual)))throw Error("unexpected fixture directory");
  return actual;
}
const save=(name,data)=>fs.writeFileSync(path.join(box,name),JSON.stringify(data),{flag:"wx"});
const pause=ms=>new Promise(r=>setTimeout(r,ms));
async function stop(child) {
  if (child.exitCode!==null || child.signalCode) return;
  if(process.platform==="win32") {
    const proc=spawn("taskkill",["/PID",String(child.pid),"/T","/F"],{windowsHide:true,stdio:"ignore"});
    const code=await new Promise((ok,no)=>{proc.once("error",no);proc.once("exit",ok);});
    // A Next worker can exit while taskkill enumerates the tree. Check the root handle after that race.
    if(code!==0) {
      for(let i=0;i<30&&child.exitCode===null&&!child.signalCode;i++)await pause(100);
      if(child.exitCode===null&&!child.signalCode)throw Error("failed to stop owned web server: "+child.pid);
    }
  } else child.kill("SIGTERM");
}
async function vacant(port){await new Promise((ok,no)=>{const s=net.createServer();s.once("error",no);s.listen(port,"127.0.0.1",()=>s.close(ok));});}
async function main(){
  if(urls.some(u=>u.hostname!=="localhost"||u.protocol!=="http:"||!u.port)||urls[0].port===urls[1].port)throw Error("bad ports");
  const appenv={...process.env,NEXT_TELEMETRY_DISABLED:"1"};for(const k of Object.keys(appenv))if(k.startsWith("EXAM_"))delete appenv[k];
  if(correction || approval) appenv.NEXT_PUBLIC_SCORE_CORRECTIONS_ENABLED="true";
  for(const u of urls)await vacant(+u.port);
  // Ordinary Playwright may already have Next running. Never share its .next or lock.
  const actual=fixtureBox();
  fs.mkdirSync(path.join(actual,"apps")); ownedApps=true;
  for(const dep of ["packages","node_modules","contracts"])fs.symlinkSync(path.join(root,dep),path.join(actual,dep),"junction");
  for(const [i,app] of ["web-student","web-admin"].entries()){
    const source=path.join(root,"apps",app),cwd=path.join(box,"apps",app),u=urls[i];
    fs.mkdirSync(cwd);
    for(const entry of ["src","public","package.json","tsconfig.json","next.config.ts","postcss.config.mjs","next-env.d.ts"])
      if(fs.existsSync(path.join(source,entry)))fs.cpSync(path.join(source,entry),path.join(cwd,entry),{recursive:true});
    fs.symlinkSync(path.join(source,"node_modules"),path.join(cwd,"node_modules"),"junction");
    const c=spawn(process.execPath,[path.join(cwd,"node_modules/next/dist/bin/next"),"dev","--webpack","-H","127.0.0.1","-p",u.port],{cwd,env:appenv,stdio:"inherit",windowsHide:true});
    uis.push(c);
    await waitForNext(c,u);
  }
  const cwd=path.join(root,"e2e"),env={...process.env};delete env.THI360_CTX_SECRET;
  if(fault)env.EXAM_FAULT_FIXTURE="1";
  const suite=approval ? ["correction-approval.config.ts"] : fault ? ["fault.config.ts"] : correction ? ["correction-denial.config.ts"] : ["prepare.config.ts","operations/eligible-grant-prepare.spec.ts"];
  const child=spawn(process.execPath,[path.join(cwd,"node_modules/@playwright/test/cli.js"),"test","-c",...suite,"--workers=1","--retries=0"],{cwd,env,stdio:"inherit",windowsHide:true});
  browserExit=await new Promise((ok,no)=>{child.once("error",no);child.once("exit",ok);});
  if(browserExit!==0||(!fault && !correction && !approval && JSON.parse(fs.readFileSync(path.join(box,"methods.json"))).status!=="passed"))throw Error("browser failure");
}
main().catch(error=>{console.error(error.message);process.exitCode=1;}).finally(async()=>{
  try{const stops=await Promise.allSettled(uis.map(stop));
    const failed=stops.find(r=>r.status==="rejected");if(failed)throw failed.reason;
    for(let i=0;i<30&&uis.some(c=>c.exitCode===null&&!c.signalCode);i++)await pause(100);
    if(uis.some(c=>c.exitCode===null&&!c.signalCode))throw Error("owned process residue");
    for(const u of urls)await vacant(+u.port);
    if(ownedApps) {
      const actual=fixtureBox();
      const apps=path.join(actual,"apps");
      if(fs.existsSync(apps)){
        if(fs.realpathSync(apps)!==apps)throw Error("unexpected fixture apps path");
        for(const name of ["web-admin","web-student"]){
          const dir=path.join(apps,name),link=path.join(dir,"node_modules");
          if(fs.existsSync(dir)&&fs.realpathSync(dir)!==dir)throw Error("unexpected fixture app path");
          if(fs.existsSync(link)&&fs.lstatSync(link).isSymbolicLink())fs.unlinkSync(link);
        }
        fs.rmSync(apps,{recursive:true,maxRetries:4,retryDelay:250});
      }
      for(const name of ["packages","node_modules","contracts"]){
        const link=path.join(actual,name);if(fs.existsSync(link)&&fs.lstatSync(link).isSymbolicLink())fs.unlinkSync(link);
      }
    }
    cleanupExit=0;
  }catch(error){console.error("cleanup:",error.message);process.exitCode=1;}finally{save("runner.json",{hostExit:process.exitCode??0,browserExit,cleanupExit,ownedPids:uis.map(c=>c.pid)});}
});
