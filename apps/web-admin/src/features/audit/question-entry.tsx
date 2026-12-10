"use client";
import { useTranslations } from "next-intl";
import Link from "next/link";
import { useQuestion } from "@/features/questions/queries";
import { usePermissions } from "@/features/session/session-provider";

export function QuestionEntry({ id }: { id: string }) {
  const { can } = usePermissions();
  return can("AUDIT.VIEW") && can("QUESTION.VIEW") ? (
    <VerifiedQuestion id={id} />
  ) : null;
}
function VerifiedQuestion({ id }: { id: string }) {
  const q = useQuestion(id),
    t = useTranslations("journal");
  if (q.isPending || q.isError || q.data.id !== id) return null;
  const returnTo = "/questions/" + encodeURIComponent(id) + "/versions";
  return (
    <Link
      className="underline"
      href={
        "/audit?" +
        new URLSearchParams({ targetType: "QUESTION", targetId: id, returnTo })
      }
    >
      {t("title")}
    </Link>
  );
}
