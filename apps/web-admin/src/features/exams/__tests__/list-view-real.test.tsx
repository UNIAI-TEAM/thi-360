import { screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import en from "@/messages/en.json";
import { installContainerWidth } from "@/test/container-width";
import { getContentReferenceFixture as getContentReference } from "@/test/fixtures/content-reference";
import { ExamListView } from "../components/exam-list-view";
import { examDetailWire, FakeServer, type Recorded } from "./fake-exams-server";
import { renderExamsUi } from "./render-exams-ui";

vi.mock("next/navigation", () => ({
  useRouter: () => ({ push: vi.fn() }),
  usePathname: () => "/exams",
  useSearchParams: () => new URLSearchParams(window.location.search),
}));
// Danh mục là dữ liệu của lane Nội dung; ở nhánh thật chưa có client, dùng danh mục mẫu để dựng màn.
vi.mock(import("@/features/content/api"), async (importOriginal) => ({
  ...(await importOriginal()),
  getContentReference,
  defaultContentApiDeps: { getContentReference },
}));

const LIST_PATH = "/api/v1/admin/exams";
const HSA_ID = "00000000-0000-4000-8000-000000000001";
const QDA_ID = "00000000-0000-4000-8000-000000000002";

function row(id: string, code: string, name: string, questionCount: number, durationMinutes?: number) {
  return {
    id,
    code,
    name,
    kind: "HSA",
    scope: "FULL",
    status: "DRAFT",
    revision: 7,
    timing: "PER_PART",
    practiceScoring: "RAW",
    hasUnpublishedChanges: true,
    questionCount,
    ...(durationMinutes === undefined ? {} : { durationMinutes }),
    hasEnglishOption: false,
    combinationCount: 0,
    hasEssay: false,
    attemptCount: 0,
    check: { status: "UNCHECKED", issueCount: 0 },
    updatedAt: "2026-11-17T01:00:00Z",
    updatedBy: { id: "u1", name: "Cô Lan" },
    deletable: true,
  };
}

const ROWS = [row(HSA_ID, "HSA-F-001", "HSA FULL · Đề luyện số 1", 150, 195), row(QDA_ID, "QDA-F-002", "QDA FULL · Đề luyện số 2", 120, 150)];

function page(items: unknown[]) {
  return { status: 200, body: { items, page: 0, size: 20, totalItems: items.length, totalPages: items.length > 0 ? 1 : 0 } };
}

/** Máy chủ giả lọc theo `q` như máy chủ thật (mã hoặc tên chứa chuỗi tìm). */
function listServer() {
  return new FakeServer()
    .on("GET", LIST_PATH, (request: Recorded) => {
      const q = request.url.searchParams.get("q")?.toLowerCase();
      return page(q ? ROWS.filter((item) => `${item.code} ${item.name}`.toLowerCase().includes(q)) : ROWS);
    })
    .install();
}

beforeEach(() => {
  window.history.replaceState(null, "", "/exams");
});

afterEach(() => {
  vi.unstubAllGlobals();
  vi.restoreAllMocks();
});

describe("danh sách bài thi, nhánh thật", () => {
  it("hiện bài thi và cột cấu trúc; không có cột Đường lựa chọn; Tạo bài thi mở trang riêng", async () => {
    listServer();
    renderExamsUi(<ExamListView />);

    const table = await screen.findByRole("table", { name: "Danh sách bài thi" });
    expect(await within(table).findByRole("link", { name: "HSA FULL · Đề luyện số 1" })).toHaveAttribute(
      "href",
      `/exams/${HSA_ID}`,
    );
    expect(within(table).queryByRole("columnheader", { name: "Đường lựa chọn" })).not.toBeInTheDocument();
    // Máy chủ không cho biết cách tính thời gian: ghi thời lượng trung tính, không nói "chung".
    expect(within(table).getAllByText("150 câu · 195 phút").length).toBeGreaterThan(0);
    expect(within(table).queryByText(/chung/)).not.toBeInTheDocument();
    expect(screen.getByRole("link", { name: "Tạo bài thi" })).toHaveAttribute("href", "/exams/new");
    expect(screen.queryByRole("dialog")).not.toBeInTheDocument();
  });

  it("thiếu thời lượng thì ghi —; thiếu phần và môn thì cột Lựa chọn rơi về gạch ngang, không vỡ", async () => {
    new FakeServer().on("GET", LIST_PATH, page([row("a1", "X-1", "Bài chưa có thời lượng", 8), row("b2", "X-2", "Bài theo phần", 10, 50)])).install();
    renderExamsUi(<ExamListView />);

    const table = await screen.findByRole("table", { name: "Danh sách bài thi" });
    const rowOf = (name: string) => {
      const found = within(table).getByRole("link", { name }).closest("tr");
      if (!found) throw new Error(`không thấy dòng ${name}`);
      return within(found);
    };
    await within(table).findByRole("link", { name: "Bài theo phần" });

    expect(rowOf("Bài chưa có thời lượng").getByText("8 câu · —")).toBeInTheDocument();
    expect(rowOf("Bài theo phần").getByText("10 câu · 50 phút")).toBeInTheDocument();
    expect(rowOf("Bài theo phần").getByText("Không có phần tự chọn")).toBeInTheDocument();
  });

  it("tìm theo mã gửi q cho máy chủ và thu hẹp danh sách", async () => {
    const server = listServer();
    const user = userEvent.setup();
    renderExamsUi(<ExamListView />);
    await screen.findByRole("link", { name: "HSA FULL · Đề luyện số 1" });

    await user.type(screen.getByRole("searchbox", { name: "Tìm kiếm" }), "QDA-F-002");

    await waitFor(() => expect(screen.queryByRole("link", { name: "HSA FULL · Đề luyện số 1" })).not.toBeInTheDocument());
    expect(screen.getByRole("link", { name: "QDA FULL · Đề luyện số 2" })).toBeInTheDocument();
    expect(server.calls("GET", LIST_PATH).at(-1)!.url.searchParams.get("q")).toBe("QDA-F-002");
  }, 20_000);

  it("lọc theo bảy kỳ thi của danh mục và theo môn (gửi subject cho máy chủ)", async () => {
    const server = listServer();
    const user = userEvent.setup();
    renderExamsUi(<ExamListView />);
    await screen.findByRole("link", { name: "HSA FULL · Đề luyện số 1" });

    await user.click(screen.getByRole("combobox", { name: "Kỳ thi" }));
    const kindOptions = await screen.findAllByRole("option");
    expect(kindOptions.map((option) => option.textContent)).toEqual(["Tất cả", "HSA", "QDA", "BCA", "V-ACT", "SPT", "SP2E", "THPTQG"]);
    await user.keyboard("{Escape}");

    await user.click(screen.getByRole("combobox", { name: "Môn" }));
    await user.click(await screen.findByRole("option", { name: "Tin học" }));
    await waitFor(() => expect(server.calls("GET", LIST_PATH).at(-1)!.url.searchParams.get("subject")).toBe("INFORMATICS"));
  }, 20_000);

  it("UNI-3056: trạng thái là dải radio ở đầu thanh lọc và vẫn gửi status cho máy chủ", async () => {
    const server = listServer();
    const user = userEvent.setup();
    renderExamsUi(<ExamListView />);
    await screen.findByRole("link", { name: "HSA FULL · Đề luyện số 1" });

    const statusGroup = screen.getByRole("group", { name: "Trạng thái" });
    expect(within(statusGroup).getAllByRole("radio")).toHaveLength(4);
    expect(within(statusGroup).getByRole("radio", { name: "Tất cả" })).toBeChecked();
    expect(screen.queryByRole("combobox", { name: "Trạng thái" })).not.toBeInTheDocument();
    await user.click(within(statusGroup).getByRole("radio", { name: "Nháp" }));
    await waitFor(() => expect(server.calls("GET", LIST_PATH).at(-1)!.url.searchParams.get("status")).toBe("DRAFT"));
  }, 20_000);

  it("sao chép gửi POST /duplicate với tên bản sao", async () => {
    const server = listServer().on("POST", `${LIST_PATH}/:id/duplicate`, {
      status: 201,
      body: examDetailWire({ id: "00000000-0000-4000-8000-000000000009", code: "QDA-F-002-COPY" }),
    });
    const user = userEvent.setup();
    renderExamsUi(<ExamListView />);

    await user.click(await screen.findByRole("button", { name: "Sao chép bài thi QDA-F-002" }));

    await waitFor(() => expect(server.calls("POST", `${LIST_PATH}/${QDA_ID}/duplicate`)).toHaveLength(1));
    expect(server.calls("POST", `${LIST_PATH}/${QDA_ID}/duplicate`)[0]!.body).toEqual({ name: "QDA FULL · Đề luyện số 2 (bản sao)" });
  });

  it("danh sách rỗng và lỗi máy chủ có trạng thái riêng", async () => {
    new FakeServer().on("GET", LIST_PATH, page([])).install();
    const { unmount } = renderExamsUi(<ExamListView />);
    expect(await screen.findByRole("heading", { name: "Chưa có bài thi" })).toBeInTheDocument();
    unmount();

    new FakeServer().on("GET", LIST_PATH, { status: 500, body: { code: "INTERNAL" } }).install();
    renderExamsUi(<ExamListView />);
    expect(await screen.findByRole("heading", { name: "Không tải được danh sách bài thi" })).toBeInTheDocument();
  });

  it("mã bài thi dài xuống dòng theo dấu nối thay vì cắt giữa chữ và bảng dùng bố cục cột gọn cho màn ≥1440px", async () => {
    new FakeServer()
      .on(
        "GET",
        LIST_PATH,
        page([
          row("c1", "F2991-THPTQG-ON-TECHAGRICULTUR", "Đề ôn thi THPTQG môn Công nghệ nông nghiệp 2026", 40, 50),
          row("c2", "THPTQG_TECH_AGRICULTURE", "Đề có mã gạch dưới", 40, 50),
        ]),
      )
      .install();
    renderExamsUi(<ExamListView />);

    const table = await screen.findByRole("table", { name: "Danh sách bài thi" });
    const hyphenCode = await within(table).findByText("F2991-THPTQG-ON-TECHAGRICULTUR");
    expect(hyphenCode).toHaveClass("wrap-break-word");
    expect(hyphenCode).not.toHaveClass("wrap-anywhere");
    expect(hyphenCode.parentElement).toHaveClass("min-w-44", "max-w-[17.5rem]");

    const underscoreRow = within(table).getByRole("link", { name: "Đề có mã gạch dưới" }).closest("tr")!;
    const underscoreCode = underscoreRow.querySelector(".text-caption.wrap-break-word")!;
    expect(underscoreCode.textContent).toBe("THPTQG_TECH_AGRICULTURE");
    expect(underscoreCode.querySelectorAll("wbr")).toHaveLength(2);
    expect(underscoreCode.querySelectorAll("span")).toHaveLength(0);

    const container = table.closest(".\\@container")!;
    expect(container).toHaveClass(
      "[&_:is(th,td:not([colspan]))]:px-3",
      "[&_:is(th,td:not([colspan])):first-child]:ps-4",
      "[&_:is(th,td:not([colspan])):last-child]:pe-4",
      "@max-[94rem]:[&_:is(th,td):has([data-col=updated])]:hidden",
      "@max-[84rem]:[&_:is(th,td):has([data-col=format])]:hidden",
      "@max-[78rem]:[&_:is(th,td):has([data-col=choice])]:hidden",
      "@max-[70rem]:[&_:is(th,td):has([data-col=kind])]:hidden",
    );
  });
});

describe("red: UNI-3368 lỗi cột Môn / phần thi và tổng thời lượng", () => {
  it("HSA toàn bài hiện đủ Khoa học hoặc Tiếng Anh, tiêu đề Môn / phần thi, và tổng thời lượng PER_PART", async () => {
    const hsaFull = {
      ...row(HSA_ID, "HSA-F-RED", "HSA FULL · Đề đỏ", 150),
      hasEnglishOption: true,
      totalDurationMinutes: 195,
      choiceParts: [
        {
          partId: "p3",
          partOrder: 3,
          options: [
            { kind: "SUBJECT_CHOICE", code: "SCIENCE", nameVi: "Khoa học", nameEn: "Science", chooseSubjects: 3, combinationCount: null },
            { kind: "SUBJECT", code: "ANH", nameVi: "Tiếng Anh", nameEn: "English", chooseSubjects: null, combinationCount: null },
          ],
        },
      ],
    };
    new FakeServer().on("GET", LIST_PATH, page([hsaFull])).install();
    renderExamsUi(<ExamListView />);

    const table = await screen.findByRole("table", { name: "Danh sách bài thi" });
    expect(within(table).getByRole("columnheader", { name: "Môn / phần thi" })).toBeInTheDocument();
    const tr = (await within(table).findByRole("link", { name: "HSA FULL · Đề đỏ" })).closest("tr")!;
    expect(within(tr).getByText("Tự chọn: Khoa học hoặc Tiếng Anh")).toBeInTheDocument();
    expect(within(tr).getByText("150 câu · 195 phút")).toBeInTheDocument();
  });

  it("bài có Tiếng Anh bắt buộc (hasEnglishOption=true, choiceParts rỗng) không bị ghi là lựa chọn", async () => {
    const vactFull = {
      ...row(QDA_ID, "VACT-F-RED", "V-ACT FULL · Tiếng Anh bắt buộc", 120, 150),
      kind: "VACT",
      timing: "SHARED",
      hasEnglishOption: true,
      totalDurationMinutes: 150,
      choiceParts: [],
    };
    new FakeServer().on("GET", LIST_PATH, page([vactFull])).install();
    renderExamsUi(<ExamListView />);

    const table = await screen.findByRole("table", { name: "Danh sách bài thi" });
    const tr = (await within(table).findByRole("link", { name: "V-ACT FULL · Tiếng Anh bắt buộc" })).closest("tr")!;
    expect(within(tr).queryByText("Tiếng Anh")).not.toBeInTheDocument();
    expect(within(tr).getByText("Không có phần tự chọn")).toBeInTheDocument();
  });

  it("bài PER_PART hiện tổng thời lượng từ totalDurationMinutes ở cột Cấu trúc (không ghi —)", async () => {
    const perPartWithTotal = {
      ...row("a3", "HSA-F-DUR", "HSA FULL · Có tổng thời lượng phần", 150),
      timing: "PER_PART",
      totalDurationMinutes: 195,
      choiceParts: [],
    };
    new FakeServer().on("GET", LIST_PATH, page([perPartWithTotal])).install();
    renderExamsUi(<ExamListView />);

    const table = await screen.findByRole("table", { name: "Danh sách bài thi" });
    const tr = (await within(table).findByRole("link", { name: "HSA FULL · Có tổng thời lượng phần" })).closest("tr")!;
    expect(within(tr).getByText("150 câu · 195 phút")).toBeInTheDocument();
  });
});

describe("UNI-3368 nghiệm thu danh sách bài thi (vi/en, nhánh, tổ hợp, nhiều phần, tên dài)", () => {
  it("hiện đúng tổ hợp, nhánh, nhiều phần tự chọn, bài theo phần/theo môn, thiếu thời lượng và tên dài không vỡ", async () => {
    const rows = [
      {
        ...row("e-qda", "QDA-F-001", "QDA FULL · Tổ hợp", 150),
        kind: "QDA",
        totalDurationMinutes: 195,
        combinationCount: 5,
        choiceParts: [{ partId: "p3", partOrder: 3, options: [{ kind: "COMBINATION", combinationCount: 5 }] }],
      },
      {
        ...row("e-tin", "THPTQG-TIN-001", "THPTQG Tin học", 28, 50),
        kind: "THPTQG",
        scope: "SUBJECT",
        subjectCode: "INFORMATICS",
        timing: "SHARED",
        totalDurationMinutes: 50,
        choiceParts: [
          {
            partId: "p2",
            partOrder: 2,
            options: [
              { kind: "BRANCH", code: "CS", nameVi: "Khoa học máy tính", nameEn: "Computer science" },
              { kind: "BRANCH", code: "ICT", nameVi: "Tin học ứng dụng", nameEn: "Applied informatics" },
            ],
          },
        ],
      },
      {
        ...row("e-multi", "MULTI-F-001", "Bài nhiều phần tự chọn", 100),
        totalDurationMinutes: null,
        choiceParts: [
          {
            partId: "p2",
            partOrder: 2,
            options: [
              { kind: "BRANCH", code: "CS", nameVi: "Khoa học máy tính", nameEn: "Computer science" },
              { kind: "BRANCH", code: "ICT", nameVi: "Tin học ứng dụng", nameEn: "Applied informatics" },
            ],
          },
          {
            partId: "p3",
            partOrder: 3,
            options: [
              { kind: "SUBJECT_CHOICE", code: "SCIENCE", nameVi: "Khoa học tự nhiên và Công nghệ nâng cao định hướng chuyên sâu", nameEn: "Advanced Natural Sciences and Specialized Technology", chooseSubjects: 3 },
              { kind: "SUBJECT", code: "ANH", nameVi: "Tiếng Anh", nameEn: "English" },
            ],
          },
        ],
      },
      {
        ...row("e-part", "HSA-P-001", "HSA Phần Toán", 50),
        scope: "PART",
        partCode: "MATH",
        partCodes: ["MATH"],
        totalDurationMinutes: 75,
        choiceParts: [],
      },
    ];
    new FakeServer().on("GET", LIST_PATH, page(rows)).install();
    renderExamsUi(<ExamListView />);

    const table = await screen.findByRole("table", { name: "Danh sách bài thi" });
    const rowOf = (name: string) => within(within(table).getByRole("link", { name }).closest("tr")!);

    await within(table).findByRole("link", { name: "QDA FULL · Tổ hợp" });
    expect(rowOf("QDA FULL · Tổ hợp").getByText("Tự chọn: 5 tổ hợp")).toBeInTheDocument();
    expect(rowOf("QDA FULL · Tổ hợp").getByText("150 câu · 195 phút")).toBeInTheDocument();

    expect(rowOf("THPTQG Tin học").getByText("Tin học")).toBeInTheDocument();
    expect(rowOf("THPTQG Tin học").getByText("Tự chọn: Khoa học máy tính hoặc Tin học ứng dụng")).toBeInTheDocument();
    expect(rowOf("THPTQG Tin học").queryByText(/\bCS\b|\bICT\b/)).not.toBeInTheDocument();

    const multi = rowOf("Bài nhiều phần tự chọn");
    expect(multi.getByText("Phần 2: Khoa học máy tính hoặc Tin học ứng dụng")).toBeInTheDocument();
    expect(
      multi.getByText("Phần 3: Khoa học tự nhiên và Công nghệ nâng cao định hướng chuyên sâu hoặc Tiếng Anh"),
    ).toBeInTheDocument();
    expect(multi.getByText("100 câu · —")).toBeInTheDocument();
    const choiceCell = multi.getByText("Phần 2: Khoa học máy tính hoặc Tin học ứng dụng").closest("[data-col=choice]")!;
    expect(choiceCell).toHaveClass("max-w-[14rem]", "wrap-break-word");

    expect(rowOf("HSA Phần Toán").getByText("Toán")).toBeInTheDocument();
    expect(rowOf("HSA Phần Toán").getByText("50 câu · 75 phút")).toBeInTheDocument();
  });

  it("giao diện tiếng Anh dùng Subject / section và tên tiếng Anh không trộn tiếng Việt hay mã", async () => {
    const hsa = {
      ...row(HSA_ID, "HSA-F-EN", "HSA FULL EN", 150),
      hasEnglishOption: true,
      totalDurationMinutes: 195,
      choiceParts: [
        {
          partId: "p3",
          partOrder: 3,
          options: [
            { kind: "SUBJECT_CHOICE", code: "SCIENCE", nameVi: "Khoa học", nameEn: "Science", chooseSubjects: 3 },
            { kind: "SUBJECT", code: "ANH", nameVi: "Tiếng Anh", nameEn: "English" },
          ],
        },
      ],
    };
    new FakeServer().on("GET", LIST_PATH, page([hsa])).install();
    renderExamsUi(<ExamListView />, { locale: "en", messages: en });

    const table = await screen.findByRole("table", { name: "Exam list" });
    expect(within(table).getByRole("columnheader", { name: "Subject / section" })).toBeInTheDocument();
    const tr = (await within(table).findByRole("link", { name: "HSA FULL EN" })).closest("tr")!;
    expect(within(tr).getByText("Elective: Science or English")).toBeInTheDocument();
    expect(within(tr).getByText("150 questions · 195 min")).toBeInTheDocument();
    expect(within(tr).queryByText(/Khoa học|Tiếng Anh|\bSCIENCE\b|\bANH\b/)).not.toBeInTheDocument();
  });

  it("khung hẹp 360px dựng thẻ ListCard hiện nhãn Môn / phần thi, nội dung lựa chọn, tổng thời lượng và — khi không có phần tự chọn (R1-3)", async () => {
    installContainerWidth(360);
    const hsa = {
      ...row(HSA_ID, "HSA-F-CARD", "HSA thẻ 360", 150),
      hasEnglishOption: true,
      totalDurationMinutes: 195,
      choiceParts: [
        {
          partId: "p3",
          partOrder: 3,
          options: [
            { kind: "SUBJECT_CHOICE", code: "SCIENCE", nameVi: "Khoa học", nameEn: "Science", chooseSubjects: 3 },
            { kind: "SUBJECT", code: "ANH", nameVi: "Tiếng Anh", nameEn: "English" },
          ],
        },
      ],
    };
    const vact = {
      ...row(QDA_ID, "VACT-F-CARD", "V-ACT thẻ 360", 120, 150),
      kind: "VACT",
      timing: "SHARED",
      hasEnglishOption: true,
      choiceParts: [],
    };
    new FakeServer().on("GET", LIST_PATH, page([hsa, vact])).install();
    renderExamsUi(<ExamListView />);

    const hsaLink = await screen.findByRole("link", { name: "HSA thẻ 360" });
    expect(screen.queryByRole("table")).not.toBeInTheDocument();

    const hsaCard = hsaLink.closest("li")!;
    expect(within(hsaCard).getByText(/Môn \/ phần thi:/)).toBeInTheDocument();
    expect(within(hsaCard).getByText("Tự chọn: Khoa học hoặc Tiếng Anh")).toBeInTheDocument();
    expect(within(hsaCard).getByText("150 câu · 195 phút")).toBeInTheDocument();

    const vactCard = screen.getByRole("link", { name: "V-ACT thẻ 360" }).closest("li")!;
    expect(within(vactCard).getByText(/Môn \/ phần thi:/)).toBeInTheDocument();
    expect(within(vactCard).getByText("—")).toBeInTheDocument();
    expect(within(vactCard).getByText("Không có phần tự chọn")).toBeInTheDocument();
    expect(within(vactCard).getByText("120 câu · 150 phút chung")).toBeInTheDocument();
  });
});
