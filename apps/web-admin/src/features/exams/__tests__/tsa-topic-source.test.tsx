import { cleanup, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { indexKnowledge } from "@/features/content/knowledge-tree";
import type { ContentReference, KnowledgeNode } from "@/features/content/types";
import { getContentReferenceFixture } from "@/test/fixtures/content-reference";
import { mapSection } from "../api-mapping";
import { topicSourceConflicts } from "../subject-forms/tsa/science/topic-matrix";
import type { ExamSection, TopicMatrixRow } from "../types";
import { EXAM_KINDS_PATH, EXAM_PATH, type FakeServer } from "./fake-exams-server";
import tsaTexts from "./fixtures/tsa-reference-texts.json";
import { openStructure, putCalls, sectionsOf, STRUCTURE, TEMPLATES, type Wire } from "./subject-form-harness";
import { bootTsa, patchTsaReference, tsaTemplateWire } from "./tsa-payload-harness";

const LY_ROOT_ID = "kn-LY";
const LY12_834_ID = "kn-LY12-834";
const LY12_834_CHILD_ID = "kn-LY12-834-1";
const LY12_851_ID = "kn-LY12-851";
const THERMAL_ROW_ID = "7350ba72-4dd6-4eb3-b350-7350f7a4feb3";

const LY_KNOWLEDGE_TREE: KnowledgeNode = {
  id: LY_ROOT_ID,
  code: "LY",
  name: "Vật lí",
  level: "SUBJECT",
  subjectCode: "LY",
  gradeCode: null,
  active: true,
  children: [
    {
      id: LY12_834_ID,
      code: "LY12-834",
      name: "Vật lí nhiệt",
      level: "CHAPTER",
      subjectCode: "LY",
      gradeCode: "G12",
      active: true,
      children: [
        {
          id: LY12_834_CHILD_ID,
          code: "LY12-834-1",
          name: "Nội năng và định luật I nhiệt động lực học",
          level: "LESSON",
          subjectCode: "LY",
          gradeCode: "G12",
          active: true,
          children: [],
        },
      ],
    },
    {
      id: LY12_851_ID,
      code: "LY12-851",
      name: "Khí lí tưởng",
      level: "CHAPTER",
      subjectCode: "LY",
      gradeCode: "G12",
      active: true,
      children: [],
    },
  ],
};

const TSA_GRADES = new Set(tsaTexts.grades.map((item) => item.code));
const TSA_DIFFICULTIES = new Set(tsaTexts.difficulties.map((item) => item.code));

function tsaPhysicsReference(reference: ContentReference, locale: "vi" | "en"): ContentReference {
  const patched = patchTsaReference(reference, locale);
  return {
    ...patched,
    grades: patched.grades.filter((item) => TSA_GRADES.has(item.code)),
    difficulties: patched.difficulties.filter((item) => TSA_DIFFICULTIES.has(item.code)),
    knowledgeTree: [...patched.knowledgeTree.filter((node) => node.subjectCode !== "LY"), structuredClone(LY_KNOWLEDGE_TREE)],
  };
}

vi.mock(import("@/features/content/api"), async (importOriginal) => {
  const actual = await importOriginal();
  const getContentReference = async (locale?: "vi" | "en") =>
    tsaPhysicsReference(await getContentReferenceFixture(locale), locale === "en" ? "en" : "vi");
  return { ...actual, getContentReference, defaultContentApiDeps: { getContentReference } };
});

const routerMock = vi.hoisted(() => ({ push: vi.fn() }));
vi.mock("next/navigation", () => ({ useRouter: () => routerMock }));

beforeEach(() => {
  routerMock.push.mockReset();
});

afterEach(() => {
  cleanup();
  vi.unstubAllGlobals();
});

const ALLOWED_READ_PATHS = new Set([EXAM_PATH, STRUCTURE, `${STRUCTURE}/summary`, TEMPLATES, EXAM_KINDS_PATH]);

function expectNoQuestionBankRequests(server: FakeServer) {
  for (const request of server.requests) {
    expect(request.method).toBe("GET");
    expect(ALLOWED_READ_PATHS.has(request.url.pathname)).toBe(true);
  }
}

function physicsParts(nodeIds: readonly string[] = [LY12_834_ID, LY12_851_ID]): { parts: Wire[]; sectionId: string } {
  const parts = structuredClone(tsaTemplateWire("TSA_SUBJECT_LY").structure.parts) as unknown as Wire[];
  const section = (parts[0]!.sections as Wire[])[0]!;
  section.mapidMode = "MATRIX";
  section.mapidRules = [{ id: "rule-ly-source", type: "SOURCE", groupId: null, nodeIds: [LY12_834_ID] }];
  const matrix = section.matrix as Wire;
  matrix.gradeEnforcement = "REFERENCE";
  matrix.difficultyEnforcement = "REFERENCE";

  section.topicMatrix = (section.topicMatrix as Wire[]).map((row) => {
    if (row.id !== THERMAL_ROW_ID) return { ...row, enforcement: "REFERENCE" };
    const next: Wire = { ...row, enforcement: "REQUIRED", nodeIds: [...nodeIds] };
    delete next.unresolved;
    return next;
  });

  return { parts, sectionId: section.id as string };
}

function mappedPhysicsSection(overrides: Partial<ExamSection> = {}): ExamSection {
  const { parts } = physicsParts();
  const base = mapSection((parts[0]!.sections as Wire[])[0] as never);
  return { ...base, ...overrides };
}

function withThermalRow(section: ExamSection, update: (row: TopicMatrixRow) => TopicMatrixRow): ExamSection {
  return {
    ...section,
    topicMatrix: (section.topicMatrix ?? []).map((row) => (row.id === THERMAL_ROW_ID ? update(row) : row)),
  };
}

describe("AC-4 (TSA AC 106 a, d): hàm thuần topicSourceConflicts", () => {
  const knowledge = indexKnowledge([LY_KNOWLEDGE_TREE]);

  it("không báo xung đột khi dòng có nút giao nguồn, là nút con, là nút cha, Chỉ đối chiếu, hoặc môn Không giới hạn MAPID", () => {
    const base = mappedPhysicsSection();
    expect(topicSourceConflicts(base, knowledge)).toEqual(new Set());

    const childSection = withThermalRow(base, (row) => ({ ...row, nodeIds: [LY12_834_CHILD_ID] }));
    expect(topicSourceConflicts(childSection, knowledge)).toEqual(new Set());

    const ancestorSection = withThermalRow(base, (row) => ({ ...row, nodeIds: [LY_ROOT_ID] }));
    expect(topicSourceConflicts(ancestorSection, knowledge)).toEqual(new Set());

    const conflictingBase = withThermalRow(base, (row) => ({ ...row, nodeIds: [LY12_851_ID] }));
    expect(topicSourceConflicts(conflictingBase, knowledge)).toEqual(new Set([THERMAL_ROW_ID]));

    const referenceSection = withThermalRow(conflictingBase, (row) => ({ ...row, enforcement: "REFERENCE" }));
    expect(topicSourceConflicts(referenceSection, knowledge)).toEqual(new Set());

    const allModeSection: ExamSection = { ...conflictingBase, mapidMode: "ALL" };
    expect(topicSourceConflicts(allModeSection, knowledge)).toEqual(new Set());

    const groupRuleOnlySection: ExamSection = {
      ...conflictingBase,
      mapidRules: [{ id: "rule-group", type: "SOURCE", groupId: "blk-1", nodeIds: [LY12_834_ID] }],
    };
    expect(topicSourceConflicts(groupRuleOnlySection, knowledge)).toEqual(new Set());

    const emptyNodesSection = withThermalRow(base, (row) => ({ ...row, nodeIds: [] }));
    expect(topicSourceConflicts(emptyNodesSection, knowledge)).toEqual(new Set());
  });
});

describe("AC-4 (TSA AC 106 a, d): xung đột nguồn MAPID ở bước 2 tại dòng, không gọi API ngân hàng câu", () => {
  it("(a, d) dòng đủ giao nguồn không lỗi; bỏ LY12-834 còn LY12-851 -> hiện lỗi ngay tại dòng, không gọi API ngân hàng, vẫn lưu được", async () => {
    const user = userEvent.setup();
    const { parts, sectionId } = physicsParts([LY12_834_ID, LY12_851_ID]);
    const { server } = bootTsa({ templateCode: "TSA_SUBJECT_LY", parts });
    openStructure(`?section=${sectionId}`);

    const heading = await screen.findByRole("heading", { name: "Bảng chuyên đề × độ khó" });
    expect(heading).toBeInTheDocument();

    const row = document.querySelector<HTMLElement>(`tr[data-topic-row="${THERMAL_ROW_ID}"]`)!;
    expect(row).toBeInTheDocument();
    expect(row.querySelector('[data-topic-row-error="conflict"]')).toBeNull();
    expectNoQuestionBankRequests(server);

    await user.click(within(row).getByRole("button", { name: "Chọn MAPID cho Vật lí nhiệt, khí lí tưởng" }));
    const dialog = await screen.findByRole("dialog", { name: /Chọn kiến thức/i });
    await user.click(within(dialog).getByRole("button", { name: "Bỏ LY12-834 Vật lí nhiệt" }));
    await user.click(within(dialog).getByRole("button", { name: "Áp dụng (1)" }));

    const conflictAlert = await waitFor(() => {
      const el = row.querySelector<HTMLElement>('[data-topic-row-error="conflict"]');
      expect(el).not.toBeNull();
      return el!;
    });
    expect(conflictAlert).toHaveAttribute("role", "alert");
    expect(conflictAlert).toHaveTextContent("Không mã nào của dòng giao với nguồn MAPID của môn");
    expectNoQuestionBankRequests(server);

    await user.click(screen.getByRole("button", { name: tsaTexts.ui.save }));
    await waitFor(() => expect(putCalls(server)).toHaveLength(1));
    const savedSection = sectionsOf(putCalls(server)[0]!.body)[sectionId] as { topicMatrix: TopicMatrixRow[] };
    const savedRow = savedSection.topicMatrix.find((item) => item.id === THERMAL_ROW_ID)!;
    expect(savedRow.nodeIds).toEqual([LY12_851_ID]);
  });

  it("chuyển dòng xung đột sang Chỉ đối chiếu -> hết lỗi, không gọi API ngân hàng", async () => {
    const user = userEvent.setup();
    const { parts, sectionId } = physicsParts([LY12_851_ID]);
    const { server } = bootTsa({ templateCode: "TSA_SUBJECT_LY", parts });
    openStructure(`?section=${sectionId}`);

    await screen.findByRole("heading", { name: "Bảng chuyên đề × độ khó" });
    const row = document.querySelector<HTMLElement>(`tr[data-topic-row="${THERMAL_ROW_ID}"]`)!;
    expect(row.querySelector('[data-topic-row-error="conflict"]')).toHaveTextContent(
      "Không mã nào của dòng giao với nguồn MAPID của môn",
    );

    await user.click(within(row).getByRole("combobox", { name: "Mức của Vật lí nhiệt, khí lí tưởng" }));
    await user.click(await screen.findByRole("option", { name: "Chỉ đối chiếu" }));

    await waitFor(() => expect(row.querySelector('[data-topic-row-error="conflict"]')).toBeNull());
    expectNoQuestionBankRequests(server);
  });

  it("đổi môn sang Không giới hạn MAPID -> hết lỗi xung đột, không gọi API ngân hàng", async () => {
    const user = userEvent.setup();
    const { parts, sectionId } = physicsParts([LY12_851_ID]);
    const { server } = bootTsa({ templateCode: "TSA_SUBJECT_LY", parts });
    openStructure(`?section=${sectionId}`);

    await screen.findByRole("heading", { name: "Bảng chuyên đề × độ khó" });
    const row = document.querySelector<HTMLElement>(`tr[data-topic-row="${THERMAL_ROW_ID}"]`)!;
    expect(row.querySelector('[data-topic-row-error="conflict"]')).toHaveTextContent(
      "Không mã nào của dòng giao với nguồn MAPID của môn",
    );

    await user.click(screen.getByTestId("mapid-mode-all"));
    await waitFor(() => expect(row.querySelector('[data-topic-row-error="conflict"]')).toBeNull());
    expectNoQuestionBankRequests(server);
  });

  it("dòng có nút con của LY12-834 -> không lỗi xung đột", async () => {
    const { parts, sectionId } = physicsParts([LY12_834_CHILD_ID]);
    const { server } = bootTsa({ templateCode: "TSA_SUBJECT_LY", parts });
    openStructure(`?section=${sectionId}`);

    await screen.findByRole("heading", { name: "Bảng chuyên đề × độ khó" });
    const row = document.querySelector<HTMLElement>(`tr[data-topic-row="${THERMAL_ROW_ID}"]`)!;
    expect(row).toHaveTextContent("Nội năng và định luật I nhiệt động lực học");
    expect(row.querySelector('[data-topic-row-error="conflict"]')).toBeNull();
    expectNoQuestionBankRequests(server);
  });
});
