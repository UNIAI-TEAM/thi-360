import type { ComponentType } from "react";
import type { ContentReference } from "@/features/content/types";
import type { MatrixLabels } from "../components/block-matrix-editor";
import type { MatrixAxes } from "../matrix";
import type { ResolvedCounts } from "../row-counts";
import type { ExamKindStructureRules, ExamPart, ExamScope, ExamSection, QuestionBlock } from "../types";
import type { FormBlockingRule } from "./blocking";
import type { RawInputStore } from "./raw-input-store";
import type { SubjectFormEntry } from "./registry";

/** Dữ liệu màn môn đưa cho mọi điểm cắm (plan B3). Thành phần cắm chỉ sửa bản đang soạn qua `onChange`. */
export interface KindPanelProps {
  section: ExamSection;
  part: ExamPart;
  scope: ExamScope;
  entry: SubjectFormEntry;
  subjectName: string;
  /** Mục tiêu của môn; `null` khi chưa biết. */
  count: number | null;
  counts: ResolvedCounts;
  /** Luật cấu trúc của kỳ; `null` khi chưa tải xong. */
  rules: ExamKindStructureRules | null;
  axes: MatrixAxes;
  labels: MatrixLabels;
  reference: ContentReference;
  rawInputs: RawInputStore;
  onChange: (update: (section: ExamSection) => ExamSection) => void;
}

export interface KindRowPanelProps extends KindPanelProps {
  block: QuestionBlock;
  onBlockChange: (patch: Partial<QuestionBlock>) => void;
}

export type KindPanel = ComponentType<KindPanelProps>;
export type KindRowPanel = ComponentType<KindRowPanelProps>;

export interface SubjectPanels {
  /** Trên bảng dòng của màn môn. */
  SectionHeaderPanel: KindPanel;
  /** Trong màn sửa dòng. */
  RowPanel: KindRowPanel;
  /** Luật chặn lưu chạy trên bản đang soạn của mọi môn (D-25). */
  rowRules: readonly FormBlockingRule[];
  /** Dưới bảng dòng: danh sách chỉ tiêu dạng. */
  AnswerQuotas: KindPanel;
  /** Chỗ của công tắc đơn vị ở bảng ma trận môn. */
  MatrixUnit: KindPanel;
}

export type KindPanels = Readonly<Record<string, Readonly<Record<string, SubjectPanels>>>>;
