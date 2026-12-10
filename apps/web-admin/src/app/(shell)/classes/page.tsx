import type { Metadata } from "next";
import { getTranslations } from "next-intl/server";
import { Suspense } from "react";
import { ClassesListSkeleton, ClassesListView } from "@/features/classes/components/classes-list-view";

export async function generateMetadata(): Promise<Metadata> {
  const t = await getTranslations("classes.list");
  return { title: `${t("title")} · thi360.vn` };
}

export default function ClassesPage() {
  return (
    <Suspense fallback={<ClassesListSkeleton />}>
      <ClassesListView />
    </Suspense>
  );
}
