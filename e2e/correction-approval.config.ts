import { defineConfig } from "@playwright/test";

const box = process.env.EXAM_BOX;
if (!box) throw Error("Run this config through prepare-runner.mjs, which sets EXAM_BOX");

export default defineConfig({
  testDir: "./tests", testMatch: "**/published-score-correction.spec.ts",
  grep: process.env.EXAM_REVIEW_DECISION === "reject" ? /^.*independent rejection preserves/ : /^.*published correction requires independent approval/,
  metadata: {examFixture: "score-correction"}, workers: 1, retries: 0, forbidOnly: true,
  reporter: "list", outputDir: box + "/pw",
  use: { browserName: "chromium", trace: "off", screenshot: "off", video: "off" },
});
