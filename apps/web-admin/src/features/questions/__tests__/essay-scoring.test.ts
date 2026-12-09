import { describe, expect, it } from "vitest";
import referenceFixture from "@/test/fixtures/content-reference.json";
import type { ContentReference } from "@/features/content/types";
import { listQuestions } from "../api";
import { updateQuestion } from "../editor-api";
import {
  emptyEditorValues,
  rubricTotal,
  toEditorValues,
  toSaveRequest,
  type QuestionEditorValues,
} from "../editor-form";
import { validateQuestionEditor } from "../editor-schema";
import { diffSnapshots, toSnapshot } from "../editor-versioning";
import { withQuestionsServer } from "./api-fixtures";
import { evaluateReadiness } from "../readiness";
import {
  parseQuestionFilters,
  serializeQuestionFilters,
  toListQuestionsQuery,
  countAdvancedFilters,
  DEFAULT_QUESTION_FILTERS,
} from "../components/question-filters-state";
import type { QuestionDetail } from "../types";

const reference = referenceFixture as ContentReference;
const KNOWLEDGE = [{ nodeId: "kn-2V1-1-1", code: "2V1-1-1", name: "Luan diem", primary: true }];

const fakeQuestions = withQuestionsServer();

function classified(type: QuestionEditorValues["type"]): QuestionEditorValues {
  return {
    ...emptyEditorValues(type),
    subjectCode: "LITERATURE",
    gradeCode: "GRADE_12",
    difficultyCode: "APPLICATION",
    knowledge: KNOWLEDGE,
    content: "De bai",
  };
}

function essay(rubric: Array<[string, string]>): QuestionEditorValues {
  const values = classified("ESSAY");
  values.body.gradingGuide = "Huong dan cham";
  values.body.rubric = rubric.map(([description, criterionPoints], index) => ({
    id: `r${index}`,
    description,
    points: criterionPoints,
  }));
  return values;
}

function trueFalse(count: number): QuestionEditorValues {
  const values = classified("TRUE_FALSE");
  values.body.statements = Array.from({ length: count }, (_, index) => ({ id: `s${index}`, content: `Y ${index + 1}`, answer: "TRUE" }));
  return values;
}

const messages = (values: QuestionEditorValues) => validateQuestionEditor(values).map((issue) => issue.message);

describe("soan cau Tu luan", () => {
  it("bieu mau moi chua co tieu chi (tuy chon) va can huong dan cham", () => {
    const values = classified("ESSAY");
    expect(values.body.rubric).toHaveLength(0);
    expect(messages(values)).toEqual(["gradingGuideRequired"]);
  });

  it("tieu chi tuy chon; diem tieu chi la goi y cham tay, khong so voi diem cua cau (UNI-3061)", () => {
    expect(messages(essay([["Mo bai", "0,5"], ["Than bai", "1,5"]]))).toEqual([]);
    expect(messages(essay([]))).toEqual([]);
    expect(messages(essay([["Mo bai", "0,5"], ["Than bai", "1"]]))).toEqual([]);
    expect(messages(essay([["Mo bai", "0"], ["", "2"]]))).toEqual(["criterionPointsInvalid", "criterionRequired"]);
  });

  it("so chu goi y la so nguyen duong hoac de trong", () => {
    const values = essay([["Y chinh", "1"]]);
    values.body.wordLimit = "200";
    expect(messages(values)).toEqual([]);
    values.body.wordLimit = "2,5";
    expect(messages(values)).toEqual(["wordLimitInvalid"]);
  });

  it("luu: tieu chi doi sang so (diem tieu chi van gui), kem nang luc, khong gui diem cua cau", () => {
    const values = essay([["Mo bai", "0,5"], ["Than bai", "1,5"]]);
    values.body.sampleAnswer = "  Bai mau  ";
    values.body.wordLimit = "200";
    values.competencyCode = "VACT-NN-TV";
    const request = toSaveRequest(values);
    expect(request.competencyCode).toBe("VACT-NN-TV");
    expect(request.body).toEqual({
      type: "ESSAY",
      gradingGuide: "Huong dan cham",
      rubric: [
        { id: "r0", description: "Mo bai", points: 0.5 },
        { id: "r1", description: "Than bai", points: 1.5 },
      ],
      sampleAnswer: "Bai mau",
      wordLimit: 200,
    });
    expect(rubricTotal(values.body.rubric)).toBe(2);
    expect(request).not.toHaveProperty("points");
  });

  it("doc lai cau mau Tu luan vao bieu mau", () => {
    const values = toEditorValues(fakeQuestions.require("q-8001"));
    expect(values.type).toBe("ESSAY");
    expect(values.body.rubric.map((criterion) => criterion.points)).toEqual(["0,25", "0,25", "1", "0,5"]);
    expect(values.body.wordLimit).toBe("200");
    expect(messages(values)).toEqual([]);
  });
});

describe("cach cham Dung/Sai khong mang diem (UNI-3061)", () => {
  it("cau moi khong co cach cham, bang diem hay diem tung y", () => {
    const values = classified("TRUE_FALSE");
    expect(values.body).not.toHaveProperty("scoringMethod");
    expect(values.body).not.toHaveProperty("scoreTable");
    expect(values.body.statements.every((statement) => !("points" in statement))).toBe(true);
  });

  it("hop le khi moi y co dap an", () => {
    expect(messages(trueFalse(4))).toEqual([]);
  });

  it("luu chi gui cac y, khong gui cach cham, bang diem hay diem tung y (UNI-3077)", () => {
    const request = toSaveRequest(trueFalse(4));
    expect(request.body).toEqual({
      type: "TRUE_FALSE",
      statements: [0, 1, 2, 3].map((index) => ({ id: `s${index}`, content: `Y ${index + 1}`, answer: true })),
    });
  });
});

describe("dieu kien San sang cho quy tac cham", () => {
  const ruleIssues = (question: QuestionDetail) =>
    evaluateReadiness(question, { reference }).rules.flatMap((rule) => rule.issues.map((issue) => issue.code));

  it("cau Tu luan mau: tong diem tieu chi khong con la dieu kien San sang (UNI-3061)", () => {
    expect(evaluateReadiness(fakeQuestions.require("q-8001"), { reference }).ready).toBe(true);
    expect(ruleIssues(fakeQuestions.require("q-8002"))).not.toContain("RUBRIC_TOTAL_MISMATCH");
  });

  it("Tu luan can huong dan cham; tieu chi tuy chon, tieu chi trong mo ta thi bao loi (D20)", () => {
    const question = structuredClone(fakeQuestions.require("q-8001"));
    if (question.body.type !== "ESSAY") throw new Error("not essay");
    question.body.rubric = [];
    expect(ruleIssues(question)).toEqual([]);
    question.body.gradingGuide = " ";
    expect(ruleIssues(question)).toEqual(["NO_GRADING_GUIDE"]);
    question.body.gradingGuide = "Huong dan";
    question.body.rubric = [{ id: "r1", description: " ", points: 2 }];
    expect(ruleIssues(question)).toEqual(["CRITERION_EMPTY"]);
  });

  it("Dung/Sai khong con doi bang diem (UNI-3061), chi can co y", () => {
    const question = structuredClone(fakeQuestions.require("q-8004"));
    if (question.body.type !== "TRUE_FALSE") throw new Error("not true/false");
    expect(ruleIssues(question)).toEqual([]);
    question.body.statements = [];
    expect(ruleIssues(question)).toContain("NO_STATEMENTS");
  });
});

describe("loc nang luc va dang Tu luan", () => {
  it("bo loc nang luc tren URL nam trong Bo loc khac", () => {
    const filters = parseQuestionFilters("?competency=VACT-TOAN&type=ESSAY");
    expect(filters).toMatchObject({ competency: "VACT-TOAN", type: "ESSAY" });
    expect(countAdvancedFilters(filters)).toBe(1);
    expect(serializeQuestionFilters({ ...DEFAULT_QUESTION_FILTERS, competency: "VACT-TOAN" })).toBe("competency=VACT-TOAN");
    expect(toListQuestionsQuery(filters)).toMatchObject({ competencyCode: "VACT-TOAN", type: "ESSAY" });
  });

  it("API loc theo nang luc va dang Tu luan", async () => {
    const byCompetency = await listQuestions({ competencyCode: "VACT-TOAN", size: 100 });
    expect(byCompetency.content.map((question) => question.id)).toContain("q-8008");
    expect(byCompetency.content.every((question) => question.competencyCode === "VACT-TOAN")).toBe(true);
    const essays = await listQuestions({ type: "ESSAY", size: 100 });
    expect(essays.content.map((question) => question.id)).toEqual(expect.arrayContaining(["q-8001", "q-8002"]));
    expect(essays.content.every((question) => question.type === "ESSAY")).toBe(true);
  });
});

describe("phien ban luu quy tac cham va nang luc", () => {
  it("doi tieu chi cham hoac nang luc la thay doi noi dung", () => {
    const essayBefore = toSnapshot(fakeQuestions.require("q-8001"));
    const essayAfter = structuredClone(essayBefore);
    if (essayAfter.body.type !== "ESSAY") throw new Error("not essay");
    essayAfter.body.rubric[0]!.points = 0.5;
    essayAfter.competencyCode = "VACT-NN-TV";
    expect(diffSnapshots(essayBefore, essayAfter).map((change) => change.field)).toEqual(["body", "competencyCode"]);
  });

  it("luu cau giu nang luc", async () => {
    const question = fakeQuestions.require("q-8007");
    const values = toEditorValues(question);
    const { question: saved } = await updateQuestion(question.id, { ...toSaveRequest(values), expectedRevision: question.revision });
    expect(saved.competencyCode).toBe("VACT-NN-TA");
  });
});
