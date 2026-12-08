import { defineConfig } from "@playwright/test";
import { resolve } from "node:path";

const origin = new URL(process.env.THI360_ADMIN_URL!);
if (origin.hostname !== "localhost" || !origin.port || !process.env.MONEY_BROWSER_FIXTURE)
  throw new Error("Start this test through the private MONEY fixture");
const app = resolve(process.cwd(),"../apps/web-admin");
export default defineConfig({
  testDir: "../..", testMatch: "orders-refund-decision.spec.ts", workers: 1, timeout: 90_000,
  expect: {timeout: 15_000}, retries: 0, use: {browserName:"chromium",trace:"off",video:"off"},
  reporter: [["list"], ["json",{outputFile:process.env.MONEY_BROWSER_RESULTS}]],
  webServer: {
    cwd: app, command: `node node_modules/next/dist/bin/next dev --webpack -H localhost -p ${origin.port}`,
    // The admin root requires a session; this probe runs before the first staff login.
    url: new URL("/logo.svg", origin).href, reuseExistingServer:false, timeout:120_000,
    env: { THI360_API_URL: process.env.THI360_API_URL!, THI360_ADMIN_URL:origin.origin,
      THI360_WEB_URL:origin.origin, NEXT_PUBLIC_THI360_ADMIN_URL:origin.origin, NEXT_PUBLIC_THI360_WEB_URL:origin.origin,
      NEXT_TELEMETRY_DISABLED:"1" },
  },
});
