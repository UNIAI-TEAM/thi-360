#!/usr/bin/env node
// Dựng dữ liệu của buổi thi chuẩn chỉ qua API quản trị (AC-5), idempotent theo mã:
// tài khoản perf-<n>, đề <exam-code>, lớp <exam-code>, câu hỏi <exam-code>-Q001..Q040.
//   node perf/seed/seed.mjs --users 1000 [--base-url http://127.0.0.1:18361] [--exam-code PERF-STD]
// Mật khẩu đọc từ biến môi trường hoặc perf/stack/.env.perf, không in ra.
import { parseArgs } from "node:util";
import { randomUUID } from "node:crypto";
import { allowedHostsFrom, assertAllowedBaseUrl } from "../k6/guard.mjs";
import { DEFAULT_EXAM_CODE, username } from "../k6/config.mjs";
import { makeMp3, makePng } from "./media.mjs";
import {
  Session,
  ensureClassAssignment,
  ensureHsaProfile,
  ensureUsers,
  listAll,
  loadSecrets,
  pool,
  totalItems,
  uploadAsset,
} from "./lib/admin.mjs";

const QUESTION_COUNT = 40;
const IMAGE_COUNT = 20;
const AUDIO_QUESTION_INDEX = IMAGE_COUNT;
const AUDIO_SECONDS = 180;
const DURATION_MINUTES = 15;
const ATTEMPTS_PER_USER = 2;

// Mã danh mục hệ thống có sẵn sau migration (nhóm cây kiến thức, môn Toán, lớp 12).
const KNOWLEDGE_GROUP_ID = "00000000-0000-7000-8100-000000000009";
const SUBJECT_TOAN_ID = "00000000-0000-7000-8200-000000000201";
const GRADE_G12_ID = "00000000-0000-7000-8200-000000000303";

const { values: args } = parseArgs({
  options: {
    users: { type: "string", default: "50" },
    "base-url": { type: "string", default: "http://127.0.0.1:18361" },
    "exam-code": { type: "string", default: DEFAULT_EXAM_CODE },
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

async function ensureKnowledgeLeaf(admin) {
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
  const chapter = await ensure(`${EXAM_CODE}-C`, `Đo tải ${EXAM_CODE} chương`, null, [SUBJECT_TOAN_ID, GRADE_G12_ID]);
  const lesson = await ensure(`${EXAM_CODE}-L`, `Đo tải ${EXAM_CODE} bài`, chapter, null);
  return ensure(`${EXAM_CODE}-K`, `Đo tải ${EXAM_CODE} kiến thức`, lesson, null);
}

async function ensureQuestions(admin, leafId) {
  const sourceCode = (i) => `${EXAM_CODE}-Q${String(i + 1).padStart(3, "0")}`;
  const existing = new Map(
    (await listAll(admin, "/admin/questions", { knowledgeIds: leafId })).map((q) => [q.sourceCode, q]),
  );
  const ready = async (id, revision) => admin.must("POST", `/admin/questions/${id}/ready`, { body: { expectedRevision: revision } });

  const missing = [];
  for (let i = 0; i < QUESTION_COUNT; i++) {
    const q = existing.get(sourceCode(i));
    if (!q) missing.push(i);
    else if (q.status !== "READY") await ready(q.id, q.revision);
  }
  if (missing.length === 0) return;

  const assetFor = new Map();
  await pool(missing.filter((i) => i < IMAGE_COUNT), CONCURRENCY, async (i) => {
    assetFor.set(i, await uploadAsset(admin, "IMAGE", makePng(i), "image/png", `${sourceCode(i)}.png`));
  });
  if (missing.includes(AUDIO_QUESTION_INDEX)) {
    assetFor.set(AUDIO_QUESTION_INDEX, await uploadAsset(admin, "ATTACHMENT", makeMp3(AUDIO_SECONDS), "audio/mpeg", `${sourceCode(AUDIO_QUESTION_INDEX)}.mp3`));
  }

  await pool(missing, CONCURRENCY, async (i) => {
    const image = i < IMAGE_COUNT ? `<p><img data-asset-id="${assetFor.get(i)}"></p>` : "";
    const created = await admin.must("POST", "/admin/questions", {
      headers: { "idempotency-key": randomUUID() },
      body: {
        type: "SINGLE_CHOICE",
        subjectCode: "TOAN",
        gradeCode: "G12",
        difficultyCode: "TH",
        points: 1,
        knowledge: [{ nodeId: leafId, primary: true }],
        tagCodes: [],
        content: `<p>Câu đo tải số ${i + 1}.</p>${image}`,
        solution: `<p>Lời giải câu ${i + 1}.</p>`,
        commonMistakes: [],
        attachmentIds: i === AUDIO_QUESTION_INDEX ? [assetFor.get(i)] : [],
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

async function ensurePublishedExam(admin, leafId) {
  let exam = (await listAll(admin, "/admin/exams", { q: EXAM_CODE })).find((e) => e.code === EXAM_CODE);
  if (!exam) {
    exam = await admin.must("POST", "/admin/exams", {
      headers: { "idempotency-key": randomUUID() },
      body: { kind: "HSA", scope: "SUBJECT", subjectCode: "TOAN", buildMode: "REVIEW", code: EXAM_CODE, name: `Đề đo tải ${EXAM_CODE}` },
    }, [201]);
  }
  let detail = await admin.must("GET", `/admin/exams/${exam.id}`);
  if (detail.status === "PUBLISHED") return exam.id;

  const structure = await admin.must("GET", `/admin/exams/${exam.id}/structure`);
  const [part] = structure.parts;
  const [section] = part.sections;
  const [block] = section.blocks;
  part.durationMinutes = DURATION_MINUTES;
  part.questionCount = QUESTION_COUNT;
  section.questionCount = QUESTION_COUNT;
  Object.assign(block, {
    questionType: "SINGLE_CHOICE",
    questionCount: QUESTION_COUNT,
    requiredPointsPerQuestion: 1,
    knowledgeScope: { nodeIds: [leafId], competencyCodes: [] },
  });
  await admin.must("PUT", `/admin/exams/${exam.id}/structure`, {
    body: { parts: [part], examQuotas: structure.examQuotas ?? [], expectedRevision: structure.revision },
  });

  const listing = await admin.must("GET", `/admin/exams/${exam.id}/listing`);
  await admin.must("PUT", `/admin/exams/${exam.id}/listing`, {
    body: {
      expectedRevision: listing.revision,
      summary: "Đề đo tải: 40 câu trắc nghiệm, 15 phút.",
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
const leafId = await ensureKnowledgeLeaf(admin);
await ensureQuestions(admin, leafId);
await ensureHsaProfile(admin);
const examId = await ensurePublishedExam(admin, leafId);
const userIds = await ensureUsers(admin, { users: USERS, password: secrets.PERF_USER_PASSWORD, concurrency: CONCURRENCY });
const classId = await ensureClassAssignment(admin, { classCode: CLASS_CODE, examId, userIds, attemptsGranted: ATTEMPTS_PER_USER });

const student = new Session(BASE_URL);
await student.login(username(1), secrets.PERF_USER_PASSWORD);
const card = (await student.must("GET", "/me/exams")).items.find((c) => c.code === EXAM_CODE);
if (!card?.entitlementId) throw new Error(`${username(1)} không thấy quyền dùng đề ${EXAM_CODE}`);

console.log(JSON.stringify({
  examCode: EXAM_CODE,
  exams: (await listAll(admin, "/admin/exams", { q: EXAM_CODE })).filter((e) => e.code === EXAM_CODE).length,
  questions: await totalItems(admin, "/admin/questions", { knowledgeIds: leafId }),
  perfUsers: await totalItems(admin, "/admin/users", { q: "perf-" }),
  classMembers: await totalItems(admin, `/admin/classes/${classId}/members`, {}),
  firstUserAttemptsLeft: card.attemptsLeft,
}));
