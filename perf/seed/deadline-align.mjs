#!/usr/bin/env node
// Biến thể hết giờ dồn (PERF-5): tới mốc --at, chờ đủ --expect lượt IN_PROGRESS của perf-*, rồi dời hạn nộp của chúng
// vào một khoảng --window-sec bắt đầu --lead-sec sau lúc chạy (deadline-align.sql, một transaction).
//   node perf/seed/deadline-align.mjs --at <ISO hoặc epoch ms> --expect 1000 [--container thi360-perf-postgres-1]
// Chỉ ghi vào cơ sở dữ liệu của stack thi360-perf: đích khác bị từ chối trước lệnh docker đầu tiên.
import { execFileSync } from "node:child_process";
import { readFileSync } from "node:fs";
import { dirname, resolve } from "node:path";
import { fileURLToPath } from "node:url";
import { parseArgs } from "node:util";

export const PERF_PROJECT = "thi360-perf";
export const PERF_DATABASE = "thi360_perf";
export const DEFAULT_CONTAINER = `${PERF_PROJECT}-postgres-1`;
// Đặc tả mục 5: khoảng đích bắt đầu ít nhất 60 giây sau lúc commit.
export const MIN_LEAD_SEC = 60;

/** Đích được phép: container trong danh sách, Docker cục bộ (không DOCKER_HOST từ xa). */
export function checkTarget({ container, dockerHost }, allowedContainers) {
  if (!allowedContainers.includes(container)) {
    return { ok: false, reason: `container ${container} không nằm trong danh sách cho phép (${allowedContainers.join(", ")})` };
  }
  if (dockerHost && !/^(unix|npipe):\/\//.test(dockerHost)) {
    return { ok: false, reason: `DOCKER_HOST=${dockerHost} không phải Docker cục bộ` };
  }
  return { ok: true };
}

/** Nhãn compose của container phải là project thi360-perf (chặn trùng tên với stack khác). */
export function checkComposeProject(project) {
  return project === PERF_PROJECT
    ? { ok: true }
    : { ok: false, reason: `container thuộc compose project "${project}", không phải ${PERF_PROJECT}` };
}

export function allowedContainersFrom(extra) {
  return [DEFAULT_CONTAINER, ...(extra ?? "").split(",").map((c) => c.trim()).filter(Boolean)];
}

/** `--at` nhận ISO 8601 hoặc epoch mili giây. */
export function parseAt(raw) {
  const ms = /^\d+$/.test(raw ?? "") ? Number(raw) : Date.parse(raw ?? "");
  if (!Number.isFinite(ms)) throw new Error(`--at không hợp lệ: "${raw}"`);
  return ms;
}

function intArg(args, name, min) {
  const n = Number(args[name]);
  if (!Number.isInteger(n) || n < min) throw new Error(`--${name} phải là số nguyên >= ${min}, nhận "${args[name]}"`);
  return n;
}

function fail(message) {
  console.error(`[deadline-align] từ chối chạy: ${message}`);
  process.exit(2);
}

function psql(container, sqlArgs, input) {
  return execFileSync(
    "docker",
    ["exec", "-i", container, "psql", "-U", "thi360", "-d", PERF_DATABASE, "-v", "ON_ERROR_STOP=1", "-qAt", ...sqlArgs],
    { input, encoding: "utf8" },
  );
}

const COUNT_SQL = `SELECT count(*) FILTER (WHERE a.state = 'IN_PROGRESS'), count(*) FILTER (WHERE a.state = 'STARTING')
FROM attempt.attempt a JOIN identity.user_account u ON u.id = a.user_id
WHERE u.username_normalized LIKE 'perf-%' AND a.state IN ('IN_PROGRESS', 'STARTING')`;

async function main() {
  const { values: args } = parseArgs({
    options: {
      at: { type: "string" },
      expect: { type: "string" },
      container: { type: "string", default: DEFAULT_CONTAINER },
      "lead-sec": { type: "string", default: "90" },
      "window-sec": { type: "string", default: "10" },
      "wait-sec": { type: "string", default: "60" },
    },
  });

  const container = args.container;
  const target = checkTarget({ container, dockerHost: process.env.DOCKER_HOST }, allowedContainersFrom(process.env.PERF_ALLOWED_DB_CONTAINERS));
  if (!target.ok) fail(target.reason);

  let at, expect, leadSec, windowSec, waitSec;
  try {
    at = parseAt(args.at);
    expect = intArg(args, "expect", 1);
    leadSec = intArg(args, "lead-sec", MIN_LEAD_SEC);
    windowSec = intArg(args, "window-sec", 1);
    waitSec = intArg(args, "wait-sec", 0);
  } catch (e) {
    fail(e.message);
  }

  const project = execFileSync(
    "docker",
    ["inspect", "--format", '{{ index .Config.Labels "com.docker.compose.project" }}', container],
    { encoding: "utf8" },
  ).trim();
  const owned = checkComposeProject(project);
  if (!owned.ok) fail(owned.reason);

  const sleep = (ms) => new Promise((r) => setTimeout(r, Math.max(0, ms)));
  console.log(`[deadline-align] chờ tới ${new Date(at).toISOString()}`);
  await sleep(at - Date.now());

  const giveUpAt = Date.now() + waitSec * 1000;
  let inProgress, starting;
  for (;;) {
    [inProgress, starting] = psql(container, ["-F", " ", "-c", COUNT_SQL]).trim().split(" ").map(Number);
    if (inProgress >= expect && starting === 0) break;
    if (Date.now() >= giveUpAt) {
      console.error(`[deadline-align] chưa đủ lượt: IN_PROGRESS=${inProgress} STARTING=${starting}, cần ${expect}; không đổi dữ liệu`);
      process.exit(1);
    }
    await sleep(2000);
  }

  const sql = readFileSync(resolve(dirname(fileURLToPath(import.meta.url)), "deadline-align.sql"), "utf8");
  const out = psql(container, ["-F", "|", "-v", `lead_sec=${leadSec}`, "-v", `window_sec=${windowSec}`], sql);
  const rows = Object.fromEntries(out.trim().split("\n").map((l) => { const [k, ...v] = l.split("|"); return [k, v]; }));
  const result = {
    expected: expect,
    attemptsAligned: Number(rows.covered[0]),
    attemptRowsMoved: Number(rows.attempts[0]),
    partRowsMoved: Number(rows.parts[0]),
    windowStart: rows.window[0],
    windowEnd: rows.window[1],
    committedAt: rows.committed[0],
    leadAfterCommitSec: (Date.parse(rows.window[0]) - Date.parse(rows.committed[0])) / 1000,
  };
  console.log(JSON.stringify(result));
  if (result.attemptsAligned !== inProgress || result.leadAfterCommitSec < MIN_LEAD_SEC) {
    console.error("[deadline-align] lượt đo không hợp lệ: có lượt chưa được dời hạn hiệu lực, hoặc khoảng đích bắt đầu chưa tới 60 giây sau commit");
    process.exit(1);
  }
}

if (process.argv[1] && resolve(process.argv[1]) === fileURLToPath(import.meta.url)) {
  await main();
}
