import type { Metadata } from "next";
import { getTranslations } from "next-intl/server";
import { PublicShell } from "@/components/public-shell";
import { parseCatalogQuery } from "@/features/storefront/catalog-query";
import { CatalogPageView } from "@/features/storefront/catalog-page-view";
import { loadFiltersOnServer, loadProductsOnServer } from "@/features/storefront/server-api";

type SearchParams = Record<string, string | string[] | undefined>;

export async function generateMetadata(): Promise<Metadata> {
  const t = await getTranslations("storefront.catalog");
  return {
    title: t("title"),
    description: t("pageDescription"),
  };
}

export default async function ExamsCatalogPage({ searchParams }: { searchParams: Promise<SearchParams> }) {
  const query = parseCatalogQuery(await searchParams);
  const [filters, products] = await Promise.all([loadFiltersOnServer(), loadProductsOnServer(query)]);

  return (
    <PublicShell>
      <CatalogPageView query={query} filters={filters} products={products} />
    </PublicShell>
  );
}
