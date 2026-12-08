import { Suspense } from "react";
import { SupportWorkspace } from "@/features/support/workspace";

export default function Page() {
  return <Suspense><SupportWorkspace screen={{ view: "list" }}/></Suspense>;
}
