// Buổi thi chuẩn (đặc tả mục 5, R-1): mỗi người ảo là một học viên đi trọn một lượt thi qua nginx
// và proxy /api/** của web-student, cùng nhịp với client thật.
//   k6 run -e USERS=20 perf/k6/exam-session.js
import http from "k6/http";
import { sleep } from "k6";
import { Counter, Trend } from "k6/metrics";
import { parseConfig, parseEnvFile, username, usesBearer } from "./config.mjs";
import { METRIC, isErrorStatus, statusLabel, summaryThresholds } from "./lib/schema.mjs";
import { buildSummary, summaryText } from "./lib/report.mjs";

function readOptional(path) {
  try {
    return open(path);
  } catch {
    return "";
  }
}

export const ENV = { ...parseEnvFile(readOptional("../stack/.env.perf")), ...__ENV };
const CONFIG = parseConfig(ENV);

// Nhịp client, theo nguồn ở hợp đồng PERF-1 (Domain shape).
export const HEARTBEAT_MS = 30_000; // attempt-player/edit-session.ts
const ANSWER_DEBOUNCE_MS = 800; // attempt-player/save-queue.ts
const POSITION_DEBOUNCE_MS = 400; // attempt-player/save-queue.ts
export const PREPARING_FAST_POLL_MS = 1000; // attempt-prepare/preparing-screen.tsx
export const PREPARING_SLOW_POLL_MS = 5000;
export const PREPARING_BUSY_AFTER_MS = 90_000;
const PREPARING_GIVE_UP_MS = 300_000;
export const STATE_AFTER_DEADLINE_MS = 500; // attempt-player.tsx
const GRADING_POLL_MS = 3000; // attempt-result/api.ts
const GRADING_POLL_TIMEOUT_MS = 120_000;
const AUDIO_PROGRESS_MS = 10_000; // packages/ui audio-player.tsx
const BUSY_RETRY_DELAYS_MS = [2000, 4000, 8000]; // R-3, plan B1
const BUSY_RETRY_JITTER = 0.2;
// Học viên trả lời hết đề trong khoảng 80% thời lượng, rồi ngồi chờ tới hạn nộp.
const ANSWERING_SHARE_OF_DURATION = 0.8;

/** `maxDurationSec` mặc định đủ cho bài 15 phút của buổi thi chuẩn. */
export function scenarioOptions(config, maxDurationSec = config.loginWindowSec + config.startWindowSec + 45 * 60) {
  return {
    scenarios: {
      exam: {
        executor: "per-vu-iterations",
        vus: config.users,
        iterations: 1,
        maxDuration: `${maxDurationSec}s`,
        gracefulStop: "0s",
      },
    },
    setupTimeout: "180s",
    thresholds: summaryThresholds(config.scenario),
    summaryTrendStats: ["med", "p(95)", "p(99)", "max", "count"],
    discardResponseBodies: false,
  };
}

export const options = scenarioOptions(CONFIG);

const stepDuration = new Trend(METRIC.stepDuration, true);
const stepRequests = new Counter(METRIC.stepRequests);
const stepErrors = new Counter(METRIC.stepErrors);
const authRequests = new Counter(METRIC.authRequests);
const authErrors = new Counter(METRIC.authErrors);
const vuOutcome = new Counter(METRIC.vuOutcome);
const busyServed = new Counter(METRIC.busyServed);
const startToInProgress = new Trend(METRIC.startToInProgress, true);
const usesChecked = new Counter(METRIC.usesChecked);
const usesViolations = new Counter(METRIC.usesViolations);

const API = `${CONFIG.baseUrl}/api/v1`;

export function setup() {
  const pings = [];
  for (let i = 0; i < 20; i++) {
    const res = http.get(`${CONFIG.baseUrl}/__perf/ping`, { tags: { name: "netprobe" } });
    if (res.status === 204) pings.push(res.timings.duration);
  }
  pings.sort((a, b) => a - b);
  const blob = http.get(`${CONFIG.baseUrl}/__perf/blob`, {
    responseType: "binary",
    timeout: "120s",
    tags: { name: "netprobe" },
  });
  const blobBytes = blob.status === 200 ? blob.body.byteLength : 0;
  const transferMs = blob.timings.waiting + blob.timings.receiving;
  return {
    startAt: Date.now() + 2000,
    network: {
      rttMs: pings.length ? pings[Math.floor(pings.length / 2)] : null,
      mbps: blobBytes > 0 && transferMs > 0 ? (blobBytes * 8) / (transferMs / 1000) / 1e6 : null,
    },
  };
}

export function sleepUntil(epochMs) {
  const wait = epochMs - Date.now();
  if (wait > 0) sleep(wait / 1000);
}

export function jitter(ms, ratio) {
  return ms * (1 - ratio + Math.random() * 2 * ratio);
}

export function uuid() {
  return "xxxxxxxx-xxxx-4xxx-yxxx-xxxxxxxxxxxx".replace(/[xy]/g, (c) => {
    const r = (Math.random() * 16) | 0;
    return (c === "x" ? r : (r & 0x3) | 0x8).toString(16);
  });
}

export function json(res) {
  try {
    return res.json();
  } catch {
    return null;
  }
}

export class Student {
  constructor(vu) {
    this.username = username(vu);
    this.auth = usesBearer(vu, CONFIG.bearerShare) ? "bearer" : "cookie";
    this.jar = new http.CookieJar();
    this.accessToken = null;
    this.refreshToken = null;
  }

  cookie(name) {
    return this.jar.cookiesForURL(CONFIG.baseUrl)[name]?.[0] ?? null;
  }

  record(step, res, countForAuth = true) {
    stepDuration.add(res.timings.duration, { step });
    stepRequests.add(1, { step });
    const failed = isErrorStatus(res.status);
    if (failed) stepErrors.add(1, { step, status: statusLabel(res.status) });
    if (countForAuth) {
      authRequests.add(1, { auth: this.auth });
      if (failed) authErrors.add(1, { auth: this.auth });
    }
  }

  // Lớn hơn mọi timeout trên đường đi (proxy 60 s, nginx 120 s) để 502/504 của chúng tới được k6;
  // status 0 chỉ còn là lỗi mạng phía client.
  send(step, method, path, { body, headers = {}, binary = false } = {}) {
    const h = { ...headers };
    if (body !== undefined) h["Content-Type"] = "application/json";
    if (this.auth === "bearer" && this.accessToken) h.Authorization = `Bearer ${this.accessToken}`;
    // Trình duyệt bỏ cookie thi360_at khi hết hạn; proxy thấy còn thi360_rt thì làm mới phiên trước khi gửi.
    const proxyRefresh = this.auth === "cookie" && !this.cookie("thi360_at") && this.cookie("thi360_rt") !== null;
    if (this.auth === "cookie" && method !== "GET") {
      const xsrf = this.cookie("thi360_xsrf");
      if (xsrf) h["X-XSRF-TOKEN"] = xsrf;
    }
    const res = http.request(method, `${API}${path}`, body === undefined ? null : JSON.stringify(body), {
      headers: h,
      jar: this.jar,
      responseType: binary ? "none" : "text",
      timeout: "125s",
      tags: { name: step },
    });
    this.record(step, res);
    if (proxyRefresh) this.record("token_refresh", res, false);
    return res;
  }

  /** Như OkHttp Authenticator của app: 401 thì làm mới token rồi gửi lại một lần. */
  call(step, method, path, opts) {
    const res = this.send(step, method, path, opts);
    if (res.status === 401 && this.auth === "bearer" && this.refreshBearer()) {
      return this.send(step, method, path, opts);
    }
    return res;
  }

  login() {
    const body = { identifier: this.username, password: CONFIG.password };
    if (this.auth === "cookie") return this.send("login", "POST", "/auth/login", { body }).status === 200;
    const res = this.send("login", "POST", "/auth/mobile/login", { body });
    const tokens = res.status === 200 ? json(res) : null;
    if (!tokens?.accessToken) return false;
    this.accessToken = tokens.accessToken;
    this.refreshToken = tokens.refreshToken;
    return true;
  }

  refreshBearer() {
    const saved = this.accessToken;
    this.accessToken = null;
    const res = this.send("token_refresh", "POST", "/auth/mobile/refresh", { body: { refreshToken: this.refreshToken } });
    const tokens = res.status === 200 ? json(res) : null;
    if (!tokens?.accessToken) {
      this.accessToken = saved;
      return false;
    }
    this.accessToken = tokens.accessToken;
    this.refreshToken = tokens.refreshToken ?? this.refreshToken;
    return true;
  }
}

export function finish(student, outcome) {
  vuOutcome.add(1, { auth: student.auth, outcome });
}

export function readAttemptsLeft(student, step, entitlementId) {
  const res = student.call(step, "GET", `/me/entitlements/${entitlementId}/prepare`);
  return res.status === 200 ? (json(res)?.attemptsLeft ?? null) : null;
}

/**
 * Bấm bắt đầu rồi chờ IN_PROGRESS như màn chờ; ABORTED vì GENERATION_BUSY thì tự thử lại theo R-3
 * (3 lần, chờ 2, 4, 8 giây lệch tối đa 20%, Idempotency-Key mới mỗi lần).
 */
export function startAttempt(student, entitlementId) {
  const firstClickAt = Date.now();
  for (let retry = 0; ; retry++) {
    const res = student.call("start", "POST", "/me/attempts", {
      body: { entitlementId },
      headers: { "Idempotency-Key": uuid() },
    });
    const started = res.status >= 200 && res.status < 300 ? json(res) : null;
    if (!started?.attemptId) return { outcome: "start_failed" };

    let view = started;
    const chainStartedAt = Date.now();
    while (view.state === "STARTING") {
      const waited = Date.now() - chainStartedAt;
      if (waited > PREPARING_GIVE_UP_MS) return { outcome: "not_in_progress" };
      sleep((waited > PREPARING_BUSY_AFTER_MS ? PREPARING_SLOW_POLL_MS : PREPARING_FAST_POLL_MS) / 1000);
      const poll = student.call("state_poll", "GET", `/me/attempts/${started.attemptId}`);
      if (poll.status !== 200) continue;
      view = json(poll) ?? view;
    }

    if (view.state === "IN_PROGRESS") {
      startToInProgress.add(Date.now() - firstClickAt);
      return { attemptId: started.attemptId };
    }
    if (view.state === "ABORTED" && view.abortReason === "GENERATION_BUSY") {
      busyServed.add(1);
      if (retry >= BUSY_RETRY_DELAYS_MS.length) {
        return { outcome: "gave_up_busy" };
      }
      sleep(jitter(BUSY_RETRY_DELAYS_MS[retry], BUSY_RETRY_JITTER) / 1000);
      continue;
    }
    return { outcome: "not_in_progress" };
  }
}

export function assetIdsIn(html) {
  const ids = [];
  const re = /data-asset-id="([0-9a-fA-F-]{36})"/g;
  for (let m = re.exec(html ?? ""); m; m = re.exec(html ?? "")) ids.push(m[1]);
  return ids;
}

/** Đáp án ngẫu nhiên như người thi bấm: câu có phương án chọn một phương án, trả lời ngắn gõ một số; dạng khác bỏ qua. */
function answerFor(body) {
  if (body?.type === "SHORT_ANSWER") return { type: "SHORT_ANSWER", text: String(Math.floor(Math.random() * 100)) };
  const options = body?.options ?? [];
  if (options.length > 0) return { type: "SINGLE_CHOICE", optionId: options[Math.floor(Math.random() * options.length)].id };
  return null;
}

/**
 * Các mốc trong lúc làm bài chạy xen kẽ trên một luồng: heartbeat, lưu, nghe audio. Trả hạn nộp theo đồng hồ máy k6.
 * `reloadStateAt` (giờ máy k6): đọc lại `state` một lần ở mốc đó và theo hạn nộp mới; `onReload` nhận phản hồi.
 */
export function takeExam(student, attemptId, state, sessionId, { reloadStateAt = null, onReload = () => {} } = {}) {
  const session = { "X-Attempt-Session": sessionId };
  const deadlineOf = (view) => Date.parse((view.timing === "SHARED" ? view : view.parts.find((p) => p.state === "OPEN")).deadlineAt);
  // Như server-clock.ts của web: hạn nộp là giờ máy chủ, neo theo serverNow vì máy k6 và cty lệch đồng hồ.
  let serverOffsetMs = Date.parse(state.serverNow) - Date.now();
  let serverDeadline = deadlineOf(state);
  const localDeadline = () => serverDeadline - serverOffsetMs;
  const deadlineAt = localDeadline();
  const items = [];
  for (const part of state.parts) {
    if (part.state !== "OPEN") continue;
    for (const item of part.items ?? []) items.push({ partId: part.partId, ...item });
  }
  const thinkMs = ((deadlineAt - Date.now()) * ANSWERING_SHARE_OF_DURATION) / Math.max(1, items.length);
  const useRange = student.auth === "cookie" && Math.random() < CONFIG.rangeShare;
  const seen = new Set();
  let inProgress = true;

  const tasks = [];
  const at = (when, run) => tasks.push({ when, run });

  const heartbeat = () => {
    const res = student.call("heartbeat", "POST", `/me/attempts/${attemptId}/heartbeat`, { headers: session });
    const body = res.status === 200 ? json(res) : null;
    if (body?.serverNow) serverOffsetMs = Date.parse(body.serverNow) - Date.now();
    if (body?.state && body.state !== "IN_PROGRESS") inProgress = false;
    else at(Date.now() + HEARTBEAT_MS, heartbeat);
  };

  const save = (step, body) => {
    const res = student.call(step, "PUT", `/me/attempts/${attemptId}/answers`, { body, headers: session });
    if (res.status === 429) {
      const retryAfter = Number(res.headers["Retry-After"]) || 1;
      at(Date.now() + retryAfter * 1000, () => save(step, body));
    }
  };

  const listen = (assetId) => {
    const opened = student.call("audio_open", "POST", `/me/attempts/${attemptId}/audio/${assetId}/plays`, {
      body: { requestId: uuid() },
      headers: session,
    });
    const play = opened.status === 200 ? json(opened) : null;
    if (!play?.playId) return;
    const url = `/me/attempts/${attemptId}/assets/${assetId}?playId=${encodeURIComponent(play.playId)}`;
    if (useRange) student.call("audio_range", "GET", url, { headers: { Range: "bytes=0-" }, binary: true });
    else student.call("audio_full", "GET", url, { binary: true });
    const playStartedAt = Date.now();
    const endAt = playStartedAt + (play.durationMs ?? 0);
    const progress = () => {
      if (Date.now() >= endAt) {
        student.call("audio_end", "POST", `/me/attempts/${attemptId}/audio/${assetId}/plays/${play.playId}/end`, { headers: session });
        return;
      }
      student.call("audio_progress", "PUT", `/me/attempts/${attemptId}/audio/${assetId}/plays/${play.playId}/progress`, {
        body: { positionMs: Date.now() - playStartedAt },
        headers: session,
      });
      at(Math.min(endAt, Date.now() + AUDIO_PROGRESS_MS), progress);
    };
    at(playStartedAt + AUDIO_PROGRESS_MS, progress);
  };

  const visit = (index) => {
    if (index >= items.length) return;
    const item = items[index];
    const position = { partId: item.partId, itemId: item.itemId };
    for (const id of assetIdsIn(item.content)) {
      if (seen.has(id)) continue;
      seen.add(id);
      student.call("asset_image", "GET", `/me/attempts/${attemptId}/assets/${id}`, { binary: true });
    }
    const audio = (item.attachments ?? []).find((a) => (a.mime ?? "").startsWith("audio/"));
    if (audio && !seen.has(audio.assetId)) {
      seen.add(audio.assetId);
      listen(audio.assetId);
    }
    at(Date.now() + POSITION_DEBOUNCE_MS, () => save("save_position", { position }));
    const answerAt = Date.now() + jitter(thinkMs, 0.5);
    const answer = answerFor(item.questionBody);
    if (answer) {
      const change = { itemId: item.itemId, seq: (item.answerSeq ?? 0) + 1, answer };
      at(answerAt + ANSWER_DEBOUNCE_MS, () => save("save_answer", { changes: [change], position }));
    }
    at(answerAt + ANSWER_DEBOUNCE_MS + 1, () => visit(index + 1));
  };

  if (reloadStateAt !== null) {
    at(reloadStateAt, () => {
      const res = student.call("state_reload", "GET", `/me/attempts/${attemptId}`);
      const view = res.status === 200 ? json(res) : null;
      if (view?.state === "IN_PROGRESS") {
        serverOffsetMs = Date.parse(view.serverNow) - Date.now();
        serverDeadline = deadlineOf(view);
      }
      onReload(view);
    });
  }
  at(Date.now() + HEARTBEAT_MS, heartbeat);
  visit(0);
  while (inProgress && tasks.length > 0) {
    tasks.sort((a, b) => a.when - b.when);
    const next = tasks.shift();
    if (next.when >= localDeadline()) break;
    sleepUntil(next.when);
    next.run();
  }
  return localDeadline();
}

export function checkUsesConsumed(student, entitlementId, attemptsBefore) {
  const attemptsAfter = readAttemptsLeft(student, "uses_check", entitlementId);
  usesChecked.add(1);
  if (attemptsAfter === null || attemptsBefore - attemptsAfter !== 1) usesViolations.add(1);
}

/** Đọc kết quả như trang kết quả: mỗi 3 giây khi còn GRADING, tối đa 120 giây. */
export function awaitResult(student, attemptId) {
  const until = Date.now() + GRADING_POLL_TIMEOUT_MS;
  for (;;) {
    const res = student.call("result", "GET", `/me/attempts/${attemptId}/result`);
    const state = res.status === 200 ? json(res)?.state : null;
    if (state === "SCORED" || state === "PENDING_REVIEW") return "completed";
    if (state === "GRADING_ERROR") return "grading_error";
    if (Date.now() + GRADING_POLL_MS > until) return "no_result";
    sleep(GRADING_POLL_MS / 1000);
  }
}

/** Một người ảo đi trọn buổi thi chuẩn; `takeExamOptions` chuyển cho `takeExam`. */
export function examSession(setupData, takeExamOptions = {}) {
  const vu = __VU;
  const student = new Student(vu);
  const { startAt } = setupData;
  const examStartsAt = startAt + CONFIG.loginWindowSec * 1000;

  sleepUntil(startAt + Math.random() * CONFIG.loginWindowSec * 1000);
  if (!student.login()) return finish(student, "login_failed");

  const exams = student.call("me_exams", "GET", "/me/exams");
  const card = (json(exams)?.items ?? []).find((c) => c.code === CONFIG.examCode);
  if (!card?.entitlementId) return finish(student, "no_entitlement");
  const attemptsBefore = readAttemptsLeft(student, "prepare", card.entitlementId);
  if (attemptsBefore === null) return finish(student, "prepare_failed");

  sleepUntil(examStartsAt + Math.random() * CONFIG.startWindowSec * 1000);
  const started = startAttempt(student, card.entitlementId);
  if (!started.attemptId) return finish(student, started.outcome);
  const { attemptId } = started;

  const claim = student.call("claim_session", "POST", `/me/attempts/${attemptId}/session`, {
    body: { sessionId: uuid(), takeover: false },
  });
  const claimed = claim.status === 200 ? json(claim) : null;
  const stateRes = student.call("state_poll", "GET", `/me/attempts/${attemptId}`);
  const state = stateRes.status === 200 ? json(stateRes) : null;
  if (!claimed?.sessionId || state?.state !== "IN_PROGRESS") {
    checkUsesConsumed(student, card.entitlementId, attemptsBefore);
    return finish(student, "claim_failed");
  }

  const deadlineAt = takeExam(student, attemptId, state, claimed.sessionId, takeExamOptions);
  sleepUntil(deadlineAt + STATE_AFTER_DEADLINE_MS);
  student.call("state_after_deadline", "GET", `/me/attempts/${attemptId}`);
  const outcome = awaitResult(student, attemptId);
  checkUsesConsumed(student, card.entitlementId, attemptsBefore);
  finish(student, outcome);
}

export default function (setupData) {
  examSession(setupData);
}

/** Tổng kết AC-4; biến thể thêm trường riêng qua `extra`, sau mọi trường của buổi thi chuẩn. */
export function summaryOutputs(data, config, extra = {}) {
  const summary = {
    ...buildSummary(data.metrics, {
      sha: config.sha,
      host: config.baseUrl,
      users: config.users,
      scenario: config.scenario,
      network: data.setup_data?.network ?? { rttMs: null, mbps: null },
    }),
    ...extra,
  };
  const extraText = Object.keys(extra).length ? `${JSON.stringify(extra)}\n` : "";
  return {
    stdout: summaryText(summary) + extraText,
    [config.summaryOut]: `${JSON.stringify(summary, null, 2)}\n`,
  };
}

export function handleSummary(data) {
  return summaryOutputs(data, CONFIG);
}
