import type { Metadata } from "next";
import { getTranslations } from "next-intl/server";
import { Suspense } from "react";
import { StudentWorkspaceSkeleton } from "@/components/student-workspace-shell";
import { OrdersView } from "@/features/orders/orders-view";

export async function generateMetadata(): Promise<Metadata> {
  const t = await getTranslations("orders");
  return { title: t("pageTitle") };
}

export default function OrdersPage() {
  return (
    <Suspense fallback={<StudentWorkspaceSkeleton />}>
      <OrdersView />
    </Suspense>
  );
}
