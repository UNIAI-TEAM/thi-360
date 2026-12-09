import { Suspense } from "react";
import { ShellContentSkeleton } from "@/components/shell-content-skeleton";
import { Detail } from "@/features/support/detail";

export default async function Page({ params }: { params: Promise<{ id: string }> }) {
  const { id } = await params;
  return (
    <Suspense fallback={<ShellContentSkeleton />}>
      <Detail id={id} />
    </Suspense>
  );
}
