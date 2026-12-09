import type { Metadata } from "next";
import { getTranslations } from "next-intl/server";

import { QuestionVersionsView } from "@/features/questions/components/question-versions-view";
import { QuestionEntry } from "@/features/audit/question-entry";

export async function generateMetadata(): Promise<Metadata> {
  const t = await getTranslations("questions.detail");
  return { title: `${t("tabs.versions")} · ${t("title")} · thi360.vn` };
}

export default async function QuestionVersionsPage({
  params,
}: {
  params: Promise<{ id: string }>;
}) {
  const { id } = await params;
  return (
    <>
      <QuestionEntry id={id} />
      <QuestionVersionsView questionId={id} />
    </>
  );
}
