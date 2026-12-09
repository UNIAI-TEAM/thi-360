import { Suspense } from "react";
import { ShellContentSkeleton } from "@/components/shell-content-skeleton";
import { Queue } from "@/features/support/queue";

export default function SupportPage() {
  return (
    <Suspense fallback={<ShellContentSkeleton />}>
      <Queue />
    </Suspense>
  );
}
