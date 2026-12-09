import type { Metadata } from "next";
import { getTranslations } from "next-intl/server";
import { Suspense } from "react";
import { AttemptDetailSkeleton, AttemptDetailView } from "@/features/attempts/components/attempt-detail-view";
import { TicketReturn } from "@/features/support/ticket-return";

export async function generateMetadata(): Promise<Metadata> {
  const t = await getTranslations("attempts");
  return { title: `${t("detail.title")} · ${t("list.title")} · thi360.vn` };
}

export default async function AttemptDetailPage({
  params,
}: {
  params: Promise<{ id: string }>;
}) {
  const t = await getTranslations("attempts");
  const { id } = await params;
  return (
    <Suspense fallback={<AttemptDetailSkeleton label={t("detail.loading")} />}>
      <TicketReturn kind="ATTEMPT" sourceKey={id}/><AttemptDetailView attemptId={id} />
    </Suspense>
  );
}
