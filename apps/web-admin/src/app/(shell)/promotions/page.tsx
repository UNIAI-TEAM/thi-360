import type { Metadata } from "next";
import { getTranslations } from "next-intl/server";
import { Suspense } from "react";
import { ShellContentSkeleton } from "@/components/shell-content-skeleton";

import { PromotionListView } from "@/features/promotions/components/promotion-list-view";

export async function generateMetadata(): Promise<Metadata> {
  const t = await getTranslations("promotions.list");
  return { title: `${t("title")} · thi360.vn` };
}

export default function PromotionsPage() {
  return (
    <Suspense fallback={<ShellContentSkeleton />}>
      <PromotionListView />
    </Suspense>
  );
}
