import { screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import Link from "next/link";
import { describe, expect, it, vi } from "vitest";
import { SessionProvider } from "@/features/session/session-provider";
import type { Session } from "@/features/session/types";
import enMessages from "@/messages/en.json";
import { renderWithProviders } from "@/test/render";
import {
  SupportHolidaysApiError,
  type SupportHolidayCalendar,
  type SupportHolidayOverview,
  type SupportHolidaysApiDeps,
} from "../api";
import { SupportHolidaysView } from "../holidays-view";

const routerPush = vi.fn();

vi.mock("next/navigation", () => ({
  usePathname: () => "/support/holidays",
  useSearchParams: () => new URLSearchParams(),
  useRouter: () => ({ push: routerPush, replace: vi.fn() }),
}));

const MANAGE_SESSION: Session = {
  id: "user-manage",
  username: "holiday_manager",
  fullName: "Quản lý lịch nghỉ",
  realm: "APP",
  access: "MANAGE",
  homeUrl: "http://localhost:3001",
  permissions: ["SUPPORT.MANAGE"],
};

const VIEW_ONLY_SESSION: Session = {
  id: "user-view",
  username: "support_viewer",
  fullName: "Nhân viên xem",
  realm: "APP",
  access: "MANAGE",
  homeUrl: "http://localhost:3001",
  permissions: ["SUPPORT.VIEW"],
};

const NO_PERM_SESSION: Session = {
  id: "user-none",
  username: "order_only",
  fullName: "Nhân viên đơn hàng",
  realm: "APP",
  access: "MANAGE",
  homeUrl: "http://localhost:3001",
  permissions: ["ORDER.VIEW"],
};

const PLATFORM_SESSION: Session = {
  id: "platform-1",
  username: "platform",
  fullName: "Quản trị nền tảng",
  realm: "MASTER",
  access: "MANAGE",
  homeUrl: "http://localhost:3001",
  permissions: [],
};

const UNCONFIGURED_OVERVIEW: SupportHolidayOverview = {
  currentYear: 2026,
  nextYear: 2027,
  currentYearConfigured: false,
  nextYearConfigured: false,
  years: [],
};

const CONFIGURED_OVERVIEW: SupportHolidayOverview = {
  currentYear: 2026,
  nextYear: 2027,
  currentYearConfigured: true,
  nextYearConfigured: true,
  years: [
    {
      year: 2026,
      source: "TB-SYNTH-2026/01",
      holidayCount: 1,
      version: 1,
      updatedAt: "2026-06-10T02:00:00Z",
      updatedByName: "holiday_manager",
    },
    {
      year: 2027,
      source: "TB-SYNTH-2027/01",
      holidayCount: 0,
      version: 1,
      updatedAt: "2026-06-10T02:00:00Z",
      updatedByName: "holiday_manager",
    },
  ],
};

function unconfiguredYear(year: number): SupportHolidayCalendar {
  return {
    year,
    configured: false,
    source: null,
    holidays: [],
    version: 0,
    updatedAt: null,
    updatedByName: null,
  };
}

function configuredYear2026(): SupportHolidayCalendar {
  return {
    year: 2026,
    configured: true,
    source: "TB-SYNTH-2026/01",
    holidays: ["2026-06-15"],
    version: 1,
    updatedAt: "2026-06-10T02:00:00Z",
    updatedByName: "holiday_manager",
  };
}

function createDeferred<T>() {
  let resolve!: (value: T) => void;
  const promise = new Promise<T>((res) => {
    resolve = res;
  });
  return { promise, resolve };
}

function makeDeps(overrides: Partial<SupportHolidaysApiDeps> = {}): SupportHolidaysApiDeps {
  return {
    getOverview: vi.fn(async () => UNCONFIGURED_OVERVIEW),
    getYear: vi.fn(async (year: number) => unconfiguredYear(year)),
    saveYear: vi.fn(async (year, input) => ({
      year,
      configured: true,
      source: input.source,
      holidays: input.holidays,
      version: input.version + 1,
      updatedAt: "2026-06-11T02:00:00Z",
      updatedByName: "holiday_manager",
    })),
    ...overrides,
  };
}

describe("Màn quản trị Ngày nghỉ lễ (red: UNI-3372)", () => {
  it("red: hiện trạng thái chưa khai và cảnh báo khi năm hiện tại hoặc năm sau chưa khai", async () => {
    const deps = makeDeps();
    renderWithProviders(
      <SessionProvider loadSession={async () => MANAGE_SESSION}>
        <SupportHolidaysView deps={deps} initialYear={2026} />
      </SessionProvider>,
    );

    expect(await screen.findByRole("heading", { name: "Ngày nghỉ lễ" })).toBeInTheDocument();
    expect(await screen.findByText(/Năm 2026 và 2027 chưa khai lịch nghỉ lễ/)).toBeInTheDocument();
    expect(screen.getByText("Chưa khai")).toBeInTheDocument();
  });

  it("red: người chỉ có SUPPORT.VIEW chỉ xem, quản trị nền tảng lưu được", async () => {
    const deps = makeDeps({
      getOverview: vi.fn(async () => CONFIGURED_OVERVIEW),
      getYear: vi.fn(async () => configuredYear2026()),
    });

    const viewOnly = renderWithProviders(
      <SessionProvider loadSession={async () => VIEW_ONLY_SESSION}>
        <SupportHolidaysView deps={deps} initialYear={2026} />
      </SessionProvider>,
    );

    expect(await screen.findByRole("heading", { name: "Ngày nghỉ lễ" })).toBeInTheDocument();
    expect((await screen.findAllByText("TB-SYNTH-2026/01")).length).toBeGreaterThanOrEqual(1);
    expect(screen.queryByRole("button", { name: "Lưu lịch năm 2026" })).toBeNull();
    viewOnly.unmount();

    const platform = renderWithProviders(
      <SessionProvider loadSession={async () => PLATFORM_SESSION}>
        <SupportHolidaysView deps={deps} initialYear={2026} />
      </SessionProvider>,
    );

    expect(await screen.findByRole("button", { name: "Lưu lịch năm 2026" })).toBeInTheDocument();
    platform.unmount();
  });

  it("red: 409 VERSION_CONFLICT báo lỗi và giữ nguyên dữ liệu người dùng đang sửa", async () => {
    const user = userEvent.setup();
    const deps = makeDeps({
      getOverview: vi.fn(async () => CONFIGURED_OVERVIEW),
      getYear: vi.fn(async () => configuredYear2026()),
      saveYear: vi.fn(async () => {
        throw new SupportHolidaysApiError(409, "conflict", "VERSION_CONFLICT");
      }),
    });

    renderWithProviders(
      <SessionProvider loadSession={async () => MANAGE_SESSION}>
        <SupportHolidaysView deps={deps} initialYear={2026} />
      </SessionProvider>,
    );

    const sourceInput = await screen.findByLabelText(/Số văn bản/);
    await user.clear(sourceInput);
    await user.type(sourceInput, "TB-SYNTH-2026/DRAFT");
    await user.click(screen.getByRole("button", { name: "Lưu lịch năm 2026" }));

    const alert = await screen.findByRole("alert");
    expect(alert).toHaveTextContent(/đã được người khác cập nhật/i);
    expect(sourceInput).toHaveValue("TB-SYNTH-2026/DRAFT");
  });

  it("red: đổi năm khi chưa lưu mở ConfirmDialog xác nhận bỏ thay đổi", async () => {
    const user = userEvent.setup();
    const deps = makeDeps({
      getOverview: vi.fn(async () => CONFIGURED_OVERVIEW),
      getYear: vi.fn(async (year: number) =>
        year === 2026 ? configuredYear2026() : unconfiguredYear(year),
      ),
    });

    renderWithProviders(
      <SessionProvider loadSession={async () => MANAGE_SESSION}>
        <SupportHolidaysView deps={deps} initialYear={2026} />
      </SessionProvider>,
    );

    const sourceInput = await screen.findByLabelText(/Số văn bản/);
    await user.clear(sourceInput);
    await user.type(sourceInput, "TB-SYNTH-2026/UNSAVED");

    await user.click(screen.getByRole("button", { name: "2027" }));
    const dialog = await screen.findByRole("dialog");
    expect(within(dialog).getByRole("heading", { name: /thay đổi chưa lưu/i })).toBeInTheDocument();

    await user.click(within(dialog).getByRole("button", { name: "Chuyển sang năm 2027" }));
    await waitFor(() => {
      expect(screen.getByText("Chưa khai")).toBeInTheDocument();
    });
  });

  it("thêm ngày, xoá ngày, kiểm trùng ngày, kiểm thiếu số văn bản và lưu cả năm", async () => {
    const user = userEvent.setup();
    const saveYear = vi.fn(async (year: number, input: { source: string; holidays: string[]; version: number }) => ({
      year,
      configured: true,
      source: input.source,
      holidays: input.holidays,
      version: input.version + 1,
      updatedAt: "2026-06-11T02:00:00Z",
      updatedByName: "holiday_manager",
    }));
    const deps = makeDeps({ saveYear });

    renderWithProviders(
      <SessionProvider loadSession={async () => MANAGE_SESSION}>
        <SupportHolidaysView deps={deps} initialYear={2026} />
      </SessionProvider>,
    );

    const saveBtn = await screen.findByRole("button", { name: "Lưu lịch năm 2026" });
    await user.click(saveBtn);
    expect(await screen.findByText("Vui lòng nhập số văn bản làm căn cứ.")).toBeInTheDocument();
    expect(saveYear).not.toHaveBeenCalled();

    const sourceInput = screen.getByLabelText(/Số văn bản/);
    await user.type(sourceInput, "TB-SYNTH-2026/NEW");

    const dateInput = screen.getByLabelText("Thêm ngày nghỉ lễ");
    await user.type(dateInput, "15/06/2026");
    await user.click(screen.getByRole("button", { name: "Thêm ngày" }));
    expect(await screen.findByText("15/06/2026")).toBeInTheDocument();

    await user.type(dateInput, "15/06/2026");
    await user.click(screen.getByRole("button", { name: "Thêm ngày" }));
    expect(await screen.findByText("Ngày 15/06/2026 đã có trong danh sách.")).toBeInTheDocument();

    await user.clear(dateInput);
    await user.type(dateInput, "18/06/2026");
    await user.click(screen.getByRole("button", { name: "Thêm ngày" }));
    expect(await screen.findByText("18/06/2026")).toBeInTheDocument();

    await user.click(screen.getByRole("button", { name: "Bỏ ngày 15/06/2026" }));
    expect(screen.queryByText("15/06/2026")).toBeNull();

    await user.click(screen.getByRole("button", { name: "Lưu lịch năm 2026" }));
    await waitFor(() => {
      expect(saveYear).toHaveBeenCalledWith(2026, {
        source: "TB-SYNTH-2026/NEW",
        holidays: ["2026-06-18"],
        version: 0,
      });
    });
  });

  it("thiếu quyền hiện ForbiddenView; lỗi tải cho thử lại; bản en không trộn tiếng Việt", async () => {
    const deps = makeDeps();
    const denied = renderWithProviders(
      <SessionProvider loadSession={async () => NO_PERM_SESSION}>
        <SupportHolidaysView deps={deps} initialYear={2026} />
      </SessionProvider>,
    );
    expect(await screen.findByText("Bạn không có quyền vào trang này")).toBeInTheDocument();
    expect(deps.getYear).not.toHaveBeenCalled();
    denied.unmount();

    const failingDeps = makeDeps({
      getYear: vi.fn(async () => {
        throw new SupportHolidaysApiError(500, "boom");
      }),
    });
    const failed = renderWithProviders(
      <SessionProvider loadSession={async () => MANAGE_SESSION}>
        <SupportHolidaysView deps={failingDeps} initialYear={2026} />
      </SessionProvider>,
    );
    expect(await screen.findByText("Chưa tải được lịch ngày nghỉ lễ")).toBeInTheDocument();
    failed.unmount();

    const enView = renderWithProviders(
      <SessionProvider loadSession={async () => MANAGE_SESSION}>
        <SupportHolidaysView deps={makeDeps({ getOverview: vi.fn(async () => CONFIGURED_OVERVIEW), getYear: vi.fn(async () => configuredYear2026()) })} initialYear={2026} />
      </SessionProvider>,
      { locale: "en", messages: enMessages },
    );
    expect(await screen.findByRole("heading", { name: "Public holidays" })).toBeInTheDocument();
    expect(await screen.findByRole("button", { name: "Save 2026 calendar" })).toBeInTheDocument();
    expect(enView.container.textContent).not.toMatch(/[àáảãạăằắẳẵặâầấẩẫậèéẻẽẹêềếểễệìíỉĩịòóỏõọôồốổỗộơờớởỡợùúủũụưừứửữựỳýỷỹỵđ]/i);
    enView.unmount();
  });

  it("red(R1-1): sửa ô ngày hợp lệ sang chuỗi sai không được thêm ngày cũ và ngày ngoài năm chỉ hiện một lỗi", async () => {
    const user = userEvent.setup();
    const deps = makeDeps({
      getOverview: vi.fn(async () => CONFIGURED_OVERVIEW),
      getYear: vi.fn(async () => ({
        ...configuredYear2026(),
        holidays: [],
      })),
    });

    renderWithProviders(
      <SessionProvider loadSession={async () => MANAGE_SESSION}>
        <SupportHolidaysView deps={deps} initialYear={2026} />
      </SessionProvider>,
    );

    const dateInput = await screen.findByLabelText("Thêm ngày nghỉ lễ");
    const addButton = screen.getByRole("button", { name: "Thêm ngày" });

    await user.type(dateInput, "15/06/2026");
    await user.keyboard("{Backspace}");
    await user.click(addButton);
    expect(screen.queryByText("15/06/2026")).toBeNull();
    expect(screen.getAllByRole("alert")).toHaveLength(1);

    await user.clear(dateInput);
    await user.type(dateInput, "15/06/2026");
    await user.keyboard("{Control>}a{/Control}31/06/2026");
    await user.click(addButton);
    expect(screen.queryByText("15/06/2026")).toBeNull();
    expect(screen.getAllByRole("alert")).toHaveLength(1);

    await user.clear(dateInput);
    await user.type(dateInput, "15/06/2027");
    await user.click(addButton);
    expect(screen.queryByText("15/06/2027")).toBeNull();
    expect(screen.getByText("Ngày nghỉ phải thuộc năm 2026.")).toBeInTheDocument();
    expect(screen.getAllByRole("alert")).toHaveLength(1);
  });

  it("red(R1-3): khóa chuyển năm khi đang lưu để không làm rò lỗi hay xoá nháp năm khác", async () => {
    const user = userEvent.setup();
    const pendingSave = createDeferred<SupportHolidayCalendar>();
    const deps = makeDeps({
      getOverview: vi.fn(async () => CONFIGURED_OVERVIEW),
      getYear: vi.fn(async (year: number) =>
        year === 2026 ? configuredYear2026() : unconfiguredYear(year),
      ),
      saveYear: vi.fn(() => pendingSave.promise),
    });

    renderWithProviders(
      <SessionProvider loadSession={async () => MANAGE_SESSION}>
        <SupportHolidaysView deps={deps} initialYear={2026} />
      </SessionProvider>,
    );

    const sourceInput = await screen.findByLabelText(/Số văn bản/);
    await user.clear(sourceInput);
    await user.type(sourceInput, "TB-SYNTH-2026/PENDING");
    await user.click(screen.getByRole("button", { name: "Lưu lịch năm 2026" }));

    await waitFor(() => {
      expect(deps.saveYear).toHaveBeenCalledTimes(1);
    });
    expect(screen.getByRole("button", { name: "2027" })).toBeDisabled();
    expect(screen.getByRole("combobox", { name: "Năm áp dụng" })).toBeDisabled();
    expect(screen.getByRole("button", { name: /2027.*TB-SYNTH-2027\/01/ })).toBeDisabled();

    pendingSave.resolve({
      ...configuredYear2026(),
      source: "TB-SYNTH-2026/PENDING",
      version: 2,
    });
    await waitFor(() => {
      expect(screen.getByRole("button", { name: "2027" })).toBeEnabled();
    });
  });

  it("bấm liên kết rời trang khi chưa lưu mở ConfirmDialog và điều hướng khi xác nhận", async () => {
    routerPush.mockClear();
    const user = userEvent.setup();
    const deps = makeDeps({
      getOverview: vi.fn(async () => CONFIGURED_OVERVIEW),
      getYear: vi.fn(async () => configuredYear2026()),
    });

    renderWithProviders(
      <SessionProvider loadSession={async () => MANAGE_SESSION}>
        <div>
          <Link href="/support">Về hàng chờ</Link>
          <SupportHolidaysView deps={deps} initialYear={2026} />
        </div>
      </SessionProvider>,
    );

    const sourceInput = await screen.findByLabelText(/Số văn bản/);
    await user.clear(sourceInput);
    await user.type(sourceInput, "TB-SYNTH-2026/LEAVE");

    await user.click(screen.getByRole("link", { name: "Về hàng chờ" }));
    const dialog = await screen.findByRole("dialog");
    expect(within(dialog).getByRole("heading", { name: "Rời khỏi trang?" })).toBeInTheDocument();
    expect(routerPush).not.toHaveBeenCalled();

    await user.click(within(dialog).getByRole("button", { name: "Rời khỏi trang" }));
    await waitFor(() => {
      expect(routerPush).toHaveBeenCalledWith("/support");
    });
  });

  it("sau lỗi 409 bấm Tải lại bản mới nhất mở ConfirmDialog và nạp lại dữ liệu máy chủ", async () => {
    const user = userEvent.setup();
    let getYearCalls = 0;
    const getYear = vi.fn(async () => {
      getYearCalls += 1;
      if (getYearCalls === 1) return configuredYear2026();
      return {
        ...configuredYear2026(),
        source: "TB-SYNTH-2026/LATEST",
        holidays: ["2026-06-15", "2026-06-22"],
        version: 2,
      };
    });
    const deps = makeDeps({
      getOverview: vi.fn(async () => CONFIGURED_OVERVIEW),
      getYear,
      saveYear: vi.fn(async () => {
        throw new SupportHolidaysApiError(409, "conflict", "VERSION_CONFLICT");
      }),
    });

    renderWithProviders(
      <SessionProvider loadSession={async () => MANAGE_SESSION}>
        <SupportHolidaysView deps={deps} initialYear={2026} />
      </SessionProvider>,
    );

    const sourceInput = await screen.findByLabelText(/Số văn bản/);
    await user.clear(sourceInput);
    await user.type(sourceInput, "TB-SYNTH-2026/STALE");
    await user.click(screen.getByRole("button", { name: "Lưu lịch năm 2026" }));

    const reloadButton = await screen.findByRole("button", { name: "Tải lại bản mới nhất" });
    await user.click(reloadButton);

    const dialog = await screen.findByRole("dialog");
    expect(within(dialog).getByRole("heading", { name: "Tải lại bản mới nhất?" })).toBeInTheDocument();
    await user.click(within(dialog).getByRole("button", { name: "Tải lại bản mới nhất" }));

    await waitFor(() => {
      expect(sourceInput).toHaveValue("TB-SYNTH-2026/LATEST");
    });
    expect(screen.getByText("22/06/2026")).toBeInTheDocument();
    expect(screen.getByText("Phiên bản v2")).toBeInTheDocument();
    expect(screen.queryByRole("alert")).toBeNull();
  });

  it("không hiện chấm thiếu năm trước khi overview tải xong và khoá nút Mở năm khi đang lưu", async () => {
    const user = userEvent.setup();
    const pendingOverview = createDeferred<SupportHolidayOverview>();
    const pendingSave = createDeferred<SupportHolidayCalendar>();
    const deps = makeDeps({
      getOverview: vi.fn(() => pendingOverview.promise),
      getYear: vi.fn(async () => unconfiguredYear(2026)),
      saveYear: vi.fn(() => pendingSave.promise),
    });

    renderWithProviders(
      <SessionProvider loadSession={async () => MANAGE_SESSION}>
        <SupportHolidaysView deps={deps} initialYear={2026} />
      </SessionProvider>,
    );

    const year2026Btn = await screen.findByRole("button", { name: "2026" });
    expect(year2026Btn.querySelector(".bg-warning")).toBeNull();

    pendingOverview.resolve(UNCONFIGURED_OVERVIEW);
    await waitFor(() => {
      expect(year2026Btn.querySelector(".bg-warning")).not.toBeNull();
    });

    const sourceInput = screen.getByLabelText(/Số văn bản/);
    await user.type(sourceInput, "TB-SYNTH-2026/OPEN");
    await user.click(screen.getByRole("button", { name: "Lưu lịch năm 2026" }));

    await waitFor(() => {
      expect(screen.getByRole("button", { name: "Mở năm 2027" })).toBeDisabled();
    });

    pendingSave.resolve({
      ...configuredYear2026(),
      source: "TB-SYNTH-2026/OPEN",
    });
  });
});
