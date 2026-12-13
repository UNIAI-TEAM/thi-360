import type { Metadata } from "next";
import { getTranslations } from "next-intl/server";
import { AttemptPlayerPageClient } from "@/features/attempt-player";
import { SUPPRESSED_IOS_APP_BANNER_METADATA } from "@/lib/mobile-app";

type Props = { params: Promise<{ id: string }> };

function decodeAttemptId(raw: string): string {
  try {
    return decodeURIComponent(raw);
  } catch {
    return raw;
  }
}

export async function generateMetadata(): Promise<Metadata> {
  const t = await getTranslations("attempt.player");
  return { title: t("pageTitle"), ...SUPPRESSED_IOS_APP_BANNER_METADATA };
}

export default async function AttemptPlayerPage({ params }: Props) {
  const { id } = await params;
  return <AttemptPlayerPageClient attemptId={decodeAttemptId(id)} />;
}
