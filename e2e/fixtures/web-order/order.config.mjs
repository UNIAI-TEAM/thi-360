import {defineConfig} from "@playwright/test";
import {resolve, sep} from "node:path";
import {fileURLToPath} from "node:url";

const {THI360_WEB_URL: web, THI360_API_URL: api, RECEIPT_OUT: out} = process.env;
if (web !== "http://localhost:39362" || api !== "http://127.0.0.1:39363" || !out)
  throw Error("Expected WebOrderBrowserIT on its loopback addresses");

export default defineConfig({
  testDir: "../../tests", testMatch: "student-support.spec.ts", grep: /@open order submission/,
  workers: 1, retries: 0, expect: {timeout: 15000},
  outputDir: resolve(out, "artifacts"),
  reporter: [["json", {outputFile: resolve(out, "browser.json")}]],
  use: {browserName: "chromium", trace: "off", screenshot: "off", video: "off"},
  webServer: {
    cwd: resolve("../apps/web-student"),
    command: "node node_modules/next/dist/bin/next start -H 127.0.0.1 -p 39362",
    url: web + "/logo.svg", reuseExistingServer: false,
    env: {NODE_OPTIONS: '--require "' + fileURLToPath(new URL("../web-receipt/web-peer.cjs", import.meta.url)).split(sep).join("/") + '"',
      RECEIPT_OWNERS: JSON.stringify([process.env.HT_A_USER, process.env.HT_B_USER]),
      HT_A_PASSWORD: "", HT_B_PASSWORD: "", NEXT_TELEMETRY_DISABLED: "1"},
  },
});
