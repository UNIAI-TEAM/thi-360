// Biến thể hết giờ dồn (đặc tả mục 5, R-8): buổi thi chuẩn, nhưng sau khi mọi lượt đã IN_PROGRESS,
// perf/seed/deadline-align.mjs dời hạn nộp của cả N lượt vào một khoảng 10 giây; mỗi người ảo đọc lại `state` một lần.
// Kịch bản và công cụ dùng chung mốc ALIGN_AT (giờ máy cty, ISO hoặc epoch ms):
//   ALIGN_AT=$(( $(date +%s%3N) + (LOGIN_WINDOW_SEC + START_WINDOW_SEC + 180) * 1000 ))
//   k6 run -e USERS=1000 -e ALIGN_AT=$ALIGN_AT perf/k6/scenarios/deadline-burst.js
//   node perf/seed/deadline-align.mjs --at $ALIGN_AT --expect 1000
import { Counter } from "k6/metrics";
import { parseConfig } from "../config.mjs";
import { ENV, examSession, scenarioOptions, setup as standardSetup, summaryOutputs } from "../exam-session.js";

const CONFIG = parseConfig(ENV, "deadline-burst");

function epochMs(raw) {
  const ms = /^\d+$/.test(raw ?? "") ? Number(raw) : Date.parse(raw ?? "");
  if (!Number.isFinite(ms)) throw new Error(`ALIGN_AT phải là ISO 8601 hoặc epoch ms, nhận "${raw}"`);
  return ms;
}

const ALIGN_AT = epochMs(ENV.ALIGN_AT);
// deadline-align bắt đầu khoảng đích ít nhất 60 giây sau commit; đọc lại state trong [ALIGN_AT + 20 s, + 30 s).
const RELOAD_AFTER_ALIGN_MS = 20_000;
const RELOAD_SPREAD_MS = 10_000;
const MIN_LEAD_MS = 60_000;
// Hạn mới hợp lệ nếu nằm trong [ALIGN_AT + 60 s, ALIGN_AT + 5 phút]; ngoài khoảng là deadline-align chưa chạy hoặc chạy sai mốc.
const MAX_LEAD_MS = 5 * 60_000;
// Mọi lượt phải đã IN_PROGRESS trước ALIGN_AT: bắt đầu rải trong START_WINDOW_SEC cộng thời gian chờ sinh đề và tự thử lại.
const MIN_ALIGN_AFTER_START_WINDOW_MS = 60_000;

export const options = scenarioOptions(CONFIG);

const reloads = new Counter("deadline_reloads");
const realigned = new Counter("deadline_realigned");

export function setup() {
  const data = standardSetup();
  const startWindowEnd = data.startAt + (CONFIG.loginWindowSec + CONFIG.startWindowSec) * 1000;
  if (ALIGN_AT < startWindowEnd + MIN_ALIGN_AFTER_START_WINDOW_MS) {
    throw new Error(
      `ALIGN_AT ${new Date(ALIGN_AT).toISOString()} quá sớm: phải sau ${new Date(startWindowEnd + MIN_ALIGN_AFTER_START_WINDOW_MS).toISOString()}`,
    );
  }
  console.log(`[deadline-burst] ALIGN_AT=${new Date(ALIGN_AT).toISOString()} examStartsAt=${new Date(data.startAt + CONFIG.loginWindowSec * 1000).toISOString()}`);
  return data;
}

function isRealigned(view) {
  if (view?.state !== "IN_PROGRESS") return false;
  const timed = view.timing === "SHARED" ? view : view.parts.find((p) => p.state === "OPEN");
  const lead = Date.parse(timed?.deadlineAt) - ALIGN_AT;
  return lead >= MIN_LEAD_MS && lead <= MAX_LEAD_MS;
}

export default function (setupData) {
  examSession(setupData, {
    reloadStateAt: ALIGN_AT + RELOAD_AFTER_ALIGN_MS + Math.random() * RELOAD_SPREAD_MS,
    onReload: (view) => {
      reloads.add(1);
      if (isRealigned(view)) realigned.add(1);
    },
  });
}

export function handleSummary(data) {
  const count = (name) => data.metrics[name]?.values?.count ?? 0;
  return summaryOutputs(data, CONFIG, {
    deadlineBurst: {
      alignAt: new Date(ALIGN_AT).toISOString(),
      reloads: count("deadline_reloads"),
      realigned: count("deadline_realigned"),
    },
  });
}
