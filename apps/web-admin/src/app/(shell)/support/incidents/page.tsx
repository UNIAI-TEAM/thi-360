import { Suspense } from "react";
import { ShellContentSkeleton } from "@/components/shell-content-skeleton";
import { Incidents } from "@/features/support/incidents";

export default function SupportIncidentsPage() {
  return (
    <Suspense fallback={<ShellContentSkeleton />}>
      <Incidents />
    </Suspense>
  );
}
