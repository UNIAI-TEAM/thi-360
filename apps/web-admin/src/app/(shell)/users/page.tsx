import type { Metadata } from "next";
import { getTranslations } from "next-intl/server";
import { UsersListView } from "@/features/users/components/users-list-view";

export async function generateMetadata(): Promise<Metadata> {
  const t = await getTranslations("users.list");
  return { title: `${t("title")} · thi360.vn` };
}

export default function UsersPage() {
  return <UsersListView showClassFilter />;
}
