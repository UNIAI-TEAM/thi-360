import { Suspense } from "react";
import { Board } from "@/features/reports/board";

export default function ReportsPage() {
  return <Suspense><Board reconcile/></Suspense>;
}
