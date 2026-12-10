import type { Metadata } from "next";
import { getTranslations } from "next-intl/server";
import { Suspense } from "react";
import { ClassDetailSkeleton, ClassDetailView } from "@/features/classes/components/class-detail-view";

export async function generateMetadata(): Promise<Metadata> {
  const t = await getTranslations("classes.detail");
  return { title: `${t("title")} · thi360.vn` };
}

export default async function ClassDetailPage({
  params,
}: {
  params: Promise<{ id: string }>;
}) {
  const { id } = await params;
  return (
    <Suspense fallback={<ClassDetailSkeleton />}>
      <ClassDetailView classId={id} />
    </Suspense>
  );
}
