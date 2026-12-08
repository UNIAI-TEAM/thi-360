import { defineConfig } from "@playwright/test";

// Only the Java fixture starts services when running BOARD by itself.
export default defineConfig({
  testDir: "../..", testMatch: "**/operations-reports.spec.ts",
  workers: 1, retries: 0, reporter: "list",
});
