import type { Metadata } from "next";
import { getTranslations } from "next-intl/server";
import { Suspense } from "react";
import { StudentWorkspaceSkeleton } from "@/components/student-workspace-shell";
import { PracticeAnalysisView } from "@/features/practice-analysis/analysis-view";

export async function generateMetadata(): Promise<Metadata> {
  const t = await getTranslations("analysis");
  return {
    title: t("pageTitle"),
  };
}

export default function PracticeAnalysisPage() {
  return (
    <Suspense fallback={<StudentWorkspaceSkeleton />}>
      <PracticeAnalysisView />
    </Suspense>
  );
}
