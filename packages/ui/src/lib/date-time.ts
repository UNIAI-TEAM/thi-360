export const VIETNAM_TIME_ZONE = "Asia/Ho_Chi_Minh" as const;

const VN_OFFSET_MS = 7 * 60 * 60 * 1000;
const ISO_DATE_RE = /^(\d{4})-(\d{2})-(\d{2})$/;
const DISPLAY_DATE_RE = /^(\d{1,2})\/(\d{1,2})\/(\d{4})$/;
const LOCAL_DATE_TIME_RE =
  /^(\d{4})-(\d{2})-(\d{2})T(\d{2}):(\d{2})(?::(\d{2})(?:\.(\d{1,3}))?)?$/;
const DISPLAY_DATE_TIME_RE = /^(\d{1,2})\/(\d{1,2})\/(\d{4})\s+(\d{1,2}):(\d{2})$/;

export type DateInput = Date | string | number | null | undefined;

export interface FormatDateOptions {
  timeZone?: string;
  fallback?: string;
}

export interface FormatTimeOptions extends FormatDateOptions {
  includeSeconds?: boolean;
}

export interface CalendarDateParts {
  year: number;
  month: number;
  day: number;
}

interface ResolvedDateTimeParts {
  day: string;
  month: string;
  year: string;
  hour: string;
  minute: string;
  second: string;
}

const partsFormatterCache = new Map<string, Intl.DateTimeFormat>();

function getPartsFormatter(timeZone: string): Intl.DateTimeFormat {
  let formatter = partsFormatterCache.get(timeZone);
  if (!formatter) {
    formatter = new Intl.DateTimeFormat("en-GB", {
      calendar: "gregory",
      numberingSystem: "latn",
      timeZone,
      day: "2-digit",
      month: "2-digit",
      year: "numeric",
      hour: "2-digit",
      minute: "2-digit",
      second: "2-digit",
      hourCycle: "h23",
    });
    partsFormatterCache.set(timeZone, formatter);
  }
  return formatter;
}

function pad2(n: number): string {
  return String(n).padStart(2, "0");
}

function pad4(n: number): string {
  return String(n).padStart(4, "0");
}

function isValidCalendarDate(year: number, month: number, day: number): boolean {
  if (
    !Number.isInteger(year) ||
    !Number.isInteger(month) ||
    !Number.isInteger(day) ||
    year < 1000 ||
    year > 9999 ||
    month < 1 ||
    month > 12 ||
    day < 1 ||
    day > 31
  ) {
    return false;
  }
  const check = new Date(Date.UTC(year, month - 1, day));
  return (
    !Number.isNaN(check.getTime()) &&
    check.getUTCFullYear() === year &&
    check.getUTCMonth() === month - 1 &&
    check.getUTCDate() === day
  );
}

function toValidDate(value: DateInput): Date | null {
  if (value === null || value === undefined || value === "") return null;
  const date = value instanceof Date ? value : new Date(value);
  return Number.isFinite(date.getTime()) ? date : null;
}

function extractDateTimeParts(date: Date, timeZone: string): ResolvedDateTimeParts {
  const parts = getPartsFormatter(timeZone).formatToParts(date);
  let day = "00";
  let month = "00";
  let year = "0000";
  let hour = "00";
  let minute = "00";
  let second = "00";
  for (const part of parts) {
    switch (part.type) {
      case "day":
        day = part.value;
        break;
      case "month":
        month = part.value;
        break;
      case "year":
        year = part.value;
        break;
      case "hour":
        hour = part.value === "24" ? "00" : part.value;
        break;
      case "minute":
        minute = part.value;
        break;
      case "second":
        second = part.value;
        break;
    }
  }
  return { day, month, year, hour, minute, second };
}

/** Phân tích chuỗi ngày ISO `yyyy-mm-dd` và kiểm tra tính hợp lệ theo lịch Gregory. */
export function parseIsoDate(isoDate: string): CalendarDateParts | null {
  const match = ISO_DATE_RE.exec(isoDate.trim());
  if (!match) return null;
  const year = Number(match[1]);
  const month = Number(match[2]);
  const day = Number(match[3]);
  if (!isValidCalendarDate(year, month, day)) return null;
  return { year, month, day };
}

export function isValidIsoDate(isoDate: string): boolean {
  return parseIsoDate(isoDate) !== null;
}

/** Tạo chuỗi `yyyy-mm-dd` từ năm/tháng/ngày đã hợp lệ. */
export function toIsoDate(year: number, month: number, day: number): string {
  return `${pad4(year)}-${pad2(month)}-${pad2(day)}`;
}

/** Lấy ngày hôm nay dạng `yyyy-mm-dd` theo múi giờ Việt Nam (`Asia/Ho_Chi_Minh`). */
export function getVietnamTodayIso(now: Date = new Date()): string {
  const parts = extractDateTimeParts(now, VIETNAM_TIME_ZONE);
  return `${parts.year}-${parts.month}-${parts.day}`;
}

/** Lấy ngày giờ hiện tại dạng `yyyy-mm-ddTHH:mm` theo múi giờ Việt Nam (`Asia/Ho_Chi_Minh`). */
export function getVietnamNowLocal(now: Date = new Date()): string {
  const parts = extractDateTimeParts(now, VIETNAM_TIME_ZONE);
  return `${parts.year}-${parts.month}-${parts.day}T${parts.hour}:${parts.minute}`;
}

/** Dịch một chuỗi ngày ISO `yyyy-mm-dd` đi `offsetDays` ngày (không phụ thuộc múi giờ máy). */
export function shiftIsoDate(isoDate: string, offsetDays: number): string {
  const parsed = parseIsoDate(isoDate);
  if (!parsed) return isoDate;
  const shifted = new Date(Date.UTC(parsed.year, parsed.month - 1, parsed.day + offsetDays));
  return toIsoDate(shifted.getUTCFullYear(), shifted.getUTCMonth() + 1, shifted.getUTCDate());
}

/** Định dạng ngày chuẩn `dd/MM/yyyy` theo múi giờ Việt Nam (không phụ thuộc ngôn ngữ/vùng máy khách). */
export function formatDate(value: DateInput, options?: FormatDateOptions): string {
  const fallback = options?.fallback ?? "";
  if (value === null || value === undefined || value === "") return fallback;
  if (typeof value === "string") {
    const trimmed = value.trim();
    if (ISO_DATE_RE.test(trimmed)) {
      const parsed = parseIsoDate(trimmed);
      return parsed ? `${pad2(parsed.day)}/${pad2(parsed.month)}/${pad4(parsed.year)}` : fallback;
    }
  }
  const date = toValidDate(value);
  if (!date) return fallback;
  const parts = extractDateTimeParts(date, options?.timeZone ?? VIETNAM_TIME_ZONE);
  return `${parts.day}/${parts.month}/${parts.year}`;
}

/** Định dạng ngày giờ chuẩn `dd/MM/yyyy HH:mm` (24 giờ) theo múi giờ Việt Nam. */
export function formatDateTime(value: DateInput, options?: FormatDateOptions): string {
  const fallback = options?.fallback ?? "";
  const date = toValidDate(value);
  if (!date) return fallback;
  const parts = extractDateTimeParts(date, options?.timeZone ?? VIETNAM_TIME_ZONE);
  return `${parts.day}/${parts.month}/${parts.year} ${parts.hour}:${parts.minute}`;
}

/** Định dạng ngày giờ có giây chuẩn `dd/MM/yyyy HH:mm:ss` (24 giờ) theo múi giờ Việt Nam. */
export function formatDateTimeWithSeconds(value: DateInput, options?: FormatDateOptions): string {
  const fallback = options?.fallback ?? "";
  const date = toValidDate(value);
  if (!date) return fallback;
  const parts = extractDateTimeParts(date, options?.timeZone ?? VIETNAM_TIME_ZONE);
  return `${parts.day}/${parts.month}/${parts.year} ${parts.hour}:${parts.minute}:${parts.second}`;
}

/** Định dạng chỉ giờ `HH:mm` (hoặc `HH:mm:ss` khi `includeSeconds: true`) theo múi giờ Việt Nam. */
export function formatTime(value: DateInput, options?: FormatTimeOptions): string {
  const fallback = options?.fallback ?? "";
  const date = toValidDate(value);
  if (!date) return fallback;
  const parts = extractDateTimeParts(date, options?.timeZone ?? VIETNAM_TIME_ZONE);
  return options?.includeSeconds
    ? `${parts.hour}:${parts.minute}:${parts.second}`
    : `${parts.hour}:${parts.minute}`;
}

/** Định dạng ngắn `dd/MM` (dùng cho nhãn trục biểu đồ nếu cần). */
export function formatDayMonth(value: DateInput, options?: FormatDateOptions): string {
  const fallback = options?.fallback ?? "";
  if (value === null || value === undefined || value === "") return fallback;
  if (typeof value === "string") {
    const trimmed = value.trim();
    if (ISO_DATE_RE.test(trimmed)) {
      const parsed = parseIsoDate(trimmed);
      return parsed ? `${pad2(parsed.day)}/${pad2(parsed.month)}` : fallback;
    }
  }
  const date = toValidDate(value);
  if (!date) return fallback;
  const parts = extractDateTimeParts(date, options?.timeZone ?? VIETNAM_TIME_ZONE);
  return `${parts.day}/${parts.month}`;
}

/** Chuyển chuỗi `yyyy-mm-dd` sang chuỗi hiển thị `dd/MM/yyyy` cho ô nhập ngày. */
export function formatDisplayDateFromIso(isoDate: string | null | undefined): string {
  if (!isoDate) return "";
  const parsed = parseIsoDate(isoDate);
  if (!parsed) return "";
  return `${pad2(parsed.day)}/${pad2(parsed.month)}/${pad4(parsed.year)}`;
}

/** Phân tích chuỗi người dùng nhập `dd/mm/yyyy` (hoặc `d/m/yyyy`) sang `yyyy-mm-dd`. */
export function parseDisplayDateToIso(display: string): string | null {
  const match = DISPLAY_DATE_RE.exec(display.trim());
  if (!match) return null;
  const day = Number(match[1]);
  const month = Number(match[2]);
  const year = Number(match[3]);
  if (!isValidCalendarDate(year, month, day)) return null;
  return toIsoDate(year, month, day);
}

/** Chuyển mốc ISO-8601 sang giá trị giờ Việt Nam `yyyy-mm-ddTHH:mm`. */
export function isoToVietnamDateTimeLocal(iso: string | null | undefined): string {
  if (!iso) return "";
  const ms = Date.parse(iso);
  if (Number.isNaN(ms)) return "";
  const shifted = new Date(ms + VN_OFFSET_MS);
  return `${pad4(shifted.getUTCFullYear())}-${pad2(shifted.getUTCMonth() + 1)}-${pad2(shifted.getUTCDate())}T${pad2(shifted.getUTCHours())}:${pad2(shifted.getUTCMinutes())}`;
}

/** Chuyển giá trị giờ Việt Nam `yyyy-mm-ddTHH:mm[:ss[.SSS]]` sang mốc ISO-8601 UTC. */
export function vietnamDateTimeLocalToIso(localValue: string): string | null {
  const trimmed = localValue.trim();
  const match = LOCAL_DATE_TIME_RE.exec(trimmed);
  if (!match) return null;
  const year = Number(match[1]);
  const month = Number(match[2]);
  const day = Number(match[3]);
  const hour = Number(match[4]);
  const minute = Number(match[5]);
  const second = match[6] ? Number(match[6]) : 0;
  const ms = match[7] ? Number(match[7].padEnd(3, "0")) : 0;
  if (
    !isValidCalendarDate(year, month, day) ||
    hour < 0 ||
    hour > 23 ||
    minute < 0 ||
    minute > 59 ||
    second < 0 ||
    second > 59
  ) {
    return null;
  }
  const check = new Date(Date.UTC(year, month - 1, day, hour, minute, second, ms));
  if (
    Number.isNaN(check.getTime()) ||
    check.getUTCFullYear() !== year ||
    check.getUTCMonth() !== month - 1 ||
    check.getUTCDate() !== day ||
    check.getUTCHours() !== hour ||
    check.getUTCMinutes() !== minute ||
    check.getUTCSeconds() !== second ||
    check.getUTCMilliseconds() !== ms
  ) {
    return null;
  }
  const date = new Date(check.getTime() - VN_OFFSET_MS);
  return Number.isNaN(date.getTime()) ? null : date.toISOString();
}

export function parseVietnamDateTimeLocalMs(localValue: string): number | null {
  const iso = vietnamDateTimeLocalToIso(localValue);
  if (!iso) return null;
  const ms = Date.parse(iso);
  return Number.isNaN(ms) ? null : ms;
}

/** Chuyển giá trị `yyyy-mm-ddTHH:mm` sang chuỗi hiển thị `dd/MM/yyyy HH:mm` cho ô nhập ngày-giờ. */
export function formatDisplayDateTimeFromLocal(localValue: string | null | undefined): string {
  if (!localValue) return "";
  const match = LOCAL_DATE_TIME_RE.exec(localValue.trim());
  if (!match) return "";
  const year = Number(match[1]);
  const month = Number(match[2]);
  const day = Number(match[3]);
  const hour = Number(match[4]);
  const minute = Number(match[5]);
  if (!isValidCalendarDate(year, month, day) || hour < 0 || hour > 23 || minute < 0 || minute > 59) {
    return "";
  }
  return `${pad2(day)}/${pad2(month)}/${pad4(year)} ${pad2(hour)}:${pad2(minute)}`;
}

/** Phân tích chuỗi người dùng nhập `dd/mm/yyyy HH:mm` (24 giờ) sang `yyyy-mm-ddTHH:mm`. */
export function parseDisplayDateTimeToLocal(display: string): string | null {
  const match = DISPLAY_DATE_TIME_RE.exec(display.trim());
  if (!match) return null;
  const day = Number(match[1]);
  const month = Number(match[2]);
  const year = Number(match[3]);
  const hour = Number(match[4]);
  const minute = Number(match[5]);
  if (!isValidCalendarDate(year, month, day) || hour < 0 || hour > 23 || minute < 0 || minute > 59) {
    return null;
  }
  return `${toIsoDate(year, month, day)}T${pad2(hour)}:${pad2(minute)}`;
}

/** Đầu ngày `00:00:00.000+07:00` của ngày lịch Việt Nam `yyyy-mm-dd` ở dạng ISO UTC. */
export function vnDateStartToIso(isoDate: string): string | undefined {
  const parsed = parseIsoDate(isoDate);
  if (!parsed) return undefined;
  const utcMs = Date.UTC(parsed.year, parsed.month - 1, parsed.day, 0, 0, 0, 0) - VN_OFFSET_MS;
  return new Date(utcMs).toISOString();
}

/** Đầu ngày kế tiếp `00:00:00.000+07:00` (cận trên mở) của ngày lịch Việt Nam `yyyy-mm-dd` ở dạng ISO UTC. */
export function vnDateNextDayStartToIso(isoDate: string): string | undefined {
  const parsed = parseIsoDate(isoDate);
  if (!parsed) return undefined;
  const utcMs = Date.UTC(parsed.year, parsed.month - 1, parsed.day + 1, 0, 0, 0, 0) - VN_OFFSET_MS;
  return new Date(utcMs).toISOString();
}
