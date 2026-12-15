import { setTimeout as sleep } from "node:timers/promises";
import { RealtimeProvider } from "@thi360/web-kit/realtime";
import { act, fireEvent, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { Profiler, type ProfilerOnRenderCallback } from "react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { SessionProvider } from "@/features/session/session-provider";
import type { Session } from "@/features/session/types";
import { createControllableRealtimeHub } from "@/lib/api/realtime-test-helpers";
import en from "@/messages/en.json";
import viMessages from "@/messages/vi.json";
import { TEST_ADMIN_SESSION } from "@/test/fixtures";
import { renderWithProviders } from "@/test/render";
import {
  type BulkImportApiDeps,
  BulkImportApiError,
  defaultBulkImportApiDeps,
  type ImportBatch,
  type ImportRow,
} from "../api";
import { BulkImportBatchView } from "../components/bulk-import-batch-view";
import { BulkImportUploadView } from "../components/bulk-import-upload-view";

const routerMock = vi.hoisted(() => ({ push: vi.fn() }));
vi.mock("next/navigation", () => ({
  useRouter: () => routerMock,
}));

const BATCH_ID = "00000000-0000-4000-8000-00000000b001";

function makeBatch(overrides: Partial<ImportBatch> = {}): ImportBatch {
  return {
    id: BATCH_ID,
    status: "VALIDATED",
    originalFilename: "students.xlsx",
    mustChangePassword: false,
    totalRows: 3,
    validRows: 3,
    invalidRows: 0,
    createdRows: 0,
    failedRows: 0,
    hasErrors: false,
    canConfirm: true,
    hasGeneratedPasswords: true,
    sourceAvailable: true,
    resultAvailable: false,
    createdAt: "2026-11-14T08:00:00Z",
    updatedAt: "2026-11-14T08:00:00Z",
    version: 0,
    ...overrides,
  };
}

function makeDeps(overrides: Partial<BulkImportApiDeps> = {}): BulkImportApiDeps {
  return {
    ...defaultBulkImportApiDeps,
    downloadImportTemplate: vi.fn<BulkImportApiDeps["downloadImportTemplate"]>(async () => ({
      blob: new Blob(["xlsx"]),
      filename: "mau-cap-tai-khoan-hang-loat.xlsx",
    })),
    uploadImportBatch: vi.fn<BulkImportApiDeps["uploadImportBatch"]>(async () => makeBatch()),
    getImportBatch: vi.fn<BulkImportApiDeps["getImportBatch"]>(async () => makeBatch()),
    listImportBatchRows: vi.fn<BulkImportApiDeps["listImportBatchRows"]>(async () => ({
      items: [],
      page: 0,
      size: 20,
      totalItems: 0,
      totalPages: 0,
    })),
    downloadImportErrors: vi.fn<BulkImportApiDeps["downloadImportErrors"]>(async () => ({
      blob: new Blob(["err"]),
      filename: `import-errors-${BATCH_ID}.xlsx`,
    })),
    confirmImportBatch: vi.fn<BulkImportApiDeps["confirmImportBatch"]>(async () =>
      makeBatch({ status: "CONFIRMED", canConfirm: false, confirmedAt: "2026-11-14T08:01:00Z" }),
    ),
    downloadImportResult: vi.fn<BulkImportApiDeps["downloadImportResult"]>(async () => ({
      blob: new Blob(["res"]),
      filename: `import-result-${BATCH_ID}.xlsx`,
    })),
    deleteImportResult: vi.fn<BulkImportApiDeps["deleteImportResult"]>(async () => undefined),
    saveBlobToDisk: vi.fn<BulkImportApiDeps["saveBlobToDisk"]>(),
    ...overrides,
  };
}

function renderUpload(
  deps: Partial<BulkImportApiDeps>,
  session: Session = TEST_ADMIN_SESSION,
  locale: "vi" | "en" = "vi",
) {
  return renderWithProviders(
    <SessionProvider loadSession={async () => session}>
      <BulkImportUploadView deps={deps} />
    </SessionProvider>,
    {
      locale,
      messages: locale === "en" ? en : viMessages,
    },
  );
}

function renderBatch(
  deps: Partial<BulkImportApiDeps>,
  session: Session = TEST_ADMIN_SESSION,
  locale: "vi" | "en" = "vi",
) {
  return renderWithProviders(
    <SessionProvider loadSession={async () => session}>
      <BulkImportBatchView batchId={BATCH_ID} deps={deps} />
    </SessionProvider>,
    {
      locale,
      messages: locale === "en" ? en : viMessages,
    },
  );
}

afterEach(() => {
  routerMock.push.mockReset();
  vi.restoreAllMocks();
});

describe("BulkImportUploadView (Step 1)", () => {
  it("chặn bước 1 khi thiếu quyền USER.MODIFY", async () => {
    const deps = makeDeps();
    renderUpload(deps, { ...TEST_ADMIN_SESSION, permissions: ["USER.VIEW"] });
    expect(await screen.findByText("Bạn không có quyền vào trang này")).toBeInTheDocument();
  });

  it("chặn trang đợt khi thiếu quyền USER.MODIFY và không gọi API", async () => {
    const deps = makeDeps();
    renderBatch(deps, { ...TEST_ADMIN_SESSION, permissions: ["USER.VIEW"] });
    expect(await screen.findByText("Bạn không có quyền vào trang này")).toBeInTheDocument();
    expect(deps.getImportBatch).not.toHaveBeenCalled();
  });

  it("tải file mẫu, kiểm tra lỗi tệp theo mã, chọn checkbox bắt đổi mật khẩu và upload", async () => {
    const uploadMock = vi
      .fn<BulkImportApiDeps["uploadImportBatch"]>()
      .mockRejectedValueOnce(
        new BulkImportApiError(
          403,
          "Backend raw Vietnamese message should never appear",
          "IMPORT_CLASS_PERMISSION_REQUIRED",
        ),
      )
      .mockResolvedValueOnce(makeBatch());

    const deps = makeDeps({ uploadImportBatch: uploadMock });
    renderUpload(deps);

    await userEvent.click(await screen.findByRole("button", { name: "Tải file mẫu" }));
    await waitFor(() => {
      expect(deps.downloadImportTemplate).toHaveBeenCalledTimes(1);
      expect(deps.saveBlobToDisk).toHaveBeenCalledWith(
        expect.any(Blob),
        "mau-cap-tai-khoan-hang-loat.xlsx",
      );
    });

    const fileInput = screen.getByLabelText("Chọn tệp") as HTMLInputElement;

    // Tệp > 5 MB -> IMPORT_FILE_TOO_LARGE
    const hugeFile = new File(["x"], "huge.xlsx", {
      type: "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
    });
    Object.defineProperty(hugeFile, "size", { value: 6 * 1024 * 1024 });
    fireEvent.change(fileInput, { target: { files: [hugeFile] } });
    expect(await screen.findByRole("alert")).toHaveTextContent(
      viMessages.bulkImport.errorCodes.IMPORT_FILE_TOO_LARGE,
    );

    // Tệp hợp lệ + bật "Bắt đổi mật khẩu ở lần đăng nhập đầu"
    const validFile = new File(["hello"], "students.xlsx", {
      type: "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
    });
    fireEvent.change(fileInput, { target: { files: [validFile] } });
    expect(screen.getByText("students.xlsx")).toBeInTheDocument();

    await userEvent.click(screen.getByLabelText("Bắt đổi mật khẩu ở lần đăng nhập đầu"));
    await userEvent.click(screen.getByRole("button", { name: "Tải lên và kiểm tra" }));

    await waitFor(() => {
      expect(uploadMock).toHaveBeenCalledWith(validFile, true);
    });
    expect(await screen.findByRole("alert")).toHaveTextContent(
      viMessages.bulkImport.errorCodes.IMPORT_CLASS_PERMISSION_REQUIRED,
    );
    expect(screen.queryByText(/Backend raw Vietnamese/)).not.toBeInTheDocument();

    // Upload lại thành công -> chuyển hướng tới /users/bulk-import/[id]
    await userEvent.click(screen.getByRole("button", { name: "Tải lên và kiểm tra" }));
    await waitFor(() => {
      expect(routerMock.push).toHaveBeenCalledWith(`/users/bulk-import/${BATCH_ID}`);
    });
  });

  it("phiên tải /me lỗi: không hiện form tải lên, báo lỗi phiên và thử lại được", async () => {
    let attempts = 0;
    const deps = makeDeps();
    renderWithProviders(
      <SessionProvider
        loadSession={async () => {
          attempts += 1;
          if (attempts === 1) throw new Error("network down");
          return TEST_ADMIN_SESSION;
        }}
      >
        <BulkImportUploadView deps={deps} />
      </SessionProvider>,
      { locale: "vi", messages: viMessages },
    );

    expect(await screen.findByText("Không tải được trang")).toBeInTheDocument();
    expect(screen.queryByLabelText("Chọn tệp")).not.toBeInTheDocument();
    expect(deps.uploadImportBatch).not.toHaveBeenCalled();

    await userEvent.click(screen.getByRole("button", { name: "Thử lại" }));
    expect(await screen.findByLabelText("Chọn tệp")).toBeInTheDocument();
  });

  it("hiển thị dung lượng tệp theo định dạng số của locale", async () => {
    renderUpload(makeDeps());

    const fileInput = await screen.findByLabelText("Chọn tệp");
    const bigFile = new File(["x"], "students.xlsx", {
      type: "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
    });
    Object.defineProperty(bigFile, "size", { value: 2 * 1024 * 1024 });
    fireEvent.change(fileInput, { target: { files: [bigFile] } });

    expect(await screen.findByText("2.048 KB")).toBeInTheDocument();
  });

  it("chỉ có một điều khiển chọn tệp: ô nhập thật, cả vùng thả là nhãn và mang vòng focus (U-03)", async () => {
    renderUpload(makeDeps());

    const fileInput = await screen.findByLabelText("Chọn tệp");
    expect(fileInput).toHaveAttribute("type", "file");
    // Không còn nút "Chọn tệp" đứng riêng lặp lại cùng việc.
    expect(screen.queryByRole("button", { name: "Chọn tệp" })).not.toBeInTheDocument();

    // Vùng thả là nhãn đứng ngay sau ô nhập, vẽ vòng focus khi ô nhập nhận focus bàn phím.
    const zone = fileInput.nextElementSibling as HTMLElement;
    expect(zone.tagName).toBe("LABEL");
    expect(zone).toHaveAttribute("for", fileInput.id);
    expect(fileInput).toHaveClass("peer");
    expect(zone).toHaveClass("peer-focus-visible:outline-3");
    expect(fileInput).toHaveAccessibleDescription("Chỉ nhận tệp .xlsx, tối đa 2.000 dòng, không quá 5 MB");

    // Thứ tự Tab: tab cuối → ô chọn tệp → ô đánh dấu; không có hai điểm dừng cùng tên.
    screen.getByRole("link", { name: "Lịch sử các đợt" }).focus();
    await userEvent.tab();
    expect(fileInput).toHaveFocus();
    await userEvent.tab();
    expect(screen.getByRole("checkbox", { name: "Bắt đổi mật khẩu ở lần đăng nhập đầu" })).toHaveFocus();

    // Bấm vào dòng chữ trong vùng thả cũng kích hoạt ô chọn tệp.
    const onInputClick = vi.fn();
    fileInput.addEventListener("click", onInputClick);
    await userEvent.click(screen.getByText("Kéo tệp vào đây hoặc bấm để chọn"));
    expect(onInputClick).toHaveBeenCalled();
  });
});


describe("BulkImportBatchView (Steps 2, 3, 4)", () => {
  it("bước 2: hiển thị lỗi theo rowNo/column/code (dịch theo locale en/vi), lọc dòng lỗi, phân trang và tải file lỗi", async () => {
    const invalidRow: ImportRow = {
      id: "row-2",
      rowNo: 3,
      username: "bad user",
      fullName: "",
      classCode: "LOP-X",
      passwordGenerated: false,
      status: "INVALID",
      errors: [
        {
          rowNo: 3,
          column: "Tên đăng nhập",
          columnKey: "USERNAME",
          code: "USERNAME_INVALID",
          message: "Backend raw error message",
        },
        {
          rowNo: 3,
          column: "Họ và tên",
          columnKey: "FULL_NAME",
          code: "REQUIRED",
          message: "Backend raw required",
        },
        {
          rowNo: 3,
          column: "Mã lớp",
          columnKey: "CLASS_CODE",
          code: "CLASS_INACTIVE",
          message: "Backend raw class inactive",
        },
      ],
    };

    const listRowsMock = vi.fn<BulkImportApiDeps["listImportBatchRows"]>(async () => ({
      items: [invalidRow],
      page: 0,
      size: 20,
      totalItems: 25,
      totalPages: 2,
    }));

    const downloadErrorsMock = vi
      .fn<BulkImportApiDeps["downloadImportErrors"]>()
      .mockResolvedValueOnce({
        blob: new Blob(["err"]),
        filename: `import-errors-${BATCH_ID}.xlsx`,
      })
      .mockRejectedValueOnce(new BulkImportApiError(409, "raw", "IMPORT_SOURCE_GONE"));

    const deps = makeDeps({
      getImportBatch: vi.fn(async () =>
        makeBatch({ totalRows: 25, validRows: 24, invalidRows: 1, hasErrors: true, canConfirm: false }),
      ),
      listImportBatchRows: listRowsMock,
      downloadImportErrors: downloadErrorsMock,
    });

    // Render với locale = "en" để xác minh không lọt chữ tiếng Việt từ backend
    renderBatch(deps, TEST_ADMIN_SESSION, "en");

    expect(await screen.findByText("bad user")).toBeInTheDocument();
    expect(screen.getByText(/Username: Invalid username/)).toBeInTheDocument();
    expect(screen.getByText(/Full name: Full name is required/)).toBeInTheDocument();
    expect(screen.getByText(/Class code: Class is inactive/)).toBeInTheDocument();
    expect(screen.queryByText(/Backend raw/)).not.toBeInTheDocument();
    expect(screen.queryByText(/Tên đăng nhập/)).not.toBeInTheDocument();

    const confirmBtn = screen.getByRole("button", { name: "Confirm creating 24 accounts" });
    expect(confirmBtn).toBeDisabled();

    // Lọc chỉ hiện dòng lỗi
    await userEvent.click(screen.getByLabelText("Show error rows only"));
    await waitFor(() => {
      expect(listRowsMock).toHaveBeenLastCalledWith(
        BATCH_ID,
        expect.objectContaining({ status: "INVALID", page: 0, size: 20 }),
      );
    });

    // Phân trang sang trang 2
    await userEvent.click(screen.getByRole("button", { name: "Next" }));
    await waitFor(() => {
      expect(listRowsMock).toHaveBeenLastCalledWith(
        BATCH_ID,
        expect.objectContaining({ page: 1, size: 20 }),
      );
    });

    // Tải file lỗi, rồi kiểm tra IMPORT_SOURCE_GONE
    const dlErrBtn = screen.getByRole("button", { name: "Download error file (1 rows)" });
    await userEvent.click(dlErrBtn);
    await waitFor(() => {
      expect(deps.saveBlobToDisk).toHaveBeenCalledWith(
        expect.any(Blob),
        `import-errors-${BATCH_ID}.xlsx`,
      );
    });

    await userEvent.click(dlErrBtn);
    expect(await screen.findByRole("alert")).toHaveTextContent(
      en.bulkImport.errorCodes.IMPORT_SOURCE_GONE,
    );
  });

  it("bước 2: tên cột lấy từ columnKey theo locale; dòng lưu trước khi có khóa hiển thị nguyên văn cột đã lưu", async () => {
    const row: ImportRow = {
      id: "row-legacy",
      rowNo: 4,
      username: "legacy01",
      fullName: "",
      classCode: "",
      passwordGenerated: false,
      status: "INVALID",
      errors: [
        {
          rowNo: 4,
          column: "Stored header",
          columnKey: "FULL_NAME",
          code: "REQUIRED",
          message: "Backend raw required",
        },
        {
          rowNo: 4,
          column: "Stored legacy header",
          code: "REQUIRED",
          message: "Backend raw legacy",
        },
      ],
    };
    const makeRowDeps = () =>
      makeDeps({
        getImportBatch: vi.fn(async () =>
          makeBatch({ totalRows: 1, validRows: 0, invalidRows: 1, hasErrors: true, canConfirm: false }),
        ),
        listImportBatchRows: vi.fn<BulkImportApiDeps["listImportBatchRows"]>(async () => ({
          items: [row],
          page: 0,
          size: 20,
          totalItems: 1,
          totalPages: 1,
        })),
      });

    const viRender = renderBatch(makeRowDeps());
    const viFullName = viMessages.bulkImport.columns.FULL_NAME;
    const viRequired = viMessages.bulkImport.rowErrorCodes.REQUIRED.replace("{column}", viFullName);
    expect(await screen.findByText("legacy01")).toBeInTheDocument();
    expect(screen.getByText(new RegExp(`${viFullName}: ${viRequired}`))).toBeInTheDocument();
    expect(screen.getByText(/Stored legacy header: /)).toBeInTheDocument();
    expect(screen.queryByText(/Stored header/)).not.toBeInTheDocument();
    viRender.unmount();

    renderBatch(makeRowDeps(), TEST_ADMIN_SESSION, "en");
    expect(await screen.findByText("legacy01")).toBeInTheDocument();
    expect(screen.getByText(/Full name: Full name is required/)).toBeInTheDocument();
    expect(screen.getByText(/Stored legacy header: /)).toBeInTheDocument();
    expect(screen.queryByText(/Backend raw/)).not.toBeInTheDocument();
  });

  it("bước 3: giữ nguyên Idempotency-Key khi thử lại cùng lần xác nhận và quay về bước 2 nếu gặp IMPORT_HAS_ERRORS", async () => {
    const confirmMock = vi
      .fn<BulkImportApiDeps["confirmImportBatch"]>()
      .mockRejectedValueOnce(new BulkImportApiError(500, "err", "INTERNAL_ERROR"))
      .mockResolvedValueOnce(
        makeBatch({ status: "CONFIRMED", canConfirm: false, confirmedAt: "2026-11-14T08:02:00Z" }),
      );

    const deps = makeDeps({
      getImportBatch: vi.fn(async () => makeBatch({ totalRows: 2, validRows: 2, invalidRows: 0 })),
      confirmImportBatch: confirmMock,
    });

    renderBatch(deps);

    const continueBtn = await screen.findByRole("button", { name: "Xác nhận cấp 2 tài khoản" });
    await userEvent.click(continueBtn);

    expect(await screen.findByText("Kiểm tra lần cuối")).toBeInTheDocument();

    const finalConfirmBtn = screen.getByRole("button", { name: "Xác nhận cấp 2 tài khoản" });
    await userEvent.click(finalConfirmBtn);

    await waitFor(() => expect(confirmMock).toHaveBeenCalledTimes(1));
    const firstKey = confirmMock.mock.calls[0]![1];
    expect(firstKey).toBeTruthy();

    expect(await screen.findByRole("alert")).toHaveTextContent(
      viMessages.bulkImport.errorCodes.INTERNAL_ERROR,
    );

    // Thử lại lần nữa: phải dùng đúng Idempotency-Key cũ
    await userEvent.click(screen.getByRole("button", { name: "Xác nhận cấp 2 tài khoản" }));
    await waitFor(() => expect(confirmMock).toHaveBeenCalledTimes(2));
    expect(confirmMock.mock.calls[1]![1]).toBe(firstKey);

    expect(await screen.findByText("Đang tạo tài khoản")).toBeInTheDocument();
  });

  it("bước 4: polling mỗi 2 giây khi đang xử lý và dừng khi đợt tới trạng thái cuối", async () => {
    const getBatchMock = vi
      .fn<BulkImportApiDeps["getImportBatch"]>()
      .mockResolvedValueOnce(
        makeBatch({ status: "PROCESSING", totalRows: 4, validRows: 4, createdRows: 1, failedRows: 0 }),
      )
      .mockResolvedValueOnce(
        makeBatch({ status: "PROCESSING", totalRows: 4, validRows: 4, createdRows: 3, failedRows: 0 }),
      )
      .mockResolvedValue(
        makeBatch({
          status: "COMPLETED",
          totalRows: 4,
          validRows: 4,
          createdRows: 4,
          failedRows: 0,
          resultAvailable: true,
        }),
      );

    renderBatch(makeDeps({ getImportBatch: getBatchMock }));

    expect(await screen.findByText("1 / 4 dòng")).toBeInTheDocument();
    expect(getBatchMock).toHaveBeenCalledTimes(1);

    expect(await screen.findByText("3 / 4 dòng", undefined, { timeout: 4_000 })).toBeInTheDocument();
    expect(getBatchMock).toHaveBeenCalledTimes(2);

    expect(
      await screen.findByText("Kết quả từng dòng", undefined, { timeout: 4_000 }),
    ).toBeInTheDocument();
    expect(getBatchMock).toHaveBeenCalledTimes(3);

    await sleep(2_600);
    expect(getBatchMock).toHaveBeenCalledTimes(3);
  }, 20_000);

  it("bước 4: dừng polling khi rời trang (unmount)", async () => {
    const processingForever = vi.fn<BulkImportApiDeps["getImportBatch"]>(async () =>
      makeBatch({ status: "PROCESSING", totalRows: 4, validRows: 4, createdRows: 1, failedRows: 0 }),
    );
    const { unmount } = renderBatch(makeDeps({ getImportBatch: processingForever }));
    expect(await screen.findByText("1 / 4 dòng")).toBeInTheDocument();
    expect(processingForever).toHaveBeenCalledTimes(1);

    unmount();
    await sleep(2_600);
    expect(processingForever).toHaveBeenCalledTimes(1);
  }, 20_000);

  it("bước 4 kết quả: cảnh báo rời trang trong app (không popup trình duyệt) khi có mật khẩu hệ thống sinh chưa tải, xóa cảnh báo sau khi tải hoặc xóa file", async () => {
    const failedRow: ImportRow = {
      id: "row-fail",
      rowNo: 2,
      username: "student09",
      fullName: "Học viên 09",
      classCode: "LOP-B",
      passwordGenerated: true,
      status: "FAILED",
      errors: [],
      failureCode: "IDENTITY_PROVIDER_ERROR",
      failureReason: "Raw backend reason",
    };

    const deps = makeDeps({
      getImportBatch: vi.fn(async () =>
        makeBatch({
          status: "COMPLETED_WITH_ERRORS",
          totalRows: 2,
          validRows: 2,
          createdRows: 1,
          failedRows: 1,
          hasGeneratedPasswords: true,
          resultAvailable: true,
        }),
      ),
      listImportBatchRows: vi.fn(async () => ({
        items: [failedRow],
        page: 0,
        size: 20,
        totalItems: 1,
        totalPages: 1,
      })),
    });

    renderBatch(deps);

    expect(await screen.findByText("student09")).toBeInTheDocument();
    expect(
      screen.getByText(viMessages.bulkImport.failureCodes.IDENTITY_PROVIDER_ERROR),
    ).toBeInTheDocument();
    expect(screen.queryByText(/Raw backend reason/)).not.toBeInTheDocument();

    // 1. Không bật popup beforeunload của trình duyệt, kể cả khi chưa tải file kết quả
    const beforeUnloadEvent = new Event("beforeunload", { cancelable: true });
    window.dispatchEvent(beforeUnloadEvent);
    expect(beforeUnloadEvent.defaultPrevented).toBe(false);

    // 2. Bấm link in-app "Về danh sách tài khoản" -> mở ConfirmDialog cảnh báo rời trang
    await userEvent.click(screen.getByRole("link", { name: "Về danh sách tài khoản" }));
    const leaveDialog = await screen.findByRole("dialog");
    expect(
      within(leaveDialog).getByText("Rời trang khi chưa tải file kết quả?"),
    ).toBeInTheDocument();
    await userEvent.click(within(leaveDialog).getByRole("button", { name: "Ở lại trang" }));
    await waitFor(() => expect(screen.queryByRole("dialog")).not.toBeInTheDocument());
    expect(routerMock.push).not.toHaveBeenCalled();

    // Thử lại bấm link rồi chọn "Vẫn rời trang"
    await userEvent.click(screen.getByRole("link", { name: "Về danh sách tài khoản" }));
    const leaveDialog2 = await screen.findByRole("dialog");
    await userEvent.click(within(leaveDialog2).getByRole("button", { name: "Vẫn rời trang" }));
    await waitFor(() => expect(routerMock.push).toHaveBeenCalledWith("/users"));

    // 3. Tải file kết quả -> gỡ cảnh báo rời trang
    await userEvent.click(screen.getByRole("button", { name: "Tải file kết quả" }));
    await waitFor(() => {
      expect(deps.downloadImportResult).toHaveBeenCalledWith(BATCH_ID);
      expect(deps.saveBlobToDisk).toHaveBeenCalledWith(
        expect.any(Blob),
        `import-result-${BATCH_ID}.xlsx`,
      );
    });

    const afterDownloadEvent = new Event("beforeunload", { cancelable: true });
    window.dispatchEvent(afterDownloadEvent);
    expect(afterDownloadEvent.defaultPrevented).toBe(false);

    // 4. Xóa file kết quả -> ConfirmDialog -> deleteImportResult
    await userEvent.click(screen.getByRole("button", { name: "Xóa file kết quả" }));
    const deleteDialog = await screen.findByRole("dialog");
    expect(within(deleteDialog).getByText("Xóa file kết quả?")).toBeInTheDocument();
    await userEvent.click(within(deleteDialog).getByRole("button", { name: "Xóa file kết quả" }));
    await waitFor(() => expect(deps.deleteImportResult).toHaveBeenCalledWith(BATCH_ID));
    expect(await screen.findByText("File kết quả đã được xóa khỏi hệ thống.")).toBeInTheDocument();
  });

  it("phiên tải /me lỗi: không gọi API đợt, báo lỗi phiên và thử lại được", async () => {
    let attempts = 0;
    const deps = makeDeps();
    renderWithProviders(
      <SessionProvider
        loadSession={async () => {
          attempts += 1;
          if (attempts === 1) throw new Error("network down");
          return TEST_ADMIN_SESSION;
        }}
      >
        <BulkImportBatchView batchId={BATCH_ID} deps={deps} />
      </SessionProvider>,
      { locale: "vi", messages: viMessages },
    );

    expect(await screen.findByText("Không tải được trang")).toBeInTheDocument();
    expect(deps.getImportBatch).not.toHaveBeenCalled();
    expect(deps.listImportBatchRows).not.toHaveBeenCalled();

    await userEvent.click(screen.getByRole("button", { name: "Thử lại" }));
    await waitFor(() => expect(deps.getImportBatch).toHaveBeenCalledWith(BATCH_ID));
  });

  it("hiển thị số đếm và phân trang theo định dạng số của locale", async () => {
    const depsVi = makeDeps({
      getImportBatch: vi.fn(async () =>
        makeBatch({
          status: "VALIDATED",
          totalRows: 1000,
          validRows: 1000,
          invalidRows: 0,
          canConfirm: true,
        }),
      ),
      listImportBatchRows: vi.fn(async () => ({
        items: [],
        page: 0,
        size: 20,
        totalItems: 2000,
        totalPages: 100,
      })),
    });
    const { unmount } = renderBatch(depsVi);

    expect((await screen.findAllByText("1.000")).length).toBeGreaterThanOrEqual(2);
    expect(await screen.findByText("Hiển thị 1–20 trên 2.000")).toBeInTheDocument();
    unmount();

    const depsEn = makeDeps({
      getImportBatch: vi.fn(async () =>
        makeBatch({
          status: "VALIDATED",
          totalRows: 1000,
          validRows: 1000,
          invalidRows: 0,
          canConfirm: true,
        }),
      ),
      listImportBatchRows: vi.fn(async () => ({
        items: [],
        page: 0,
        size: 20,
        totalItems: 2000,
        totalPages: 100,
      })),
    });
    renderBatch(depsEn, TEST_ADMIN_SESSION, "en");

    expect((await screen.findAllByText("1,000")).length).toBeGreaterThanOrEqual(2);
    expect(await screen.findByText("Showing 1–20 of 2,000")).toBeInTheDocument();
  });

  it("bước 3: IMPORT_HAS_ERRORS đưa về bước 2 với số liệu và lỗi dòng đã kiểm tra lại", async () => {
    const revalidatedRow: ImportRow = {
      id: "row-taken",
      rowNo: 2,
      username: "student02",
      fullName: "Học viên 02",
      classCode: "LOP-A",
      passwordGenerated: true,
      status: "INVALID",
      errors: [
        {
          rowNo: 2,
          column: "Tên đăng nhập",
          columnKey: "USERNAME",
          code: "USERNAME_TAKEN",
          message: "Backend raw taken",
        },
      ],
    };

    let batchFetches = 0;
    const getBatchMock = vi.fn<BulkImportApiDeps["getImportBatch"]>(async () => {
      batchFetches += 1;
      if (batchFetches === 1) {
        return makeBatch({
          totalRows: 2,
          validRows: 2,
          invalidRows: 0,
          hasErrors: false,
          canConfirm: true,
        });
      }
      return makeBatch({
        totalRows: 2,
        validRows: 1,
        invalidRows: 1,
        hasErrors: true,
        canConfirm: false,
      });
    });
    const listRowsMock = vi.fn<BulkImportApiDeps["listImportBatchRows"]>(async () => ({
      items: batchFetches > 1 ? [revalidatedRow] : [],
      page: 0,
      size: 20,
      totalItems: batchFetches > 1 ? 1 : 0,
      totalPages: batchFetches > 1 ? 1 : 0,
    }));
    const confirmMock = vi
      .fn<BulkImportApiDeps["confirmImportBatch"]>()
      .mockRejectedValue(new BulkImportApiError(409, "raw", "IMPORT_HAS_ERRORS"));

    const deps = makeDeps({
      getImportBatch: getBatchMock,
      listImportBatchRows: listRowsMock,
      confirmImportBatch: confirmMock,
    });

    renderBatch(deps);

    await userEvent.click(
      await screen.findByRole("button", { name: "Xác nhận cấp 2 tài khoản" }),
    );
    expect(await screen.findByText("Kiểm tra lần cuối")).toBeInTheDocument();

    await userEvent.click(screen.getByRole("button", { name: "Xác nhận cấp 2 tài khoản" }));

    // IMPORT_HAS_ERRORS -> quay lại bước xem trước với dữ liệu đã kiểm tra lại
    expect(await screen.findByText("Xem trước")).toBeInTheDocument();
    expect(screen.queryByText("Kiểm tra lần cuối")).not.toBeInTheDocument();
    expect(
      (await screen.findAllByRole("alert")).some((el) =>
        el.textContent?.includes(viMessages.bulkImport.confirm.errorsRemainWarning),
      ),
    ).toBe(true);

    // Số liệu mới: 1 hợp lệ / 1 lỗi, lỗi dòng mới hiển thị theo mã
    expect(await screen.findByText("student02")).toBeInTheDocument();
    expect(
      screen.getByText(new RegExp(viMessages.bulkImport.rowErrorCodes.USERNAME_TAKEN)),
    ).toBeInTheDocument();

    const confirmBtn = screen.getByRole("button", { name: "Xác nhận cấp 1 tài khoản" });
    expect(confirmBtn).toBeDisabled();
    expect(confirmMock).toHaveBeenCalledTimes(1);
  });

  it("bước 4 kết quả: chặn điều hướng lịch sử (Back) khi chưa tải file kết quả, giữ nguyên khi Ở lại và rời khi xác nhận", async () => {
    // Hai mục history sạch liên tiếp: go(-2) từ sentinel sẽ đổ về mục sạch phía
    // trước "trang hiện tại" trong jsdom, không dính sentinel của test trước.
    window.history.pushState({}, "");
    window.history.pushState({}, "");

    const deps = makeDeps({
      getImportBatch: vi.fn(async () =>
        makeBatch({
          status: "COMPLETED",
          totalRows: 1,
          validRows: 1,
          createdRows: 1,
          failedRows: 0,
          hasGeneratedPasswords: true,
          resultAvailable: true,
        }),
      ),
      listImportBatchRows: vi.fn(async () => ({
        items: [],
        page: 0,
        size: 20,
        totalItems: 0,
        totalPages: 0,
      })),
    });

    renderBatch(deps);
    expect(await screen.findByText("Kết quả từng dòng")).toBeInTheDocument();

    // Sentinel đã được đặt: Back đầu tiên bị chặn và hiện cảnh báo.
    expect(
      (window.history.state as Record<string, unknown> | null)?.[
        "__thi360BulkImportLeaveGuard"
      ],
    ).toBeTruthy();

    window.history.back();
    await sleep(50);
    const leaveDialog = await screen.findByRole("dialog");
    expect(
      within(leaveDialog).getByText("Rời trang khi chưa tải file kết quả?"),
    ).toBeInTheDocument();

    // Ở lại: sentinel được khôi phục, không rời trang.
    await userEvent.click(within(leaveDialog).getByRole("button", { name: "Ở lại trang" }));
    await waitFor(() => expect(screen.queryByRole("dialog")).not.toBeInTheDocument());
    expect(screen.getByText("Kết quả từng dòng")).toBeInTheDocument();
    expect(
      (window.history.state as Record<string, unknown> | null)?.[
        "__thi360BulkImportLeaveGuard"
      ],
    ).toBeTruthy();

    // Back lần nữa rồi chọn "Vẫn rời trang": history.go(-2) đi qua sentinel + trang
    // hiện tại tới mục phía trước; popstate bị bỏ qua và marker biến mất khỏi state.
    window.history.back();
    await sleep(50);
    const leaveDialog2 = await screen.findByRole("dialog");
    await userEvent.click(
      within(leaveDialog2).getByRole("button", { name: "Vẫn rời trang" }),
    );
    await sleep(50);
    await waitFor(() => {
      expect(
        (window.history.state as Record<string, unknown> | null)?.[
          "__thi360BulkImportLeaveGuard"
        ],
      ).toBeFalsy();
    });
  });

  it("bước 2: render bị chặn sau khi dữ liệu tải xong (không vòng lặp vô hạn) và link điều hướng vẫn hoạt động", async () => {
    let commits = 0;
    const onRender: ProfilerOnRenderCallback = () => {
      commits += 1;
    };

    renderWithProviders(
      <SessionProvider loadSession={async () => TEST_ADMIN_SESSION}>
        <Profiler id="bulk-import-batch" onRender={onRender}>
          <BulkImportBatchView batchId={BATCH_ID} deps={makeDeps()} />
        </Profiler>
      </SessionProvider>,
      { locale: "vi", messages: viMessages },
    );

    // Đợi dữ liệu đợt + dòng tải xong rồi để mọi commit còn dang dở kết thúc.
    expect(await screen.findByText("Xem trước")).toBeInTheDocument();
    await sleep(300);

    commits = 0;
    await sleep(500);
    // Vòng lặp render cũ (state mới identity mỗi render -> TanStack resetPageIndex
    // -> setState -> render lại) tạo hàng nghìn commit trong vài trăm ms; bản đúng
    // chỉ có vài commit khi query/DOM ổn định.
    expect(commits).toBeLessThan(20);

    // Link "Tải lên lại" vẫn là link thật tới route upload (click không treo).
    const reuploadLink = screen.getByRole("link", { name: "Tải lên lại" });
    expect(reuploadLink).toHaveAttribute("href", "/users/bulk-import");
    await userEvent.click(reuploadLink);
    await sleep(100);
    expect(commits).toBeLessThan(20);
  });

  it("bước 2: ẩn checkbox 'Chỉ hiện dòng lỗi' khi đợt không có dòng lỗi", async () => {
    const deps = makeDeps({
      getImportBatch: vi.fn(async () =>
        makeBatch({ totalRows: 2, validRows: 2, invalidRows: 0, hasErrors: false }),
      ),
    });
    renderBatch(deps);

    expect(await screen.findByText("Xem trước")).toBeInTheDocument();
    expect(screen.queryByLabelText("Chỉ hiện dòng lỗi")).not.toBeInTheDocument();
  });

  it("bước 2: hiện checkbox 'Chỉ hiện dòng lỗi' khi đợt có dòng lỗi", async () => {
    const deps = makeDeps({
      getImportBatch: vi.fn(async () =>
        makeBatch({ totalRows: 2, validRows: 1, invalidRows: 1, hasErrors: true, canConfirm: false }),
      ),
    });
    renderBatch(deps);

    expect(await screen.findByLabelText("Chỉ hiện dòng lỗi")).toBeInTheDocument();
  });

  it("bước 4: sau khi tải file kết quả banner đổi sang trạng thái đã tải và Back chỉ cần một lần", async () => {
    // Hai mục history sạch liên tiếp + đặt URL giống route thật để guard nhận diện
    // đúng entry sentinel khi dọn (xem isGuardedSameUrlEntry trong component).
    window.history.pushState({}, "", "/users");
    window.history.pushState({}, "", `/users/bulk-import/${BATCH_ID}`);

    const deps = makeDeps({
      getImportBatch: vi.fn(async () =>
        makeBatch({
          status: "COMPLETED",
          totalRows: 1,
          validRows: 1,
          createdRows: 1,
          failedRows: 0,
          hasGeneratedPasswords: true,
          resultAvailable: true,
        }),
      ),
    });

    renderBatch(deps);
    expect(await screen.findByText("Kết quả từng dòng")).toBeInTheDocument();

    // Sentinel đã đặt và cảnh báo rời trang còn hiệu lực.
    expect(
      (window.history.state as Record<string, unknown> | null)?.[
        "__thi360BulkImportLeaveGuard"
      ],
    ).toBeTruthy();
    expect(
      screen.getByText(viMessages.bulkImport.result.bannerGeneratedWarning),
    ).toBeInTheDocument();

    await userEvent.click(screen.getByRole("button", { name: "Tải file kết quả" }));
    await waitFor(() => {
      expect(deps.downloadImportResult).toHaveBeenCalledWith(BATCH_ID);
    });

    // Banner đổi sang "đã tải" (không còn cảnh báo màu hổ phách).
    expect(
      await screen.findByText(viMessages.bulkImport.result.downloadedNotice),
    ).toBeInTheDocument();
    expect(
      screen.queryByText(viMessages.bulkImport.result.bannerGeneratedWarning),
    ).not.toBeInTheDocument();

    // N2-1: sau khi cảnh báo tắt, sentinel bị dọn -> Back một lần rời trang luôn,
    // không còn "đứng hình" trên entry trùng URL.
    await waitFor(() => {
      expect(
        (window.history.state as Record<string, unknown> | null)?.[
          "__thi360BulkImportLeaveGuard"
        ],
      ).toBeFalsy();
    });

    window.history.back();
    await sleep(50);
    expect(window.location.pathname).toBe("/users");
  });
});

const VIETNAMESE_DIACRITICS =
  /[àáạảãâầấậẩẫăằắặẳẵèéẹẻẽêềếệểễìíịỉĩòóọỏõôồốộổỗơờớợởỡùúụủũưừứựửữỳýỵỷỹđ]/i;

describe("BulkImportBatchView: hộp thoại xóa file kết quả và cảnh báo rời trang (UNI-2553)", () => {
  beforeEach(() => {
    // Test trước có thể để URL ở /users; link "về danh sách" chỉ bị chặn khi đích khác
    // trang hiện tại, nên đặt URL như route thật của đợt cấp để không phụ thuộc thứ tự chạy.
    window.history.pushState({}, "", `/users/bulk-import/${BATCH_ID}`);
  });

  function completedWithGeneratedPasswords(overrides: Partial<BulkImportApiDeps> = {}) {
    return makeDeps({
      getImportBatch: vi.fn(async () =>
        makeBatch({
          status: "COMPLETED",
          totalRows: 1,
          validRows: 1,
          createdRows: 1,
          failedRows: 0,
          hasGeneratedPasswords: true,
          resultAvailable: true,
        }),
      ),
      listImportBatchRows: vi.fn(async () => ({
        items: [],
        page: 0,
        size: 20,
        totalItems: 0,
        totalPages: 0,
      })),
      ...overrides,
    });
  }

  it("Hủy hộp thoại xóa không gọi API, giữ nút tải và xóa file kết quả và vẫn cảnh báo khi rời trang", async () => {
    const deps = completedWithGeneratedPasswords();
    renderBatch(deps);
    expect(await screen.findByText("Kết quả từng dòng")).toBeInTheDocument();

    await userEvent.click(screen.getByRole("button", { name: "Xóa file kết quả" }));
    const dialog = await screen.findByRole("dialog");
    expect(within(dialog).getByText("Xóa file kết quả?")).toBeInTheDocument();
    await userEvent.click(within(dialog).getByRole("button", { name: "Hủy" }));
    await waitFor(() => expect(screen.queryByRole("dialog")).not.toBeInTheDocument());

    expect(deps.deleteImportResult).not.toHaveBeenCalled();
    expect(screen.getByRole("button", { name: "Tải file kết quả" })).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Xóa file kết quả" })).toBeInTheDocument();
    expect(
      screen.queryByText(viMessages.bulkImport.result.deletedNotice),
    ).not.toBeInTheDocument();
    const beforeUnload = new Event("beforeunload", { cancelable: true });
    window.dispatchEvent(beforeUnload);
    expect(beforeUnload.defaultPrevented).toBe(false);
  });

  it("xóa file kết quả thất bại: báo lỗi theo mã, giữ file kết quả, không bật popup trình duyệt", async () => {
    const deleteImportResult = vi.fn<BulkImportApiDeps["deleteImportResult"]>(async () => {
      throw new BulkImportApiError(500, "raw backend text", "INTERNAL_ERROR");
    });
    const deps = completedWithGeneratedPasswords({ deleteImportResult });
    renderBatch(deps);
    expect(await screen.findByText("Kết quả từng dòng")).toBeInTheDocument();

    await userEvent.click(screen.getByRole("button", { name: "Xóa file kết quả" }));
    const dialog = await screen.findByRole("dialog");
    await userEvent.click(within(dialog).getByRole("button", { name: "Xóa file kết quả" }));

    await waitFor(() => expect(deleteImportResult).toHaveBeenCalledTimes(1));
    expect(
      (await screen.findAllByText(viMessages.bulkImport.errorCodes.INTERNAL_ERROR)).length,
    ).toBeGreaterThan(0);
    expect(screen.queryByText(/raw backend text/)).not.toBeInTheDocument();
    expect(
      screen.queryByText(viMessages.bulkImport.result.deletedNotice),
    ).not.toBeInTheDocument();
    expect(
      screen.getByRole("button", { name: "Tải file kết quả", hidden: true }),
    ).toBeInTheDocument();

    const beforeUnload = new Event("beforeunload", { cancelable: true });
    window.dispatchEvent(beforeUnload);
    expect(beforeUnload.defaultPrevented).toBe(false);
  });

  it("en: hộp thoại xóa file kết quả và hộp thoại cảnh báo rời trang hiển thị tiếng Anh, không có chữ tiếng Việt", async () => {
    const deps = completedWithGeneratedPasswords();
    renderBatch(deps, TEST_ADMIN_SESSION, "en");
    expect(await screen.findByText(en.bulkImport.result.sectionTitle)).toBeInTheDocument();

    await userEvent.click(screen.getByRole("button", { name: en.bulkImport.result.deleteResult }));
    const deleteDialog = await screen.findByRole("dialog");
    expect(within(deleteDialog).getByText(en.bulkImport.result.deleteConfirm.title)).toBeInTheDocument();
    expect(
      within(deleteDialog).getByText(en.bulkImport.result.deleteConfirm.description),
    ).toBeInTheDocument();
    expect(deleteDialog.textContent ?? "").not.toMatch(VIETNAMESE_DIACRITICS);
    await userEvent.click(
      within(deleteDialog).getByRole("button", { name: en.bulkImport.result.deleteConfirm.cancel }),
    );
    await waitFor(() => expect(screen.queryByRole("dialog")).not.toBeInTheDocument());

    await userEvent.click(screen.getByRole("link", { name: en.bulkImport.result.goToUsers }));
    const leaveDialog = await screen.findByRole("dialog");
    expect(within(leaveDialog).getByText(en.bulkImport.leaveWarning.title)).toBeInTheDocument();
    expect(
      within(leaveDialog).getByText(en.bulkImport.leaveWarning.description),
    ).toBeInTheDocument();
    expect(leaveDialog.textContent ?? "").not.toMatch(VIETNAMESE_DIACRITICS);
    await userEvent.click(
      within(leaveDialog).getByRole("button", { name: en.bulkImport.leaveWarning.cancel }),
    );
    await waitFor(() => expect(screen.queryByRole("dialog")).not.toBeInTheDocument());
    expect(routerMock.push).not.toHaveBeenCalled();
  });
});

describe("BulkImportBatchView: đổi bước thì focus tới tiêu đề của bước mới (U-10)", () => {
  it("bước 2 → 3 → 2 → 3 → đang xử lý: focus không rơi về <body>", async () => {
    const getBatchMock = vi
      .fn<BulkImportApiDeps["getImportBatch"]>()
      .mockResolvedValueOnce(makeBatch({ totalRows: 2, validRows: 2 }))
      .mockResolvedValue(
        makeBatch({ status: "PROCESSING", totalRows: 2, validRows: 2, canConfirm: false }),
      );
    renderBatch(makeDeps({ getImportBatch: getBatchMock }));

    // Tải lần đầu: không giành focus.
    const continueBtn = await screen.findByRole("button", { name: "Xác nhận cấp 2 tài khoản" });
    expect(screen.getByRole("heading", { name: "Xem trước" })).not.toHaveFocus();

    await userEvent.click(continueBtn);
    const confirmHeading = await screen.findByRole("heading", { name: "Kiểm tra lần cuối" });
    expect(confirmHeading).toHaveFocus();
    expect(confirmHeading).toHaveAttribute("tabindex", "-1");

    await userEvent.click(screen.getByRole("button", { name: "Quay lại xem trước" }));
    expect(await screen.findByRole("heading", { name: "Xem trước" })).toHaveFocus();

    await userEvent.click(screen.getByRole("button", { name: "Xác nhận cấp 2 tài khoản" }));
    await screen.findByRole("heading", { name: "Kiểm tra lần cuối" });
    await userEvent.click(screen.getByRole("button", { name: "Xác nhận cấp 2 tài khoản" }));

    const processingHeading = await screen.findByRole("heading", { name: "Đang tạo tài khoản" });
    await waitFor(() => expect(processingHeading).toHaveFocus());
  });

  it("đợt chạy xong khi focus đang ở tiêu đề đang xử lý: focus chuyển tới tiêu đề kết quả; đang đứng chỗ khác thì giữ nguyên", async () => {
    const processing = makeBatch({ status: "PROCESSING", totalRows: 2, validRows: 2, createdRows: 1 });
    const completed = makeBatch({
      status: "COMPLETED",
      totalRows: 2,
      validRows: 2,
      createdRows: 2,
      resultAvailable: true,
    });

    const firstRun = vi
      .fn<BulkImportApiDeps["getImportBatch"]>()
      .mockResolvedValueOnce(processing)
      .mockResolvedValue(completed);
    const first = renderBatch(makeDeps({ getImportBatch: firstRun }));
    const processingHeading = await screen.findByRole("heading", { name: "Đang tạo tài khoản" });
    processingHeading.focus();
    const resultHeading = await screen.findByRole("heading", { name: "Kết quả đợt cấp" }, { timeout: 4_000 });
    await waitFor(() => expect(resultHeading).toHaveFocus());
    first.unmount();

    const secondRun = vi
      .fn<BulkImportApiDeps["getImportBatch"]>()
      .mockResolvedValueOnce(processing)
      .mockResolvedValue(completed);
    renderBatch(makeDeps({ getImportBatch: secondRun }));
    await screen.findByRole("heading", { name: "Đang tạo tài khoản" });
    const templateButton = screen.getByRole("button", { name: "Tải file mẫu" });
    templateButton.focus();
    await screen.findByRole("heading", { name: "Kết quả đợt cấp" }, { timeout: 4_000 });
    expect(templateButton).toHaveFocus();
  }, 20_000);
});

describe("Cấp hàng loạt: đầu trang dùng chung (UNI-2825)", () => {
  function expectBackToUsersAbove(heading: HTMLElement) {
    const header = heading.closest("header")!;
    expect(header).toHaveAttribute("data-slot", "detail-header");
    expect(header.closest(".bg-surface")).toBeNull();
    const back = within(header).getByRole("link", { name: "Danh sách tài khoản" });
    expect(back).toHaveAttribute("href", "/users");
    expect(back.compareDocumentPosition(heading) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy();
    expect(within(header).getByRole("button", { name: "Tải file mẫu" })).toBeInTheDocument();
    return header;
  }

  it("trang đợt cấp: tiêu đề là tên tệp đã tải lên, lối về danh sách tài khoản nằm trên tiêu đề", async () => {
    renderBatch(makeDeps());
    const heading = await screen.findByRole("heading", { level: 1, name: "students.xlsx" });
    const header = expectBackToUsersAbove(heading);
    expect(header).toHaveTextContent("Tối đa 2.000 dòng, tệp không quá 5 MB.");
  });

  it("trang đợt cấp không có tên tệp: giữ tiêu đề chung", async () => {
    renderBatch(makeDeps({ getImportBatch: vi.fn(async () => makeBatch({ originalFilename: undefined })) }));
    const heading = await screen.findByRole("heading", { level: 1, name: "Cấp tài khoản hàng loạt" });
    expectBackToUsersAbove(heading);
  });

  it("bước tải lên: tiêu đề chung, cùng lối về danh sách tài khoản", async () => {
    renderUpload(makeDeps());
    const heading = await screen.findByRole("heading", { level: 1, name: "Cấp tài khoản hàng loạt" });
    expectBackToUsersAbove(heading);
  });
});

describe("Bước 1 cấp hàng loạt: tên tệp, bỏ tệp, bảng mẫu, các bước (U-20)", () => {
  it("tên tệp dài hiện đủ (không cắt đuôi), có nút bỏ tệp; bỏ xong focus về ô chọn tệp", async () => {
    renderUpload(makeDeps());
    const fileInput = await screen.findByLabelText("Chọn tệp");
    const longName = "danh-sach-hoc-vien-lop-12A1-truong-thpt-chuyen-hoc-ky-1-nam-hoc-2026-2027.xlsx";
    fireEvent.change(fileInput, {
      target: {
        files: [
          new File(["x"], longName, {
            type: "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
          }),
        ],
      },
    });

    const nameEl = await screen.findByText(longName);
    expect(nameEl).not.toHaveClass("truncate");
    expect(nameEl).toHaveClass("wrap-anywhere");

    await userEvent.click(screen.getByRole("button", { name: `Bỏ tệp ${longName}` }));
    expect(screen.queryByText(longName)).not.toBeInTheDocument();
    expect(fileInput).toHaveFocus();
    expect(screen.getByRole("button", { name: "Tải lên và kiểm tra" })).toBeDisabled();
  });

  it("bảng cột mẫu có tên lấy từ tiêu đề khối", async () => {
    renderUpload(makeDeps());
    expect(await screen.findByRole("table", { name: "Các cột của tệp mẫu" })).toBeInTheDocument();
  });

  it("bước đã xong có chữ cho trình đọc màn hình, bước hiện tại mang aria-current", async () => {
    renderBatch(makeDeps({ getImportBatch: vi.fn(async () => makeBatch()) }));
    const steps = await screen.findByRole("list", { name: "Các bước cấp tài khoản hàng loạt" });
    const items = within(steps).getAllByRole("listitem");
    expect(items[0]).toHaveTextContent("Tải mẫu và chọn tệp(đã xong)");
    expect(items[1]).toHaveAttribute("aria-current", "step");
    expect(items[1]).not.toHaveTextContent("(đã xong)");
    expect(items[2]).not.toHaveTextContent("(đã xong)");
  });
});

describe("Cấp hàng loạt dùng được từ 360px (UNI-2586)", () => {
  it("thanh bước gọn ở khung hẹp: chỉ bước hiện tại giãn ra và hiện tên, tên bước khác vẫn còn cho trình đọc màn hình", async () => {
    renderBatch(makeDeps({ getImportBatch: vi.fn(async () => makeBatch()) }));
    const steps = await screen.findByRole("list", { name: "Các bước cấp tài khoản hàng loạt" });
    expect(steps.parentElement).toHaveClass("@container");
    const items = within(steps).getAllByRole("listitem");

    expect(items[1]).toHaveClass("flex-1", "@2xl:flex-1");
    expect(within(items[1]!).getByText("Xem trước và sửa lỗi")).not.toHaveClass("sr-only");
    for (const index of [0, 2, 3]) {
      expect(items[index]).toHaveClass("shrink-0", "@2xl:flex-1");
      const label = items[index]!.querySelector("span:not([aria-hidden])")!;
      expect(label).toHaveClass("sr-only", "@2xl:not-sr-only");
    }
    expect(items[2]).toHaveTextContent("Xác nhận");
  });

  it("thẻ số liệu xếp hai cột ở khung hẹp, bốn cột từ @4xl; tên tệp xuống dòng thay vì cắt", async () => {
    renderBatch(makeDeps({ getImportBatch: vi.fn(async () => makeBatch()) }));
    // Tên tệp có ở cả tiêu đề trang (h1) và thẻ số liệu; ở đây kiểm tra thẻ số liệu.
    const fileName = await screen.findByText("students.xlsx", { selector: "div" });
    expect(fileName).toHaveClass("line-clamp-2", "wrap-anywhere");
    expect(fileName).not.toHaveClass("truncate");
    const cardsGrid = fileName.parentElement!.parentElement!;
    expect(cardsGrid).toHaveClass("grid-cols-2", "@4xl:grid-cols-4");
    expect(cardsGrid.closest(".\\@container")).not.toBeNull();
  });
});

/**
 * jsdom không có layout: cho mọi phần tử cùng một bề rộng (khung đo của bảng) và thay `ResizeObserver` bằng bản
 * rỗng, như test danh sách thẻ của kit (`packages/ui/src/components/table-cards.test.tsx`).
 */
function installContainerWidth(width: number) {
  vi.stubGlobal(
    "ResizeObserver",
    class {
      observe() {}
      unobserve() {}
      disconnect() {}
    },
  );
  vi.spyOn(HTMLElement.prototype, "getBoundingClientRect").mockImplementation(
    () =>
      ({ width, height: 0, top: 0, left: 0, right: width, bottom: 0, x: 0, y: 0, toJSON: () => ({}) }) as DOMRect,
  );
}

describe("Cấp hàng loạt: bảng thành danh sách thẻ ở khung hẹp (UNI-2587)", () => {
  afterEach(() => {
    vi.unstubAllGlobals();
  });

  const validRow: ImportRow = {
    id: "row-ok",
    rowNo: 2,
    username: "hv01",
    fullName: "Học viên 01",
    email: "hv01@example.com",
    classCode: "LOP-A",
    passwordGenerated: true,
    status: "VALID",
    errors: [],
  };
  const invalidRow: ImportRow = {
    id: "row-bad",
    rowNo: 3,
    username: "bad user",
    fullName: "Học viên 02",
    passwordGenerated: false,
    status: "INVALID",
    errors: [
      {
        rowNo: 3,
        column: "Tên đăng nhập",
        columnKey: "USERNAME",
        code: "USERNAME_INVALID",
        message: "Backend raw error message",
      },
    ],
  };

  function previewDeps() {
    return makeDeps({
      getImportBatch: vi.fn(async () => makeBatch({ totalRows: 2, validRows: 1, invalidRows: 1 })),
      listImportBatchRows: vi.fn(async () => ({
        items: [validRow, invalidRow],
        page: 0,
        size: 20,
        totalItems: 2,
        totalPages: 1,
      })),
    });
  }

  it("bảng cột mẫu: thẻ hẹp hơn 32rem là danh sách thẻ tên cột, chip Bắt buộc/Không bắt buộc, quy tắc", async () => {
    installContainerWidth(358);
    renderUpload(makeDeps());
    const list = await screen.findByRole("list", { name: "Các cột của tệp mẫu" });
    expect(screen.queryByRole("table", { name: "Các cột của tệp mẫu" })).toBeNull();
    const items = within(list).getAllByRole("listitem");
    expect(items).toHaveLength(6);

    expect(within(items[0]!).getByText("Tên đăng nhập")).toHaveClass("line-clamp-2");
    expect(within(items[0]!).getByText("Bắt buộc")).toBeInTheDocument();
    expect(items[0]).toHaveTextContent(
      "Quy tắc: Duy nhất, 4–30 ký tự, không khoảng trắng, không phân biệt hoa thường",
    );
    // Cột không bắt buộc vẫn có chip, nói rõ là không bắt buộc.
    const email = items.find((item) => within(item).queryByText("Email"))!;
    expect(within(email).getByText("Không bắt buộc")).toBeInTheDocument();
    expect(email).toHaveTextContent("Quy tắc: Đúng định dạng");
  });

  it("bảng cột mẫu: từ 32rem trở lên vẫn là bảng ba cột", async () => {
    installContainerWidth(560);
    renderUpload(makeDeps());
    const table = await screen.findByRole("table", { name: "Các cột của tệp mẫu" });
    expect(within(table).getAllByRole("columnheader").map((th) => th.textContent)).toEqual([
      "Cột",
      "Bắt buộc",
      "Quy tắc",
    ]);
    expect(screen.queryByRole("list", { name: "Các cột của tệp mẫu" })).toBeNull();
  });

  it("bước 2: mỗi dòng của tệp là một thẻ: tên đăng nhập, họ tên và email, chip kết quả, lỗi, số dòng", async () => {
    installContainerWidth(358);
    renderBatch(previewDeps());
    const list = await screen.findByRole("list", { name: "Bảng xem trước dữ liệu cấp hàng loạt" });
    expect(screen.queryByRole("table")).toBeNull();
    await within(list).findByText("hv01");
    const [ok, bad] = within(list).getAllByRole("listitem");

    expect(within(ok!).getByText("hv01")).toHaveClass("line-clamp-2");
    expect(within(ok!).getByText("Học viên 01 · hv01@example.com")).toHaveClass("text-caption");
    expect(within(ok!).getByText("Hợp lệ")).toBeInTheDocument();
    expect(ok).toHaveTextContent("Dòng: 2 · Mã lớp: LOP-A · Mật khẩu: Để trống, hệ thống sinh");

    expect(within(bad!).getByText("Học viên 02")).toBeInTheDocument();
    expect(within(bad!).getByText("Lỗi")).toBeInTheDocument();
    expect(
      within(bad!).getByText(`Tên đăng nhập: ${viMessages.bulkImport.rowErrorCodes.USERNAME_INVALID}`),
    ).toHaveClass("text-danger");
    // Dòng không có lớp thì không có mục Mã lớp.
    expect(bad).toHaveTextContent("Dòng: 3 · Mật khẩu: Đã nhập, đạt quy tắc");
  });

  it("bước 2: khung rộng vẫn là bảng", async () => {
    installContainerWidth(1100);
    renderBatch(previewDeps());
    const table = await screen.findByRole("table", { name: "Bảng xem trước dữ liệu cấp hàng loạt" });
    expect(await within(table).findByText("hv01")).toBeInTheDocument();
    expect(screen.queryByRole("list", { name: "Bảng xem trước dữ liệu cấp hàng loạt" })).toBeNull();
  });

  it("bước 4 kết quả: thẻ có chip kết quả của dòng và lý do khi không tạo được", async () => {
    installContainerWidth(358);
    const createdRow: ImportRow = { ...validRow, status: "CREATED" };
    const failedRow: ImportRow = {
      ...validRow,
      id: "row-fail",
      rowNo: 4,
      username: "hv03",
      fullName: "Học viên 03",
      classCode: undefined,
      status: "FAILED",
      failureCode: "IDENTITY_PROVIDER_ERROR",
      failureReason: "Raw backend reason",
    };
    renderBatch(
      makeDeps({
        getImportBatch: vi.fn(async () =>
          makeBatch({
            status: "COMPLETED_WITH_ERRORS",
            totalRows: 2,
            createdRows: 1,
            failedRows: 1,
            hasGeneratedPasswords: false,
            resultAvailable: true,
          }),
        ),
        listImportBatchRows: vi.fn(async () => ({
          items: [createdRow, failedRow],
          page: 0,
          size: 20,
          totalItems: 2,
          totalPages: 1,
        })),
      }),
    );
    const list = await screen.findByRole("list", { name: "Bảng kết quả từng dòng" });
    await within(list).findByText("hv01");
    const [created, failed] = within(list).getAllByRole("listitem");

    expect(within(created!).getByText("Đã tạo")).toBeInTheDocument();
    expect(within(created!).getByText("Học viên 01")).toBeInTheDocument();
    expect(created).toHaveTextContent("Dòng: 2 · Lớp: LOP-A · Mật khẩu: Hệ thống sinh, xem trong file");

    expect(within(failed!).getByText("Thất bại")).toBeInTheDocument();
    expect(
      within(failed!).getByText(viMessages.bulkImport.failureCodes.IDENTITY_PROVIDER_ERROR),
    ).toHaveClass("text-danger");
    expect(failed).not.toHaveTextContent("Raw backend reason");
  });
});

describe("Bước 4 cấp hàng loạt: tiến độ và thông báo (U-21)", () => {
  it("thanh tiến độ là <progress> có tên và giá trị; bộ đếm không phải vùng live", async () => {
    renderBatch(
      makeDeps({
        getImportBatch: vi.fn(async () =>
          makeBatch({ status: "PROCESSING", totalRows: 4, validRows: 4, createdRows: 1, failedRows: 1 }),
        ),
      }),
    );

    const progress = await screen.findByRole("progressbar", { name: "Tiến độ đợt cấp" });
    expect(progress.tagName).toBe("PROGRESS");
    expect(progress).toHaveAttribute("value", "2");
    expect(progress).toHaveAttribute("max", "4");

    const counter = screen.getByText("2 / 4 dòng");
    expect(counter.closest("[aria-live]")).toBeNull();
    // Mở lại trang đang chạy: không đọc gì (vùng thông báo rỗng).
    expect(screen.getByRole("status")).toBeEmptyDOMElement();
  });

  it("đọc một lần khi bắt đầu chạy và một lần khi chạy xong, không đọc lại sau mỗi lượt hỏi trạng thái", async () => {
    const getBatchMock = vi
      .fn<BulkImportApiDeps["getImportBatch"]>()
      .mockResolvedValueOnce(makeBatch({ totalRows: 3, validRows: 3 }))
      .mockResolvedValueOnce(
        makeBatch({ status: "PROCESSING", totalRows: 3, validRows: 3, createdRows: 1, canConfirm: false }),
      )
      .mockResolvedValue(
        makeBatch({
          status: "COMPLETED_WITH_ERRORS",
          totalRows: 3,
          validRows: 3,
          createdRows: 2,
          failedRows: 1,
          canConfirm: false,
          resultAvailable: true,
        }),
      );
    renderBatch(makeDeps({ getImportBatch: getBatchMock }));

    await userEvent.click(await screen.findByRole("button", { name: "Xác nhận cấp 3 tài khoản" }));
    await screen.findByRole("heading", { name: "Kiểm tra lần cuối" });
    const status = screen.getByRole("status");
    expect(status).toBeEmptyDOMElement();

    await userEvent.click(screen.getByRole("button", { name: "Xác nhận cấp 3 tài khoản" }));
    await waitFor(() =>
      expect(status).toHaveTextContent("Đã bắt đầu tạo 3 tài khoản. Tiến độ tự cập nhật trên trang."),
    );

    await waitFor(
      () =>
        expect(status).toHaveTextContent(
          "Đợt cấp đã xong: tạo được 2 tài khoản, 1 dòng thất bại.",
        ),
      { timeout: 6_000 },
    );
    expect(screen.getAllByRole("status")).toHaveLength(1);
  }, 20_000);
});

describe("Bước 2 cấp hàng loạt: hiển thị/ẩn mật khẩu trong bảng xem trước (UNI-1783)", () => {
  afterEach(() => {
    vi.unstubAllGlobals();
  });

  const weakPasswordRow: ImportRow = {
    id: "row-weak",
    rowNo: 2,
    username: "student05@thi360.vn",
    fullName: "Nguyễn Văn A",
    email: "nguyen.van.a@example.com",
    classCode: "LOP-A",
    passwordGenerated: false,
    password: "weak123",
    status: "INVALID",
    errors: [
      {
        rowNo: 2,
        column: "Mật khẩu",
        columnKey: "PASSWORD",
        code: "PASSWORD_WEAK",
        message: "raw",
      },
    ],
  };

  const strongPasswordRow: ImportRow = {
    id: "row-strong",
    rowNo: 3,
    username: "student06@thi360.vn",
    fullName: "Trần Thị B",
    email: "tran.thi.b@example.com",
    classCode: "LOP-A",
    passwordGenerated: false,
    password: "Strong@2026",
    status: "VALID",
    errors: [],
  };

  const generatedRow: ImportRow = {
    id: "row-gen",
    rowNo: 4,
    username: "student07@thi360.vn",
    fullName: "Lê Văn C",
    classCode: "LOP-A",
    passwordGenerated: true,
    status: "VALID",
    errors: [],
  };

  function passwordPreviewDeps() {
    return makeDeps({
      getImportBatch: vi.fn(async () =>
        makeBatch({ totalRows: 3, validRows: 2, invalidRows: 1, canConfirm: false, hasErrors: true }),
      ),
      listImportBatchRows: vi.fn(async () => ({
        items: [weakPasswordRow, strongPasswordRow, generatedRow],
        page: 0,
        size: 20,
        totalItems: 3,
        totalPages: 1,
      })),
    });
  }

  it("bảng xem trước hiện thẳng mật khẩu từ tệp, không có nút ẩn/hiện", async () => {
    installContainerWidth(1100);
    renderBatch(passwordPreviewDeps());

    const table = await screen.findByRole("table", { name: "Bảng xem trước dữ liệu cấp hàng loạt" });
    await within(table).findByText("student05@thi360.vn");

    expect(within(table).queryByText("Đã nhập, đạt quy tắc")).toBeNull();
    expect(within(table).getByText("weak123")).toBeInTheDocument();
    expect(within(table).getByText("Strong@2026")).toBeInTheDocument();
    expect(within(table).getByText("Để trống, hệ thống sinh")).toBeInTheDocument();
    expect(within(table).queryByRole("button", { name: /mật khẩu/i })).toBeNull();
  });

  it("màn hình hẹp (danh sách thẻ): hiện thẳng mật khẩu, không có nút ẩn/hiện", async () => {
    installContainerWidth(358);
    renderBatch(passwordPreviewDeps());

    const list = await screen.findByRole("list", { name: "Bảng xem trước dữ liệu cấp hàng loạt" });
    await within(list).findByText("student05@thi360.vn");
    expect(within(list).getByText("weak123")).toBeInTheDocument();
    expect(within(list).queryByRole("button", { name: /mật khẩu/i })).toBeNull();
  });

  it("giữ nguyên khoảng trắng khi hiện mật khẩu từ tệp Excel", async () => {
    installContainerWidth(1100);
    const spacedRow: ImportRow = {
      ...weakPasswordRow,
      id: "row-spaced",
      password: "  Weak  123 ",
    };
    renderBatch(
      makeDeps({
        getImportBatch: vi.fn(async () =>
          makeBatch({ totalRows: 1, validRows: 0, invalidRows: 1, canConfirm: false, hasErrors: true }),
        ),
        listImportBatchRows: vi.fn(async () => ({
          items: [spacedRow],
          page: 0,
          size: 20,
          totalItems: 1,
          totalPages: 1,
        })),
      }),
    );

    const table = await screen.findByRole("table", { name: "Bảng xem trước dữ liệu cấp hàng loạt" });
    await within(table).findByText("student05@thi360.vn");

    const revealed = within(table).getByText(
      (_, el) =>
        el?.tagName === "SPAN" &&
        el.childElementCount === 0 &&
        el.textContent === "  Weak  123 ",
    );
    expect(revealed).toHaveClass("whitespace-pre-wrap");
  });

  it("AC-1 & AC-7: đợt đang xử lý nghe admin.import-batch (60s healthy + signal refetch, 2s unhealthy); dừng nghe khi tới trạng thái cuối; 403 ẩn dữ liệu lô cũ", async () => {
    const hub = createControllableRealtimeHub("healthy");
    let state: "processing1" | "processing2" | "completed" | "403" = "processing1";
    const getBatchMock = vi.fn<BulkImportApiDeps["getImportBatch"]>(async () => {
      if (state === "403") throw new BulkImportApiError(403, "no permission", "FORBIDDEN");
      if (state === "completed") {
        return makeBatch({ status: "COMPLETED", totalRows: 4, validRows: 4, createdRows: 4, failedRows: 0 });
      }
      if (state === "processing2") {
        return makeBatch({ status: "PROCESSING", totalRows: 4, validRows: 4, createdRows: 3, failedRows: 0 });
      }
      return makeBatch({ status: "PROCESSING", totalRows: 4, validRows: 4, createdRows: 1, failedRows: 0 });
    });

    const { client } = renderWithProviders(
      <RealtimeProvider hub={hub}>
        <SessionProvider loadSession={async () => TEST_ADMIN_SESSION}>
          <BulkImportBatchView batchId={BATCH_ID} deps={makeDeps({ getImportBatch: getBatchMock })} />
        </SessionProvider>
      </RealtimeProvider>,
    );

    expect(await screen.findByText("1 / 4 dòng")).toBeInTheDocument();
    expect(hub.listenerCount("admin.import-batch")).toBe(1);

    const query = client
      .getQueryCache()
      .findAll({ queryKey: ["bulk-import", "detail", BATCH_ID] })
      .find((q) => q.observers.length > 0);
    const readInterval = () => {
      const fn = query?.observers[0]?.options.refetchInterval as
        | ((q: unknown) => number | false)
        | undefined;
      return fn?.(query);
    };
    expect(readInterval()).toBe(60_000);

    // Mất kênh -> chuyển về 2s
    act(() => {
      hub.setHealth("unhealthy");
    });
    expect(readInterval()).toBe(2_000);
    act(() => {
      hub.setHealth("healthy");
    });

    // Nhận tín hiệu admin.import-batch cho đúng batchId -> refetch ngay
    state = "processing2";
    act(() => {
      hub.emit("admin.import-batch", BATCH_ID);
    });
    expect(await screen.findByText("3 / 4 dòng")).toBeInTheDocument();

    // 403 trên đợt đang theo dõi -> ẩn ngay dữ liệu lô cũ
    state = "403";
    act(() => {
      hub.emit("admin.import-batch", BATCH_ID);
    });
    await waitFor(() => expect(screen.queryByText("3 / 4 dòng")).toBeNull());
    expect(screen.queryByText("students.xlsx")).toBeNull();

    // Hồi phục sang COMPLETED -> dừng đăng ký hub và bỏ qua tín hiệu đến muộn
    state = "completed";
    await act(async () => {
      await client.refetchQueries({ queryKey: ["bulk-import", "detail", BATCH_ID] });
    });
    expect(await screen.findByRole("heading", { level: 1, name: "students.xlsx" })).toBeInTheDocument();
    await waitFor(() => expect(hub.listenerCount("admin.import-batch")).toBe(0));

    const callsAtTerminal = getBatchMock.mock.calls.length;
    act(() => {
      hub.emit("admin.import-batch", BATCH_ID);
    });
    expect(getBatchMock).toHaveBeenCalledTimes(callsAtTerminal);
  });
});
