import {defineConfig} from "@playwright/test";
import {resolve} from "node:path";
const origin=new URL(process.env.THI360_ADMIN_URL!), api=new URL(process.env.THI360_API_URL!);
if(![origin,api].every(u=>u.protocol==="http:"&&u.hostname==="localhost"&&/^\d+$/.test(u.port))||!process.env.JOURNAL_OWNER_PID)throw Error("Use the isolated Java fixture");
export default defineConfig({
 testDir:"../..",testMatch:"operations-audit.spec.ts",timeout:90000,workers:1,retries:0,expect:{timeout:15000},
 use:{browserName:"chromium",trace:"off",screenshot:"off",video:"off"},outputDir:resolve(process.env.JOURNAL_RECORD_DIR!,"artifacts",process.env.JOURNAL_PHASE!),
 reporter:[["list"],["json",{outputFile:process.env.JOURNAL_RESULTS}]],
 webServer:{cwd:resolve(process.cwd(),"../apps/web-admin"),command:"node node_modules/next/dist/bin/next start -H localhost -p "+origin.port,url:new URL("/logo.svg",origin).href,
 reuseExistingServer:false,timeout:120000,env:{THI360_API_URL:api.origin,THI360_ADMIN_URL:origin.origin,THI360_WEB_URL:origin.origin,NEXT_PUBLIC_THI360_ADMIN_URL:origin.origin,NEXT_PUBLIC_THI360_WEB_URL:origin.origin,NEXT_TELEMETRY_DISABLED:"1",JOURNAL_INLINE_CASES:"",JOURNAL_VIEWER_STATE:""}}
});
