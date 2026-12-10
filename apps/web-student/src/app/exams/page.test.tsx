import { screen, within } from "@testing-library/react";
import { beforeEach, describe, expect, it, vi } from "vitest";
import type * as SessionApi from "@/features/session/api";
import type { Loaded, ProductPage, StorefrontFilters } from "@/features/storefront/types";
import enMessages from "@/messages/en.json";
import viMessages from "@/messages/vi.json";
import { FULL_CARD, PART_CARD } from "@/test/storefront-fixtures";
import { renderWithProviders } from "@/test/render";
import ExamsCatalogPage, { generateMetadata } from "./page";

vi.mock("@/features/session/api", async () => {
  const actual = await vi.importActual<typeof SessionApi>("@/features/session/api");
  return { ...actual, loadOptionalSession: async () => null };
});

const serverMocks = vi.hoisted(() => ({
  locale: "vi" as "vi" | "en",
  loadFilters: vi.fn<() => Promise<Loaded<StorefrontFilters>>>(),
  loadProducts: vi.fn<() => Promise<Loaded<ProductPage>>>(),
}));

vi.mock("next-intl/server", () => ({
  getTranslations: async (namespace?: string) => {
    const root = (serverMocks.locale === "en" ? enMessages : viMessages) as Record<string, unknown>;
    const scoped = (namespace ?? "")
      .split(".")
      .filter(Boolean)
      .reduce<unknown>((acc, key) => (acc && typeof acc === "object" ? (acc as Record<string, unknown>)[key] : undefined), root);
    return (key: string) => String((scoped as Record<string, unknown> | undefined)?.[key] ?? key);
  },
}));

vi.mock("@/features/storefront/server-api", () => ({
  loadFiltersOnServer: serverMocks.loadFilters,
  loadProductsOnServer: serverMocks.loadProducts,
}));

vi.mock("next/navigation", () => ({
  usePathname: () => "/exams",
  useRouter: () => ({ push: vi.fn(), replace: vi.fn(), refresh: vi.fn() }),
}));

beforeEach(() => {
  serverMocks.locale = "vi";
  serverMocks.loadFilters.mockReset();
  serverMocks.loadProducts.mockReset();
  serverMocks.loadFilters.mockResolvedValue({
    status: "ok",
    data: {
      kinds: [{ code: "HSA", nameVi: "HSA", nameEn: "HSA", count: 2 }],
      formats: [{ code: "FULL", count: 1 }],
      parts: [],
      subjects: [],
    },
  });
  serverMocks.loadProducts.mockResolvedValue({
    status: "ok",
    data: { items: [FULL_CARD, PART_CARD], page: 0, size: 12, totalItems: 2, totalPages: 1 },
  });
});

describe("trang Chọn bài thi riêng (/exams)", () => {
  it("generateMetadata trả tiêu đề và mô tả song ngữ vi/en", async () => {
    serverMocks.locale = "vi";
    expect(await generateMetadata()).toEqual({
      title: viMessages.storefront.catalog.title,
      description: viMessages.storefront.catalog.pageDescription,
    });

    serverMocks.locale = "en";
    expect(await generateMetadata()).toEqual({
      title: enMessages.storefront.catalog.title,
      description: enMessages.storefront.catalog.pageDescription,
    });
  });

  it("dựng PublicShell với một main, tải sẵn trang đầu theo searchParams và hiện lưới thẻ", async () => {
    const tree = await ExamsCatalogPage({ searchParams: Promise.resolve({ kind: "HSA", sort: "PRICE_ASC" }) });
    renderWithProviders(tree);

    expect(serverMocks.loadProducts).toHaveBeenCalledWith({
      q: "",
      kind: "HSA",
      format: "",
      subject: "",
      part: "",
      sort: "PRICE_ASC",
      page: 1,
    });
    const main = screen.getByRole("main");
    expect(within(main).getByRole("heading", { level: 1, name: "Chọn bài thi" })).toBeInTheDocument();
    expect(within(main).getAllByRole("article")).toHaveLength(2);
    expect(screen.getByRole("banner")).toBeInTheDocument();
    expect(main).not.toContainElement(screen.getByRole("banner"));
    expect(screen.getByText(viMessages.footer.company.name)).toBeInTheDocument();
  });
});
