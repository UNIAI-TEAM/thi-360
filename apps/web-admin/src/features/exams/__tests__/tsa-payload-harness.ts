import type { components } from "@thi360/api-client";
import { screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { expect } from "vitest";
import type { CatalogOption, ContentReference } from "@/features/content/types";
import { mapExamTemplate } from "../api-mapping";
import type { ExamTemplate } from "../types";
import { EXAM_KINDS_PATH, examKindsWire } from "./fake-exams-server";
import tsaTemplatesJson from "./fixtures/exam-templates-tsa.json";
import { standardExam } from "./subject-form-builders";
import { boot, openStructure, putCalls, type Wire, withoutMappingDefaults } from "./subject-form-harness";

export type TsaTemplateWire = components["schemas"]["ExamTemplateResponse"];

export type TsaTemplateCode =
  | "TSA_FULL"
  | "TSA_PART_MATH"
  | "TSA_PART_READING"
  | "TSA_PART_SCIENCE"
  | "TSA_SUBJECT_TOAN"
  | "TSA_SUBJECT_VAN"
  | "TSA_SUBJECT_LY"
  | "TSA_SUBJECT_HOA"
  | "TSA_SUBJECT_SINH";

const RAW_TEMPLATES = tsaTemplatesJson.templates as unknown as TsaTemplateWire[];

export function tsaWireTemplates(): TsaTemplateWire[] {
  return structuredClone(RAW_TEMPLATES);
}

export function tsaTemplateWire(code: TsaTemplateCode): TsaTemplateWire {
  const found = RAW_TEMPLATES.find((item) => item.code === code);
  if (!found) throw new Error(`Không tìm thấy mẫu TSA: ${code}`);
  return structuredClone(found);
}

export function tsaMappedTemplates(): ExamTemplate[] {
  return RAW_TEMPLATES.map(mapExamTemplate);
}

const TSA_SUBJECTS: ReadonlyArray<{ code: string; vi: string; en: string }> = [
  { code: "TOAN", vi: "Toán học", en: "Mathematics" },
  { code: "VAN", vi: "Ngữ văn", en: "Literature" },
  { code: "LY", vi: "Vật lí", en: "Physics" },
  { code: "HOA", vi: "Hóa học", en: "Chemistry" },
  { code: "SINH", vi: "Sinh học", en: "Biology" },
];

const TSA_GRADES: ReadonlyArray<{ code: string; vi: string; en: string }> = [
  { code: "G10", vi: "Lớp 10", en: "Grade 10" },
  { code: "G11", vi: "Lớp 11", en: "Grade 11" },
  { code: "G12", vi: "Lớp 12", en: "Grade 12" },
];

const TSA_DIFFICULTIES: ReadonlyArray<{ code: string; vi: string; en: string }> = [
  { code: "NB", vi: "Nhận biết", en: "Remembering" },
  { code: "TH", vi: "Thông hiểu", en: "Understanding" },
  { code: "VD", vi: "Vận dụng", en: "Applying" },
  { code: "VDC", vi: "Vận dụng cao", en: "High-level Applying" },
];

function appendMissing(
  target: CatalogOption[],
  additions: ReadonlyArray<{ code: string; vi: string; en: string }>,
  locale: "vi" | "en",
): void {
  const existing = new Set(target.map((item) => item.code));
  for (const item of additions) {
    if (!existing.has(item.code)) {
      target.push({ code: item.code, name: locale === "en" ? item.en : item.vi });
    }
  }
}

export function patchTsaReference(
  reference: ContentReference,
  locale: "vi" | "en" = "vi",
  options: { tsaName?: string } = {},
): ContentReference {
  const tsaName =
    options.tsaName ??
    (locale === "en" ? "HUST Thinking Skills Assessment (TSA)" : "Đánh giá tư duy ĐH Bách khoa Hà Nội (TSA)");
  const existingKind = reference.examKinds.find((kind) => kind.code === "TSA");
  if (existingKind) {
    if (options.tsaName) existingKind.name = options.tsaName;
  } else {
    reference.examKinds.push({
      code: "TSA",
      name: tsaName,
      scopes: ["FULL", "PART", "SUBJECT"],
      templateBy: "KIND",
      timing: "PER_PART",
      maxScore: 100,
      referenceMax: null,
      practiceScoring: "RAW",
      scoringDefaults: {
        trueFalse: { method: "PER_STATEMENT", table: [], statementPoints: null },
        multipleChoiceRule: "ALL_OR_NOTHING",
      },
    });
  }
  appendMissing(reference.subjects, TSA_SUBJECTS, locale);
  appendMissing(reference.grades, TSA_GRADES, locale);
  appendMissing(reference.difficulties, TSA_DIFFICULTIES, locale);
  return reference;
}

export interface BootTsaOptions {
  templateCode?: TsaTemplateCode;
  parts?: Wire[];
  templates?: unknown[];
  examOverrides?: Wire;
  locale?: "vi" | "en";
}

function findTargetSectionId(parts: readonly Wire[], sectionId?: string, subjectCode?: string): string {
  if (sectionId) return sectionId;
  for (const part of parts) {
    for (const section of (part.sections as Wire[] | undefined) ?? []) {
      if (!subjectCode || section.subjectCode === subjectCode) {
        return section.id as string;
      }
    }
  }
  throw new Error(`Không tìm thấy mục nào khớp subjectCode=${subjectCode ?? "(đầu tiên)"}`);
}

export function bootTsa({
  templateCode = "TSA_FULL",
  parts,
  templates,
  examOverrides = {},
  locale = "vi",
}: BootTsaOptions = {}) {
  const template = tsaTemplateWire(templateCode);
  const wireParts = parts ? structuredClone(parts) : (structuredClone(template.structure.parts) as unknown as Wire[]);
  const meta = standardExam("TSA");
  const booted = boot({
    kind: meta.kind,
    parts: wireParts,
    templates: templates ?? tsaWireTemplates(),
    examOverrides: {
      scope: template.scope,
      buildMode: meta.buildMode,
      templateCode: template.code,
      ...(template.partCode ? { partCode: template.partCode } : {}),
      ...(template.subjectCode ? { subjectCode: template.subjectCode } : {}),
      ...(template.maxScore !== undefined ? { maxScore: template.maxScore } : {}),
      ...examOverrides,
    },
  });
  booted.server.on("GET", EXAM_KINDS_PATH, { status: 200, body: examKindsWire(locale) });
  return { ...booted, wireParts, template };
}

export function diffTsaWire(before: unknown, after: unknown, path = "$"): string[] {
  const a = withoutMappingDefaults(before);
  const b = withoutMappingDefaults(after);
  if (JSON.stringify(a) === JSON.stringify(b)) return [];
  if (Array.isArray(a) && Array.isArray(b) && a.length === b.length) {
    return a.flatMap((item, index) => diffTsaWire(item, b[index], `${path}[${index}]`));
  }
  if (a && b && typeof a === "object" && typeof b === "object" && !Array.isArray(a) && !Array.isArray(b)) {
    const keys = new Set([...Object.keys(a), ...Object.keys(b)]);
    return [...keys].flatMap((key) => diffTsaWire((a as Wire)[key], (b as Wire)[key], `${path}.${key}`));
  }
  return [`${path}: ${JSON.stringify(a)} -> ${JSON.stringify(b)}`];
}

export interface OpenTsaRowsOptions extends BootTsaOptions {
  sectionId?: string;
  subjectCode?: string;
}

export async function openTsaRowsAndSaveUnchanged(options: OpenTsaRowsOptions = {}) {
  const { server, state, wireParts } = bootTsa(options);
  const sectionId = findTargetSectionId(wireParts, options.sectionId, options.subjectCode);
  const view = openStructure(`?section=${sectionId}`);
  await screen.findByRole("heading", { name: "Các dòng lấy câu" });
  expect(screen.queryByTestId("full-form-notice")).toBeNull();
  expect(screen.queryByText("Có thay đổi chưa lưu")).toBeNull();

  // Bản nháp sạch không gửi PUT: sửa tên dòng đầu qua form thật, lưu bằng nút thật rồi trả tên về để so sâu cả thân.
  const user = userEvent.setup({ delay: null });
  const row = document.querySelector<HTMLElement>("[data-form-row]")!;
  const rowId = row.dataset.formRow!;
  await user.click(row.querySelector<HTMLElement>("button")!);
  const nameField = await screen.findByRole("textbox", { name: /Tên nhóm/ });
  await user.type(nameField, "X");
  await user.click(screen.getByRole("button", { name: "Tiếp tục: Thông tin bán" }));
  await waitFor(() => expect(putCalls(server)).toHaveLength(1));
  view.unmount();

  const rawBody = putCalls(server)[0]!.body as { parts: Wire[]; examQuotas?: unknown[]; expectedRevision: number };
  const sentBody = structuredClone(rawBody);
  const sentRow = sentBody.parts.flatMap((part) => (part.sections as Wire[]) ?? []).flatMap((section) => (section.blocks as Wire[]) ?? []).find((block) => block.id === rowId)!;
  expect(sentRow.name).toMatch(/X$/);
  sentRow.name = (sentRow.name as string).slice(0, -1);
  return {
    server,
    state,
    loadedParts: wireParts,
    sentBody,
    sentParts: sentBody.parts,
    sectionId,
    examKindsCalls: server.calls("GET", EXAM_KINDS_PATH),
  };
}
