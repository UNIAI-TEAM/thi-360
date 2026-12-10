import { Lora } from "next/font/google";
import { redirect } from "next/navigation";
import { PublicShell } from "@/components/public-shell";
import {
  CATALOG_PREVIEW_SIZE,
  catalogHref,
  EMPTY_CATALOG_QUERY,
  hasActiveFilters,
  parseCatalogQuery,
} from "@/features/storefront/catalog-query";
import { CatalogSection } from "@/features/storefront/catalog-section";
import { FormatFolio } from "@/features/storefront/format-folio";
import {
  FaqSection,
  HeroSection,
  StepsSection,
  SupportSection,
  WhySection,
} from "@/features/storefront/landing-sections";
import { loadFiltersOnServer, loadProductsOnServer } from "@/features/storefront/server-api";

type SearchParams = Record<string, string | string[] | undefined>;

const titleAccent = Lora({
  subsets: ["latin", "vietnamese"],
  style: "italic",
  weight: "500",
  variable: "--font-landing-accent",
  display: "swap",
});

export default async function LandingPage({ searchParams }: { searchParams: Promise<SearchParams> }) {
  // Liên kết cũ mang bộ lọc/trang danh mục (`/?q=…`, `/?kind=…`, `/?format=…`) chuyển sang trang `/exams`.
  const query = parseCatalogQuery(await searchParams);
  if (hasActiveFilters(query) || query.page > 1) {
    redirect(catalogHref(query));
  }

  // Trang giới thiệu chỉ dựng lát cắt xem trước của danh mục; giá khuyến mãi được đọc lại khi dựng trang.
  const [filters, products] = await Promise.all([
    loadFiltersOnServer(),
    loadProductsOnServer(EMPTY_CATALOG_QUERY, CATALOG_PREVIEW_SIZE),
  ]);
  const examKinds =
    filters.status === "ok"
      ? filters.data.catalogKinds && filters.data.catalogKinds.length > 0
        ? filters.data.catalogKinds.map((item) => item.code)
        : filters.data.kinds.length > 0
          ? filters.data.kinds.map((item) => item.code)
          : undefined
      : undefined;

  return (
    <PublicShell variant="landing" mainClassName={titleAccent.variable}>
      <HeroSection examKinds={examKinds} />
      <FormatFolio />
      <CatalogSection products={products} />
      <WhySection />
      <StepsSection />
      <FaqSection />
      <SupportSection />
    </PublicShell>
  );
}
