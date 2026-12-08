import { strict as assert } from "node:assert";
import { randomBytes } from "node:crypto";
import { mkdir, readFile, rm } from "node:fs/promises";
import { join } from "node:path";
import { fileURLToPath } from "node:url";
import type { TestInfo } from "@playwright/test";
import { runMaven } from "../maven-run";

const root = fileURLToPath(new URL("../../../../", import.meta.url));
const helper = join(root, "e2e/tests/helpers/board-browser");
const limitMs = 25 * 60_000;

type Result = { status: string; retry: number; attachments: { name: string; contentType: string; body?: string }[] };
type Spec = { title: string; tests: {results: Result[]}[] };
type Suite = { specs?: Spec[]; suites?: Suite[] };
function specs(suite: Suite): Spec[] {
  return [...suite.specs ?? [], ...(suite.suites ?? []).flatMap(specs)];
}

/** The standard Playwright suite has no report actor or isolated database.
 * BoardJourneyIT owns those fixtures and launches the inner browser config. */
export async function runBoardHost(info: TestInfo) {
  const filtersOnly = process.env.BOARD_BROWSER_SCOPE === "header-filter";
  info.setTimeout(limitMs + 60_000);
  const out = info.outputPath("board-fixture");
  await mkdir(out, {recursive: true});
  const buildId = (await readFile(join(root, "apps/web-admin/.next/BUILD_ID"), "utf8")
    .catch(() => { throw Error("Build @thi360/web-admin before running the report journey."); })).trim();
  assert.ok(buildId, "Missing web-admin build ID");
  const args = ["-B", "-ntp", "-Dit.test=BoardJourneyIT", "test-compile", "failsafe:integration-test", "failsafe:verify"];
  try {
    const code = await runMaven(args, {log: join(out, "maven.log"), limitMs, env: {...process.env, BOARD_HOST_STAGE: root,
      BOARD_HOST_OUTPUT: out, BOARD_HOST_DRIVER: join(helper, "driver.mjs"), BOARD_HOST_CONFIG: join(helper, "playwright.config.mjs"),
      BOARD_EXPECT_BUILD_ID: buildId, THI360_CTX_SECRET: randomBytes(32).toString("hex"), NEXT_TELEMETRY_DISABLED: "1"}});
    assert.equal(code, 0, "BoardJourneyIT failed; see board-fixture/maven.log");
  } finally {
    for (const name of ["owner.state", "foreign.state"]) await rm(join(out, name), {force: true});
  }

  for (const name of ["runner.exit", "driver.exit"])
    assert.equal((await readFile(join(out, name), "utf8")).trim(), "0", name);
  const report = JSON.parse(await readFile(join(out, "browser.json"), "utf8")) as Suite &
    {errors: unknown[]; stats: {expected:number;unexpected:number;skipped:number;flaky:number}};
  assert.deepEqual(report.errors, []);
  const {expected, unexpected, skipped, flaky} = report.stats;
  const requiredCases = filtersOnly ? 1 : 13;
  assert.deepEqual([expected, unexpected, skipped, flaky], [requiredCases, 0, 0, 0]);
  const cases = specs(report);
  assert.equal(cases.length, requiredCases);
  const artifacts = new Map<string, string>([["retained-cuts.json", "application/json"]]);
  for (const width of [320, 1280]) {
    artifacts.set("reports-header-" + width, "image/png");
    if (!filtersOnly) {
      for (const kind of ["payment","refund","reversal","ticket","resolved"]) {
        artifacts.set(kind + "-" + width, "image/png");
        artifacts.set(kind + "-description-" + width, "application/json");
      }
      artifacts.set("ai-source-switch-" + width, "application/json");
    }
  }
  for (const s of cases) {
    assert.equal(s.tests.length, 1);
    const results = s.tests[0]!.results;
    assert.equal(results.length, 1);
    assert.equal(results[0]!.status, "passed");
    assert.equal(results[0]!.retry, 0);
    for (const a of results[0]!.attachments) {
      if (!artifacts.has(a.name)) continue;
      assert.equal(a.contentType, artifacts.get(a.name));
      assert.ok(a.body, "Missing browser attachment: " + a.name);
      await info.attach(a.name, {body: Buffer.from(a.body, "base64"), contentType: a.contentType});
      artifacts.delete(a.name);
    }
  }
  assert.equal(artifacts.size, 0, "Missing report evidence: " + [...artifacts.keys()].join(", "));
}
