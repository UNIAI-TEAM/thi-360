import type { Metadata } from "next";
import { getTranslations } from "next-intl/server";
import { Suspense } from "react";
import {
  SupportGroupDetailSkeleton,
  SupportGroupDetailView,
} from "@/features/support-groups/group-detail";

export async function generateMetadata(): Promise<Metadata> {
  const t = await getTranslations("supportGroups.detail");
  return { title: `${t("title")} · thi360.vn` };
}

export default async function SupportGroupDetailPage({
  params,
}: {
  params: Promise<{ id: string }>;
}) {
  const { id } = await params;
  return (
    <Suspense fallback={<SupportGroupDetailSkeleton />}>
      <SupportGroupDetailView groupId={id} />
    </Suspense>
  );
}
