import { useTranslations } from "next-intl";
import type { QuestionType } from "@/features/content/types";

/** Nhãn dạng câu của kỳ TSA: `MATCHING` là "Kéo thả" (R-14), dạng khác theo nhãn chung. */
export function useTypeLabel(): (type: QuestionType) => string {
  const tRows = useTranslations("exams.tsa.rows");
  const tContent = useTranslations("content");
  return (type) => (type === "MATCHING" ? tRows("matchingLabel") : tContent(`questionType.${type}`));
}
