import assert from "node:assert/strict";
import { createRequire } from "node:module";
import { spawn } from "node:child_process";
import { realpath,readFile,writeFile,rm,open } from "node:fs/promises";
import path from "node:path";
import { waitForNext } from "../next-ready.mjs";
import { once } from "node:events";
import { createServer } from "node:net";

const root=await realpath(process.env.BOARD_HOST_STAGE), out=await realpath(process.env.BOARD_HOST_OUTPUT);
const origin=process.env.THI360_ADMIN_URL, api=new URL(process.env.THI360_API_URL);
assert.equal(origin,"http://localhost:39361");assert.equal(api.hostname,"127.0.0.1");
assert.equal(api.protocol,"http:");assert.ok(api.port && api.origin!==origin);
const actors=JSON.parse(process.env.BOARD_ACTORS),days=JSON.parse(process.env.BOARD_DATES);
assert.equal(actors.length,2);assert.notEqual(actors[0][2],actors[1][2]);
assert.equal(days.length,3);assert.ok(days.every(x=>/^\d{4}-\d{2}-\d{2}$/.test(x)));assert.equal(new Set(days).size,3);
const env={...process.env,THI360_WEB_URL:origin,NEXT_PUBLIC_THI360_ADMIN_URL:origin,NEXT_PUBLIC_THI360_WEB_URL:origin,NEXT_TELEMETRY_DISABLED:"1"};
delete env.BOARD_ACTORS;delete env.BOARD_DATES;
const require=createRequire(path.join(root,"e2e/package.json"));
const {request}=require("@playwright/test"),app=path.join(root,"apps/web-admin");
const bid=(await readFile(path.join(app,".next/BUILD_ID"),"utf8")).trim();
assert.equal(bid,process.env.BOARD_EXPECT_BUILD_ID);
const reserve=createServer();reserve.listen(39361,"localhost");await once(reserve,"listening");await new Promise(r=>reserve.close(r));
const log=await open(path.join(out,"admin.log"),"wx");
const server=spawn(process.execPath,["node_modules/next/dist/bin/next","start","-H","localhost","-p","39361"],{cwd:app,env,windowsHide:true,stdio:["ignore",log.fd,log.fd]});
const states=[];
try {
 await waitForNext(server,origin);
 for(const [i,[name,password,id]] of actors.entries()){
   const r=await request.newContext();
   try {
     const auth=await r.post(origin+"/api/v1/auth/login",{headers:{origin},data:{identifier:name,password},maxRedirects:0});
     assert.equal(auth.status(),200);
     const me=await r.get(origin+"/api/v1/me",{maxRedirects:0});assert.equal(me.status(),200);
     const who=await me.json();assert.equal(who.id,id);assert.equal(who.realm,"APP");
     assert.ok(["REPORT.VIEW","REPORT.EXPORT","ORDER.VIEW","SUPPORT.VIEW"].every(p=>who.permissions.includes(p)));
     const file=path.join(out,i?"foreign.state":"owner.state");states.push(file);
     await writeFile(file,JSON.stringify(await r.storageState()),{flag:"wx",mode:0o600});
   }finally{await r.dispose();}
 }
 const head="paymentAmountVnd,refundAmountVnd,reversalAmountVnd\r\n";
 const cases=[];
 for(const [i,name] of ["payment","refund","reversal","ticket"].entries()){
   const csv=path.join(out,name+".csv");const day=days[i]??"2018-07-02";
   await writeFile(csv,[head+"120000,,\r\n",head+",50000,\r\n",head+",,50000\r\n","metric,businessDate\r\nRECEIVED,2018-07-02\r\n"][i],{flag:"wx"});
   cases.push({name,day,csv,group:i===3?"SUPPORT":"COMMERCE",mode:i===3?"received":"cash"});
 }
 const empty=path.join(out,"resolved.csv");
 await writeFile(empty,"metric,businessDate\r\n",{flag:"wx"});
 cases.push({name:"resolved",day:"2018-07-02",csv:empty,group:"SUPPORT",mode:"resolved"});
 const fixture=path.join(out,"fixture.json");await writeFile(fixture,JSON.stringify({owner:states[0],foreign:states[1],cases}),{flag:"wx"});
 const first=await open(path.join(out,"first-reporter.log"),"wx");
 try{
   // The JSON reporter gives the environment priority over the config's outputFile.
   // A parent invocation can write its own JSON report; never overwrite it here.
   const child=spawn(process.execPath,[path.join(root,"e2e/node_modules/@playwright/test/cli.js"),"test","--config",process.env.BOARD_HOST_CONFIG,"--workers=1","--retries=0"],{cwd:path.join(root,"e2e"),env:{...env,BOARD_BROWSER_FIXTURE:fixture,PLAYWRIGHT_JSON_OUTPUT_FILE:path.join(out,"browser.json")},windowsHide:true,stdio:["ignore",first.fd,first.fd]});
   const [code]=await once(child,"exit");await writeFile(path.join(out,"runner.exit"),String(code),{flag:"wx"});assert.equal(code,0);
 }finally{await first.close();}
}finally{server.kill();await Promise.all(states.map(f=>rm(f,{force:true})));await log.close();}

