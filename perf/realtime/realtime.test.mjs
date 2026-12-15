import assert from "node:assert/strict";
import { execFileSync } from "node:child_process";
import { copyFileSync, mkdtempSync, readFileSync, rmSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { dirname, join, resolve } from "node:path";
import test from "node:test";
import { fileURLToPath } from "node:url";
import {
  evaluateCoalesceBurst,
  evaluateLatencyGroup,
  matchSamples,
  parsePerfMarks,
} from "./matcher.mjs";
import { assertValidScenarios, validateScenarios } from "./validate-scenarios.mjs";

const HERE = dirname(fileURLToPath(import.meta.url));
const REAL_SCENARIOS = JSON.parse(readFileSync(resolve(HERE, "scenarios.json"), "utf8"));

test("parsePerfMarks đọc đúng định dạng Redis thi360:perf:marks và từ chối dòng hỏng", () => {
  const marks = parsePerfMarks([
    '{"topic":"learner.bell","matchKey":"acc-1","commitAt":1700000001000}',
    "",
    '{"topic":"desk.tickets","matchKey":"","commitAt":1700000002500}',
  ]);
  assert.equal(marks.length, 2);
  assert.deepEqual(marks[0], { topic: "learner.bell", matchKey: "acc-1", commitAt: 1700000001000 });
  assert.deepEqual(marks[1], { topic: "desk.tickets", matchKey: "", commitAt: 1700000002500 });
  assert.throws(() => parsePerfMarks(['{"topic":"desk.tickets","matchKey":123,"commitAt":1}']));
});

test("AC-2 ghép mẫu: một phiếu có tin và tệp → một mốc desk.tickets cho đủ 10 tab", () => {
  const op = {
    id: "ticket-1",
    topic: "desk.tickets",
    action: "support.ticket.create",
    matchKey: "",
    startedAt: 10_000,
    completedAt: 10_600,
  };
  // Một giao dịch tạo phiếu kèm tin nhắn và tệp chỉ bàn giao một mốc desk.tickets (QC-1 b).
  const marks = [{ topic: "desk.tickets", matchKey: "", commitAt: 10_420 }];
  const observations = Array.from({ length: 10 }, (_, i) => ({
    operationId: "ticket-1",
    tab: `desk-${i + 1}`,
    uiAt: 11_000 + i * 50,
  }));

  const res = evaluateLatencyGroup({
    group: "desk.tickets",
    operations: [op],
    marks,
    observations,
    expectedCount: 10,
    p95LimitMs: 8000,
  });

  assert.equal(res.ok, true);
  assert.equal(res.matchedCount, 10);
  assert.equal(res.samples[0].commitAt, 10_420);
  assert.equal(res.samples[0].latencyMs, 580);
  assert.equal(res.p95, 1030);
});

test("AC-2 ghép mẫu: một lượt chấm nhiều câu → lấy mốc commit cuối trong [startedAt, completedAt]", () => {
  const op = {
    id: "attempt-1",
    topic: "attempt",
    action: "attempt.grade",
    matchKey: "student-1",
    startedAt: 20_000,
    completedAt: 25_000,
  };
  const marks = [
    { topic: "attempt", matchKey: "student-1", commitAt: 21_000 },
    { topic: "attempt", matchKey: "student-1", commitAt: 23_200 },
    { topic: "attempt", matchKey: "student-1", commitAt: 24_800 },
    // Mốc của học viên khác hoặc ngoài khoảng không được ghép.
    { topic: "attempt", matchKey: "student-2", commitAt: 24_950 },
    { topic: "attempt", matchKey: "student-1", commitAt: 26_000 },
  ];
  const { samples, failures } = matchSamples({
    operations: [op],
    marks,
    observations: [{ operationId: "attempt-1", tab: "student-1", uiAt: 25_500 }],
  });

  assert.equal(failures.length, 0);
  assert.equal(samples.length, 1);
  assert.equal(samples[0].commitAt, 24_800);
  assert.equal(samples[0].latencyMs, 700);
});

test("AC-2 ghép mẫu: lô thông báo nhiều chủ và POST trả trước lô cuối → ghép đúng từng accountId từ commit cuối", () => {
  // POST tạo announcement trả ở t=30_150ms, nhưng lô cuối hoàn tất (status SENT) ở t=34_000ms.
  const op = {
    id: "ann-10k",
    topic: "learner.bell",
    action: "announcement.send",
    startedAt: 30_000,
    completedAt: 34_000,
  };
  const marks = [
    { topic: "learner.bell", matchKey: "acc-a", commitAt: 31_100 },
    { topic: "learner.bell", matchKey: "acc-b", commitAt: 32_400 },
    { topic: "learner.bell", matchKey: "acc-c", commitAt: 33_850 },
  ];
  const observations = [
    { operationId: "ann-10k", tab: "tab-a", matchKey: "acc-a", uiAt: 31_900 },
    { operationId: "ann-10k", tab: "tab-b", matchKey: "acc-b", uiAt: 33_100 },
    { operationId: "ann-10k", tab: "tab-c", matchKey: "acc-c", uiAt: 34_650 },
  ];

  const res = evaluateLatencyGroup({
    group: "learner.bell",
    operations: [op],
    marks,
    observations,
    expectedCount: 3,
    p95LimitMs: 3000,
  });

  assert.equal(res.ok, true);
  assert.deepEqual(
    res.samples.map((s) => [s.tab, s.commitAt, s.latencyMs]),
    [
      ["tab-a", 31_100, 800],
      ["tab-b", 32_400, 700],
      ["tab-c", 33_850, 800],
    ],
  );
});

test("AC-2 ghép mẫu: audit_event chèn sau phản hồi HTTP (qua outbox) vẫn ghép đúng nhờ completedAt đọc API", () => {
  // HTTP tạo thao tác trả ở 40_100ms; outbox chèn audit_event lúc 42_300ms; harness thấy qua API lúc 42_500ms.
  const op = {
    id: "audit-1",
    topic: "audit.feed",
    action: "audit.event.write",
    matchKey: "",
    startedAt: 40_000,
    completedAt: 42_500,
  };
  const marks = [{ topic: "audit.feed", matchKey: "", commitAt: 42_300 }];
  const observations = Array.from({ length: 5 }, (_, i) => ({
    operationId: "audit-1",
    tab: `audit-${i + 1}`,
    uiAt: 43_000 + i * 100,
  }));

  const res = evaluateLatencyGroup({
    group: "audit.feed",
    operations: [op],
    marks,
    observations,
    expectedCount: 5,
    p95LimitMs: 18_000,
  });

  assert.equal(res.ok, true);
  assert.equal(res.samples[0].commitAt, 42_300);
  assert.equal(res.samples[4].latencyMs, 1100);
});

test("AC-2 ghép mẫu: hai commit trong cửa sổ gộp và assert riêng đợt gộp (5/5 tab ≤ 18s; tab giây 22 trượt)", () => {
  const burstOp = {
    id: "ops-burst",
    topic: "ops.queues",
    action: "ops.queue.burst",
    matchKey: "",
    startedAt: 50_000,
    completedAt: 56_000,
  };
  const marks = [
    { topic: "ops.queues", matchKey: "", commitAt: 51_000 },
    { topic: "ops.queues", matchKey: "", commitAt: 55_200 },
  ];

  const allFast = Array.from({ length: 5 }, (_, i) => ({
    operationId: "ops-burst",
    tab: `ops-${i + 1}`,
    uiAt: 55_200 + 14_000 + i * 500,
    reachedFinalValue: true,
  }));
  const passRes = evaluateCoalesceBurst({
    burstOp,
    marks,
    observations: allFast,
    expectedTabs: 5,
    maxLatencyMs: 18_000,
  });
  assert.equal(passRes.ok, true);
  assert.equal(passRes.commitAt, 55_200);
  assert.equal(passRes.passedTabs, 5);

  // Một tab chậm (giây 22 từ commit cuối) phải làm trượt đợt gộp dù 4 tab kia nhanh.
  const oneSlow = allFast.map((o, idx) => (idx === 4 ? { ...o, uiAt: 55_200 + 22_000 } : o));
  const failRes = evaluateCoalesceBurst({
    burstOp,
    marks,
    observations: oneSlow,
    expectedTabs: 5,
    maxLatencyMs: 18_000,
  });
  assert.equal(failRes.ok, false);
  assert.equal(failRes.passedTabs, 4);
  assert.equal(failRes.failures.some((f) => f.reason === "BURST_TAB_TOO_SLOW" && f.tab === "ops-5"), true);
});

test("AC-2 ghép mẫu: mẫu thiếu mốc, không tới UI, hoặc không ghép được thao tác đều trượt (không loại mẫu)", () => {
  const op = {
    id: "op-1",
    topic: "desk.tickets",
    action: "support.ticket.create",
    matchKey: "",
    startedAt: 60_000,
    completedAt: 61_000,
  };
  const noMark = evaluateLatencyGroup({
    group: "desk.tickets",
    operations: [op],
    marks: [{ topic: "desk.tickets", matchKey: "", commitAt: 59_000 }],
    observations: [{ operationId: "op-1", tab: "desk-1", uiAt: 61_500 }],
    expectedCount: 1,
    p95LimitMs: 8000,
  });
  assert.equal(noMark.ok, false);
  assert.equal(noMark.failures.some((f) => f.reason === "MISSING_MARK"), true);

  const missingUi = evaluateLatencyGroup({
    group: "desk.tickets",
    operations: [op],
    marks: [{ topic: "desk.tickets", matchKey: "", commitAt: 60_500 }],
    observations: [{ operationId: "op-1", tab: "desk-1", uiAt: null }],
    expectedCount: 1,
    p95LimitMs: 8000,
  });
  assert.equal(missingUi.ok, false);
  assert.equal(missingUi.failures.some((f) => f.reason === "MISSING_UI_UPDATE"), true);

  const unknownOp = matchSamples({
    operations: [op],
    marks: [{ topic: "desk.tickets", matchKey: "", commitAt: 60_500 }],
    observations: [{ operationId: "op-khong-ton-tai", tab: "desk-1", uiAt: 61_000 }],
  });
  assert.equal(unknownOp.failures.some((f) => f.reason === "UNKNOWN_OPERATION"), true);
});

test("AC-2 & AC-3 kiểm định scenarios.json thật hợp lệ và bắt mọi sai lệch ĐT 23 / ĐT 24", () => {
  assert.doesNotThrow(() => assertValidScenarios(REAL_SCENARIOS));

  const badTicketGap = structuredClone(REAL_SCENARIOS);
  const ticketOp = badTicketGap.latency.operations.find((o) => o.topic === "desk.tickets" && o.seq === 2);
  ticketOp.at = 5;
  assert.equal(validateScenarios(badTicketGap).ok, false);

  const badPageSize = structuredClone(REAL_SCENARIOS);
  badPageSize.latency.groups.find((g) => g.kind === "desk.tickets").pageSize = 30;
  assert.equal(validateScenarios(badPageSize).ok, false);

  const badDashboardGap = structuredClone(REAL_SCENARIOS);
  const opsOp = badDashboardGap.latency.operations.find((o) => o.topic === "ops.queues" && o.seq === 2);
  opsOp.at = 15; // phải > 15 giây
  assert.equal(validateScenarios(badDashboardGap).ok, false);

  const badLoadGroup = structuredClone(REAL_SCENARIOS);
  badLoadGroup.load["it-doi"].groups.find((g) => g.kind === "student-home-bell-closed").count = 99;
  assert.equal(validateScenarios(badLoadGroup).ok, false);

  const badLoadBurst = structuredClone(REAL_SCENARIOS);
  badLoadBurst.load["don-ghi"].burstTicketsIn60s = 80;
  assert.equal(validateScenarios(badLoadBurst).ok, false);

  const mismatchedTransitions = structuredClone(REAL_SCENARIOS);
  mismatchedTransitions.load["don-ghi"].transitions.pop();
  assert.equal(validateScenarios(mismatchedTransitions).ok, false);
});

test("up.sh --init-only sinh THI360_PRINCIPAL_KEY mới và bổ sung vào .env.perf cũ thiếu dòng mà không in giá trị", () => {
  const bashExe = process.platform === "win32" ? "C:/Program Files/Git/bin/bash.exe" : "bash";
  const dir = mkdtempSync(join(tmpdir(), "thi360-up-init-"));
  try {
    const upCopy = join(dir, "up.sh");
    copyFileSync(resolve(HERE, "../stack/up.sh"), upCopy);

    // 1. Tạo mới .env.perf
    const out1 = execFileSync(bashExe, [upCopy, "--init-only"], { encoding: "utf8" });
    const envPath = join(dir, ".env.perf");
    const content1 = readFileSync(envPath, "utf8");
    const lines1 = content1.split(/\r?\n/).filter((l) => l.startsWith("THI360_PRINCIPAL_KEY="));
    assert.equal(lines1.length, 1);
    const val1 = lines1[0].slice("THI360_PRINCIPAL_KEY=".length);
    assert.ok(val1.length >= 32, "khóa sinh ra phải đủ >= 32 ký tự");
    assert.equal(out1.includes(val1), false, "không được in giá trị khóa ra stdout");

    // 2. Bổ sung vào .env.perf cũ thiếu THI360_PRINCIPAL_KEY, giữ nguyên các khóa cũ
    const withoutKey = content1
      .split(/\r?\n/)
      .filter((l) => !l.startsWith("THI360_PRINCIPAL_KEY="))
      .join("\n");
    writeFileSync(envPath, withoutKey, "utf8");
    const out2 = execFileSync(bashExe, [upCopy, "--init-only"], { encoding: "utf8" });
    const content2 = readFileSync(envPath, "utf8");
    const lines2 = content2.split(/\r?\n/).filter((l) => l.startsWith("THI360_PRINCIPAL_KEY="));
    assert.equal(lines2.length, 1);
    const val2 = lines2[0].slice("THI360_PRINCIPAL_KEY=".length);
    assert.ok(val2.length >= 32);
    assert.equal(out2.includes(val2), false, "không được in giá trị khóa khi bổ sung");
  } finally {
    rmSync(dir, { recursive: true, force: true });
  }
});
