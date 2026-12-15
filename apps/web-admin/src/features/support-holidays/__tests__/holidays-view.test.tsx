import { screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { describe, expect, it, vi } from "vitest";
import { SessionProvider } from "@/features/session/session-provider";
import type { Session } from "@/features/session/types";
import { renderWithProviders } from "@/test/render";
import {
  SupportHolidaysApiError,
  type SupportHolidayCalendar,
  type SupportHolidayOverview,
  type SupportHolidaysApiDeps,
} from "../api";
import { SupportHolidaysView } from "../holidays-view";

vi.mock("next/navigation", () => ({
  usePathname: () => "/support/holidays",
  useSearchParams: () => new URLSearchParams(),
  useRouter: () => ({ push: vi.fn(), replace: vi.fn() }),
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
    expect(await screen.findByText("TB-SYNTH-2026/01")).toBeInTheDocument();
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
    const dialog = await screen.findByRole("alertdialog").catch(() => screen.findByRole("dialog"));
    expect(within(dialog).getByText(/thay đổi chưa lưu/i)).toBeInTheDocument();
  });
});
