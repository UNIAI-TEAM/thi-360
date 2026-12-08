import { describe, expect, it } from "vitest";
import { vietnamDate, vietnamDay } from "./filters";

describe("vietnamDay", () => {
  it("chuyển ngày sang mốc đầu/cuối ngày giờ Việt Nam", () => {
    expect(vietnamDay("2026-12-01", false)).toBe("2026-11-30T17:00:00.000Z");
    expect(vietnamDay("2026-12-01", true)).toBe("2026-12-01T17:00:00.000Z");
  });

  it("từ chối ngày không có thật thay vì dồn sang tháng sau", () => {
    expect(vietnamDay("2026-02-31", false)).toBeNull();
    expect(vietnamDay("2026-13-01", false)).toBeNull();
  });
});

describe("vietnamDate", () => {
  it("lấy ngày theo giờ Việt Nam từ mốc ISO, giữ nguyên chuỗi ngày", () => {
    expect(vietnamDate("2026-01-01T18:00:00Z")).toBe("2026-01-02");
    expect(vietnamDate("2026-01-02")).toBe("2026-01-02");
    expect(vietnamDate("không phải ngày")).toBe("");
  });
});
