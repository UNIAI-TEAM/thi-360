import { describe, expect, it } from "vitest";
import { correctAnswer, emptyAnswer, gradePreview, normalizeAnswer, type PreviewAnswer } from "../preview/grading";
import type { QuestionBody, QuestionDetail } from "../types";

function question(body: QuestionBody, children: QuestionDetail[] = []): QuestionDetail {
  return {
    id: `q-${body.type}`,
    code: "CH-TEST",
    type: body.type,
    status: "READY",
    contentPreview: "",
    content: "",
    subjectCode: "MATH",
    gradeCode: "G12",
    difficultyCode: "EASY",
    knowledge: [],
    taskTypeCode: null,
    tagCodes: [],
    hasSolution: false,
    version: 1,
    revision: 0,
    usedInExamCount: 0,
    sourceCode: null,
    createdBy: { id: "u", name: "U" },
    createdAt: "2026-11-01T00:00:00Z",
    updatedAt: "2026-11-01T00:00:00Z",
    body,
    solution: null,
    commonMistakes: null,
    attachmentIds: [],
    children,
  };
}

const options = [
  { id: "a", content: "A", correct: true },
  { id: "b", content: "B", correct: true },
  { id: "c", content: "C", correct: false },
  { id: "d", content: "D", correct: false },
];

describe("cham thu: dem theo y dung, cau hoi khong mang diem (UNI-3061)", () => {
  it("Mot dap an: dung 1, sai 0, bo trong la blank", () => {
    const q = question({ type: "SINGLE_CHOICE", options: [options[0]!, options[2]!] });
    expect(gradePreview(q, { type: "SINGLE_CHOICE", selected: "a" })).toMatchObject({ state: "correct", earned: 1 });
    expect(gradePreview(q, { type: "SINGLE_CHOICE", selected: "c" })).toMatchObject({ state: "wrong", earned: 0 });
    expect(gradePreview(q, emptyAnswer(q))).toMatchObject({ state: "blank", earned: 0, max: 1 });
  });

  it("Nhieu dap an: cham ca cau, phai chon du bo dap an dung; thieu hoac thua deu 0 (UNI-3077)", () => {
    const q = question({ type: "MULTIPLE_CHOICE", options });
    const pick = (selected: string[]) => gradePreview(q, { type: "MULTIPLE_CHOICE", selected });
    expect(pick(["a", "b"])).toMatchObject({ state: "correct", earned: 1 });
    expect(pick(["b", "a"])).toMatchObject({ state: "correct", earned: 1 });
    expect(pick(["a"])).toMatchObject({ state: "wrong", earned: 0 });
    expect(pick(["a", "c"])).toMatchObject({ state: "wrong", earned: 0 });
    expect(pick(["a", "b", "c"])).toMatchObject({ state: "wrong", earned: 0 });
  });

  it("Tra loi ngan: chuan hoa khoang trang, NFC, hoa thuong; khong doi dau phay thanh dau cham", () => {
    const q = question({ type: "SHORT_ANSWER", answers: ["0,5", "Hà Nội"], inputHint: null });
    const grade = (text: string) => gradePreview(q, { type: "SHORT_ANSWER", text });
    expect(grade("  HÀ   nội ")).toMatchObject({ state: "correct", earned: 1 });
    expect(grade("Ha\u0300 No\u0302\u0323i").state).toBe("correct");
    expect(grade("0,5").state).toBe("correct");
    expect(grade("0.5").state).toBe("wrong");
    expect(grade("   ").state).toBe("blank");
    expect(normalizeAnswer("E\u0301")).toBe(normalizeAnswer("É"));
  });

  it("Dien khuyet: dem vi tri khop, moi vi tri theo dap an cua chinh no", () => {
    const q = question(
      {
        type: "CLOZE",
        passage: "[[b1]] và [[b2]]",
        blanks: [
          { id: "b1", answers: ["x", "X1"] },
          { id: "b2", answers: ["y"] },
        ],
      });
    const result = gradePreview(q, { type: "CLOZE", values: { b1: "x1", b2: "x" } });
    expect(result).toMatchObject({ state: "partial", earned: 1, max: 2 });
    expect(result.parts.map((part) => part.state)).toEqual(["correct", "wrong"]);
    expect(gradePreview(q, { type: "CLOZE", values: { b1: "", b2: "" } }).state).toBe("blank");
    expect(gradePreview(q, correctAnswer(q))).toMatchObject({ state: "correct", earned: 2 });
  });

  it("Dung/Sai: dem y dung, bo trong khong tinh la dung", () => {
    const q = question(
      {
        type: "TRUE_FALSE",
        statements: [
          { id: "s1", content: "", answer: true },
          { id: "s2", content: "", answer: false },
          { id: "s3", content: "", answer: true },
        ],
      });
    const result = gradePreview(q, { type: "TRUE_FALSE", values: { s1: true, s2: true, s3: null } });
    expect(result).toMatchObject({ state: "partial", earned: 1, max: 3 });
    expect(result.parts.map((part) => part.state)).toEqual(["correct", "wrong", "blank"]);
    expect(result.parts[0]).toEqual({ key: "s1", state: "correct" });
  });

  it("Dung/Sai: muc diem theo so y dung dat o bai thi, cham thu chi dem y dung", () => {
    const q = question(
      {
        type: "TRUE_FALSE",
        statements: ["s1", "s2", "s3", "s4"].map((id) => ({ id, content: "", answer: true })),
      });
    const grade = (values: Record<string, boolean | null>) => gradePreview(q, { type: "TRUE_FALSE", values });
    expect(grade({ s1: true, s2: true, s3: true, s4: false })).toMatchObject({ earned: 3, max: 4, state: "partial" });
    expect(grade({ s1: true, s2: false, s3: false, s4: false }).earned).toBe(1);
    expect(grade({ s1: false, s2: false, s3: false, s4: false })).toMatchObject({ earned: 0, state: "wrong" });
    expect(grade({ s1: true, s2: true, s3: true, s4: true })).toMatchObject({ earned: 4, state: "correct" });
  });

  it("Ghep doi: dem cap dung, cap bo trong 0", () => {
    const q = question(
      {
        type: "MATCHING",
        left: [
          { id: "l1", content: "" },
          { id: "l2", content: "" },
          { id: "l3", content: "" },
        ],
        right: [
          { id: "r1", content: "" },
          { id: "r2", content: "" },
          { id: "r3", content: "" },
          { id: "r4", content: "" },
        ],
        pairs: [
          { leftId: "l1", rightId: "r1" },
          { leftId: "l2", rightId: "r2" },
          { leftId: "l3", rightId: "r2" },
        ],
        reuseRight: true,
      });
    const answer: PreviewAnswer = { type: "MATCHING", picks: { l1: "r1", l2: "r3", l3: null } };
    const result = gradePreview(q, answer);
    expect(result).toMatchObject({ state: "partial", earned: 1, max: 3 });
    expect(result.parts.map((part) => part.state)).toEqual(["correct", "wrong", "blank"]);
    expect(gradePreview(q, correctAnswer(q))).toMatchObject({ state: "correct", earned: 3 });
  });

  it("Bo cau hoi: cong ket qua cac cau con (Mot dap an, Tra loi ngan, Dung/Sai)", () => {
    const single = question({ type: "SINGLE_CHOICE", options: [options[0]!, options[2]!] });
    const shortAnswer = question({ type: "SHORT_ANSWER", answers: ["42"], inputHint: null });
    const set = question({ type: "QUESTION_SET", passage: "", childIds: [single.id, shortAnswer.id] }, [single, shortAnswer]);

    const answered = gradePreview(set, {
      type: "QUESTION_SET",
      children: {
        [single.id]: { type: "SINGLE_CHOICE", selected: "a" },
        [shortAnswer.id]: { type: "SHORT_ANSWER", text: "0" },
      },
    });
    expect(answered).toMatchObject({ earned: 1, max: 2, hasManualPart: false, state: "partial" });
    expect(answered.children[single.id]!.state).toBe("correct");
    expect(answered.children[shortAnswer.id]!.state).toBe("wrong");
    expect(gradePreview(set, emptyAnswer(set)).state).toBe("blank");
    expect(gradePreview(set, correctAnswer(set))).toMatchObject({ earned: 2, max: 2, state: "correct" });
  });

  it("Tu luan: khong co diem tu dong, bo trong la blank", () => {
    const q = question({ type: "ESSAY", gradingGuide: "G", rubric: [], sampleAnswer: null, wordLimit: 500 });
    expect(gradePreview(q, { type: "ESSAY", text: "một hai ba" })).toMatchObject({
      state: "manual",
      earned: 0,
      max: 1,
      hasManualPart: true,
    });
    expect(gradePreview(q, emptyAnswer(q)).state).toBe("blank");
  });
});
