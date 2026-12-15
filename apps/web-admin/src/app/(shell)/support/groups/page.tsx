import type { Metadata } from "next";
import { getTranslations } from "next-intl/server";
import { Suspense } from "react";
import {
  SupportGroupsListSkeleton,
  SupportGroupsListView,
} from "@/features/support-groups/group-list";

export async function generateMetadata(): Promise<Metadata> {
  const t = await getTranslations("supportGroups.list");
  return { title: `${t("title")} · thi360.vn` };
}

export default function SupportGroupsPage() {
  return (
    <Suspense fallback={<SupportGroupsListSkeleton />}>
      <SupportGroupsListView />
    </Suspense>
  );
}
