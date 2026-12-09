import type { Metadata } from "next";
import { getTranslations } from "next-intl/server";

import { ExamScoringView } from "@/features/exams/scoring/scoring-view";

export async function generateMetadata(): Promise<Metadata> {
  const t = await getTranslations("exams.editor");
  return { title: `${t("tabs.scoring")} · thi360.vn` };
}

/** Thiết lập điểm (UNI-3061), giữa Cấu trúc và ma trận và Thông tin bán. */
export default async function Page({ params }: { params: Promise<{ id: string }> }) {
  const { id } = await params;
  return <ExamScoringView examId={id} />;
}
