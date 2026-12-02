import { screen, waitFor, within } from "@testing-library/react";
import userEvent, { type UserEvent } from "@testing-library/user-event";
import { expect } from "vitest";
import type { ContentReference, KnowledgeNode } from "@/features/content/types";
import en from "@/messages/en.json";
import { renderWithProviders } from "@/test/render";
import { ExamStructureView } from "../components/exam-structure-view";
import { EXAM_ID, type FakeServer } from "./fake-exams-server";
import tsaTexts from "./fixtures/tsa-reference-texts.json";
import { putCalls, sectionsOf, type Wire } from "./subject-form-harness";
import { bootTsa, patchTsaReference, tsaTemplateWire, type TsaTemplateCode } from "./tsa-payload-harness";

export type ScienceSubjectCode = "LY" | "HOA" | "SINH";

const TSA_GRADES = new Set(tsaTexts.grades.map((item) => item.code));
const TSA_DIFFICULTIES = new Set(tsaTexts.difficulties.map((item) => item.code));
const KNOWLEDGE_SUBJECT_MAP: Readonly<Record<string, string>> = {
  PHYSICS: "LY",
  CHEMISTRY: "HOA",
  BIOLOGY: "SINH",
  MATH: "TOAN",
  LITERATURE: "VAN",
};

function relabelTreeNode(node: KnowledgeNode, subjectCode: string): KnowledgeNode {
  return {
    ...node,
    subjectCode,
    children: node.children.map((child) => relabelTreeNode(child, subjectCode)),
  };
}

/** Danh mục tham chiếu cho Khoa học TSA: chỉ giữ khối lớp, độ khó TSA và gắn mã môn `LY`/`HOA`/`SINH` cho cây kiến thức. */
export function tsaScienceReference(reference: ContentReference, locale: "vi" | "en" = "vi"): ContentReference {
  const patched = patchTsaReference(reference, locale);
  return {
    ...patched,
    grades: patched.grades.filter((item) => TSA_GRADES.has(item.code)),
    difficulties: patched.difficulties.filter((item) => TSA_DIFFICULTIES.has(item.code)),
    knowledgeTree: patched.knowledgeTree.map((node) => {
      const mapped = KNOWLEDGE_SUBJECT_MAP[node.subjectCode];
      return mapped ? relabelTreeNode(node, mapped) : node;
    }),
  };
}

export function scienceParts(templateCode: TsaTemplateCode = "TSA_PART_SCIENCE", mutate?: (parts: Wire[]) => void): Wire[] {
  const parts = structuredClone(tsaTemplateWire(templateCode).structure.parts) as unknown as Wire[];
  mutate?.(parts);
  return parts;
}

export function findSectionWire(parts: readonly Wire[], subjectCode: ScienceSubjectCode): Wire {
  for (const part of parts) {
    for (const section of (part.sections as Wire[] | undefined) ?? []) {
      if (section.subjectCode === subjectCode) return section;
    }
  }
  throw new Error(`Missing section for subjectCode=${subjectCode}`);
}

export interface OpenScienceOptions {
  templateCode?: TsaTemplateCode;
  subjectCode?: ScienceSubjectCode;
  parts?: Wire[];
  locale?: "vi" | "en";
}

export async function openScience({
  templateCode = "TSA_PART_SCIENCE",
  subjectCode,
  parts,
  locale = "vi",
}: OpenScienceOptions = {}) {
  const initialParts = parts ?? scienceParts(templateCode);
  const booted = bootTsa({ templateCode, parts: initialParts, locale });
  const targetSection = subjectCode
    ? findSectionWire(booted.wireParts, subjectCode)
    : findSectionWire(booted.wireParts, "LY");
  const sectionId = targetSection.id as string;
  const blockId = ((targetSection.blocks as Wire[])[0]!.id as string);
  const headingName = locale === "vi" ? tsaTexts.ui.rowsHeading : "Question rows";

  const mount = (targetId: string) => {
    window.history.replaceState(null, "", `/exams/${EXAM_ID}/structure?section=${targetId}`);
    return renderWithProviders(
      <ExamStructureView examId={EXAM_ID} />,
      locale === "en" ? { locale: "en", messages: en } : undefined,
    );
  };

  let view = mount(sectionId);
  const user = userEvent.setup({ delay: null });
  await screen.findByRole("heading", { name: headingName });

  const reload = async (nextSectionId = sectionId) => {
    view.unmount();
    view = mount(nextSectionId);
    await screen.findByRole("heading", { name: headingName });
    return view;
  };

  return { ...booted, view, user, sectionId, blockId, reload };
}

export async function openRowEditor(user: UserEvent, blockId: string) {
  const row = document.querySelector<HTMLElement>(`[data-form-row="${blockId}"]`);
  expect(row).not.toBeNull();
  await user.click(within(row!).getByRole("button", { name: /^Sửa dòng/ }));
  const editorRoot = await waitFor(() => {
    const element = document.querySelector<HTMLElement>(`[data-form-row-editor="${blockId}"]`);
    expect(element).not.toBeNull();
    return element!;
  });
  return { editorRoot, editor: within(editorRoot) };
}

export async function fillInput(user: UserEvent, input: HTMLElement, value: string) {
  await user.clear(input);
  if (value !== "") await user.type(input, value);
}

export async function selectOption(user: UserEvent, combobox: HTMLElement, optionName: string | RegExp) {
  await user.click(combobox);
  await user.click(screen.getByRole("option", { name: optionName }));
}

export async function pressSave(server: FakeServer, user: UserEvent, sectionId: string, expectPut: true): Promise<Wire>;
export async function pressSave(server: FakeServer, user: UserEvent, sectionId: string, expectPut: false): Promise<null>;
export async function pressSave(server: FakeServer, user: UserEvent, sectionId: string, expectPut: boolean): Promise<Wire | null>;
export async function pressSave(server: FakeServer, user: UserEvent, sectionId: string, expectPut: boolean): Promise<Wire | null> {
  const before = putCalls(server).length;
  await user.click(screen.getByRole("button", { name: tsaTexts.ui.save }));
  if (expectPut) {
    await waitFor(() => expect(putCalls(server)).toHaveLength(before + 1));
    return sectionsOf(putCalls(server).at(-1)!.body)[sectionId]!;
  }
  const { promise, resolve } = Promise.withResolvers<void>();
  setTimeout(resolve, 50);
  await promise;
  expect(putCalls(server)).toHaveLength(before);
  return null;
}
