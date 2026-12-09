import type { Metadata } from "next";
import { getTranslations } from "next-intl/server";
import { Suspense } from "react";
import { ShellContentSkeleton } from "@/components/shell-content-skeleton";

import { PromotionCreatePage } from "@/features/promotions/components/promotion-form-page";

export async function generateMetadata(): Promise<Metadata> {
  const t = await getTranslations("promotions.create");
  return { title: `${t("title")} · thi360.vn` };
}

export default function NewPromotionPage() {
  return (
    <Suspense fallback={<ShellContentSkeleton />}>
      <PromotionCreatePage />
    </Suspense>
  );
}
