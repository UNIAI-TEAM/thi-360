import { expect } from "@playwright/test";
import { ADMIN_URL, type AdminApi } from "./editor-qa";

/**
 * Bước "Thiết lập điểm" của bài thi (UNI-1744 v2): câu hỏi không còn mang điểm, điểm nằm ở biểu điểm của bài
 * (mặc định loại đề + ghi đè cấp môn/phần theo dạng câu) và công bố bị chặn (`EXAM_SCORING_INCOMPLETE`) khi còn ô
 * thiếu hoặc chưa đủ quy tắc, hoặc "Cần kiểm tra lại".
 */

interface ScoringRuleLite {
  mode: "FIXED_POINTS" | "COUNT_TABLE" | "PER_UNIT" | "ALL_OR_NOTHING" | "MULTI_ANSWER" | "MANUAL" | "QUESTION_POINTS";
  points?: number | null;
  unitPoints?: number | null;
  levels?: number[] | null;
  multiAnswer?: {
    tables?: Record<string, number[]> | null;
    wrongPolicy?: "IGNORE" | "DEDUCT_PER_WRONG" | "ZERO_QUESTION" | null;
    wrongPenalty?: number | null;
    nonNegative?: boolean | null;
  } | null;
  wrongPoints?: number | null;
  blankPoints?: number | null;
}

interface ScoringOverrideLite {
  scope: "PART" | "SUBJECT";
  partId?: string | null;
  subjectCode?: string | null;
  questionType: string;
  rule?: ScoringRuleLite | null;
  ruleTemplateCode?: string | null;
  inputMode?: "PER_QUESTION" | "PART_TOTAL";
  partTotal?: number | null;
  status?: "OFFICIAL" | "CONVENTION" | "UNDEFINED";
  source?: string | null;
}

interface ScoringCellLite {
  cellKey: string;
  partId: string;
  subjectCode?: string | null;
  questionType: string;
  effectiveRule?: ScoringRuleLite | null;
  maxPerQuestion?: number | null;
  needsReview?: boolean;
  issues?: Array<{ code: string; blocking: boolean }>;
}

interface ExamScoringLite {
  revision: number;
  examRule?: ScoringRuleLite | null;
  overrides?: ScoringOverrideLite[];
  cells: ScoringCellLite[];
  blocking: boolean;
}

async function getExamScoring(admin: AdminApi, examId: string): Promise<ExamScoringLite> {
  const res = await admin.api.get(`${ADMIN_URL}/api/v1/admin/exams/${examId}/scoring`, { headers: admin.headers });
  expect(res.status(), `GET scoring ${examId}: ${await res.text()}`).toBe(200);
  return (await res.json()) as ExamScoringLite;
}

/**
 * Bảo đảm biểu điểm của bài nháp đủ để công bố: ô nào còn lỗi chặn thì đặt ghi đè cấp phần (Tự luận: MANUAL;
 * dạng khác, kể cả câu nhiều đáp án thiếu mức: ALL_OR_NOTHING hoặc FIXED_POINTS, sai 0, bỏ trống 0), giữ điểm tối đa
 * đang hiện của ô nếu có, không thì `opts.points` (mặc định 1). Đồng thời xác nhận `reviewedCellKeys` cho các ô cần
 * kiểm tra lại.
 *
 * Trả `true` khi đã lưu thay đổi: máy chủ chép điểm vào cấu trúc nên kết quả "Kiểm tra cấu hình" trước đó đã cũ, người gọi
 * phải kiểm tra lại trước khi công bố (xem {@link recheckExam}).
 */
export async function ensureExamScoring(admin: AdminApi, examId: string, opts: { points?: number } = {}): Promise<boolean> {
  const sheet = await getExamScoring(admin, examId);
  if (!sheet.blocking) return false;
  const overrides: ScoringOverrideLite[] = [...(sheet.overrides ?? [])];
  const reviewedCellKeys: string[] = [];
  let fixed = 0;

  for (const cell of sheet.cells) {
    if (cell.needsReview) {
      reviewedCellKeys.push(cell.cellKey);
      fixed += 1;
    }
    const blocking = (cell.issues ?? []).filter((issue) => issue.blocking).map((issue) => issue.code);
    const nonReviewBlocking = blocking.filter((code) => code !== "SCORING_NEEDS_REVIEW");
    if (nonReviewBlocking.length === 0) continue;

    fixed += 1;
    const upsertPartOverride = (rule: ScoringRuleLite) => {
      const idx = overrides.findIndex(
        (ov) =>
          ov.scope === "PART" &&
          ov.partId === cell.partId &&
          (ov.subjectCode ?? null) === (cell.subjectCode ?? null) &&
          ov.questionType === cell.questionType,
      );
      const next: ScoringOverrideLite = {
        scope: "PART",
        partId: cell.partId,
        ...(cell.subjectCode ? { subjectCode: cell.subjectCode } : {}),
        questionType: cell.questionType,
        rule,
        inputMode: "PER_QUESTION",
        status: "CONVENTION",
        source: "E2E fixture",
      };
      if (idx >= 0) overrides[idx] = next;
      else overrides.push(next);
    };

    const effective = cell.effectiveRule ?? null;
    if (effective && nonReviewBlocking.every((code) => code === "SCORING_BASIS_INCOMPLETE")) {
      upsertPartOverride(effective);
      continue;
    }
    const kept = Number(cell.maxPerQuestion ?? effective?.points ?? 0);
    const points = kept > 0 ? kept : (opts.points ?? 1);
    const rule: ScoringRuleLite =
      cell.questionType === "ESSAY"
        ? { mode: "MANUAL", points }
        : cell.questionType === "MULTIPLE_CHOICE"
          ? { mode: "ALL_OR_NOTHING", points, wrongPoints: 0, blankPoints: 0 }
          : { mode: "FIXED_POINTS", points, wrongPoints: 0, blankPoints: 0 };
    upsertPartOverride(rule);
  }
  if (fixed === 0) return false;
  const res = await admin.api.put(`${ADMIN_URL}/api/v1/admin/exams/${examId}/scoring`, {
    headers: admin.headers,
    data: {
      expectedRevision: sheet.revision,
      ...(sheet.examRule ? { examRule: sheet.examRule } : {}),
      overrides,
      reviewedCellKeys,
    },
  });
  expect(res.status(), `PUT scoring ${examId}: ${await res.text()}`).toBe(200);
  return true;
}

/** Chạy lại "Kiểm tra cấu hình" bằng API (200 ngay, hoặc 202 rồi chờ kết quả mới nhất); trả kết quả thô. */
export async function recheckExam(admin: AdminApi, examId: string, timeout = 180_000): Promise<unknown> {
  const res = await admin.api.post(`${ADMIN_URL}/api/v1/admin/exams/${examId}/check`, {
    headers: admin.headers,
    data: { scope: "EXAM" },
    timeout,
  });
  const text = await res.text();
  if (res.status() === 200) return JSON.parse(text) as unknown;
  expect(res.status(), text).toBe(202);
  let latest: unknown = null;
  await expect
    .poll(
      async () => {
        const polled = await admin.api.get(`${ADMIN_URL}/api/v1/admin/exams/${examId}/check`, { headers: admin.headers });
        if (!polled.ok()) return null;
        const json = (await polled.json()) as { status?: string } | null;
        if (!json?.status || json.status === "RUNNING") return null;
        latest = json;
        return json.status;
      },
      { timeout, message: `Chờ kết quả kiểm tra bài ${examId}` },
    )
    .not.toBeNull();
  return latest;
}
