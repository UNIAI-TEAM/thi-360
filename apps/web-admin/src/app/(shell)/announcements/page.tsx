import type { Metadata } from "next";
import { getTranslations } from "next-intl/server";
import { Suspense } from "react";

import { ShellContentSkeleton } from "@/components/shell-content-skeleton";
import { AnnouncementListView } from "@/features/announcements/components/announcement-list-view";

export async function generateMetadata(): Promise<Metadata> {
  const t = await getTranslations("announcements.list");
  return { title: `${t("title")} · thi360.vn` };
}

export default function AnnouncementsPage() {
  return (
    <Suspense fallback={<ShellContentSkeleton />}>
      <AnnouncementListView />
    </Suspense>
  );
}
