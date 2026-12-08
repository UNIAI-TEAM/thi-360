import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { basename } from "node:path";

const report = JSON.parse(readFileSync(process.argv[2], "utf8"));
assert.deepEqual(
  ["expected", "unexpected", "flaky", "skipped"].map((key) => report.stats[key]),
  [5, 0, 0, 0],
);
assert.equal(report.suites.length, 1);
const [suite] = report.suites;
assert.equal(basename(suite.file), "orders-refund-decision.spec.ts");
assert.equal(suite.specs.length, 5);
assert.equal(new Set(suite.specs.map((spec) => spec.title)).size, 5);
for (const spec of suite.specs) {
  assert.equal(spec.tests.length, 1);
  const [test] = spec.tests;
  assert.equal(test.expectedStatus, "passed");
  assert.deepEqual(test.results.map((result) => result.status), ["passed"]);
}
console.log("Refund decisions: all 5 Chromium cases passed on the private fixture.");
