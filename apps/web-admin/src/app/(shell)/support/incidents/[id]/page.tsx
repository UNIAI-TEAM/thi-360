import { Suspense } from "react";
import { ShellContentSkeleton } from "@/components/shell-content-skeleton";
import { Incident } from "@/features/support/incident";

export default async function Page({ params }: { params: Promise<{ id: string }> }) {
  const { id } = await params;
  return (
    <Suspense fallback={<ShellContentSkeleton />}>
      <Incident id={id} />
    </Suspense>
  );
}
