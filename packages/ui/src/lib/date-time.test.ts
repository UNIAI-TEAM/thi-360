import { afterEach, describe, expect, it, vi } from "vitest";
import {
  formatDate,
  formatDateTime,
  formatDateTimeWithSeconds,
  formatDayMonth,
  formatDisplayDateFromIso,
  formatDisplayDateTimeFromLocal,
  formatTime,
  getVietnamNowLocal,
  getVietnamTodayIso,
  isValidIsoDate,
  isoToVietnamDateTimeLocal,
  parseDisplayDateTimeToLocal,
  parseDisplayDateToIso,
  parseIsoDate,
  parseVietnamDateTimeLocalMs,
  shiftIsoDate,
  vietnamDateTimeLocalToIso,
  vnDateNextDayStartToIso,
  vnDateStartToIso,
} from "./date-time";

describe("date-time utilities", () => {
  afterEach(() => {
    vi.restoreAllMocks();
  });

  it("định dạng dd/MM/yyyy và dd/MM/yyyy HH:mm[:ss] theo giờ Việt Nam kể cả qua nửa đêm", () => {
    // 2026-11-20T17:05:09Z = 21/11/2026 00:05:09 giờ Việt Nam (UTC+7).
    const midnightVn = "2026-11-20T17:05:09Z";
    expect(formatDate(midnightVn)).toBe("21/11/2026");
    expect(formatDateTime(midnightVn)).toBe("21/11/2026 00:05");
    expect(formatDateTimeWithSeconds(midnightVn)).toBe("21/11/2026 00:05:09");
    expect(formatTime(midnightVn)).toBe("00:05");
    expect(formatTime(midnightVn, { includeSeconds: true })).toBe("00:05:09");
    expect(formatDayMonth(midnightVn)).toBe("21/11");

    // 2026-12-01T00:00:00Z = 01/12/2026 07:00:00 giờ Việt Nam.
    expect(formatDate("2026-12-01T00:00:00Z")).toBe("01/12/2026");
    expect(formatDateTime("2026-12-01T00:00:00Z")).toBe("01/12/2026 07:00");
  });

  it("định dạng chuỗi ngày lịch yyyy-mm-dd trực tiếp không bị lệch múi giờ và chặn ngày ảo", () => {
    expect(formatDate("2026-12-01")).toBe("01/12/2026");
    expect(formatDate("2024-02-29")).toBe("29/02/2024");
    expect(formatDate("2026-02-29")).toBe("");
    expect(formatDate("2026-02-31", { fallback: "—" })).toBe("—");
    expect(formatDate(undefined, { fallback: "—" })).toBe("—");
    expect(formatDateTime("not-a-date", { fallback: "—" })).toBe("—");
    expect(formatDayMonth("2026-12-01")).toBe("01/12");
  });

  it("trả cùng kết quả dd/MM/yyyy bất kể máy người dùng đặt locale en-US hay vi-VN", () => {
    const originalDtf = Intl.DateTimeFormat;
    for (const systemLocale of ["en-US", "vi-VN"] as const) {
      vi.spyOn(Intl, "DateTimeFormat").mockImplementation(function MockDtf(
        locales?: Intl.LocalesArgument,
        options?: Intl.DateTimeFormatOptions,
      ) {
        return new originalDtf(locales ?? systemLocale, options);
      } as unknown as typeof Intl.DateTimeFormat);

      const sample = "2026-12-01T08:30:45Z"; // 01/12/2026 15:30:45 UTC+7
      expect(formatDate(sample)).toBe("01/12/2026");
      expect(formatDate("2026-12-01")).toBe("01/12/2026");
      expect(formatDateTime(sample)).toBe("01/12/2026 15:30");
      expect(formatDateTimeWithSeconds(sample)).toBe("01/12/2026 15:30:45");
      expect(formatTime(sample)).toBe("15:30");
      vi.restoreAllMocks();
    }
  });

  it("chuyển đổi qua lại giữa chuỗi người dùng nhập dd/mm/yyyy [HH:mm] và ISO/local", () => {
    expect(formatDisplayDateFromIso("2026-12-01")).toBe("01/12/2026");
    expect(formatDisplayDateFromIso("2026-02-31")).toBe("");

    expect(parseDisplayDateToIso("01/12/2026")).toBe("2026-12-01");
    expect(parseDisplayDateToIso("5/3/2026")).toBe("2026-03-05");
    expect(parseDisplayDateToIso("29/02/2024")).toBe("2024-02-29");
    expect(parseDisplayDateToIso("29/02/2026")).toBeNull();
    expect(parseDisplayDateToIso("31/02/2026")).toBeNull();
    expect(parseDisplayDateToIso("2026-12-01")).toBeNull();
    expect(parseDisplayDateToIso("13/13/2026")).toBeNull();

    expect(formatDisplayDateTimeFromLocal("2026-11-20T08:05")).toBe("20/11/2026 08:05");
    expect(parseDisplayDateTimeToLocal("20/11/2026 08:05")).toBe("2026-11-20T08:05");
    expect(parseDisplayDateTimeToLocal("20/11/2026 00:00")).toBe("2026-11-20T00:00");
    expect(parseDisplayDateTimeToLocal("20/11/2026 23:59")).toBe("2026-11-20T23:59");
    expect(parseDisplayDateTimeToLocal("20/11/2026 24:00")).toBeNull();
    expect(parseDisplayDateTimeToLocal("31/02/2026 10:00")).toBeNull();
    expect(parseDisplayDateTimeToLocal("2026-11-20T08:05")).toBeNull();
  });

  it("chuyển đổi ISO UTC <-> giờ Việt Nam và dịch ngày chính xác qua đầu tháng/năm", () => {
    expect(isoToVietnamDateTimeLocal("2026-11-20T01:00:00.000Z")).toBe("2026-11-20T08:00");
    expect(isoToVietnamDateTimeLocal("2026-11-20T17:15:00.000Z")).toBe("2026-11-21T00:15");
    expect(isoToVietnamDateTimeLocal(null)).toBe("");
    expect(isoToVietnamDateTimeLocal("bad")).toBe("");

    expect(vietnamDateTimeLocalToIso("2026-11-20T08:00")).toBe("2026-11-20T01:00:00.000Z");
    expect(vietnamDateTimeLocalToIso("2026-11-20T02:15")).toBe("2026-11-19T19:15:00.000Z");
    expect(vietnamDateTimeLocalToIso("2026-11-20T08:00:45.250")).toBe("2026-11-20T01:00:45.250Z");
    expect(vietnamDateTimeLocalToIso("2026-02-29T10:00")).toBeNull();
    expect(parseVietnamDateTimeLocalMs("2026-11-20T08:00")).toBe(Date.parse("2026-11-20T01:00:00.000Z"));

    expect(getVietnamTodayIso(new Date("2026-12-01T17:30:00Z"))).toBe("2026-12-02");
    expect(getVietnamNowLocal(new Date("2026-12-01T17:30:00Z"))).toBe("2026-12-02T00:30");
    expect(shiftIsoDate("2026-03-03", -6)).toBe("2026-02-25");
    expect(shiftIsoDate("2026-01-03", -6)).toBe("2025-12-28");
    expect(parseIsoDate("2026-12-01")).toEqual({ year: 2026, month: 12, day: 1 });
    expect(isValidIsoDate("2026-02-29")).toBe(false);

    expect(vnDateStartToIso("2026-12-01")).toBe("2026-11-30T17:00:00.000Z");
    expect(vnDateNextDayStartToIso("2026-12-01")).toBe("2026-12-01T17:00:00.000Z");
  });
});
