import { Suspense } from "react";
import { SupportWorkspace } from "@/features/support/workspace";

export default async function Page({ params }: { params: Promise<{ id: string }> }) {
  const { id } = await params;
  return <Suspense><SupportWorkspace screen={{ view: "detail", id }}/></Suspense>;
}
