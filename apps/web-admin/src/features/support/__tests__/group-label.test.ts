import { describe, expect, it } from "vitest";
import { groupLabel, groupSearchText, groupSecondaryLabel } from "../group-label";

describe("groupLabel", () => {
  it("picks Vietnamese or English name according to locale across DTO field conventions", () => {
    expect(groupLabel({ nameVi: "Hỗ trợ thanh toán", nameEn: "Payment support" }, "vi")).toBe(
      "Hỗ trợ thanh toán",
    );
    expect(groupLabel({ nameVi: "Hỗ trợ thanh toán", nameEn: "Payment support" }, "en")).toBe(
      "Payment support",
    );
    expect(groupLabel({ queueNameVi: "Tiếp nhận chung", queueNameEn: "General intake" }, "en-US")).toBe(
      "General intake",
    );
    expect(groupLabel({ groupNameVi: "Hỗ trợ thanh toán", groupNameEn: "Payment support" }, "vi-VN")).toBe(
      "Hỗ trợ thanh toán",
    );
  });

  it("falls back to the other language or fallback text and never outputs a UUID", () => {
    expect(groupLabel({ nameVi: "Chỉ có tiếng Việt", nameEn: "   " }, "en")).toBe("Chỉ có tiếng Việt");
    expect(groupLabel({ nameVi: null, nameEn: "English only" }, "vi")).toBe("English only");
    expect(
      groupLabel(
        {
          nameVi: "d15691d1-54c0-42b9-a3e8-dc44167a0d95",
          nameEn: "d15691d1-54c0-42b9-a3e8-dc44167a0d95",
        },
        "vi",
        "Chưa xác định",
      ),
    ).toBe("Chưa xác định");
    expect(groupLabel(null, "vi", "Chưa xác định")).toBe("Chưa xác định");
  });

  it("provides secondary label and combined search text for both languages", () => {
    const ref = { nameVi: "Hỗ trợ thanh toán", nameEn: "Payment support" };
    expect(groupSecondaryLabel(ref, "vi")).toBe("Payment support");
    expect(groupSecondaryLabel(ref, "en")).toBe("Hỗ trợ thanh toán");
    expect(groupSecondaryLabel({ nameVi: "Hỗ trợ", nameEn: "Hỗ trợ" }, "vi")).toBeNull();
    expect(groupSearchText(ref)).toBe("Hỗ trợ thanh toán Payment support");
  });
});
