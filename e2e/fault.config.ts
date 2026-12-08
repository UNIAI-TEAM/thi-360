import { defineConfig } from "@playwright/test";

export default defineConfig({
  testDir: "./tests", testMatch: "grading-attempts.spec.ts", grep: /AC-14, AC-15/,
  workers: 1, retries: 0, forbidOnly: true, timeout: 240000, expect: { timeout: 15000 },
  reporter: "list", outputDir: process.env.EXAM_BOX ? process.env.EXAM_BOX + "/pw" : "test-results/fault",
  use: { browserName: "chromium", trace: "off", screenshot: "off", video: "off" },
});
