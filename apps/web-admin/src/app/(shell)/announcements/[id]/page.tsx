import type { Metadata } from "next";
import { getTranslations } from "next-intl/server";

import { AnnouncementDetailView } from "@/features/announcements/components/announcement-detail-view";

export async function generateMetadata(): Promise<Metadata> {
  const t = await getTranslations("announcements.detail");
  return { title: `${t("title")} · thi360.vn` };
}

export default async function AnnouncementDetailPage({
  params,
}: {
  params: Promise<{ id: string }>;
}) {
  const { id } = await params;
  return <AnnouncementDetailView announcementId={id} />;
}
