import { screen } from "@testing-library/react";
import { describe, expect, it } from "vitest";
import { SITE_CONTACT } from "@/lib/contact";
import { MOBILE_APP } from "@/lib/mobile-app";
import { coarseTextHitArea } from "@/lib/styles";
import enMessages from "@/messages/en.json";
import { renderWithProviders } from "@/test/render";
import { PublicFooter } from "./public-footer";
import styles from "./public-footer.module.css";

describe("PublicFooter", () => {
  it("renders web logo, company details, info and policy columns, legal links and copyright bar in Vietnamese without dead social links", () => {
    renderWithProviders(<PublicFooter variant="landing" />);

    expect(screen.getByRole("img", { name: "Thi360" })).toHaveAttribute("viewBox", "0 0 1946 490");
    expect(screen.getByText("CÔNG TY CỔ PHẦN ĐẦU TƯ VÀ PHÁT TRIỂN GIÁO DỤC HSA")).toBeInTheDocument();
    expect(screen.getByText(/0109600534/)).toBeInTheDocument();
    expect(screen.getByRole("link", { name: "hsaeducation.jsc@gmail.com" })).toHaveAttribute(
      "href",
      "mailto:hsaeducation.jsc@gmail.com",
    );
    expect(screen.getByRole("link", { name: "0988.371.194" })).toHaveAttribute("href", "tel:0988371194");

    expect(screen.queryByRole("heading", { name: "DANH MỤC" })).not.toBeInTheDocument();
    expect(screen.getByRole("heading", { name: "THÔNG TIN" })).toBeInTheDocument();
    expect(screen.getByRole("heading", { name: "CHĂM SÓC HỌC VIÊN" })).toBeInTheDocument();
    expect(screen.getByRole("heading", { name: "CHÍNH SÁCH & ĐIỀU KHOẢN" })).toBeInTheDocument();

    expect(screen.getByRole("link", { name: "Điều khoản giao dịch chung" })).toHaveAttribute(
      "href",
      "/dieu-khoan-giao-dich-chung",
    );
    expect(screen.getByRole("link", { name: "Chính sách bảo mật thông tin" })).toHaveAttribute(
      "href",
      "/chinh-sach-bao-mat-thong-tin",
    );

    for (const [name, href] of [
      ["Giới thiệu thi360.vn", "/gioi-thieu"],
      ["Hướng dẫn mua và làm bài", "/huong-dan-mua-bai-thi"],
      ["Câu hỏi thường gặp", "/#faq"],
      ["Khám phá bài thi", "/exams"],
      ["Chính sách thanh toán", "/dieu-khoan-giao-dich-chung#muc-1-4"],
      ["Chính sách đổi bài thi", "/dieu-khoan-giao-dich-chung#muc-5"],
      ["Chính sách hoàn tiền", "/dieu-khoan-giao-dich-chung#muc-6"],
    ] as const) {
      expect(screen.getByRole("link", { name })).toHaveAttribute("href", href);
    }

    expect(screen.queryByRole("link", { name: "Facebook" })).not.toBeInTheDocument();
    expect(screen.getByText("© 2026 Thi360 – All Rights Reserved.")).toBeInTheDocument();
  });

  it("renders the MOIT badge linking to the online.gov.vn registration page in a new tab", () => {
    renderWithProviders(<PublicFooter />);

    const badgeLink = screen.getByRole("link", { name: "Đã thông báo Bộ Công Thương" });
    expect(badgeLink).toHaveAttribute("href", SITE_CONTACT.moitRegistration);
    expect(badgeLink).toHaveAttribute("target", "_blank");
  });

  it("renders official App Store and Google Play badges with exact store links in both languages", () => {
    const viView = renderWithProviders(<PublicFooter />);
    const viAppStore = screen.getByRole("link", { name: "Tải về trên App Store" });
    const viGooglePlay = screen.getByRole("link", { name: "Tải nội dung trên Google Play" });
    expect(viAppStore).toHaveAttribute("href", MOBILE_APP.appStoreUrl);
    expect(viAppStore).toHaveAttribute("target", "_blank");
    expect(viAppStore.getAttribute("rel")).toContain("noopener");
    expect(viGooglePlay).toHaveAttribute("href", MOBILE_APP.googlePlayUrl);
    expect(viGooglePlay).toHaveAttribute("target", "_blank");
    expect(viGooglePlay.getAttribute("rel")).toContain("noopener");
    viView.unmount();

    renderWithProviders(<PublicFooter variant="landing" />, { locale: "en", messages: enMessages });
    expect(screen.getByRole("link", { name: "Download on the App Store" })).toHaveAttribute(
      "href",
      MOBILE_APP.appStoreUrl,
    );
    expect(screen.getByRole("link", { name: "Get it on Google Play" })).toHaveAttribute(
      "href",
      MOBILE_APP.googlePlayUrl,
    );
  });

  it("renders localized labels in English without Vietnamese text", () => {
    renderWithProviders(<PublicFooter />, { locale: "en", messages: enMessages });

    expect(screen.getByRole("heading", { name: "INFORMATION" })).toBeInTheDocument();
    expect(screen.getByRole("link", { name: "Refund policy" })).toHaveAttribute("href", "/dieu-khoan-giao-dich-chung#muc-6");
    expect(screen.getByRole("heading", { name: "STUDENT SUPPORT" })).toBeInTheDocument();
    expect(screen.getByRole("heading", { name: "POLICIES & TERMS" })).toBeInTheDocument();
  });

  it.each(["default", "landing"] as const)(
    "expands touch hit areas for every tel: link in %s footer variant",
    (variant) => {
      renderWithProviders(<PublicFooter variant={variant} />);

      const telLinks = screen.getByRole("contentinfo").querySelectorAll('a[href^="tel:"]');
      expect(telLinks).toHaveLength(3);
      for (const link of telLinks) {
        expect(link).toHaveClass(...coarseTextHitArea.split(" "));
      }
    },
  );

  it("distinguishes landing variant from default via landing class and hiding decorative icons", () => {
    const landingClass = styles.landing!;
    expect(landingClass).toBeTruthy();

    const defaultView = renderWithProviders(<PublicFooter />);
    const defaultFooter = screen.getByRole("contentinfo");
    expect(defaultFooter).not.toHaveClass(landingClass);
    expect(defaultFooter.querySelectorAll("svg:not([role=img])").length).toBeGreaterThan(0);
    defaultView.unmount();

    renderWithProviders(<PublicFooter variant="landing" />);
    const landingFooter = screen.getByRole("contentinfo");
    expect(landingFooter).toHaveClass(landingClass);
    expect(landingFooter.querySelectorAll("svg:not([role=img])")).toHaveLength(0);
  });
});
