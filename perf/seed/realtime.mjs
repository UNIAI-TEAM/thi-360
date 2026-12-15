#!/usr/bin/env node
// Dựng dữ liệu cố định cho bộ đo SSE (hops, hops-proxy, latency, load-it-doi, load-don-ghi) qua API quản trị.
// Idempotent theo mã; kiểm số seed đầu ca và in JSON tóm tắt (không in mật khẩu/khóa).
import { execFileSync } from "node:child_process";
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
const INTAKE_QUEUE_ID = "d15691d1-54c0-42b9-a3e8-dc44167a0d95";
const EXAM_CODE = "PERF-RT";
const ESSAY_EXAM_CODE = "PERF-RT-ESSAY";
const MCQ_EXAM_CODE = "PERF-RT-MCQ";
const STAFF_ROLE_CODE = "PERF_RT_STAFF";

const STAFF_PERMISSIONS = [
  "SUPPORT.VIEW",
  "SUPPORT.MODIFY",
  "ORDER.VIEW",
  "GRADING.VIEW",
  "GRADING.MODIFY",
  "GRADING.MANAGE",
  "USER.VIEW",
  "USER.MODIFY",
  "EXAM.VIEW",
  "AUDIT.VIEW",
  "CLASS.VIEW",
  "CLASS.MODIFY",
  "REPORT.VIEW",
  "ANNOUNCEMENT.VIEW",
  "ANNOUNCEMENT.MODIFY",
];

const CASE_PRESETS = {
  "hops-proxy": { students: 4, loginStudents: 4, staff: 0, pushDevices: 0, essayExam: false, mcqExam: false },
  hops: { students: 4, loginStudents: 4, staff: 0, pushDevices: 0, essayExam: false, mcqExam: false },
  latency: { students: 10_000, loginStudents: 1_000, staff: 20, pushDevices: 10, essayExam: true, mcqExam: true },
  "load-it-doi": { students: 250, loginStudents: 250, staff: 20, pushDevices: 0, essayExam: true, mcqExam: true },
  "load-don-ghi": { students: 250, loginStudents: 250, staff: 20, pushDevices: 0, essayExam: true, mcqExam: true },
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
const loginStudentCount = Math.min(studentCount, preset.loginStudents);

const secrets = loadSecrets();

function psqlExec(sql) {
  const container = execFileSync("docker", ["compose", "-p", "thi360-perf", "ps", "-q", "postgres"], {
    encoding: "utf8",
  }).trim();
  if (!container) throw new Error("Không tìm thấy container postgres của project thi360-perf");
  return execFileSync(
    "docker",
    ["exec", "-i", container, "psql", "-U", "thi360", "-d", "thi360_perf", "-v", "ON_ERROR_STOP=1", "-qAt"],
    { input: sql, encoding: "utf8" },
  );
}

function ensureBulkAudienceStudents(fromIdx, toIdx) {
  if (toIdx < fromIdx) return;
  const sql = `
INSERT INTO identity.user_account (
    id, code, username, username_normalized, full_name,
    email, email_normalized, source, status, must_change_password,
    preferred_locale, created_at, updated_at, version
)
SELECT
    gen_random_uuid(),
    'PR' || lpad(n::text, 6, '0'),
    'perf-' || n,
    'perf-' || n,
    'Học viên đo tải perf-' || n,
    'perf-' || n || '@thi360.perf',
    'perf-' || n || '@thi360.perf',
    1,
    2,
    false,
    'vi',
    now(),
    now(),
    0
FROM generate_series(${fromIdx}, ${toIdx}) AS n
WHERE NOT EXISTS (
    SELECT 1 FROM identity.user_account u
    WHERE u.username_normalized = 'perf-' || n AND u.deleted_at IS NULL
);
`;
  psqlExec(sql);
}

async function ensureStaffUsers(admin, { count, password }) {
  if (count <= 0) return [];
  const permsResp = await admin.must("GET", "/admin/permissions");
  const permItems = Array.isArray(permsResp) ? permsResp : (permsResp.items ?? []);
  const availableCodes = new Set(permItems.map((p) => p.code));
  const grantedCodes = STAFF_PERMISSIONS.filter((c) => availableCodes.has(c));

  const roles = await listAll(admin, "/admin/roles", { q: STAFF_ROLE_CODE });
  let role = roles.find((r) => r.code === STAFF_ROLE_CODE);
  if (!role) {
    role = await admin.must(
      "POST",
      "/admin/roles",
      {
        body: {
          access: "MANAGE",
          code: STAFF_ROLE_CODE,
          name: "Nhân viên đo thời gian thực",
          permissionCodes: grantedCodes,
          status: "ACTIVE",
        },
      },
      [200, 201],
    );
  }

  const wanted = Array.from({ length: count }, (_, i) => `perf-staff-${i + 1}`);
  const existing = new Map(
    (await listAll(admin, "/admin/users", { q: "perf-staff-" }))
      .filter((u) => wanted.includes(u.username))
      .map((u) => [u.username, u.id]),
  );

  await pool(wanted.filter((u) => !existing.has(u)), Math.min(CONCURRENCY, 8), async (name) => {
    const created = await admin.must(
      "POST",
      "/admin/users",
      {
        body: {
          username: name,
          password,
          fullName: `Nhân viên đo ${name}`,
          mustChangePassword: false,
          roleIds: [role.id],
        },
      },
      [200, 201],
    );
    existing.set(name, created.id);
  });

  const staffIds = wanted.map((u) => existing.get(u));
  let useLegacySqlGrant = false;
  for (const id of staffIds) {
    if (!useLegacySqlGrant) {
      const res = await admin.request("POST", `/admin/users/${id}/ops-scope/grants`, {
        body: { kind: "QUEUE", groupId: INTAKE_QUEUE_ID, reason: "perf seed" },
      });
      if (res.status === 404) {
        useLegacySqlGrant = true;
      } else if (res.status !== 200 && res.status !== 201) {
        throw new Error(`grant ops-scope cho ${id} thất bại: HTTP ${res.status} ${JSON.stringify(res.json)}`);
      }
    }
    if (useLegacySqlGrant) {
      psqlExec(
        `INSERT INTO identity.ops_group_grant (realm, principal_id, kind, group_key)
         VALUES ('APP', '${id}', 'QUEUE', '${INTAKE_QUEUE_ID}')
         ON CONFLICT DO NOTHING;`,
      );
    }
  }
  return staffIds;
}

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

async function ensureExamScoring(admin, examId, defaultPoints = 10) {
  const res = await admin.request("GET", `/admin/exams/${examId}/scoring`);
  if (res.status === 404) return;
  if (res.status !== 200 || !res.json) {
    throw new Error(`GET /admin/exams/${examId}/scoring thất bại: HTTP ${res.status}`);
  }
  const sheet = res.json;
  if (!sheet.blocking) return;

  const overrides = [...(sheet.overrides ?? [])];
  const reviewedCellKeys = [];
  let fixed = 0;

  for (const cell of sheet.cells ?? []) {
    if (cell.needsReview) {
      reviewedCellKeys.push(cell.cellKey);
      fixed += 1;
    }
    const blocking = (cell.issues ?? []).filter((i) => i.blocking).map((i) => i.code);
    const nonReview = blocking.filter((c) => c !== "SCORING_NEEDS_REVIEW");
    if (nonReview.length === 0) continue;

    fixed += 1;
    const kept = Number(cell.maxPerQuestion ?? cell.effectiveRule?.points ?? 0);
    const points = kept > 0 ? kept : defaultPoints;
    const rule =
      cell.questionType === "ESSAY"
        ? { mode: "MANUAL", points }
        : cell.questionType === "MULTIPLE_CHOICE"
          ? { mode: "ALL_OR_NOTHING", points, wrongPoints: 0, blankPoints: 0 }
          : { mode: "FIXED_POINTS", points, wrongPoints: 0, blankPoints: 0 };

    const idx = overrides.findIndex(
      (ov) =>
        ov.scope === "PART" &&
        ov.partId === cell.partId &&
        (ov.subjectCode ?? null) === (cell.subjectCode ?? null) &&
        ov.questionType === cell.questionType,
    );
    const next = {
      scope: "PART",
      partId: cell.partId,
      ...(cell.subjectCode ? { subjectCode: cell.subjectCode } : {}),
      questionType: cell.questionType,
      rule,
      inputMode: "PER_QUESTION",
    };
    if (idx >= 0) overrides[idx] = next;
    else overrides.push(next);
  }
  if (fixed === 0) return;

  await admin.must("PUT", `/admin/exams/${examId}/scoring`, {
    body: {
      expectedRevision: sheet.revision,
      ...(sheet.examRule ? { examRule: sheet.examRule } : {}),
      overrides,
      reviewedCellKeys,
    },
  });
}

async function ensureSingleQuestionExam(admin, leafId, { examCode, examName, questionType, questionBody, summary }) {
  const sourceCode = `${examCode}-Q001`;
  const existingQ = (await listAll(admin, "/admin/questions", { knowledgeIds: leafId })).find(
    (q) => q.sourceCode === sourceCode,
  );
  if (!existingQ) {
    const created = await admin.must("POST", "/admin/questions", {
      headers: { "idempotency-key": randomUUID() },
      body: {
        type: questionType,
        subjectCode: "TOAN",
        gradeCode: "G12",
        difficultyCode: "TH",
        knowledge: [{ nodeId: leafId, primary: true }],
        tagCodes: [],
        content: `<p>Câu hỏi đo thời gian thực (${examCode}).</p>`,
        solution: "<p>Lời giải mẫu.</p>",
        commonMistakes: [],
        attachmentIds: [],
        body: questionBody,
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

  let exam = (await listAll(admin, "/admin/exams", { q: examCode })).find((e) => e.code === examCode);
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
          code: examCode,
          name: examName,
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
    questionType,
    questionCount: 1,
    requiredPointsPerQuestion: 10,
    knowledgeScope: { nodeIds: [leafId], competencyCodes: [] },
  });
  await admin.must("PUT", `/admin/exams/${exam.id}/structure`, {
    body: { parts: [part], examQuotas: structure.examQuotas ?? [], expectedRevision: structure.revision },
  });
  await ensureExamScoring(admin, exam.id, 10);
  const listing = await admin.must("GET", `/admin/exams/${exam.id}/listing`);
  await admin.must("PUT", `/admin/exams/${exam.id}/listing`, {
    body: {
      expectedRevision: listing.revision,
      summary,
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
    throw new Error(`kiểm đề ${examCode} không đạt: ${JSON.stringify(check).slice(0, 600)}`);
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
  users: loginStudentCount,
  password: secrets.PERF_USER_PASSWORD,
  concurrency: CONCURRENCY,
});

if (studentCount > loginStudentCount) {
  ensureBulkAudienceStudents(loginStudentCount + 1, studentCount);
}

const staffIds = await ensureStaffUsers(admin, {
  count: preset.staff,
  password: secrets.PERF_USER_PASSWORD,
});

let essayExamId = null;
let mcqExamId = null;
if (preset.essayExam || preset.mcqExam) {
  await ensureHsaProfile(admin);
  const leafId = await ensureKnowledgeLeaf(admin, EXAM_CODE);
  const assignedUsers = userIds.slice(0, Math.min(250, userIds.length));

  if (preset.essayExam) {
    essayExamId = await ensureSingleQuestionExam(admin, leafId, {
      examCode: ESSAY_EXAM_CODE,
      examName: `Đề tự luận đo realtime ${ESSAY_EXAM_CODE}`,
      questionType: "ESSAY",
      questionBody: {
        type: "ESSAY",
        gradingGuide: "<p>Đạt yêu cầu: 10 điểm.</p>",
        rubric: [],
        sampleAnswer: null,
        wordLimit: null,
      },
      summary: "Đề tự luận đo độ trễ realtime.",
    });
    await ensureClassAssignment(admin, {
      classCode: ESSAY_EXAM_CODE,
      examId: essayExamId,
      userIds: assignedUsers,
      attemptsGranted: 5,
    });
  }

  if (preset.mcqExam) {
    mcqExamId = await ensureSingleQuestionExam(admin, leafId, {
      examCode: MCQ_EXAM_CODE,
      examName: `Đề trắc nghiệm đo realtime ${MCQ_EXAM_CODE}`,
      questionType: "SINGLE_CHOICE",
      questionBody: {
        type: "SINGLE_CHOICE",
        shuffleOptions: false,
        options: ["A", "B", "C", "D"].map((label, idx) => ({
          id: randomUUID(),
          content: `<p>Phương án ${label}</p>`,
          correct: idx === 0,
        })),
      },
      summary: "Đề trắc nghiệm chấm tự động đo realtime.",
    });
    await ensureClassAssignment(admin, {
      classCode: MCQ_EXAM_CODE,
      examId: mcqExamId,
      userIds: assignedUsers,
      attemptsGranted: 5,
    });
  }
}

const pushDevices = preset.pushDevices > 0 ? await ensurePushDevices(preset.pushDevices) : 0;

// Kiểm số seed đầu ca (QC-5 a).
const actualPerfUsers = await totalItems(admin, "/admin/users", { q: "perf-" });
if (actualPerfUsers < studentCount) {
  throw new Error(`số tài khoản seed thiếu: cần >= ${studentCount}, thực tế ${actualPerfUsers}`);
}
if (preset.staff > 0 && staffIds.length < preset.staff) {
  throw new Error(`số tài khoản nhân viên seed thiếu: cần >= ${preset.staff}, thực tế ${staffIds.length}`);
}
if (preset.pushDevices > 0 && pushDevices < 1) {
  throw new Error("điều kiện đầu ĐT 23 chuông thiếu: cần ít nhất 1 thiết bị push hợp lệ");
}

let announcementAudienceEstimate = null;
if (CASE === "latency") {
  const est = await admin.must("POST", "/admin/announcements/estimate", {
    body: { audience: { type: "ALL_STUDENTS", product: null, userIds: null } },
  });
  announcementAudienceEstimate = est.recipientCount ?? est.count ?? null;
  if (typeof announcementAudienceEstimate !== "number" || announcementAudienceEstimate < 10_000) {
    throw new Error(`điều kiện đầu ĐT 23 chuông thiếu 10.000 học viên: estimate=${JSON.stringify(est)}`);
  }
}

console.log(
  JSON.stringify({
    case: CASE,
    studentsRequested: studentCount,
    loginStudents: loginStudentCount,
    perfUsers: actualPerfUsers,
    staffUsers: staffIds.length,
    sampleAccountIds: userIds.slice(0, 4),
    essayExamId,
    mcqExamId,
    pushDevices,
    announcementAudienceEstimate,
  }),
);
