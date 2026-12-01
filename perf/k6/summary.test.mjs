// AC-4: node --test perf/k6/summary.test.mjs
import { test } from "node:test";
import assert from "node:assert/strict";
import { buildSummary } from "./lib/report.mjs";
import { AUTH_KINDS, METRIC, OUTCOMES, SCENARIOS, STATUS_LABELS, STEPS, outcomesFor, statusLabel, stepsFor, submetricKey, summaryThresholds } from "./lib/schema.mjs";
import { usesBearer } from "./config.mjs";

const run = { sha: "abc1234", host: "http://100.110.60.114:18360", users: 2, scenario: "standard", network: { rttMs: 12.5, mbps: 94.1 } };

/** Dạng `data.metrics` của k6: chỉ các khóa con có threshold mới xuất hiện. */
function k6Metrics(samples) {
  const declared = new Set(Object.keys(summaryThresholds()));
  const metrics = {};
  for (const [key, values] of Object.entries(samples)) {
    if (key.includes("{") && !declared.has(key)) continue;
    metrics[key] = { values };
  }
  return metrics;
}

test("mọi khóa tổng kết đọc đều được khai threshold, nên k6 có đưa vào handleSummary", () => {
  const samples = {
    [submetricKey(METRIC.stepRequests, { step: "save_answer" })]: { count: 40 },
    [submetricKey(METRIC.stepDuration, { step: "save_answer" })]: { med: 30, "p(95)": 80, "p(99)": 120, count: 40 },
    [submetricKey(METRIC.stepErrors, { step: "save_answer", status: "502" })]: { count: 2 },
    [submetricKey(METRIC.stepErrors, { step: "save_answer", status: "504" })]: { count: 1 },
    [submetricKey(METRIC.stepErrors, { step: "login", status: "429" })]: { count: 3 },
    [submetricKey(METRIC.stepRequests, { step: "login" })]: { count: 2 },
    [submetricKey(METRIC.authRequests, { auth: "bearer" })]: { count: 10 },
    [submetricKey(METRIC.authErrors, { auth: "bearer" })]: { count: 1 },
    [submetricKey(METRIC.vuOutcome, { auth: "cookie", outcome: "completed" })]: { count: 1 },
    [submetricKey(METRIC.vuOutcome, { auth: "bearer", outcome: "gave_up_busy" })]: { count: 1 },
    [METRIC.busyServed]: { count: 4 },
    [METRIC.startToInProgress]: { med: 1500, "p(95)": 9000, "p(99)": 15000, count: 1 },
    [METRIC.usesChecked]: { count: 1 },
    [METRIC.usesViolations]: { count: 0 },
  };
  const s = buildSummary(k6Metrics(samples), run);

  assert.deepEqual(s.steps.save_answer, { count: 40, errorsByStatus: { 502: 2, 504: 1 }, p50: 30, p95: 80, p99: 120 });
  assert.deepEqual(s.steps.login.errorsByStatus, { 429: 3 });
  assert.deepEqual(s.generationBusy, { served: 4, gaveUp: 1 });
  assert.deepEqual(s.startToInProgress, { count: 1, p50: 1500, p95: 9000, p99: 15000 });
  assert.deepEqual(s.usesConsumedPerUser, { expected: 1, checked: 1, violations: 0 });
  assert.equal(s.auth.bearer.requests, 10);
  assert.equal(s.auth.bearer.errors, 1);
  assert.equal(s.auth.bearer.outcomes.gave_up_busy, 1);
  assert.equal(s.auth.cookie.outcomes.completed, 1);
});

test("mọi bước, mọi nhãn mã trả về, mọi kết cục đều tới được tổng kết", () => {
  const samples = {};
  STEPS.forEach((step, i) => {
    samples[submetricKey(METRIC.stepRequests, { step })] = { count: i + 1 };
    samples[submetricKey(METRIC.stepDuration, { step })] = { med: i, "p(95)": i, "p(99)": i, count: i + 1 };
    STATUS_LABELS.forEach((status, j) => {
      samples[submetricKey(METRIC.stepErrors, { step, status })] = { count: j + 1 };
    });
  });
  for (const auth of AUTH_KINDS) {
    OUTCOMES.forEach((outcome, k) => {
      samples[submetricKey(METRIC.vuOutcome, { auth, outcome })] = { count: k + 1 };
    });
  }
  const s = buildSummary(k6Metrics(samples), run);
  STEPS.forEach((step, i) => {
    assert.equal(s.steps[step].count, i + 1, step);
    assert.equal(s.steps[step].p95, i, step);
    assert.deepEqual(Object.keys(s.steps[step].errorsByStatus).sort(), [...STATUS_LABELS].sort(), step);
  });
  for (const auth of AUTH_KINDS) {
    OUTCOMES.forEach((outcome, k) => assert.equal(s.auth[auth].outcomes[outcome], k + 1, `${auth} ${outcome}`));
  }
});

test("tổng kết đủ trường của AC-4 và có mọi bước, kể cả bước không có request", () => {
  const s = buildSummary({}, run);
  assert.deepEqual(Object.keys(s).sort(), [
    "auth", "generationBusy", "host", "network", "scenario", "sha", "startToInProgress", "steps", "users", "usesConsumedPerUser",
  ]);
  assert.deepEqual(s.network, { rttMs: 12.5, mbps: 94.1 });
  assert.deepEqual(Object.keys(s.steps), STEPS);
  for (const step of ["token_refresh", "audio_full", "audio_range", "state_after_deadline"]) {
    assert.deepEqual(s.steps[step], { count: 0, errorsByStatus: {}, p50: null, p95: null, p99: null });
  }
  assert.deepEqual(Object.keys(s.auth), ["cookie", "bearer"]);
});

test("bước và kết cục riêng của biến thể có threshold và tới được tổng kết, buổi thi chuẩn không có", () => {
  const standardKeys = Object.keys(summaryThresholds());
  for (const scenario of SCENARIOS.filter((s) => s !== "standard")) {
    const extraSteps = stepsFor(scenario).filter((s) => !STEPS.includes(s));
    const extraOutcomes = outcomesFor(scenario).filter((o) => !OUTCOMES.includes(o));
    assert.ok(extraSteps.length + extraOutcomes.length > 0, scenario);
    const declared = new Set(Object.keys(summaryThresholds(scenario)));
    const samples = {};
    for (const step of extraSteps) {
      const key = submetricKey(METRIC.stepRequests, { step });
      assert.ok(declared.has(key), key);
      assert.ok(!standardKeys.includes(key), key);
      samples[key] = { values: { count: 3 } };
    }
    for (const outcome of extraOutcomes) {
      const key = submetricKey(METRIC.vuOutcome, { auth: "cookie", outcome });
      assert.ok(declared.has(key), key);
      assert.ok(!standardKeys.includes(key), key);
      samples[key] = { values: { count: 2 } };
    }
    const s = buildSummary(samples, { ...run, scenario });
    assert.deepEqual(Object.keys(s.steps), stepsFor(scenario));
    for (const step of extraSteps) assert.equal(s.steps[step].count, 3, step);
    for (const outcome of extraOutcomes) assert.equal(s.auth.cookie.outcomes[outcome], 2, outcome);
  }
});

test("mã trả về: 502 và 504 tách riêng, mã hiếm gộp theo nhóm", () => {
  assert.equal(statusLabel(502), "502");
  assert.equal(statusLabel(504), "504");
  assert.equal(statusLabel(0), "0");
  assert.equal(statusLabel(418), "4xx");
  assert.equal(statusLabel(507), "5xx");
  assert.equal(statusLabel(302), "other");
});

test("tỉ lệ Bearer chia đều theo số thứ tự người ảo", () => {
  const count = (share, n) => Array.from({ length: n }, (_, i) => usesBearer(i + 1, share)).filter(Boolean).length;
  assert.equal(count(0.2, 1000), 200);
  assert.equal(count(0.2, 20), 4);
  assert.equal(count(0, 50), 0);
  assert.equal(count(1, 50), 50);
});
