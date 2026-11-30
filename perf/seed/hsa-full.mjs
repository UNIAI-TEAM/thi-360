#!/usr/bin/env node
// Dựng đề HSA phạm vi FULL cho biến thể chọn phần dồn chỉ qua API quản trị, idempotent theo mã:
// đề và lớp <exam-code>, câu hỏi <exam-code>-<môn>-Q001.., tài khoản perf-<n> (2 lượt mỗi người).
// Cấu trúc ở hsa-full.exam.mjs: phần chung Toán rồi phần tự chọn sau khi bắt đầu (Tiếng Anh).
//   node perf/seed/hsa-full.mjs --users 1000 [--base-url http://127.0.0.1:18361] [--exam-code PERF-HSA-FULL]
// Mật khẩu đọc từ biến môi trường hoặc perf/stack/.env.perf, không in ra.
import { parseArgs } from "node:util";
import { randomUUID } from "node:crypto";
import { allowedHostsFrom, assertAllowedBaseUrl } from "../k6/guard.mjs";
import { username } from "../k6/config.mjs";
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
import { CHOSEN_PART, FIRST_PART, HSA_FULL_EXAM_CODE, MAX_SCORE, TOTAL_MINUTES, shapeStructure } from "./hsa-full.exam.mjs";

const ATTEMPTS_PER_USER = 2;

// Mã danh mục hệ thống có sẵn sau migration (nhóm cây kiến thức, môn, lớp 12).
const KNOWLEDGE_GROUP_ID = "00000000-0000-7000-8100-000000000009";
const SUBJECT_IDS = { TOAN: "00000000-0000-7000-8200-000000000201", ANH: "00000000-0000-7000-8200-000000000203" };
const GRADE_G12_ID = "00000000-0000-7000-8200-000000000303";

const { values: args } = parseArgs({
  options: {
    users: { type: "string", default: "50" },
    "base-url": { type: "string", default: "http://127.0.0.1:18361" },
    "exam-code": { type: "string", default: HSA_FULL_EXAM_CODE },
    concurrency: { type: "string", default: "8" },
  },
});

const USERS = Number(args.users);
const CONCURRENCY = Number(args.concurrency);
if (!Number.isInteger(USERS) || USERS < 1) throw new Error(`--users phải là số nguyên >= 1, nhận "${args.users}"`);
if (!Number.isInteger(CONCURRENCY) || CONCURRENCY < 1) throw new Error(`--concurrency không hợp lệ: "${args.concurrency}"`);
const BASE_URL = args["base-url"].replace(/\/+$/, "");
assertAllowedBaseUrl(BASE_URL, allowedHostsFrom(process.env.PERF_ALLOWED_HOSTS));
const EXAM_CODE = args["exam-code"];
const CLASS_CODE = EXAM_CODE;

const secrets = loadSecrets();

async function ensureKnowledgeLeaf(admin, subjectCode) {
  const prefix = `${EXAM_CODE}-${subjectCode}`;
  const ensure = async (code, name, parentId, refItemIds) => {
    const found = await admin.must("GET", `/admin/catalog/groups/${KNOWLEDGE_GROUP_ID}/items?${new URLSearchParams({ q: code, size: "50" })}`);
    const hit = found.items.find((i) => i.code === code);
    if (hit) return hit.id;
    const created = await admin.must("POST", `/admin/catalog/groups/${KNOWLEDGE_GROUP_ID}/items`, {
      headers: { "idempotency-key": randomUUID() },
      body: { code, nameVi: name, nameEn: name, ...(parentId ? { parentId } : {}), ...(refItemIds ? { refItemIds } : {}) },
    });
    return created.id;
  };
  const chapter = await ensure(`${prefix}-C`, `Đo tải ${prefix} chương`, null, [SUBJECT_IDS[subjectCode], GRADE_G12_ID]);
  const lesson = await ensure(`${prefix}-L`, `Đo tải ${prefix} bài`, chapter, null);
  return ensure(`${prefix}-K`, `Đo tải ${prefix} kiến thức`, lesson, null);
}

async function ensureQuestions(admin, leafId, { subjectCode, questions }) {
  const sourceCode = (i) => `${EXAM_CODE}-${subjectCode}-Q${String(i + 1).padStart(3, "0")}`;
  const existing = new Map(
    (await listAll(admin, "/admin/questions", { knowledgeIds: leafId })).map((q) => [q.sourceCode, q]),
  );
  const ready = async (id, revision) => admin.must("POST", `/admin/questions/${id}/ready`, { body: { expectedRevision: revision } });

  const missing = [];
  for (let i = 0; i < questions; i++) {
    const q = existing.get(sourceCode(i));
    if (!q) missing.push(i);
    else if (q.status !== "READY") await ready(q.id, q.revision);
  }
  await pool(missing, CONCURRENCY, async (i) => {
    const created = await admin.must("POST", "/admin/questions", {
      headers: { "idempotency-key": randomUUID() },
      body: {
        type: "SINGLE_CHOICE",
        subjectCode,
        gradeCode: "G12",
        difficultyCode: "TH",
        points: 1,
        knowledge: [{ nodeId: leafId, primary: true }],
        tagCodes: [],
        content: `<p>Câu đo tải ${subjectCode} số ${i + 1}.</p>`,
        solution: `<p>Lời giải câu ${i + 1}.</p>`,
        commonMistakes: [],
        attachmentIds: [],
        body: {
          type: "SINGLE_CHOICE",
          shuffleOptions: false,
          options: ["A", "B", "C", "D"].map((label, o) => ({ id: randomUUID(), content: `<p>Phương án ${label}</p>`, correct: o === i % 4 })),
        },
        sourceCode: sourceCode(i),
      },
    });
    await ready(created.summary.id, created.summary.revision);
  });
}

async function ensurePublishedExam(admin, leafIds) {
  let exam = (await listAll(admin, "/admin/exams", { q: EXAM_CODE })).find((e) => e.code === EXAM_CODE);
  if (!exam) {
    exam = await admin.must("POST", "/admin/exams", {
      headers: { "idempotency-key": randomUUID() },
      body: { kind: "HSA", scope: "FULL", buildMode: "STANDARD", code: EXAM_CODE, name: `Đề đo tải ${EXAM_CODE}`, maxScore: MAX_SCORE },
    }, [201]);
  }
  let detail = await admin.must("GET", `/admin/exams/${exam.id}`);
  if (detail.status === "PUBLISHED") return exam.id;

  const structure = await admin.must("GET", `/admin/exams/${exam.id}/structure`);
  await admin.must("PUT", `/admin/exams/${exam.id}/structure`, {
    body: { parts: shapeStructure(structure.parts, leafIds), examQuotas: [], expectedRevision: structure.revision },
  });
  detail = await admin.must("GET", `/admin/exams/${exam.id}`);
  await admin.must("PATCH", `/admin/exams/${exam.id}`, {
    body: { maxScore: MAX_SCORE, durationMinutes: TOTAL_MINUTES, expectedRevision: detail.revision },
  });

  const listing = await admin.must("GET", `/admin/exams/${exam.id}/listing`);
  await admin.must("PUT", `/admin/exams/${exam.id}/listing`, {
    body: {
      expectedRevision: listing.revision,
      summary: `Đề đo tải HSA đầy đủ: phần chung ${FIRST_PART.minutes} phút, phần tự chọn ${CHOSEN_PART.minutes} phút.`,
      description: "Dữ liệu của môi trường đo thi360-perf.",
      listPriceVnd: Math.max(10_000, listing.minPriceVnd ?? 0),
      attemptsGranted: ATTEMPTS_PER_USER,
      benefitAiExplanation: false,
      benefitStrengthWeakness: false,
      benefitPractice: false,
      resultView: "SCORE_AND_ANSWERS",
    },
  });

  const check = await admin.must("POST", `/admin/exams/${exam.id}/check`, { body: {} }, [200]);
  const pathIds = (check.paths ?? []).filter((p) => p.result === "VALID").map((p) => p.pathId);
  if (check.status !== "VALID" || pathIds.length === 0) throw new Error(`kiểm đề không đạt: ${JSON.stringify(check).slice(0, 600)}`);
  detail = await admin.must("GET", `/admin/exams/${exam.id}`);
  await admin.must("POST", `/admin/exams/${exam.id}/publish`, {
    headers: { "idempotency-key": randomUUID() },
    body: { pathIds, note: "Dữ liệu đo tải", expectedRevision: detail.revision },
  });
  return exam.id;
}

const admin = new Session(BASE_URL);
await admin.login("platform", secrets.THI360_PLATFORM_PASSWORD);
const leafIds = {
  first: await ensureKnowledgeLeaf(admin, FIRST_PART.subjectCode),
  chosen: await ensureKnowledgeLeaf(admin, CHOSEN_PART.subjectCode),
};
await ensureQuestions(admin, leafIds.first, FIRST_PART);
await ensureQuestions(admin, leafIds.chosen, CHOSEN_PART);
await ensureHsaProfile(admin);
const examId = await ensurePublishedExam(admin, leafIds);
const userIds = await ensureUsers(admin, { users: USERS, password: secrets.PERF_USER_PASSWORD, concurrency: CONCURRENCY });
const classId = await ensureClassAssignment(admin, { classCode: CLASS_CODE, examId, userIds, attemptsGranted: ATTEMPTS_PER_USER });

const student = new Session(BASE_URL);
await student.login(username(1), secrets.PERF_USER_PASSWORD);
const card = (await student.must("GET", "/me/exams")).items.find((c) => c.code === EXAM_CODE);
if (!card?.entitlementId) throw new Error(`${username(1)} không thấy quyền dùng đề ${EXAM_CODE}`);
const prepare = await student.must("GET", `/me/entitlements/${card.entitlementId}/prepare`);
const afterStart = prepare.afterStartChoices ?? [];
if (!afterStart.some((c) => c.options?.some((o) => o.code === CHOSEN_PART.optionCode))) {
  throw new Error(`đề ${EXAM_CODE} không có phần tự chọn sau khi bắt đầu với phương án ${CHOSEN_PART.optionCode}`);
}

console.log(JSON.stringify({
  examCode: EXAM_CODE,
  exams: (await listAll(admin, "/admin/exams", { q: EXAM_CODE })).filter((e) => e.code === EXAM_CODE).length,
  questions: {
    [FIRST_PART.subjectCode]: await totalItems(admin, "/admin/questions", { knowledgeIds: leafIds.first }),
    [CHOSEN_PART.subjectCode]: await totalItems(admin, "/admin/questions", { knowledgeIds: leafIds.chosen }),
  },
  perfUsers: await totalItems(admin, "/admin/users", { q: "perf-" }),
  classMembers: await totalItems(admin, `/admin/classes/${classId}/members`, {}),
  firstUserAttemptsLeft: card.attemptsLeft,
  afterStartChoices: afterStart.map((c) => ({ ord: c.ord, options: c.options.map((o) => o.code) })),
}));
