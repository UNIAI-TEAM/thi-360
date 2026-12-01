// Phần dùng chung của các công cụ dựng dữ liệu: phiên quản trị qua API (không ghi thẳng cơ sở dữ liệu),
// tài khoản perf-<n>, lớp và quyền dùng, hồ sơ kỳ thi HSA. Mọi hàm ensure* idempotent theo mã.
import { existsSync, readFileSync } from "node:fs";
import { randomUUID } from "node:crypto";
import { dirname, resolve } from "node:path";
import { fileURLToPath } from "node:url";
import { parseEnvFile, username } from "../../k6/config.mjs";

const PAGE_SIZE = 100;

/** Bí mật từ biến môi trường hoặc perf/stack/.env.perf; thiếu thì dừng, không in giá trị. */
export function loadSecrets() {
  const envFile = resolve(dirname(fileURLToPath(import.meta.url)), "../../stack/.env.perf");
  const secrets = { ...(existsSync(envFile) ? parseEnvFile(readFileSync(envFile, "utf8")) : {}), ...process.env };
  for (const name of ["THI360_PLATFORM_PASSWORD", "PERF_USER_PASSWORD"]) {
    if (!secrets[name]) throw new Error(`thiếu ${name} (biến môi trường hoặc perf/stack/.env.perf)`);
  }
  return secrets;
}

export class ApiError extends Error {
  constructor(what, status, body) {
    super(`${what}: HTTP ${status} ${JSON.stringify(body)?.slice(0, 400)}`);
  }
}

/** Phiên cookie như web quản trị: double-submit XSRF và Origin của web quản trị. */
export class Session {
  cookies = new Map();

  constructor(baseUrl) {
    this.baseUrl = baseUrl;
  }

  async request(method, path, { body, form, headers = {} } = {}) {
    const h = { origin: this.baseUrl, ...headers };
    if (this.cookies.size) h.cookie = [...this.cookies].map(([k, v]) => `${k}=${v}`).join("; ");
    const xsrf = this.cookies.get("thi360_xsrf");
    if (xsrf && method !== "GET") h["x-xsrf-token"] = xsrf;
    if (body !== undefined) h["content-type"] = "application/json";
    const res = await fetch(`${this.baseUrl}/api/v1${path}`, {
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

export async function pool(items, concurrency, fn) {
  const out = new Array(items.length);
  let next = 0;
  await Promise.all(
    Array.from({ length: Math.min(concurrency, items.length) }, async () => {
      while (next < items.length) {
        const i = next++;
        out[i] = await fn(items[i], i);
      }
    }),
  );
  return out;
}

export async function listAll(admin, path, query) {
  const items = [];
  for (let page = 0; ; page++) {
    const res = await admin.must("GET", `${path}?${new URLSearchParams({ ...query, page: String(page), size: String(PAGE_SIZE) })}`);
    items.push(...res.items);
    if (page + 1 >= res.totalPages) return items;
  }
}

export async function totalItems(admin, path, query) {
  return (await admin.must("GET", `${path}?${new URLSearchParams({ ...query, page: "0", size: "1" })}`)).totalItems;
}

export async function uploadAsset(admin, kind, bytes, mime, fileName) {
  const form = new FormData();
  form.append("file", new Blob([bytes], { type: mime }), fileName);
  const res = await admin.must("POST", `/admin/question-assets?kind=${kind}`, { form, headers: { "idempotency-key": randomUUID() } }, [201]);
  return res.id;
}

/** Stack đo không nạp dữ liệu dev nên kỳ thi HSA chưa có hồ sơ; khai giống hồ sơ mặc định của HSA. */
export async function ensureHsaProfile(admin) {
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

/** Tài khoản perf-1 … perf-<users>; trả mã người dùng theo thứ tự. */
export async function ensureUsers(admin, { users, password, concurrency }) {
  const wanted = Array.from({ length: users }, (_, i) => username(i + 1));
  const existing = new Map(
    (await listAll(admin, "/admin/users", { q: "perf-" })).filter((u) => wanted.includes(u.username)).map((u) => [u.username, u.id]),
  );
  await pool(wanted.filter((u) => !existing.has(u)), concurrency, async (name) => {
    const created = await admin.must("POST", "/admin/users", {
      body: { username: name, password, fullName: `Học viên đo tải ${name}`, mustChangePassword: false },
    });
    existing.set(name, created.id);
  });
  return wanted.map((u) => existing.get(u));
}

/** Lớp `classCode` gồm `userIds`, được giao đề `examId` với `attemptsGranted` lượt mỗi người; trả mã lớp. */
export async function ensureClassAssignment(admin, { classCode, examId, userIds, attemptsGranted }) {
  let cls = (await listAll(admin, "/admin/classes", { q: classCode })).find((c) => c.code === classCode);
  if (!cls) {
    cls = await admin.must("POST", "/admin/classes", { body: { code: classCode, name: `Lớp đo tải ${classCode}`, status: "ACTIVE" } });
  }
  const members = new Set((await listAll(admin, `/admin/classes/${cls.id}/members`, {})).map((m) => m.userId));
  const toAdd = userIds.filter((id) => !members.has(id));
  for (let i = 0; i < toAdd.length; i += 500) {
    await admin.must("POST", `/admin/classes/${cls.id}/members`, { body: { userIds: toAdd.slice(i, i + 500) } });
  }
  const assignments = await admin.must("GET", `/admin/classes/${cls.id}/exam-assignments`);
  const assigned = assignments.some((a) => a.examId === examId && a.status === "ACTIVE");
  if (!assigned) {
    await admin.must("POST", `/admin/classes/${cls.id}/exam-assignments`, {
      headers: { "idempotency-key": randomUUID() },
      body: { examIds: [examId], attemptsGranted, resultView: "SCORE_AND_ANSWERS", autoGrantNewMembers: true },
    });
  }
  return cls.id;
}
