#!/usr/bin/env node
// Kiểm định perf/realtime/scenarios.json khớp đúng điều kiện ĐT 23 (AC-2) và ĐT 24 (AC-3).
import { readFileSync } from "node:fs";
import { dirname, resolve } from "node:path";
import { fileURLToPath } from "node:url";

const EXPECTED_LATENCY_GROUPS = [
  { kind: "learner.bell", count: 1000, p95LimitMs: 3000, expectedSamples: 1000 },
  { kind: "attempt", count: 200, p95LimitMs: 3000, expectedSamples: 200 },
  { kind: "desk.tickets", count: 10, p95LimitMs: 8000, expectedSamples: 500 },
  { kind: "ops.queues", count: 5, p95LimitMs: 18000, expectedSamples: 100 },
  { kind: "audit.feed", count: 5, p95LimitMs: 18000, expectedSamples: 100 },
];

const EXPECTED_LOAD_GROUPS = {
  "student-home-bell-closed": 100,
  "student-home-bell-open": 10,
  "student-grading": 50,
  "student-prepare": 30,
  "student-checkout": 20,
  "student-support-thread": 20,
  "student-ai-review": 20,
  "staff-desk-tickets": 10,
  "staff-ops-queues": 5,
  "staff-audit-feed": 5,
};

function checkSpacing(ops, label, predicate, errors) {
  for (let i = 1; i < ops.length; i += 1) {
    const gap = ops[i].at - ops[i - 1].at;
    if (!predicate(gap)) {
      errors.push(`${label}: khoảng cách giữa thao tác ${i - 1} và ${i} là ${gap}s không đạt yêu cầu`);
    }
  }
}

export function validateScenarios(data) {
  const errors = [];
  if (!data || typeof data !== "object") {
    return { ok: false, errors: ["scenarios.json phải là đối tượng JSON"] };
  }

  const lat = data.latency;
  if (!lat || typeof lat !== "object") {
    errors.push("thiếu mục latency");
  } else {
    if (lat.durationMin !== 5) errors.push(`latency.durationMin phải là 5, nhận ${lat.durationMin}`);
    const byKind = new Map((lat.groups ?? []).map((g) => [g.kind, g]));
    for (const exp of EXPECTED_LATENCY_GROUPS) {
      const g = byKind.get(exp.kind);
      if (!g) {
        errors.push(`latency thiếu nhóm ${exp.kind}`);
        continue;
      }
      if (g.count !== exp.count) errors.push(`latency nhóm ${exp.kind}: count phải là ${exp.count}, nhận ${g.count}`);
      if (g.p95LimitMs !== exp.p95LimitMs) errors.push(`latency nhóm ${exp.kind}: p95LimitMs phải là ${exp.p95LimitMs}, nhận ${g.p95LimitMs}`);
      if (g.expectedSamples !== exp.expectedSamples) errors.push(`latency nhóm ${exp.kind}: expectedSamples phải là ${exp.expectedSamples}, nhận ${g.expectedSamples}`);
      if (typeof g.screen !== "string" || !g.screen) errors.push(`latency nhóm ${exp.kind}: thiếu screen`);
    }

    const bell = byKind.get("learner.bell");
    if (bell) {
      if (bell.announcementAudience !== 10000) errors.push(`learner.bell.announcementAudience phải là 10000, nhận ${bell.announcementAudience}`);
      if (!(bell.minPushDevices > 0)) errors.push(`learner.bell.minPushDevices phải > 0, nhận ${bell.minPushDevices}`);
    }
    const attempt = byKind.get("attempt");
    if (attempt && attempt.pauseWorkerUntilAllGrading !== true) {
      errors.push("attempt.pauseWorkerUntilAllGrading phải là true (worker tạm dừng tới khi cả 200 trang hiện GRADING)");
    }
    const desk = byKind.get("desk.tickets");
    if (desk) {
      if (desk.pageSize !== 20) errors.push(`desk.tickets.pageSize phải là 20, nhận ${desk.pageSize}`);
      if (desk.defaultFilter !== true) errors.push("desk.tickets.defaultFilter phải là true");
    }

    const ops = Array.isArray(lat.operations) ? lat.operations : [];
    const deskOps = ops.filter((o) => o.topic === "desk.tickets");
    if (deskOps.length !== 50) {
      errors.push(`desk.tickets phải có đúng 50 thao tác tạo phiếu, nhận ${deskOps.length}`);
    } else {
      checkSpacing(deskOps, "desk.tickets", (gap) => gap === 6, errors);
      if (deskOps[deskOps.length - 1].at >= 300) {
        errors.push(`desk.tickets phải nằm trọn trong 5 phút (< 300s), cuối cùng là ${deskOps[deskOps.length - 1].at}s`);
      }
    }

    for (const topic of ["ops.queues", "audit.feed"]) {
      const topicOps = ops.filter((o) => o.topic === topic);
      if (topicOps.length !== 20) {
        errors.push(`${topic} phải có đúng 20 lần ghi, nhận ${topicOps.length}`);
      } else {
        checkSpacing(topicOps, topic, (gap) => gap > 15, errors);
        if (topicOps.some((o) => o.changesDisplay !== true)) {
          errors.push(`${topic}: mọi lần ghi phải đặt changesDisplay = true`);
        }
      }
    }

    const bursts = new Map((lat.coalesceBursts ?? []).map((b) => [b.topic, b]));
    for (const topic of ["ops.queues", "audit.feed"]) {
      const b = bursts.get(topic);
      if (!b) {
        errors.push(`thiếu đợt gộp coalesceBursts cho ${topic}`);
        continue;
      }
      if (b.tabs !== 5) errors.push(`đợt gộp ${topic}: tabs phải là 5, nhận ${b.tabs}`);
      if (!(b.writes >= 2)) errors.push(`đợt gộp ${topic}: writes phải >= 2, nhận ${b.writes}`);
      if (!(b.withinSec > 0 && b.withinSec <= 15)) errors.push(`đợt gộp ${topic}: withinSec phải trong (0, 15], nhận ${b.withinSec}`);
      if (b.maxLatencyMs !== 18000) errors.push(`đợt gộp ${topic}: maxLatencyMs phải là 18000, nhận ${b.maxLatencyMs}`);
      if (b.finalDiffersFromInitial !== true) errors.push(`đợt gộp ${topic}: finalDiffersFromInitial phải là true`);
    }
  }

  const load = data.load;
  if (!load || typeof load !== "object") {
    errors.push("thiếu mục load");
  } else {
    const itDoi = load["it-doi"];
    const donGhi = load["don-ghi"];
    for (const [key, sc] of [["it-doi", itDoi], ["don-ghi", donGhi]]) {
      if (!sc || typeof sc !== "object") {
        errors.push(`load thiếu ca ${key}`);
        continue;
      }
      if (sc.durationMin !== 30) errors.push(`load.${key}.durationMin phải là 30, nhận ${sc.durationMin}`);
      const groups = Array.isArray(sc.groups) ? sc.groups : [];
      const seen = new Map();
      for (const g of groups) {
        seen.set(g.kind, g.count);
      }
      if (seen.size !== Object.keys(EXPECTED_LOAD_GROUPS).length) {
        errors.push(`load.${key}.groups phải có đúng ${Object.keys(EXPECTED_LOAD_GROUPS).length} nhóm, nhận ${seen.size}`);
      }
      for (const [kind, expectedCount] of Object.entries(EXPECTED_LOAD_GROUPS)) {
        if (seen.get(kind) !== expectedCount) {
          errors.push(`load.${key} nhóm ${kind}: count phải là ${expectedCount}, nhận ${seen.get(kind)}`);
        }
      }
      if (!Array.isArray(sc.transitions) || sc.transitions.length === 0) {
        errors.push(`load.${key}.transitions không được rỗng`);
      }
      if (sc.writesPerMinPerGroup !== 1 || sc.distinctKeys !== true) {
        errors.push(`load.${key}: nhịp nền phải là mỗi phút 1 lần ghi mỗi nhóm với khóa khác nhau`);
      }
      if (!Array.isArray(sc.operations) || sc.operations.length === 0) {
        errors.push(`load.${key}.operations không được rỗng`);
      }
    }

    if (itDoi && donGhi) {
      if (JSON.stringify(itDoi.transitions) !== JSON.stringify(donGhi.transitions)) {
        errors.push("load.it-doi và load.don-ghi phải dùng cùng danh sách chuyển màn (transitions)");
      }
      if (itDoi.burstTicketsIn60s !== 0 || itDoi.burstEssaysIn60s !== 0) {
        errors.push("load.it-doi không có đợt dồn phiếu hoặc chấm bài");
      }
      if (donGhi.burstTicketsIn60s !== 100 || donGhi.burstEssaysIn60s !== 50 || donGhi.burstWindowSec !== 60) {
        errors.push("load.don-ghi phải cộng đúng 100 phiếu và 50 câu chấm trong 60 giây");
      }
    }
  }

  return { ok: errors.length === 0, errors };
}

export function assertValidScenarios(data) {
  const result = validateScenarios(data);
  if (!result.ok) {
    throw new Error(`scenarios.json không hợp lệ:\n- ${result.errors.join("\n- ")}`);
  }
}

export function loadAndValidateScenarios(path) {
  const target = path ?? resolve(dirname(fileURLToPath(import.meta.url)), "scenarios.json");
  const data = JSON.parse(readFileSync(target, "utf8"));
  assertValidScenarios(data);
  return data;
}

if (process.argv[1] && resolve(process.argv[1]) === fileURLToPath(import.meta.url)) {
  const data = loadAndValidateScenarios(process.argv[2]);
  console.log(JSON.stringify({ ok: true, latency: data.latency.name, load: Object.keys(data.load) }));
}
