import { screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { installContainerWidth, PHONE_CONTENT_WIDTH } from "@/test/container-width";
import { fail, fakeApi, ok } from "@/test/fake-api";
import { renderWithProviders } from "@/test/render";
import { QuestionBankView } from "../components/question-bank-view";
import { readRememberedListHref } from "@/lib/list-return";
import { apiCounts, apiPage, withQuestionsServer } from "./api-fixtures";

const fakeQuestions = withQuestionsServer();

const routerMock = vi.hoisted(() => ({ push: vi.fn(), replace: vi.fn() }));
vi.mock("next/navigation", () => ({
  useRouter: () => routerMock,
  usePathname: () => "/questions",
  useSearchParams: () => new URLSearchParams(window.location.search),
}));

/** Dai "N cau hoi khop bo loc" (LiveStatus cung doc cau nay nen co the co hai phan tu). */
async function expectCount(text: string) {
  await waitFor(() =>
    expect(screen.getAllByText(/câu hỏi khớp bộ lọc/).some((element) => element.textContent === text)).toBe(true),
  );
}

/** So cau mau tinh tu kho (cac nhanh khac co the them cau mau vao kho). */
function countWhere(predicate: (question: ReturnType<typeof fakeQuestions.all>[number]) => boolean = () => true): number {
  return fakeQuestions.all().filter(predicate).length;
}

function setUrl(search: string) {
  window.history.replaceState(null, "", `/questions${search}`);
}

beforeEach(() => setUrl(""));

afterEach(() => {
  routerMock.push.mockReset();
  vi.unstubAllGlobals();
  vi.restoreAllMocks();
  setUrl("");
});

describe("QuestionBankView", () => {
  it("hien danh sach, so cau theo trang thai va lien ket tao/nhap", async () => {
    renderWithProviders(<QuestionBankView />);

    expect(await screen.findByRole("heading", { level: 1, name: "Ngân hàng câu hỏi" })).toBeInTheDocument();
    expect(screen.getByRole("link", { name: "Tạo câu hỏi" })).toHaveAttribute("href", "/questions/new");
    expect(screen.getByRole("link", { name: "Nhập từ tệp" })).toHaveAttribute("href", "/questions/import");

    const table = await screen.findByRole("table", { name: "Danh sách câu hỏi khớp bộ lọc" });
    await waitFor(() => expect(within(table).getAllByRole("row")).toHaveLength(21));
    const total = countWhere();
    await expectCount(`${total} câu hỏi khớp bộ lọc`);

    const statusGroup = screen.getByRole("group", { name: "Trạng thái" });
    await waitFor(() =>
      expect(within(statusGroup).getByRole("radio", { name: new RegExp(`Tất cả\\s*${total}`) })).toBeChecked(),
    );
  });

  it("loc theo trang thai ghi len URL va giu tham so khac", async () => {
    setUrl("?extra=1");
    renderWithProviders(<QuestionBankView />);
    await screen.findByRole("table", { name: "Danh sách câu hỏi khớp bộ lọc" });

    await userEvent.click(screen.getByRole("radio", { name: /^Nháp/ }));
    await waitFor(() => expect(window.location.search).toContain("status=DRAFT"));
    expect(window.location.search).toContain("extra=1");
    await expectCount(`${countWhere((question) => question.status === "DRAFT")} câu hỏi khớp bộ lọc`);
    // Chip "Dang loc" bo duoc dieu kien.
    await userEvent.click(screen.getByRole("button", { name: "Bỏ lọc Trạng thái: Nháp" }));
    await waitFor(() => expect(window.location.search).not.toContain("status="));
  });

  it("doc bo loc tu URL khi mo trang", async () => {
    setUrl("?subject=PHYSICS&status=READY");
    renderWithProviders(<QuestionBankView />);
    const physicsReady = countWhere((question) => question.subjectCode === "PHYSICS" && question.status === "READY");
    await expectCount(`${physicsReady} câu hỏi khớp bộ lọc`);
    expect(screen.getByRole("radio", { name: /^Sẵn sàng/ })).toBeChecked();
  });

  it("trang thai rong khi may chu khong co cau nao", async () => {
    fakeApi.get("/api/v1/admin/questions", ok(apiPage([])));
    fakeApi.get("/api/v1/admin/questions/status-counts", ok(apiCounts(0, 0, 0)));
    renderWithProviders(<QuestionBankView />);
    expect(await screen.findByText("Ngân hàng chưa có câu hỏi")).toBeInTheDocument();
  });

  it("trang thai loi khi may chu tra 500, co nut Thu lai", async () => {
    fakeApi.get("/api/v1/admin/questions", fail(500, { code: "INTERNAL" }));
    renderWithProviders(<QuestionBankView />);
    expect(await screen.findByText("Không tải được ngân hàng câu hỏi")).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Thử lại" })).toBeInTheDocument();
  });

  it("menu dong: chuyen cau du dieu kien sang San sang", async () => {
    setUrl("?status=DRAFT&subject=MATH&grade=GRADE_11");
    renderWithProviders(<QuestionBankView />);
    await screen.findByRole("table", { name: "Danh sách câu hỏi khớp bộ lọc" });
    await userEvent.click(await screen.findByRole("button", { name: "Thao tác khác với câu hỏi CH-000002" }));
    await userEvent.click(await screen.findByRole("menuitem", { name: "Chuyển sang Sẵn sàng" }));

    const dialog = await screen.findByRole("dialog", { name: "Chuyển câu hỏi sang Sẵn sàng" });
    await userEvent.click(await within(dialog).findByRole("button", { name: "Chuyển sang Sẵn sàng" }));
    await waitFor(() => expect(screen.queryByRole("dialog")).not.toBeInTheDocument());
    expect(fakeQuestions.require("q-0002").status).toBe("READY");
  });

  it("chon nhieu dong va ngung su dung hang loat", async () => {
    setUrl("?status=READY&subject=MATH&grade=GRADE_11");
    renderWithProviders(<QuestionBankView />);
    await screen.findByRole("table", { name: "Danh sách câu hỏi khớp bộ lọc" });
    await userEvent.click(await screen.findByRole("checkbox", { name: "Chọn câu hỏi CH-000001" }));
    await userEvent.click(screen.getByRole("checkbox", { name: "Chọn câu hỏi CH-000003" }));

    const bar = screen.getByRole("group", { name: "Thao tác hàng loạt" });
    expect(bar).toHaveTextContent("Đã chọn 2 câu");
    await userEvent.click(within(bar).getByRole("button", { name: "Ngừng sử dụng" }));

    const dialog = await screen.findByRole("dialog", { name: "Ngừng sử dụng 2 câu?" });
    expect(dialog).toHaveTextContent("CH-000001, CH-000003");
    await userEvent.click(within(dialog).getByRole("button", { name: "Ngừng sử dụng" }));
    await waitFor(() => expect(fakeQuestions.require("q-0001").status).toBe("RETIRED"));
    expect(fakeQuestions.require("q-0003").status).toBe("RETIRED");
  });

  it("khung hep hien danh sach the", async () => {
    installContainerWidth(PHONE_CONTENT_WIDTH);
    setUrl("?q=CH-000001");
    renderWithProviders(<QuestionBankView />);
    const link = await screen.findByRole("link", { name: "Tính giới hạn lim (2n + 1)/(n + 3)." });
    expect(link).toHaveAttribute("href", "/questions/q-0001");
    expect(screen.queryByRole("table")).not.toBeInTheDocument();
  });

  it("bang khong con cot Diem: diem dat o buoc Thiet lap diem cua bai thi (UNI-3061)", async () => {
    setUrl("?q=CH-000001");
    renderWithProviders(<QuestionBankView />);
    const table = await screen.findByRole("table", { name: "Danh sách câu hỏi khớp bộ lọc" });
    const row = (await within(table).findByRole("link", { name: "Tính giới hạn lim (2n + 1)/(n + 3)." })).closest("tr")!;
    expect(within(table).queryByRole("columnheader", { name: /Điểm/ })).not.toBeInTheDocument();
    expect(row).toHaveTextContent("CH-000001");
    expect(row).not.toHaveTextContent(/điểm/i);
  });

  it("lọc trạng thái cập nhật URL và ghi nhớ URL ngân hàng câu hỏi", async () => {
    setUrl("");
    renderWithProviders(<QuestionBankView />);
    await screen.findByRole("table", { name: "Danh sách câu hỏi khớp bộ lọc" });

    await userEvent.click(screen.getByRole("radio", { name: /Nháp/ }));
    expect(window.location.search).toBe("?status=DRAFT");
    expect(readRememberedListHref("/questions")).toBe("/questions?status=DRAFT");
  });
});
