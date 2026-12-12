import { createTranslator } from "next-intl";
import { describe, expect, it, vi } from "vitest";
import AboutPage from "@/app/gioi-thieu/page";
import PurchaseGuidePage from "@/app/huong-dan-mua-bai-thi/page";
import TermsOfServicePage from "@/app/dieu-khoan-giao-dich-chung/page";
import type * as SessionApi from "@/features/session/api";
import enMessages from "@/messages/en.json";
import viMessages from "@/messages/vi.json";
import { renderWithProviders } from "@/test/render";
import { getInfoDocument } from "./info-documents";

const localeState = vi.hoisted(() => ({ locale: "vi" as "vi" | "en" }));

vi.mock("next-intl/server", () => ({
  getLocale: async () => localeState.locale,
  getTranslations: async (namespace: string) =>
    createTranslator({
      locale: localeState.locale,
      messages: localeState.locale === "vi" ? viMessages : enMessages,
      namespace: namespace as "legal",
    }),
}));

vi.mock("@/features/session/api", async () => {
  const actual = await vi.importActual<typeof SessionApi>("@/features/session/api");
  return { ...actual, loadOptionalSession: async () => null };
});

vi.mock("next/navigation", () => ({
  usePathname: () => "/gioi-thieu",
  useRouter: () => ({ push: vi.fn(), replace: vi.fn(), refresh: vi.fn() }),
}));

describe("info pages", () => {
  it.each([
    ["about", AboutPage],
    ["purchaseGuide", PurchaseGuidePage],
  ] as const)("renders %s in both locales with its title, every heading and no draft banner", async (id, Page) => {
    for (const locale of ["vi", "en"] as const) {
      localeState.locale = locale;
      const messages = locale === "vi" ? viMessages : enMessages;
      const doc = getInfoDocument(id, locale);
      const view = renderWithProviders(await Page(), { locale, messages });

      const article = view.container.querySelector("article")!;
      expect(article.querySelector("h1")).toHaveTextContent(doc.title);
      expect(article).not.toHaveTextContent(messages.legal.draftBanner);
      const headings = doc.blocks.flatMap((block) => (block.type === "heading" ? [block.text] : []));
      expect([...article.querySelectorAll("h2")].map((h) => h.textContent)).toEqual(headings);
      view.unmount();
    }
    localeState.locale = "vi";
  });

  it("gives the payment, exchange and refund sections of the terms the anchors the footer links to", async () => {
    for (const locale of ["vi", "en"] as const) {
      localeState.locale = locale;
      const view = renderWithProviders(await TermsOfServicePage(), {
        locale,
        messages: locale === "vi" ? viMessages : enMessages,
      });
      expect(view.container.querySelector("#muc-1-4")).toHaveTextContent(/^1\.4\. /);
      expect(view.container.querySelector("#muc-5")).toHaveTextContent(/^5\. /);
      expect(view.container.querySelector("#muc-6")).toHaveTextContent(/^6\. /);
      view.unmount();
    }
    localeState.locale = "vi";
  });
});
