import { screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { describe, expect, it, vi } from "vitest";
import { SessionProvider } from "@/features/session/session-provider";
import type { Session } from "@/features/session/types";
import en from "@/messages/en.json";
import viMessages from "@/messages/vi.json";
import { TEST_ADMIN_SESSION } from "@/test/fixtures";
import { renderWithProviders } from "@/test/render";
import {
  type BulkImportApiDeps,
  defaultBulkImportApiDeps,
  type ImportBatch,
} from "../api";
import { BulkImportHistoryView } from "../components/bulk-import-history-view";
import { BulkImportUploadView } from "../components/bulk-import-upload-view";

vi.mock("next/navigation", () => ({
  useRouter: () => ({ push: vi.fn() }),
}));

const BATCH_1_ID = "00000000-0000-4000-8000-00000000b101";
const BATCH_2_ID = "00000000-0000-4000-8000-00000000b102";

function makeBatch(overrides: Partial<ImportBatch> = {}): ImportBatch {
  return {
    id: BATCH_1_ID,
    status: "COMPLETED",
    originalFilename: "dot-thang-12.xlsx",
    mustChangePassword: false,
    totalRows: 50,
    validRows: 50,
    invalidRows: 0,
    createdRows: 50,
    failedRows: 0,
    hasErrors: false,
    canConfirm: false,
    hasGeneratedPasswords: true,
    sourceAvailable: false,
    resultAvailable: true,
    createdAt: "2026-12-14T02:30:00Z",
    updatedAt: "2026-12-14T02:31:00Z",
    version: 2,
    ...overrides,
  };
}

function renderHistory(
  deps: Partial<BulkImportApiDeps>,
  session: Session = TEST_ADMIN_SESSION,
  locale: "vi" | "en" = "vi",
) {
  return renderWithProviders(
    <SessionProvider loadSession={async () => session}>
      <BulkImportHistoryView deps={deps} />
    </SessionProvider>,
    {
      locale,
      messages: locale === "en" ? en : viMessages,
    },
  );
}

describe("BulkImportHistoryView (UNI-3326 #13)", () => {
  it("hiển thị tab Lịch sử các đợt trên màn tải tệp mới và liên kết tới /users/bulk-import/history", async () => {
    renderWithProviders(
      <SessionProvider loadSession={async () => TEST_ADMIN_SESSION}>
        <BulkImportUploadView deps={{ ...defaultBulkImportApiDeps }} />
      </SessionProvider>,
    );

    const historyTab = await screen.findByRole("link", { name: "Lịch sử các đợt" });
    expect(historyTab).toHaveAttribute("href", "/users/bulk-import/history");
  });

  it("chặn truy cập khi thiếu quyền USER.MODIFY", async () => {
    const listImportBatches = vi.fn();
    renderHistory(
      { listImportBatches },
      { ...TEST_ADMIN_SESSION, permissions: ["USER.VIEW"] },
    );

    expect(await screen.findByRole("heading", { name: /không có quyền/i })).toBeInTheDocument();
    expect(listImportBatches).not.toHaveBeenCalled();
  });

  it("hiển thị danh sách đợt cấp mới nhất trước, không lộ UUID, dẫn tới trang chi tiết [id] và lọc theo trạng thái", async () => {
    const listImportBatches = vi.fn<BulkImportApiDeps["listImportBatches"]>(async (query) => {
      if (query.status === "FAILED") {
        return {
          items: [
            makeBatch({
              id: BATCH_2_ID,
              status: "FAILED",
              originalFilename: "dot-loi.xlsx",
              createdRows: 0,
              failedRows: 5,
            }),
          ],
          page: 0,
          size: 20,
          totalItems: 1,
          totalPages: 1,
        };
      }
      return {
        items: [
          makeBatch(),
          makeBatch({
            id: BATCH_2_ID,
            status: "FAILED",
            originalFilename: "dot-loi.xlsx",
            createdRows: 0,
            failedRows: 5,
          }),
        ],
        page: 0,
        size: 20,
        totalItems: 2,
        totalPages: 1,
      };
    });

    renderHistory({ listImportBatches });

    const table = await screen.findByRole("table", { name: "Lịch sử các đợt cấp tài khoản hàng loạt" });
    const firstLink = await within(table).findByRole("link", { name: "dot-thang-12.xlsx" });
    expect(firstLink).toHaveAttribute("href", `/users/bulk-import/${BATCH_1_ID}`);
    expect(within(table).getByRole("link", { name: "dot-loi.xlsx" })).toHaveAttribute(
      "href",
      `/users/bulk-import/${BATCH_2_ID}`,
    );
    expect(table.textContent).not.toContain(BATCH_1_ID);
    expect(table.textContent).not.toContain(BATCH_2_ID);

    await userEvent.click(screen.getByRole("radio", { name: "Thất bại" }));
    await waitFor(() => {
      expect(listImportBatches).toHaveBeenCalledWith(
        expect.objectContaining({ status: "FAILED", page: 0, size: 20 }),
      );
    });
    expect(within(table).queryByRole("link", { name: "dot-thang-12.xlsx" })).not.toBeInTheDocument();
    expect(within(table).getByRole("link", { name: "dot-loi.xlsx" })).toBeInTheDocument();
  });

  it("hiển thị trạng thái rỗng và trạng thái lỗi kèm nút Thử lại", async () => {
    let shouldFail = true;
    const listImportBatches = vi.fn<BulkImportApiDeps["listImportBatches"]>(async () => {
      if (shouldFail) {
        shouldFail = false;
        throw new Error("boom");
      }
      return { items: [], page: 0, size: 20, totalItems: 0, totalPages: 0 };
    });

    renderHistory({ listImportBatches });
    expect(await screen.findByText("Không tải được lịch sử")).toBeInTheDocument();
    await userEvent.click(screen.getByRole("button", { name: "Thử lại" }));
    expect(await screen.findByText("Chưa có đợt cấp tài khoản nào")).toBeInTheDocument();
  });
});
