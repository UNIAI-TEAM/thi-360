import { defineConfig } from "@playwright/test";

export default defineConfig({
  testDir: ".",
  testMatch: "prepare-return-origins.spec.ts",
  workers: 1,
  retries: 0,
  timeout: 240_000,
  use: { trace: "off", screenshot: "off", video: "off" },
});
