import { sectionGroups } from "../components/exam-structure-draft";
import { OVER_BUDGET } from "../difficulty-budget";
import type { ExamDetail, ExamKindStructureRules, ExamPart, ExamScope, ExamSection } from "../types";
import type { KindPanels } from "./kind-panel-types";
import { KIND_PANELS, panelsFor } from "./kind-panels";
import { matrixBlockingRule } from "./matrix-blocking";
import type { RawInputEntry } from "./raw-input-store";
import type { SubjectFormPins } from "./selection";
import { rowFormBlockingRule } from "./row-blocking";

export interface BlockingIssue {
  code: string;
  sectionId: string;
  /** `null`: lỗi của cả môn. */
  blockId: string | null;
  /** Tên ô để đưa focus tới (`data-form-field`); bỏ trống thì dùng ô mặc định của biểu mẫu. */
  field: string | null;
  /** Câu báo riêng của luật cắm (`rowRules`), khóa dưới `exams.tsa`; bỏ trống dùng câu chung. */
  message?: { key: string; values?: Record<string, string | number> };
}

interface FormBlockingContext {
  kindCode: string;
  form: "MATRIX" | "ROWS";
  scope?: ExamScope;
  rules?: ExamKindStructureRules | null;
}

/** Một luật chặn lưu: nhận một môn đang dùng MT/DS và trả các lỗi của môn đó. */
export type FormBlockingRule = (section: ExamSection, context: FormBlockingContext) => BlockingIssue[];

const FORM_BLOCKING_RULES: readonly FormBlockingRule[] = [matrixBlockingRule, rowFormBlockingRule];

interface FormBlockingInput {
  exam: Pick<ExamDetail, "kind" | "buildMode">;
  draft: readonly ExamPart[];
  pinnedForms: SubjectFormPins;
  rawInputs: readonly RawInputEntry[];
  scope?: ExamScope;
  rules?: ExamKindStructureRules | null;
  panels?: KindPanels;
}

export function formBlockingIssues({ exam, draft, pinnedForms, rawInputs, scope, rules = null, panels = KIND_PANELS }: FormBlockingInput): BlockingIssue[] {
  const issues: BlockingIssue[] = [];
  for (const part of draft) {
    for (const group of sectionGroups(part)) {
      for (const section of group.sections) {
        const form = pinnedForms[section.id]?.form;
        if (form === "MATRIX" || form === "ROWS") {
          const context: FormBlockingContext = { kindCode: exam.kind, form, scope, rules };
          const plugged = form === "ROWS" ? (panelsFor(panels, exam.kind, section.subjectCode)?.rowRules ?? []) : [];
          for (const rule of [...FORM_BLOCKING_RULES, ...plugged]) issues.push(...rule(section, context));
        }
        for (const entry of rawInputs) {
          // Màn MD tự báo số gõ dở của nó; chỉ giá trị vượt ngân sách độ khó (R-16) chặn lưu.
          if (!form || (form === "DEFAULT" && entry.code !== OVER_BUDGET)) continue;
          if (entry.sectionId === section.id) issues.push({ code: entry.code, sectionId: section.id, blockId: entry.blockId, field: entry.field });
        }
      }
    }
  }
  return issues;
}
