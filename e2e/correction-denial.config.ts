import { defineConfig } from "@playwright/test";

const box = process.env.EXAM_BOX;
if (!box) throw Error("Run this config through prepare-runner.mjs, which sets EXAM_BOX");

export default defineConfig({
  testDir: "./fixtures/correction-denial", workers: 1, retries: 0, forbidOnly: true,
  timeout: 120000, reporter: "list", outputDir: box + "/pw",
  use: { browserName: "chromium", trace: "off", screenshot: "off", video: "off" },
});
