import { screen } from "@testing-library/react";
import { describe, expect, it } from "vitest";
import { MOBILE_APP } from "@/lib/mobile-app";
import enMessages from "@/messages/en.json";
import { renderWithProviders } from "@/test/render";
import { AppStoreBadges } from "./app-store-badges";

describe("AppStoreBadges", () => {
  it("hiện hai huy hiệu chính thức bản tiếng Việt với đúng liên kết cửa hàng và rel=noopener", () => {
    renderWithProviders(<AppStoreBadges />);

    const appStore = screen.getByRole("link", { name: "Tải về trên App Store" });
    expect(appStore).toHaveAttribute("href", MOBILE_APP.appStoreUrl);
    expect(appStore).toHaveAttribute("target", "_blank");
    expect(appStore.getAttribute("rel")).toContain("noopener");
    expect(appStore.querySelector("img")).toHaveAttribute("src", "/badges/app-store-vi.svg");

    const googlePlay = screen.getByRole("link", { name: "Tải nội dung trên Google Play" });
    expect(googlePlay).toHaveAttribute("href", MOBILE_APP.googlePlayUrl);
    expect(googlePlay).toHaveAttribute("target", "_blank");
    expect(googlePlay.getAttribute("rel")).toContain("noopener");
    expect(googlePlay.querySelector("img")).toHaveAttribute("src", "/badges/google-play-vi.svg");
  });

  it("đổi sang huy hiệu tiếng Anh và alt tiếng Anh khi locale=en", () => {
    renderWithProviders(<AppStoreBadges />, { locale: "en", messages: enMessages });

    const appStore = screen.getByRole("link", { name: "Download on the App Store" });
    expect(appStore).toHaveAttribute("href", MOBILE_APP.appStoreUrl);
    expect(appStore.querySelector("img")).toHaveAttribute("src", "/badges/app-store-en.svg");

    const googlePlay = screen.getByRole("link", { name: "Get it on Google Play" });
    expect(googlePlay).toHaveAttribute("href", MOBILE_APP.googlePlayUrl);
    expect(googlePlay.querySelector("img")).toHaveAttribute("src", "/badges/google-play-en.svg");
  });
});
