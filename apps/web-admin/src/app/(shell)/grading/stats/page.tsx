import type { Metadata } from "next";
import { getTranslations } from "next-intl/server";
import { GradingStatsView } from "@/features/grading/components/grading-stats-view";
import { PermissionGate } from "@/features/session/permission-gate";

export async function generateMetadata(): Promise<Metadata> {
  const t = await getTranslations("grading");
  return { title: `${t("tabs.stats")} · ${t("list.title")} · thi360.vn` };
}

export default function GradingStatsPage() {
  return (
    <PermissionGate permission="GRADING.MANAGE">
      <GradingStatsView />
    </PermissionGate>
  );
}
