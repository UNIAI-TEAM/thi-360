import { screen, within } from "@testing-library/react";
import { describe, expect, it, vi } from "vitest";
import type * as SessionApi from "@/features/session/api";
import type { Loaded, StorefrontFilters } from "@/features/storefront/types";
import { MOBILE_APP } from "@/lib/mobile-app";
import enMessages from "@/messages/en.json";
import viMessages from "@/messages/vi.json";
import { renderWithProviders } from "@/test/render";
import LandingPage from "./page";

vi.mock("@/features/session/api", async () => {
  const actual = await vi.importActual<typeof SessionApi>("@/features/session/api");
  return { ...actual, loadOptionalSession: async () => null };
});

const mockRedirect = vi.hoisted(() =>
  vi.fn((target: string) => {
    throw new Error(`NEXT_REDIRECT:${target}`);
  }),
);

const mockLoadFilters = vi.hoisted(() =>
  vi.fn<() => Promise<Loaded<StorefrontFilters>>>(async () => ({
    status: "ok",
    data: { kinds: [], formats: [], parts: [], subjects: [] },
  })),
);

const mockLoadProducts = vi.hoisted(() =>
  vi.fn(async () => ({
    status: "ok" as const,
    data: { items: [], page: 0, size: 8, totalItems: 0, totalPages: 0 },
  })),
);

vi.mock("@/features/storefront/server-api", () => ({
  loadFiltersOnServer: mockLoadFilters,
  loadProductsOnServer: mockLoadProducts,
}));

vi.mock("next/navigation", () => ({
  redirect: mockRedirect,
  usePathname: () => "/",
  useRouter: () => ({ push: vi.fn(), replace: vi.fn(), refresh: vi.fn() }),
}));

async function renderLanding(options?: Parameters<typeof renderWithProviders>[1]) {
  const tree = await LandingPage({ searchParams: Promise.resolve({}) });
  return renderWithProviders(tree, options);
}

describe("web-student landing page", () => {
  it("trình bày đề minh họa trước danh mục thật trong một main, giữa header và footer", async () => {
    await renderLanding();

    const mains = screen.getAllByRole("main");
    expect(mains).toHaveLength(1);
    const main = mains[0]!;
    expect(main).toContainElement(screen.getByRole("heading", { level: 1 }));
    expect(screen.getByRole("heading", { level: 1 })).toHaveTextContent("Luyện thi trực tuyến theo đúng cấu trúc đề");
    for (const name of [
      "Chọn bài thi",
      "Vì sao luyện thi tại đây?",
      "Từ chọn bài đến xem kết quả",
      "Luyện thi mọi lúc trên ứng dụng Thi360",
      "Câu hỏi thường gặp",
      "Bạn cần hỗ trợ về bài thi?",
    ]) {
      expect(main).toContainElement(screen.getByRole("heading", { level: 2, name }));
    }
    const tablist = within(main).getByRole("tablist");
    const catalog = within(main).getByRole("region", { name: "Chọn bài thi" });
    expect(tablist.compareDocumentPosition(catalog) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy();
    const header = screen.getByRole("banner");
    expect(within(header).getByRole("link", { name: "Chọn bài thi" })).toHaveAttribute("href", "/exams");
    expect(within(header).getByRole("link", { name: "FAQ" })).toHaveAttribute("href", "#faq");
    expect(main).not.toContainElement(screen.getByRole("banner"));
    expect(main).not.toContainElement(screen.getByRole("contentinfo"));
  });

  it("đủ 6 câu hỏi thường gặp, hai câu đầu mở sẵn; 4 bước; nút Khám phá bài thi và Chọn bài thi trỏ tới /exams (AC-15, UNI-3163)", async () => {
    await renderLanding();

    const faq = screen.getByRole("region", { name: "Câu hỏi thường gặp" });
    const items = faq.querySelectorAll("details");
    expect(items).toHaveLength(6);
    expect(Array.from(items).map((item) => item.open)).toEqual([true, true, false, false, false, false]);
    expect(faq).toHaveTextContent("Khi nào được hoàn tiền?");

    const steps = screen.getByRole("region", { name: "Từ chọn bài đến xem kết quả" });
    expect(within(steps).getAllByRole("listitem")).toHaveLength(4);
    expect(within(steps).getByRole("link", { name: "Chọn bài thi" })).toHaveAttribute("href", "/exams");
    expect(within(screen.getByRole("main")).getByRole("link", { name: /Khám phá bài thi/ })).toHaveAttribute(
      "href",
      "/exams",
    );

    const appSection = screen.getByRole("region", { name: "Luyện thi mọi lúc trên ứng dụng Thi360" });
    expect(within(appSection).getAllByRole("listitem")).toHaveLength(3);
    expect(within(appSection).getByRole("link", { name: "Tải về trên App Store" })).toHaveAttribute(
      "href",
      MOBILE_APP.appStoreUrl,
    );
    expect(within(appSection).getByRole("link", { name: "Tải nội dung trên Google Play" })).toHaveAttribute(
      "href",
      MOBILE_APP.googlePlayUrl,
    );
    expect(appSection.querySelector('img[src="/app-preview-light.webp"]')).toBeInTheDocument();
    expect(appSection.querySelector('img[src="/app-preview-dark.webp"]')).toBeInTheDocument();
  });

  it("không câu trả lời nào của FAQ là chuỗi giữ chỗ trong ngoặc vuông, ở cả hai ngôn ngữ", async () => {
    for (const options of [undefined, { locale: "en", messages: enMessages }] as const) {
      const view = await renderLanding(options);
      const answers = Array.from(view.container.querySelectorAll("#faq details > :not(summary)"));
      expect(answers).toHaveLength(6);
      for (const answer of answers) expect(answer.textContent?.trim()).not.toMatch(/^\[.*\]$/);
      view.unmount();
    }
    for (const messages of [viMessages, enMessages]) {
      for (const item of Object.values(messages.landing.faq.items)) expect(item.answer).not.toMatch(/^\[.*\]$/);
      expect(messages.storefront.detail.policy.refundPending).not.toMatch(/^\[.*\]$/);
    }
  });

  it("không còn chữ chỉ nói HSA và QDA, không nói tới thời hạn sử dụng (C8), ở cả hai ngôn ngữ", async () => {
    const vi_ = await renderLanding();
    const viText = vi_.container.textContent ?? "";
    vi_.unmount();
    const en_ = await renderLanding({ locale: "en", messages: enMessages });
    const enText = en_.container.textContent ?? "";

    for (const text of [viText, enText]) {
      expect(text).not.toMatch(/HSA (và|and|·|&) QDA/);
      expect(text).not.toMatch(/thời hạn|hạn sử dụng|expir|validity/i);
    }
    expect(JSON.stringify(viMessages.landing)).not.toMatch(/HSA (và|·) QDA/);
    expect(JSON.stringify(viMessages.metadata)).not.toMatch(/HSA (và|·|,) ?QDA/);
  });

  it("giữ nền kính cố định, bỏ sàn và bóng tiếp xúc, dùng các kỳ mặc định khi danh mục trống", async () => {
    mockLoadFilters.mockResolvedValueOnce({
      status: "ok",
      data: { kinds: [], formats: [], parts: [], subjects: [] },
    });
    await renderLanding();

    const backdrop = screen.getByTestId("auth-backdrop");
    expect(backdrop).toHaveClass("fixed");
    expect(backdrop.querySelector('[data-layer="studio-floor"], [filter*="auth-bg-contact"]')).toBeNull();
    expect(backdrop.querySelectorAll('[data-layer^="orbital-sculpture-"]')).toHaveLength(2);

    const kinds = screen.getByRole("list", { name: "Các kỳ thi" });
    expect(within(kinds).getAllByRole("listitem").map((item) => item.textContent)).toEqual([
      "HSA",
      "QDA",
      "BCA",
      "VACT",
      "SPT",
      "SP2E",
      "THPTQG",
      "HSCA",
      "VSAT",
      "TSA",
    ]);
    expect(within(kinds).getByRole("link", { name: "VSAT" })).toHaveAttribute("href", "/exams?kind=VSAT");
  });

  it("URL cũ trên landing có bộ lọc hoặc số trang sẽ chuyển hướng sang /exams (UNI-3163)", async () => {
    mockRedirect.mockClear();
    await expect(
      LandingPage({ searchParams: Promise.resolve({ q: "hsa", kind: "HSA", sort: "PRICE_ASC" }) }),
    ).rejects.toThrow("NEXT_REDIRECT:/exams?q=hsa&kind=HSA&sort=PRICE_ASC");
    expect(mockRedirect).toHaveBeenCalledWith("/exams?q=hsa&kind=HSA&sort=PRICE_ASC");
  });

  it("lấy động danh sách các kỳ thi trên Hero từ catalogKinds của danh mục hệ thống EXAM (UNI-2810)", async () => {
    mockLoadFilters.mockResolvedValueOnce({
      status: "ok",
      data: {
        kinds: [],
        formats: [],
        parts: [],
        subjects: [],
        catalogKinds: [
          { code: "HSA", nameVi: "Đánh giá năng lực ĐHQG Hà Nội (HSA)", nameEn: "VNU Hanoi (HSA)" },
          { code: "VSAT", nameVi: "Đánh giá năng lực V-SAT", nameEn: "V-SAT assessment" },
          { code: "HSCA", nameVi: "Đánh giá năng lực H-SCA", nameEn: "H-SCA assessment" },
        ],
      },
    });
    await renderLanding();

    const kinds = screen.getByRole("list", { name: "Các kỳ thi" });
    expect(within(kinds).getAllByRole("listitem").map((item) => item.textContent)).toEqual([
      "HSA",
      "VSAT",
      "HSCA",
    ]);
  });
});
