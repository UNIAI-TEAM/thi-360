import type { Metadata } from "next";
import { getTranslations } from "next-intl/server";
import { GradingSettingsView } from "@/features/grading/components/grading-settings-view";
import { PermissionGate } from "@/features/session/permission-gate";

export async function generateMetadata(): Promise<Metadata> {
  const t = await getTranslations("grading");
  return { title: `${t("tabs.settings")} · ${t("list.title")} · thi360.vn` };
}

export default function GradingSettingsPage() {
  return (
    <PermissionGate permission="GRADING.MANAGE">
      <GradingSettingsView />
    </PermissionGate>
  );
}
