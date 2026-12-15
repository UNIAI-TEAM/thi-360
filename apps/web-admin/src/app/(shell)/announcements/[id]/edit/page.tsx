import type { Metadata } from "next";
import { getTranslations } from "next-intl/server";

import { AnnouncementEditPage } from "@/features/announcements/components/announcement-form-page";

export async function generateMetadata(): Promise<Metadata> {
  const t = await getTranslations("announcements.edit");
  return { title: `${t("metaTitle")} · thi360.vn` };
}

export default async function EditAnnouncementPage({
  params,
}: {
  params: Promise<{ id: string }>;
}) {
  const { id } = await params;
  return <AnnouncementEditPage announcementId={id} />;
}
