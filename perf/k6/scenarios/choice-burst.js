// Biến thể chọn phần dồn (đặc tả mục 5, R-8 AC-56): 1000 người làm đề HSA phạm vi FULL của perf/seed/hsa-full.mjs.
// Phần đầu hết giờ trong khoảng bắt đầu 120 giây; mỗi người chọn phần ngay khi được chọn, hỏi trạng thái như web tới
// khi phần đã chọn OPEN (không bấm thử lại bằng tay), làm phần đó tới hết giờ rồi đọc kết quả.
// CHOICE_OPTION (bắt buộc): ANH, hoặc SCIENCE (tổ hợp 3/5 môn chia đều, cố định theo số thứ tự người ảo).
//   k6 run -e USERS=20 -e CHOICE_OPTION=SCIENCE perf/k6/scenarios/choice-burst.js
import { sleep } from "k6";
import { Counter, Rate, Trend } from "k6/metrics";
import { parseConfig } from "../config.mjs";
import {
  ENV,
  HEARTBEAT_MS,
  STATE_AFTER_DEADLINE_MS,
  Student,
  awaitResult,
  checkUsesConsumed,
  finish,
  json,
  readAttemptsLeft,
  scenarioOptions,
  sleepUntil,
  startAttempt,
  summaryOutputs,
  takeExam,
  uuid,
} from "../exam-session.js";
import {
  CHOICE_OPTIONS,
  CHOICE_PART,
  FIRST_PART,
  HSA_FULL_EXAM_CODE,
  SCIENCE,
  combinations,
} from "../../seed/hsa-full.exam.mjs";

export { setup } from "../exam-session.js";

const CONFIG = parseConfig({ EXAM_CODE: HSA_FULL_EXAM_CODE, ...ENV }, "choice-burst");
const CHOICE_OPTION = ENV.CHOICE_OPTION ?? "";
if (!CHOICE_OPTIONS.includes(CHOICE_OPTION)) {
  throw new Error(`CHOICE_OPTION phải là một trong ${CHOICE_OPTIONS.join(", ")}, nhận "${CHOICE_OPTION}"`);
}
const SCIENCE_COMBOS = combinations(SCIENCE.subjects, SCIENCE.choose);
const comboLabel = (subjects) => subjects.join("-");

const PART_POLL_MS = 1500; // attempt-player.tsx: hỏi lại state mỗi 1,5 giây khi phần đang GENERATING
const AWAITING_CHOICE_TIMEOUT_MS = 60_000;
const OPEN_WITHIN_MS = 60_000; // AC-56
// Máy chủ tự thử lại sau 30 giây rồi 2 phút (PartGenerationRetryWorker, quét mỗi 30 giây); hạn chờ phủ hai lượt đó
// cùng thời gian sinh, nhưng dừng trước lượt thứ ba (5 phút): còn GENERATION_FAILED lúc hết hạn là người phải bấm thử lại.
const PART_OPEN_TIMEOUT_MS = 300_000;
const FAILED_REREAD_MS = 30_000;
const GRADING_BOUND_SEC = 120;

const base = scenarioOptions(
  CONFIG,
  CONFIG.loginWindowSec +
    CONFIG.startWindowSec +
    (FIRST_PART.minutes + CHOICE_PART.minutes) * 60 +
    (AWAITING_CHOICE_TIMEOUT_MS + PART_OPEN_TIMEOUT_MS) / 1000 +
    GRADING_BOUND_SEC +
    300,
);
// k6 chỉ đưa số đo con theo tag vào handleSummary khi có threshold đúng khóa đó.
export const options = {
  ...base,
  thresholds: {
    ...base.thresholds,
    ...Object.fromEntries(SCIENCE_COMBOS.map((c) => [`choice_combination{combo:${comboLabel(c)}}`, ["count>=0"]])),
  },
};

const choiceToOpen = new Trend("choice_to_open", true);
const openWithin60s = new Rate("choice_open_within_60s");
const generationFailures = new Counter("choice_generation_failures");
const generationBusy = new Counter("choice_generation_busy");
const partsWithFailure = new Counter("choice_parts_with_failure");
const manualRetryNeeded = new Counter("choice_manual_retry_needed");
const choiceCombination = new Counter("choice_combination");

const choicePart = (view) => (view?.parts ?? []).find((p) => p.state === "AWAITING_CHOICE");

/**
 * Thân chọn phần như web (`attempt-player.tsx` handleConfirmPartChoice): `optionCode`, và `subjectCodes` khi phương án
 * là chọn môn. Phương án lấy theo CHOICE_OPTION; tổ hợp môn của người ảo thứ `vu` là tổ hợp thứ `(vu - 1) mod 10`.
 */
function choiceBody(afterStartChoices, part, vu) {
  const spec = afterStartChoices.find((c) => c.ord === part.ord || c.partCode === part.partCode);
  const option = spec?.options?.find((o) => o.code === CHOICE_OPTION);
  if (!option) return null;
  if (!(option.chooseSubjects > 0)) return { optionCode: option.code };
  const offered = (option.subjects ?? []).map((s) => s.code);
  const subjects = SCIENCE_COMBOS[(vu - 1) % SCIENCE_COMBOS.length];
  if (option.chooseSubjects !== subjects.length || subjects.some((s) => !offered.includes(s))) return null;
  return { optionCode: option.code, subjectCodes: subjects };
}

/**
 * `generationTries` là số lần sinh lỗi liên tiếp, chỉ có trong phản hồi chọn phần (state không có);
 * mỗi lần tăng tính là một lần sinh lỗi, gán theo `generationError` mới nhất.
 */
function generationTracker() {
  let tries = 0;
  return {
    observe(res) {
      const body = res.status >= 200 && res.status < 300 ? json(res) : null;
      const now = body?.generationTries ?? 0;
      if (now <= tries) return;
      if (tries === 0) partsWithFailure.add(1);
      generationFailures.add(now - tries);
      if (body.generationError === "GENERATION_BUSY") generationBusy.add(now - tries);
      tries = now;
    },
  };
}

/** Sau hạn phần đầu: gọi lại state 500 ms sau hạn như web, rồi hỏi tiếp tới khi phần tự chọn chờ chọn. */
function awaitChoicePart(student, attemptId, deadlineAt) {
  sleepUntil(deadlineAt + STATE_AFTER_DEADLINE_MS);
  const res = student.call("state_after_deadline", "GET", `/me/attempts/${attemptId}`);
  let view = res.status === 200 ? json(res) : null;
  const until = Date.now() + AWAITING_CHOICE_TIMEOUT_MS;
  while (!choicePart(view) && Date.now() < until) {
    if (view && view.state !== "IN_PROGRESS") return null;
    sleep(PART_POLL_MS / 1000);
    const poll = student.call("part_poll", "GET", `/me/attempts/${attemptId}`);
    if (poll.status === 200) view = json(poll) ?? view;
  }
  return choicePart(view) ?? null;
}

/**
 * Chọn phần rồi hỏi state mỗi 1,5 giây (heartbeat 30 giây như web) tới khi phần OPEN. Khi phần ở GENERATION_FAILED,
 * gửi lại đúng yêu cầu chọn với cùng Idempotency-Key để đọc `generationTries` (máy chủ trả trạng thái hiện tại, không
 * sinh lại), mỗi 30 giây; không gọi /retry. Trả state có phần đã mở, hoặc kết cục lỗi.
 */
function chooseAndAwaitOpen(student, attemptId, sessionId, part, body) {
  const key = uuid();
  const choose = () =>
    student.call("choose_part", "POST", `/me/attempts/${attemptId}/parts/${part.partId}/choice`, {
      body,
      headers: { "Idempotency-Key": key, "X-Attempt-Session": sessionId },
    });
  const tracker = generationTracker();
  const chosenAt = Date.now();
  const chosen = choose();
  if (chosen.status !== 200 && chosen.status !== 202) {
    openWithin60s.add(false);
    return { outcome: "choice_failed" };
  }
  tracker.observe(chosen);
  if (body.subjectCodes) choiceCombination.add(1, { combo: comboLabel(body.subjectCodes) });

  let partState = null;
  let view = null;
  let nextHeartbeat = Date.now() + HEARTBEAT_MS;
  let nextReread = 0;
  for (;;) {
    if (Date.now() >= nextHeartbeat) {
      student.call("heartbeat", "POST", `/me/attempts/${attemptId}/heartbeat`, { headers: { "X-Attempt-Session": sessionId } });
      nextHeartbeat = Date.now() + HEARTBEAT_MS;
    }
    const poll = student.call("part_poll", "GET", `/me/attempts/${attemptId}`);
    if (poll.status === 200) {
      view = json(poll);
      if (view?.state !== "IN_PROGRESS") break;
      partState = view.parts.find((p) => p.partId === part.partId)?.state;
      if (partState === "OPEN") break;
      if (partState === "GENERATION_FAILED" && Date.now() >= nextReread) {
        tracker.observe(choose());
        nextReread = Date.now() + FAILED_REREAD_MS;
      }
    }
    if (Date.now() - chosenAt >= PART_OPEN_TIMEOUT_MS) break;
    sleep(PART_POLL_MS / 1000);
  }

  const openedIn = Date.now() - chosenAt;
  openWithin60s.add(partState === "OPEN" && openedIn <= OPEN_WITHIN_MS);
  if (partState !== "OPEN") {
    if (partState === "GENERATION_FAILED") manualRetryNeeded.add(1);
    return { outcome: "part_not_open" };
  }
  choiceToOpen.add(openedIn);
  return { view };
}

export default function (setupData) {
  const student = new Student(__VU);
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
  const end = (outcome) => {
    checkUsesConsumed(student, card.entitlementId, attemptsBefore);
    finish(student, outcome);
  };

  const claim = student.call("claim_session", "POST", `/me/attempts/${attemptId}/session`, {
    body: { sessionId: uuid(), takeover: false },
  });
  const sessionId = claim.status === 200 ? json(claim)?.sessionId : null;
  const stateRes = student.call("state_poll", "GET", `/me/attempts/${attemptId}`);
  const state = stateRes.status === 200 ? json(stateRes) : null;
  if (!sessionId || state?.state !== "IN_PROGRESS") return end("claim_failed");

  const part = awaitChoicePart(student, attemptId, takeExam(student, attemptId, state, sessionId));
  const prepare = part ? student.call("prepare", "GET", `/me/entitlements/${card.entitlementId}/prepare`) : null;
  const body = prepare?.status === 200 ? choiceBody(json(prepare)?.afterStartChoices ?? [], part, __VU) : null;
  if (!body) {
    openWithin60s.add(false);
    return end("choice_failed");
  }

  const opened = chooseAndAwaitOpen(student, attemptId, sessionId, part, body);
  if (!opened.view) return end(opened.outcome);

  // Phần đã chọn là phần cuối: làm tới hết giờ thì lượt tự đóng, không còn IN_PROGRESS.
  const deadlineAt = takeExam(student, attemptId, opened.view, sessionId);
  sleepUntil(deadlineAt + STATE_AFTER_DEADLINE_MS);
  student.call("state_after_deadline", "GET", `/me/attempts/${attemptId}`);
  end(awaitResult(student, attemptId));
}

function trend(metrics, name) {
  const v = metrics[name]?.values;
  if (!v?.count) return { count: 0, p50: null, p95: null, p99: null, max: null };
  return { count: v.count, p50: v.med, p95: v["p(95)"], p99: v["p(99)"], max: v.max };
}

export function handleSummary(data) {
  const m = data.metrics;
  const within = m["choice_open_within_60s"]?.values;
  const count = (name) => m[name]?.values?.count ?? 0;
  return summaryOutputs(data, CONFIG, {
    choiceBurst: {
      examCode: CONFIG.examCode,
      option: CHOICE_OPTION,
      combinations:
        CHOICE_OPTION === "SCIENCE"
          ? Object.fromEntries(SCIENCE_COMBOS.map((c) => [comboLabel(c), count(`choice_combination{combo:${comboLabel(c)}}`)]))
          : null,
      reachedChoice: within ? within.passes + within.fails : 0,
      choiceToOpenMs: trend(m, "choice_to_open"),
      openWithin60s: within && within.passes + within.fails > 0 ? within.rate : null,
      generationFailures: count("choice_generation_failures"),
      generationBusy: count("choice_generation_busy"),
      partsWithFailure: count("choice_parts_with_failure"),
      manualRetryNeeded: count("choice_manual_retry_needed"),
    },
  });
}
