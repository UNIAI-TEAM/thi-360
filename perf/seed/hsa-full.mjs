#!/usr/bin/env node
// Dựng đề HSA phạm vi FULL cho biến thể chọn phần dồn chỉ qua API quản trị, idempotent theo mã:
// đề và lớp <exam-code>, câu Toán <exam-code>-TOAN-Q001.., câu Tiếng Anh <exam-code>-ANH-<nhãn>-<nn> đúng từng nhóm
// của phương án Tiếng Anh trong mẫu (nhãn ANH_* tạo qua danh mục nếu chưa có), tài khoản perf-<n> (2 lượt mỗi người).
// Cấu trúc ở hsa-full.exam.mjs: phần chung Toán thu nhỏ rồi phần tự chọn sau khi bắt đầu giữ nguyên mẫu.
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
import {
  CHOSEN_PART,
  FIRST_PART,
  HSA_FULL_EXAM_CODE,
  MAX_SCORE,
  POINTS_PER_QUESTION,
  TOTAL_MINUTES,
  bankPlan,
  shapeStructure,
} from "./hsa-full.exam.mjs";

const ATTEMPTS_PER_USER = 2;

// Mã danh mục hệ thống có sẵn sau migration (nhóm cây kiến thức, nhóm nhãn câu hỏi, môn, lớp 12).
const KNOWLEDGE_GROUP_ID = "00000000-0000-7000-8100-000000000009";
const QUESTION_TAG_GROUP_ID = "00000000-0000-7000-8100-000000000008";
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

async function ensureTags(admin, plan) {
  const names = new Map(plan.flatMap((q) => q.tagCodes.map((code) => [code, q.tagName])));
  for (const [code, name] of names) {
    const found = await admin.must("GET", `/admin/catalog/groups/${QUESTION_TAG_GROUP_ID}/items?${new URLSearchParams({ q: code, size: "50" })}`);
    if (found.items.some((i) => i.code === code)) continue;
    await admin.must("POST", `/admin/catalog/groups/${QUESTION_TAG_GROUP_ID}/items`, {
      headers: { "idempotency-key": randomUUID() },
      body: { code, nameVi: name, nameEn: name },
    });
  }
}

function singleChoice(seed) {
  return {
    type: "SINGLE_CHOICE",
    shuffleOptions: false,
    options: ["A", "B", "C", "D"].map((label, o) => ({ id: randomUUID(), content: `<p>Phương án ${label}</p>`, correct: o === seed % 4 })),
  };
}

/** Câu hỏi theo `plan` (xem `bankPlan`), idempotent theo mã nguồn `<exam-code>-<môn>-<key>`. */
async function ensureQuestions(admin, leafId, subjectCode, plan) {
  const sourceCode = (q) => `${EXAM_CODE}-${subjectCode}-${q.key}`;
  const existing = new Map(
    (await listAll(admin, "/admin/questions", { knowledgeIds: leafId })).map((q) => [q.sourceCode, q]),
  );
  const ready = async (id, revision) => admin.must("POST", `/admin/questions/${id}/ready`, { body: { expectedRevision: revision } });

  const missing = [];
  for (const q of plan) {
    const found = existing.get(sourceCode(q));
    if (!found) missing.push(q);
    else if (found.status !== "READY") await ready(found.id, found.revision);
  }
  await pool(missing, CONCURRENCY, async (q, i) => {
    const isSet = q.type === "QUESTION_SET";
    const passage = `<p>Ngữ liệu đo tải ${sourceCode(q)}.</p>`;
    const created = await admin.must("POST", "/admin/questions", {
      headers: { "idempotency-key": randomUUID() },
      body: {
        type: q.type,
        subjectCode,
        gradeCode: q.gradeCode,
        difficultyCode: "TH",
        points: q.points * q.size,
        knowledge: [{ nodeId: leafId, primary: true }],
        tagCodes: q.tagCodes,
        content: isSet ? passage : `<p>Câu đo tải ${sourceCode(q)}.</p>`,
        solution: `<p>Lời giải ${sourceCode(q)}.</p>`,
        commonMistakes: [],
        attachmentIds: [],
        body: isSet
          ? {
              type: "QUESTION_SET",
              passage,
              blankNumberStart: 1,
              children: Array.from({ length: q.size }, (_, c) => ({
                type: q.childType,
                content: `<p>Câu con ${c + 1}.</p>`,
                body: singleChoice(c),
                points: q.points,
                knowledgeItemIds: [leafId],
              })),
            }
          : singleChoice(i),
        sourceCode: sourceCode(q),
      },
    });
    await ready(created.summary.id, created.summary.revision);
  });
}

async function ensureExam(admin) {
  const exam = (await listAll(admin, "/admin/exams", { q: EXAM_CODE })).find((e) => e.code === EXAM_CODE);
  if (exam) return exam.id;
  const created = await admin.must("POST", "/admin/exams", {
    headers: { "idempotency-key": randomUUID() },
    body: { kind: "HSA", scope: "FULL", buildMode: "STANDARD", code: EXAM_CODE, name: `Đề đo tải ${EXAM_CODE}`, maxScore: MAX_SCORE },
  }, [201]);
  return created.id;
}

async function publish(admin, examId, parts, examQuotas, structureRevision) {
  await admin.must("PUT", `/admin/exams/${examId}/structure`, {
    body: { parts, examQuotas, expectedRevision: structureRevision },
  });
  let detail = await admin.must("GET", `/admin/exams/${examId}`);
  await admin.must("PATCH", `/admin/exams/${examId}`, {
    body: { maxScore: MAX_SCORE, durationMinutes: TOTAL_MINUTES, expectedRevision: detail.revision },
  });

  const listing = await admin.must("GET", `/admin/exams/${examId}/listing`);
  await admin.must("PUT", `/admin/exams/${examId}/listing`, {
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

  const check = await admin.must("POST", `/admin/exams/${examId}/check`, { body: {} }, [200]);
  const pathIds = (check.paths ?? []).filter((p) => p.result === "VALID").map((p) => p.pathId);
  if (check.status !== "VALID" || pathIds.length === 0) throw new Error(`kiểm đề không đạt: ${JSON.stringify(check).slice(0, 600)}`);
  detail = await admin.must("GET", `/admin/exams/${examId}`);
  await admin.must("POST", `/admin/exams/${examId}/publish`, {
    headers: { "idempotency-key": randomUUID() },
    body: { pathIds, note: "Dữ liệu đo tải", expectedRevision: detail.revision },
  });
}

const admin = new Session(BASE_URL);
await admin.login("platform", secrets.THI360_PLATFORM_PASSWORD);
await ensureHsaProfile(admin);
const leafIds = {
  first: await ensureKnowledgeLeaf(admin, FIRST_PART.subjectCode),
  chosen: await ensureKnowledgeLeaf(admin, CHOSEN_PART.subjectCode),
};
const examId = await ensureExam(admin);
const structure = await admin.must("GET", `/admin/exams/${examId}/structure`);
const parts = shapeStructure(structure.parts, leafIds.first);
const englishPlan = bankPlan(parts[1].options[0]);
const mathPlan = Array.from({ length: FIRST_PART.questions }, (_, i) => ({
  key: `Q${String(i + 1).padStart(3, "0")}`,
  type: "SINGLE_CHOICE",
  tagCodes: [],
  size: 1,
  childType: null,
  points: POINTS_PER_QUESTION,
  gradeCode: "G12",
}));
await ensureQuestions(admin, leafIds.first, FIRST_PART.subjectCode, mathPlan);
await ensureTags(admin, englishPlan);
await ensureQuestions(admin, leafIds.chosen, CHOSEN_PART.subjectCode, englishPlan);
if ((await admin.must("GET", `/admin/exams/${examId}`)).status !== "PUBLISHED") {
  await publish(admin, examId, parts, structure.examQuotas ?? [], structure.revision);
}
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
  englishByTag: Object.fromEntries(
    await Promise.all(
      [...new Set(englishPlan.flatMap((q) => q.tagCodes))].map(async (tag) => [
        tag,
        await totalItems(admin, "/admin/questions", { knowledgeIds: leafIds.chosen, tagCodes: tag }),
      ]),
    ),
  ),
  perfUsers: await totalItems(admin, "/admin/users", { q: "perf-" }),
  classMembers: await totalItems(admin, `/admin/classes/${classId}/members`, {}),
  firstUserAttemptsLeft: card.attemptsLeft,
  afterStartChoices: afterStart.map((c) => ({ ord: c.ord, options: c.options.map((o) => o.code) })),
}));
