import type { KindPanels, SubjectPanels } from "./kind-panel-types";
import { AnswerQuotas } from "./tsa/answer-quotas";
import { mathPanels } from "./tsa/math";
import { MatrixUnit } from "./tsa/matrix-unit";
import { readingPanels } from "./tsa/reading";
import { sciencePanels } from "./tsa/science";

const shared = { AnswerQuotas, MatrixUnit };
const science: SubjectPanels = { ...sciencePanels, ...shared };

/** Điểm cắm theo kỳ và môn (plan B3); cặp không có ở đây giữ màn chung. */
export const KIND_PANELS: KindPanels = {
  TSA: {
    TOAN: { ...mathPanels, ...shared },
    VAN: { ...readingPanels, ...shared },
    LY: science,
    HOA: science,
    SINH: science,
  },
};

export function panelsFor(panels: KindPanels, kindCode: string, subjectCode: string): SubjectPanels | null {
  return panels[kindCode]?.[subjectCode] ?? null;
}
