import type { Metadata } from "next";
import { getTranslations } from "next-intl/server";
import { RegradeApprovalsView } from "@/features/grading/components/regrade-cases-view";
import { PermissionGate } from "@/features/session/permission-gate";

export async function generateMetadata(): Promise<Metadata> {
  const t = await getTranslations("grading");
  return { title: `${t("tabs.approvals")} · ${t("list.title")} · thi360.vn` };
}

export default function GradingApprovalsPage() {
  return (
    <PermissionGate permission="GRADING.MANAGE">
      <RegradeApprovalsView />
    </PermissionGate>
  );
}
