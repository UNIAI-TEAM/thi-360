#!/usr/bin/env node
// Dựng dữ liệu cố định cho bộ đo SSE (hops, hops-proxy, latency, load-it-doi, load-don-ghi) qua API quản trị.
// Idempotent theo mã; kiểm số seed đầu ca và in JSON tóm tắt (không in mật khẩu/khóa).
import { randomUUID } from "node:crypto";
import { parseArgs } from "node:util";
import { username } from "../k6/config.mjs";
import { allowedHostsFrom, assertAllowedBaseUrl } from "../k6/guard.mjs";
import { loadAndValidateScenarios } from "../realtime/validate-scenarios.mjs";
import {
  Session,
  ensureClassAssignment,
  ensureHsaProfile,
  ensureUsers,
  listAll,
  loadSecrets,
  pool,
  totalItems,
} from "./lib/admin.mjs";

const KNOWLEDGE_GROUP_ID = "00000000-0000-7000-8100-000000000009";
const SUBJECT_TOAN_ID = "00000000-0000-7000-8200-000000000201";
const GRADE_G12_ID = "00000000-0000-7000-8200-000000000303";
const EXAM_CODE = "PERF-RT";
const ESSAY_EXAM_CODE = "PERF-RT-ESSAY";

const CASE_PRESETS = {
  "hops-proxy": { students: 4, pushDevices: 0, essayExam: false },
  hops: { students: 4, pushDevices: 0, essayExam: false },
  latency: { students: 10_000, pushDevices: 10, essayExam: true },
  "load-it-doi": { students: 250, pushDevices: 5, essayExam: true },
  "load-don-ghi": { students: 250, pushDevices: 5, essayExam: true },
};

const { values: args } = parseArgs({
  options: {
    case: { type: "string", default: "hops" },
    "base-url": { type: "string", default: "http://127.0.0.1:18361" },
    students: { type: "string" },
    concurrency: { type: "string", default: "12" },
  },
});

const CASE = args.case;
if (!Object.hasOwn(CASE_PRESETS, CASE)) {
  throw new Error(`--case không hợp lệ: "${CASE}" (hợp lệ: ${Object.keys(CASE_PRESETS).join(", ")})`);
}

loadAndValidateScenarios();

const BASE_URL = args["base-url"].replace(/\/+$/, "");
assertAllowedBaseUrl(BASE_URL, allowedHostsFrom(process.env.PERF_ALLOWED_HOSTS));
const CONCURRENCY = Number(args.concurrency);
if (!Number.isInteger(CONCURRENCY) || CONCURRENCY < 1) {
  throw new Error(`--concurrency không hợp lệ: "${args.concurrency}"`);
}
const preset = CASE_PRESETS[CASE];
const studentCount = args.students ? Number(args.students) : preset.students;
if (!Number.isInteger(studentCount) || studentCount < 1) {
  throw new Error(`--students không hợp lệ: "${args.students}"`);
}

const secrets = loadSecrets();

async function ensureKnowledgeLeaf(admin, prefix) {
  const ensure = async (code, name, parentId, refItemIds) => {
    const found = await admin.must(
      "GET",
      `/admin/catalog/groups/${KNOWLEDGE_GROUP_ID}/items?${new URLSearchParams({ q: code, size: "50" })}`,
    );
    const hit = found.items.find((i) => i.code === code);
    if (hit) return hit.id;
    const created = await admin.must("POST", `/admin/catalog/groups/${KNOWLEDGE_GROUP_ID}/items`, {
      headers: { "idempotency-key": randomUUID() },
      body: {
        code,
        nameVi: name,
        nameEn: name,
        ...(parentId ? { parentId } : {}),
        ...(refItemIds ? { refItemIds } : {}),
      },
    });
    return created.id;
  };
  const chapter = await ensure(`${prefix}-C`, `Đo realtime ${prefix} chương`, null, [SUBJECT_TOAN_ID, GRADE_G12_ID]);
  const lesson = await ensure(`${prefix}-L`, `Đo realtime ${prefix} bài`, chapter, null);
  return ensure(`${prefix}-K`, `Đo realtime ${prefix} kiến thức`, lesson, null);
}

async function ensureEssayExam(admin, leafId) {
  const sourceCode = `${ESSAY_EXAM_CODE}-Q001`;
  const existingQ = (await listAll(admin, "/admin/questions", { knowledgeIds: leafId })).find(
    (q) => q.sourceCode === sourceCode,
  );
  if (!existingQ) {
    const created = await admin.must("POST", "/admin/questions", {
      headers: { "idempotency-key": randomUUID() },
      body: {
        type: "ESSAY",
        subjectCode: "TOAN",
        gradeCode: "G12",
        difficultyCode: "TH",
        points: 10,
        knowledge: [{ nodeId: leafId, primary: true }],
        tagCodes: [],
        content: "<p>Câu tự luận đo thời gian thực.</p>",
        solution: "<p>Hướng dẫn chấm mẫu.</p>",
        commonMistakes: [],
        attachmentIds: [],
        body: { type: "ESSAY", allowText: true, allowImage: false, rubric: "<p>Đạt yêu cầu: 10 điểm.</p>" },
        sourceCode,
      },
    });
    await admin.must("POST", `/admin/questions/${created.summary.id}/ready`, {
      body: { expectedRevision: created.summary.revision },
    });
  } else if (existingQ.status !== "READY") {
    await admin.must("POST", `/admin/questions/${existingQ.id}/ready`, {
      body: { expectedRevision: existingQ.revision },
    });
  }

  let exam = (await listAll(admin, "/admin/exams", { q: ESSAY_EXAM_CODE })).find((e) => e.code === ESSAY_EXAM_CODE);
  if (!exam) {
    exam = await admin.must(
      "POST",
      "/admin/exams",
      {
        headers: { "idempotency-key": randomUUID() },
        body: {
          kind: "HSA",
          scope: "SUBJECT",
          subjectCode: "TOAN",
          buildMode: "REVIEW",
          code: ESSAY_EXAM_CODE,
          name: `Đề tự luận đo realtime ${ESSAY_EXAM_CODE}`,
        },
      },
      [201],
    );
  }
  let detail = await admin.must("GET", `/admin/exams/${exam.id}`);
  if (detail.status === "PUBLISHED") return exam.id;

  const structure = await admin.must("GET", `/admin/exams/${exam.id}/structure`);
  const [part] = structure.parts;
  const [section] = part.sections;
  const [block] = section.blocks;
  part.durationMinutes = 15;
  part.questionCount = 1;
  section.questionCount = 1;
  Object.assign(block, {
    questionType: "ESSAY",
    questionCount: 1,
    requiredPointsPerQuestion: 10,
    knowledgeScope: { nodeIds: [leafId], competencyCodes: [] },
  });
  await admin.must("PUT", `/admin/exams/${exam.id}/structure`, {
    body: { parts: [part], examQuotas: structure.examQuotas ?? [], expectedRevision: structure.revision },
  });
  const listing = await admin.must("GET", `/admin/exams/${exam.id}/listing`);
  await admin.must("PUT", `/admin/exams/${exam.id}/listing`, {
    body: {
      expectedRevision: listing.revision,
      summary: "Đề tự luận đo độ trễ realtime.",
      description: "Dữ liệu đo thi360-perf.",
      listPriceVnd: Math.max(10_000, listing.minPriceVnd ?? 0),
      attemptsGranted: 5,
      benefitAiExplanation: false,
      benefitStrengthWeakness: false,
    },
  });
  const check = await admin.must("POST", `/admin/exams/${exam.id}/check`, { body: {} }, [200]);
  const pathIds = (check.paths ?? []).filter((p) => p.result === "VALID").map((p) => p.pathId);
  if (check.status !== "VALID" || pathIds.length === 0) {
    throw new Error(`kiểm đề tự luận không đạt: ${JSON.stringify(check).slice(0, 600)}`);
  }
  detail = await admin.must("GET", `/admin/exams/${exam.id}`);
  await admin.must("POST", `/admin/exams/${exam.id}/publish`, {
    headers: { "idempotency-key": randomUUID() },
    body: { pathIds, note: "Dữ liệu đo realtime", expectedRevision: detail.revision },
  });
  return exam.id;
}

async function ensurePushDevices(count) {
  let registered = 0;
  await pool(Array.from({ length: count }, (_, i) => i + 1), Math.min(CONCURRENCY, 8), async (idx) => {
    const res = await fetch(`${BASE_URL}/api/v1/auth/mobile/login`, {
      method: "POST",
      headers: { "content-type": "application/json" },
      body: JSON.stringify({ identifier: username(idx), password: secrets.PERF_USER_PASSWORD }),
    });
    if (!res.ok) return;
    const data = await res.json();
    const token = data.accessToken;
    if (!token) return;
    const installId = `00000000-0000-7000-8900-${String(idx).padStart(12, "0")}`;
    const reg = await fetch(`${BASE_URL}/api/v1/me/push-devices/${installId}`, {
      method: "PUT",
      headers: {
        authorization: `Bearer ${token}`,
        "content-type": "application/json",
      },
      body: JSON.stringify({
        sequence: 1,
        platform: "ANDROID",
        token: `perf-fcm-token-${idx}-${"a".repeat(24)}`,
        appVersion: "1.0.1",
        appLocale: "vi",
      }),
    });
    if (reg.ok) registered += 1;
  });
  return registered;
}

const admin = new Session(BASE_URL);
await admin.login("platform", secrets.THI360_PLATFORM_PASSWORD);

const userIds = await ensureUsers(admin, {
  users: studentCount,
  password: secrets.PERF_USER_PASSWORD,
  concurrency: CONCURRENCY,
});

let essayExamId = null;
if (preset.essayExam) {
  await ensureHsaProfile(admin);
  const leafId = await ensureKnowledgeLeaf(admin, EXAM_CODE);
  essayExamId = await ensureEssayExam(admin, leafId);
  await ensureClassAssignment(admin, {
    classCode: ESSAY_EXAM_CODE,
    examId: essayExamId,
    userIds: userIds.slice(0, Math.min(250, userIds.length)),
    attemptsGranted: 5,
  });
}

const pushDevices = preset.pushDevices > 0 ? await ensurePushDevices(preset.pushDevices) : 0;

// Kiểm số seed đầu ca (QC-5 a).
const actualPerfUsers = await totalItems(admin, "/admin/users", { q: "perf-" });
if (actualPerfUsers < studentCount) {
  throw new Error(`số tài khoản seed thiếu: cần >= ${studentCount}, thực tế ${actualPerfUsers}`);
}
if (preset.pushDevices > 0 && pushDevices < 1) {
  throw new Error("điều kiện đầu ĐT 23 chuông thiếu: cần ít nhất 1 thiết bị push hợp lệ");
}

console.log(
  JSON.stringify({
    case: CASE,
    studentsRequested: studentCount,
    perfUsers: actualPerfUsers,
    sampleAccountIds: userIds.slice(0, 4),
    essayExamId,
    pushDevices,
  }),
);
