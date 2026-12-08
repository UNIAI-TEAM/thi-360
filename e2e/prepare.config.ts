import {defineConfig} from "@playwright/test";
const box=process.env.EXAM_BOX;
if(!box)throw Error("Run this config through prepare-runner.mjs, which sets EXAM_BOX");
export default defineConfig({metadata:{examFixture:"eligible-grant"},testDir:"./tests",testMatch:"**/operations/eligible-grant-prepare.spec.ts",workers:1,retries:0,repeatEach:1,timeout:90000,forbidOnly:true,outputDir:box+"/pw",reporter:[["./prepare-result.mjs"]],use:{browserName:"chromium",trace:"off",video:"off",screenshot:"off"}});
