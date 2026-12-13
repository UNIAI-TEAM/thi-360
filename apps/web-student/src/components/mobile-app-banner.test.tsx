import { fireEvent, screen, waitFor } from "@testing-library/react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import {
  detectCustomBannerPlatform,
  isMobileAppBannerSuppressedRoute,
  MOBILE_APP,
  MOBILE_APP_BANNER_DISMISS_STORAGE_KEY,
  MOBILE_APP_BANNER_DISMISS_TTL_MS,
} from "@/lib/mobile-app";
import enMessages from "@/messages/en.json";
import { renderWithProviders } from "@/test/render";
import { MobileAppBanner, resetMobileAppBannerSessionForTest } from "./mobile-app-banner";

const navState = vi.hoisted(() => ({ pathname: "/" }));

vi.mock("next/navigation", () => ({
  usePathname: () => navState.pathname,
}));

const ANDROID_CHROME_UA =
  "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36";
const IOS_SAFARI_UA =
  "Mozilla/5.0 (iPhone; CPU iPhone OS 18_1 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/18.1 Mobile/15E148 Safari/604.1";
const IOS_CHROME_UA =
  "Mozilla/5.0 (iPhone; CPU iPhone OS 18_1 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) CriOS/131.0.6778.73 Mobile/15E148 Safari/604.1";
const DESKTOP_CHROME_UA =
  "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36";

function stubEnvironment({
  userAgent,
  narrow = true,
  platform = "",
  maxTouchPoints = 5,
}: {
  userAgent: string;
  narrow?: boolean;
  platform?: string;
  maxTouchPoints?: number;
}) {
  Object.defineProperty(window.navigator, "userAgent", { value: userAgent, configurable: true });
  Object.defineProperty(window.navigator, "platform", { value: platform, configurable: true });
  Object.defineProperty(window.navigator, "maxTouchPoints", { value: maxTouchPoints, configurable: true });
  vi.spyOn(window, "matchMedia").mockImplementation((query: string) => ({
    matches: query.includes("max-width") ? narrow : false,
    media: query,
    onchange: null,
    addEventListener: vi.fn(),
    removeEventListener: vi.fn(),
    addListener: vi.fn(),
    removeListener: vi.fn(),
    dispatchEvent: vi.fn(),
  }));
}

describe("mobile-app helpers", () => {
  it("nhận diện đúng nền tảng cho banner tự làm", () => {
    expect(detectCustomBannerPlatform({ userAgent: ANDROID_CHROME_UA })).toBe("android");
    expect(detectCustomBannerPlatform({ userAgent: IOS_SAFARI_UA })).toBeNull();
    expect(
      detectCustomBannerPlatform({
        userAgent:
          "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/18.1 Safari/605.1.15",
        platform: "MacIntel",
        maxTouchPoints: 5,
      }),
    ).toBeNull();
    expect(detectCustomBannerPlatform({ userAgent: IOS_CHROME_UA })).toBe("ios");
    expect(detectCustomBannerPlatform({ userAgent: DESKTOP_CHROME_UA })).toBeNull();
    expect(detectCustomBannerPlatform({ userAgent: ANDROID_CHROME_UA, isStandalone: true })).toBeNull();
  });

  it("chặn đúng các tuyến làm bài, chuẩn bị, giỏ hàng và thanh toán/VNPAY", () => {
    for (const route of [
      "/attempts/abc-123",
      "/attempts/abc-123/",
      "/prepare/ent-1",
      "/cart",
      "/checkout",
      "/checkout/HSA-01",
      "/checkout/result",
      "/checkout/result/app",
    ]) {
      expect(isMobileAppBannerSuppressedRoute(route), route).toBe(true);
    }

    for (const route of [
      "/",
      "/exams",
      "/exams/HSA-01",
      "/home",
      "/history",
      "/history/analysis",
      "/attempts/abc-123/result",
      "/attempts/abc-123/review",
    ]) {
      expect(isMobileAppBannerSuppressedRoute(route), route).toBe(false);
    }
  });
});

describe("MobileAppBanner", () => {
  beforeEach(() => {
    navState.pathname = "/";
    window.localStorage.clear();
    resetMobileAppBannerSessionForTest();
    delete document.documentElement.dataset.mobileAppBanner;
  });

  afterEach(() => {
    vi.restoreAllMocks();
    window.localStorage.clear();
    resetMobileAppBannerSessionForTest();
    delete document.documentElement.dataset.mobileAppBanner;
  });

  it("hiện banner Google Play trên Android màn hẹp và gắn cờ đệm đáy không gây che nội dung", async () => {
    stubEnvironment({ userAgent: ANDROID_CHROME_UA, narrow: true });
    renderWithProviders(<MobileAppBanner />);

    const banner = await screen.findByTestId("mobile-app-banner");
    expect(banner).toHaveAttribute("data-platform", "android");
    expect(document.documentElement.dataset.mobileAppBanner).toBe("visible");

    const cta = screen.getByRole("link", { name: "Tải app" });
    expect(cta).toHaveAttribute("href", MOBILE_APP.googlePlayUrl);
    expect(cta).toHaveAttribute("target", "_blank");
    expect(cta.getAttribute("rel")).toContain("noopener");
  });

  it("không tự vẽ banner trên iOS Safari (dùng Smart App Banner gốc của Safari)", async () => {
    stubEnvironment({ userAgent: IOS_SAFARI_UA, narrow: true });
    renderWithProviders(<MobileAppBanner />);

    await waitFor(() => {
      expect(screen.queryByTestId("mobile-app-banner")).not.toBeInTheDocument();
    });
    expect(document.documentElement.dataset.mobileAppBanner).toBeUndefined();
  });

  it("hiện banner App Store cho trình duyệt di động khác trên iOS (Chrome iOS)", async () => {
    stubEnvironment({ userAgent: IOS_CHROME_UA, narrow: true });
    renderWithProviders(<MobileAppBanner />, { locale: "en", messages: enMessages });

    const banner = await screen.findByTestId("mobile-app-banner");
    expect(banner).toHaveAttribute("data-platform", "ios");
    expect(screen.getByText("Free on the App Store")).toBeInTheDocument();
    expect(screen.getByRole("link", { name: "Get app" })).toHaveAttribute("href", MOBILE_APP.appStoreUrl);
  });

  it("không hiện trên máy tính hoặc màn rộng (>= 768px)", async () => {
    stubEnvironment({ userAgent: ANDROID_CHROME_UA, narrow: false });
    const wide = renderWithProviders(<MobileAppBanner />);
    await waitFor(() => {
      expect(screen.queryByTestId("mobile-app-banner")).not.toBeInTheDocument();
    });
    wide.unmount();

    stubEnvironment({ userAgent: DESKTOP_CHROME_UA, narrow: true });
    renderWithProviders(<MobileAppBanner />);
    await waitFor(() => {
      expect(screen.queryByTestId("mobile-app-banner")).not.toBeInTheDocument();
    });
  });

  it.each([
    "/attempts/attempt-1",
    "/prepare/entitlement-1",
    "/cart",
    "/checkout",
    "/checkout/HSA-01",
    "/checkout/result",
    "/checkout/result/app",
  ])("ẩn hoàn toàn trên tuyến bị chặn %s", async (route) => {
    navState.pathname = route;
    stubEnvironment({ userAgent: ANDROID_CHROME_UA, narrow: true });
    renderWithProviders(<MobileAppBanner />);

    await waitFor(() => {
      expect(screen.queryByTestId("mobile-app-banner")).not.toBeInTheDocument();
    });
    expect(document.documentElement.dataset.mobileAppBanner).toBeUndefined();
  });

  it("nhớ trạng thái đóng trong localStorage 30 ngày và hiện lại sau khi hết hạn", async () => {
    const now = 1_800_000_000_000;
    vi.spyOn(Date, "now").mockReturnValue(now);
    stubEnvironment({ userAgent: ANDROID_CHROME_UA, narrow: true });

    const first = renderWithProviders(<MobileAppBanner />);
    await screen.findByTestId("mobile-app-banner");

    fireEvent.click(screen.getByRole("button", { name: "Đóng thông báo tải ứng dụng" }));
    expect(screen.queryByTestId("mobile-app-banner")).not.toBeInTheDocument();
    expect(document.documentElement.dataset.mobileAppBanner).toBeUndefined();
    expect(window.localStorage.getItem(MOBILE_APP_BANNER_DISMISS_STORAGE_KEY)).toBe(
      String(now + MOBILE_APP_BANNER_DISMISS_TTL_MS),
    );
    first.unmount();

    // Re-mounting in a fresh session within 30 days keeps banner hidden via localStorage.
    resetMobileAppBannerSessionForTest();
    vi.spyOn(Date, "now").mockReturnValue(now + MOBILE_APP_BANNER_DISMISS_TTL_MS - 1_000);
    const second = renderWithProviders(<MobileAppBanner />);
    await waitFor(() => {
      expect(screen.queryByTestId("mobile-app-banner")).not.toBeInTheDocument();
    });
    second.unmount();

    // After 30 days have passed, banner is eligible again.
    resetMobileAppBannerSessionForTest();
    vi.spyOn(Date, "now").mockReturnValue(now + MOBILE_APP_BANNER_DISMISS_TTL_MS + 1_000);
    renderWithProviders(<MobileAppBanner />);
    expect(await screen.findByTestId("mobile-app-banner")).toBeInTheDocument();
  });
});
