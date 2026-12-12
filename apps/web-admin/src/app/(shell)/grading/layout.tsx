import type { ReactNode } from "react";
import { GradingLayoutView } from "@/features/grading/components/grading-layout-view";
import { GRADING_READ_PERMISSIONS } from "@/features/grading/grading-tabs";
import { PermissionGate } from "@/features/session/permission-gate";

export default function GradingLayout({ children }: { children: ReactNode }) {
  return (
    <PermissionGate permission={GRADING_READ_PERMISSIONS}>
      <GradingLayoutView>{children}</GradingLayoutView>
    </PermissionGate>
  );
}
