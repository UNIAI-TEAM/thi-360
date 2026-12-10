import { screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { beforeEach, describe, expect, it, vi } from "vitest";
import { getContentReferenceFixture as getContentReference } from "@/test/fixtures/content-reference";
import { ExamEditorLayout } from "../components/exam-editor-layout";
import { ExamListView } from "../components/exam-list-view";
import type { ExamDeleteBlockReason } from "../types";
import { FakeServer } from "./fake-exams-server";
import { renderExamsUi } from "./render-exams-ui";

vi.mock("next/navigation", () => ({
  useRouter: () => ({ push: vi.fn() }),
  usePathname: () => "/exams/00000000-0000-4000-8000-000000000099",
  useSearchParams: () => new URLSearchParams(window.location.search),
}));
vi.mock(import("@/features/content/api"), async (importOriginal) => ({
  ...(await importOriginal()),
  getContentReference,
  defaultContentApiDeps: { getContentReference },
}));

const LIST_PATH = "/api/v1/admin/exams";
const DRAFT_ID = "00000000-0000-4000-8000-000000000011";
const PUBLISHED_ID = "00000000-0000-4000-8000-000000000012";
const BLOCKED_ATTEMPT_ID = "00000000-0000-4000-8000-000000000013";
const BLOCKED_ORDER_ID = "00000000-0000-4000-8000-000000000014";
const BLOCKED_CLASS_ID = "00000000-0000-4000-8000-000000000015";
const BLOCKED_BUNDLE_ID = "00000000-0000-4000-8000-000000000016";

function makeRow(
  id: string,
  code: string,
  name: string,
  overrides: {
    status?: "DRAFT" | "PUBLISHED" | "DISCONTINUED";
    servingVersion?: number;
    deletable: boolean;
    deleteBlockReason?: ExamDeleteBlockReason;
  },
) {
  return {
    id,
    code,
    name,
    kind: "HSA",
    scope: "FULL",
    status: overrides.status ?? "DRAFT",
    ...(overrides.servingVersion !== undefined ? { servingVersion: overrides.servingVersion } : {}),
    revision: 3,
    timing: "PER_PART",
    practiceScoring: "RAW",
    hasUnpublishedChanges: true,
    questionCount: 50,
    durationMinutes: 60,
    hasEnglishOption: false,
    combinationCount: 0,
    hasEssay: false,
    attemptCount: 0,
    check: { status: "UNCHECKED", issueCount: 0 },
    updatedAt: "2026-12-09T01:00:00Z",
    updatedBy: { id: "u1", name: "Admin" },
    deletable: overrides.deletable,
    ...(overrides.deleteBlockReason ? { deleteBlockReason: overrides.deleteBlockReason } : {}),
  };
}

function page(items: unknown[]) {
  return { status: 200, body: { items, page: 0, size: 20, totalItems: items.length, totalPages: items.length > 0 ? 1 : 0 } };
}

beforeEach(() => {
  window.history.replaceState(null, "", "/exams");
});

describe("xóa bài thi từ danh sách (UNI-3122)", () => {
  it("xóa bài nháp đủ điều kiện: hiện cuối menu ⋯, hộp xác nhận nêu tên + mã + không hoàn tác, gọi DELETE và cập nhật danh sách", async () => {
    let rows = [
      makeRow(DRAFT_ID, "HSA-F-DEL-001", "Bài thi nháp cần xóa", { deletable: true }),
      makeRow(PUBLISHED_ID, "HSA-F-PUB-002", "Bài đã công bố", {
        status: "PUBLISHED",
        servingVersion: 1,
        deletable: false,
        deleteBlockReason: "EXAM_DELETE_PUBLISHED",
      }),
    ];
    const server = new FakeServer()
      .on("GET", LIST_PATH, () => page(rows))
      .on("DELETE", `${LIST_PATH}/${DRAFT_ID}`, () => {
        rows = rows.filter((item) => item.id !== DRAFT_ID);
        return { status: 204 };
      })
      .install();

    const user = userEvent.setup();
    renderExamsUi(<ExamListView />);

    await screen.findByRole("link", { name: "Bài thi nháp cần xóa" });

    await user.click(screen.getByRole("button", { name: "Thao tác khác với bài thi HSA-F-DEL-001" }));
    const menuItems = await screen.findAllByRole("menuitem");
    const lastItem = menuItems.at(-1)!;
    expect(lastItem).toHaveTextContent("Xóa bài thi");
    expect(lastItem).not.toHaveAttribute("aria-disabled", "true");

    await user.click(lastItem);

    const dialog = await screen.findByRole("dialog");
    expect(within(dialog).getByRole("heading", { name: "Xóa bài thi HSA-F-DEL-001?" })).toBeInTheDocument();
    expect(
      within(dialog).getByText(/Bài thi “Bài thi nháp cần xóa” \(HSA-F-DEL-001\).*không hoàn tác/i),
    ).toBeInTheDocument();

    await user.click(within(dialog).getByRole("button", { name: "Xóa bài thi" }));

    await waitFor(() => expect(server.calls("DELETE", `${LIST_PATH}/${DRAFT_ID}`)).toHaveLength(1));
    await waitFor(() => expect(screen.queryByRole("link", { name: "Bài thi nháp cần xóa" })).not.toBeInTheDocument());
    expect(screen.getByRole("link", { name: "Bài đã công bố" })).toBeInTheDocument();
  });

  it("bài không đủ điều kiện vẫn hiện mục Xóa bài thi nhưng tắt kèm lý do ngắn cho từng lý do chặn", async () => {
    const rows = [
      makeRow(PUBLISHED_ID, "EX-PUB", "Bài đã công bố", {
        status: "PUBLISHED",
        servingVersion: 2,
        deletable: false,
        deleteBlockReason: "EXAM_DELETE_PUBLISHED",
      }),
      makeRow(BLOCKED_ATTEMPT_ID, "EX-ATT", "Bài đã có lượt thi", {
        deletable: false,
        deleteBlockReason: "EXAM_DELETE_HAS_ATTEMPTS",
      }),
      makeRow(BLOCKED_ORDER_ID, "EX-ORD", "Bài có đơn hàng", {
        deletable: false,
        deleteBlockReason: "EXAM_DELETE_HAS_ORDERS",
      }),
      makeRow(BLOCKED_CLASS_ID, "EX-CLS", "Bài giao cho lớp", {
        deletable: false,
        deleteBlockReason: "EXAM_DELETE_ASSIGNED_TO_CLASS",
      }),
      makeRow(BLOCKED_BUNDLE_ID, "EX-BND", "Bài thuộc bộ đề", {
        deletable: false,
        deleteBlockReason: "EXAM_DELETE_IN_BUNDLE",
      }),
    ];
    new FakeServer().on("GET", LIST_PATH, () => page(rows)).install();

    const user = userEvent.setup();
    renderExamsUi(<ExamListView />);
    await screen.findByRole("link", { name: "Bài đã công bố" });

    const cases: Array<[string, string]> = [
      ["EX-PUB", "Bài đã công bố, chỉ ngừng bán được"],
      ["EX-ATT", "Đã có lượt thi của học viên"],
      ["EX-ORD", "Đã có đơn hàng liên quan"],
      ["EX-CLS", "Đã giao cho lớp học"],
      ["EX-BND", "Đang nằm trong bộ đề"],
    ];

    for (const [code, expectedReason] of cases) {
      await user.click(screen.getByRole("button", { name: `Thao tác khác với bài thi ${code}` }));
      const items = await screen.findAllByRole("menuitem");
      const deleteItem = items.at(-1)!;
      expect(deleteItem).toHaveTextContent("Xóa bài thi");
      expect(deleteItem).toHaveTextContent(expectedReason);
      expect(deleteItem).toHaveAttribute("aria-disabled", "true");
      await user.keyboard("{Escape}");
    }
  });

  it("lỗi 409 khi xóa hiện thông điệp thân thiện ngay trong hộp thoại xác nhận", async () => {
    const rows = [makeRow(DRAFT_ID, "HSA-F-RACE", "Bài vừa bị chặn", { deletable: true })];
    new FakeServer()
      .on("GET", LIST_PATH, () => page(rows))
      .on("DELETE", `${LIST_PATH}/${DRAFT_ID}`, { status: 409, body: { code: "EXAM_DELETE_HAS_ORDERS" } })
      .install();

    const user = userEvent.setup();
    renderExamsUi(<ExamListView />);
    await screen.findByRole("link", { name: "Bài vừa bị chặn" });

    await user.click(screen.getByRole("button", { name: "Thao tác khác với bài thi HSA-F-RACE" }));
    await user.click(await screen.findByRole("menuitem", { name: "Xóa bài thi" }));
    const dialog = await screen.findByRole("dialog");
    await user.click(within(dialog).getByRole("button", { name: "Xóa bài thi" }));

    expect(await within(dialog).findByText("Đã có đơn hàng liên quan")).toBeInTheDocument();
  });

  it("tài khoản chỉ có EXAM.VIEW không thấy mục Xóa bài thi trong menu ⋯", async () => {
    const rows = [makeRow(DRAFT_ID, "HSA-F-RO", "Bài chỉ xem", { deletable: true })];
    new FakeServer().on("GET", LIST_PATH, () => page(rows)).install();

    const user = userEvent.setup();
    renderExamsUi(<ExamListView />, { permissions: ["EXAM.VIEW"] });
    await screen.findByRole("link", { name: "Bài chỉ xem" });

    await user.click(screen.getByRole("button", { name: "Thao tác khác với bài thi HSA-F-RO" }));
    const items = await screen.findAllByRole("menuitem");
    expect(items.some((item) => item.textContent?.includes("Xóa bài thi"))).toBe(false);
  });

  it("mở đường dẫn bài thi đã xóa (404) hiện trạng thái Không tìm thấy bài thi", async () => {
    const deletedId = "00000000-0000-4000-8000-000000000099";
    new FakeServer()
      .on("GET", `${LIST_PATH}/${deletedId}`, { status: 404, body: { code: "NOT_FOUND", message: "Not found" } })
      .install();

    renderExamsUi(
      <ExamEditorLayout examId={deletedId}>
        <div>Nội dung bài thi</div>
      </ExamEditorLayout>,
    );

    expect(await screen.findByText("Không tìm thấy bài thi")).toBeInTheDocument();
    expect(screen.queryByText("Nội dung bài thi")).not.toBeInTheDocument();
  });
});
