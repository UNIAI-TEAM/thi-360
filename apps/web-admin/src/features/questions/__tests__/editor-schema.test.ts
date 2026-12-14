import { describe, expect, it } from "vitest";
import {
  emptyChild,
  emptyEditorValues,
  findRemovedBlankIndices,
  parsePoints,
  removeBlankMarker,
  toEditorValues,
  toSaveRequest,
  type QuestionEditorValues,
} from "../editor-form";
import { questionEditorSchema, validateQuestionEditor } from "../editor-schema";
import { fromWireBody, type WireBody } from "../wire-body";
import { fixtureAll } from "./api-fixtures";

const KNOWLEDGE = [{ nodeId: "k-1", code: "MAP-1", name: "Ham so bac nhat", primary: true }];

function classified(values: QuestionEditorValues): QuestionEditorValues {
  return {
    ...values,
    subjectCode: "MATH",
    gradeCode: "G10",
    difficultyCode: "EASY",
    knowledge: KNOWLEDGE,
    content: "Đề bài",
  };
}

function singleChoice(correct: number[]): QuestionEditorValues {
  const values = classified(emptyEditorValues("SINGLE_CHOICE"));
  values.body.options = values.body.options.map((option, index) => ({
    ...option,
    content: `Phương án ${index + 1}`,
    correct: correct.includes(index),
  }));
  return values;
}

const messages = (values: QuestionEditorValues) => validateQuestionEditor(values).map((issue) => issue.message);

describe("lược đồ biểu mẫu soạn câu hỏi", () => {
  it("biểu mẫu trống báo đủ trường bắt buộc", () => {
    expect(messages(emptyEditorValues("SINGLE_CHOICE"))).toEqual(
      expect.arrayContaining([
        "subjectRequired",
        "gradeRequired",
        "difficultyRequired",
        "knowledgeRequired",
        "contentRequired",
        "optionRequired",
        "singleCorrectRequired",
      ]),
    );
  });

  it("một đáp án: cần đúng một phương án đúng", () => {
    expect(messages(singleChoice([0]))).toEqual([]);
    expect(messages(singleChoice([]))).toContain("singleCorrectRequired");
    expect(messages(singleChoice([0, 2]))).toContain("singleCorrectRequired");
  });

  it("ô HTML không còn chữ nào là trống như backend isBlankHtml, ô chỉ có ảnh thì không", () => {
    const base = singleChoice([0]);
    for (const empty of ["<p></p><p></p>", "<p> </p>", "<p><br></p>"]) {
      expect(messages({ ...base, content: empty })).toEqual(["contentRequired"]);
      expect(
        messages({ ...base, body: { ...base.body, options: base.body.options.map((o, i) => (i === 1 ? { ...o, content: empty } : o)) } }),
      ).toEqual(["optionRequired"]);
    }
    const imageOnly = '<p><img src="/api/v1/admin/question-assets/9b8f8b1f-9b8f-4b8f-9b8f-9b8f8b8f8b8f" data-asset-id="9b8f8b1f-9b8f-4b8f-9b8f-9b8f8b8f8b8f"></p>';
    expect(messages({ ...base, content: imageOnly })).toEqual([]);
  });

  it("nhiều đáp án: cần ít nhất một phương án đúng và ít nhất 2 phương án", () => {
    const values = { ...singleChoice([0, 1]), type: "MULTIPLE_CHOICE" as const };
    expect(messages(values)).toEqual([]);
    expect(messages({ ...values, body: { ...values.body, options: values.body.options.map((o) => ({ ...o, correct: false })) } })).toContain(
      "multipleCorrectRequired",
    );
    expect(messages({ ...values, body: { ...values.body, options: values.body.options.slice(0, 1) } })).toContain("optionsMin");
  });

  it("ô điểm tiêu chí nhận cả dấu phẩy; câu hỏi không còn ô Điểm (UNI-3061)", () => {
    expect(parsePoints("1,5")).toBe(1.5);
    expect(parsePoints("2.25")).toBe(2.25);
    expect(parsePoints("abc")).toBeNaN();
    expect(singleChoice([0])).not.toHaveProperty("points");
    expect(messages(singleChoice([0]))).toEqual([]);
  });

  it("đúng/sai: mỗi ý phải chọn Đúng hoặc Sai", () => {
    const values = classified(emptyEditorValues("TRUE_FALSE"));
    values.body.statements = values.body.statements.map((statement) => ({ ...statement, content: "Ý" }));
    const issues = validateQuestionEditor(values);
    expect(issues.filter((issue) => issue.message === "statementAnswerRequired")).toHaveLength(2);
    expect(issues[issues.length - 1]?.path).toEqual(["body", "statements", 1, "answer"]);
    values.body.statements = values.body.statements.map((statement) => ({ ...statement, answer: "TRUE" }));
    expect(messages(values)).toEqual([]);
  });

  it("đúng/sai: questionEditorSchema quy null về chuỗi rỗng và dùng khóa lỗi riêng thay vì lỗi thô của z.enum", () => {
    const values = classified(emptyEditorValues("TRUE_FALSE"));
    values.body.statements = values.body.statements.map((statement, index) => ({
      ...statement,
      content: `Ý ${index + 1}`,
      answer: index === 0 ? (null as unknown as "") : "TRUE",
    }));
    const nullResult = questionEditorSchema.safeParse(values);
    expect(nullResult.success).toBe(false);
    if (!nullResult.success) {
      expect(nullResult.error.issues.map((issue) => issue.message)).toEqual(["statementAnswerRequired"]);
    }

    values.body.statements[0]!.answer = "MAYBE" as unknown as "";
    const invalidResult = questionEditorSchema.safeParse(values);
    expect(invalidResult.success).toBe(false);
    if (!invalidResult.success) {
      expect(invalidResult.error.issues.every((issue) => issue.message === "statementAnswerRequired")).toBe(true);
    }
  });

  it("điền khuyết: số chỗ trống ___ phải bằng số ô đáp án", () => {
    const values = classified(emptyEditorValues("CLOZE"));
    values.content = "Thủ đô của Việt Nam là ___ .";
    expect(messages(values)).toContain("blanksMin");
    values.body.blanks = [{ id: "b1", answers: [{ id: "a1", value: "Hà Nội" }] }];
    expect(messages(values)).toEqual([]);
    values.content = "Không có chỗ trống.";
    expect(messages(values)).toContain("blankCountMismatch");
    values.content = "___ và ___";
    values.body.blanks.push({ id: "b2", answers: [{ id: "a2", value: " " }] });
    expect(messages(values)).toEqual(["blankAnswerRequired"]);
  });

  it("ghép đôi: mục trái cần nội dung và lựa chọn đúng, lựa chọn không được trống", () => {
    const values = classified(emptyEditorValues("MATCHING"));
    expect(messages(values)).toEqual(expect.arrayContaining(["matchLeftRequired", "matchRightRequired"]));
    values.body.left = values.body.left.map((item, index) => ({ ...item, content: `Mục ${index}` }));
    values.body.right = values.body.right.map((item, index) => ({ ...item, content: `Lựa chọn ${index}` }));
    expect(messages(values)).toEqual([]);
    values.body.right = [...values.body.right, { id: "spare", content: "" }];
    expect(messages(values)).toEqual(["matchRightRequired"]);
  });

  it("câu chùm: cần đoạn dẫn và ít nhất 2 câu con hợp lệ", () => {
    const values = classified(emptyEditorValues("QUESTION_SET"));
    values.content = "";
    expect(messages(values)).toEqual(expect.arrayContaining(["passageRequired", "childrenMin"]));

    values.content = "Đoạn dẫn";
    const first = emptyChild("SINGLE_CHOICE");
    first.content = "Câu 1";
    first.body.options = first.body.options.map((option, index) => ({ ...option, content: `P${index}`, correct: index === 0 }));
    values.children = [first];
    expect(messages(values)).toEqual(["childrenMin"]);

    const second = emptyChild("TRUE_FALSE");
    values.children = [first, second];
    const issues = validateQuestionEditor(values);
    expect(issues.map((issue) => issue.path[0])).toEqual(expect.arrayContaining(["children"]));
    expect(issues.find((issue) => issue.message === "childContentRequired")?.path).toEqual(["children", 1, "content"]);
  });

  it("zod resolver đưa lỗi về đúng đường dẫn với khóa dịch", () => {
    const result = questionEditorSchema.safeParse(singleChoice([]));
    expect(result.success).toBe(false);
    if (!result.success) {
      expect(result.error.issues).toContainEqual(
        expect.objectContaining({ path: ["body", "options"], message: "singleCorrectRequired" }),
      );
    }
  });
});

describe("chỗ trống của câu Điền đáp án", () => {
  it("xóa đúng chỗ trống thứ n", () => {
    expect(removeBlankMarker("a ___ b ___ c", 1)).toBe("a ___ b  c");
    expect(removeBlankMarker("a ___ b", 3)).toBe("a ___ b");
  });

  it("tìm đúng chỗ trống đã bị xóa khỏi đề bài (UNI-2878)", () => {
    const html = "<p>A ___ B ___ C ___.</p>";
    // Xóa một chỗ trống ở đầu, giữa, cuối.
    expect(findRemovedBlankIndices(html, "<p>A  B ___ C ___.</p>")).toEqual([0]);
    expect(findRemovedBlankIndices(html, "<p>A ___ B  C ___.</p>")).toEqual([1]);
    expect(findRemovedBlankIndices(html, "<p>A ___ B ___ C .</p>")).toEqual([2]);
    // Xóa một dấu gạch hoặc gõ chen vào giữa `___` cũng làm mất chỗ trống đó.
    expect(findRemovedBlankIndices(html, "<p>A ___ B __ C ___.</p>")).toEqual([1]);
    expect(findRemovedBlankIndices(html, "<p>A ___ B _x__ C ___.</p>")).toEqual([1]);
    // Bôi đen nhiều chỗ trống rồi xóa/cắt, hoặc chọn tất cả rồi xóa.
    expect(findRemovedBlankIndices(html, "<p>A  C ___.</p>")).toEqual([0, 1]);
    expect(findRemovedBlankIndices(html, "<p>A ___.</p>")).toEqual([1, 2]);
    expect(findRemovedBlankIndices(html, "<p></p>")).toEqual([0, 1, 2]);
    expect(findRemovedBlankIndices(html, "")).toEqual([0, 1, 2]);
    // Dán đè đoạn có ba chỗ trống bằng chữ có một chỗ trống: giữ chỗ trống đầu của đoạn, bỏ phần dư.
    expect(findRemovedBlankIndices("<p>A ___ B ___ C ___ D.</p>", "<p>A x ___ y D.</p>")).toEqual([1, 2]);
    // Chỗ trống đứng sát nhau.
    expect(findRemovedBlankIndices("<p>___ ___ ___</p>", "<p> ___ ___</p>")).toEqual([0]);
  });

  it("không báo xóa khi số chỗ trống không giảm", () => {
    const html = "<p>A ___ B ___</p>";
    expect(findRemovedBlankIndices(html, html)).toEqual([]);
    expect(findRemovedBlankIndices(html, "<p>A ___ Bờ ___ thêm</p>")).toEqual([]);
    expect(findRemovedBlankIndices(html, "<p>___ A ___ B ___</p>")).toEqual([]);
    expect(findRemovedBlankIndices(html, "<p>A ___ B</p><p>___</p>")).toEqual([]);
  });
});

describe("chuyển đổi giữa câu hỏi và biểu mẫu", () => {
  it("mọi câu mẫu đi qua biểu mẫu rồi trở lại giữ nguyên phần thân và phân loại, bỏ mọi điểm cũ (UNI-3061)", () => {
    // Dữ liệu mẫu là bản cũ còn mang điểm: thân gửi lên phải giống thân đã bỏ điểm.
    const withoutPoints = (body: QuestionEditorValues["body"] | unknown) => fromWireBody(body as WireBody);
    for (const question of fixtureAll()) {
      const values = toEditorValues(question);
      const request = toSaveRequest(values);
      expect(request.type, question.code).toBe(question.type);
      expect(request.subjectCode).toBe(question.subjectCode);
      expect(request.tagCodes).toEqual(question.tagCodes);
      if (question.type === "QUESTION_SET") {
        expect(request.children.map((child) => child.id)).toEqual(question.children.map((child) => child.id));
        expect(request.children.map((child) => child.body)).toEqual(
          question.children.map((child) => withoutPoints(child.body)),
        );
        expect(request.children.every((child) => !("points" in child))).toBe(true);
        expect(request.solution).toBeNull();
      } else {
        expect(request.body, question.code).toEqual(withoutPoints(question.body));
      }
      expect(request, question.code).not.toHaveProperty("points");
    }
  });

  it("UNI-3111 (M5): giữ nguyên dạng câu con không còn hỗ trợ khi mở chùm cũ và chặn lưu với childTypeUnsupported", () => {
    const sampleSet = fixtureAll().find((question) => question.type === "QUESTION_SET");
    expect(sampleSet).toBeDefined();
    const legacySet = {
      ...sampleSet!,
      status: "RETIRED" as const,
      children: [
        sampleSet!.children[0]!,
        {
          ...sampleSet!.children[1]!,
          type: "ESSAY" as const,
          body: {
            type: "ESSAY" as const,
            gradingGuide: "<p>Chấm theo ý</p>",
            rubric: [],
            sampleAnswer: null,
            wordLimit: null,
          },
        },
      ],
    };

    const values = toEditorValues(legacySet);
    expect(values.children[1]?.type).toBe("ESSAY");

    const issues = validateQuestionEditor(values);
    expect(issues).toContainEqual({ path: ["children", 1, "type"], message: "childTypeUnsupported" });
  });
});
