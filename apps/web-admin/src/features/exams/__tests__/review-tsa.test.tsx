import { UiStringsProvider } from "@thi360/ui";
import { APP_TIME_ZONE, INTL_FORMATS, normalizeUiLocale, resolveIntlLocale } from "@thi360/web-kit/preferences";
import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { GatedStoreProvider } from "@/lib/api/gated-query";
import { render, screen, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { IntlErrorCode, NextIntlClientProvider } from "next-intl";
import type { AbstractIntlMessages, IntlError } from "next-intl";
import type { ReactElement, ReactNode } from "react";
import { beforeEach, describe, expect, it, vi } from "vitest";
import en from "@/messages/en.json";
import viMessages from "@/messages/vi.json";
import { renderWithProviders } from "@/test/render";
import { mapExamDetail } from "../api-mapping";
import { ExamPreviewPanel } from "../components/exam-preview-panel";
import { ExamReviewCheck } from "../components/exam-review-check";
import { ExamStructureView } from "../components/exam-structure-view";
import { mapIssue } from "../review-api";
import { childPositionField, formTarget, isTsaTargetField } from "../subject-forms/navigation";
import { EXAM_ID, EXAM_PATH, FakeServer, checkResultWire, examDetailWire } from "./fake-exams-server";
import { byTextContent } from "./text-content";
import { bootTsa, patchTsaReference } from "./tsa-payload-harness";

vi.mock(import("@/features/content/api"), async (importOriginal) => {
  const actual = await importOriginal();
  const { getContentReferenceFixture } = await import("@/test/fixtures/content-reference");
  const getContentReference = async (locale?: "vi" | "en") =>
    patchTsaReference(await getContentReferenceFixture(locale), locale ?? "vi");
  return { ...actual, getContentReference, defaultContentApiDeps: { getContentReference } };
});

const routerMock = vi.hoisted(() => ({ push: vi.fn() }));
vi.mock("next/navigation", () => ({ useRouter: () => routerMock }));
beforeEach(() => routerMock.push.mockReset());

const VIETNAMESE_RE =
  /[àáảãạăằắẳẵặâầấẩẫậèéẻẽẹêềếểễệìíỉĩịòóỏõọôồốổỗộơờớởỡợùúủũụưừứửữựỳýỷỹỵđÀÁẢÃẠĂẰẮẲẴẶÂẦẤẨẪẬÈÉẺẼẸÊỀẾỂỄỆÌÍỈĨỊÒÓỎÕỌÔỒỐỔỖỘƠỜỚỞỠỢÙÚỦŨỤƯỪỨỬỮỰỲÝỶỸỴĐ]/;

function tsaExamWire() {
  return examDetailWire({
    kind: "TSA",
    scope: "FULL",
    code: "TSA-FULL-01",
    name: "TSA Đánh giá tư duy",
    maxScore: 100,
    parts: [
      {
        id: "part-math",
        order: 1,
        name: "Tư duy Toán học",
        durationMinutes: 60,
        questionCount: 40,
        participation: { mode: "ALL" },
        sections: [
          {
            id: "sec-toan",
            subjectCode: "TOAN",
            questionCount: 40,
            blocks: [
              {
                id: "blk-toan-1",
                name: "Khảo sát hàm số",
                topicLabel: "Hàm số bậc ba",
                questionType: "SINGLE_CHOICE",
                questionCount: 1,
                requiredPointsPerQuestion: 1,
              },
              {
                id: "blk-toan-2",
                name: "Số phức và hình học",
                topicLabel: "Tọa độ không gian",
                questionType: "SHORT_ANSWER",
                questionCount: 1,
                requiredPointsPerQuestion: 1,
              },
            ],
          },
        ],
      },
      {
        id: "part-reading",
        order: 2,
        name: "Tư duy Đọc hiểu",
        durationMinutes: 30,
        questionCount: 20,
        participation: { mode: "ALL" },
        sections: [
          {
            id: "sec-van",
            subjectCode: "VAN",
            questionCount: 20,
            blocks: [
              {
                id: "blk-read",
                name: "Đọc hiểu",
                questionType: "QUESTION_SET",
                questionCount: 20,
                setCount: 2,
                setSize: 10,
                requiredPointsPerQuestion: 1,
                childConditions: [
                  {
                    from: 10,
                    to: 10,
                    nodeIds: [],
                    answerType: "MATCHING",
                    difficultyCode: "VD",
                    label: "Hoàn thành đoạn tóm tắt",
                  },
                ],
              },
            ],
          },
        ],
      },
      {
        id: "part-science",
        order: 3,
        name: "Tư duy Khoa học",
        durationMinutes: 60,
        questionCount: 40,
        participation: { mode: "ALL" },
        sections: [
          {
            id: "sec-hoa",
            subjectCode: "HOA",
            questionCount: 13,
            blocks: [
              {
                id: "blk-hoa",
                name: "Chùm Hóa học",
                questionType: "QUESTION_SET",
                questionCount: 13,
                setCountRange: { min: 3, max: 3 },
                setSizeRange: { min: 4, max: 5 },
                requiredPointsPerQuestion: 1,
              },
            ],
            topicMatrix: [
              {
                id: "row-hoa-1",
                name: "Cân bằng hóa học",
                gradeCode: "G11",
                nodeIds: [],
                unresolved: [],
                enforcement: "REQUIRED",
                cells: [{ difficultyCode: "TH", count: 1 }],
              },
            ],
          },
        ],
      },
    ] as never,
  });
}

function wireCheck(issues: Record<string, unknown>[]) {
  return {
    ...checkResultWire("INVALID"),
    issueCount: issues.length,
    groups: [{ group: "STRUCTURE", status: "FAIL", issues }],
    paths: [{ pathId: "default", result: "INVALID", issues: [] }],
    listingCheck: { group: "LISTING", status: "PASS", issues: [] },
  };
}

function renderTsaCheck(issues: Record<string, unknown>[], locale?: "en") {
  const detail = tsaExamWire();
  const server = new FakeServer()
    .on("GET", `${EXAM_PATH}/check`, { status: 200, body: wireCheck(issues) })
    .on("GET", `${EXAM_PATH}/structure`, {
      status: 200,
      body: { examId: EXAM_ID, revision: detail.revision, parts: detail.parts, examQuotas: [] },
    });
  server.install();
  return renderWithProviders(
    <ExamReviewCheck exam={mapExamDetail(detail)} onPreview={() => {}} active />,
    locale ? { locale, messages: en } : undefined,
  );
}

const blockedChipText = (count: number) =>
  viMessages.exams.review.stickySummary.blockingErrors.replace("{count, number}", String(count));

const MATH_AND_CHEM_ISSUES = [
  {
    key: "toan-1",
    code: "ROW_SHORTAGE",
    severity: "ERROR",
    group: "SOURCE",
    subjectCode: "TOAN",
    target: { sectionId: "sec-toan", blockId: "blk-toan-1" },
    message: {
      vi: "Dòng Hàm số bậc ba thiếu 1 câu trắc nghiệm một lựa chọn.",
      en: "Row Hàm số bậc ba is short by 1 single-choice question.",
    },
  },
  {
    key: "toan-2",
    code: "ROW_SHORTAGE",
    severity: "ERROR",
    group: "SOURCE",
    subjectCode: "TOAN",
    target: { sectionId: "sec-toan", blockId: "blk-toan-2" },
    message: {
      vi: "Dòng Tọa độ không gian thiếu 1 câu trả lời ngắn.",
      en: "Row Tọa độ không gian is short by 1 short-answer question.",
    },
  },
  {
    key: "hoa-1",
    code: "TOPIC_CELL_SHORTAGE",
    difficultyCode: "TH",
    severity: "ERROR",
    group: "SOURCE",
    subjectCode: "HOA",
    target: { sectionId: "sec-hoa", rowId: "row-hoa-1" },
    message: {
      vi: "Dòng chuyên đề Cân bằng hóa học ở mức Thông hiểu cần thêm 1 câu.",
      en: "Topic row Cân bằng hóa học at Understanding level needs 1 more question.",
    },
  },
];

describe("AC-1 (TSA AC 51): bước 4 hiện lỗi TSA và điều hướng theo target", () => {
  it("2 lỗi Toán + 1 lỗi Hóa từ wire qua mapIssue: headline 3 lỗi, đúng 3 dòng và href từng môn/dòng/rowId", async () => {
    renderTsaCheck(MATH_AND_CHEM_ISSUES);

    expect(await screen.findByText(blockedChipText(3))).toBeInTheDocument();
    const errors = within(await screen.findByTestId("findings-errors"));
    expect(errors.getByText(byTextContent(MATH_AND_CHEM_ISSUES[0]!.message.vi))).toBeInTheDocument();
    expect(errors.getByText(byTextContent(MATH_AND_CHEM_ISSUES[1]!.message.vi))).toBeInTheDocument();
    expect(errors.getByText(byTextContent(MATH_AND_CHEM_ISSUES[2]!.message.vi))).toBeInTheDocument();

    const links = errors.getAllByRole("link");
    expect(links).toHaveLength(3);
    expect(links.map((link) => link.getAttribute("href"))).toEqual([
      `/exams/${EXAM_ID}/structure?section=sec-toan&row=blk-toan-1&from=review`,
      `/exams/${EXAM_ID}/structure?section=sec-toan&row=blk-toan-2&from=review`,
      `/exams/${EXAM_ID}/structure?section=sec-hoa&from=review`,
    ]);
    for (const link of links) {
      expect(link).toHaveAccessibleName(new RegExp(`^${viMessages.exams.review.findings.open}: `));
    }
  });

  it("nguồn chung của nhiều dòng: mở dòng đầu tiên trong danh sách máy chủ trả", async () => {
    renderTsaCheck([{ ...MATH_AND_CHEM_ISSUES[0], code: "SHARED_SOURCE_SHORTAGE", target: { sectionId: "sec-toan" }, blockIds: ["blk-toan-2", "blk-toan-1"] }]);
    const errors = within(await screen.findByTestId("findings-errors"));
    expect(errors.getByRole("link")).toHaveAttribute("href", `/exams/${EXAM_ID}/structure?section=sec-toan&row=blk-toan-2&from=review`);
  });

  it("SET_REJECTED_AT_POSITION với target.position = 10: mapIssue giữ childPosition và link mở field=childConditions:10", async () => {
    const rawIssue = {
      key: "read-pos-10",
      code: "SET_REJECTED_AT_POSITION",
      severity: "ERROR",
      group: "QUESTION_SET",
      subjectCode: "VAN",
      target: { sectionId: "sec-van", blockId: "blk-read", position: 10 },
      message: {
        vi: "Vị trí 10 (Hoàn thành đoạn tóm tắt) chưa có bộ câu hỏi hợp lệ.",
        en: "Position 10 (Hoàn thành đoạn tóm tắt) has no valid question set.",
      },
    };
    const mapped = mapIssue(rawIssue as never);
    expect(mapped.sectionId).toBe("sec-van");
    expect(mapped.blockId).toBe("blk-read");
    expect(mapped.childPosition).toBe(10);
    expect(mapped.message).toEqual(rawIssue.message);

    renderTsaCheck([rawIssue]);

    const errors = within(await screen.findByTestId("findings-errors"));
    const link = errors.getByRole("link");
    expect(link.getAttribute("href")).toBe(
      `/exams/${EXAM_ID}/structure?section=sec-van&row=blk-read&field=childConditions%3A10&from=review`,
    );
  });

  it("bản en: hiện message.en, tên dòng tiếng Việt nằm trong [data-exam-content] và không rò chữ Việt ra ngoài", async () => {
    const readingPosIssue = {
      key: "read-pos-10",
      code: "SET_REJECTED_AT_POSITION",
      severity: "ERROR",
      group: "QUESTION_SET",
      subjectCode: "VAN",
      target: { sectionId: "sec-van", blockId: "blk-read", position: 10 },
      message: {
        vi: "Vị trí 10 (Hoàn thành đoạn tóm tắt) chưa có bộ câu hỏi hợp lệ.",
        en: "Position 10 (Hoàn thành đoạn tóm tắt) has no valid question set.",
      },
    };
    const { container } = renderTsaCheck([...MATH_AND_CHEM_ISSUES, readingPosIssue], "en");

    const errors = within(await screen.findByTestId("findings-errors"));
    await errors.findByText("Mathematics");
    expect(errors.getByText(byTextContent(/Row Hàm số bậc ba is short/))).toBeInTheDocument();
    expect(errors.getByText(byTextContent(/Topic row Cân bằng hóa học at Understanding level/))).toBeInTheDocument();
    expect(errors.getByText(byTextContent(/Position 10 \(Hoàn thành đoạn tóm tắt\)/))).toBeInTheDocument();

    for (const authoredName of ["Hàm số bậc ba", "Tọa độ không gian", "Cân bằng hóa học", "Hoàn thành đoạn tóm tắt"]) {
      const node = errors.getByText(authoredName);
      expect(node.closest("[data-exam-content]")).not.toBeNull();
    }

    const walker = document.createTreeWalker(container, NodeFilter.SHOW_TEXT);
    const leaked: string[] = [];
    while (walker.nextNode()) {
      const node = walker.currentNode as Text;
      if (!node.data.trim()) continue;
      if (node.parentElement?.closest("[data-exam-content]")) continue;
      if (VIETNAMESE_RE.test(node.data)) leaked.push(node.data.trim());
    }
    expect(leaked).toEqual([]);
  });

  it("unit: isTsaTargetField và formTarget cho childConditions:<n>; bảng chuyên đề không còn là ô đích (UNI-3060)", () => {
    const posField = childPositionField(10);

    expect(posField).toBe("childConditions:10");
    expect(isTsaTargetField(posField)).toBe(true);
    expect(isTsaTargetField("childConditions:1")).toBe(true);

    for (const bad of [null, "", "topicMatrix:", "topicMatrix:row-hoa-1", "childConditions:0", "childConditions:-1", "childConditions:abc", "DIFFICULTY:NB"]) {
      expect(isTsaTargetField(bad)).toBe(false);
    }

    const selection = { form: "ROWS" as const, notice: false };
    expect(formTarget(selection, { sectionId: "sec-van", blockId: "blk-read", field: posField })).toEqual({
      kind: "ROW",
      blockId: "blk-read",
      field: "childConditions:10",
    });
  });

  it("bản Đọc hiểu TSA cũ có childConditions mở đúng môn bằng thiết lập đầy đủ kèm thông báo (uniworkos 1764)", async () => {
    const parts = tsaExamWire().parts!;
    bootTsa({ parts: parts as unknown as Record<string, unknown>[] });
    window.history.replaceState(null, "", `/exams/${EXAM_ID}/structure?section=sec-van&from=review`);
    renderWithProviders(<ExamStructureView examId={EXAM_ID} />);
    expect(await screen.findByTestId("full-form-notice")).toHaveAttribute("data-reason", "POSITION_CONDITION");
  });

  it("lỗi dòng chuyên đề của bản Hóa lưu theo cách cũ mở đúng môn bằng thiết lập đầy đủ kèm thông báo (UNI-3060)", async () => {
    const parts = tsaExamWire().parts!;
    bootTsa({ parts: parts as unknown as Record<string, unknown>[] });
    window.history.replaceState(null, "", `/exams/${EXAM_ID}/structure?section=sec-hoa&from=review`);
    renderWithProviders(<ExamStructureView examId={EXAM_ID} />);
    expect(await screen.findByTestId("full-form-notice")).toHaveAttribute("data-reason", "KIND_LAYOUT");
  });

  it("hồi quy 9 kỳ (HSA): lỗi không có target/message vẫn dịch và dẫn tới đúng môn hoặc dòng", async () => {
    const hsaDetail = examDetailWire({ kind: "HSA", scope: "FULL" });
    const hsaIssues = [
      {
        key: "hsa-1",
        code: "SECTION_INCOMPLETE",
        severity: "ERROR",
        group: "STRUCTURE",
        subjectCode: "MATH",
        partId: "part-1",
        sectionId: "sec-1",
      },
      {
        key: "hsa-2",
        code: "ITEM_SHAPE_SHORTAGE",
        severity: "ERROR",
        group: "SOURCE",
        subjectCode: "MATH",
        partId: "part-1",
        sectionId: "sec-1",
        blockId: "blk-1",
        blockName: "Choice",
        required: 5,
        available: 3,
      },
    ];
    new FakeServer()
      .on("GET", `${EXAM_PATH}/check`, { status: 200, body: wireCheck(hsaIssues) })
      .install();

    renderWithProviders(<ExamReviewCheck exam={mapExamDetail(hsaDetail)} onPreview={() => {}} active />);

    expect(await screen.findByText(blockedChipText(2))).toBeInTheDocument();
    const errors = within(await screen.findByTestId("findings-errors"));
    expect(errors.getByText("Môn Toán chưa hoàn tất cấu hình.")).toBeInTheDocument();
    expect(errors.getAllByRole("link").map((link) => link.getAttribute("href"))).toEqual([
      `/exams/${EXAM_ID}/structure?section=sec-1&from=review`,
      `/exams/${EXAM_ID}/structure?section=sec-1&row=blk-1&from=review`,
    ]);
  });
});

function renderWithIntlErrorSpy(
  ui: ReactElement,
  {
    locale = "vi",
    messages = viMessages,
    onError,
  }: { locale?: "vi" | "en"; messages?: AbstractIntlMessages; onError: (error: IntlError) => void },
) {
  const client = new QueryClient({ defaultOptions: { queries: { retry: false } } });
  const uiLocale = normalizeUiLocale(locale);
  function Wrapper({ children }: { children: ReactNode }) {
    return (
      <NextIntlClientProvider
        locale={resolveIntlLocale(uiLocale)}
        messages={messages}
        timeZone={APP_TIME_ZONE}
        formats={INTL_FORMATS}
        onError={onError}
      >
        <UiStringsProvider locale={uiLocale}>
          <QueryClientProvider client={client}>
            <GatedStoreProvider>{children}</GatedStoreProvider>
          </QueryClientProvider>
        </UiStringsProvider>
      </NextIntlClientProvider>
    );
  }
  return render(ui, { wrapper: Wrapper });
}

function expectedAnswerQuotaLabel(
  messages: typeof viMessages,
  typeCode: keyof typeof viMessages.content.questionType,
  formats: ReadonlyArray<keyof typeof viMessages.questions.detail.body.answerFormats>,
): string {
  return `${messages.content.questionType[typeCode]} · ${formats
    .map((code) => messages.questions.detail.body.answerFormats[code])
    .join(", ")}`;
}

describe("R1-1: khóa chỉ tiêu dạng ở câu lỗi bước 4 và màn xem trước thất bại", () => {
  it("ANSWER_TYPE_SHORTAGE không có message với SHORT_ANSWER{INTEGER}: mapIssue tách formats, vi/en hiện nhãn đúng và không MISSING_MESSAGE", async () => {
    const rawIssue = {
      key: "hoa-short-int",
      code: "ANSWER_TYPE_SHORTAGE",
      severity: "ERROR",
      group: "SOURCE",
      subjectCode: "HOA",
      sectionId: "sec-hoa",
      answerType: "SHORT_ANSWER{INTEGER}",
      required: 2,
      available: 1,
    };

    const mapped = mapIssue(rawIssue as never);
    expect(mapped.answerType).toBe("SHORT_ANSWER");
    expect(mapped.answerFormats).toEqual(["INTEGER"]);

    const detail = tsaExamWire();
    for (const entry of [
      { locale: "vi" as const, messages: viMessages, subjectName: "Hóa học" },
      { locale: "en" as const, messages: en, subjectName: "Chemistry" },
    ]) {
      new FakeServer()
        .on("GET", `${EXAM_PATH}/check`, { status: 200, body: wireCheck([rawIssue]) })
        .on("GET", `${EXAM_PATH}/structure`, {
          status: 200,
          body: { examId: EXAM_ID, revision: detail.revision, parts: detail.parts, examQuotas: [] },
        })
        .install();
      const onError = vi.fn<(error: IntlError) => void>();
      const { container, unmount } = renderWithIntlErrorSpy(
        <ExamReviewCheck exam={mapExamDetail(detail)} onPreview={() => {}} active />,
        { locale: entry.locale, messages: entry.messages, onError },
      );

      await screen.findByText(entry.subjectName);
      const errors = within(await screen.findByTestId("findings-errors"));
      const expectedLabel = expectedAnswerQuotaLabel(entry.messages, "SHORT_ANSWER", ["INTEGER"]);
      const escapedLabel = expectedLabel.replace(/[.*+?^${}()|[\]\\]/g, "\\$&");
      expect(errors.getByText(byTextContent(new RegExp(escapedLabel)))).toBeInTheDocument();
      expect(container.textContent).not.toContain("questionType.");
      expect(container.textContent).not.toContain("SHORT_ANSWER{");
      expect(onError.mock.calls.map(([err]) => err.code)).not.toContain(IntlErrorCode.MISSING_MESSAGE);
      expect(onError).not.toHaveBeenCalled();
      unmount();
    }
  });

  it("ExamPreviewPanel nhận FAILED với ANSWER_AT_LEAST_SHORTAGE và SHORT_ANSWER{DECIMAL,FRACTION,INTEGER}: không MISSING_MESSAGE, không lộ khóa thô", async () => {
    const user = userEvent.setup();
    const detail = tsaExamWire();
    new FakeServer()
      .on("POST", `${EXAM_PATH}/preview`, {
        status: 200,
        body: {
          examId: EXAM_ID,
          status: "FAILED",
          reason: "INVALID",
          version: null,
          seed: 1,
          generatedAt: "2026-12-02T01:00:00Z",
          path: { pathId: "default", choices: [] },
          issues: [
            {
              key: "preview-at-least-shortage",
              code: "ANSWER_AT_LEAST_SHORTAGE",
              severity: "ERROR",
              group: "SOURCE",
              subjectCode: "HOA",
              sectionId: "sec-hoa",
              answerType: "SHORT_ANSWER{DECIMAL,FRACTION,INTEGER}",
              required: 2,
              available: 1,
            },
          ],
        },
      })
      .install();

    const onError = vi.fn<(error: IntlError) => void>();
    const { container } = renderWithIntlErrorSpy(
      <ExamPreviewPanel
        exam={mapExamDetail(detail)}
        check={null}
        initialPathId={null}
        autoGenerate={false}
        version={null}
        onClearVersion={() => {}}
        onShowCheck={() => {}}
      />,
      { locale: "vi", messages: viMessages, onError },
    );

    await user.click(await screen.findByRole("button", { name: viMessages.exams.preview.generate }));
    expect(await screen.findByText(viMessages.exams.review.issueUnknown)).toBeInTheDocument();
    expect(container.textContent).not.toContain("questionType.");
    expect(container.textContent).not.toContain("SHORT_ANSWER{");
    expect(container.textContent).not.toContain("ANSWER_AT_LEAST_SHORTAGE");
    expect(onError.mock.calls.map(([err]) => err.code)).not.toContain(IntlErrorCode.MISSING_MESSAGE);
    expect(onError).not.toHaveBeenCalled();
  });
});
