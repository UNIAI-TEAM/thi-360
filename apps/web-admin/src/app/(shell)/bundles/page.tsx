import type { Metadata } from "next";
import { getTranslations } from "next-intl/server";
import { Suspense } from "react";
import { ShellContentSkeleton } from "@/components/shell-content-skeleton";

import { BundleListView } from "@/features/bundles/components/bundle-list-view";

export async function generateMetadata(): Promise<Metadata> {
  const t = await getTranslations("bundles.list");
  return { title: `${t("title")} · thi360.vn` };
}

export default function BundlesPage() {
  return (
    <Suspense fallback={<ShellContentSkeleton />}>
      <BundleListView />
    </Suspense>
  );
}
