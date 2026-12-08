import type { components } from "@thi360/api-client";
import { screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { expect } from "vitest";
import type { CatalogOption, ContentReference } from "@/features/content/types";
import { mapExamTemplate } from "../api-mapping";
import type { ExamTemplate } from "../types";
import { EXAM_KINDS_PATH, examKindsWire } from "./fake-exams-server";
import tsaTexts from "./fixtures/tsa-reference-texts.json";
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
  if (!found) throw new Error(`Missing TSA template: ${code}`);
  return structuredClone(found);
}

export function tsaMappedTemplates(): ExamTemplate[] {
  return RAW_TEMPLATES.map(mapExamTemplate);
}

const TSA_SUBJECTS = tsaTexts.subjects;

const TSA_GRADES = tsaTexts.grades;

const TSA_DIFFICULTIES = tsaTexts.difficulties;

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
    tsaTexts.examKinds.TSA[locale];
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
  throw new Error(`No section matches subjectCode=${subjectCode ?? "(first)"}`);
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

/** Cả 5 môn TSA mở MT như Toán HSA (uniworkos 1764): sửa tên hiển thị dòng đầu qua form thật, lưu, rồi trả tên về để so sâu cả thân. */
export async function openTsaMatrixAndSaveUnchanged(options: OpenTsaRowsOptions = {}) {
  return openAndSaveUnchanged(options, async () => {
    await waitFor(() => expect(document.querySelector('[data-form-kind="MATRIX"]')).not.toBeNull());
    const nameField = screen.getByRole("textbox", { name: tsaTexts.ui.matrixRow1Name });
    return { rowId: null, nameField };
  });
}

async function openAndSaveUnchanged(
  options: OpenTsaRowsOptions,
  openFirstName: (user: ReturnType<typeof userEvent.setup>) => Promise<{ rowId: string | null; nameField: HTMLElement }>,
) {
  const { server, state, wireParts } = bootTsa(options);
  const sectionId = findTargetSectionId(wireParts, options.sectionId, options.subjectCode);
  const view = openStructure(`?section=${sectionId}`);
  const user = userEvent.setup({ delay: null });
  const { rowId, nameField } = await openFirstName(user);
  expect(screen.queryByTestId("full-form-notice")).toBeNull();
  expect(screen.queryByText(tsaTexts.ui.unsaved)).toBeNull();

  // Bản nháp sạch không gửi PUT: sửa tên dòng đầu qua form thật, lưu bằng nút thật rồi trả tên về để so sâu cả thân.
  await user.type(nameField, "X");
  await user.click(screen.getByRole("button", { name: tsaTexts.ui.save }));
  await waitFor(() => expect(putCalls(server)).toHaveLength(1));
  view.unmount();

  const rawBody = putCalls(server)[0]!.body as { parts: Wire[]; examQuotas?: unknown[]; expectedRevision: number };
  const sentBody = structuredClone(rawBody);
  const sentBlocks = (sentBody.parts.flatMap((part) => (part.sections as Wire[]) ?? []).find((section) => section.id === sectionId)?.blocks as Wire[]) ?? [];
  const sentRow = rowId === null ? sentBlocks[0]! : sentBlocks.find((block) => block.id === rowId)!;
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
