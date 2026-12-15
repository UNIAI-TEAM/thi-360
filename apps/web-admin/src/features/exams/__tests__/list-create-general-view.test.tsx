import { screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { beforeEach, describe, expect, it, vi } from "vitest";
import en from "@/messages/en.json";
import { createExam } from "../api";
import { ExamGeneralForm } from "../components/exam-general-form";
import { ExamListView } from "../components/exam-list-view";
import { ExamsBackend } from "./fake-exams-backend";
import { EXAM_ID, EXAM_PATH, examDetailWire, examKindsWire, FakeServer, FIXED_PART } from "./fake-exams-server";
import { renderExamsUi } from "./render-exams-ui";

// Danh mục là dữ liệu của lane Nội dung; ở nhánh thật chưa có client, dùng danh mục mẫu.
vi.mock(import("@/features/content/api"), async (importOriginal) => {
  const actual = await importOriginal();
  const { getContentReferenceFixture: getContentReference } = await import("@/test/fixtures/content-reference");
  return { ...actual, getContentReference, defaultContentApiDeps: { getContentReference } };
});

const routerMock = vi.hoisted(() => ({ push: vi.fn() }));
vi.mock("next/navigation", () => ({
  useRouter: () => routerMock,
  usePathname: () => window.location.pathname,
  useSearchParams: () => new URLSearchParams(window.location.search),
}));

let backend: ExamsBackend;

beforeEach(() => {
  routerMock.push.mockReset();
  backend = new ExamsBackend();
  backend.install();
});

function facts() {
  const panel = screen.getByRole("heading", { name: "Tình trạng" }).closest("div");
  if (!panel) throw new Error("khong thay Tinh trang");
  return within(panel);
}

describe("Thông tin chung: trường mới của bảy kỳ thi", () => {
  it("BCA: thời lượng chung, thang điểm và tự luận hiện ở Tình trạng; sửa thời lượng chung rồi Lưu", async () => {
    const exam = await createExam({
      name: "BCA thu",
      code: "BCA-F-902",
      kind: "BCA",
      scope: "FULL",
      description: null,
    });
    const user = userEvent.setup();
    window.history.replaceState(null, "", `/exams/${exam.id}`);
    renderExamsUi(<ExamGeneralForm mode="edit" examId={exam.id} />);
    const shared = await screen.findByRole("textbox", { name: /Thời lượng chung/ });
    expect(shared).toHaveValue("180");
    expect(screen.getByRole("combobox", { name: /^Kỳ thi/ })).toHaveTextContent(/BCA/);
    expect(facts().getByText("3 phần · 81 câu · 180 phút chung")).toBeInTheDocument();
    expect(facts().getByText("100 điểm")).toBeInTheDocument();
    expect(facts().getByText("Có câu tự luận, chấm tay")).toBeInTheDocument();

    await user.clear(shared);
    await user.type(shared, "170");
    await user.click(screen.getByRole("button", { name: "Tiếp tục: Cấu trúc và ma trận" }));
    await waitFor(() => expect(backend.app(exam.id).durationMinutes).toBe(170));
    expect(backend.app(exam.id).parts).toHaveLength(3);
  });

  it("SP2E Toán 2026: chờ chuyên gia xác nhận năm ma trận; xác nhận rồi Lưu", async () => {
    const exam = await createExam({
      name: "SP2E thu",
      code: "SP2E-F-TOAN-902",
      kind: "SP2E",
      scope: "SUBJECT",
      subjectCode: "MATH",
      description: null,
    });
    const user = userEvent.setup();
    window.history.replaceState(null, "", `/exams/${exam.id}`);
    renderExamsUi(<ExamGeneralForm mode="edit" examId={exam.id} />);
    const confirm = await screen.findByRole("checkbox", { name: /Chuyên gia đã xác nhận chỉ tiêu/ });
    expect(confirm).not.toBeChecked();
    expect(facts().getByText("Năm cấu trúc 2026 · năm ma trận 2025")).toBeInTheDocument();
    expect(facts().getByText("Chờ chuyên gia xác nhận")).toBeInTheDocument();

    await user.click(confirm);
    await user.click(screen.getByRole("button", { name: "Tiếp tục: Cấu trúc và ma trận" }));
    await waitFor(() => expect(backend.app(exam.id).yearsConfirmed).toBe(true));
    expect(await facts().findByText("Chuyên gia đã xác nhận")).toBeInTheDocument();
  });
});

describe("red: D-56 ExamFactsCard Đường lựa chọn", () => {
  function mountDetail(detail: ReturnType<typeof examDetailWire>) {
    new FakeServer()
      .on("GET", EXAM_PATH, { status: 200, body: detail })
      .on("GET", `${EXAM_PATH}/structure`, { status: 200, body: { examId: detail.id, revision: detail.revision, parts: detail.parts, combinations: [] } })
      .on("GET", "/api/v1/admin/exam-kinds", { status: 200, body: examKindsWire("vi") })
      .on("GET", "/api/v1/admin/exam-templates", { status: 200, body: [] })
      .install();
    window.history.replaceState(null, "", `/exams/${detail.id}`);
    renderExamsUi(<ExamGeneralForm mode="edit" examId={detail.id} />);
  }

  it("HSA toàn bài hiện đủ Tự chọn: Khoa học hoặc Tiếng Anh ở Tình trạng", async () => {
    const part3 = {
      id: "part-3",
      order: 3,
      name: "Khoa học hoặc Tiếng Anh",
      durationMinutes: 60,
      questionCount: 50,
      participation: { mode: "CHOICE", choose: 1 },
      sections: [],
      options: [
        { id: "opt-sci", kind: "SUBJECT_CHOICE", code: "SCIENCE", name: "Khoa học", chooseSubjects: 3, countsByPick: [17, 17, 16], sections: [], blocks: [] },
        { id: "opt-en", kind: "SUBJECT", code: "ENGLISH", name: "Tiếng Anh", sections: [], blocks: [] },
      ],
    } as unknown as typeof FIXED_PART;
    mountDetail(examDetailWire({ id: EXAM_ID, kind: "HSA", scope: "FULL", hasEnglishOption: true, parts: [FIXED_PART, part3] }));

    await screen.findByRole("heading", { name: "Tình trạng" });
    expect(facts().getByText("Tự chọn: Khoa học hoặc Tiếng Anh")).toBeInTheDocument();
  });

  it("V-ACT toàn bài có Tiếng Anh bắt buộc (hasEnglishOption=true) không hiện Tiếng Anh ở Đường lựa chọn", async () => {
    const mandatoryEnglishPart = {
      ...FIXED_PART,
      sections: [
        { id: "sec-en", subjectCode: "ENGLISH", questionCount: 30, blocks: [] },
      ],
    } as unknown as typeof FIXED_PART;
    mountDetail(
      examDetailWire({
        id: EXAM_ID,
        code: "VACT-F-RED",
        name: "V-ACT Đỏ",
        kind: "VACT",
        scope: "FULL",
        timing: "SHARED",
        durationMinutes: 150,
        hasEnglishOption: true,
        parts: [mandatoryEnglishPart],
      }),
    );

    await screen.findByRole("heading", { name: "Tình trạng" });
    expect(facts().queryByText("Tiếng Anh")).not.toBeInTheDocument();
    expect(facts().getByText("Không có phần tự chọn")).toBeInTheDocument();
  });

  it("giao diện en: ExamFactsCard dùng cùng hàm dựng chữ với danh sách (nhiều phần tự chọn không trộn tiếng Việt)", async () => {
    const part2 = {
      id: "part-2",
      order: 2,
      name: "Phần 2",
      durationMinutes: 45,
      questionCount: 4,
      participation: { mode: "CHOICE", choose: 1 },
      sections: [],
      options: [
        { id: "o1", kind: "BRANCH", code: "CS", name: "Khoa học máy tính", sections: [], blocks: [] },
        { id: "o2", kind: "BRANCH", code: "ICT", name: "Tin học ứng dụng", sections: [], blocks: [] },
      ],
    } as unknown as typeof FIXED_PART;
    const part3 = {
      id: "part-3",
      order: 3,
      name: "Phần 3",
      durationMinutes: 60,
      questionCount: 50,
      participation: { mode: "CHOICE", choose: 1 },
      sections: [],
      options: [
        { id: "o3", kind: "SUBJECT_CHOICE", code: "SCIENCE", name: "Khoa học", chooseSubjects: 3, countsByPick: [17, 17, 16], sections: [], blocks: [] },
        { id: "o4", kind: "SUBJECT", code: "ANH", name: "Tiếng Anh", sections: [], blocks: [] },
      ],
    } as unknown as typeof FIXED_PART;
    const detail = examDetailWire({ id: EXAM_ID, kind: "HSA", scope: "FULL", hasEnglishOption: true, parts: [FIXED_PART, part2, part3] });
    new FakeServer()
      .on("GET", EXAM_PATH, { status: 200, body: detail })
      .on("GET", `${EXAM_PATH}/structure`, { status: 200, body: { examId: detail.id, revision: detail.revision, parts: detail.parts, combinations: [] } })
      .on("GET", "/api/v1/admin/exam-kinds", { status: 200, body: examKindsWire("en") })
      .on("GET", "/api/v1/admin/exam-templates", { status: 200, body: [] })
      .install();
    window.history.replaceState(null, "", `/exams/${detail.id}`);
    renderExamsUi(<ExamGeneralForm mode="edit" examId={detail.id} />, { locale: "en", messages: en });

    const panel = (await screen.findByRole("heading", { name: "Status" })).closest("div")!;
    expect(within(panel).getByText("Part 2: Computer science or Applied informatics")).toBeInTheDocument();
    expect(within(panel).getByText("Part 3: Science or English")).toBeInTheDocument();
  });
});

describe("red: r1 khớp chữ giữa cột danh sách và trang chi tiết (R1-1, R1-2)", () => {
  const LIST_PATH = "/api/v1/admin/exams";

  function readChoiceLines(container: HTMLElement): string[] {
    return Array.from(container.querySelectorAll("span"))
      .filter((el) => el.children.length === 0)
      .map((el) => (el.textContent ?? "").trim())
      .filter(Boolean);
  }

  async function renderListAndDetail(params: {
    locale: "vi" | "en";
    detail: ReturnType<typeof examDetailWire>;
    listChoiceParts: unknown[];
    structureCombinations: Array<{
      partId: string;
      code: string;
      examCode?: string;
      subjectCodes?: string[];
      missingSubjects?: string[];
      nameVi?: string | null;
      nameEn?: string | null;
    }>;
  }) {
    const { locale, detail, listChoiceParts, structureCombinations } = params;
    const renderOptions = locale === "en" ? { locale: "en", messages: en } : undefined;
    const listRow = {
      id: detail.id,
      code: detail.code,
      name: detail.name,
      kind: detail.kind,
      scope: detail.scope,
      partCode: detail.partCode,
      partCodes: detail.partCodes ?? [],
      subjectCode: detail.subjectCode,
      status: detail.status,
      revision: detail.revision,
      servingVersion: detail.servingVersion,
      hasUnpublishedChanges: detail.hasUnpublishedChanges,
      questionCount: detail.questionCount,
      durationMinutes: detail.durationMinutes,
      totalDurationMinutes: detail.durationMinutes ?? 195,
      hasEnglishOption: detail.hasEnglishOption,
      combinationCount: detail.combinationCount,
      choiceParts: listChoiceParts,
      timing: detail.timing,
      maxScore: detail.maxScore,
      referenceMax: detail.referenceMax,
      practiceScoring: detail.practiceScoring,
      hasEssay: detail.hasEssay,
      check: detail.check,
      attemptCount: detail.attemptCount,
      updatedAt: detail.updatedAt,
      updatedBy: detail.updatedBy,
      deletable: true,
    };

    new FakeServer()
      .on("GET", LIST_PATH, {
        status: 200,
        body: { items: [listRow], page: 0, size: 20, totalItems: 1, totalPages: 1 },
      })
      .install();
    window.history.replaceState(null, "", "/exams");
    const listView = renderExamsUi(<ExamListView />, renderOptions);
    const table = await screen.findByRole("table", { name: locale === "en" ? "Exam list" : "Danh sách bài thi" });
    const row = (await within(table).findByRole("link", { name: detail.name })).closest("tr")!;
    const listLines = readChoiceLines(row.querySelector<HTMLElement>("[data-col=choice]")!);
    listView.unmount();

    const detailServer = new FakeServer()
      .on("GET", EXAM_PATH, { status: 200, body: detail })
      .on("GET", `${EXAM_PATH}/structure`, {
        status: 200,
        body: {
          examId: detail.id,
          revision: detail.revision,
          parts: detail.parts,
          combinations: structureCombinations.map((item) => ({
            partId: item.partId,
            code: item.code,
            examCode: item.examCode ?? item.code,
            subjectCodes: item.subjectCodes ?? ["PHYSICS", "CHEMISTRY"],
            missingSubjects: item.missingSubjects ?? [],
            nameVi: item.nameVi ?? null,
            nameEn: item.nameEn ?? null,
          })),
        },
      })
      .on("GET", "/api/v1/admin/exam-kinds", { status: 200, body: examKindsWire(locale) })
      .on("GET", "/api/v1/admin/exam-templates", { status: 200, body: [] })
      .install();
    window.history.replaceState(null, "", `/exams/${detail.id}`);
    renderExamsUi(<ExamGeneralForm mode="edit" examId={detail.id} />, renderOptions);

    const panel = (await screen.findByRole("heading", { name: locale === "en" ? "Status" : "Tình trạng" })).closest("div")!;
    await waitFor(() => expect(detailServer.calls("GET", `${EXAM_PATH}/structure`)).toHaveLength(1));
    const pathsTerm = within(panel).getByText(locale === "en" ? "Learner paths" : "Đường lựa chọn");
    const pathsValue = pathsTerm.parentElement!.querySelector<HTMLElement>("dd")!;

    return {
      listLines,
      readDetailLines: () => readChoiceLines(pathsValue),
      structureCalls: () => detailServer.calls("GET", `${EXAM_PATH}/structure`).length,
    };
  }

  it.each(["vi", "en"] as const)(
    "R1-1 (%s): môn khác Tiếng Anh và tên tuỳ chỉnh trên mã chuẩn khớp nhau giữa danh sách và chi tiết",
    async (locale) => {
      const part2 = {
        id: "part-2",
        order: 2,
        name: "Phần 2",
        durationMinutes: 45,
        questionCount: 30,
        participation: { mode: "CHOICE", choose: 1 },
        sections: [],
        options: [
          { id: "o1", kind: "SUBJECT", code: "MATH", name: "Toán học", sections: [], blocks: [] },
          { id: "o2", kind: "SUBJECT", code: "ENGLISH", name: "Tiếng Anh", sections: [], blocks: [] },
        ],
      } as unknown as typeof FIXED_PART;
      const part3 = {
        id: "part-3",
        order: 3,
        name: "Phần 3",
        durationMinutes: 60,
        questionCount: 50,
        participation: { mode: "CHOICE", choose: 1 },
        sections: [],
        options: [
          { id: "o3", kind: "SUBJECT_CHOICE", code: "SCIENCE", name: "Khoa học tự nhiên nâng cao", chooseSubjects: 3, countsByPick: [17, 17, 16], sections: [], blocks: [] },
          { id: "o4", kind: "BRANCH", code: "CS", name: "Khoa học máy tính nâng cao", sections: [], blocks: [] },
        ],
      } as unknown as typeof FIXED_PART;
      const detail = examDetailWire({
        id: EXAM_ID,
        code: "HSA-R1-1",
        name: "Đề khớp môn & tên tuỳ chỉnh",
        kind: "HSA",
        scope: "FULL",
        hasEnglishOption: true,
        parts: [FIXED_PART, part2, part3],
      });
      const listChoiceParts = [
        {
          partId: "part-2",
          partOrder: 2,
          options: [
            { kind: "SUBJECT", code: "MATH", nameVi: "Toán", nameEn: "Mathematics" },
            { kind: "SUBJECT", code: "ENGLISH", nameVi: "Tiếng Anh", nameEn: "English" },
          ],
        },
        {
          partId: "part-3",
          partOrder: 3,
          options: [
            { kind: "SUBJECT_CHOICE", code: "SCIENCE", nameVi: "Khoa học tự nhiên nâng cao", chooseSubjects: 3 },
            { kind: "BRANCH", code: "CS", nameVi: "Khoa học máy tính nâng cao" },
          ],
        },
      ];

      const { listLines, readDetailLines } = await renderListAndDetail({
        locale,
        detail,
        listChoiceParts,
        structureCombinations: [],
      });

      const expected =
        locale === "en"
          ? ["Part 2: Mathematics or English", "Part 3: Khoa học tự nhiên nâng cao or Khoa học máy tính nâng cao"]
          : ["Phần 2: Toán hoặc Tiếng Anh", "Phần 3: Khoa học tự nhiên nâng cao hoặc Khoa học máy tính nâng cao"];
      expect(listLines).toEqual(expected);
      expect(readDetailLines()).toEqual(listLines);
    },
  );

  it.each(["vi", "en"] as const)(
    "R1-2 (%s): số tổ hợp theo từng nhánh ở chi tiết khớp danh sách và không gọi thêm /structure",
    async (locale) => {
      const part2 = {
        id: "part-sci",
        order: 2,
        name: "Phần 2",
        durationMinutes: 60,
        questionCount: 50,
        participation: { mode: "ALL", choose: null },
        codeSource: { source: "GLOBAL_LIST", branch: "SCIENCE" },
        sections: [],
        options: [],
      } as unknown as typeof FIXED_PART;
      const part3 = {
        id: "part-eng",
        order: 3,
        name: "Phần 3",
        durationMinutes: 60,
        questionCount: 50,
        participation: { mode: "ALL", choose: null },
        codeSource: { source: "GLOBAL_LIST", branch: "ENGLISH" },
        sections: [],
        options: [],
      } as unknown as typeof FIXED_PART;
      const detail = examDetailWire({
        id: EXAM_ID,
        code: "QDA-R1-2",
        name: "QDA tổ hợp theo nhánh",
        kind: "QDA",
        scope: "FULL",
        combinationCount: 5,
        parts: [FIXED_PART, part2, part3],
      });
      const listChoiceParts = [
        {
          partId: "part-sci",
          partOrder: 2,
          options: [{ kind: "COMBINATION", code: "SCIENCE", nameVi: "Khoa học", nameEn: "Science", combinationCount: 4 }],
        },
        {
          partId: "part-eng",
          partOrder: 3,
          options: [{ kind: "COMBINATION", code: "ENGLISH", nameVi: "Tiếng Anh", nameEn: "English", combinationCount: 1 }],
        },
      ];

      const { listLines, readDetailLines, structureCalls } = await renderListAndDetail({
        locale,
        detail,
        listChoiceParts,
        structureCombinations: [
          { partId: "part-sci", code: "QD01" },
          { partId: "part-sci", code: "QD02" },
          { partId: "part-sci", code: "QD03" },
          { partId: "part-sci", code: "QD04" },
          { partId: "part-eng", code: "QD05" },
        ],
      });

      const expected =
        locale === "en"
          ? ["Part 2: Science (4 combinations)", "Part 3: English (1 combination)"]
          : ["Phần 2: Khoa học (4 tổ hợp)", "Phần 3: Tiếng Anh (1 tổ hợp)"];
      expect(listLines).toEqual(expected);
      await waitFor(() => expect(readDetailLines()).toEqual(listLines));
      expect(structureCalls()).toBe(1);
    },
  );

  it.each(["vi", "en"] as const)(
    "R1-2 (%s): một nhánh có 0 tổ hợp bị bỏ qua giống danh sách",
    async (locale) => {
      const part2 = {
        id: "part-sci",
        order: 2,
        name: "Phần 2",
        durationMinutes: 60,
        questionCount: 50,
        participation: { mode: "ALL", choose: null },
        codeSource: { source: "GLOBAL_LIST", branch: "SCIENCE" },
        sections: [],
        options: [],
      } as unknown as typeof FIXED_PART;
      const part3 = {
        id: "part-eng",
        order: 3,
        name: "Phần 3",
        durationMinutes: 60,
        questionCount: 50,
        participation: { mode: "ALL", choose: null },
        codeSource: { source: "GLOBAL_LIST", branch: "ENGLISH" },
        sections: [],
        options: [],
      } as unknown as typeof FIXED_PART;
      const detail = examDetailWire({
        id: EXAM_ID,
        code: "QDA-R1-2-ZERO",
        name: "QDA một nhánh 0 tổ hợp",
        kind: "QDA",
        scope: "FULL",
        combinationCount: 4,
        parts: [FIXED_PART, part2, part3],
      });
      const listChoiceParts = [
        {
          partId: "part-sci",
          partOrder: 2,
          options: [{ kind: "COMBINATION", code: "SCIENCE", nameVi: "Khoa học", nameEn: "Science", combinationCount: 4 }],
        },
      ];

      const { listLines, readDetailLines, structureCalls } = await renderListAndDetail({
        locale,
        detail,
        listChoiceParts,
        structureCombinations: [
          { partId: "part-sci", code: "QD01" },
          { partId: "part-sci", code: "QD02" },
          { partId: "part-sci", code: "QD03" },
          { partId: "part-sci", code: "QD04" },
        ],
      });

      const expected = locale === "en" ? ["Elective: Science (4 combinations)"] : ["Tự chọn: Khoa học (4 tổ hợp)"];
      expect(listLines).toEqual(expected);
      await waitFor(() => expect(readDetailLines()).toEqual(listLines));
      expect(structureCalls()).toBe(1);
    },
  );

  it.each(["vi", "en"] as const)(
    "R1-2 (%s): nhánh duy nhất có 0 tổ hợp (dù combinationCount cũ > 0) hiện không có phần tự chọn giống danh sách",
    async (locale) => {
      const part2 = {
        id: "part-eng",
        order: 2,
        name: "Phần 2",
        durationMinutes: 60,
        questionCount: 50,
        participation: { mode: "ALL", choose: null },
        codeSource: { source: "GLOBAL_LIST", branch: "ENGLISH" },
        sections: [],
        options: [],
      } as unknown as typeof FIXED_PART;
      const detail = examDetailWire({
        id: EXAM_ID,
        code: "QDA-R1-2-EMPTY",
        name: "QDA nhánh duy nhất 0 tổ hợp",
        kind: "QDA",
        scope: "FULL",
        combinationCount: 4,
        parts: [FIXED_PART, part2],
      });

      const { listLines, readDetailLines, structureCalls } = await renderListAndDetail({
        locale,
        detail,
        listChoiceParts: [],
        structureCombinations: [],
      });

      const expected = locale === "en" ? ["—", "No elective part"] : ["—", "Không có phần tự chọn"];
      expect(listLines).toEqual(expected);
      await waitFor(() => expect(readDetailLines()).toEqual(listLines));
      expect(structureCalls()).toBe(1);
    },
  );
});
