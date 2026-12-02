import type { KindPanels, SubjectPanels } from "./kind-panel-types";
import { AnswerQuotas, answerQuotaRule } from "./tsa/answer-quotas";
import { mathPanels } from "./tsa/math";
import { MatrixUnit } from "./tsa/matrix-unit";
import { readingPanels } from "./tsa/reading";
import { sciencePanels } from "./tsa/science";

/** Danh sách chỉ tiêu dạng và đơn vị ma trận dùng chung năm cặp; luật của danh sách nối sau luật riêng của môn (D-127). */
const withShared = (panels: Omit<SubjectPanels, "AnswerQuotas" | "MatrixUnit">): SubjectPanels => ({
  ...panels,
  AnswerQuotas,
  MatrixUnit,
  rowRules: [...panels.rowRules, answerQuotaRule],
});
const science = withShared(sciencePanels);

/** Điểm cắm theo kỳ và môn (plan B3); cặp không có ở đây giữ màn chung. */
export const KIND_PANELS: KindPanels = {
  TSA: {
    TOAN: withShared(mathPanels),
    VAN: withShared(readingPanels),
    LY: science,
    HOA: science,
    SINH: science,
  },
};

export function panelsFor(panels: KindPanels, kindCode: string, subjectCode: string): SubjectPanels | null {
  return panels[kindCode]?.[subjectCode] ?? null;
}
