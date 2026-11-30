// Tên bước, nhãn mã trả về và kết cục của người ảo: dùng chung cho kịch bản k6 và cho tổng kết.
// k6 chỉ đưa số đo con theo tag vào handleSummary khi có threshold khai đúng khóa đó,
// nên mọi tổ hợp bước × nhãn được khai sẵn ở `summaryThresholds`.

export const STEPS = [
  "login",
  "token_refresh",
  "me_exams",
  "prepare",
  "start",
  "state_poll",
  "claim_session",
  "asset_image",
  "audio_open",
  "audio_full",
  "audio_range",
  "audio_progress",
  "audio_end",
  "save_answer",
  "save_position",
  "heartbeat",
  "state_after_deadline",
  "result",
  "uses_check",
];

export const SCENARIOS = ["standard", "deadline-burst", "choice-burst"];

// Bước và kết cục chỉ có ở biến thể; tổng kết của buổi thi chuẩn giữ đúng tập của STEPS, OUTCOMES.
const EXTRA_STEPS = {
  standard: [],
  "deadline-burst": ["state_reload"],
  "choice-burst": ["choose_part", "part_poll"],
};
const EXTRA_OUTCOMES = {
  standard: [],
  "deadline-burst": ["not_realigned"],
  "choice-burst": ["choice_failed", "part_not_open"],
};

export function stepsFor(scenario) {
  return [...STEPS, ...EXTRA_STEPS[scenario]];
}

const EXACT_STATUSES = ["0", "400", "401", "403", "404", "409", "422", "429", "500", "502", "503", "504"];
export const STATUS_LABELS = [...EXACT_STATUSES, "4xx", "5xx", "other"];

export const AUTH_KINDS = ["cookie", "bearer"];

export const OUTCOMES = [
  "completed",
  "login_failed",
  "no_entitlement",
  "prepare_failed",
  "start_failed",
  "gave_up_busy",
  "not_in_progress",
  "claim_failed",
  "grading_error",
  "no_result",
];

export function outcomesFor(scenario) {
  return [...OUTCOMES, ...EXTRA_OUTCOMES[scenario]];
}

export function isErrorStatus(status) {
  return status === 0 || status >= 400;
}

/** Mã lỗi rời rạc (502, 504 tách riêng); mã hiếm gộp theo nhóm để tập nhãn hữu hạn. */
export function statusLabel(status) {
  const exact = String(status);
  if (EXACT_STATUSES.includes(exact)) return exact;
  if (status >= 400 && status < 500) return "4xx";
  if (status >= 500 && status < 600) return "5xx";
  return "other";
}

export const METRIC = {
  stepDuration: "step_duration",
  stepRequests: "step_requests",
  stepErrors: "step_errors",
  authRequests: "auth_requests",
  authErrors: "auth_errors",
  vuOutcome: "vu_outcome",
  busyServed: "generation_busy_served",
  startToInProgress: "start_to_in_progress",
  usesChecked: "uses_checked",
  usesViolations: "uses_violations",
};

export function submetricKey(name, tags) {
  return `${name}{${Object.entries(tags).map(([k, v]) => `${k}:${v}`).join(",")}}`;
}

export function summaryThresholds(scenario = "standard") {
  const t = {};
  for (const step of stepsFor(scenario)) {
    t[submetricKey(METRIC.stepDuration, { step })] = ["max>=0"];
    t[submetricKey(METRIC.stepRequests, { step })] = ["count>=0"];
    for (const status of STATUS_LABELS) {
      t[submetricKey(METRIC.stepErrors, { step, status })] = ["count>=0"];
    }
  }
  for (const auth of AUTH_KINDS) {
    t[submetricKey(METRIC.authRequests, { auth })] = ["count>=0"];
    t[submetricKey(METRIC.authErrors, { auth })] = ["count>=0"];
    for (const outcome of outcomesFor(scenario)) {
      t[submetricKey(METRIC.vuOutcome, { auth, outcome })] = ["count>=0"];
    }
  }
  return t;
}
