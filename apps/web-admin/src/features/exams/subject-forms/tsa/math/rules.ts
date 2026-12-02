import { percentSum } from "../../../percentages";
import { resolveCounts } from "../../../row-counts";
import type { BlockMatrix, ExamSection, QuestionBlock } from "../../../types";
import type { BlockingIssue, FormBlockingRule } from "../../blocking";

/**
 * Luật chặn lưu của môn Toán TSA ở form DS, cùng mã và đích với `KindStructureRuleSet.percentRows` của máy chủ (D-97):
 * dòng tỷ lệ không trộn với dòng số, tổng tỷ lệ dòng đủ 100 %, dòng không nhận 0 câu (D-28); và tỷ lệ của ô ma trận
 * nhận tối đa một chữ số thập phân (B9 W3).
 */

export const ROW_PERCENT_FIELD = "questionPercent";

const singleRow = (block: QuestionBlock) => block.omitted !== true && block.questionType !== "QUESTION_SET" && block.questionType !== "CLOZE";

/** Hai dòng đơn trở lên cùng môn: dòng tỷ lệ và dòng số (hoặc dòng lấy phần còn lại) không ở chung một môn. */
export const rowFormMixedRule: FormBlockingRule = (section) => {
  const rows = section.blocks.filter(singleRow);
  if (!rows.some((block) => block.questionPercent !== undefined)) return [];
  return rows
    .filter((block) => block.questionPercent === undefined)
    .map((block): BlockingIssue => ({ code: "ROW_FORM_MIXED", sectionId: section.id, blockId: block.id, field: ROW_PERCENT_FIELD, message: { key: "math.issues.rowFormMixed" } }));
};

export const percentTotalRule: FormBlockingRule = (section) => {
  const values = section.blocks.filter((block) => singleRow(block) && block.questionPercent !== undefined).map((block) => block.questionPercent!);
  if (values.length === 0) return [];
  const sum = percentSum(values);
  if (sum === 100) return [];
  return [{ code: "PERCENT_TOTAL_INVALID", sectionId: section.id, blockId: null, field: "blocks.questionPercent", message: { key: "math.issues.percentTotal", values: { sum: String(sum).replace(".", ",") } } }];
};

/** Dòng tỷ lệ 0 %, hoặc tỷ lệ dương quy ra 0 câu trên mục tiêu (D-28). Tổng chưa đủ 100 % thì chỉ báo dòng 0 %. */
export const rowZeroRule: FormBlockingRule = (section) => {
  const counts = resolveCounts(section);
  return section.blocks
    .filter((block) => singleRow(block) && block.questionPercent !== undefined)
    .filter((block) => block.questionPercent === 0 || counts.of(block.id) === 0)
    .map((block): BlockingIssue => ({
      code: "ROW_COUNT_NOT_POSITIVE",
      sectionId: section.id,
      blockId: block.id,
      field: ROW_PERCENT_FIELD,
      message: section.questionCount === null ? { key: "math.issues.rowZeroPercent" } : { key: "math.issues.rowZero", values: { count: section.questionCount } },
    }));
};

const tooPrecise = (value: number) => Math.abs(Math.round(value * 10) - value * 10) > 1e-9;

function preciseCodes(matrix: BlockMatrix | null | undefined): string[] {
  if (!matrix || matrix.unit !== "PERCENT") return [];
  const values =
    matrix.mode === "COMBINED"
      ? matrix.cells.map((cell) => ({ code: `${cell.gradeCode}:${cell.difficultyCode}`, value: cell.value }))
      : [...matrix.byGrade.map((item) => ({ code: `byGrade:${item.code}`, value: item.value })), ...matrix.byDifficulty.map((item) => ({ code: `byDifficulty:${item.code}`, value: item.value }))];
  return values.filter((item) => tooPrecise(item.value)).map((item) => item.code);
}

/** Tỷ lệ ở ma trận môn và ma trận dòng nhận tối đa một chữ số thập phân (37,55 bị chặn); ô chung của 9 kỳ giữ hai chữ số. */
export const percentDecimalsRule: FormBlockingRule = (section) => {
  const issues: BlockingIssue[] = preciseCodes(section.matrix).map((code) => ({
    code: "PERCENT_DECIMALS",
    sectionId: section.id,
    blockId: null,
    field: `matrix.${code}`,
    message: { key: "math.issues.percentDecimals" },
  }));
  for (const block of section.blocks) {
    if (block.omitted === true) continue;
    if (block.questionPercent !== undefined && block.questionPercent !== null && tooPrecise(block.questionPercent)) {
      issues.push({ code: "PERCENT_DECIMALS", sectionId: section.id, blockId: block.id, field: ROW_PERCENT_FIELD, message: { key: "math.issues.percentDecimals" } });
    }
    for (const code of preciseCodes(block.matrix)) {
      issues.push({ code: "PERCENT_DECIMALS", sectionId: section.id, blockId: block.id, field: `matrix.${code}`, message: { key: "math.issues.percentDecimals" } });
    }
  }
  return issues;
};

export const mathRowRules: readonly FormBlockingRule[] = [rowFormMixedRule, percentTotalRule, rowZeroRule, percentDecimalsRule];

/** Dùng cho bộ đếm lỗi của mục: mục đang có lỗi tỷ lệ dòng nào không. */
export function rowPercentIssues(section: ExamSection): BlockingIssue[] {
  return [rowFormMixedRule, percentTotalRule, rowZeroRule].flatMap((rule) => rule(section, { kindCode: "TSA", form: "ROWS" }));
}
