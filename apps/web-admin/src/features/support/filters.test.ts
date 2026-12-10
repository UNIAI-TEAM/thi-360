import { describe, expect, it } from "vitest";
import { cleanFilter, queueQuery, vietnamDate, vietnamDay } from "./filters";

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

describe("cleanFilter and queueQuery", () => {
  it("forwards trimmed q search alongside legacy code and drops unknown params", () => {
    const cleaned = cleanFilter(new URLSearchParams("q=  Nguyễn Văn An  &unknown=1&state=NEW"));
    expect(cleaned.toString()).toBe("q=Nguy%E1%BB%85n+V%C4%83n+An&state=NEW");
    expect(queueQuery(cleaned)).toMatchObject({
      filterVersion: 1,
      size: 20,
      q: "Nguyễn Văn An",
      state: "NEW",
    });

    const legacy = cleanFilter(new URLSearchParams("code=01a25e58&unassigned=1&oldestFirst=1"));
    expect(queueQuery(legacy)).toMatchObject({
      filterVersion: 1,
      code: "01a25e58",
      unassigned: true,
      oldestFirst: true,
    });
  });
});
