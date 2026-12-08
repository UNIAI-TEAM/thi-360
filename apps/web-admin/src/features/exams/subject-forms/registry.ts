export type SubjectFormKind = "MATRIX" | "ROWS";

export interface SubjectFormEntry {
  form: SubjectFormKind;
  percentEntry: "NONE" | "TWO_COLUMNS" | "COUNT_OR_PERCENT";
  enforcement: "FIXED_REQUIRED" | "DECLARED_REQUIRED" | "FIXED_REFERENCE" | "REFERENCE_WITH_APPLY";
  combinedMatrix: "NONE" | "PART_LEVEL";
  hideGrade: boolean;
  gradeOptional: boolean;
  gradeMixedColumn: boolean;
  setCount?: { min: number; max: number; size: number };
  shortAnswerMin?: number;
  flexibleSets: boolean;
  /** `ROW_RULES`: như `HSA_RULES`, thêm bảng quy tắc riêng ở màn sửa từng dòng (R-18). */
  mapidFlow: "HSA_RULES" | "ROW_RULES";
  setSource: boolean;
  /** `FULL`: thêm, nhân bản, xóa, đổi thứ tự dòng; mục tiêu của môn nhập riêng (TSA). */
  rowsEditable: "NONE" | "ADD_AND_SPLIT" | "ADD_AND_REMOVE" | "FULL";
  /** Tiếng Anh SP2E, SPT, THPTQG, H-SCA (uniworkos 1746, 1761): xóa được dòng, kể cả dòng của mẫu; môn còn ít nhất một dòng. */
  rowsRemovable: boolean;
  /** SP2E, SPT, THPTQG, H-SCA (uniworkos 1759, 1761): dòng thêm mới hoặc tách ra không mang sẵn điều kiện, kể cả điểm mỗi câu. */
  rowsPlain: boolean;
}

/** Mã kỳ trong bảng đăng ký (cùng mã với `EXAM_KINDS`). */
type SubjectFormExamKind = "HSA" | "QDA" | "BCA" | "VACT" | "SP2E" | "SPT" | "THPTQG" | "HSCA" | "VSAT" | "TSA";

interface KindRule {
  enforcement: SubjectFormEntry["enforcement"];
  /** Mức của môn dạng danh sách dòng khi khác mức của kỳ (SP2E, SPT, THPTQG, H-SCA như HSA, uniworkos 1760, 1761). */
  rowsEnforcement?: SubjectFormEntry["enforcement"];
  combinedMatrix: SubjectFormEntry["combinedMatrix"];
  percent: Record<SubjectFormKind, SubjectFormEntry["percentEntry"]>;
  hideGrade: readonly string[];
  matrix: readonly string[];
  rows: readonly string[];
}

const SOCIAL_AND_ENGLISH = ["SU", "DIA", "ECON_LAW", "ANH"] as const;
const SCIENCE_MATRIX = ["TOAN", "LY", "HOA", "SINH", "SU", "DIA"] as const;
const TWELVE_SUBJECTS = [
  "TOAN",
  "LY",
  "HOA",
  "SINH",
  "SU",
  "DIA",
  "ECON_LAW",
  "TECH_INDUSTRY",
  "TECH_AGRICULTURE",
  "INFORMATICS",
  "ANH",
  "VAN",
] as const;

const KIND_RULES: Readonly<Record<SubjectFormExamKind, KindRule>> = {
  HSA: {
    enforcement: "FIXED_REQUIRED",
    combinedMatrix: "NONE",
    percent: { MATRIX: "NONE", ROWS: "NONE" },
    hideGrade: ["ANH", "VAN", "SU", "DIA"],
    matrix: SCIENCE_MATRIX,
    rows: ["VAN", "ANH"],
  },
  QDA: {
    enforcement: "DECLARED_REQUIRED",
    combinedMatrix: "NONE",
    percent: { MATRIX: "NONE", ROWS: "NONE" },
    hideGrade: ["ANH", "VAN", "SU", "DIA"],
    matrix: SCIENCE_MATRIX,
    rows: ["VAN", "ANH"],
  },
  BCA: {
    enforcement: "FIXED_REFERENCE",
    combinedMatrix: "NONE",
    percent: { MATRIX: "NONE", ROWS: "NONE" },
    // Tiếng Anh dùng ma trận như các môn BCA còn lại, không khai khối lớp (uniworkos 1729).
    hideGrade: ["ANH", "SU", "DIA"],
    matrix: ["TOAN", "SU", "LY", "HOA", "SINH", "DIA", "ANH"],
    rows: ["VAN"],
  },
  VACT: {
    enforcement: "REFERENCE_WITH_APPLY",
    combinedMatrix: "NONE",
    percent: { MATRIX: "TWO_COLUMNS", ROWS: "NONE" },
    // Cả 4 môn V-ACT dùng ma trận (uniworkos 1766, 1767); Tiếng Anh không khai khối lớp.
    hideGrade: ["ANH"],
    matrix: ["TOAN", "VIETNAMESE", "ANH", "SCIENTIFIC_THINKING"],
    rows: [],
  },
  SP2E: {
    enforcement: "REFERENCE_WITH_APPLY",
    rowsEnforcement: "FIXED_REQUIRED",
    combinedMatrix: "NONE",
    percent: { MATRIX: "NONE", ROWS: "NONE" },
    hideGrade: SOCIAL_AND_ENGLISH,
    matrix: ["TOAN"],
    rows: ["VAN", "LY", "HOA", "SINH", "DIA", "SU", "ECON_LAW", "ANH"],
  },
  SPT: {
    enforcement: "REFERENCE_WITH_APPLY",
    rowsEnforcement: "FIXED_REQUIRED",
    combinedMatrix: "NONE",
    percent: { MATRIX: "NONE", ROWS: "NONE" },
    hideGrade: SOCIAL_AND_ENGLISH,
    matrix: ["TOAN"],
    rows: TWELVE_SUBJECTS.filter((subject) => subject !== "TOAN"),
  },
  THPTQG: {
    enforcement: "DECLARED_REQUIRED",
    rowsEnforcement: "FIXED_REQUIRED",
    combinedMatrix: "NONE",
    percent: { MATRIX: "NONE", ROWS: "NONE" },
    hideGrade: SOCIAL_AND_ENGLISH,
    matrix: [],
    rows: TWELVE_SUBJECTS,
  },
  HSCA: {
    enforcement: "REFERENCE_WITH_APPLY",
    rowsEnforcement: "FIXED_REQUIRED",
    combinedMatrix: "NONE",
    percent: { MATRIX: "NONE", ROWS: "NONE" },
    hideGrade: [],
    matrix: [],
    rows: ["TOAN", "LY", "HOA", "SINH", "VAN", "ANH"],
  },
  VSAT: {
    enforcement: "REFERENCE_WITH_APPLY",
    combinedMatrix: "PART_LEVEL",
    percent: { MATRIX: "NONE", ROWS: "COUNT_OR_PERCENT" },
    hideGrade: ["DIA", "ANH", "VAN"],
    matrix: [],
    rows: ["TOAN", "LY", "HOA", "SINH", "SU", "DIA", "VAN", "ANH"],
  },
  TSA: {
    enforcement: "REFERENCE_WITH_APPLY",
    combinedMatrix: "NONE",
    percent: { MATRIX: "NONE", ROWS: "COUNT_OR_PERCENT" },
    hideGrade: [],
    // Toán và Khoa học dùng ma trận như Toán HSA (uniworkos 1764); Đọc hiểu giữ danh sách dòng.
    matrix: ["TOAN", "LY", "HOA", "SINH"],
    rows: ["VAN"],
  },
};

const SCIENCE_SET_COUNT = { min: 1, max: 2, size: 3 } as const;
const SCIENCE_LIMITS: Readonly<Record<string, number>> = { LY: 1, HOA: 1, SINH: 1, SU: 0, DIA: 0 };
const LIMITED_KINDS: readonly SubjectFormExamKind[] = ["HSA", "QDA"];
/** Môn của danh sách dòng có quy tắc MAPID riêng từng dòng. */
const ROW_RULE_SUBJECTS: readonly string[] = ["VAN", "ANH"];
/** Kỳ chỉnh cấu trúc dạng danh sách dòng theo uniworkos 1746, 1759, 1761: Tiếng Anh xóa được dòng, dòng mới không mang sẵn điều kiện. */
const ROW_ADJUSTED_KINDS: readonly string[] = ["SP2E", "SPT", "THPTQG", "HSCA"];

/** Dòng thêm mới ở kỳ này không mang sẵn điều kiện (uniworkos 1759, 1761); dùng cả ở màn môn đầy đủ. */
export function rowsWithoutDefaultConditions(kind: string): boolean {
  return ROW_ADJUSTED_KINDS.includes(kind);
}

function buildEntry(kind: SubjectFormExamKind, subject: string, form: SubjectFormKind): SubjectFormEntry {
  const rule = KIND_RULES[kind];
  const matrix = form === "MATRIX";
  const limited = LIMITED_KINDS.includes(kind) && subject in SCIENCE_LIMITS;
  return {
    form,
    percentEntry: rule.percent[form],
    enforcement: matrix ? rule.enforcement : (rule.rowsEnforcement ?? rule.enforcement),
    combinedMatrix: rule.combinedMatrix,
    hideGrade: rule.hideGrade.includes(subject),
    gradeOptional: kind === "VACT" && (subject === "VIETNAMESE" || subject === "SCIENTIFIC_THINKING"),
    gradeMixedColumn: kind === "VACT" && subject === "TOAN",
    ...(limited ? { setCount: { ...SCIENCE_SET_COUNT }, shortAnswerMin: SCIENCE_LIMITS[subject]! } : {}),
    flexibleSets: kind === "VACT" && subject === "TOAN",
    mapidFlow: !matrix && (kind === "TSA" || ROW_RULE_SUBJECTS.includes(subject)) ? "ROW_RULES" : "HSA_RULES",
    // Only BCA history carries a set-source tag (SU_TU_LIEU_LICH_SU) in its template; V-ACT matches the other kinds (uniworkos 1766).
    setSource: matrix && kind === "BCA" && subject === "SU",
    rowsEditable:
      kind === "TSA" && !matrix ? "FULL" : subject === "VAN" ? "ADD_AND_REMOVE" : kind === "HSCA" && subject === "ANH" ? "ADD_AND_SPLIT" : "NONE",
    rowsRemovable: !matrix && subject === "ANH" && ROW_ADJUSTED_KINDS.includes(kind),
    rowsPlain: !matrix && ROW_ADJUSTED_KINDS.includes(kind),
  };
}

const pairKey = (kind: string, subject: string) => `${kind}:${subject}`;

const REGISTRY: ReadonlyMap<string, SubjectFormEntry> = (() => {
  const map = new Map<string, SubjectFormEntry>();
  for (const [kind, rule] of Object.entries(KIND_RULES) as Array<[SubjectFormExamKind, KindRule]>) {
    for (const subject of rule.matrix) map.set(pairKey(kind, subject), buildEntry(kind, subject, "MATRIX"));
    for (const subject of rule.rows) map.set(pairKey(kind, subject), buildEntry(kind, subject, "ROWS"));
  }
  return map;
})();

/**
 * Mã kỳ của biểu mẫu khi bài là bài ôn theo môn (uniworkos 1771): mọi môn khai từng dòng và ma trận như Toán HSA,
 * không theo cặp kỳ – môn của bài. Không phải mã kỳ thật.
 */
export const REVIEW_FORM_KIND = "REVIEW";

const REVIEW_ENTRY: SubjectFormEntry = buildEntry("HSA", "TOAN", "MATRIX");

/** Mã kỳ dùng để tra biểu mẫu, giới hạn và luật chặn lưu của môn: bài ôn dùng `REVIEW_FORM_KIND`. */
export function formKindCode(exam: { kind: string; buildMode?: string | null }): string {
  return exam.buildMode === "REVIEW" ? REVIEW_FORM_KIND : exam.kind;
}

/** Cặp theo luật cấu trúc của kỳ (TSA): mục tiêu nhập riêng, danh sách dạng theo kỳ, ma trận chia dư theo thứ tự lưu. */
export const followsKindRules = (entry: Pick<SubjectFormEntry, "rowsEditable">): boolean => entry.rowsEditable === "FULL";

export function subjectFormFor(kindCode: string, subjectCode: string): SubjectFormEntry | null {
  if (kindCode === REVIEW_FORM_KIND) return REVIEW_ENTRY;
  return REGISTRY.get(pairKey(kindCode, subjectCode)) ?? null;
}

/** Mọi cặp của bảng đăng ký (80 cặp), theo thứ tự kỳ rồi MT trước DS. Dùng để dựng bảng phủ và kiểm thử. */
export function listSubjectFormPairs(): Array<{ kindCode: string; subjectCode: string; entry: SubjectFormEntry }> {
  return [...REGISTRY.entries()].map(([key, entry]) => {
    const [kindCode, subjectCode] = key.split(":") as [string, string];
    return { kindCode, subjectCode, entry };
  });
}
