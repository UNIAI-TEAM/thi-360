import type { Metadata } from "next";
import { getTranslations } from "next-intl/server";
import { Suspense } from "react";
import { ShellContentSkeleton } from "@/components/shell-content-skeleton";

import { BundleCreatePage } from "@/features/bundles/components/bundle-form-page";

export async function generateMetadata(): Promise<Metadata> {
  const t = await getTranslations("bundles.create");
  return { title: `${t("title")} · thi360.vn` };
}

export default function NewBundlePage() {
  return (
    <Suspense fallback={<ShellContentSkeleton />}>
      <BundleCreatePage />
    </Suspense>
  );
}
