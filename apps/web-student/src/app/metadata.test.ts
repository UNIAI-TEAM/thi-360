import { createTranslator } from "next-intl";
import { describe, expect, it, vi } from "vitest";
import { MOBILE_APP } from "@/lib/mobile-app";
import enMessages from "@/messages/en.json";
import viMessages from "@/messages/vi.json";

const state = vi.hoisted(() => ({ locale: "vi" as "vi" | "en" }));

vi.mock("next-intl/server", () => ({
  getLocale: async () => state.locale,
  getTranslations: async (namespace: string) =>
    createTranslator({
      locale: state.locale,
      messages: state.locale === "vi" ? viMessages : enMessages,
      namespace: namespace as "metadata",
    }),
}));
vi.mock("next/font/google", () => ({ Be_Vietnam_Pro: () => ({ variable: "--font-be-vietnam-pro" }) }));
vi.mock("next/headers", () => ({ cookies: async () => ({ get: () => undefined }) }));

describe("web-student tiêu đề trang", () => {
  it("layout gốc đặt mẫu '<tên trang> · thi360.vn'; các trang con chỉ trả tên trang, not-found tự ghép theo cùng mẫu", async () => {
    const layout = await (await import("./layout")).generateMetadata();
    expect(layout.title).toEqual({ default: "thi360.vn — Luyện thi trực tuyến", template: "%s · thi360.vn" });
    expect(layout.description).toBe(viMessages.metadata.description);
    expect(layout.description).not.toMatch(/HSA ?(và|and|·|&|,) ?QDA/);
    expect(layout.itunes).toEqual({ appId: MOBILE_APP.iosAppId });

    expect((await (await import("./login/page")).generateMetadata()).title).toBe("Đăng nhập");
    expect((await (await import("./change-password/page")).generateMetadata()).title).toBe("Đặt mật khẩu mới");
    expect((await (await import("./(student)/home/page")).generateMetadata()).title).toBe("Bài thi của tôi");
    expect((await (await import("./(student)/history/page")).generateMetadata()).title).toBe("Lịch sử luyện thi");
    expect((await (await import("./(student)/account/orders/page")).generateMetadata()).title).toBe("Đơn của tôi");
    expect((await (await import("./(student)/account/profile/page")).generateMetadata()).title).toBe("Hồ sơ");
    expect((await (await import("./account/orders/[code]/page")).generateMetadata()).title).toBe("Chi tiết đơn hàng");
    expect((await (await import("./checkout/[code]/page")).generateMetadata()).title).toBe("Xác nhận mua");
    expect((await (await import("./checkout/[code]/page")).generateMetadata()).itunes).toBeNull();
    expect((await (await import("./checkout/page")).generateMetadata()).itunes).toBeNull();
    expect((await (await import("./checkout/result/page")).generateMetadata()).title).toBe("Kết quả thanh toán");
    expect((await (await import("./checkout/result/page")).generateMetadata()).itunes).toBeNull();
    expect((await (await import("./checkout/result/app/page")).generateMetadata()).title).toBe("Kết quả thanh toán");
    expect((await (await import("./checkout/result/app/page")).generateMetadata()).itunes).toBeNull();
    expect((await (await import("./cart/page")).generateMetadata()).itunes).toBeNull();
    expect((await (await import("./attempts/[id]/page")).generateMetadata()).itunes).toBeNull();
    expect((await (await import("./prepare/[entitlementId]/page")).generateMetadata()).itunes).toBeNull();
    expect((await (await import("./dieu-khoan-giao-dich-chung/page")).generateMetadata()).title).toBe(
      "Điều kiện giao dịch chung",
    );
    expect((await (await import("./chinh-sach-bao-mat-thong-tin/page")).generateMetadata()).title).toBe(
      "Chính sách bảo mật thông tin",
    );
    expect((await (await import("./forbidden/page")).generateMetadata()).title).toBe(
      "Bạn không có quyền vào trang này",
    );
    expect((await (await import("./not-found")).generateMetadata()).title).toBe("Không tìm thấy trang · thi360.vn");
  }, 30_000);

  it("bản tiếng Anh dùng cùng mẫu", async () => {
    state.locale = "en";
    try {
      const layout = await (await import("./layout")).generateMetadata();
      expect(layout.title).toMatchObject({ template: "%s · thi360.vn" });
      expect(layout.description).toBe(enMessages.metadata.description);
      expect(layout.description).not.toMatch(/HSA ?(và|and|·|&|,) ?QDA/);
      expect((await (await import("./(student)/home/page")).generateMetadata()).title).toBe("My exams");
      expect((await (await import("./(student)/history/page")).generateMetadata()).title).toBe("Practice history");
      expect((await (await import("./(student)/account/orders/page")).generateMetadata()).title).toBe("My orders");
      expect((await (await import("./(student)/account/profile/page")).generateMetadata()).title).toBe("Profile");
      expect((await (await import("./account/orders/[code]/page")).generateMetadata()).title).toBe("Order details");
      expect((await (await import("./checkout/[code]/page")).generateMetadata()).title).toBe("Confirm purchase");
      expect((await (await import("./checkout/result/page")).generateMetadata()).title).toBe("Payment result");
      expect((await (await import("./checkout/result/app/page")).generateMetadata()).title).toBe("Payment result");
      expect((await (await import("./dieu-khoan-giao-dich-chung/page")).generateMetadata()).title).toBe(
        "General transaction terms",
      );
      expect((await (await import("./chinh-sach-bao-mat-thong-tin/page")).generateMetadata()).title).toBe(
        "Information privacy policy",
      );
      expect((await (await import("./not-found")).generateMetadata()).title).toBe(
        `${enMessages.notFound.title} · thi360.vn`,
      );
    } finally {
      state.locale = "vi";
    }
  });
});
