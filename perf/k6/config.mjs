// Cấu hình kịch bản đọc từ biến môi trường; sai thì dừng ngay ở init, trước request đầu tiên.
import { allowedHostsFrom, assertAllowedBaseUrl } from "./guard.mjs";
import { SCENARIOS } from "./lib/schema.mjs";

export const DEFAULT_EXAM_CODE = "PERF-STD";
export const USER_PREFIX = "perf-";

function int(env, name, fallback, min) {
  const raw = env[name];
  if (raw === undefined || raw === "") return fallback;
  const n = Number(raw);
  if (!Number.isInteger(n) || n < min) throw new Error(`${name} phải là số nguyên >= ${min}, nhận "${raw}"`);
  return n;
}

function share(env, name, fallback) {
  const raw = env[name];
  if (raw === undefined || raw === "") return fallback;
  const n = Number(raw);
  if (!Number.isFinite(n) || n < 0 || n > 1) throw new Error(`${name} phải nằm trong [0, 1], nhận "${raw}"`);
  return n;
}

/**
 * Kịch bản chọn biến thể bằng tham số (tệp dưới `scenarios/`), không qua biến môi trường.
 * @param {'standard' | 'deadline-burst' | 'choice-burst'} scenario
 * @returns {{ baseUrl: string, allowedHosts: string[], users: number,
 *   loginWindowSec: number, startWindowSec: number, examCode: string, password: string,
 *   bearerShare: number, rangeShare: number, scenario: string, sha: string, summaryOut: string }}
 */
export function parseConfig(env, scenario = "standard") {
  const baseUrl = (env.BASE_URL ?? "http://127.0.0.1:18360").replace(/\/+$/, "");
  const allowedHosts = allowedHostsFrom(env.PERF_ALLOWED_HOSTS);
  assertAllowedBaseUrl(baseUrl, allowedHosts);

  if (!SCENARIOS.includes(scenario)) throw new Error(`kịch bản chưa hỗ trợ: ${scenario}`);
  const password = env.PERF_USER_PASSWORD ?? "";
  if (!password) throw new Error("thiếu PERF_USER_PASSWORD (biến môi trường hoặc perf/stack/.env.perf)");

  return {
    baseUrl,
    allowedHosts,
    users: int(env, "USERS", 20, 1),
    loginWindowSec: int(env, "LOGIN_WINDOW_SEC", 600, 0),
    startWindowSec: int(env, "START_WINDOW_SEC", 120, 0),
    examCode: env.EXAM_CODE ?? DEFAULT_EXAM_CODE,
    password,
    bearerShare: share(env, "BEARER_SHARE", 0.2),
    rangeShare: share(env, "RANGE_SHARE", 0.5),
    scenario,
    sha: env.GIT_SHA ?? "unknown",
    summaryOut: env.SUMMARY_OUT ?? "perf/k6/out/summary.json",
  };
}

export function parseEnvFile(text) {
  const out = {};
  for (const line of text.split(/\r?\n/)) {
    const m = /^([A-Za-z_][A-Za-z0-9_]*)=(.*)$/.exec(line.trim());
    if (m) out[m[1]] = m[2];
  }
  return out;
}

/** Người ảo thứ `vu` (từ 1) ứng với tài khoản perf-<vu>, cùng quy ước với perf/seed. */
export function username(vu) {
  return `${USER_PREFIX}${vu}`;
}

/** Chia Bearer đều và tất định theo số thứ tự người ảo. */
export function usesBearer(vu, bearerShare) {
  return Math.floor(vu * bearerShare) !== Math.floor((vu - 1) * bearerShare);
}
