import { defineConfig } from "@playwright/test";
import {resolve} from "node:path";
const admin=new URL(process.env.THI360_ADMIN_URL!),api=new URL(process.env.THI360_API_URL!);
if(!process.env.DESK_BROWSER_STAGE||![admin,api].every(u=>u.protocol==="http:"&&u.hostname==="localhost"&&u.port))throw Error("Use local DeskBrowserIT");
const out=process.env.DESK_BROWSER_RESULTS!;
const deskAndJournal=["admin-support-desk.spec.ts","**/operations/desk-journal-roundtrip.spec.ts"];
const layoutOnly=process.env.DESK_BROWSER_SCOPE==="header-filter" && Boolean(process.env.DESK_FILTER_LAYOUT_CASE);
export default defineConfig({testDir:"..",testMatch:layoutOnly ? ["**/operations/support-audit-layout.spec.ts"] : [...deskAndJournal,"admin-dashboard.spec.ts","**/operations/desk-incident-membership.spec.ts"],workers:1,retries:0,timeout:120000,
 expect:{timeout:15000},use:{baseURL:admin.origin,browserName:"chromium",trace:"off",screenshot:"off"},
 reporter:[["list"],["json",{outputFile:resolve(out,"browser.json")}]],outputDir:resolve(out,"artifacts"),
 webServer:{cwd:resolve(process.cwd(),"../apps/web-admin"),command:"node node_modules/next/dist/bin/next start -H localhost -p "+admin.port,
 url:admin.origin+"/logo.svg",reuseExistingServer:false,env:{THI360_API_URL:api.origin,THI360_ADMIN_URL:admin.origin,THI360_WEB_URL:admin.origin,DESK_BROWSER_CASE:"",DESK_FILTER_LAYOUT_CASE:"",NEXT_TELEMETRY_DISABLED:"1"}}});
