#!/usr/bin/env node
// Dựng dữ liệu của buổi thi chuẩn chỉ qua API quản trị (AC-5), idempotent theo mã:
// tài khoản perf-<n>, đề <exam-code>, lớp <exam-code>, câu hỏi <exam-code>-Q001..Q040.
//   node perf/seed/seed.mjs --users 1000 [--base-url http://127.0.0.1:18361] [--exam-code PERF-STD]
// Mật khẩu đọc từ biến môi trường hoặc perf/stack/.env.perf, không in ra.
import { parseArgs } from "node:util";
import { existsSync, readFileSync } from "node:fs";
import { randomUUID } from "node:crypto";
import { dirname, resolve } from "node:path";
import { fileURLToPath } from "node:url";
import { allowedHostsFrom, assertAllowedBaseUrl } from "../k6/guard.mjs";
import { DEFAULT_EXAM_CODE, parseEnvFile, username } from "../k6/config.mjs";
import { makeMp3, makePng } from "./media.mjs";

const QUESTION_COUNT = 40;
const IMAGE_COUNT = 20;
const AUDIO_QUESTION_INDEX = IMAGE_COUNT;
const AUDIO_SECONDS = 180;
const DURATION_MINUTES = 15;
const ATTEMPTS_PER_USER = 2;
const PAGE_SIZE = 100;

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

const envFile = resolve(dirname(fileURLToPath(import.meta.url)), "../stack/.env.perf");
const secrets = { ...(existsSync(envFile) ? parseEnvFile(readFileSync(envFile, "utf8")) : {}), ...process.env };
for (const name of ["THI360_PLATFORM_PASSWORD", "PERF_USER_PASSWORD"]) {
  if (!secrets[name]) throw new Error(`thiếu ${name} (biến môi trường hoặc perf/stack/.env.perf)`);
}

class ApiError extends Error {
  constructor(what, status, body) {
    super(`${what}: HTTP ${status} ${JSON.stringify(body)?.slice(0, 400)}`);
  }
}

/** Phiên cookie như web quản trị: double-submit XSRF và Origin của web quản trị. */
class Session {
  cookies = new Map();

  async request(method, path, { body, form, headers = {} } = {}) {
    const h = { origin: BASE_URL, ...headers };
    if (this.cookies.size) h.cookie = [...this.cookies].map(([k, v]) => `${k}=${v}`).join("; ");
    const xsrf = this.cookies.get("thi360_xsrf");
    if (xsrf && method !== "GET") h["x-xsrf-token"] = xsrf;
    if (body !== undefined) h["content-type"] = "application/json";
    const res = await fetch(`${BASE_URL}/api/v1${path}`, {
      method,
      headers: h,
      body: form ?? (body === undefined ? undefined : JSON.stringify(body)),
    });
    for (const c of res.headers.getSetCookie()) {
      const [pair] = c.split(";");
      const eq = pair.indexOf("=");
      this.cookies.set(pair.slice(0, eq), pair.slice(eq + 1));
    }
    const text = await res.text();
    let json = null;
    try {
      json = text ? JSON.parse(text) : null;
    } catch {
      json = text;
    }
    return { status: res.status, json };
  }

  async must(method, path, opts = {}, ok = [200, 201]) {
    let res = await this.request(method, path, opts);
    // Token 5 phút: phiên quản trị dài hơn thì làm mới một lần rồi gửi lại.
    if (res.status === 401 && (await this.request("POST", "/auth/refresh")).status === 200) {
      res = await this.request(method, path, opts);
    }
    if (!ok.includes(res.status)) throw new ApiError(`${method} ${path}`, res.status, res.json);
    return res.json;
  }

  async login(identifier, password) {
    const res = await this.request("POST", "/auth/login", { body: { identifier, password } });
    if (res.status !== 200) throw new ApiError(`đăng nhập ${identifier}`, res.status, res.json);
  }
}

async function pool(items, fn) {
  const out = new Array(items.length);
  let next = 0;
  await Promise.all(
    Array.from({ length: Math.min(CONCURRENCY, items.length) }, async () => {
      while (next < items.length) {
        const i = next++;
        out[i] = await fn(items[i], i);
      }
    }),
  );
  return out;
}

async function listAll(admin, path, query) {
  const items = [];
  for (let page = 0; ; page++) {
    const res = await admin.must("GET", `${path}?${new URLSearchParams({ ...query, page: String(page), size: String(PAGE_SIZE) })}`);
    items.push(...res.items);
    if (page + 1 >= res.totalPages) return items;
  }
}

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

async function uploadAsset(admin, kind, bytes, mime, fileName) {
  const form = new FormData();
  form.append("file", new Blob([bytes], { type: mime }), fileName);
  const res = await admin.must("POST", `/admin/question-assets?kind=${kind}`, { form, headers: { "idempotency-key": randomUUID() } }, [201]);
  return res.id;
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
  await pool(missing.filter((i) => i < IMAGE_COUNT), async (i) => {
    assetFor.set(i, await uploadAsset(admin, "IMAGE", makePng(i), "image/png", `${sourceCode(i)}.png`));
  });
  if (missing.includes(AUDIO_QUESTION_INDEX)) {
    assetFor.set(AUDIO_QUESTION_INDEX, await uploadAsset(admin, "ATTACHMENT", makeMp3(AUDIO_SECONDS), "audio/mpeg", `${sourceCode(AUDIO_QUESTION_INDEX)}.mp3`));
  }

  await pool(missing, async (i) => {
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

/** Stack đo không nạp dữ liệu dev nên kỳ thi HSA chưa có hồ sơ; khai giống hồ sơ mặc định của HSA. */
async function ensureHsaProfile(admin) {
  const hsa = (await admin.must("GET", "/admin/exam-kinds")).find((k) => k.code === "HSA");
  if (!hsa) throw new Error("danh mục không có kỳ thi HSA");
  if (hsa.profileSet) return;
  await admin.must("PUT", `/admin/exam-kinds/${hsa.itemId}/profile`, {
    body: {
      expectedRevision: 0,
      scopes: ["FULL", "PART", "SUBJECT"],
      templateBy: "KIND",
      timing: "PER_PART",
      maxScore: 150,
      practiceScoring: "RAW",
      trueFalseScoring: { method: "PER_STATEMENT", table: [], statementPoints: null },
      multipleChoiceRule: "ALL_OR_NOTHING",
    },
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

async function ensureUsers(admin) {
  const wanted = Array.from({ length: USERS }, (_, i) => username(i + 1, 0));
  const existing = new Map(
    (await listAll(admin, "/admin/users", { q: "perf-" })).filter((u) => wanted.includes(u.username)).map((u) => [u.username, u.id]),
  );
  await pool(wanted.filter((u) => !existing.has(u)), async (name) => {
    const created = await admin.must("POST", "/admin/users", {
      body: { username: name, password: secrets.PERF_USER_PASSWORD, fullName: `Học viên đo tải ${name}`, mustChangePassword: false },
    });
    existing.set(name, created.id);
  });
  return wanted.map((u) => existing.get(u));
}

async function ensureClassAssignment(admin, examId, userIds) {
  let cls = (await listAll(admin, "/admin/classes", { q: CLASS_CODE })).find((c) => c.code === CLASS_CODE);
  if (!cls) {
    cls = await admin.must("POST", "/admin/classes", { body: { code: CLASS_CODE, name: `Lớp đo tải ${CLASS_CODE}`, status: "ACTIVE" } });
  }
  const members = new Set((await listAll(admin, `/admin/classes/${cls.id}/members`, {})).map((m) => m.userId));
  const toAdd = userIds.filter((id) => !members.has(id));
  for (let i = 0; i < toAdd.length; i += 500) {
    await admin.must("POST", `/admin/classes/${cls.id}/members`, { body: { userIds: toAdd.slice(i, i + 500) } });
  }
  const assignments = await admin.must("GET", `/admin/classes/${cls.id}/exam-assignments`);
  const assigned = (assignments.items ?? assignments).some((a) => a.examId === examId && !a.revokedAt);
  if (!assigned) {
    await admin.must("POST", `/admin/classes/${cls.id}/exam-assignments`, {
      headers: { "idempotency-key": randomUUID() },
      body: { examIds: [examId], attemptsGranted: ATTEMPTS_PER_USER, resultView: "SCORE_AND_ANSWERS", autoGrantNewMembers: true },
    });
  }
  return cls.id;
}

async function totalItems(admin, path, query) {
  return (await admin.must("GET", `${path}?${new URLSearchParams({ ...query, page: "0", size: "1" })}`)).totalItems;
}

const admin = new Session();
await admin.login("platform", secrets.THI360_PLATFORM_PASSWORD);
const leafId = await ensureKnowledgeLeaf(admin);
await ensureQuestions(admin, leafId);
await ensureHsaProfile(admin);
const examId = await ensurePublishedExam(admin, leafId);
const userIds = await ensureUsers(admin);
const classId = await ensureClassAssignment(admin, examId, userIds);

const student = new Session();
await student.login(username(1, 0), secrets.PERF_USER_PASSWORD);
const card = (await student.must("GET", "/me/exams")).items.find((c) => c.code === EXAM_CODE);
if (!card?.entitlementId) throw new Error(`${username(1, 0)} không thấy quyền dùng đề ${EXAM_CODE}`);

console.log(JSON.stringify({
  examCode: EXAM_CODE,
  exams: (await listAll(admin, "/admin/exams", { q: EXAM_CODE })).filter((e) => e.code === EXAM_CODE).length,
  questions: await totalItems(admin, "/admin/questions", { knowledgeIds: leafId }),
  perfUsers: await totalItems(admin, "/admin/users", { q: "perf-" }),
  classMembers: await totalItems(admin, `/admin/classes/${classId}/members`, {}),
  firstUserAttemptsLeft: card.attemptsLeft,
}));
