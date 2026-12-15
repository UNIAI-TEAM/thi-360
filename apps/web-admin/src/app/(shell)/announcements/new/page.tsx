import type { Metadata } from "next";
import { getTranslations } from "next-intl/server";
import { Suspense } from "react";

import { ShellContentSkeleton } from "@/components/shell-content-skeleton";
import { AnnouncementCreatePage } from "@/features/announcements/components/announcement-form-page";

export async function generateMetadata(): Promise<Metadata> {
  const t = await getTranslations("announcements.create");
  return { title: `${t("metaTitle")} · thi360.vn` };
}

export default function NewAnnouncementPage() {
  return (
    <Suspense fallback={<ShellContentSkeleton />}>
      <AnnouncementCreatePage />
    </Suspense>
  );
}
