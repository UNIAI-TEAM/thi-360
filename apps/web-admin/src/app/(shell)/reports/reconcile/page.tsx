import { Suspense } from "react";
import { ShellContentSkeleton } from "@/components/shell-content-skeleton";
import { Board } from "@/features/reports/board";

export default function ReportsPage() {
  return (
    <Suspense fallback={<ShellContentSkeleton />}>
      <Board reconcile />
    </Suspense>
  );
}
