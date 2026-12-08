import { resolve } from "node:path";
process.env.BOARD_BROWSER_TURN="registered";
const {BOARD_HOST_STAGE:root,BOARD_HOST_OUTPUT:out}=process.env;
if(!root||!out)throw Error("Run this config through BoardJourneyIT, which sets BOARD_HOST_STAGE and BOARD_HOST_OUTPUT");
// Thirteen independent selections/journeys, one worker. Keep the individual bound even on a slow host.
const filtersOnly=process.env.BOARD_BROWSER_SCOPE==="header-filter";
export default {testDir:resolve(root,"e2e/tests"),testMatch:filtersOnly?["**/operations/report-cuts.spec.ts"]:["operations-reports.spec.ts","**/operations/report-cuts.spec.ts"],workers:1,retries:0,maxFailures:3,globalTimeout:(filtersOnly?1:13)*120000+60000,timeout:120000,
expect:{timeout:15000},
outputDir:resolve(out,"browser-results"),
reporter:[["list"],["json",{outputFile:resolve(out,"browser.json")}]],use:{browserName:"chromium",trace:"off",actionTimeout:20000,navigationTimeout:30000}};
