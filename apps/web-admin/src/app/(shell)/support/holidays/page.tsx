import type { Metadata } from "next";
import { getTranslations } from "next-intl/server";
import { Suspense } from "react";
import {
  SupportHolidaysSkeleton,
  SupportHolidaysView,
} from "@/features/support-holidays/holidays-view";

export async function generateMetadata(): Promise<Metadata> {
  const t = await getTranslations("supportHolidays");
  return { title: `${t("title")} · thi360.vn` };
}

export default function SupportHolidaysPage() {
  return (
    <Suspense fallback={<SupportHolidaysSkeleton />}>
      <SupportHolidaysView />
    </Suspense>
  );
}
