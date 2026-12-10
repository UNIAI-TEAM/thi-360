import type { Metadata } from "next";
import { getTranslations } from "next-intl/server";
import { AdminProfileView } from "@/features/profile/admin-profile-view";

export async function generateMetadata(): Promise<Metadata> {
  const t = await getTranslations("profile");
  return { title: `${t("title")} · thi360.vn` };
}

export default function ProfilePage() {
  return <AdminProfileView />;
}
